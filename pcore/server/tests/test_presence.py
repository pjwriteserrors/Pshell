"""Presence: the PC and the phone say where the user is, core decides where
notifications ring (pc / phone / watch) and tells the member's devices,
also over a quiet socket that asked for `presence`."""
import time

import aiohttp

from common import Client, Core, run
from pshell_core import presence as presence_mod
from pshell_core.presence import decide


def e(kind, here, since=0, watch=False, mirror="away", at=1000.0):
    return {"kind": kind, "here": here, "since": since, "watch": watch, "mirror": mirror, "at": at}


def rules():
    now = 1000.0
    long_ago = (now - 600) * 1000
    # at the PC: the phone keeps quiet
    d = decide([e("pc", True), e("phone", False, long_ago)], now)
    assert d == {"atPc": True, "atPhone": False, "watch": False, "quiet": True, "where": "pc"}, d
    # the phone in hand, or put away within 30 s: it rings
    assert decide([e("pc", True), e("phone", True, long_ago)], now)["quiet"] is False
    assert decide([e("pc", True), e("phone", False, (now - 10) * 1000)], now)["atPhone"] is True
    assert decide([e("pc", True), e("phone", False, (now - 40) * 1000)], now)["atPhone"] is False
    # at neither: quiet only when the watch has them
    assert decide([e("pc", False), e("phone", False, long_ago)], now)["quiet"] is False
    d = decide([e("pc", False, watch=True), e("phone", False, long_ago)], now)
    assert d["quiet"] is True and d["where"] == "away", d
    # a PC that mirrors always: the phone rings at the PC as well
    assert decide([e("pc", True, mirror="always")], now)["quiet"] is False
    # an old word counts for nothing
    assert decide([e("pc", True, at=now - 200)], now)["atPc"] is False
    assert decide([e("laptop", True)], now)["atPc"] is True
    assert decide([], now) == {"atPc": False, "atPhone": False, "watch": False, "quiet": False, "where": "away"}


async def main():
    rules()
    core = await Core().start()
    core.add_user("lu", "pw-pw-pw-pw", "admin")
    core.add_user("ev", "pw-pw-pw-pw", "user")
    lu = Client(core.base)
    assert (await lu.login("lu", "pw-pw-pw-pw"))[0] == 200

    async def device(name, kind):
        status, made = await lu.post("/api/devices", {"name": name, "kind": kind, "scopes": {"core": ["read"]}})
        assert status == 200, made
        client = Client(core.base, csrf=False)
        client.headers = {"Authorization": f"Bearer {made['token']}"}
        return client, made["token"], made["device"]["id"]

    pc, _, pc_id = await device("tower", "pc")
    phone, phone_token, phone_id = await device("pixel", "phone")

    # only devices say where their user is
    status, data = await lu.call("PUT", "/api/presence/self", {"here": True})
    assert status == 403, data
    status, data = await pc.call("PUT", "/api/presence/self", {"here": "yes"})
    assert status == 400, data

    async with aiohttp.ClientSession() as session:
        url = f"{core.base.replace('http', 'ws')}/api/events?token={phone_token}&quiet=1&kinds=presence"
        async with session.ws_connect(url) as ws:
            assert (await ws.receive_json(timeout=5))["type"] == "hello"
            core.app["hub"].emit("health", sample={})                  # quiet: not this
            core.app["hub"].emit("mine", to={"lu"})                     # nor a kind it did not ask for

            status, data = await phone.call("PUT", "/api/presence/self", {"here": False, "since": (time.time() - 600) * 1000})
            assert status == 200 and data["where"] == "away" and data["quiet"] is False, data
            assert (await ws.receive_json(timeout=5))["where"] == "away"   # the first word: told as it is
            status, data = await pc.call("PUT", "/api/presence/self", {"here": True, "watch": False, "mirror": "away"})
            assert status == 200 and data["atPc"] and data["quiet"], data
            assert [d["device"] for d in data["devices"]] == [phone_id, pc_id], data

            told = await ws.receive_json(timeout=5)
            assert told["type"] == "presence" and told["quiet"] is True and told["where"] == "pc", told

            # the user leaves the PC, the watch takes over: still quiet, no event; then no watch: it rings
            status, data = await pc.call("PUT", "/api/presence/self", {"here": False, "watch": True})
            told = await ws.receive_json(timeout=5)
            assert told["where"] == "away" and told["quiet"] is True and told["watch"] is True, told
            await pc.call("PUT", "/api/presence/self", {"here": False, "watch": False})
            told = await ws.receive_json(timeout=5)
            assert told["quiet"] is False, told

    # the phone's Health app says the watch hangs on the phone, with the same token: `here` stays
    await phone.call("PUT", "/api/presence/self", {"here": True})
    status, data = await phone.call("PUT", "/api/presence/self", {"watch": True})
    mine = next(d for d in data["devices"] if d["device"] == phone_id)
    assert mine["here"] is True and mine["watch"] is True, mine
    status, data = await phone.call("PUT", "/api/presence/self", {"here": False})
    assert data["watch"] is True and data["quiet"] is False, data          # just put away: still in hand
    await phone.call("PUT", "/api/presence/self", {"here": False, "since": (time.time() - 600) * 1000})
    status, data = await lu.get("/api/presence")
    assert data["quiet"] is True and data["where"] == "away", data
    await phone.call("PUT", "/api/presence/self", {"watch": False})

    # GET for the member; another member sees nothing of it
    status, data = await lu.get("/api/presence")
    assert status == 200 and data["where"] == "away" and len(data["devices"]) == 2, data
    ev = Client(core.base)
    assert (await ev.login("ev", "pw-pw-pw-pw"))[0] == 200
    status, data = await ev.get("/api/presence")
    assert status == 200 and data["devices"] == [], data

    # a word that runs out changes what follows by itself
    p = core.app["presence"]
    await pc.call("PUT", "/api/presence/self", {"here": True})
    assert p.state("lu")["atPc"] is True
    p.entries["lu"][pc_id]["at"] -= presence_mod.FRESH + 1
    p.tell("lu")
    assert p.last["lu"]["atPc"] is False

    # a revoked device is gone
    p.device_removed(pc_id)
    assert pc_id not in p.entries["lu"]
    await core.stop()


run(main)
