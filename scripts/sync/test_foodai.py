#!/usr/bin/env python3
"""The food requests of the Health app (foodai.py) against pcore in-process,
with a fake ai_run.py (no Claude, no network). Run with the venv's python:

    ~/.local/share/pshell/sync-venv/bin/python scripts/sync/test_foodai.py

- the answer is parsed strictly: fences, totals from the ingredients, no
  portions for a sandwich, refusals and garbage fail
- waiting requests and stale claims are taken, a fresh claim is not
- the photo goes to Claude as an image, `result` and `state: done` come
  back, the photo is dropped; a failure is `state: failed` with `error`
- two PCs claiming at once: the later claim wins, the other PC leaves it
- no Claude Code on the PC: nothing is touched
- the collection `food` goes with scope household; `training` and `food` are
  kept as local copies (adapters.Mirror)
"""
import asyncio
import json
import os
import sys
import tempfile
import threading
import time

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
sys.path.insert(0, os.path.join(HERE, "..", "..", "pcore", "server", "tests"))

import adapters  # noqa: E402
import engine as engine_mod  # noqa: E402
import foodai  # noqa: E402
import hlc  # noqa: E402
from daemon import Remote  # noqa: E402

from common import Client, Core, run  # noqa: E402

FAKE = r'''#!/usr/bin/env python3
import json, os, sys
mode = os.environ.get("FAKE_AI", "ok")
command = sys.argv[1]
if command == "models":
    print(json.dumps({"host": os.environ.get("FAKE_HOST", "pc"), "claude": mode != "none", "codex": False, "tools": []}))
elif command == "default":
    print(json.dumps({"provider": "claude", "model": "opus", "pc": "", "fallback": False}))
elif command == "complete":
    request = json.load(sys.stdin)
    with open(os.environ["FAKE_LOG"], "a") as handle:
        handle.write(json.dumps(request) + "\n")
    said = request["messages"][-1]["content"]
    if "stone" in said:
        print(json.dumps({"text": '{"error": "No food in the photo"}'}))
    elif "sandwich" in said:
        print(json.dumps({"text": "```json\n" + json.dumps({"name": "Cheese sandwich", "ingredients": [
            {"name": "Bread", "grams": 80, "nutrients": {"kcal": 200, "protein": 7}},
            {"name": "Cheese", "grams": 30, "nutrients": {"kcal": 120, "protein": 8}}], "nutrients": {"fat": 9}, "portions": []}) + "\n```"}))
    else:
        print(json.dumps({"text": json.dumps({"name": "Chili", "ingredients": [{"name": "Beans", "grams": 150, "nutrients": {"kcal": 180}}],
                                              "nutrients": {"kcal": 450, "protein": 25, "salt": 2.1, "made_up": 5},
                                              "portions": [{"name": "Small bowl", "factor": 0.6}, {"name": "Big bowl", "factor": 1.3}]})}))
'''


def units():
    result = foodai.parse('```json\n{"name": "Toast", "ingredients": [{"name": "Bread", "grams": 40, "nutrients": {"kcal": 100, "fat": 1}},'
                          ' {"name": "Butter", "grams": 10, "nutrients": {"kcal": 72}}], "nutrients": {"protein": 3}, "portions": []}\n```')
    assert result["nutrients"] == {"kcal": 172, "protein": 3}, result      # fat: not every ingredient has it
    assert result["portions"] == [] and len(result["ingredients"]) == 2
    for bad in ("I think it is soup", '{"error": "No food"}', '{"name": "Soup", "nutrients": {"bogus": 1}}', "[1, 2]"):
        try:
            foodai.parse(bad)
        except foodai.Failed:
            continue
        raise AssertionError(bad)
    assert foodai.parse('{"name": "X", "nutrients": {"kcal": -5, "protein": "12"}}')["nutrients"] == {"protein": 12}
    # both languages: the prompts ask for them; a complete i18n is kept, a partial one dropped
    assert "i18n" in foodai.prompt() and "every ingredient name" in foodai.prompt() and "i18n" in foodai.prompt(foodai.FACTS_PROMPT)
    both = {"en": {"Toast": "Toast", "Bread": "Bread", "Butter": "Butter"}, "de": {"Toast": "Toast", "Bread": "Brot", "Butter": "Butter"}}
    base = '{"name": "Toast", "ingredients": [{"name": "Bread", "grams": 40}, {"name": "Butter", "grams": 10}], "nutrients": {"kcal": 172}, "i18n": %s}'
    assert foodai.parse(base % json.dumps(both))["i18n"] == both
    assert "i18n" not in foodai.parse(base % json.dumps({"en": both["en"], "de": {"Toast": "Toast"}}))
    assert "i18n" not in foodai.parse(base % '"x"') and "i18n" not in result
    now = 10000
    records = {"aq:a": ({"state": "waiting"}, {}), "aq:b": ({"state": "working", "claimed": now - 700}, {}),
               "aq:c": ({"state": "working", "claimed": now - 10}, {}), "aq:d": ({"state": "done"}, {}),
               "aq:e": ({"state": "waiting", "_deleted": True}, {}), "plan": ({"state": "waiting"}, {})}
    assert foodai.waiting(records, now) == ["aq:a", "aq:b"]
    assert foodai.waiting(records, now, {"aq:a": now + 1}) == ["aq:b"]
    assert all(key in foodai.prompt() for key in foodai.NUTRIENTS)
    facts()
    found = {a.col: a for a in adapters.for_collections(["training", "food"], state="/tmp/x")}
    assert found["food"].scope == "household" and found["training"].scope == "user"


