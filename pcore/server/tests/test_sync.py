"""Sync, vault and peers (sync.py, vault.py, peers.py): field merge by clock
in any order, deletion as a field, device scope, CRDT changes and
compaction, the floor after a purge, members kept apart, events; the vault's
create / register / approve / rekey after a removed device / recovery;
peers' fingerprints and their removal with the device."""
import asyncio
import base64
import time

from common import Client, Core, run  # noqa: E402
from pshell_core import sync as mod  # noqa: E402


def hlc(ms, counter=0, node="n"):
    return f"{ms:015d}-{counter:04x}-{node}"


def units():
    now = int(time.time() * 1000)
    a, b = hlc(now, 0, "a"), hlc(now, 1, "b")
    assert a < b < hlc(now + 1, 0, "a")
    assert mod.clock(a) == a
    for bad in ("", "1-0-a", hlc(now + 2 * 86400 * 1000)):
        try:
            mod.clock(bad)
        except ValueError:
            continue
        raise AssertionError(bad)
    # the same changes in either order give the same record
    one = mod.merge({}, {}, {"title": "x", "done": False}, {"title": a, "done": a})
    two = mod.merge(one[0], one[1], {"title": "y"}, {"title": b})
    rev = mod.merge({}, {}, {"title": "y"}, {"title": b})
    rev = mod.merge(rev[0], rev[1], {"title": "x", "done": False}, {"title": a, "done": a})
    assert two[0] == rev[0] == {"title": "y", "done": False} and two[1] == rev[1]
    assert mod.merge(two[0], two[1], {"title": "z"}, {"title": a})[2] is False


async def device(admin, core, name, kind="phone"):
    status, made = await admin.post("/api/devices", {"name": name, "kind": kind, "scopes": {"nas": ["files"]}})
    assert status == 200, made
    client = Client(core.base)
    client.headers = {"Authorization": f"Bearer {made['token']}"}
    return client, made["device"]["id"]


async def events(ws, kind, count=1, seconds=5):
    found = []
    async def read():
        while len(found) < count:
            message = await ws.receive_json(timeout=seconds)
            if message["type"] == kind:
                found.append(message)
    await asyncio.wait_for(read(), seconds)
    return found


