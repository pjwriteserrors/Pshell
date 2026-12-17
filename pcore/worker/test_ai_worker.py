"""pshell-ai against a real core in this process, with a fake `claude`
(through the real ai_run.py): a member's food request and the household's
skin rating are answered, nothing is taken without a Claude token, and a
Kitchen video waits for a PC first.

    python3 pcore/worker/test_ai_worker.py
"""
import asyncio
import json
import os
import sys
import tempfile
import threading
import time

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, "..", "server", "tests"))
sys.path.insert(0, HERE)

from common import Client, Core  # noqa: E402

FAKE_CLAUDE = r"""#!/usr/bin/env python3
import json, sys
sys.stdin.read()
argv = " ".join(sys.argv)
if "cosmetic" in argv:
    said = {"quality": 4, "formula": 3, "price": None, "notes": ["Fine"]}
else:
    said = {"name": "Pasta", "ingredients": [{"name": "Pasta", "grams": 200, "nutrients": {"kcal": 300, "protein": 10}}],
            "nutrients": {"kcal": 300, "protein": 10}, "portions": []}
print(json.dumps({"type": "assistant", "message": {"content": [{"type": "text", "text": json.dumps(said)}]}}))
"""


def hlc(ms, counter=0, node="p"):
    return f"{ms:015d}-{counter:04x}-{node}"


def main():
    tmp = tempfile.mkdtemp(prefix="pshell-ai-test-")
    claude = os.path.join(tmp, "claude")
    with open(claude, "w") as handle:
        handle.write(FAKE_CLAUDE)
    os.chmod(claude, 0o755)
    os.environ.update(PSHELL_CLAUDE=claude, PSHELL_CODEX=os.path.join(tmp, "none"), XDG_STATE_HOME=os.path.join(tmp, "xdg"),
                      XDG_RUNTIME_DIR=tmp)
    import ai_worker
    import foodai
    foodai.SETTLE = 0.2

    loop = asyncio.new_event_loop()
    threading.Thread(target=loop.run_forever, daemon=True).start()

    def wait(coro):
        return asyncio.run_coroutine_threadsafe(coro, loop).result(30)

    core = wait(Core().start())
    core.add_user("anna", "anna password 1")
    async def client():
        return Client(core.base)
    anna = wait(client())
    wait(anna.login("anna", "anna password 1"))

    state = os.path.join(tmp, "state")
    os.makedirs(state)
    token = os.path.join(state, "claude.token")
    worker = ai_worker.Worker(ai_worker.Core(core.base, core.key("ai")), state=state, token_file=token)

    def record(col, rid, scope=None):
        path = f"/api/sync/{col}" + ("?scope=household" if scope else "")
        _, out = wait(anna.get(path))
        return next((r["fields"] for r in out["records"] if r["id"] == rid), None)

    def settle(check, seconds=15):
        end = time.time() + seconds
        while time.time() < end:
            worker.round(wait=1)
            if check():
                return True
            time.sleep(0.2)
        return False

    now = int(time.time() * 1000)
    c = hlc(now)
    wait(anna.post("/api/sync/training", {"records": [
        {"id": "aq:1", "fields": {"state": "waiting", "text": "A plate of pasta", "photo": None}, "clocks": {"state": c, "text": c, "photo": c}}]}))
    wait(anna.post("/api/sync/ai", {"scope": "household", "records": [
        {"id": "sk:1", "fields": {"kind": "skin_rate", "state": "waiting", "input": {"name": "Cream", "ings": ["Aqua", "Glycerin"]}},
         "clocks": {"kind": c, "state": c, "input": c}},
        {"id": "kq:1", "fields": {"kind": "kitchen_recipe", "state": "waiting", "input": {"source": "video", "url": "https://www.youtube.com/watch?v=x"}},
         "clocks": {"kind": c, "state": c, "input": c}}]}))

    # without a token nothing is taken
    worker.round(wait=0)
    time.sleep(1)
    assert record("training", "aq:1")["state"] == "waiting"
    assert not worker.health()["signed_in"]

    with open(token, "w") as handle:
        handle.write("fake-token\n")
    assert settle(lambda: record("training", "aq:1")["state"] == "done"), record("training", "aq:1")
    food = record("training", "aq:1")
    assert food["result"]["name"] == "Pasta" and food["result"]["nutrients"]["kcal"] == 300 and food["pc"], food
    assert settle(lambda: record("ai", "sk:1", True)["state"] == "done"), record("ai", "sk:1", True)
    assert record("ai", "sk:1", True)["result"]["quality"] == 4
    # the video is left to a PC for now
    assert record("ai", "kq:1", True)["state"] == "waiting"
    print("test_ai_worker.py: ok", flush=True)
    os._exit(0)


if __name__ == "__main__":
    main()
