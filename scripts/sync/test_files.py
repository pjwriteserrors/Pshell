#!/usr/bin/env python3
"""The collection `files` (adapters.FileLibraryShared) against pcore
in-process: two PCs with their own files.json (different homes) and a phone
that speaks pcore's API like the Files app. Run with the venv's python:

    ~/.local/share/pshell/sync-venv/bin/python scripts/sync/test_files.py

- tags, collections, favourites and tagged paths go out, paths below the
  home as `~/…`
- the phone's come in, under the other PC's home; the file manager's other
  keys (views, history, notes) stay where they are and never go out
- a tag removed on one PC is gone on the other, untagging drops the record
- the favourites' order is kept
- a round without changes leaves the file alone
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
    def __init__(self, name, base, token, root, home):
        self.state = os.path.join(root, "state")
        os.makedirs(self.state, exist_ok=True)
        self.home = home
        self.remote = Remote([base], token, timeout=10)
        self.store = engine_mod.Store(os.path.join(root, "sync.db"))
        self.engine = engine_mod.Engine(self.store, adapters.FileLibraryShared(self.state, home), self.remote, hlc.Clock(name))

    async def round(self):
        await asyncio.to_thread(self.engine.round)

    def file(self):
        with open(os.path.join(self.state, "files.json"), encoding="utf-8") as handle:
            return json.load(handle)

    def put(self, data):
        with open(os.path.join(self.state, "files.json"), "w", encoding="utf-8") as handle:
            json.dump(data, handle, indent="\t")


class Phone:
    def __init__(self, base, token):
        self.remote = Remote([base], token, timeout=10)
        self.clock = hlc.Clock("phone")

    def put(self, rid, fields):
        stamp = self.clock.now()
        return self.remote.call("POST", "/api/sync/files", {"records": [{"id": rid, "fields": fields, "clocks": {k: stamp for k in fields}}]})

    def all(self):
        found, since = {}, 0
        while True:
            page = self.remote.call("GET", f"/api/sync/files?since={since}")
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
    shared = adapters.FileLibraryShared("/tmp/x", "/home/lu")
    assert shared.portable("/home/lu/Work/Kunden") == "~/Work/Kunden"
    assert shared.portable("/home/lu") == "~"
    assert shared.portable("/home/lucas/x") == "/home/lucas/x"
    assert shared.portable("/mnt/nas/a") == "/mnt/nas/a"
    assert adapters.FileLibraryShared("/tmp/x", "/home/pj").local("~/Work") == "/home/pj/Work"
    assert shared.rid("t", "t1abc") == "t:t1abc"
    assert shared.rid("t", "a b").startswith("t:") and " " not in shared.rid("t", "a b")
    assert set(adapters.for_collections(["files"], home="/home/lu", state="/tmp/x")[0].read() or {}) == set()


async def flow():
    units()
    core = await Core().start()
    core.add_user("lu", "lu password 1", "admin")
    admin = Client(core.base)
    tmp = tempfile.mkdtemp(prefix="pshell-files-test-")
    try:
        await admin.login("lu", "lu password 1")
        pc = Pc("pc", core.base, await device(admin, "pc"), os.path.join(tmp, "pc"), "/home/lu")
        lap = Pc("laptop", core.base, await device(admin, "laptop"), os.path.join(tmp, "laptop"), "/home/pj")
        phone = Phone(core.base, await device(admin, "phone", "phone"))

        # ── the PC's go out ──
        pc.put({
            "favorites": ["/home/lu/Work/Kunden", "/home/lu/Documents"],
            "tags": [{"id": "important", "name": "Important", "color": "danger"}, {"id": "t1", "name": "Taxes", "color": "warning"}],
            "tagged": {"/home/lu/Documents/Mietvertrag 2026.pdf": ["t1", "important"], "/home/lu/empty": []},
            "collections": [{"id": "c1", "name": "Flat move", "icon": "home_city_outline", "paths": ["/home/lu/Documents/Mietvertrag 2026.pdf"]}],
            "view": {"mode": "list"}, "opened": [{"path": "/home/lu/a.png", "at": 1}], "notes": {"/home/lu/a.png": "mine"}, "version": 2})
        await pc.round()
        shared = await asyncio.to_thread(phone.all)
        assert shared["t:t1"] == {"kind": "tag", "id": "t1", "name": "Taxes", "color": "warning"}, shared
        assert shared["c:c1"]["paths"] == ["~/Documents/Mietvertrag 2026.pdf"], shared
        tagged = shared[adapters.short_id("g", "~/Documents/Mietvertrag 2026.pdf")]
        assert tagged["tags"] == ["t1", "important"], tagged
        assert shared[adapters.short_id("f", "~/Work/Kunden")]["order"] == 0
        assert not any(f["kind"] == "tagged" and f["path"] == "~/empty" for f in shared.values())
        assert "mine" not in json.dumps(shared) and "a.png" not in json.dumps(shared) and "list" not in json.dumps(shared)

        # ── the laptop takes them under its own home, the phone adds ──
        lap.put({"view": {"mode": "grid"}, "opened": [{"path": "/home/pj/b.txt", "at": 2}]})
        await lap.round()
        got = lap.file()
        assert got["favorites"] == ["/home/pj/Work/Kunden", "/home/pj/Documents"], got
        assert got["tagged"] == {"/home/pj/Documents/Mietvertrag 2026.pdf": ["t1", "important"]}, got
        assert got["collections"][0]["paths"] == ["/home/pj/Documents/Mietvertrag 2026.pdf"] and got["collections"][0]["icon"] == "home_city_outline"
        assert got["view"] == {"mode": "grid"} and got["opened"][0]["path"] == "/home/pj/b.txt"
        await asyncio.to_thread(phone.put, "t:t2", {"kind": "tag", "id": "t2", "name": "To print", "color": "success"})
        await asyncio.to_thread(phone.put, adapters.short_id("g", "~/Pictures/scan.pdf"), {"kind": "tagged", "path": "~/Pictures/scan.pdf", "tags": ["t2"]})
        await asyncio.to_thread(phone.put, "c:c1", {"paths": ["~/Documents/Mietvertrag 2026.pdf", "~/Pictures/scan.pdf"]})
        await pc.round()
        await lap.round()
        mine = pc.file()
        assert [t["name"] for t in mine["tags"]] == ["Important", "Taxes", "To print"], mine["tags"]
        assert mine["tagged"]["/home/lu/Pictures/scan.pdf"] == ["t2"]
        assert mine["collections"][0]["paths"][1] == "/home/lu/Pictures/scan.pdf"
        assert mine["notes"] == {"/home/lu/a.png": "mine"} and mine["view"] == {"mode": "list"}
        assert lap.file()["tagged"]["/home/pj/Pictures/scan.pdf"] == ["t2"]

        # ── removed on the laptop: gone on the PC; order of favourites ──
        data = lap.file()
        data["tags"] = [t for t in data["tags"] if t["id"] != "t1"]
        data["tagged"] = {p: [t for t in tags if t != "t1"] for p, tags in data["tagged"].items()}
        data["tagged"] = {p: tags for p, tags in data["tagged"].items() if tags}
        del data["tagged"]["/home/pj/Pictures/scan.pdf"]
        data["favorites"] = ["/home/pj/Documents", "/home/pj/Work/Kunden"]
        lap.put(data)
        await lap.round()
        await pc.round()
        mine = pc.file()
        assert [t["id"] for t in mine["tags"]] == ["important", "t2"], mine["tags"]
        assert mine["tagged"] == {"/home/lu/Documents/Mietvertrag 2026.pdf": ["important"]}, mine["tagged"]
        assert mine["favorites"] == ["/home/lu/Documents", "/home/lu/Work/Kunden"], mine["favorites"]

        # ── a quiet round leaves the file alone ──
        await pc.round()
        path = os.path.join(pc.state, "files.json")
        before = os.stat(path).st_mtime_ns
        await pc.round()
        await pc.round()
        assert os.stat(path).st_mtime_ns == before
    finally:
        await admin.close()
        await core.stop()


if __name__ == "__main__":
    run(flow)
