#!/usr/bin/env python3
"""netcore's Ideas: mockups by ideaai.py against pcore in-process, with a fake
ai_run.py (no Claude, no network). Run with the venv's python:

    ~/.local/share/pshell/sync-venv/bin/python scripts/sync/test_ideaai.py

- lu's phone asks for a mockup; lu's PC takes it, stores the page on pcore
  (v1), the record says done with `mockups: [{v: 1, …}]`, lu hears `idea`
- the page is served sandboxed (CSP), only to lu; ev gets 404
- a new version: the request carries the last page and the note → v2
- the AI worker's way: the feed has `i:` records, push takes only the
  request's fields of an idea that exists, the worker stores pages per owner
- answers that are no page fail; the daily limit stops the next one
"""
import asyncio
import json
import os
import sys
import tempfile
import time

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
sys.path.insert(0, os.path.join(HERE, "..", "..", "pcore", "server", "tests"))

import adapters  # noqa: E402
import engine as engine_mod  # noqa: E402
import hlc  # noqa: E402
import ideaai  # noqa: E402
from daemon import Remote  # noqa: E402

from common import Client, Core, run  # noqa: E402

FAKE = r'''#!/usr/bin/env python3
import json, os, sys
command = sys.argv[1]
if command == "models":
    print(json.dumps({"host": "pc", "claude": True, "codex": False, "tools": []}))
elif command == "default":
    print(json.dumps({}))
elif command == "complete":
    request = json.load(sys.stdin)
    with open(os.environ["FAKE_LOG"], "a") as handle:
        handle.write(json.dumps(request) + "\n")
    data = json.loads(request["messages"][-1]["content"])
    if data["title"] == "Garbage":
        print(json.dumps({"text": "Sorry, I cannot."}))
    else:
        n = "2" if data.get("last_version") else "1"
        print(json.dumps({"text": "Here you go:\n```html\n<!doctype html><html><body><h1>" + data["title"] + " v" + n + "</h1></body></html>\n```"}))
'''


def units():
    assert ideaai.page("<!DOCTYPE html><html><p>x</p></html> trailing") == "<!DOCTYPE html><html><p>x</p></html>"
    for bad in ("no page", "<html> unclosed", "<!doctype html><html>" + "x" * 700000 + "</html>"):
        try:
            ideaai.page(bad)
        except ideaai.Failed:
            continue
        raise AssertionError(bad[:40])
    now = 10000
    recs = {"i:a": ({"state": "waiting"}, {}), "i:b": ({"state": "done"}, {}), "c:x": ({"state": "waiting"}, {}),
            "i:c": ({"state": "working", "claimed": now - 30}, {}), "i:d": ({"state": "working", "claimed": now - 4000}, {})}
    assert ideaai.waiting(recs, now) == ["i:a", "i:d"]
    assert "kit" in ideaai.kit() or ideaai.kit().startswith("/*"), "kit.css not found"
    assert {a.col: a for a in adapters.for_collections(["ideas"], state="/tmp/x")}["ideas"].scope == "user"


async def device(core, user, password, name, kind):
    client = Client(core.base)
    await client.login(user, password)
    if user == "lu":
        status, made = await client.post("/api/devices", {"name": name, "kind": kind, "scopes": {"core": ["read"]}})
    else:
        status, made = await client.post("/api/devices/self", {"name": name, "kind": kind})
    assert status == 200, made
    await client.close()
    return made["token"]


