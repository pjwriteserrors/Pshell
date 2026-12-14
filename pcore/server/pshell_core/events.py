"""Events for the portal and the PC relay over one WebSocket.

Each client has a bounded queue: a client that stops reading loses events
instead of growing core's memory. The first message tells a new client the
whole state (services, guard, last sample) so it never has to ask.
An event `to` some members reaches only their browsers and devices (the
member of a device is its owner, as for the calendar). An event kind with a
view in `views` (access.py: the events about one device) is cut per client:
the view gets (data, member, admin) and returns what that client may see,
or None. A device without
`read` (the phone's NAS token) may listen too, but hears only events `to`
its member and gets an empty hello.
`?quiet=1` is a presence socket (the phone's base app, open for good): an
empty hello, no heartbeat from core, and of the events only QUIET_KINDS `to`
its member (netcore wakes the Calendar app with them, so a reminder made on
the PC rings on the phone in time); the client pings and core
drops it after QUIET_TIMEOUT of silence. A device counts online while any of
its sockets is open.
"""
import asyncio
import json
import time

from aiohttp import web, WSMsgType

from .auth import Refused

QUEUE = 500
QUIET_TIMEOUT = 180    # a quiet socket that sent nothing for this long is gone
QUIET_KINDS = {"reminder", "reminders", "reminder_ack", "reminder_snooze"}


class Hub:
    def __init__(self):
        self.clients = {}          # queue → (the member behind it or "", may read everything, admin)
        self.quiet = {}            # queue → the member of a presence socket (QUIET_KINDS only)
        self.hello = lambda: {}
        self.views = {}            # kind → fn(data, member, admin) → data or None
        self.admin_of = lambda who: who.admin
        self.listeners = []        # core's own parts that follow events: fn(kind, data)

    def emit(self, kind, to=None, **data):
        """→ the members it reached (with `to`)"""
        at = time.time()
        text = json.dumps({"type": kind, "at": at, **data}, default=str)
        for listener in self.listeners:
            try:
                listener(kind, data)
            except Exception as error:  # noqa: BLE001 – an event must reach the clients
                print("listener:", repr(error), flush=True)
        reached = set()
        view = self.views.get(kind)
        cut = {}
        for queue, (member, full, admin) in list(self.clients.items()):
            if to is None and not full:
                continue
            if to is not None and member not in to:
                continue
            out = text
            if view is not None:
                key = (member, admin)
                if key not in cut:
                    try:
                        seen = view(data, member, admin)
                    except Exception as error:  # noqa: BLE001 – a broken view hides the event
                        print("view:", kind, repr(error), flush=True)
                        seen = None
                    cut[key] = None if seen is None else json.dumps({"type": kind, "at": at, **seen}, default=str)
                out = cut[key]
                if out is None:
                    continue
            if queue.qsize() < QUEUE:
                queue.put_nowait(out)
                reached.add(member)
        if to is not None and kind in QUIET_KINDS:
            for queue, member in list(self.quiet.items()):
                if member in to and queue.qsize() < QUEUE:
                    queue.put_nowait(text)
                    reached.add(member)
        return reached

    async def handler(self, request):
        who = request.get("who")
        if who is None:
            raise Refused(401, "Sign in first", "auth")
        full = who.can("read")
        owner = member(request)
        if not full and not owner:
            raise Refused(403, "This needs read", "forbidden")
        quiet = request.query.get("quiet") == "1"
        ws = (web.WebSocketResponse(receive_timeout=QUIET_TIMEOUT) if quiet
              else web.WebSocketResponse(heartbeat=25))
        await ws.prepare(request)
        queue = asyncio.Queue()
        if not quiet:
            self.clients[queue] = (owner, full, bool(self.admin_of(who)))
        elif owner:
            self.quiet[queue] = owner
        hello = self.hello(request) if full and not quiet else {}
        await ws.send_str(json.dumps({"type": "hello", "at": time.time(), **hello}, default=str))

        async def pump():
            while True:
                await ws.send_str(await queue.get())

        auth = request.app.get("auth")
        device = who.id if who.kind == "device" and auth is not None else None
        if device:
            auth.socket(device, 1)      # a device counts online while its socket is open
        sender = asyncio.ensure_future(pump())
        try:
            async for message in ws:
                if message.type == WSMsgType.TEXT and message.data.strip() == '{"op":"ping"}':
                    if device:
                        auth.alive(device)
                    await ws.send_str('{"type":"pong"}')
                elif message.type in (WSMsgType.ERROR, WSMsgType.CLOSE):
                    break
        except asyncio.TimeoutError:
            await ws.close()
        finally:
            sender.cancel()
            self.clients.pop(queue, None)
            self.quiet.pop(queue, None)
            if device:
                auth.socket(device, -1)
        return ws


def member(request):
    from .auth import Refused
    from .calendar import member_of
    try:
        return member_of(request, request["who"])
    except Refused:
        return ""