async def sync_http(core, lu, anna):
    phone, phone_id = await device(lu, core, "phone")
    pc, pc_id = await device(lu, core, "pc", "pc")
    ws = await lu.session.ws_connect(f"{core.base.replace('http', 'ws')}/api/events")
    assert (await ws.receive_json(timeout=5))["type"] == "hello"
    now = int(time.time() * 1000)

    assert (await phone.post("/api/sync/Bad", {"records": []}))[0] == 400
    assert (await phone.post("/api/sync/notes", {"records": [{"id": "n1", "fields": {"t": "x"}, "clocks": {}}]}))[0] == 400
    assert (await phone.post("/api/sync/vault", {"records": []}))[0] == 403

    # two devices edit one note; the later clock wins each field
    status, out = await phone.post("/api/sync/notes", {"records": [
        {"id": "n1", "fields": {"title": "Milk", "body": "2 l"}, "clocks": {"title": hlc(now, 0, "p"), "body": hlc(now, 0, "p")}}]})
    assert status == 200 and out["records"][0]["fields"] == {"title": "Milk", "body": "2 l"}, out
    first = out["cursor"]
    event = (await events(ws, "sync"))[0]
    assert event["col"] == "notes" and event["scope"] == "user" and event["by"] == phone_id and event["cursor"] == first
    status, out = await pc.post("/api/sync/notes", {"records": [
        {"id": "n1", "fields": {"title": "Oat milk", "body": "old"}, "clocks": {"title": hlc(now + 5, 0, "c"), "body": hlc(now - 5, 0, "c")}}]})
    assert out["records"][0]["fields"] == {"title": "Oat milk", "body": "2 l"}, out
    # nothing new: no new seq
    status, again = await pc.post("/api/sync/notes", {"records": [
        {"id": "n1", "fields": {"body": "older"}, "clocks": {"body": hlc(now - 9, 0, "c")}}]})
    assert again["records"][0]["seq"] == out["records"][0]["seq"]

    status, feed = await phone.get(f"/api/sync/notes?since={first}")
    assert [r["fields"]["title"] for r in feed["records"]] == ["Oat milk"] and not feed["more"] and not feed["reset"], feed
    assert (await anna.get("/api/sync/notes"))[1]["records"] == []

    # deletion is a field; a later edit brings it back
    await pc.post("/api/sync/notes", {"records": [{"id": "n1", "fields": {"_deleted": True}, "clocks": {"_deleted": hlc(now + 10, 0, "c")}}]})
    status, feed = await phone.get("/api/sync/notes")
    assert feed["records"][0]["fields"]["_deleted"] is True
    assert (await lu.get("/api/sync"))[1]["collections"] == []

    # paging
    batch = [{"id": f"t{i}", "fields": {"n": i}, "clocks": {"n": hlc(now, 0, "p")}} for i in range(7)]
    await phone.post("/api/sync/todos", {"records": batch})
    seen, since = [], 0
    while True:
        status, page = await pc.get(f"/api/sync/todos?since={since}&limit=3")
        seen += [r["id"] for r in page["records"]]
        since = page["cursor"]
        if not page["more"]:
            break
    assert seen == [f"t{i}" for i in range(7)], seen

    # device scope: the pc's own; the phone may read it, not write it
    await pc.post("/api/sync/bar", {"scope": "device", "records": [{"id": "layout", "fields": {"left": ["clock"]}, "clocks": {"left": hlc(now, 0, "c")}}]})
    assert (await pc.get("/api/sync/bar?scope=device"))[1]["records"][0]["fields"]["left"] == ["clock"]
    assert (await phone.get("/api/sync/bar?scope=device"))[1]["records"] == []
    assert (await phone.get(f"/api/sync/bar?scope=device&device={pc_id}"))[1]["records"][0]["id"] == "layout"
    assert (await phone.post("/api/sync/bar", {"scope": "device", "device": pc_id, "records": []}))[0] == 403
    assert (await anna.get(f"/api/sync/bar?scope=device&device={pc_id}"))[0] == 404
    names = {(c["col"], c["device"]) for c in (await lu.get("/api/sync"))[1]["collections"]}
    assert names == {("todos", ""), ("bar", pc_id)}, names

    # CRDT documents: changes in order, then a snapshot replaces them
    blob = lambda text: base64.b64encode(text.encode()).decode()  # noqa: E731
    status, out = await phone.post("/api/sync/notes", {"changes": [{"id": "n2", "data": blob("c1")}, {"id": "n2", "data": blob("c2")}]})
    assert len(out["seqs"]) == 2
    status, out2 = await pc.post("/api/sync/notes", {"changes": [{"id": "n2", "data": blob("c3")}]})
    assert (await pc.post("/api/sync/notes", {"changes": [{"id": "n2", "data": "%%%"}]}))[0] == 400
    status, doc = await pc.get("/api/sync/notes/docs/n2")
    assert [base64.b64decode(c["data"]).decode() for c in doc["changes"]] == ["c1", "c2", "c3"]
    behind = out["seqs"][0]
    status, snap = await phone.call("PUT", "/api/sync/notes/docs/n2", {"snapshot": blob("all"), "upto": out["seqs"][1]})
    assert status == 200, snap
    status, doc = await pc.get("/api/sync/notes/docs/n2")
    assert [(c["kind"], base64.b64decode(c["data"]).decode()) for c in doc["changes"]] == [("change", "c3"), ("snapshot", "all")], doc
    status, feed = await pc.get(f"/api/sync/notes?since={behind}")
    assert [c["kind"] for c in feed["changes"]] == ["change", "snapshot"], feed
    assert (await phone.call("PUT", "/api/sync/notes/docs/n2", {"snapshot": blob("x"), "upto": 10 ** 9}))[0] == 400
    assert (await phone.call("PUT", "/api/sync/notes/docs/none", {"snapshot": blob("x"), "upto": 1}))[0] == 404
    assert out2["seqs"]

    # a purge raises the floor: a device asleep longer starts over
    sync = core.app["sync"]
    sync.db.run("UPDATE sync_records SET updated=? WHERE col='notes' AND deleted=1", time.time() - mod.KEEP_DELETED - 1)
    assert sync.purge() == 1
    status, feed = await phone.get(f"/api/sync/notes?since={first}")
    assert feed["reset"] is True and all(r["id"] != "n1" for r in feed["records"]), feed
    status, feed = await phone.get(f"/api/sync/notes?since={feed['cursor']}")
    assert feed["reset"] is False

    await ws.close()
    return phone, phone_id, pc, pc_id


