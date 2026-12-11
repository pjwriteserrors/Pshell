"""alarms: the task manager's alerts (busy process, heat, memory …) reach
the phone within seconds, as an event the base app hands to the System app.

The shell tells the daemon of each new one (core/phone/SystemTopic.qml,
event `system.alert`); the daemon keeps it from the phones and passes it on
by the rules of the PC's notifications to the phone
(core/phone/NotificationsTopic.qml, followed while a phone is linked):
mode "away" (the default) only while nobody sits at the PC, "always", or
"off". The desktop showed it already when the user is there.

    system.alert  {id, pc, kind, key, name, text, detail, at}

A phone that was not linked hears the ones of the last half hour it missed
when it comes back. The System app posts one notification per PC and kind,
for alerts newer than the last it saw of that PC, so this and its 15-minute
look at `system` › tasks.alerts never tell one twice.
"""

import asyncio
import time

from .. import config
from .agents import deliver

KEEP = 10
FRESH = 30 * 60_000


def alarm(data, host=""):
    """What the phone hears of an alert of the shell; None for one that is not."""
    if not isinstance(data, dict):
        return None
    kind = str(data.get("kind") or "")
    try:
        at = int(data.get("at"))
    except (TypeError, ValueError):
        return None
    if not kind or at <= 0:
        return None
    return {
        "id": str(data.get("id") or f"{kind}-{at}"),
        "pc": host,
        "kind": kind,
        "key": str(data.get("key") or ""),
        "name": str(data.get("name") or ""),
        "text": str(data.get("text") or "")[:300],
        "detail": str(data.get("detail") or "")[:600],
        "at": at,
    }


def due(recent, told, now):
    """The alarms a phone has not heard yet that are still worth telling, oldest first."""
    return [entry for entry in recent if entry["id"] not in told and now - entry["at"] < FRESH]


def setup(hub, daemon):
    hub.claimed.add(("system", "alert"))
    recent = []  # alarms meant for the phones, oldest first
    told = {}  # phone device id → ids it heard
    lock = asyncio.Lock()

    def phones():
        return {peer.device_id for peer in hub.phones() if peer.device_id and not getattr(peer, "watch", False)}

    async def pin():
        on = phones() and hub.allowed("system") and hub.allowed("notifications")
        await hub.pin("alarms", {"notifications"} if on else set())

    async def tell():
        async with lock:
            now = int(time.time() * 1000)
            ids = {entry["id"] for entry in recent}
            for device in phones():
                mine = told.setdefault(device, set())
                mine &= ids
                for entry in due(recent, mine, now):
                    await hub.emit("system", "alert", entry, device_id=device)
                    mine.add(entry["id"])

    @hub.on_event("system", "alert")
    async def heard(source, data):
        if source is None or source.kind != "shell":
            return
        entry = alarm(data, config.hostname())
        if entry is None or not deliver(hub.state.get("notifications") if hub.allowed("notifications") else None):
            return
        recent.append(entry)
        del recent[:-KEEP]
        await tell()

    @hub.hook("connect")
    async def connected(peer):
        if peer.kind != "phone":
            return
        await pin()
        await tell()

    @hub.hook("disconnect")
    async def disconnected(peer):
        if peer.kind == "phone":
            await pin()

    @hub.hook("plugins")
    async def switched(plugins):
        await pin()
