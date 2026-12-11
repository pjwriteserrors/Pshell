"""agents: a coding agent that starts waiting for an answer reaches the
phone within seconds, as an event, and its notification goes again once it
no longer waits (answered on the PC or the phone, back at work, its window
gone).

The shell publishes the topic `agents` (core/phone/AgentsTopic.qml, fed by
scripts/agent_hook.py); while a phone is linked the daemon follows it and the
topic `notifications` ({mode, away}) itself and tells each phone:

    agents.waiting   {window, agent, topic, question, waitingSince, host}
    agents.resolved  {window}

The base app hands them to the Work app, which posts or cancels its
notification. Who is told follows the PC's notifications to the phone
(core/phone/NotificationsTopic.qml): mode "away" (the default) only while
nobody sits at the PC, "always", or "off". One that was told stays told when
the user comes back to the PC, until it no longer waits; one that waited
while the user sat here is told when the user leaves.
"""

import asyncio

PINNED = ("agents", "notifications")


def waiting(state):
    """window → what the phone hears of an agent that waits, from the topic's snapshot."""
    found = {}
    for entry in (state or {}).get("agents") or []:
        if not isinstance(entry, dict) or entry.get("state") != "waiting":
            continue
        try:
            window = int(entry.get("window"))
        except (TypeError, ValueError):
            continue
        found[window] = {
            "window": window,
            "agent": str(entry.get("agent") or "Agent"),
            "topic": str(entry.get("topic") or ""),
            "question": str(entry.get("question") or "")[:600],
            "waitingSince": int(entry.get("waitingSince") or 0),
            "host": str(entry.get("host") or ""),
        }
    return found


def deliver(notifications):
    """Whether a new waiting agent goes to the phone now, as the PC's notifications do."""
    if not isinstance(notifications, dict):
        # the mirror is off or not known yet: no word on where the user is
        return True
    mode = notifications.get("mode", "away")
    if mode == "off":
        return False
    if mode == "always":
        return True
    return bool(notifications.get("away"))


def plan(told, now, send):
    """What one phone is to hear: (waiting events, resolved windows).

    told: window → the entry the phone last heard; now: the waiting ones;
    send: whether new ones go out at all (deliver())."""
    post = [entry for window, entry in now.items() if told.get(window) != entry and (send or window in told)]
    gone = [window for window in told if window not in now]
    return post, gone


def setup(hub, daemon):
    told = {}  # phone device id → {window → entry}
    lock = asyncio.Lock()

    def phones():
        return {peer.device_id for peer in hub.phones() if peer.device_id and not getattr(peer, "watch", False)}

    async def pin():
        want = {topic for topic in PINNED if hub.allowed(topic)} if phones() and hub.allowed("agents") else set()
        if want != hub.pinned:
            hub.pinned = want
            await hub.update_wanted()

    async def tell():
        async with lock:
            if not hub.allowed("agents") or "agents" not in hub.state:
                return
            now = waiting(hub.state.get("agents"))
            send = deliver(hub.state.get("notifications") if hub.allowed("notifications") else None)
            for device in phones():
                mine = told.setdefault(device, {})
                post, gone = plan(mine, now, send)
                for window in gone:
                    await hub.emit("agents", "resolved", {"window": window}, device_id=device)
                    mine.pop(window, None)
                for entry in post:
                    await hub.emit("agents", "waiting", entry, device_id=device)
                    mine[entry["window"]] = entry

    @hub.hook("state")
    async def changed(topic, data):
        if topic in PINNED:
            await tell()

    @hub.hook("connect")
    async def connected(peer):
        if peer.kind != "phone":
            return
        await pin()
        # what changed while it was away: resolved ones and the ones waiting now
        await tell()

    @hub.hook("disconnect")
    async def disconnected(peer):
        if peer.kind == "phone":
            await pin()

    @hub.hook("plugins")
    async def switched(plugins):
        await pin()