async def household_http(core, lu, anna, phone, phone_id):
    """Scope household: one copy for every member, only for HOUSEHOLD_COLS;
    the members' own data stays apart."""
    now = int(time.time() * 1000)
    wss = {}
    for name, who in (("lu", lu), ("anna", anna)):
        wss[name] = await who.session.ws_connect(f"{core.base.replace('http', 'ws')}/api/events")
        assert (await wss[name].receive_json(timeout=5))["type"] == "hello"
    ing = {"id": "ing:4000", "fields": {"name": "Oats", "per100": {"kcal": 370}}, "clocks": {"name": hlc(now, 0, "p"), "per100": hlc(now, 0, "p")}}
    # only allowed collections; a private one cannot be moved there
    assert (await phone.post("/api/sync/training", {"scope": "household", "records": [ing]}))[0] == 403
    assert (await anna.get("/api/sync/notes?scope=household"))[0] == 403
    assert (await phone.post("/api/sync/food", {"scope": "nope", "records": [ing]}))[0] == 400
    status, out = await phone.post("/api/sync/food", {"scope": "household", "records": [ing]})
    assert status == 200 and out["records"][0]["fields"]["name"] == "Oats", out
    for name in ("lu", "anna"):
        event = (await events(wss[name], "sync"))[0]
        assert event["col"] == "food" and event["scope"] == "household" and event["device"] == "" and event["by"] == phone_id, event
    # anna reads and writes the same record
    status, feed = await anna.get("/api/sync/food?scope=household")
    assert [r["id"] for r in feed["records"]] == ["ing:4000"], feed
    await anna.post("/api/sync/food", {"scope": "household", "records": [
        {"id": "ing:4000", "fields": {"brand": "Kölln"}, "clocks": {"brand": hlc(now + 1, 0, "a")}}]})
    for name in ("lu", "anna"):
        assert (await events(wss[name], "sync"))[0]["by"] == "user:anna"
    status, feed = await phone.get("/api/sync/food?scope=household")
    assert feed["records"][0]["fields"] == {"name": "Oats", "per100": {"kcal": 370}, "brand": "Kölln"}, feed
    # the user scope of food stays each member's own
    assert (await anna.get("/api/sync/food"))[1]["records"] == []
    cols = {(c["col"], c["scope"]) for c in (await anna.get("/api/sync"))[1]["collections"]}
    assert ("food", "household") in cols and not any(c == "notes" for c, _ in cols), cols
    # lu's private write reaches only lu
    await phone.post("/api/sync/training", {"records": [{"id": "plan", "fields": {"weeks": 6}, "clocks": {"weeks": hlc(now, 0, "p")}}]})
    assert (await events(wss["lu"], "sync"))[0]["col"] == "training"
    try:
        found = await events(wss["anna"], "sync", seconds=0.5)
    except asyncio.TimeoutError:
        found = []
    assert not found, found
    assert (await anna.get("/api/sync/training"))[1]["records"] == []
    # documents in the household scope too
    blob = base64.b64encode(b"d1").decode()
    status, out = await anna.post("/api/sync/food", {"scope": "household", "changes": [{"id": "doc", "data": blob}]})
    assert status == 200
    assert (await phone.get("/api/sync/food/docs/doc?scope=household"))[1]["changes"][0]["data"] == blob
    assert (await phone.get("/api/sync/food/docs/doc"))[0] == 404
    assert core.app["sync"].used(mod.HOUSEHOLD) > 0
    for ws in wss.values():
        await ws.close()


