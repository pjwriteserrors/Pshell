#!/usr/bin/python3
"""The PC as the workout's coach (pshell_phone/features/train.py): what the
phone sends reaches the shell cleaned and on the PC's clock, the shell's
buttons reach only the phone that runs the session, the workout playlist is
found, a silent session ends by itself.

  scripts/phone/test_train.py
"""

import asyncio
import json
import os
import sys
import tempfile
import time
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from pshell_phone.features import train  # noqa: E402
from pshell_phone.hub import Hub, Peer, Refused  # noqa: E402


class Seen(Peer):
    def __init__(self, kind, device=None):
        super().__init__()
        self.kind = kind
        self.device = {"id": device} if device else None
        self.messages = []

    async def send(self, message):
        self.messages.append(message)

    def events(self, name=None):
        return [m for m in self.messages if m.get("type") == "event" and (name is None or m["name"] == name)]


class Daemon:
    def __init__(self):
        self.background = []


STATE = {
    "id": "1796900000000", "day": "Legs and core", "started": 1796900000000, "exercise": "Romanian_Deadlift",
    "name": "Romanian deadlift", "index": 1, "total": 5, "set": 2, "sets": 4, "reps": 10, "kg": 16, "rest_ms": 52_000,
    "rest_total": 90, "hr": 128, "next": {"name": "Walking lunges", "sets": 3, "reps": 12, "kg": 0},
    "logged": [{"reps": 10, "kg": 16}, {"reps": 10, "kg": 16}], "done_sets": 6, "total_sets": 18, "secret": "x",
}


