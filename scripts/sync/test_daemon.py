#!/usr/bin/env python3
"""The daemon as a process (daemon.py run) against pcore in-process, in a
home of its own: a note written to notes.json reaches pcore by the file
watcher; a change another device makes reaches notes.json by pcore's event;
`stop` ends it.

    ~/.local/share/pshell/sync-venv/bin/python scripts/sync/test_daemon.py
"""
import asyncio
import json
import os
import subprocess
import sys
import tempfile
import time

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, "..", "..", "pcore", "server", "tests"))

from common import Client, Core, run, wait_for  # noqa: E402


async def main():
    core = await Core().start()
    core.add_user("lu", "lu password 1", "admin")
    admin = Client(core.base)
    tmp = tempfile.mkdtemp(prefix="pshell-sync-daemon-")
    env = dict(os.environ, HOME=tmp, XDG_STATE_HOME=f"{tmp}/state", XDG_DATA_HOME=f"{tmp}/data", XDG_CACHE_HOME=f"{tmp}/cache",
               XDG_CONFIG_HOME=f"{tmp}/config", PSHELL_RUNTIME_DIR=f"{tmp}/run")
    state = f"{tmp}/state/pshell"
    os.makedirs(state)
    proc = None
    try:
        await admin.login("lu", "lu password 1")
        _, me = await admin.post("/api/devices", {"name": "this", "kind": "pc", "scopes": {"nas": ["files"]}})
        _, other = await admin.post("/api/devices", {"name": "other", "kind": "phone", "scopes": {"nas": ["files"]}})
        with open(f"{state}/nas.json", "w") as handle:
            json.dump({"device": me["device"]["id"], "token": me["token"], "server_id": "x",
                       "addresses": {"home": core.base}, "core_url": core.base}, handle)
        with open(f"{state}/notes.json", "w") as handle:
            json.dump([], handle)
        proc = subprocess.Popen([sys.executable, os.path.join(HERE, "daemon.py"), "run", "--col", "notes"], env=env,
                                stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
        await wait_for(lambda: os.path.exists(f"{tmp}/run/sync.json"), 15)
        await asyncio.sleep(1.5)       # the first round and the watcher

        # here → pcore, by the watcher
        with open(f"{state}/notes.json", "w") as handle:
            json.dump([{"id": "n1", "title": "From here", "body": "text", "pinned": True}], handle)

        async def arrived():
            _, feed = await admin.get("/api/sync/notes")
            return any(r["id"] == "n1" and r["fields"].get("title") == "From here" for r in feed["records"])
        await wait_for(arrived, 15)

        # elsewhere → here, by pcore's event
        phone = Client(core.base)
        phone.headers = {"Authorization": f"Bearer {other['token']}", "X-Pshell": "1"}
        stamp = f"{int(time.time() * 1000) + 5000:015d}-0000-phone"
        status, _ = await phone.post("/api/sync/notes", {"records": [{"id": "n1", "fields": {"title": "From the phone"}, "clocks": {"title": stamp}}]})
        assert status == 200
        started = time.time()

        def written():
            with open(f"{state}/notes.json") as handle:
                return json.load(handle)[0]["title"] == "From the phone"
        await wait_for(written, 15)
        assert time.time() - started < 10, "the event did not bring it"       # not the one-minute tick
        await phone.close()

        with open(f"{tmp}/run/sync.json") as handle:
            status = json.load(handle)
        assert status["collections"]["notes"]["online"] is True, status
        out = subprocess.run([sys.executable, os.path.join(HERE, "daemon.py"), "stop"], env=env, capture_output=True, text=True)
        assert json.loads(out.stdout)["stopped"] is True, out
        proc.wait(timeout=10)
    finally:
        if proc and proc.poll() is None:
            proc.kill()
        if proc:
            print(proc.stdout.read().decode()[-2000:], end="")
        await admin.close()
        await core.stop()
        import shutil
        shutil.rmtree(tmp, ignore_errors=True)


if __name__ == "__main__":
    run(main)
