"""The AI worker's feed and push (aiwork.py): only with the `ai` key, only
aq: records of training (every member) and the household's ai, writes only
a request's own fields, and a waiting feed wakes on a new request."""
import asyncio
import json
import time

from common import Client, Core, run  # noqa: E402


def hlc(ms, counter=0, node="n"):
    return f"{ms:015d}-{counter:04x}-{node}"


async def http():
    core = await Core().start()
    core.add_user("lu", "lu password 1", "admin")
    core.add_user("anna", "anna password 1")
    lu, anna, worker, wrong, nobody = (Client(core.base) for _ in range(5))
    try:
        await lu.login("lu", "lu password 1")
        await anna.login("anna", "anna password 1")
        services = json.loads((core.state / "services.json").read_text())
        assert services["ai"]["auth"] == "core" and services["ai"]["shed"] == "stop", services
        worker.headers = {"X-Service-Key": core.key("ai"), "X-Pshell": "1"}
        wrong.headers = {"X-Service-Key": "nope", "X-Pshell": "1"}
        now = int(time.time() * 1000)

        assert (await wrong.get("/api/ai-worker/feed"))[0] == 403
        assert (await nobody.get("/api/ai-worker/feed"))[0] == 401
        assert (await lu.get("/api/ai-worker/feed"))[0] == 403          # a member is no worker

        # anna asks for a food estimate, lu keeps a note, the household a skin rating
        c = hlc(now, 0, "p")
        await anna.post("/api/sync/training", {"records": [
            {"id": "aq:1", "fields": {"state": "waiting", "text": "Pasta", "photo": "x"}, "clocks": {"state": c, "text": c, "photo": c}},
            {"id": "plan", "fields": {"days": 3}, "clocks": {"days": c}}]})
        await lu.post("/api/sync/notes", {"records": [{"id": "n", "fields": {"t": "secret"}, "clocks": {"t": c}}]})
        await lu.post("/api/sync/ai", {"scope": "household", "records": [
            {"id": "sk:1", "fields": {"kind": "skin_rate", "state": "waiting"}, "clocks": {"kind": c, "state": c}}]})

        status, feed = await worker.get("/api/ai-worker/feed?since=0")
        assert status == 200, feed
        got = {(r["col"], r["owner"], r["id"]) for r in feed["records"]}
        assert got == {("training", "anna", "aq:1"), ("ai", "", "sk:1")}, got
        cursor = feed["cursor"]

        # claim and answer anna's request; other fields and other records are refused
        claim = {"col": "training", "owner": "anna", "records": [
            {"id": "aq:1", "fields": {"state": "working", "pc": "netcore"}, "clocks": {"state": hlc(now + 5), "pc": hlc(now + 5)}}]}
        status, out = await worker.post("/api/ai-worker/push", claim)
        assert status == 200 and out["records"][0]["fields"]["state"] == "working", out
        for bad, code in (({"col": "training", "owner": "anna", "records": [{"id": "plan", "fields": {"days": 9}, "clocks": {"days": hlc(now + 6)}}]}, 403),
                          ({"col": "training", "owner": "anna", "records": [{"id": "aq:1", "fields": {"text": "x"}, "clocks": {"text": hlc(now + 6)}}]}, 403),
                          ({"col": "training", "owner": "anna", "records": [{"id": "aq:9", "fields": {"state": "x"}, "clocks": {"state": hlc(now + 6)}}]}, 404),
                          ({"col": "training", "owner": "nobody", "records": [{"id": "aq:1", "fields": {"state": "x"}, "clocks": {"state": hlc(now + 6)}}]}, 404),
                          ({"col": "notes", "owner": "lu", "records": [{"id": "n", "fields": {"t": "x"}, "clocks": {"t": hlc(now + 6)}}]}, 400),
                          ({"col": "ai", "owner": "", "records": [{"id": "x:1", "fields": {"t": 1}, "clocks": {"t": hlc(now + 6)}}]}, 403)):
            status, out = await worker.post("/api/ai-worker/push", bad)
            assert status == code, (bad, status, out)
        assert (await wrong.post("/api/ai-worker/push", claim))[0] == 403
        status, mine = await anna.get("/api/sync/training")
        record = next(r for r in mine["records"] if r["id"] == "aq:1")
        assert record["fields"]["state"] == "working" and record["fields"]["text"] == "Pasta", record
        status, out = await worker.post("/api/ai-worker/push", {"col": "ai", "owner": "", "records": [
            {"id": "ki:kq:1:0", "fields": {"kind": "kitchen_image", "data": "abc"}, "clocks": {"kind": hlc(now + 7), "data": hlc(now + 7)}}]})
        assert status == 200, out

        # a waiting feed wakes on a new request; one with nothing new waits and gives the cursor
        status, feed = await worker.get(f"/api/ai-worker/feed?since={cursor}")
        cursor = feed["cursor"]
        started = time.monotonic()
        waiting = asyncio.ensure_future(worker.get(f"/api/ai-worker/feed?since={cursor}&wait=5"))
        await asyncio.sleep(0.3)
        await lu.post("/api/sync/notes", {"records": [{"id": "n2", "fields": {"t": "x"}, "clocks": {"t": c}}]})   # wakes, not shown
        await asyncio.sleep(0.3)
        await lu.post("/api/sync/training", {"records": [{"id": "aq:2", "fields": {"state": "waiting"}, "clocks": {"state": c}}]})
        status, feed = await waiting
        assert status == 200 and [r["id"] for r in feed["records"]] == ["aq:2"] and time.monotonic() - started < 3, feed
        started = time.monotonic()
        status, feed = await worker.get(f"/api/ai-worker/feed?since={feed['cursor']}&wait=1")
        assert feed["records"] == [] and time.monotonic() - started >= 0.9, feed
    finally:
        for client in (lu, anna, worker, wrong, nobody):
            await client.close()
        await core.stop()


async def main():
    await http()


if __name__ == "__main__":
    run(main)
