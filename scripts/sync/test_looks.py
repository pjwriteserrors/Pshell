#!/usr/bin/env python3
"""The collection `looks` (adapters.Looks) against pcore in-process: two PCs
whose look (scripts/look.py current) is faked, and a phone that reads it like
the System app. Run with the venv's python:

    ~/.local/share/pshell/sync-venv/bin/python scripts/sync/test_looks.py

- each PC's look goes out as `look:<host>` with `at`
- a round without a change of the look leaves `at` alone; a change moves it
- a PC leaves the other PC's record as it is
- look.py itself answers with every field, fast
"""
import asyncio
import json
import os
import subprocess
import sys
import tempfile
import time

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
sys.path.insert(0, os.path.join(HERE, "..", "..", "pcore", "server", "tests"))

import adapters  # noqa: E402
import engine as engine_mod  # noqa: E402
import hlc  # noqa: E402
from daemon import Remote  # noqa: E402

from common import Client, Core, run  # noqa: E402

FIELDS = {"device", "wallpaper", "wallpaperName", "theme", "themeName", "backend", "palette", "style", "combination", "motion",
          "branch", "icons", "cursor", "cursorSize", "background", "foreground", "colors"}


def look(**changes):
    base = {"wallpaper": "/home/lu/Pictures/Wallpapers/Space/space.png", "wallpaperName": "space.png",
            "theme": "/home/lu/Pictures/Wallpapers/Space", "themeName": "Space", "backend": "pshell", "palette": "pro",
            "style": "dark", "combination": "", "motion": "style:unfold", "branch": "main", "icons": "Papirus-Wal",
            "cursor": "Pshell", "cursorSize": 22, "background": "#101010", "foreground": "#eeeeee", "colors": ["#336699"] * 16}
    return dict(base, **changes)


class Pc:
    def __init__(self, name, base, token, root):
        self.look = look(device=name)
        self.remote = Remote([base], token, timeout=10)
        self.store = engine_mod.Store(os.path.join(root, "sync.db"))
        self.adapter = adapters.Looks(self.store, name=name, source=lambda: dict(self.look), files=[])
        self.engine = engine_mod.Engine(self.store, self.adapter, self.remote, hlc.Clock(name))

    async def round(self):
        await asyncio.to_thread(self.engine.round)


class Phone:
    def __init__(self, base, token):
        self.remote = Remote([base], token, timeout=10)

    def all(self):
        found, since = {}, 0
        while True:
            page = self.remote.call("GET", f"/api/sync/looks?since={since}")
            for item in page["records"]:
                found[item["id"]] = item["fields"]
            since = page["cursor"]
            if not page["more"]:
                return {rid: f for rid, f in found.items() if not f.get("_deleted")}


async def device(admin, name, kind="pc"):
    status, made = await admin.post("/api/devices", {"name": name, "kind": kind, "scopes": {"nas": ["files"]}})
    assert status == 200, made
    return made["token"]


def units():
    started = time.monotonic()
    out = subprocess.run([sys.executable, os.path.join(HERE, "..", "look.py"), "current"], capture_output=True, text=True, timeout=10)
    assert time.monotonic() - started < 2, "look.py is slow"
    data = json.loads(out.stdout)
    assert FIELDS <= set(data), FIELDS - set(data)
    assert isinstance(data["colors"], list) and isinstance(data["cursorSize"], int)
    assert adapters.Looks(None, name="pc", source=lambda: None, files=[]).read() is None
    assert [a.col for a in adapters.for_collections(["looks"], state="/tmp/x")] == ["looks"]


async def flow():
    units()
    core = await Core().start()
    core.add_user("lu", "lu password 1", "admin")
    admin = Client(core.base)
    tmp = tempfile.mkdtemp(prefix="pshell-looks-test-")
    try:
        await admin.login("lu", "lu password 1")
        pc = Pc("pc", core.base, await device(admin, "pc"), os.path.join(tmp, "pc"))
        lap = Pc("laptop", core.base, await device(admin, "laptop"), os.path.join(tmp, "laptop"))
        phone = Phone(core.base, await device(admin, "phone", "phone"))

        # ── each PC's own record ──
        await pc.round()
        await lap.round()
        await pc.round()
        looks = await asyncio.to_thread(phone.all)
        assert set(looks) == {"look:pc", "look:laptop"}, looks
        assert looks["look:pc"]["device"] == "pc" and looks["look:pc"]["themeName"] == "Space", looks
        first = looks["look:pc"]["at"]
        assert first > 0

        # ── nothing changed: `at` stays ──
        await asyncio.sleep(0.01)
        await pc.round()
        await pc.round()
        assert (await asyncio.to_thread(phone.all))["look:pc"]["at"] == first

        # ── the laptop changes its look: only its record moves ──
        lap.look = look(device="laptop", themeName="Plane", theme="/home/pj/Pictures/Wallpapers/Plane", motion="shader:ripple")
        await lap.round()
        await pc.round()
        looks = await asyncio.to_thread(phone.all)
        assert looks["look:laptop"]["themeName"] == "Plane" and looks["look:laptop"]["at"] > first, looks
        assert looks["look:pc"]["at"] == first and looks["look:pc"]["themeName"] == "Space"
        assert pc.store.seen("looks")["look:laptop"][0]["motion"] == "shader:ripple"
    finally:
        await admin.close()
        await core.stop()


if __name__ == "__main__":
    run(flow)