def facts():
    """a scanned product without values: the label read, or an estimate from the name"""
    class Stub(foodai.FoodAi):
        def __init__(self):
            self.sent = []

        def model(self):
            return "sonnet"

        def ai(self, command, request=None, timeout=30):
            self.sent.append(request)
            return {"text": '{"name": "Granatapfel", "nutrients": {"kcal": 83, "protein": 1.7, "carbs": 18.7, "fat": 1.2}}'}

    stub = Stub()
    got = stub.answer({"kind": "facts", "text": "Granatapfel · barcode 8717428075801", "photo": "/9j/AA"})
    assert got["nutrients"] == {"kcal": 83, "protein": 1.7, "carbs": 18.7, "fat": 1.2} and got["name"] == "Granatapfel", got
    system, user = stub.sent[0]["messages"]
    assert "per 100 g" in system["content"] and "nutrition table" in user["content"] and user["images"] == ["/9j/AA"], user
    stub.answer({"kind": "facts", "text": "Granatapfel"})
    user = stub.sent[1]["messages"][1]
    assert user["content"].startswith("Estimate") and "images" not in user, user
    # the phone's text goes along as data; half a label is no answer
    stub.answer({"kind": "facts", "text": "X", "photo": "/9j/AA", "ocr": "Energie 1506 kJ / 360 kcal"})
    assert "360 kcal" in stub.sent[2]["messages"][1]["content"]
    half = Stub()
    half.ai = lambda command, request=None, timeout=30: {"text": '{"name": "X", "nutrients": {"kcal": 360}}'}
    try:
        half.answer({"kind": "facts", "text": "X", "photo": "/9j/AA"})
        raise AssertionError("half a label taken")
    except foodai.Failed as error:
        assert str(error) == "Could not read the label"
    stub.sent.pop()
    # a food request keeps its own prompt
    stub.answer({"text": "Toast"})
    assert "per 100 g" not in stub.sent[2]["messages"][0]["content"]


async def device(admin, name, kind="pc"):
    status, made = await admin.post("/api/devices", {"name": name, "kind": kind, "scopes": {"nas": ["files"]}})
    assert status == 200, made
    return made["token"]


class Pc:
    def __init__(self, name, base, token, root, fake, wall=None):
        self.remote = Remote([base], token, timeout=10)
        self.store = engine_mod.Store(os.path.join(root, "sync.db"))
        self.state = root
        self.adapter = adapters.Mirror("training", root)
        self.clock = hlc.Clock(name, wall=wall)
        self.engine = engine_mod.Engine(self.store, self.adapter, self.remote, self.clock)
        self.logs = []
        self.ai = foodai.FoodAi(self.remote, self.clock, ai_run=fake, log=lambda *a: self.logs.append(a), settle=0)

    async def round(self):
        await asyncio.to_thread(self.engine.round)

    async def answer(self):
        await self.round()
        return await asyncio.to_thread(self.ai.run_once, self.store.records("training"))


def records(remote, col="training"):
    found, since = {}, 0
    while True:
        page = remote.pull(col, since)
        for item in page["records"]:
            found[item["id"]] = item["fields"]
        since = page["cursor"]
        if not page["more"]:
            return found


