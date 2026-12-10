"""WLED strips against a fake WLED on 127.0.0.1 (HTTP + /ws): scan, add, the
live state over the WebSocket, control, presets, settings, the presets of
the shell (signals, layers with priorities, the strip's own state coming
back, taking over by hand), the shell's list, effect counts, a change made on the LAN (by the phone)."""
import asyncio
import json

from aiohttp import web, WSMsgType

from common import device_client, Client, Core, free_port, run, wait_for
from pshell_core import smarthome, wled

EFFECTS = ["Solid", "Blink", "Breathe", "Wipe", "Percent", "Scanner", "Palette", "Rainbow"]
PALETTES = ["Default", "* Random Cycle", "* Color 1", "* Colors 1&2", "Color Gradient", "Party"]


class FakeWled:
    def __init__(self):
        self.port = free_port()
        self.state = {"on": True, "bri": 100, "transition": 7, "ps": -1, "pl": -1, "mainseg": 0,
                      "nl": {"on": False, "dur": 60, "mode": 1, "tbri": 0},
                      "udpn": {"send": False, "recv": True},
                      "seg": [{"id": 0, "start": 0, "stop": 40, "on": True, "bri": 255, "fx": 7, "sx": 128, "ix": 128, "pal": 0,
                               "col": [[255, 0, 0], [0, 0, 255], [0, 0, 0]]},
                              {"id": 1, "start": 40, "stop": 60, "on": True, "bri": 255, "fx": 2, "sx": 128, "ix": 128, "pal": 0,
                               "col": [[0, 255, 0], [0, 0, 0], [0, 0, 0]]}]}
        self.info = {"ver": "0.15.1", "name": "WLED-Desk", "mac": "a0b1c2d3e4f5", "arch": "esp32", "ip": "127.0.0.1",
                     "leds": {"count": 60, "pwr": 420, "maxpwr": 4000, "fps": 42, "rgbw": False},
                     "wifi": {"rssi": -58, "signal": 84}, "live": False}
        self.presets = {"0": {}, "1": {"n": "Evening", "on": True, "bri": 80}}
        self.cfg = {"id": {"name": "WLED-Desk"}, "hw": {"led": {"total": 60, "maxpwr": 4000, "ledma": 55,
                                                                "ins": [{"type": 22, "order": 0, "pin": [16], "len": 60, "rev": False}]}},
                    "def": {"ps": 0, "on": True, "bri": 128}, "light": {"tr": {"dur": 7}, "gc": {"col": 2.8}},
                    "if": {"sync": {"send": {"en": False}, "recv": {"bri": True}}}}
        self.posts = []
        self.sockets = set()
        self.runner = None

    def merge(self, data):
        for key, value in data.items():
            if key == "seg":
                for seg in value:
                    old = next((s for s in self.state["seg"] if s["id"] == seg.get("id", 0)), None)
                    if seg.get("stop") == 0:
                        if old:
                            self.state["seg"].remove(old)
                        continue
                    if old is None:
                        old = {"id": seg.get("id", 0)}
                        self.state["seg"].append(old)
                    old.update(seg)
            elif key == "psave":
                self.presets[str(value)] = {"n": data.get("n", "")}
            elif key == "pdel":
                self.presets.pop(str(value), None)
            elif key in self.state and key not in ("v",):
                self.state[key] = value

    async def push(self):
        for ws in list(self.sockets):
            await ws.send_str(json.dumps({"state": self.state, "info": self.info}))

    async def json_state(self, request):
        if request.method == "POST":
            data = await request.json()
            self.posts.append(data)
            self.merge(data)
            await self.push()
        return web.json_response(self.state)

    async def ws(self, request):
        ws = web.WebSocketResponse()
        await ws.prepare(request)
        self.sockets.add(ws)
        await ws.send_str(json.dumps({"state": self.state, "info": self.info}))
        try:
            async for message in ws:
                if message.type != WSMsgType.TEXT:
                    break
        finally:
            self.sockets.discard(ws)
        return ws

    async def cfg_handler(self, request):
        if request.method == "POST":
            data = await request.json()
            for key, value in data.items():
                self.cfg[key] = value
            return web.json_response({"success": True})
        return web.json_response(self.cfg)

    async def start(self):
        app = web.Application()
        app.router.add_get("/json/info", lambda r: web.json_response(self.info))
        app.router.add_get("/json/si", lambda r: web.json_response({"state": self.state, "info": self.info}))
        app.router.add_get("/json/eff", lambda r: web.json_response(EFFECTS))
        app.router.add_get("/json/pal", lambda r: web.json_response(PALETTES))
        app.router.add_get("/json/live", lambda r: web.json_response({"leds": ["FF0000"] * 40 + ["00FF00"] * 20, "n": 1}))
        app.router.add_get("/presets.json", lambda r: web.json_response(self.presets))
        app.router.add_route("*", "/json/state", self.json_state)
        app.router.add_route("*", "/json/cfg", self.cfg_handler)
        app.router.add_get("/ws", self.ws)
        self.runner = web.AppRunner(app)
        await self.runner.setup()
        await web.TCPSite(self.runner, "127.0.0.1", self.port).start()


