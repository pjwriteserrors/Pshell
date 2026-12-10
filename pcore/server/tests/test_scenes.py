"""Scenes (scenes.py): the triggers as pure functions (windows past midnight,
days, sunset, any/list/live matching, the layers and what comes back in which
order), what the PCs play, and the whole way through core with a fake WLED,
a fake Home Assistant and a PC: a scene that starts with an episode and goes
back when it stops, one by hand that follows a base, capture, order, delete,
the print notices."""
import asyncio
import datetime

from common import device_client, Client, Core, run, wait_for
from pshell_core import hass, scenes, smarthome, wled
import test_hass as th
from test_wled import EFFECTS, FakeWled


def pure():
    fri = datetime.date(2026, 12, 11)                 # a Friday
    at = lambda day, h, m: datetime.datetime.combine(day, datetime.time(h, m))
    sat = fri + datetime.timedelta(days=1)
    late = {"from": "22:00", "to": "01:00", "days": [4]}
    none = lambda day: None
    assert scenes.in_window(at(fri, 23, 30), late, none)
    assert scenes.in_window(at(sat, 0, 30), late, none)        # began on Friday
    assert not scenes.in_window(at(sat, 1, 0), late, none)
    assert not scenes.in_window(at(sat, 22, 30), late, none)   # Saturday is not one of its days
    assert not scenes.in_window(at(fri, 21, 59), late, none)
    every = {"from": "sunset", "to": "23:00", "days": list(range(7))}
    sunset = lambda day: "16:30"
    assert not scenes.in_window(at(fri, 16, 29), every, sunset) and scenes.in_window(at(fri, 16, 30), every, sunset)
    assert not scenes.in_window(at(fri, 23, 0), every, sunset)
    assert not scenes.in_window(at(fri, 18, 0), every, none)   # no sunset known: never

    assert not scenes.matches(None, {"key": "a"}) and not scenes.matches("any", None)
    assert scenes.matches("any", {"key": "a"}) and scenes.matches(["a", "b"], {"key": "b"}) and not scenes.matches(["a"], {"key": "c"})
    assert scenes.matches(["live"], {"key": "live", "live": True}) and scenes.matches(["live"], {"key": "se:x", "live": True})
    assert scenes.matches("any", {"key": "live", "live": True}) and not scenes.matches(["live"], {"key": "se:x"})

    when = at(fri, 20, 0)
    plain = {"when": {"time": None, "series": None, "games": None}}
    assert scenes.wanted(plain, when, {}, none) is None
    timed = {"when": {"time": {"from": "19:00", "to": "21:00", "days": [4]}, "series": None, "games": None}}
    assert scenes.wanted(timed, when, {}, none) is True and scenes.wanted(timed, at(sat, 20, 0), {}, none) is False
    show = {"when": {"time": None, "series": ["se:a"], "games": "any"}}
    assert scenes.wanted(show, when, {"series": {"key": "se:a"}}, none) is True
    assert scenes.wanted(show, when, {"game": {"key": "g:pc:1"}}, none) is True
    assert scenes.wanted(show, when, {"series": {"key": "se:b"}}, none) is False
    evening_show = dict(show, when=dict(show["when"], time={"from": "21:00", "to": "02:00", "days": [4]}))
    assert scenes.wanted(evening_show, when, {"series": {"key": "se:a"}}, none) is False
    assert scenes.wanted(evening_show, at(fri, 22, 0), {"series": {"key": "se:a"}}, none) is True

    # the sun: Berlin, midwinter ~15:54 CET (14:54 UTC), midsummer ~21:33 CEST (19:33 UTC); none at 80° N in December
    assert abs(scenes.sunset_utc_minutes(datetime.date(2026, 12, 21), 52.52, 13.40) - 894) < 6
    assert abs(scenes.sunset_utc_minutes(datetime.date(2026, 6, 21), 52.52, 13.40) - 1173) < 6
    assert scenes.sunset_utc_minutes(datetime.date(2026, 12, 21), 80, 10) is None
    assert len(scenes.sunset_local(datetime.date(2026, 12, 21), 52.52, 13.40)) == 5

    # layers: A (back) on L1, L2; B (back) on L1 over it
    layers = {}
    scenes.push(layers, "A", True, {"L1": "s1", "L2": "s2"})
    scenes.push(layers, "B", True, {"L1": "a1"})
    assert scenes.active_ids(layers) == {"A", "B"} and not scenes.covered(layers, "A") and scenes.covered({"L1": layers["L1"]}, "A")
    scenes.push(layers, "B", True, {"L1": "b1"})             # again: keeps what was there first
    assert layers["L1"][-1]["snap"] == "a1"
    # A ends first: L2 comes back, L1 stays B's but B now goes back to what was before A
    assert scenes.pop(layers, "A", True) == {"L2": "s2"}
    assert scenes.pop(layers, "B", True) == {"L1": "s1"} and layers == {}
    # without back nothing comes back, and nothing is handed on
    scenes.push(layers, "A", False, {"L1": "s1"})
    scenes.push(layers, "B", True, {"L1": "a1"})
    assert scenes.pop(layers, "A", False) == {} and scenes.pop(layers, "B", True) == {"L1": "a1"}
    # B ends first: back to A's look
    scenes.push(layers, "A", True, {"L1": "s1"})
    scenes.push(layers, "B", True, {"L1": "a1"})
    assert scenes.pop(layers, "B", True) == {"L1": "a1"} and scenes.pop(layers, "A", True) == {"L1": "s1"}

    # what the PCs play: parts expire, a print that ends is told once
    act = scenes.Activity()
    assert act.take("pc1", {"series": {"key": "se:a", "name": "A", "title": "Ep 1"}, "lighting": {"mode": "live"}}, 1000) is None
    now = act.current(1100)
    assert now["series"]["key"] == "se:a" and now["series"]["pc"] == "pc1" and now["series"]["live"] is False
    assert now["lighting"] == {"pc1": "live"} and now["game"] is None
    assert act.current(1200)["series"] is None and act.current(1200)["lighting"] == {"pc1": "live"}
    act.take("pc1", {"print": {"state": "printing", "title": "Benchy"}}, 1300)
    assert act.take("pc1", {"print": {"state": "done", "title": "Benchy"}}, 1400) == {"state": "done", "title": "Benchy"}
    assert act.take("pc1", {"print": {"state": "done", "title": "Benchy"}}, 1460) is None
    for bad in ({"series": {"name": "no key"}}, {"print": {"state": "odd"}}, {"lighting": {"mode": "rainbow"}}, {"game": "x"}):
        try:
            act.take("pc1", bad)
        except ValueError:
            continue
        raise AssertionError(bad)