async def flow():
    units()
    core = await Core().start()
    core.add_user("lu", "lu password 1", "admin")
    admin = Client(core.base)
    tmp = tempfile.mkdtemp(prefix="pshell-foodai-test-")
    fake = os.path.join(tmp, "ai_run.py")
    with open(fake, "w") as handle:
        handle.write(FAKE)
    os.environ.update(FAKE_LOG=os.path.join(tmp, "ai.log"), FAKE_HOST="pc", FAKE_AI="ok")
    try:
        await admin.login("lu", "lu password 1")
        pc = Pc("pc", core.base, await device(admin, "pc"), os.path.join(tmp, "pc"), fake)
        phone = Remote([core.base], await device(admin, "phone", "phone"), timeout=10)
        now = int(time.time())
        stamp = hlc.Clock("phone").now
        photo = "/9j/" + "A" * 400

        def ask(rid, **fields):
            s = stamp()
            phone.push("training", [{"id": rid, "fields": fields, "clocks": {k: s for k in fields}}], [])

        await asyncio.to_thread(ask, "aq:1", photo=photo, state="waiting")
        await asyncio.to_thread(ask, "aq:2", text="A cheese sandwich", state="waiting")
        await asyncio.to_thread(ask, "aq:3", text="a stone", photo=photo, state="working", pc="gone", claimed=now - 900)
        await asyncio.to_thread(ask, "aq:4", text="Soup", state="working", pc="laptop", claimed=now - 5)

        # ── no Claude Code here: nothing happens ──
        os.environ["FAKE_AI"] = "none"
        assert await pc.answer() == 0
        assert (await asyncio.to_thread(records, phone))["aq:1"]["state"] == "waiting"
        os.environ["FAKE_AI"] = "ok"
        pc.ai.have = None

        # ── waiting and stale ones answered ──
        assert await pc.answer() == 3, pc.logs
        got = await asyncio.to_thread(records, phone)
        one = got["aq:1"]
        assert one["state"] == "done" and one["pc"] == "pc" and one["photo"] is None and one["error"] == "", one
        assert one["result"]["name"] == "Chili" and one["result"]["nutrients"] == {"kcal": 450, "protein": 25, "salt": 2.1}, one
        assert [p["name"] for p in one["result"]["portions"]] == ["Small bowl", "Big bowl"]
        two = got["aq:2"]["result"]
        assert two["portions"] == [] and two["nutrients"] == {"fat": 9, "kcal": 320, "protein": 15}, two
        assert got["aq:3"]["state"] == "failed" and got["aq:3"]["error"] == "No food in the photo" and got["aq:3"]["photo"] is None, got["aq:3"]
        assert got["aq:4"]["state"] == "working" and got["aq:4"]["pc"] == "laptop" and "result" not in got["aq:4"]
        with open(os.environ["FAKE_LOG"]) as handle:
            asked = [json.loads(line) for line in handle]
        assert len(asked) == 3 and all(r["provider"] == "claude" and r["model"] == "opus" for r in asked)
        by_text = {r["messages"][-1]["content"]: r for r in asked}
        image = next(r for r in asked if "images" in r["messages"][-1])
        assert image["messages"][-1]["images"] == [photo] and image["messages"][0]["role"] == "system"
        assert "A cheese sandwich" in by_text and "images" not in by_text["A cheese sandwich"]["messages"][-1]

        # nothing left: a round does not ask again; the local copy has no photos
        assert await pc.answer() == 0
        with open(os.path.join(tmp, "pc", "sync", "training.json")) as handle:
            copy = json.load(handle)
        assert copy["aq:1"]["state"] == "done" and all("photo" not in r for r in copy.values()), copy

        # ── two PCs at once: the later claim wins ──
        os.environ["FAKE_HOST"] = "laptop"
        lap = Pc("laptop", core.base, await device(admin, "laptop"), os.path.join(tmp, "laptop"), fake,
                 wall=lambda: int(time.time() * 1000) + 60000)
        lap.ai.claude()
        await asyncio.to_thread(ask, "aq:5", text="Soup", state="waiting")
        await pc.round()
        pc.ai.settle = 0.6

        def late():
            time.sleep(0.2)
            lap.ai.write("aq:5", {"state": "working", "pc": "laptop", "claimed": int(time.time())})
        other = threading.Thread(target=late)
        other.start()
        assert await asyncio.to_thread(pc.ai.claim, "aq:5") is False
        other.join()
        assert (await asyncio.to_thread(records, phone))["aq:5"]["pc"] == "laptop"

        # ── food: scope household, the Mirror copy ──
        cook = Remote([core.base], await device(admin, "cook"), timeout=10)
        cook.scopes["food"] = "household"
        s = stamp()
        await asyncio.to_thread(cook.push, "food", [{"id": "ing:1", "fields": {"name": "Oats"}, "clocks": {"name": s}}], [])
        status, feed = await admin.get("/api/sync/food?scope=household")
        assert [r["id"] for r in feed["records"]] == ["ing:1"], feed
        assert (await admin.get("/api/sync/food"))[1]["records"] == []
        store = engine_mod.Store(os.path.join(tmp, "food.db"))
        mirror = adapters.Mirror("food", os.path.join(tmp, "food"), scope="household")
        await asyncio.to_thread(engine_mod.Engine(store, mirror, cook, hlc.Clock("cook")).round)
        with open(os.path.join(tmp, "food", "sync", "food.json")) as handle:
            assert json.load(handle) == {"ing:1": {"name": "Oats"}}
    finally:
        await admin.close()
        await core.stop()


if __name__ == "__main__":
    run(flow)
