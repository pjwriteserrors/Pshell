#!/usr/bin/env python3
"""foodlang.py (the `i18n` translations of food names) with a fake ai_run and a
fake remote: no Claude, no network. Run with the venv's python:

    ~/.local/share/pshell/sync-venv/bin/python scripts/sync/test_foodlang.py

- source texts per record kind, missing texts found, covered records left alone
- the answer is validated strictly (every text present, strings, limits)
- only `i18n` is written, from the cache, stale entries dropped; the latest
  record is re-read right before the write
- the cache keeps repeated texts from Claude; the daily cap and the backoff hold
- nothing is written twice
"""
import json
import os
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

import foodai  # noqa: E402
import foodlang  # noqa: E402

DE = {"Oat flour": "Hafermehl", "Granatapfel": "Pomegranate", "Salt": "Salz", "Pick Up Salted Caramel": "Pick Up Salted Caramel",
      "Mix well.": "Gut vermengen."}


class Clock:
    def __init__(self):
        self.n = 0

    def now(self):
        self.n += 1
        return f"c{self.n}"


class Remote:
    def __init__(self):
        self.pushed = []

    def push(self, col, records, changes):
        self.pushed.append((col, records))
        return {}


class Lang(foodlang.FoodLang):
    def __init__(self, tmp, **kw):
        self.remote_ = Remote()
        self.calls = []
        self.mode = "ok"
        self.t = 1000.0
        super().__init__(self.remote_, None, state_dir=tmp, log=lambda *a: None, now=lambda: self.t, **kw)
        self.clocks = {"food": Clock(), "kitchen": Clock()}
        self.have = True
        self.asked = 10 ** 9

    def ai(self, command, request=None, timeout=30):
        self.calls.append(request)
        asked = json.loads(request["messages"][-1]["content"])
        if self.mode == "bad":
            return {"text": "sorry"}
        if self.mode == "partial":
            asked = asked[:-1]
        return {"text": json.dumps({"translations": {t: {"en": t if t not in DE else DE[t] if t == "Granatapfel" else t,
                                                         "de": DE.get(t, t)} for t in asked}})}


def rec(fields):
    return (fields, {})


def units():
    assert foodlang.sources("dish:1", {"name": "Chili", "ingredients": [{"name": "Beans"}, {"name": "Chili"}, {"name": " "}]}) == ["Chili", "Beans"]
    assert foodlang.sources("rc:1", {"name": "Pasta", "parts": [{"name": "Salt"}], "steps": [{"text": "Mix well."}, {"text": ""}]}) == \
        ["Pasta", "Salt", "Mix well."]
    assert foodlang.sources("ing:1", {"name": "Oat flour", "ingredients": [{"name": "x"}]}) == ["Oat flour"]
    assert foodlang.sources("it:1", {"name": "Milk"}) == ["Milk"] and foodlang.sources("pl:1", {"name": "x"}) == []
    assert foodlang.sources("pt:1", {"name": "x" * 700}) == []
    both = {"en": {"Salt": "Salt"}, "de": {"Salt": "Salz"}}
    assert foodlang.covered(["Salt"], both) and not foodlang.covered(["Salt", "Oat"], both)
    assert not foodlang.covered(["Salt"], {"en": {"Salt": "Salt"}}) and not foodlang.covered(["Salt"], None)
    records = {"ing:1": rec({"name": "Salt", "i18n": both}), "ing:2": rec({"name": "Oat flour"}),
               "ing:3": rec({"name": "Gone", "_deleted": True}), "pl:1": rec({"name": "x"})}
    assert list(foodlang.waiting("food", records)) == ["ing:2"]
    assert foodlang.waiting("kitchen", records) == {}
    ok = json.dumps({"translations": {"A": {"en": "a", "de": "b"}, "B": {"en": "c", "de": "d"}, "extra": {"en": "x", "de": "y"}}})
    assert foodlang.parse("```json\n" + ok + "\n```", ["A", "B"]) == {"A": {"en": "a", "de": "b"}, "B": {"en": "c", "de": "d"}}
    for bad in ("nope", "[1]", '{"translations": []}', json.dumps({"translations": {"A": {"en": "a", "de": "b"}}}),
                json.dumps({"translations": {"A": {"en": "a"}, "B": {"en": "c", "de": "d"}}}),
                json.dumps({"translations": {"A": {"en": 1, "de": "b"}, "B": {"en": "c", "de": "d"}}}),
                json.dumps({"translations": {"A": {"en": "a", "de": "x" * 500}, "B": {"en": "c", "de": "d"}}}),
                json.dumps({"translations": {"A": {"en": " ", "de": "b"}, "B": {"en": "c", "de": "d"}}})):
        try:
            foodlang.parse(bad, ["A", "B"])
        except foodai.Failed:
            continue
        raise AssertionError(bad)
    assert [len(b) for b in foodlang.FoodLang.batches(None, [str(i) for i in range(400)])] == [150, 150, 100]


