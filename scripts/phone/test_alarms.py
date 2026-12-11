#!/usr/bin/python3
"""Push for alarms (pshell_phone/features/alarms.py): the shell's
`system.alert` stays with the daemon, which tells each linked phone by the
rules of the PC's notifications to the phone, and a phone that comes back
what it missed of the last half hour.

  scripts/phone/test_alarms.py
"""

import asyncio
import sys
import time
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from pshell_phone.features import agents, alarms  # noqa: E402
from pshell_phone.hub import Hub, Peer  # noqa: E402


class Seen(Peer):
    def __init__(self, kind, device=None, watch=False):
        super().__init__()
        self.kind = kind
        self.device = {"id": device} if device else None
        self.watch = watch
        self.messages = []

    async def send(self, message):
        self.messages.append(message)

    def alarms(self):
        return [m["data"] for m in self.messages if m.get("type") == "event" and m["topic"] == "system"]

    def wants(self):
        return [m["topics"] for m in self.messages if m.get("type") == "want"]


def alert(kind="heat", at=None, **extra):
    at = at or int(time.time() * 1000)
    return dict({"id": f"{kind}-{at}", "kind": kind, "key": "cpu", "name": "", "text": "The processor is at 96 °C", "detail": "ffmpeg 612 %", "at": at}, **extra)


class Push(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        self.hub = Hub(devices=type("Devices", (), {"list": []})())
        self.plugins = {"phone": True, "system-monitor": True, "phone-mirror": True, "agents": True}
        self.hub.plugins = lambda: self.plugins
        alarms.setup(self.hub, None)
        agents.setup(self.hub, None)
        self.shell = Seen("shell")
        self.phone = Seen("phone", "phone-a")
        await self.hub.attach(self.shell)
        await self.hub.attach(self.phone)
        await self.settle()

    async def settle(self):
        for _ in range(5):
            if self.hub.tasks:
                await asyncio.gather(*list(self.hub.tasks), return_exceptions=True)
            await asyncio.sleep(0)

    async def state(self, topic, data):
        await self.hub.receive(self.shell, {"type": "state", "topic": topic, "data": data})
        await self.settle()

    async def shout(self, data):
        await self.hub.receive(self.shell, {"type": "event", "topic": "system", "name": "alert", "data": data})
        await self.settle()

    async def test_pins_are_shared_with_agents(self):
        self.assertEqual(self.shell.wants()[-1], ["agents", "notifications"])
        self.plugins["agents"] = False
        await self.hub.pin("agents", set())
        self.assertEqual(self.shell.wants()[-1], ["notifications"])
        await self.hub.detach(self.phone)
        await self.settle()
        self.assertEqual(self.shell.wants()[-1], [])

    async def test_away_an_alert_is_told_once_and_the_shells_own_event_stays_here(self):
        await self.state("notifications", {"mode": "away", "away": True})
        await self.shout(alert())
        [told] = self.phone.alarms()
        self.assertEqual(set(told), {"id", "pc", "kind", "key", "name", "text", "detail", "at"})
        self.assertEqual(told["kind"], "heat")
        self.assertEqual(self.phone.alarms(), [told])

    async def test_at_the_pc_nothing_also_later(self):
        await self.state("notifications", {"mode": "away", "away": False})
        await self.shout(alert())
        self.assertEqual(self.phone.alarms(), [])
        await self.state("notifications", {"mode": "away", "away": True})
        self.assertEqual(self.phone.alarms(), [])

    async def test_modes_always_and_off(self):
        await self.state("notifications", {"mode": "always", "away": False})
        await self.shout(alert("busy"))
        await self.state("notifications", {"mode": "off", "away": True})
        await self.shout(alert("memory"))
        self.assertEqual([a["kind"] for a in self.phone.alarms()], ["busy"])

    async def test_a_phone_that_comes_back_hears_what_it_missed(self):
        await self.state("notifications", {"mode": "always"})
        await self.shout(alert("heat"))
        await self.hub.detach(self.phone)
        await self.settle()
        await self.shout(alert("busy", at=int(time.time() * 1000) + 1))
        await self.shout(alert("leak", at=int(time.time() * 1000) - alarms.FRESH - 1))
        again = Seen("phone", "phone-a")
        other = Seen("phone", "phone-b")
        watch = Seen("phone", "watch-a", watch=True)
        for peer in (again, other, watch):
            await self.hub.attach(peer)
        await self.settle()
        self.assertEqual([a["kind"] for a in again.alarms()], ["busy"])
        self.assertEqual([a["kind"] for a in other.alarms()], ["heat", "busy"])
        self.assertEqual(watch.alarms(), [])

    async def test_system_monitor_off_tells_nothing(self):
        self.plugins["system-monitor"] = False
        await self.state("notifications", {"mode": "always"})
        await self.shout(alert())
        self.assertEqual(self.phone.alarms(), [])

    async def test_other_system_events_still_reach_the_phone(self):
        await self.hub.receive(self.shell, {"type": "event", "topic": "system", "name": "other", "data": {}})
        await self.settle()
        self.assertEqual(len(self.phone.alarms()), 1)

    def test_pure_parts(self):
        self.assertIsNone(alarms.alarm({"kind": "heat"}))
        self.assertIsNone(alarms.alarm("junk"))
        entry = alarms.alarm({"kind": "busy", "at": "5", "text": "x" * 400}, "cogi")
        self.assertEqual((entry["id"], entry["pc"], len(entry["text"])), ("busy-5", "cogi", 300))
        self.assertEqual(alarms.due([entry, dict(entry, id="b", at=alarms.FRESH + 10)], {"busy-5"}, alarms.FRESH + 20), [dict(entry, id="b", at=alarms.FRESH + 10)])


if __name__ == "__main__":
    unittest.main()