async def vault_http(core, lu, phone, phone_id, pc, pc_id):
    key = lambda n: base64.b64encode(bytes([n]) * 32).decode()  # noqa: E731
    sealed = base64.b64encode(b"sealed" * 13).decode()
    ws = await lu.session.ws_connect(f"{core.base.replace('http', 'ws')}/api/events")
    await ws.receive_json(timeout=5)

    assert (await lu.post("/api/vault/register", {"pubkey": key(1)}))[0] == 403
    status, state = await phone.get("/api/vault")
    assert state["exists"] is False and state["me"] is None
    assert (await phone.post("/api/vault/create", {"pubkey": "short", "wrapped": sealed, "recovery": sealed, "recovery_pub": key(9)}))[0] == 400
    assert (await phone.post("/api/vault/create", {"pubkey": key(1), "wrapped": sealed, "recovery": sealed}))[0] == 400
    status, state = await phone.post("/api/vault/create", {"pubkey": key(1), "wrapped": sealed, "recovery": sealed, "recovery_pub": key(9)})
    assert status == 200 and state["recovery_pub"] == key(9) and state["epoch"] == 1 and state["me"]["state"] == "active" and state["me"]["wrapped"] == sealed, state
    assert (await pc.post("/api/vault/create", {"pubkey": key(2), "wrapped": sealed, "recovery": sealed, "recovery_pub": key(9)}))[0] == 409

    # secrets: envelopes only, of the current epoch
    env = lambda e: {"v": 1, "e": e, "n": base64.b64encode(b"n" * 24).decode(), "c": base64.b64encode(b"cipher").decode()}  # noqa: E731
    now = int(time.time() * 1000)
    assert (await phone.post("/api/vault/items", {"records": [{"id": "s1", "fields": {"pw": "plain"}, "clocks": {"pw": hlc(now)}}]}))[0] == 400
    assert (await phone.post("/api/vault/items", {"records": [{"id": "s1", "fields": {"pw": env(2)}, "clocks": {"pw": hlc(now)}}]}))[0] == 409
    assert (await phone.post("/api/vault/items", {"records": [{"id": "s1", "fields": {"pw": env(1)}, "clocks": {"pw": hlc(now)}}]}))[0] == 200
    assert (await pc.post("/api/vault/items", {"records": [{"id": "s2", "fields": {"pw": env(1)}, "clocks": {"pw": hlc(now)}}]}))[0] == 403

    # the pc asks, the phone says yes
    status, state = await pc.post("/api/vault/register", {"pubkey": key(2)})
    assert state["me"]["state"] == "pending" and state["me"]["wrapped"] == ""
    assert any(e["what"] == "request" and e["device"] == pc_id for e in await events(ws, "vault", 2))
    assert (await pc.post("/api/vault/approve", {"device": pc_id, "wrapped": sealed, "epoch": 1}))[0] == 403
    assert (await phone.post("/api/vault/approve", {"device": pc_id, "wrapped": sealed, "epoch": 7}))[0] == 409
    status, state = await phone.post("/api/vault/approve", {"device": pc_id, "wrapped": sealed, "epoch": 1})
    assert status == 200 and {d["device"]: d["state"] for d in state["devices"]} == {phone_id: "active", pc_id: "active"}
    assert (await pc.get("/api/vault"))[1]["me"]["wrapped"] == sealed
    assert (await pc.get("/api/sync/vault"))[1]["records"][0]["id"] == "s1"

    # a third device leaves again: removed in core → rekey
    tablet, tablet_id = await device(lu, core, "tablet")
    await tablet.post("/api/vault/register", {"pubkey": key(3)})
    await pc.post("/api/vault/approve", {"device": tablet_id, "wrapped": sealed, "epoch": 1})
    assert (await lu.call("DELETE", f"/api/devices/{tablet_id}"))[0] == 200
    status, state = await phone.get("/api/vault")
    assert state["rekey"] is True and tablet_id not in {d["device"] for d in state["devices"]}, state
    assert (await phone.post("/api/vault/items", {"records": [{"id": "s3", "fields": {"pw": env(1)}, "clocks": {"pw": hlc(now)}}]}))[0] == 409
    assert (await phone.post("/api/vault/rekey", {"epoch": 2, "keys": {phone_id: sealed}, "recovery": sealed, "records": []}))[0] == 400
    assert (await phone.post("/api/vault/rekey", {"epoch": 2, "keys": {phone_id: sealed, pc_id: sealed}, "recovery": sealed, "records": []}))[0] == 400
    later = hlc(now + 1)
    status, state = await phone.post("/api/vault/rekey", {"epoch": 2, "keys": {phone_id: sealed, pc_id: sealed}, "recovery": sealed,
                                                           "records": [{"id": "s1", "fields": {"pw": env(2)}, "clocks": {"pw": later}}]})
    assert status == 200 and state["epoch"] == 2 and state["rekey"] is False, state
    assert (await pc.get("/api/sync/vault"))[1]["records"][0]["fields"]["pw"]["e"] == 2

    # recovery: a new device opens the blob itself
    laptop, laptop_id = await device(lu, core, "laptop", "laptop")
    assert (await laptop.post("/api/vault/recover", {"wrapped": sealed, "epoch": 2}))[0] == 404
    await laptop.post("/api/vault/register", {"pubkey": key(4)})
    status, blob = await laptop.get("/api/vault/recovery")
    assert blob == {"recovery": sealed, "epoch": 2}
    status, state = await laptop.post("/api/vault/recover", {"wrapped": sealed, "epoch": 2})
    assert state["me"]["state"] == "active"
    # deny a pending one
    await tablet.close()
    other, other_id = await device(lu, core, "other")
    await other.post("/api/vault/register", {"pubkey": key(5)})
    assert (await phone.post("/api/vault/deny", {"device": other_id}))[0] == 200
    assert (await phone.post("/api/vault/deny", {"device": other_id}))[0] == 404
    for c in (laptop, other):
        await c.close()
    await ws.close()