def flow():
    tmp = tempfile.mkdtemp(prefix="pshell-foodlang-test-")
    lang = Lang(tmp)
    snapshot = {
        "ing:1": rec({"name": "Oat flour"}),
        "ing:2": rec({"name": "Salt"}),
        "dish:1": rec({"name": "Porridge", "ingredients": [{"name": "Oat flour"}, {"name": "Salt"}, {"name": "250"}]}),
        "ing:3": rec({"name": "Salt", "i18n": {"en": {"Salt": "Salt"}, "de": {"Salt": "Salz"}}}),
    }
    # the latest record changed meanwhile (new name): it is written for the new name, not the old one
    latest = dict(snapshot)
    latest["ing:1"] = rec({"name": "Pick Up Salted Caramel", "kcal": 5})
    lang.fresh = lambda col: latest
    n = lang.run_col("food", snapshot)
    assert n == 3, lang.remote_.pushed
    assert len(lang.calls) == 1
    asked = json.loads(lang.calls[0]["messages"][-1]["content"])
    assert asked == ["Pick Up Salted Caramel", "Salt", "Porridge", "Oat flour"] or sorted(asked) == sorted(
        ["Pick Up Salted Caramel", "Salt", "Porridge", "Oat flour"]), asked
    assert "250" not in asked, "numbers do not go to Claude"
    assert lang.calls[0]["model"] == "haiku" and lang.calls[0]["provider"] == "claude"
    pushed = {r["id"]: r for col, rs in lang.remote_.pushed for r in rs}
    assert set(pushed) == {"ing:1", "ing:2", "dish:1"}
    for r in pushed.values():
        assert list(r["fields"]) == ["i18n"] and list(r["clocks"]) == ["i18n"], r
    assert pushed["ing:1"]["fields"]["i18n"] == {"en": {"Pick Up Salted Caramel": "Pick Up Salted Caramel"},
                                                  "de": {"Pick Up Salted Caramel": "Pick Up Salted Caramel"}}
    dish = pushed["dish:1"]["fields"]["i18n"]
    assert dish["de"]["Oat flour"] == "Hafermehl" and dish["de"]["250"] == "250" and dish["en"]["250"] == "250"
    assert set(dish["en"]) == {"Porridge", "Oat flour", "Salt", "250"}
    # the cache: a second pass with the same texts costs no call and writes nothing new for covered records
    cache = json.load(open(lang.cache_file))
    assert cache["Salt"]["de"] == "Salz"
    done = {rid: rec({**f, "i18n": pushed[rid]["fields"]["i18n"]}) if rid in pushed else (f, c) for rid, (f, c) in snapshot.items()}
    done["ing:1"] = rec({"name": "Pick Up Salted Caramel", "i18n": pushed["ing:1"]["fields"]["i18n"]})
    lang.fresh = lambda col: done
    before = len(lang.remote_.pushed)
    assert lang.run_col("food", done) == 0 and len(lang.remote_.pushed) == before and len(lang.calls) == 1
    # a new record with a cached text goes without Claude; stale entries are dropped when written
    more = dict(done)
    more["it:9"] = rec({"name": "Salt"})
    more["ing:2"] = rec({"name": "Salt", "i18n": {"en": {"Salt": "Salt", "Old": "Old"}, "de": {"Salt": "Salz", "Old": "Alt"}}})
    lang.fresh = lambda col: more
    assert lang.run_col("kitchen", more) == 1 and len(lang.calls) == 1
    assert lang.remote_.pushed[-1][0] == "kitchen" and lang.remote_.pushed[-1][1][0]["id"] == "it:9"
    # recipes: steps are source texts too
    recipe = {"rc:1": rec({"name": "Pick Up Salted Caramel", "parts": [{"name": "Salt"}], "steps": [{"text": "Mix well."}]})}
    lang.fresh = lambda col: recipe
    assert lang.run_col("kitchen", recipe) == 1 and len(lang.calls) == 2
    got = lang.remote_.pushed[-1][1][0]["fields"]["i18n"]
    assert got["de"]["Mix well."] == "Gut vermengen." and got["de"]["Salt"] == "Salz"
    # a stale entry is dropped when writing
    stale = {"ing:5": rec({"name": "Salt", "i18n": {"en": {"Old": "Old"}, "de": {"Old": "Alt"}}})}
    lang.fresh = lambda col: stale
    assert lang.run_col("food", stale) == 1
    assert lang.remote_.pushed[-1][1][0]["fields"]["i18n"] == {"en": {"Salt": "Salt"}, "de": {"Salt": "Salz"}}

    # ── a bad answer: nothing written, backoff, later again ──
    lang = Lang(tempfile.mkdtemp(prefix="pshell-foodlang-test-"))
    fresh = {"ing:1": rec({"name": "Butter"}), "ing:2": rec({"name": "Cheese"})}
    lang.fresh = lambda col: fresh
    lang.mode = "bad"
    assert lang.run_col("food", fresh) == 0 and lang.remote_.pushed == [] and len(lang.calls) == 1
    assert lang.run_col("food", fresh) == 0 and len(lang.calls) == 1, "backoff"
    lang.t += foodlang.BACKOFF + 1
    lang.mode = "partial"
    assert lang.run_col("food", fresh) == 0 and len(lang.calls) == 2 and lang.remote_.pushed == []
    assert not os.path.exists(lang.cache_file)
    lang.t += 2 * foodlang.BACKOFF + 1
    lang.mode = "ok"
    assert lang.run_col("food", fresh) == 2 and len(lang.calls) == 3

    # ── the daily cap ──
    lang = Lang(tempfile.mkdtemp(prefix="pshell-foodlang-test-"), daily=1)
    many = {f"ing:{i}": rec({"name": f"Thing {i}"}) for i in range(160)}
    lang.fresh = lambda col: many
    assert lang.run_col("food", many) == 150 and len(lang.calls) == 1
    lang.t += 1
    lang.run_col("food", many)
    assert len(lang.calls) == 1

    # ── no Claude Code here: nothing is asked, nothing written ──
    lang = Lang(tempfile.mkdtemp(prefix="pshell-foodlang-test-"))
    lang.have = False
    lang.fresh = lambda col: fresh
    assert lang.run_col("food", fresh) == 0 and lang.calls == []


if __name__ == "__main__":
    units()
    flow()
    print("ok")
