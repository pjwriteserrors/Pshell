#!/usr/bin/env python3
"""The collection `words` (adapters.Words) against pcore in-process: two PCs
with their own dictionary.json / translations.json and a phone that speaks
pcore's API like the Words app. Run with the venv's python:

    ~/.local/share/pshell/sync-venv/bin/python scripts/sync/test_words.py

- the ids are the phone's (`d:` of the word, `t:` of text and target)
- a PC's lookups and translations go out, the phone's come in, newest first,
  `recent` follows the history, other keys of dictionary.json stay
- the same word again elsewhere: one record, the later `at`
- what a service drops from its file goes everywhere
- a round without changes leaves the files alone
"""
import asyncio
import json
import os
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
sys.path.insert(0, os.path.join(HERE, "..", "..", "pcore", "server", "tests"))

import adapters  # noqa: E402
import engine as engine_mod  # noqa: E402
import hlc  # noqa: E402
from daemon import Remote  # noqa: E402

from common import Client, Core, run  # noqa: E402


class Pc:
    def __init__(self, name, base, token, root):
        self.state = os.path.join(root, "state")
        os.makedirs(self.state, exist_ok=True)
        self.remote = Remote([base], token, timeout=10)
        self.store = engine_mod.Store(os.path.join(root, "sync.db"))
        self.adapter = adapters.Words(self.state)
        self.engine = engine_mod.Engine(self.store, self.adapter, self.remote, hlc.Clock(name))

    async def round(self):
        return await asyncio.to_thread(self.engine.round)

    def file(self, name):
        with open(os.path.join(self.state, name), encoding="utf-8") as handle:
            return json.load(handle)

    def put(self, name, data):
        with open(os.path.join(self.state, name), "w", encoding="utf-8") as handle:
            json.dump(data, handle)


class Phone:
    def __init__(self, base, token):
        self.remote = Remote([base], token, timeout=10)
        self.clock = hlc.Clock("phone")

    def put(self, rid, fields):
        stamp = self.clock.now()
        return self.remote.call("POST", "/api/sync/words", {"records": [{"id": rid, "fields": fields, "clocks": {k: stamp for k in fields}}]})

    def all(self):
        found, since = {}, 0
        while True:
            page = self.remote.call("GET", f"/api/sync/words?since={since}")
            for item in page["records"]:
                found[item["id"]] = item["fields"]
                for stamp in item["clocks"].values():
                    self.clock.observe(stamp)
            since = page["cursor"]
            if not page["more"]:
                return {rid: f for rid, f in found.items() if not f.get("_deleted")}


async def device(admin, name, kind="pc"):
    status, made = await admin.post("/api/devices", {"name": name, "kind": kind, "scopes": {"nas": ["files"]}})
    assert status == 200, made
    return made["token"]


def units():
    # the Words app's ids (WordsTest.kt has the same)
    assert adapters.word_id("Fernweh") == adapters.word_id(" fernweh ") == "d:e45522728840c735", adapters.word_id("Fernweh")
    assert adapters.translation_id("Kündigungsfrist", "en") == "t:df00df929ce39712", adapters.translation_id("Kündigungsfrist", "en")
    assert adapters.translation_id("Hallo", "en") != adapters.translation_id("Hallo", "fr")


async def flow():
    units()
    core = await Core().start()
    core.add_user("lu", "lu password 1", "admin")
    admin = Client(core.base)
    tmp = tempfile.mkdtemp(prefix="pshell-words-test-")
    try:
        await admin.login("lu", "lu password 1")
        pc = Pc("pc", core.base, await device(admin, "pc"), os.path.join(tmp, "pc"))
        lap = Pc("laptop", core.base, await device(admin, "laptop"), os.path.join(tmp, "laptop"))
        phone = Phone(core.base, await device(admin, "phone", "phone"))

        # ── the PC's history goes out ──
        pc.put("dictionary.json", {"recent": ["Kladde", "Fernweh"], "history": [
            {"word": "Kladde", "lang": "de", "gloss": "Notizbuch, Entwurf", "at": 2000},
            {"word": "Fernweh", "lang": "de", "gloss": "Sehnsucht nach fernen Ländern", "at": 1000}], "other": 1})
        pc.put("translations.json", {"history": [{"text": "Kündigungsfrist", "result": "notice period", "source": "de", "target": "en", "at": 1500}]})
        await pc.round()
        records = await asyncio.to_thread(phone.all)
        assert records[adapters.word_id("Fernweh")] == {"kind": "d", "word": "Fernweh", "lang": "de", "gloss": "Sehnsucht nach fernen Ländern", "at": 1000}, records
        assert records[adapters.translation_id("Kündigungsfrist", "en")]["result"] == "notice period", records

        # ── the phone's come in, newest first ──
        await asyncio.to_thread(phone.put, adapters.word_id("wanderlust"), {"kind": "d", "word": "wanderlust", "lang": "en", "gloss": "A strong desire to travel.", "at": 3000})
        await asyncio.to_thread(phone.put, adapters.translation_id("¿Dónde está la estación?", "de"),
                                {"kind": "t", "text": "¿Dónde está la estación?", "result": "Wo ist der Bahnhof?", "source": "es", "target": "de", "at": 3500})
        await pc.round()
        await lap.round()
        for dev in (pc, lap):
            looked = dev.file("dictionary.json")
            assert [item["word"] for item in looked["history"]] == ["wanderlust", "Kladde", "Fernweh"], looked
            assert looked["recent"] == ["wanderlust", "Kladde", "Fernweh"], looked
            assert [item["text"] for item in dev.file("translations.json")["history"]] == ["¿Dónde está la estación?", "Kündigungsfrist"]
        assert pc.file("dictionary.json")["other"] == 1

        # ── the same word on the laptop later: one record, the later time ──
        looked = lap.file("dictionary.json")
        looked["history"] = [{"word": "Fernweh", "lang": "de", "gloss": "Sehnsucht nach fernen Ländern", "at": 4000}] + \
            [item for item in looked["history"] if item["word"] != "Fernweh"]
        lap.put("dictionary.json", looked)
        await lap.round()
        await pc.round()
        assert [item["word"] for item in pc.file("dictionary.json")["history"]] == ["Fernweh", "wanderlust", "Kladde"]
        records = await asyncio.to_thread(phone.all)
        assert records[adapters.word_id("Fernweh")]["at"] == 4000 and len([r for r in records if r.startswith("d:")]) == 3

        # ── dropped on the PC (past the limit, or forgotten): gone everywhere ──
        looked = pc.file("dictionary.json")
        looked["history"] = [item for item in looked["history"] if item["word"] != "Kladde"]
        pc.put("dictionary.json", looked)
        await pc.round()
        await lap.round()
        records = await asyncio.to_thread(phone.all)
        assert adapters.word_id("Kladde") not in records
        assert "Kladde" not in [item["word"] for item in lap.file("dictionary.json")["history"]]

        # ── a quiet round leaves the files alone ──
        paths = [os.path.join(lap.state, name) for name in ("dictionary.json", "translations.json")]
        before = [os.stat(path).st_mtime_ns for path in paths]
        await lap.round()
        await lap.round()
        assert [os.stat(path).st_mtime_ns for path in paths] == before
    finally:
        await admin.close()
        await core.stop()


if __name__ == "__main__":
    run(flow)