def pull_all(remote, col="ideas"):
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
    core.add_user("ev", "ev password 1", "user")
    tmp = tempfile.mkdtemp(prefix="pshell-ideaai-test-")
    fake = os.path.join(tmp, "ai_run.py")
    with open(fake, "w") as handle:
        handle.write(FAKE)
    log_file = os.path.join(tmp, "ai.log")
    os.environ["FAKE_LOG"] = log_file
    lu, ev, worker = Client(core.base), Client(core.base), Client(core.base, csrf=False)
    try:
        await lu.login("lu", "lu password 1")
        await ev.login("ev", "ev password 1")
        pc = Remote([core.base], await device(core, "lu", "lu password 1", "pc", "pc"), timeout=10)
        phone = Remote([core.base], await device(core, "lu", "lu password 1", "lu phone", "phone"), timeout=10)
        stamp = hlc.Clock("phone").now

        async def put(rid, **fields):
            await asyncio.to_thread(phone.push, "ideas", [{"id": rid, "fields": fields, "clocks": {k: stamp() for k in fields}}], [])

        await put("c:shell", kind="cat", name="Shell", color="#ff9971", order=0)
        await put("i:a1", kind="idea", title="Print progress in the bar", text="Ring next to the clock", cat="shell",
                  at=int(time.time() * 1000), state="waiting")
        await put("i:b2", kind="idea", title="No mockup wanted", text="", cat="")

        root = os.path.join(tmp, "pc")
        store = engine_mod.Store(os.path.join(root, "sync.db"))
        clock = hlc.Clock("pc")
        eng = engine_mod.Engine(store, adapters.Mirror("ideas", root), pc, clock)
        logs = []
        builder = ideaai.IdeaAi(pc, clock, ai_run=fake, log=lambda *a: logs.append(a), settle=0, state_dir=root, daily=3)
        await asyncio.to_thread(eng.round)
        assert await asyncio.to_thread(builder.run_once, store.records("ideas")) == 1, logs

        seen = await asyncio.to_thread(pull_all, phone)
        done = seen["i:a1"]
        assert done["state"] == "done" and done["pc"] == "pc" and done["note"] == "", done
        assert [m["v"] for m in done["mockups"]] == [1] and done["mockups"][0]["by"] == "pc", done
        assert seen["i:b2"].get("state") is None

        with open(log_file) as handle:
            req = json.loads(handle.readline())
        assert req["provider"] == "claude" and req["messages"][0]["content"].startswith(ideaai.PROMPT)
        assert "--app" in req["messages"][0]["content"]          # the kit's CSS came along
        data = json.loads(req["messages"][1]["content"])
        assert data == {"title": "Print progress in the bar", "details": "Ring next to the clock", "category": "Shell"}, data

        # the page: lu's, sandboxed; ev and nobody else
        status, html = await lu.get("/api/ideas/i:a1/v1.html")
        assert status == 200 and "Print progress in the bar v1" in html, (status, html)
        csp = lu.last.headers["Content-Security-Policy"]
        assert csp.startswith("sandbox allow-scripts") and "default-src 'none'" in csp and "allow-same-origin" not in csp, csp
        assert (await ev.get("/api/ideas/i:a1/v1.html"))[0] == 404
        anon = Client(core.base)
        assert (await anon.get("/api/ideas/i:a1/v1.html"))[0] == 401
        await anon.close()
        assert (await lu.get("/api/ideas/../v1.html"))[0] in (400, 404)

        # a new version: the last page and the note go to Claude
        await put("i:a1", state="waiting", note="Smaller ring")
        await asyncio.to_thread(eng.round)
        assert await asyncio.to_thread(builder.run_once, store.records("ideas")) == 0      # just answered: left alone a moment
        builder.skip.clear()
        assert await asyncio.to_thread(builder.run_once, store.records("ideas")) == 1, logs
        seen = await asyncio.to_thread(pull_all, phone)
        assert [(m["v"], m["note"]) for m in seen["i:a1"]["mockups"]] == [(1, ""), (2, "Smaller ring")], seen["i:a1"]
        with open(log_file) as handle:
            req = json.loads(handle.readlines()[-1])
        data = json.loads(req["messages"][1]["content"])
        assert data["change"] == "Smaller ring" and "v1</h1>" in data["last_version"], data
        assert "v2" in (await lu.get("/api/ideas/i:a1/v2.html"))[1]

        # garbage fails, then the daily limit (3)
        await put("i:c3", kind="idea", title="Garbage", state="waiting")
        await put("i:d4", kind="idea", title="Fine", state="waiting")
        await asyncio.to_thread(eng.round)
        await asyncio.to_thread(builder.run_once, store.records("ideas"))
        seen = await asyncio.to_thread(pull_all, phone)
        assert seen["i:c3"]["state"] == "failed" and "no HTML" in seen["i:c3"]["error"], seen["i:c3"]
        assert seen["i:d4"]["state"] == "failed" and "Daily limit" in seen["i:d4"]["error"], seen["i:d4"]

        # the AI worker: sees i: records, writes only the request's fields, stores per owner
        worker.headers = {"X-Service-Key": core.key("ai"), "X-Pshell": "1"}
        status, feed = await worker.get("/api/ai-worker/feed?since=0")
        assert status == 200 and {("ideas", "lu", "i:a1"), ("ideas", "lu", "i:b2")} <= {(r["col"], r["owner"], r["id"]) for r in feed["records"]}
        assert not any(r["id"].startswith("c:") for r in feed["records"])
        c = hlc.Clock("ai-pi").now
        ok = {"col": "ideas", "owner": "lu", "records": [{"id": "i:b2", "fields": {"state": "working", "pc": "pi"}, "clocks": {"state": c(), "pc": c()}}]}
        assert (await worker.post("/api/ai-worker/push", ok))[0] == 200
        for bad, code in (({"col": "ideas", "owner": "lu", "records": [{"id": "i:b2", "fields": {"title": "x"}, "clocks": {"title": c()}}]}, 403),
                          ({"col": "ideas", "owner": "lu", "records": [{"id": "c:shell", "fields": {"state": "x"}, "clocks": {"state": c()}}]}, 403),
                          ({"col": "ideas", "owner": "lu", "records": [{"id": "i:zz", "fields": {"state": "x"}, "clocks": {"state": c()}}]}, 404)):
            status, out = await worker.post("/api/ai-worker/push", bad)
            assert status == code, (bad, status, out)
        status, out = await worker.post("/api/ai-worker/ideas/lu/i:b2/mockups", {"html": "<!doctype html><html>pi</html>"})
        assert status == 200 and out == {"v": 1}, out
        assert (await worker.get("/api/ai-worker/ideas/lu/i:b2/v1"))[1]["html"].endswith("pi</html>")
        assert (await worker.post("/api/ai-worker/ideas/nobody/i:b2/mockups", {"html": "x"}))[0] == 404
        assert (await lu.post("/api/ai-worker/ideas/lu/i:b2/mockups", {"html": "x"}))[0] == 403

        # deleting the idea's pages
        assert (await lu.call("DELETE", "/api/ideas/i:a1/mockups"))[0] == 200
        assert (await lu.get("/api/ideas/i:a1/v1.html"))[0] == 404
    finally:
        for client in (lu, ev, worker):
            await client.close()
        await core.stop()


if __name__ == "__main__":
    run(flow)