async def main():
    smarthome.private_host = lambda value: str(value)
    wled.TICK = 0.1
    hass.FLUSH = 0.1
    strip = FakeWled()
    await strip.start()
    fake = th.FakeHass()
    await fake.start()
    core = Core()
    await core.start()
    home = core.app["smarthome"]
    home.wled.port = strip.port
    core.add_user("lu", "lu password 1", "admin")
    core.add_user("ev", "ev password 1", "user")
    lu, ev = Client(core.base), Client(core.base)
    await lu.login("lu", "lu password 1")
    await ev.login("ev", "ev password 1")
    device, token = core.app["auth"].add_device("Desk PC", "pc", {"core": ["read"]})
    pc = Client(core.base)
    pc.headers = dict(pc.headers, Authorization=f"Bearer {token}")
    seen = []
    core.app["hub"].listeners.append(lambda kind, d: seen.append((kind, d)))

    status, data = await lu.call("PUT", "/api/smarthome/ha", {"url": fake.url, "token": th.TOKEN})
    assert status == 200, data
    status, data = await lu.post("/api/smarthome/wled", {"host": "127.0.0.1", "name": "Desk"})
    assert status == 200, data
    nid = data["node"]["id"]
    await wait_for(lambda: home.wled.live.get(nid, {}).get("online") and home.wled.live[nid].get("effects"), 5)

    # what the PC plays and how its lighting is
    status, data = await pc.post("/api/smarthome/activity", {"lighting": {"mode": "wallpaper"}, "game": None})
    assert status == 200, data
    status, data = await pc.post("/api/smarthome/activity", {"lighting": {"mode": "disco"}})
    assert status == 400
    status, data = await ev.get("/api/smarthome/activity")
    assert data == {"series": None, "game": None, "print": None, "lighting": {device["id"]: "wallpaper"}}, data

    # capture: every light as it is now
    status, data = await ev.get("/api/smarthome/scenes/capture")
    assert status == 200, data
    kinds = {l["kind"]: l for l in data["lights"]}
    assert kinds["wled"]["node"] == nid and kinds["wled"]["fx"] == 7 and kinds["wled"]["col"][0] == [255, 0, 0], kinds
    assert "ha" not in kinds, kinds
    assert kinds["pc"] == {"kind": "pc", "pc": device["id"], "mode": "wallpaper"}

    # a scene with an episode
    movie = {"name": "Movie", "icon": "movie_open", "back": True,
             "lights": [{"kind": "wled", "node": nid, "on": True, "bri": 60, "col": [[255, 0, 0]], "fx": 2},
                        {"kind": "pc", "pc": device["id"], "mode": "off"}],
             "when": {"time": None, "series": ["se:abc", "live"], "games": None}}
    ro = await device_client(core, lu)
    status, data = await ro.post("/api/smarthome/scenes", movie)  # members steer the smart home; a read-only token does not
    assert status == 403
    for bad, code in ((dict(movie, name="x" * 41), 400), (dict(movie, lights=[{"kind": "wled", "node": "hn_nope", "on": True}]), 404),
                      (dict(movie, lights=[{"kind": "pc", "pc": "dev_nope", "mode": "off"}]), 404),
                      (dict(movie, lights=movie["lights"][:1] * 2), 400),
                      (dict(movie, lights=[{"kind": "ha", "entity": "light.desk_lamp", "on": False}]), 400), (dict(movie, when={"series": "some"}), 400),
                      (dict(movie, lights=[{"kind": "wled", "node": nid, "on": True, "follow": "printer"}]), 400)):
        status, data = await lu.post("/api/smarthome/scenes", bad)
        assert status == code, (bad, status, data)
    status, data = await lu.post("/api/smarthome/scenes", movie)
    assert status == 200, data
    sc = data["scene"]
    assert sc["id"].startswith("sc_") and sc["when"] == {"time": None, "series": ["live", "se:abc"], "games": None} and sc["created"]
    assert sc["lights"][0] == {"kind": "wled", "node": nid, "on": True, "bri": 60, "col": [[255, 0, 0]], "fx": 2, "follow": None}

    seen.clear()
    await pc.post("/api/smarthome/activity", {"series": {"key": "se:abc", "name": "Abc", "title": "Episode 3"}})
    await wait_for(lambda: strip.state["seg"][0]["fx"] == 2 and strip.state["bri"] == 60, 3)
    assert strip.state["seg"][0]["col"][0] == [255, 0, 0]
    assert ("lighting", {"pc": device["id"], "mode": "off"}) in seen
    status, data = await ev.get("/api/smarthome/scenes")
    assert data["active"] == [sc["id"]] and len(data["sunset"]) == 5, data
    assert any(k == "scenes" and d["active"] == [sc["id"]] for k, d in seen)
    # the change on the strip was core's own: not counted as by hand
    assert home.wled.used(home.find_node(nid)) == []

    # it stops playing: everything goes back
    seen.clear()
    await pc.post("/api/smarthome/activity", {"series": None})
    await wait_for(lambda: strip.state["seg"][0]["fx"] == 7 and strip.state["bri"] == 100, 3)
    assert ("lighting", {"pc": device["id"], "mode": "wallpaper"}) in seen
    status, data = await ev.get("/api/smarthome/scenes")
    assert data["active"] == []

    # by hand, following a base of the shell; ended by hand
    status, data = await lu.post("/api/smarthome/scenes", {"name": "Wall", "lights": [{"kind": "wled", "node": nid, "on": True, "follow": "wallpaper"}]})
    wall = data["scene"]
    assert wall["back"] is False and wall["when"] == {"time": None, "series": None, "games": None} and wall["icon"] == "palette"
    await ev.post("/api/smarthome/signals", {"source": "wallpaper", "colors": ["#112233", "#445566", "#778899"]})
    status, data = await lu.post(f"/api/smarthome/scenes/{wall['id']}/apply", {})
    assert status == 200, data
    await wait_for(lambda: strip.state["seg"][0]["fx"] == EFFECTS.index("Palette"), 3)
    assert home.find_node(nid)["links"]["base"] == "wallpaper"
    # another scene on the same strip by hand replaces it
    status, data = await lu.post(f"/api/smarthome/scenes/{sc['id']}/apply", {})
    await wait_for(lambda: strip.state["seg"][0]["fx"] == 2, 3)
    status, data = await ev.get("/api/smarthome/scenes")
    assert data["active"] == [sc["id"]] and home.find_node(nid)["links"]["base"] is None, data
    status, data = await lu.post(f"/api/smarthome/scenes/{sc['id']}/apply", {"off": True})
    await wait_for(lambda: strip.state["seg"][0]["fx"] == EFFECTS.index("Palette"), 3)    # back to the wall's look
    status, data = await ev.get("/api/smarthome/scenes")
    assert data["active"] == []

    # a time scene made inside its window waits for the next start
    now = datetime.datetime.now()
    window = {"from": (now - datetime.timedelta(minutes=5)).strftime("%H:%M"), "to": (now + datetime.timedelta(minutes=5)).strftime("%H:%M")}
    status, data = await lu.post("/api/smarthome/scenes", {"name": "Evening", "lights": [{"kind": "wled", "node": nid, "on": False}],
                                                           "when": {"time": window}})
    assert status == 200 and data["scene"]["when"]["time"]["days"] == list(range(7)), data
    evening = data["scene"]
    await core.app["scenes"].tick()
    status, data = await ev.get("/api/smarthome/scenes")
    assert data["active"] == [] and strip.state["on"] is True

    # order, change, delete
    status, data = await lu.call("PUT", "/api/smarthome/scenes/order", {"ids": [evening["id"], sc["id"]]})
    assert status == 200
    status, data = await ev.get("/api/smarthome/scenes")
    assert [s["id"] for s in data["scenes"]] == [evening["id"], sc["id"], wall["id"]]
    status, data = await lu.call("PUT", f"/api/smarthome/scenes/{wall['id']}", {"name": "Wallpaper"})
    assert status == 200 and data["scene"]["name"] == "Wallpaper" and data["scene"]["lights"] == wall["lights"]
    status, data = await lu.call("DELETE", f"/api/smarthome/scenes/{evening['id']}")
    assert status == 200
    status, data = await lu.call("PUT", f"/api/smarthome/scenes/{evening['id']}", {"name": "x"})
    assert status == 404
    assert (core.state / "scenes.json").exists()

    # the print: done once is one notice, failed is another
    await pc.post("/api/smarthome/activity", {"print": {"state": "printing", "title": "Benchy"}})
    await pc.post("/api/smarthome/activity", {"print": {"state": "done", "title": "Benchy"}})
    await pc.post("/api/smarthome/activity", {"print": {"state": "done", "title": "Benchy"}})
    await pc.post("/api/smarthome/activity", {"print": {"state": "failed", "title": "Vase"}})
    status, data = await ev.get("/api/smarthome/notices")
    assert [(n["kind"], n["title"], n["text"]) for n in data["notices"]] == [("print_failed", "Print failed", "Vase"),
                                                                            ("print_done", "Print done", "Benchy")], data
    status, data = await ev.get("/api/smarthome/activity")
    assert data["print"] is None                                     # what lu's PC prints is lu's
    status, data = await lu.get("/api/smarthome/activity")
    assert data["print"]["state"] == "failed" and data["print"]["pc"] == device["id"]

    await lu.close()
    await ev.close()
    await pc.close()


if __name__ == "__main__":
    pure()
    run(main)
