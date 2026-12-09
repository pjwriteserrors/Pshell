#!/usr/bin/env python3
"""The collection `music` (adapters.Music) against pcore in-process: two PCs
with their own ~/Music/Playlists and song.json, and a phone that speaks
pcore's API like the Music app. Run with the venv's python:

    ~/.local/share/pshell/sync-venv/bin/python scripts/sync/test_music.py

- a playlist made on a PC (no id in the file) goes out as `p:<hash of the
  file name>` with its NAS songs; lines outside the NAS mount stay local
- the phone's playlist lands as <name>.m3u8 with the songs below the mount,
  renamed and changed with it; deleted on the phone: to the trash here
- a playlist file deleted on a PC goes everywhere
- the PC's recognized song (song.json) goes out once as `f:<hash>` (the
  phone's id), stays when song.json moves on, and is not sent again once
  the phone deleted it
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
        self.lists = os.path.join(root, "Music", "Playlists")
        self.mount = os.path.join(root, "NAS")
        os.makedirs(self.state, exist_ok=True)
        self.remote = Remote([base], token, timeout=10)
        self.store = engine_mod.Store(os.path.join(root, "sync.db"))
        self.adapter = adapters.Music(self.lists, self.state, self.store, mount=self.mount)
        self.engine = engine_mod.Engine(self.store, self.adapter, self.remote, hlc.Clock(name))

    async def round(self):
        return await asyncio.to_thread(self.engine.round)

    def lists_here(self):
        try:
            return sorted(name for name in os.listdir(self.lists) if name.endswith(".m3u8"))
        except OSError:
            return []

    def text(self, name):
        with open(os.path.join(self.lists, name), encoding="utf-8") as handle:
            return handle.read()


class Phone:
    def __init__(self, base, token):
        self.remote = Remote([base], token, timeout=10)
        self.clock = hlc.Clock("phone")

    def put(self, rid, fields):
        stamp = self.clock.now()
        return self.remote.call("POST", "/api/sync/music", {"records": [{"id": rid, "fields": fields, "clocks": {k: stamp for k in fields}}]})

    def all(self):
        found, since = {}, 0
        while True:
            page = self.remote.call("GET", f"/api/sync/music?since={since}")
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
    # the Music app's ids (MusicTest.kt has the same)
    assert adapters.found_id("Night Drive", "The Motels") == adapters.found_id(" night drive ", "the motels")
    assert adapters.found_id("Night Drive", "The Motels") == "f:2e3a6d803a3d850e", adapters.found_id("Night Drive", "The Motels")


async def flow():
    units()
    core = await Core().start()
    core.add_user("lu", "lu password 1", "admin")
    admin = Client(core.base)
    tmp = tempfile.mkdtemp(prefix="pshell-music-test-")
    try:
        await admin.login("lu", "lu password 1")
        pc = Pc("pc", core.base, await device(admin, "pc"), os.path.join(tmp, "pc"))
        lap = Pc("laptop", core.base, await device(admin, "laptop"), os.path.join(tmp, "laptop"))
        phone = Phone(core.base, await device(admin, "phone", "phone"))

        # ── a playlist made on the PC ──
        os.makedirs(pc.lists)
        with open(os.path.join(pc.lists, "Running.m3u8"), "w", encoding="utf-8") as handle:
            handle.write(f"#EXTM3U\n#EXTINF:245,Aurora Lane - Paper Moon\n{pc.mount}/Songs/Blue Hour/02 Paper Moon.flac\n"
                         f"/home/someone/local.mp3\nfile://{pc.mount}/Songs/Night%20Drive.mp3\n")
        await pc.round()
        records = await asyncio.to_thread(phone.all)
        lists = {rid: f for rid, f in records.items() if f.get("kind") == "p"}
        assert len(lists) == 1, records
        rid, running = next(iter(lists.items()))
        assert rid.startswith("p:") and running == {"kind": "p", "name": "Running",
                                                     "songs": ["/Songs/Blue Hour/02 Paper Moon.flac", "/Songs/Night Drive.mp3"]}, running
        await lap.round()
        assert lap.lists_here() == ["Running.m3u8"]
        text = lap.text("Running.m3u8")
        assert f"#PSHELL:{rid}" in text and f"{lap.mount}/Songs/Night Drive.mp3" in text and "local.mp3" not in text, text

        # ── the phone's playlist, renamed and changed with it ──
        await asyncio.to_thread(phone.put, "p:phone0001", {"kind": "p", "name": "Car / Night", "songs": ["/Songs/Night Drive.mp3"], "updated": 5})
        await pc.round()
        assert pc.lists_here() == ["Car Night.m3u8", "Running.m3u8"], pc.lists_here()
        await asyncio.to_thread(phone.put, "p:phone0001", {"name": "Car", "songs": ["/Songs/Night Drive.mp3", "/Songs/Blue Hour/01 Morning Static.flac"]})
        await pc.round()
        assert pc.lists_here() == ["Car.m3u8", "Running.m3u8"], pc.lists_here()
        assert pc.text("Car.m3u8").endswith(f"{pc.mount}/Songs/Blue Hour/01 Morning Static.flac\n")
        # the PC's own line outside the NAS stays in its file when the phone changes the list
        await asyncio.to_thread(phone.put, rid, {"songs": ["/Songs/Night Drive.mp3"]})
        await pc.round()
        assert pc.text("Running.m3u8").endswith("/home/someone/local.mp3\n"), pc.text("Running.m3u8")
        assert (await asyncio.to_thread(phone.all))["p:phone0001"]["updated"] == 5

        # ── deleted on the phone: to the trash here; deleted on a PC: everywhere ──
        await asyncio.to_thread(phone.put, "p:phone0001", {"_deleted": True})
        await pc.round()
        assert pc.lists_here() == ["Running.m3u8"]
        await lap.round()
        os.remove(os.path.join(lap.lists, "Running.m3u8"))
        await lap.round()
        await pc.round()
        assert pc.lists_here() == [] and not [r for r, f in (await asyncio.to_thread(phone.all)).items() if f.get("kind") == "p"]

        # ── found songs: the PC's once, kept, never sent again after the phone let it go ──
        with open(os.path.join(pc.state, "song.json"), "w", encoding="utf-8") as handle:
            json.dump({"title": "Night Drive", "artist": "The Motels", "album": "Nights", "cover": "https://x/c.jpg", "links": []}, handle)
        await pc.round()
        found = adapters.found_id("Night Drive", "The Motels")
        records = await asyncio.to_thread(phone.all)
        assert records[found]["title"] == "Night Drive" and records[found]["where"] and records[found]["at"] > 0, records
        await asyncio.to_thread(phone.put, adapters.found_id("Sunday Papers", "Lowtide"),
                                {"kind": "f", "title": "Sunday Papers", "artist": "Lowtide", "album": "", "cover": "", "at": 1, "where": "phone", "path": ""})
        with open(os.path.join(pc.state, "song.json"), "w", encoding="utf-8") as handle:
            json.dump({}, handle)
        await pc.round()
        await pc.round()
        records = await asyncio.to_thread(phone.all)
        assert found in records and adapters.found_id("Sunday Papers", "Lowtide") in records
        await asyncio.to_thread(phone.put, found, {"_deleted": True})
        await pc.round()
        await pc.round()
        assert found not in await asyncio.to_thread(phone.all)

        # ── a quiet round leaves the files alone ──
        await asyncio.to_thread(phone.put, "p:phone0002", {"kind": "p", "name": "Calm", "songs": ["/Songs/a.mp3"]})
        await lap.round()
        path = os.path.join(lap.lists, "Calm.m3u8")
        before = os.stat(path).st_mtime_ns
        await lap.round()
        await lap.round()
        assert os.stat(path).st_mtime_ns == before
    finally:
        await admin.close()
        await core.stop()


if __name__ == "__main__":
    run(flow)
