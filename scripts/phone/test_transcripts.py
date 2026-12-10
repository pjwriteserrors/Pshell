#!/usr/bin/python3
"""The agent transcript for the Work app (features/transcripts.py `turns`):
written like Claude Code and Codex write theirs.

  scripts/phone/test_transcripts.py
"""

import asyncio
import json
import os
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))

from pshell_phone.features import transcripts  # noqa: E402


def user(text, at="2026-12-10T14:02:00Z", **extra):
    return {"type": "user", "timestamp": at, "cwd": "/home/lu/shell", "message": {"role": "user", "content": text}} | extra


def assistant(*blocks, at="2026-12-10T14:19:00Z"):
    return {"type": "assistant", "timestamp": at, "cwd": "/home/lu/shell", "message": {"role": "assistant", "content": list(blocks)}}


def tool(name, **args):
    return {"type": "tool_use", "id": "t", "name": name, "input": args}


def result():
    return {"type": "user", "timestamp": "x", "message": {"role": "user", "content": [{"type": "tool_result", "tool_use_id": "t", "content": "ok"}]}}


class Hub:
    def __init__(self):
        self.actions = {}

    def action(self, topic, name):
        def wrap(fn):
            self.actions[(topic, name)] = fn
            return fn
        return wrap


class Turns(unittest.TestCase):
    def setUp(self):
        self.home = tempfile.TemporaryDirectory()
        self.addCleanup(self.home.cleanup)
        self.root = Path(self.home.name)
        self.patch = mock.patch.object(Path, "home", return_value=self.root)
        self.patch.start()
        self.addCleanup(self.patch.stop)
        self.project = self.root / ".claude" / "projects" / "-home-lu-shell"
        self.project.mkdir(parents=True)

    def write(self, name, entries, mtime=None):
        path = self.project / name
        path.write_text("\n".join(json.dumps(e) for e in entries) + "\n")
        if mtime:
            os.utime(path, (mtime, mtime))
        return path

    def session(self):
        return [
            {"type": "ai-title", "title": "Smart Home app"},
            user("<command-name>/clear</command-name>"),
            user("Add the washer card to the Home tab<system-reminder>secret</system-reminder>"),
            user("meta", isMeta=True),
            assistant({"type": "thinking", "thinking": "hm"}),
            assistant(tool("Read", file_path="/x/HomeScreen.kt")),
            result(),
            assistant(tool("Read", file_path="/x/Washer.kt")),
            result(),
            assistant(tool("Edit", file_path="/x/HomeScreen.kt", old_string="a\nb", new_string="a\nc\nd")),
            result(),
            assistant(tool("Edit", file_path="/x/HomeScreen.kt", old_string="", new_string="e")),
            result(),
            assistant(tool("Bash", command="./build.sh :apps:smarthome:assembleDebug", description="Build the app")),
            result(),
            assistant({"type": "text", "text": "The washer card shows the program. `:apps:smarthome` builds."}),
            assistant({"type": "text", "text": "Build passes. Should I deploy pcore now?"}, at="2026-12-10T14:20:00Z"),
            {"type": "assistant", "isSidechain": True, "message": {"content": [{"type": "text", "text": "subagent"}]}},
        ]

    def test_turns_of_a_session(self):
        found = transcripts.claude_turns(self.write("a.jsonl", self.session()))
        self.assertEqual(found["title"], "Smart Home app")
        self.assertEqual(found["cwd"], "/home/lu/shell")
        kinds = [(t["kind"], t["text"]) for t in found["turns"]]
        self.assertEqual(kinds, [
            ("you", "Add the washer card to the Home tab"),
            ("tool", "Read HomeScreen.kt, Washer.kt"),
            ("tool", "Edited HomeScreen.kt (+3 −1)"),
            ("tool", "Ran Build the app"),
            ("agent", "The washer card shows the program. `:apps:smarthome` builds.\n\nBuild passes. Should I deploy pcore now?"),
        ])
        self.assertEqual(found["turns"][1]["tool"], "Read")
        self.assertEqual(found["turns"][-1]["at"], "2026-12-10T14:20:00Z")

    def test_bounded_and_trimmed(self):
        entries = []
        for n in range(60):
            entries.append(user(f"question {n}"))
            entries.append(assistant({"type": "text", "text": "x" * 9000}))
        found = transcripts.claude_turns(self.write("b.jsonl", entries))
        self.assertEqual(len(found["turns"]), transcripts.TURNS)
        self.assertEqual(found["turns"][-2]["text"], "question 59")
        self.assertLessEqual(len(found["turns"][-1]["text"]), transcripts.TEXT)
        self.assertTrue(found["turns"][-1]["text"].endswith("…"))
        self.assertEqual(len(transcripts.claude_turns(self.project / "b.jsonl", 5)["turns"]), 5)

    def test_action_finds_the_window_by_title(self):
        self.write("old.jsonl", self.session(), mtime=1000)
        self.write("new.jsonl", [{"type": "ai-title", "title": "Other"}, user("hi"), assistant({"type": "text", "text": "hello"})], mtime=2000)
        hub = Hub()
        transcripts.setup(hub, None)
        turns = hub.actions[("transcript", "turns")]
        named = asyncio.run(turns(None, {"topic": "smart home app"}))
        self.assertEqual(named["title"], "Smart Home app")
        newest = asyncio.run(turns(None, {"topic": "nothing like it"}))
        self.assertEqual(newest["title"], "Other")
        again = asyncio.run(turns(None, {"file": named["file"], "limit": 2}))
        self.assertEqual(len(again["turns"]), 2)
        # a file outside the transcripts is not read
        outside = self.root / "x.jsonl"
        outside.write_text(json.dumps(user("secret")) + "\n")
        self.assertEqual(asyncio.run(turns(None, {"file": str(outside), "topic": "Other"}))["title"], "Other")

    def test_codex(self):
        root = self.root / ".codex" / "sessions" / "2026"
        root.mkdir(parents=True)
        path = root / "rollout.jsonl"
        lines = [
            {"type": "turn_context", "payload": {"cwd": "/w"}},
            {"type": "response_item", "timestamp": "t1", "payload": {"type": "message", "role": "user", "content": [{"type": "input_text", "text": "<environment_context>x</environment_context>"}]}},
            {"type": "response_item", "timestamp": "t2", "payload": {"type": "message", "role": "user", "content": [{"type": "input_text", "text": "Fix it"}]}},
            {"type": "response_item", "timestamp": "t3", "payload": {"type": "function_call", "name": "shell", "arguments": json.dumps({"command": ["bash", "-lc", "make test"]})}},
            {"type": "response_item", "timestamp": "t4", "payload": {"type": "message", "role": "assistant", "content": [{"type": "output_text", "text": "Fixed."}]}},
        ]
        path.write_text("\n".join(json.dumps(l) for l in lines))
        found = transcripts.codex_turns(path)
        self.assertEqual([(t["kind"], t["text"]) for t in found["turns"]], [("you", "Fix it"), ("tool", "Ran bash -lc make test"), ("agent", "Fixed.")])
        self.assertEqual(found["cwd"], "/w")


if __name__ == "__main__":
    unittest.main()