async def peers_http(core, lu, anna, phone, phone_id, pc, pc_id):
    cert = "ab" * 32
    assert (await lu.call("PUT", "/api/peers/self", {"cert": cert, "port": 47700}))[0] == 403
    assert (await pc.call("PUT", "/api/peers/self", {"cert": "zz", "port": 47700}))[0] == 400
    assert (await pc.call("PUT", "/api/peers/self", {"cert": cert, "port": 47700, "addresses": ["127.0.0.1"]}))[0] == 400
    assert (await pc.call("PUT", "/api/peers/self", {"cert": cert, "port": 47700, "pem": "not a cert"}))[0] == 400
    pem = "-----BEGIN CERTIFICATE-----\nAAAA\n-----END CERTIFICATE-----"
    status, me = await pc.call("PUT", "/api/peers/self", {"cert": cert.upper(), "port": 47700, "addresses": ["192.168.178.20", "10.8.0.3"], "pem": pem})
    assert status == 200 and me["cert"] == cert and me["kind"] == "pc" and me["name"] == "pc" and me["pem"] == pem, me
    await phone.call("PUT", "/api/peers/self", {"cert": "cd" * 32, "port": 1, "addresses": []})
    status, data = await phone.get("/api/peers")
    assert {p["device"] for p in data["peers"]} == {phone_id, pc_id}
    assert (await anna.get("/api/peers"))[1] == {"peers": []}
    assert (await lu.call("DELETE", f"/api/devices/{pc_id}"))[0] == 200
    assert {p["device"] for p in (await phone.get("/api/peers"))[1]["peers"]} == {phone_id}
    assert {c["device"] for c in (await lu.get("/api/sync"))[1]["collections"]} == {""}


async def http():
    core = await Core().start()
    core.add_user("lu", "lu password 1", "admin")
    core.add_user("anna", "anna password 1")
    lu, anna = Client(core.base), Client(core.base)
    try:
        await lu.login("lu", "lu password 1")
        await anna.login("anna", "anna password 1")
        phone, phone_id, pc, pc_id = await sync_http(core, lu, anna)
        await household_http(core, lu, anna, phone, phone_id)
        await vault_http(core, lu, phone, phone_id, pc, pc_id)
        await peers_http(core, lu, anna, phone, phone_id, pc, pc_id)
        # a member makes a device of their own (the base app), owned by them
        status, made = await anna.post("/api/devices/self", {"name": "anna phone", "kind": "phone"})
        assert status == 200 and made["device"]["owner"] == "anna" and made["device"]["scopes"] == {"core": ["read", "home"]}, made
        own = Client(core.base)
        own.headers = {"Authorization": f"Bearer {made['token']}", "X-Pshell": "1"}
        assert (await own.get("/api/devices"))[0] == 200
        assert (await own.post("/api/devices/self", {"name": "x"}))[0] == 403
        await own.post("/api/sync/notes", {"records": [{"id": "a", "fields": {"t": 1}, "clocks": {"t": "000000000000001-0000-a"}}]})
        assert [r["id"] for r in (await anna.get("/api/sync/notes"))[1]["records"]] == ["a"]
        assert all(r["id"] != "a" for r in (await lu.get("/api/sync/notes"))[1]["records"])
        # the same phone again (another app on it): adopt gives a second token for that device
        made_id = made["device"]["id"]
        assert (await anna.post("/api/devices/self", {"kind": "phone", "adopt": phone_id}))[0] == 404   # lu's
        assert (await anna.post("/api/devices/self", {"kind": "pc", "adopt": made_id}))[0] == 404
        status, again = await anna.post("/api/devices/self", {"kind": "phone", "adopt": made_id})
        assert status == 200 and again["device"]["id"] == made_id and again["token"] != made["token"], again
        second = Client(core.base)
        second.headers = {"Authorization": f"Bearer {again['token']}", "X-Pshell": "1"}
        assert (await second.get("/api/auth/me"))[1]["device"]["id"] == made_id
        assert (await own.get("/api/auth/me"))[0] == 200            # the first token still works
        assert (await lu.call("DELETE", f"/api/devices/{made_id}"))[0] == 200
        assert (await second.get("/api/auth/me"))[0] == 401
        await second.close()
        await own.close()
        for c in (phone, pc):
            await c.close()
    finally:
        for c in (lu, anna):
            await c.close()
        await core.stop()


async def main():
    units()
    await http()


if __name__ == "__main__":
    run(main)
