"""Presence (docs/core.md "Presence"): where a member is, so that a
notification rings where they are. On the PC while they sit at one, on the
phone while it is in hand, on the watch while neither.

Each device says for itself (`PUT /api/presence/self`, devices only):

    here    the user is at it: a PC not locked and used within the minute
            (or a player holding idle off), a phone on and unlocked
    since   epoch ms when `here` last changed (a phone counts as in hand
            for PHONE_GRACE after it was put away)
    watch   the watch gets notifications through this device now
    mirror  a PC's mirror mode ("away" | "always" | "off"): "always" wants
            the phone to ring even while the user sits at the PC

Each field may come alone and keeps what was said before (the phone's base
app says `here`, its Health app `watch`, with the same device token).
A device says it again every minute while `here` or `watch` holds; a word
older than FRESH counts for nothing, so a device that died is nobody there
and no watch. Kept in memory only: after a restart of core every device
says it again within the minute.

What follows for the member (`GET /api/presence`, event `presence` to the
member, on every change):

    atPc     somebody at one of the member's PCs
    atPhone  a phone of the member in hand
    watch    the watch has the notifications
    quiet    the phones keep quiet: not in hand, and the user at a PC or
             the watch has them
    where    "pc" | "phone" | "away"
"""
import asyncio
import time

from .auth import Refused
from .services import body
from .sync import member

FRESH = 150             # seconds a word counts
PHONE_GRACE = 30        # seconds a phone counts as in hand after it was put away
TICK = 5                # how often expiries are looked for
MIRRORS = ("away", "always", "off")
PCS = ("pc", "laptop")


def decide(entries, now):
    """entries: [{kind, here, since (ms), watch, mirror, at (s)}] → what follows."""
    fresh = [e for e in entries if now - e["at"] < FRESH]
    pcs = [e for e in fresh if e["kind"] in PCS and e["here"]]
    at_pc = bool(pcs)
    at_phone = any(e["kind"] == "phone" and (e["here"] or now - e["since"] / 1000 < PHONE_GRACE) for e in fresh)
    watch = any(e["watch"] for e in fresh)
    loud_at_pc = any(e["mirror"] == "always" for e in pcs)
    quiet = not at_phone and ((at_pc and not loud_at_pc) or watch)
    where = "pc" if at_pc else "phone" if at_phone else "away"
    return {"atPc": at_pc, "atPhone": at_phone, "watch": watch, "quiet": quiet, "where": where}


class Presence:
    def __init__(self, hub, auth):
        self.hub = hub
        self.auth = auth
        self.entries = {}       # owner → device → entry
        self.last = {}          # owner → what was last told

    def put(self, owner, device, data, now=None):
        now = now or time.time()
        row = self.auth.device(device) or {}
        before = self.entries.get(owner, {}).get(device) or {"here": False, "since": now * 1000, "watch": False, "mirror": "away"}
        here = data.get("here", before["here"])
        if not isinstance(here, bool):
            raise ValueError("here is true or false")
        watch = data.get("watch", before["watch"])
        if not isinstance(watch, bool):
            raise ValueError("watch is true or false")
        since = data.get("since")
        if not isinstance(since, (int, float)) or isinstance(since, bool) or since <= 0:
            since = before["since"] if here == before["here"] else now * 1000
        mirror = str(data.get("mirror") or before["mirror"])
        if mirror not in MIRRORS:
            raise ValueError("mirror is away, always or off")
        self.entries.setdefault(owner, {})[device] = {
            "device": device, "name": row.get("name") or "", "kind": row.get("kind") or "other",
            "here": here, "since": float(since), "watch": watch, "mirror": mirror, "at": now,
        }
        self.tell(owner, now)
        return self.state(owner, now)

    def remove(self, owner, device):
        if self.entries.get(owner, {}).pop(device, None) is not None:
            self.tell(owner)

    def device_removed(self, device):
        for owner in list(self.entries):
            self.remove(owner, device)

    def state(self, owner, now=None):
        now = now or time.time()
        entries = list(self.entries.get(owner, {}).values())
        devices = [{key: e[key] for key in ("device", "name", "kind", "here", "since", "watch", "mirror", "at")}
                   for e in entries if now - e["at"] < FRESH]
        return {**decide(entries, now), "devices": devices}

    def tell(self, owner, now=None):
        decided = decide(list(self.entries.get(owner, {}).values()), now or time.time())
        if self.last.get(owner) != decided:
            self.last[owner] = decided
            self.hub.emit("presence", to={owner}, **decided)

    async def run(self):
        """Words that run out (FRESH, PHONE_GRACE) change what follows without anybody saying so."""
        while True:
            await asyncio.sleep(TICK)
            now = time.time()
            for owner in list(self.entries):
                gone = [d for d, e in self.entries[owner].items() if now - e["at"] > 24 * 3600]
                for device in gone:
                    del self.entries[owner][device]
                try:
                    self.tell(owner, now)
                except Exception as error:  # noqa: BLE001 – the loop must go on
                    print("presence:", repr(error), flush=True)


def on_event(app):
    def listener(kind, data):
        if kind == "device" and data.get("action") == "revoked":
            device = data.get("device") or {}
            app["presence"].device_removed(device.get("id") if isinstance(device, dict) else str(device))
    return listener


# ── HTTP ───────────────────────────────────────────────────────────────────
async def get_presence(request):
    return request.app["presence"].state(member(request))


async def put_self(request):
    owner = member(request)
    who = request["who"]
    if who.kind != "device":
        raise Refused(403, "Only a device says where its user is", "forbidden")
    return request.app["presence"].put(owner, who.id, await body(request))


def routes(app):
    app.router.add_get("/api/presence", get_presence)
    app.router.add_put("/api/presence/self", put_self)