class Coach(unittest.IsolatedAsyncioTestCase):
    async def asyncSetUp(self):
        self.folder = tempfile.TemporaryDirectory()
        self.lists = Path(self.folder.name) / "Playlists"
        self.lists.mkdir()
        os.environ["PSHELL_PLAYLISTS_DIR"] = str(self.lists)
        os.environ["XDG_STATE_HOME"] = str(Path(self.folder.name) / "state")
        self.hub = Hub(devices=type("Devices", (), {"list": []})())
        self.plugins = {"phone": True, "train-coach": True}
        self.hub.plugins = lambda: self.plugins
        self.daemon = Daemon()
        train.setup(self.hub, self.daemon)
        self.shell = Seen("shell")
        self.phone = Seen("phone", "phone-a")
        self.other = Seen("phone", "phone-b")
        for peer in (self.shell, self.phone, self.other):
            self.hub.peers.add(peer)

    async def asyncTearDown(self):
        os.environ.pop("PSHELL_PLAYLISTS_DIR", None)
        os.environ.pop("XDG_STATE_HOME", None)
        self.folder.cleanup()

    async def test_the_state_reaches_the_shell_cleaned_and_on_the_pc_clock(self):
        before = train.now_ms()
        answer = await self.hub.call("train", "coach", STATE, origin=self.phone)
        self.assertEqual(answer, {"shown": True})
        [event] = self.shell.events("coach")
        data = event["data"]
        self.assertEqual(data["name"], "Romanian deadlift")
        self.assertEqual(data["device"], "phone-a")
        self.assertNotIn("secret", data)
        self.assertNotIn("rest_ms", data)
        self.assertTrue(before + 52_000 <= data["rest_until"] <= train.now_ms() + 52_000)
        self.assertEqual(data["next"], {"name": "Walking lunges", "sets": 3, "reps": 12, "kg": 0, "hold": False})
        self.assertEqual(len(data["logged"]), 2)
        # the phones do not get it back
        self.assertEqual(self.phone.events(), [])
        self.assertEqual(self.other.events(), [])
        self.assertEqual((await self.hub.call("train", "get", {}, origin=self.shell))["session"]["id"], STATE["id"])

    async def test_no_rest_is_zero_and_odd_values_are_bounded(self):
        await self.hub.call("train", "coach", dict(STATE, rest_ms=0, hr="fast", kg=-3, next="?"), origin=self.phone)
        data = self.shell.events("coach")[0]["data"]
        self.assertEqual((data["rest_until"], data["hr"], data["kg"], data["next"]), (0, None, 0, None))
        with self.assertRaises(Refused):
            await self.hub.call("train", "coach", dict(STATE, id=""), origin=self.phone)

    async def test_a_pause_holds_the_rest_and_starts_on_the_pc_clock(self):
        await self.hub.call("train", "coach", dict(STATE, paused=True, paused_ms=30_000), origin=self.phone)
        data = self.shell.events("coach")[0]["data"]
        self.assertEqual((data["paused"], data["rest_until"], data["rest_held"]), (True, 0, 52_000))
        self.assertTrue(train.now_ms() - 31_000 <= data["paused_since"] <= train.now_ms() - 30_000)
        await self.hub.call("train", "act", {"action": "resume"}, origin=self.shell)
        self.assertEqual(self.phone.events("action")[0]["data"]["action"], "resume")

    async def test_the_shells_buttons_reach_only_the_phone_of_the_session(self):
        with self.assertRaises(Refused) as caught:
            await self.hub.call("train", "act", {"action": "done"}, origin=self.shell)
        self.assertEqual(caught.exception.code, "no-session")
        await self.hub.call("train", "coach", STATE, origin=self.phone)
        await self.hub.call("train", "act", {"action": "more"}, origin=self.shell)
        [event] = self.phone.events("action")
        self.assertEqual(event["data"], {"action": "more", "id": STATE["id"]})
        self.assertEqual(self.other.events(), [])
        with self.assertRaises(Refused):
            await self.hub.call("train", "act", {"action": "dance"}, origin=self.shell)
        # a phone cannot press the PC's buttons, the shell cannot send a session
        with self.assertRaises(Refused):
            await self.hub.call("train", "act", {"action": "done"}, origin=self.other)
        with self.assertRaises(Refused):
            await self.hub.call("train", "coach", STATE, origin=self.shell)

    async def test_end_only_ends_that_session(self):
        await self.hub.call("train", "coach", STATE, origin=self.phone)
        await self.hub.call("train", "end", {"id": "another"}, origin=self.phone)
        self.assertEqual(self.shell.events("end"), [])
        await self.hub.call("train", "end", {"id": STATE["id"]}, origin=self.phone)
        self.assertEqual(self.shell.events("end")[0]["data"], {"id": STATE["id"]})
        self.assertIsNone((await self.hub.call("train", "get", {}, origin=self.shell))["session"])

    async def test_a_silent_session_ends_by_itself(self):
        await self.hub.call("train", "coach", STATE, origin=self.phone)
        coach = self.daemon.train_coach
        await coach.expire()
        self.assertEqual(self.shell.events("end"), [])
        coach.heard = time.monotonic() - train.STALE - 1
        await coach.expire()
        self.assertEqual(len(self.shell.events("end")), 1)
        self.assertIsNone(coach.session)

    async def test_the_plugin_off_refuses(self):
        self.plugins["train-coach"] = False
        with self.assertRaises(Refused) as caught:
            await self.hub.call("train", "coach", STATE, origin=self.phone)
        self.assertEqual(caught.exception.code, "plugin-off")

    async def test_the_workout_playlist(self):
        (self.lists / "Run.m3u8").write_text("#EXTM3U\n#PLAYLIST:Running\n/nas/a.flac\n")
        (self.lists / "Workout.m3u8").write_text("#EXTM3U\n#PLAYLIST:Workout\n/nas/b.flac\n")
        await self.hub.call("train", "coach", dict(STATE, playlist=True), origin=self.phone)
        data = self.shell.events("coach")[0]["data"]
        self.assertEqual(data["playlist_name"], "Workout")
        self.assertTrue(data["playlist_path"].endswith("Workout.m3u8"))
        # without the switch none
        await self.hub.call("train", "coach", dict(STATE, id="2"), origin=self.phone)
        self.assertNotIn("playlist_path", self.shell.events("coach")[1]["data"])

    def test_finding_a_playlist(self):
        (self.lists / "a.m3u8").write_text("#EXTM3U\n#PLAYLIST:Leg day\n")
        (self.lists / "b.m3u8").write_text("#EXTM3U\n#PLAYLIST:Gym bangers\n")
        (self.lists / "c.m3u8").write_text("#EXTM3U\n")
        self.assertEqual(train.find_playlist("leg day")[0], "Leg day")
        self.assertEqual(train.find_playlist("c")[0], "c")
        # the chosen one missing: one that sounds like training
        self.assertEqual(train.find_playlist("Workout")[0], "Gym bangers")
        (self.lists / "b.m3u8").unlink()
        self.assertIsNone(train.find_playlist("Workout"))
        self.assertIsNone(train.find_playlist("x", self.lists / "missing"))

    def test_the_name_comes_from_the_music_players_settings(self):
        self.assertEqual(train.playlist_name(), "Workout")
        state = Path(os.environ["XDG_STATE_HOME"]) / "pshell"
        state.mkdir(parents=True)
        (state / "music.json").write_text(json.dumps({"workoutPlaylist": "Leg day"}))
        self.assertEqual(train.playlist_name(), "Leg day")

    async def test_a_card_is_shown(self):
        await self.hub.call("train", "card", {"name": "Diamond push-ups", "rarity": "Legendary", "sub": "Chest · level 10", "number": "#769"}, origin=self.phone)
        [event] = self.shell.events("card")
        self.assertEqual(event["data"]["rarity"], "legendary")
        await self.hub.call("train", "card", {"name": "X", "rarity": "shiny"}, origin=self.phone)
        self.assertEqual(self.shell.events("card")[1]["data"]["rarity"], "common")
        with self.assertRaises(Refused):
            await self.hub.call("train", "card", {}, origin=self.phone)


if __name__ == "__main__":
    unittest.main()
