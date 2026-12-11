#!/usr/bin/python3
"""Push for waiting agents (pshell_phone/features/agents.py): while a phone is
linked the daemon follows the shell's `agents` and `notifications`, tells
each phone `agents.waiting` once an agent waits and `agents.resolved` once it
no longer does, by the rules of the PC's notifications to the phone.

  scripts/phone/test_agents.py
"""

import asyncio
import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from pshell_phone.features import agents  # noqa: E402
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

    def events(self, name=None):
        return [m for m in self.messages if m.get("type") == "event" and m["topic"] == "agents" and (name is None or m["name"] == name)]

    def wants(self):
        return [m["topics"] for m in self.messages if m.get("type") == "want"]


def agent(window, state="waiting", question="Run the tests?", since=1000, **extra):
    return dict({"window": window, "agent": "Claude", "state": state, "topic": "pshell", "question": question,
                 "waitingSince": since, "host": "cogi", "since": 0, "app": "kitty", "focused": False}, **extra)


class Push(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        self.hub = Hub(devices=type("Devices", (), {"list": []})())
        self.plugins = {"phone": True, "agents": True, "phone-mirror": True}
        self.hub.plugins = lambda: self.plugins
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

    async def test_a_linked_phone_makes_the_shell_publish_agents_and_notifications(self):
        self.assertEqual(self.shell.wants()[-1], ["agents", "notifications"])
        await self.hub.detach(self.phone)
        await self.settle()
        self.assertEqual(self.shell.wants()[-1], [])

    async def test_away_waiting_is_told_then_resolved(self):
        await self.state("notifications", {"mode": "away", "away": True})
        await self.state("agents", {"agents": [agent(7), agent(8, state="busy")]})
        [event] = self.phone.events("waiting")
        self.assertEqual(event["data"], {"window": 7, "agent": "Claude", "topic": "pshell", "question": "Run the tests?", "waitingSince": 1000, "host": "cogi"})
        # the same snapshot again tells nothing new
        await self.state("agents", {"agents": [agent(7), agent(8, state="busy", since=5)]})
        self.assertEqual(len(self.phone.events("waiting")), 1)
        # answered: it works again
        await self.state("agents", {"agents": [agent(7, state="busy"), agent(8, state="busy")]})
        [gone] = self.phone.events("resolved")
        self.assertEqual(gone["data"], {"window": 7})

    async def test_at_the_pc_nothing_until_the_user_leaves(self):
        await self.state("notifications", {"mode": "away", "away": False})
        await self.state("agents", {"agents": [agent(7)]})
        self.assertEqual(self.phone.events(), [])
        await self.state("notifications", {"mode": "away", "away": True})
        self.assertEqual([e["data"]["window"] for e in self.phone.events("waiting")], [7])
        # back at the PC: what was told stays until it is answered
        await self.state("notifications", {"mode": "away", "away": False})
        self.assertEqual(self.phone.events("resolved"), [])
        # a new question of the same agent updates it, a new agent is not told
        await self.state("agents", {"agents": [agent(7, question="Deploy?"), agent(9)]})
        self.assertEqual([e["data"]["question"] for e in self.phone.events("waiting")], ["Run the tests?", "Deploy?"])
        await self.state("agents", {"agents": []})
        self.assertEqual([e["data"]["window"] for e in self.phone.events("resolved")], [7])

    async def test_modes_always_and_off(self):
        await self.state("notifications", {"mode": "always", "away": False})
        await self.state("agents", {"agents": [agent(7)]})
        self.assertEqual(len(self.phone.events("waiting")), 1)
        await self.state("notifications", {"mode": "off", "away": True})
        await self.state("agents", {"agents": [agent(7), agent(9)]})
        self.assertEqual(len(self.phone.events("waiting")), 1)

    async def test_a_phone_that_comes_back_hears_what_changed(self):
        await self.state("notifications", {"mode": "always", "away": False})
        await self.state("agents", {"agents": [agent(7)]})
        await self.hub.detach(self.phone)
        await self.state("agents", {"agents": [agent(9)]})
        again = Seen("phone", "phone-a")
        other = Seen("phone", "phone-b")
        watch = Seen("phone", "watch-a", watch=True)
        await self.hub.attach(again)
        await self.hub.attach(other)
        await self.hub.attach(watch)
        await self.settle()
        self.assertEqual([e["data"]["window"] for e in again.events("resolved")], [7])
        self.assertEqual([e["data"]["window"] for e in again.events("waiting")], [9])
        self.assertEqual([e["data"]["window"] for e in other.events("waiting")], [9])
        self.assertEqual(other.events("resolved"), [])
        self.assertEqual(watch.events(), [])

    async def test_the_plugin_off_tells_nothing(self):
        self.plugins["agents"] = False
        await self.state("notifications", {"mode": "always"})
        await self.state("agents", {"agents": [agent(7)]})
        self.assertEqual(self.phone.events(), [])

    def test_pure_parts(self):
        self.assertTrue(agents.deliver(None))
        self.assertFalse(agents.deliver({"mode": "away", "away": False}))
        self.assertEqual(list(agents.waiting({"agents": [agent("x"), agent(3, state="busy"), "junk", agent(4)]})), [4])
        entry = agents.waiting({"agents": [agent(4)]})
        self.assertEqual(agents.plan({4: entry[4], 5: {}}, entry, False), ([], [5]))


if __name__ == "__main__":
    unittest.main()