async def main():
    smarthome.private_host = lambda value: str(value)
    wled.TICK = 0.1
    wled.OWN = 0.3
    smarthome.SAVE_SOON = 0.2
    strip = FakeWled()
    await strip.start()
    core = Core()
    await core.start()
    home = core.app["smarthome"]
    home.wled.port = strip.port
    core.add_user("lu", "lu password 1", "admin")
    core.add_user("ev", "ev password 1", "user")
    lu, ev = Client(core.base), Client(core.base)
    await lu.login("lu", "lu password 1")
    await ev.login("ev", "ev password 1")

    # found by the scan with the plugs
    status, data = await lu.post("/api/smarthome/scan", {"subnet": "127.0.0.0/24"})
    assert status == 200, data
    found = [f for f in data["found"] if f["kind"] == "wled"]
    assert len(found) == 1 and found[0]["name"] == "WLED-Desk" and found[0]["leds"] == 60 and found[0]["mac"] == "a0:b1:c2:d3:e4:f5", found
    status, data = await lu.post("/api/smarthome/wled/identify", {"host": "127.0.0.1"})
    assert status == 200, data
    await wait_for(lambda: strip.state["seg"][0]["col"][0] == [255, 0, 0] and len(strip.posts) >= 2, 5)

    # added with a name of its own
    status, data = await ev.post("/api/smarthome/wled", {"host": "127.0.0.1"})
    assert status == 403
    status, data = await lu.post("/api/smarthome/wled", {"host": "127.0.0.1", "name": "Desk", "at": [100, 200]})
    assert status == 200, data
    node = data["node"]
    assert node["kind"] == "wled" and node["view"]["name"] == "Desk" and node["view"]["ui"] == "wled"
    status, data = await lu.post("/api/smarthome/wled", {"host": "127.0.0.1"})
    assert status == 409
    nid = node["id"]
    await wait_for(lambda: home.wled.live.get(nid, {}).get("online"), 5)
    await wait_for(lambda: home.wled.live[nid].get("effects") == EFFECTS, 5)
    status, data = await lu.post("/api/smarthome/scan", {"subnet": "127.0.0.0/24"})
    assert [f["known"] for f in data["found"] if f["kind"] == "wled"] == [nid]

    # on a plug like any node; renamed through the node
    status, data = await lu.call("PATCH", f"/api/smarthome/nodes/{nid}", {"name": "Desk strip"})
    assert status == 200 and data["node"]["view"]["name"] == "Desk strip", data

    # the page's data
    status, data = await ev.get(f"/api/smarthome/nodes/{nid}/wled")
    assert status == 200, data
    assert data["online"] and data["info"]["count"] == 60 and data["info"]["rssi"] == -58
    assert data["effects"][4] == "Percent" and data["presets"]["1"]["n"] == "Evening"
    assert any(s["id"] == "printer" for s in data["sources"]) and data["links"]["base"] is None

    status, data = await ev.get(f"/api/smarthome/nodes/{nid}/wled/live")
    assert status == 200 and len(data["leds"]) == 60 and data["leds"][0] == "FF0000", data

    # control, passed on and pushed back over the WebSocket
    ro = await device_client(core, lu)
    status, data = await ro.post(f"/api/smarthome/nodes/{nid}/wled/state", {"bri": 10})  # members steer the smart home; a read-only token does not
    assert status == 403
    status, data = await lu.post(f"/api/smarthome/nodes/{nid}/wled/state", {"bri": 42, "seg": [{"id": 0, "fx": 2, "evil": 1}], "nope": 1})
    assert status == 200, data
    assert strip.posts[-1] == {"bri": 42, "seg": [{"id": 0, "fx": 2}], "v": True}, strip.posts[-1]
    await lu.post(f"/api/smarthome/nodes/{nid}/wled/state", {"seg": [{"id": 1, "fx": 5}, {"id": 0, "fx": 2}]})
    status, data = await ev.get(f"/api/smarthome/nodes/{nid}/wled")
    assert data["used"] == [{"fx": 2, "n": 2}], data["used"]
    strip.state["bri"] = 77
    await strip.push()
    await wait_for(lambda: home.wled.live[nid]["state"]["bri"] == 77, 3)

    # presets of WLED
    status, data = await lu.post(f"/api/smarthome/nodes/{nid}/wled/presets", {"save": {"name": "Mine"}})
    assert status == 200 and data["presets"]["2"]["n"] == "Mine", data
    status, data = await lu.post(f"/api/smarthome/nodes/{nid}/wled/presets", {"delete": 2})
    assert status == 200 and "2" not in data["presets"]

    # settings
    status, data = await ev.get(f"/api/smarthome/nodes/{nid}/wled/config")
    assert status == 200 and data["config"]["count"] == 60 and data["config"]["pin"] == 16 and data["config"]["type"] == 22, data
    status, data = await lu.call("PATCH", f"/api/smarthome/nodes/{nid}/wled/config", {"count": 144, "maxpwr": 2500, "bogus": 1})
    assert status == 400
    status, data = await lu.call("PATCH", f"/api/smarthome/nodes/{nid}/wled/config", {"count": 144, "maxpwr": 2500, "boot_ps": 1})
    assert status == 200 and data["restarts"], data
    assert strip.cfg["hw"]["led"]["total"] == 144 and strip.cfg["hw"]["led"]["ins"][0]["len"] == 144 and strip.cfg["def"]["ps"] == 1

    # presets of the shell: printer over wallpaper; the strip's own state comes back
    own = json.loads(json.dumps(strip.state))
    status, data = await lu.call("PUT", f"/api/smarthome/nodes/{nid}/wled/links", {"base": "printer"})
    assert status == 400
    status, data = await lu.call("PUT", f"/api/smarthome/nodes/{nid}/wled/links", {"base": "wallpaper", "on": ["printer", "sunrise"],
                                                                                  "opts": {"sunrise": {"at": "6:45", "days": [0, 1]}}})
    assert status == 200, data
    assert data["links"]["opts"]["sunrise"]["at"] == "06:45" and data["links"]["opts"]["sunrise"]["minutes"] == 20
    status, data = await lu.post("/api/smarthome/signals", {"source": "washer", "state": "done"})
    assert status == 400                   # core's own
    status, data = await ev.post("/api/smarthome/signals", {"source": "wallpaper", "colors": ["#112233", "#445566", "#778899"]})
    assert status == 200, data
    await wait_for(lambda: strip.state["seg"][0]["fx"] == EFFECTS.index("Palette") and len(strip.state["seg"]) == 1, 3)
    assert strip.state["seg"][0]["col"][0] == [17, 34, 51] and strip.state["seg"][0]["pal"] == PALETTES.index("Color Gradient")
    await lu.post("/api/smarthome/signals", {"source": "printer", "state": "progress", "progress": 37})
    await wait_for(lambda: strip.state["seg"][0]["fx"] == EFFECTS.index("Percent") and strip.state["seg"][0]["ix"] == 37, 3)
    status, data = await ev.get("/api/smarthome")
    view = next(n for n in data["nodes"] if n["id"] == nid)["view"]
    assert view["layer"] == "printer" and view["base"] == "wallpaper"
    await lu.post("/api/smarthome/signals", {"source": "printer", "state": "done", "ttl": 0.4})
    await wait_for(lambda: strip.state["seg"][0]["fx"] == EFFECTS.index("Breathe") and strip.state["seg"][0]["col"][0] == [60, 220, 110], 3)
    await wait_for(lambda: strip.state["seg"][0]["fx"] == EFFECTS.index("Palette"), 3)     # back to the base
    # no base: the strip's own state, both segments, comes back
    await lu.call("PUT", f"/api/smarthome/nodes/{nid}/wled/links", {"base": None})
    await wait_for(lambda: len(strip.state["seg"]) == 2 and strip.state["seg"][0]["fx"] == own["seg"][0]["fx"], 3)
    assert strip.state["seg"][1]["col"][0] == [0, 255, 0] and strip.state["bri"] == own["bri"], strip.state

    # taken over by hand: the printer waits until it has something new
    await lu.post("/api/smarthome/signals", {"source": "printer", "state": "progress", "progress": 50})
    await wait_for(lambda: strip.state["seg"][0]["ix"] == 50 and strip.state["seg"][0]["fx"] == 4, 3)
    await lu.post(f"/api/smarthome/nodes/{nid}/wled/state", {"seg": [{"id": 0, "fx": 0}]})
    await asyncio.sleep(0.4)
    assert strip.state["seg"][0]["fx"] == 0
    await lu.post("/api/smarthome/signals", {"source": "printer", "active": False})
    await asyncio.sleep(0.3)
    await lu.post("/api/smarthome/signals", {"source": "printer", "state": "progress", "progress": 60})
    await wait_for(lambda: strip.state["seg"][0]["fx"] == 4 and strip.state["seg"][0]["ix"] == 60, 3)
    await lu.post("/api/smarthome/signals", {"source": "printer", "active": False})

    # music: the shell draws it; core only names the strip
    await lu.call("PUT", f"/api/smarthome/nodes/{nid}/wled/links", {"base": "music", "on": ["printer", "pc"]})
    status, data = await ev.get("/api/smarthome/wled/shell")
    assert status == 200 and data["strips"][0]["host"] == "127.0.0.1" and data["strips"][0]["sources"] == ["music", "pc", "printer"], data

    # the PC goes off and comes back
    strip.state["on"] = True
    await strip.push()
    await lu.post("/api/smarthome/signals", {"source": "pc", "state": "off"})
    await wait_for(lambda: strip.state["on"] is False, 3)
    await lu.post("/api/smarthome/signals", {"source": "pc", "state": "on"})
    await wait_for(lambda: strip.state["on"] is True, 3)

    # changed on the LAN (the phone talks to the strip itself): counted, by hand, the base ends
    await lu.call("PUT", f"/api/smarthome/nodes/{nid}/wled/links", {"base": "wallpaper", "on": []})
    await lu.post("/api/smarthome/signals", {"source": "wallpaper", "colors": ["#102030", "#405060", "#708090"]})
    await wait_for(lambda: strip.state["seg"][0]["fx"] == EFFECTS.index("Palette"), 3)
    await asyncio.sleep(0.5)
    strip.state["seg"][0]["fx"] = EFFECTS.index("Wipe")
    await strip.push()
    await wait_for(lambda: home.find_node(nid)["links"]["base"] is None, 3)
    status, data = await ev.get(f"/api/smarthome/nodes/{nid}/wled")
    assert data["used"] == [{"fx": 2, "n": 2}, {"fx": 0, "n": 1}, {"fx": EFFECTS.index("Wipe"), "n": 1}], data["used"]
    assert data["layer"] is None and data["links"]["base"] is None
    await lu.post("/api/smarthome/signals", {"source": "wallpaper", "colors": ["#ff0000", "#00ff00", "#0000ff"]})
    await asyncio.sleep(0.5)
    assert strip.state["seg"][0]["fx"] == EFFECTS.index("Wipe"), strip.state["seg"][0]
    # a change of brightness only is no new look
    await lu.call("PUT", f"/api/smarthome/nodes/{nid}/wled/links", {"base": "wallpaper"})
    await wait_for(lambda: strip.state["seg"][0]["fx"] == EFFECTS.index("Palette"), 3)
    await asyncio.sleep(0.5)
    strip.state["bri"] = 12
    await strip.push()
    await asyncio.sleep(0.3)
    assert home.find_node(nid)["links"]["base"] == "wallpaper"
    await wait_for(lambda: json.loads((core.state / "smarthome.json").read_text())["nodes"][0].get("fx_used") == {"2": 2, "0": 1, "3": 1}, 3)
    await lu.call("PUT", f"/api/smarthome/nodes/{nid}/wled/links", {"base": None})

    # gone
    status, data = await lu.call("DELETE", f"/api/smarthome/nodes/{nid}")
    assert status == 200
    await wait_for(lambda: nid not in home.wled.tasks, 3)

    await core.stop()
    await strip.runner.cleanup()


if __name__ == "__main__":
    run(main)
