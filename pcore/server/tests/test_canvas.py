"""Canvas: a PC's shell reports its monitors (throttled events, cleaned input),
mirrors its history, a member keeps scenes, and commands go to one PC."""
import asyncio

from common import Client, Core, run, wait_for
from pshell_core import canvas as canvas_mod

CANVAS = {"output": "HDMI-A-1", "mode": "canvas", "zoom": 0.5, "camera": [-100, 40], "view": [1920, 1080],
          "windows": [{"id": 7, "app_id": "foot", "title": "shell", "pos": [0, 0], "size": [800, 600], "focused": True},
                      {"id": 9, "app_id": "firefox", "title": "x" * 500, "pos": [816, 0], "size": [900, 600]}],
          "islands": [{"name": "Projekt X", "windows": [7, 9]}]}
TILING = {"output": "eDP-1", "mode": "tiling", "view": [1280, 800],
          "workspaces": [{"id": 3, "idx": 1, "active": True, "windows": [{"id": 11, "app_id": "spotify", "title": "Song"}]}]}


async def main():
    core = await Core().start()
    core.add_user("lu", "pw-pw-pw-pw", "admin")
    lu = Client(core.base)
    assert (await lu.login("lu", "pw-pw-pw-pw"))[0] == 200
    events = []
    emit = core.app["hub"].emit
    core.app["hub"].emit = lambda kind, **data: (events.append((kind, data)), emit(kind, **data))[1]

    status, data = await lu.post("/api/devices", {"name": "tower", "kind": "pc", "scopes": {"core": ["read"]}})
    pc, token = data["device"], data["token"]
    dev = Client(core.base)
    dev.headers = {"Authorization": f"Bearer {token}"}

    # cleaning
    assert canvas_mod.clean_output({"output": "x", "mode": "canvas", "zoom": 7, "camera": "no"})["zoom"] == 1
    assert canvas_mod.clean_output({"output": "x", "mode": "canvas", "camera": [float("nan"), 3]})["camera"] == [0.0, 3.0]
    assert canvas_mod.clean_output({"mode": "canvas"}) is None

    # reports: a user is not a device; events throttled, the last one arrives
    assert (await lu.call("PUT", "/api/canvas/self", {"outputs": []}))[0] == 403
    for i in range(5):
        out = dict(CANVAS, camera=[i * 100, 0])
        assert (await dev.call("PUT", "/api/canvas/self", {"host": "tower", "outputs": [out, TILING]}))[0] == 200
    sent = [d for k, d in events if k == "canvas"]
    assert len(sent) == 1, len(sent)
    await wait_for(lambda: len([1 for k, _ in events if k == "canvas"]) == 2, 3)
    last = [d for k, d in events if k == "canvas"][-1]
    assert last["outputs"][0]["camera"] == [400.0, 0.0] and last["device"] == pc["id"]
    status, data = await lu.get("/api/canvas")
    d = next(x for x in data["devices"] if x["id"] == pc["id"])
    assert d["online"] and d["name"] == "tower" and len(d["outputs"]) == 2
    assert len(d["outputs"][0]["windows"][1]["title"]) == canvas_mod.TEXT
    assert d["outputs"][1]["workspaces"][0]["windows"][0]["app_id"] == "spotify"

    # history mirror
    snaps = [{"id": f"s{i}", "at": 1000 + i, "outputs": [CANVAS]} for i in range(canvas_mod.HISTORY + 5)]
    snaps.append({"id": "bad", "at": 5, "outputs": []})
    status, data = await dev.call("PUT", "/api/canvas/self/history", {"entries": snaps})
    assert status == 200 and data["count"] == canvas_mod.HISTORY - 1, data
    status, data = await lu.get(f"/api/canvas/{pc['id']}/history/s10")
    assert status == 200 and data["snapshot"]["outputs"][0]["windows"][0]["id"] == 7
    assert (await lu.get(f"/api/canvas/{pc['id']}/history/nope"))[0] == 404

    # scenes
    assert (await lu.post("/api/canvas/scenes", {"name": "", "outputs": [CANVAS]}))[0] == 400
    assert (await lu.post("/api/canvas/scenes", {"name": "Only tiling", "outputs": [TILING]}))[0] == 400
    status, data = await lu.post("/api/canvas/scenes", {"name": "Coding", "outputs": [CANVAS], "from": "tower"})
    assert status == 200, data
    scene = data["scene"]
    status, data = await lu.call("PUT", f"/api/canvas/scenes/{scene['id']}", {"name": "Coding 2"})
    assert status == 200 and data["scene"]["name"] == "Coding 2" and data["scene"]["outputs"][0]["windows"]
    # the PC's device belongs to lu (it was added by lu): it sees the same scenes
    status, data = await dev.get("/api/canvas")
    assert [s["name"] for s in data["scenes"]] == ["Coding 2"], data["scenes"]

    # commands
    assert (await lu.post(f"/api/canvas/{pc['id']}/command", {"action": "format"}))[0] == 400
    assert (await lu.post("/api/canvas/dev_nothing/command", {"action": "focus", "target": 7}))[0] == 404
    assert (await lu.post(f"/api/canvas/{pc['id']}/command", {"action": "camera", "output": "HDMI-A-1", "x": -50, "y": 20, "zoom": 3}))[0] == 200
    kind, data = [e for e in events if e[0] == "canvas_command"][-1]
    assert data["device"] == pc["id"] and data["action"] == "camera" and data["zoom"] == 1 and data["x"] == -50 and data["nonce"]
    assert (await lu.post(f"/api/canvas/{pc['id']}/command", {"action": "restore", "snapshot": "nope"}))[0] == 404
    assert (await lu.post(f"/api/canvas/{pc['id']}/command", {"action": "restore", "snapshot": "s20"}))[0] == 200
    assert (await lu.post(f"/api/canvas/{pc['id']}/command", {"action": "scene", "scene": scene["id"]}))[0] == 200
    kind, data = [e for e in events if e[0] == "canvas_command"][-1]
    assert data["scene"]["name"] == "Coding 2"

    # kept across a restart of core: history and scenes, not the live report
    again = canvas_mod.Canvas(core.app["canvas"].path.parent, core.app["hub"])
    assert len(again.history[pc["id"]]) == canvas_mod.HISTORY - 1 and again.scenes["lu"][0]["name"] == "Coding 2"
    assert again.live == {}

    assert (await lu.call("DELETE", f"/api/canvas/scenes/{scene['id']}"))[0] == 200
    assert (await lu.call("DELETE", f"/api/canvas/scenes/{scene['id']}"))[0] == 404
    await dev.call("PUT", "/api/canvas/self", {"session": False})
    status, data = await lu.get("/api/canvas")
    assert next(x for x in data["devices"] if x["id"] == pc["id"])["outputs"] == []

    anon = Client(core.base)
    assert (await anon.get("/api/canvas"))[0] == 401
    for client in (lu, dev, anon):
        await client.close()
    await core.stop()
    await asyncio.sleep(0)


run(main)
