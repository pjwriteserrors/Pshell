"""Users, devices, sharing (pshell_core/access.py): two members, lu (admin)
and ev (user). Every route is filed in the registry; ev sees and steers only
her own devices and data, uses the shared smart home but not the plugs, sees
a device lu grants her at the granted level until it is revoked; the events
follow the same lines; lu (admin) reads ev's data only through the admin
views (logged), and steers none of her devices."""
import asyncio
import time

from common import Client, Core, run
from pshell_core import access


async def drain(ws, seconds=0.4):
    """Every event that comes within `seconds`."""
    got = []
    end = time.monotonic() + seconds
    while True:
        left = end - time.monotonic()
        if left <= 0:
            return got
        try:
            got.append(await ws.receive_json(timeout=left))
        except (asyncio.TimeoutError, TypeError):
            return got


def bearer(core, token):
    client = Client(core.base, csrf=False)
    client.headers = {"Authorization": f"Bearer {token}"}
    return client


async def main():
    core = await Core().start()
    core.add_user("lu", "lu password 1", "admin")
    core.add_user("ev", "ev password 1", "user")
    lu, ev = Client(core.base), Client(core.base)
    assert (await lu.login("lu", "lu password 1"))[0] == 200
    assert (await ev.login("ev", "ev password 1"))[0] == 200
    clients = [lu, ev]

    # ── the registry: every route filed, every area of a known class ──
    for resource in core.app.router.resources():
        path = resource.canonical
        for route in resource:
            if route.method == "HEAD":
                continue
            assert access.route_class(route.method, path) in access.CLASSES, f"{route.method} {path} is not in access.ROUTES"
    assert all(cls in access.CLASSES for cls, _ in access.AREAS.values())
    for area in access.ADMIN_READS:
        assert area in access.AREAS and access.AREAS[area][0] == access.USER or area in ("devices", "sync", "reader"), area
    assert access.route_class("POST", "/api/smarthome/devices/x/power") == access.ADMIN
    assert access.route_class("POST", "/api/smarthome/nodes/x/wled/state") == access.HOUSEHOLD
    assert access.route_class("GET", "/api/users") == access.HOUSEHOLD and access.route_class("POST", "/api/users") == access.ADMIN

    # ── devices: lu's PCs, ev's phone ──
    status, made = await lu.post("/api/devices", {"name": "tower", "kind": "pc", "scopes": {"core": ["read", "admin"]}, "mac": "aa:bb:cc:dd:ee:01"})
    tower, tower_token = made["device"], made["token"]
    status, made = await lu.post("/api/devices", {"name": "windows", "kind": "pc", "scopes": {"core": ["read"]}, "mac": "aa:bb:cc:dd:ee:02"})
    win = made["device"]
    status, made = await ev.post("/api/devices/self", {"name": "A56 von Ann", "kind": "phone"})
    assert status == 200, made
    phone, phone_token = made["device"], made["token"]
    assert phone["owner"] == "ev"
    evp = bearer(core, phone_token)
    pc = bearer(core, tower_token)
    clients += [evp, pc]
    core.app["power"].send = lambda packet, ip: ["test"]

    status, data = await ev.get("/api/devices")
    assert [d["name"] for d in data["devices"]] == ["A56 von Ann"] and data["devices"][0]["access"] == "own"
    status, data = await evp.get("/api/devices")
    assert [d["id"] for d in data["devices"]] == [phone["id"]]
    status, data = await lu.get("/api/devices")       # the admin manages them all
    access_of = {d["name"]: (d["access"], d["member"]) for d in data["devices"]}
    assert access_of == {"tower": ("own", "lu"), "windows": ("own", "lu"), "A56 von Ann": ("admin", "ev")}, access_of
    status, data = await pc.get("/api/devices")
    assert {d["name"] for d in data["devices"]} == {"tower", "windows", "A56 von Ann"}   # an admin device manages too

    # ev cannot see or steer lu's PCs, neither signed in nor with her phone
    for who in (ev, evp):
        status, data = await who.get("/api/power")
        assert data["devices"] == [], data
        status, data = await who.get("/api/canvas")
        assert data["devices"] == []
        for path, payload in ((f"/api/power/{tower['id']}/wake", {"login": True}), (f"/api/power/{tower['id']}/command", {"action": "shutdown"}),
                              (f"/api/power/{tower['id']}/pair", {"pin": "1234"}), (f"/api/canvas/{tower['id']}/command", {"action": "toggle", "output": "x"})):
            status, data = await who.post(path, payload)
            assert status == 404, (path, status, data)
        assert (await who.call("DELETE", f"/api/power/{tower['id']}/wake"))[0] == 404
        assert (await who.get(f"/api/canvas/{tower['id']}/history/x"))[0] == 404
        assert (await who.get(f"/api/devices/{tower['id']}/grants"))[0] == 404
        assert (await who.post(f"/api/devices/{tower['id']}/grants", {"user": "ev", "level": "control"}))[0] == 404
        assert (await who.call("PATCH", f"/api/devices/{tower['id']}", {"owner": "ev"}))[0] == 403
        assert (await who.call("DELETE", f"/api/devices/{tower['id']}"))[0] == 403
    # … and lu (admin) does not steer ev's phone either
    assert (await lu.post(f"/api/canvas/{phone['id']}/command", {"action": "toggle", "output": "x"}))[0] == 404
    status, data = await lu.get("/api/power")
    assert {d["name"] for d in data["devices"]} == {"tower", "windows"}
    assert (await lu.post(f"/api/power/{tower['id']}/wake", {}))[0] == 200

    # ── events: each member hears their own ──
    url = core.base.replace("http", "ws") + "/api/events"
    ws_ev = await ev.session.ws_connect(url)
    ws_evp = await evp.session.ws_connect(url + f"?token={phone_token}")
    ws_lu = await lu.session.ws_connect(url)
    ws_pc = await pc.session.ws_connect(url + f"?token={tower_token}")
    for ws in (ws_ev, ws_evp, ws_lu, ws_pc):
        assert (await ws.receive_json(timeout=5))["type"] == "hello"

    core.app["power"].publish(True)
    await lu.post(f"/api/power/{tower['id']}/command", {"action": "lock"})
    await lu.post(f"/api/power/{tower['id']}/pair", {"pin": "4321"})
    await lu.post(f"/api/devices", {"name": "laptop", "kind": "laptop", "scopes": {"core": ["read"]}})
    await lu.post("/api/reminders", {"title": "lu's secret", "at": time.time() + 3600})
    await lu.call("POST", "/api/sync/notes", {"records": [{"id": "n1", "fields": {"text": "lu"}, "clocks": {"text": "000001700000000-0000-lu"}}]})
    other = Client(core.base)
    await other.login("lu", "lu password 1")
    clients.append(other)
    for ws in (ws_ev, ws_evp):
        got = await drain(ws)
        kinds = [m["type"] for m in got]
        assert not {"power_command", "power_pair", "device", "reminders", "sync", "login"} & set(kinds), kinds
        assert all(m["devices"] == [] for m in got if m["type"] == "power"), got
    got = await drain(ws_lu)
    kinds = [m["type"] for m in got]
    assert {"power", "device", "reminders", "sync", "login"} <= set(kinds), kinds
    assert "power_command" in kinds          # lu owns the tower
    got = await drain(ws_pc)
    assert any(m["type"] == "power_command" and m["device"] == tower["id"] for m in got)

    # ev's reminders and data never reach lu
    status, rem = await ev.post("/api/reminders", {"title": "ev's own", "at": time.time() + 7200})
    assert status == 200, rem
    await ev.call("POST", "/api/sync/notes", {"records": [{"id": "e1", "fields": {"text": "ev"}, "clocks": {"text": "000001700000000-0000-ev"}}]})
    got = await drain(ws_lu) + await drain(ws_pc)
    assert not [m for m in got if m["type"] in ("reminders", "reminder", "sync")], got
    got = await drain(ws_evp)
    assert {"reminders", "sync"} <= {m["type"] for m in got}
    for who, mine, theirs in ((lu, "lu's secret", "ev's own"), (pc, "lu's secret", "ev's own"), (ev, "ev's own", "lu's secret"), (evp, "ev's own", "lu's secret")):
        status, data = await who.get("/api/reminders")
        titles = [r["title"] for r in data["reminders"]]
        assert mine in titles and theirs not in titles, (titles, mine)
        status, data = await who.get("/api/reminders/active")
        assert status == 200 and theirs not in str(data)
        status, data = await who.get("/api/sync/notes")
        texts = [r["fields"]["text"] for r in data["records"]]
        assert texts == [mine.split("'")[0]], texts
    assert (await evp.get(f"/api/sync/bar?scope=device&device={tower['id']}"))[0] == 404
    assert (await pc.get(f"/api/sync/bar?scope=device&device={phone['id']}"))[0] == 404

    # sessions: own only, the admin's too (others' through the admin view)
    status, data = await ev.get("/api/sessions")
    assert {s["user"] for s in data["sessions"]} == {"ev"}
    status, data = await lu.get("/api/sessions")
    assert {s["user"] for s in data["sessions"]} == {"lu"}
    status, data = await pc.get("/api/sessions")
    assert {s["user"] for s in data["sessions"]} == {"lu"}
    status, data = await ev.get("/api/log")
    assert {row["who"] for row in data["log"]} <= {"ev"}
    status, data = await ev.get("/api/vault")
    assert status == 200 and data["devices"] == []

    # ── the admin views: read only, logged, not for ev ──
    status, data = await lu.get("/api/admin/users/ev/reminders")
    assert status == 200 and [r["title"] for r in data["reminders"]] == ["ev's own"], data
    status, data = await lu.get("/api/admin/users/ev/sync?col=notes")
    assert [r["id"] for r in data["records"]] == ["e1"]
    # Mind's records: not even sealed ones go out in an admin read
    await ev.call("POST", "/api/sync/mind", {"records": [{"id": "ci:1", "fields": {"n": "x", "c": "y"}, "clocks": {"n": "000001700000000-0000-ev", "c": "000001700000000-0000-ev"}}]})
    assert (await lu.get("/api/admin/users/ev/sync?col=mind"))[0] == 403
    status, data = await lu.get("/api/admin/users/ev/sync")
    assert status == 200 and "mind" not in {c["col"] for c in data["collections"]} and "notes" in {c["col"] for c in data["collections"]}
    status, data = await ev.get("/api/sync/mind?since=0")
    assert status == 200 and [r["id"] for r in data["records"]] == ["ci:1"]
    status, data = await lu.get("/api/admin/users/ev/sessions")
    assert {s["user"] for s in data["sessions"]} == {"ev"}
    status, data = await lu.get("/api/admin/users/ev/devices")
    assert [d["id"] for d in data["devices"]] == [phone["id"]]
    for area in access.ADMIN_READS:
        assert (await lu.get(f"/api/admin/users/ev/{area}"))[0] == 200, area
    assert (await lu.get("/api/admin/users/ev/nope"))[0] == 404
    assert (await lu.get("/api/admin/users/nobody/reminders"))[0] == 404
    assert (await ev.get("/api/admin/users/lu/reminders"))[0] == 403
    assert (await evp.get("/api/admin/users/lu/reminders"))[0] == 403
    assert (await pc.get("/api/admin/users/ev/reminders"))[0] == 403          # signed in only
    status, data = await lu.get("/api/log?kind=admin_read")
    assert any(row["detail"] and "reminders" in str(row["detail"]) for row in data["log"]), data
    # an admin does not write a member's data: every write goes to the caller's own
    status, data = await lu.get("/api/admin/users/ev/reminders")
    assert len(data["reminders"]) == 1
    assert (await lu.call("PATCH", f"/api/reminders/{rem['id']}", {"title": "changed"}))[0] == 404
    assert (await lu.call("DELETE", f"/api/reminders/{rem['id']}"))[0] == 404

    # ── the smart home is the household's; the plugs are not ──
    assert (await ev.get("/api/smarthome"))[0] == 200
    assert (await ev.call("PUT", "/api/smarthome/scenes/order", {"ids": []}))[0] == 200
    assert (await ev.post("/api/smarthome/devices/sd_x/power", {"on": True}))[0] == 403
    assert (await ev.call("PUT", "/api/smarthome/devices/sd_x/schedule", {"off_after": 5}))[0] == 403
    assert (await evp.call("PUT", "/api/smarthome/scenes/order", {"ids": []}))[0] == 200     # her own phone (core home)
    assert (await evp.post("/api/smarthome/devices/sd_x/power", {"on": True}))[0] == 403
    assert (await lu.post("/api/smarthome/devices/sd_x/power", {"on": True}))[0] == 404     # admin: past the check
    assert (await pc.post("/api/smarthome/devices/sd_x/power", {"on": True}))[0] == 404

    # what plays on lu's PC is lu's
    assert (await pc.post("/api/smarthome/activity", {"series": {"key": "se:abc", "name": "Show"}, "lighting": {"mode": "live"}}))[0] == 200
    status, data = await lu.get("/api/smarthome/activity")
    assert data["series"] and data["series"]["name"] == "Show"
    status, data = await ev.get("/api/smarthome/activity")
    assert data["series"] is None and data["lighting"] == {tower["id"]: "live"}, data

    # ── grants ──
    gpath = f"/api/devices/{win['id']}/grants"
    assert (await lu.post(gpath, {"user": "ev", "level": "everything"}))[0] == 400
    assert (await lu.post(gpath, {"user": "lu", "level": "view"}))[0] == 400            # the owner
    assert (await lu.post(gpath, {"user": "nobody", "level": "view"}))[0] == 400
    status, data = await lu.post(gpath, {"user": "ev", "level": "view"})
    assert status == 200 and [(g["user"], g["level"]) for g in data["grants"]] == [("ev", "view")], data
    got = await drain(ws_ev)
    assert any(m["type"] == "grants" and m["level"] == "view" for m in got), got
    for who in (ev, evp):
        status, data = await who.get("/api/devices")
        assert {d["name"]: d["access"] for d in data["devices"]} == {"A56 von Ann": "own", "windows": "view"}, data
        assert [("grants" in d) for d in data["devices"]] == [True, False], data
        status, data = await who.get("/api/power")
        assert [(d["name"], d["access"]) for d in data["devices"]] == [("windows", "view")]
        assert (await who.post(f"/api/power/{win['id']}/wake", {}))[0] == 403
        assert (await who.post(f"/api/power/{win['id']}/command", {"action": "lock"}))[0] == 403
        assert (await who.get(gpath))[0] == 403          # sharing it on is the owner's
    # the owner's (and the admin's) list carries the grants; a granted device does not show whom else
    status, data = await lu.get("/api/devices")
    grants_of = {d["name"]: [(g["user"], g["level"]) for g in d["grants"]] for d in data["devices"]}
    assert grants_of["windows"] == [("ev", "view")] and grants_of["tower"] == [] and grants_of["A56 von Ann"] == [], grants_of
    status, data = await ev.get("/api/devices")
    assert {d["name"]: "grants" in d for d in data["devices"]} == {"A56 von Ann": True, "windows": False}, data
    core.app["power"].publish(True)
    got = await drain(ws_ev)
    assert [(d["name"], d["access"]) for m in got if m["type"] == "power" for d in m["devices"]] == [("windows", "view")], got

    status, data = await lu.post(gpath, {"user": "ev", "level": "control"})
    assert status == 200
    status, data = await evp.post(f"/api/power/{win['id']}/wake", {})
    assert status == 200 and data["sent"] == ["test"], data
    assert (await ev.post(f"/api/power/{win['id']}/command", {"action": "lock"}))[0] == 200
    assert (await ev.post(f"/api/power/{tower['id']}/command", {"action": "lock"}))[0] == 404    # one device, not all
    got = await drain(ws_ev)
    assert not [m for m in got if m["type"] == "power_command"]       # the relay is the PC's (lu's)
    status, data = await lu.get(gpath)
    assert [(g["user"], g["level"], g["by"]) for g in data["grants"]] == [("ev", "control", "lu")]

    # revoking
    status, data = await lu.call("DELETE", f"{gpath}?user=ev")
    assert status == 200 and data["grants"] == []
    assert (await lu.call("DELETE", f"{gpath}/ev"))[0] == 404
    status, data = await ev.get("/api/devices")
    assert [d["name"] for d in data["devices"]] == ["A56 von Ann"]
    assert (await evp.post(f"/api/power/{win['id']}/wake", {}))[0] == 404

    # ev may share her own phone (signed in), not with her phone's token; grants go with the device and the user
    assert (await evp.post(f"/api/devices/{phone['id']}/grants", {"user": "lu", "level": "view"}))[0] == 403
    assert (await ev.post(f"/api/devices/{phone['id']}/grants", {"user": "lu", "level": "view"}))[0] == 200
    status, data = await lu.get("/api/canvas")
    assert status == 200
    await lu.post(gpath, {"user": "ev", "level": "view"})
    assert core.app["db"].value("SELECT COUNT(*) FROM grants") == 2
    assert (await lu.call("DELETE", f"/api/devices/{phone['id']}"))[0] == 200
    assert core.app["db"].value("SELECT COUNT(*) FROM grants") == 1
    core.app["auth"].remove_user("ev")
    assert core.app["db"].value("SELECT COUNT(*) FROM grants") == 0

    for ws in (ws_ev, ws_evp, ws_lu, ws_pc):
        await ws.close()
    for client in clients:
        await client.close()
    await core.stop()


run(main)
