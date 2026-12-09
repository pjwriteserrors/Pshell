"""peers: the member's devices trust each other through pshell-core
(docs/core.md "Peers"), no QR code between them.

Every minute (and once at the start), while the NAS is set up – its
token is this PC's core token:

- this PC tells core its link certificate (PEM and fingerprint), its port
  and addresses (`PUT /api/peers/self`);
- the member's other devices come back (`GET /api/peers`). One whose PEM has
  the fingerprint it claims and that is not paired here yet is paired as if
  by code (`devices.json`, `"via": "core"`, keeping the name core has): a phone, or – with `pc-link` on –
  a PC or laptop as kind "pc" with its addresses and port, which pcs.py then
  links to. Its certificate is trusted by the listening TLS at once.
- A device paired that way that core no longer lists (removed in the portal)
  is unpaired here too and its connections are closed. Devices paired by
  code stay as they are.

`peers sync` runs a round now (shell, cli).
"""

import asyncio
import json
import sys

from .. import config, identity, pairing as pairing_mod
from ..hub import Refused
from . import nas as nas_feature

INTERVAL = 60


def core_client():
    """(scripts/nas core.Core, device id) or (None, "")."""
    state = nas_feature.pc_state()
    if not state.get("token"):
        return None, ""
    sys.path.insert(0, str(config.ROOT / "scripts" / "nas"))
    import core
    for address in nas_feature.addresses(state.get("addresses")).values():
        base = core.url_for(address, state)
        client = core.Core(base, state["token"])
        status, _ = client.call("GET", "/api/health", timeout=4)
        if status == 200:
            return client, str(state.get("device") or "")
    return None, ""


def kind_here(kind):
    return "phone" if kind == "phone" else "pc"


def round_once(hub, daemon):
    """→ {added: [...], removed: [...]} or raises Refused."""
    client, _ = core_client()
    if client is None:
        raise Refused("unreachable", "pshell-core cannot be reached")
    pem = identity.CERT.read_text()
    status, data = client.call("PUT", "/api/peers/self", {
        "cert": daemon.fingerprint, "pem": pem, "port": config.port(),
        "addresses": [a for a in pairing_mod.addresses() if not a.startswith("127.")]})
    if status != 200:
        raise Refused("core", f"core said {status}: {data}")
    status, data = client.call("GET", "/api/peers")
    if status != 200:
        raise Refused("core", f"core said {status}: {data}")
    listed, added, removed = set(), [], []
    for peer in data.get("peers", []):
        fingerprint = str(peer.get("cert") or "")
        if fingerprint == daemon.fingerprint or not peer.get("pem"):
            continue
        try:
            if identity.pem_fingerprint(peer["pem"]) != fingerprint:
                continue        # a certificate that is not the one it claims to be
        except ValueError:
            continue
        kind = kind_here(peer.get("kind"))
        if kind == "pc" and not hub.on("pc-link"):
            continue
        listed.add(fingerprint)
        known = hub.devices.get(fingerprint)
        if known is None:
            extra = {"via": "core", "core_device": peer.get("device", "")}
            if kind == "pc":
                extra.update(addresses=list(peer.get("addresses") or []), port=int(peer.get("port") or config.port()))
            hub.devices.add(str(peer.get("name") or "Device")[:64], "via pshell-core", peer["pem"], kind=kind, **extra)
            identity.trust(daemon.server.context, peer["pem"])
            added.append(fingerprint)
        elif known.get("via") == "core":
            name, core_device = str(peer.get("name") or known["name"])[:64], str(peer.get("device") or "")
            if (name, core_device) != (known.get("name"), known.get("core_device")):
                hub.devices.touch(fingerprint, name=name, core_device=core_device)
            if kind == "pc":
                hub.devices.learn_addresses(fingerprint, list(peer.get("addresses") or []))
    for device in list(hub.devices.list):
        if device.get("via") == "core" and device["id"] not in listed:
            hub.devices.remove(device["id"])
            removed.append(device["id"])
    return {"added": added, "removed": removed}


def setup(hub, daemon):
    running = asyncio.Lock()

    async def one_round():
        async with running:
            result = await asyncio.to_thread(round_once, hub, daemon)
        if result["added"] or result["removed"]:
            for peer in list(hub.peers):
                if getattr(peer, "device_id", None) in result["removed"]:
                    await peer.socket.close()
            for function in hub.hooks["devices"]:
                await function()
            print(f"phone: peers from pshell-core: {json.dumps(result)}", flush=True)
        return result

    async def loop():
        while True:
            if hub.on("phone") and nas_feature.configured():
                try:
                    await one_round()
                except Refused as error:
                    print(f"phone: peers: {error}", flush=True)
                except Exception as error:  # noqa: BLE001 – the next round tries again
                    print(f"phone: peers: {error!r}", flush=True)
            await asyncio.sleep(INTERVAL)

    @hub.action("peers", "sync", kinds=("shell", "cli"))
    async def sync(_peer, _args):
        return await one_round()

    daemon.background.append(loop)
