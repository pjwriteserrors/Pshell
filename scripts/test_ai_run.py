#!/usr/bin/env python3
"""scripts/ai_run.py: the CLIs' output read as the phone daemon and the
launcher need it, one conversation as one prompt, the shared default as a PC
can use it, and `run`/`ollama-chat` end to end with stand-in CLIs.

    python3 scripts/test_ai_run.py
"""
import json
import os
import subprocess
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

import ai_run  # noqa: E402

FAKE_CLAUDE = """#!/usr/bin/env python3
import json, os, sys
sys.stdin.read()
if os.environ.get("FAKE_SAY"):
    print(json.dumps({"type": "assistant", "message": {"content": [{"type": "text", "text": os.environ["FAKE_SAY"]}]}}))
    sys.exit(0)
for event in ({"type": "system", "subtype": "init", "model": "claude-opus-5-5"},
              {"type": "stream_event", "event": {"type": "content_block_delta", "delta": {"type": "text_delta", "text": "Hel"}}},
              {"type": "stream_event", "event": {"type": "content_block_delta", "delta": {"type": "text_delta", "text": "lo"}}},
              {"type": "result", "subtype": "success", "is_error": False, "result": "Hello"}):
    print(json.dumps(event), flush=True)
"""


class Readers(unittest.TestCase):
    def test_claude_deltas_thinking_and_errors(self):
        read = ai_run.ClaudeReader()
        self.assertEqual(read.feed({"type": "system", "subtype": "init", "model": "claude-haiku-5-5"}), [("model", "claude-haiku-5-5")])
        self.assertEqual(read.feed({"type": "stream_event", "event": {"type": "content_block_delta", "delta": {"type": "thinking_delta", "thinking": "so"}}}),
                         [("thinking", "so")])
        self.assertEqual(read.feed({"type": "stream_event", "event": {"type": "content_block_delta", "delta": {"type": "text_delta", "text": "Hi"}}}),
                         [("delta", "Hi")])
        # the whole message after the parts is not said twice
        self.assertEqual(read.feed({"type": "assistant", "message": {"content": [{"type": "text", "text": "Hi"}]}}), [])
        self.assertEqual(read.feed({"type": "result", "subtype": "success", "is_error": False}), [])
        self.assertEqual(read.feed({"type": "result", "subtype": "error_max_turns", "is_error": True, "result": "Limit"}), [("error", "Limit")])

    def test_claude_without_partial_messages(self):
        read = ai_run.ClaudeReader()
        self.assertEqual(read.feed({"type": "assistant", "message": {"content": [{"type": "text", "text": "All"}, {"type": "text", "text": " at once"}]}}),
                         [("delta", "All at once")])

    def test_codex_items_grow(self):
        read = ai_run.CodexReader()
        self.assertEqual(read.feed({"type": "item.completed", "item": {"id": "r", "type": "reasoning", "text": "Plan"}}), [("thinking", "Plan")])
        self.assertEqual(read.feed({"type": "item.updated", "item": {"id": "a", "type": "agent_message", "text": "Hel"}}), [("delta", "Hel")])
        self.assertEqual(read.feed({"type": "item.completed", "item": {"id": "a", "type": "agent_message", "text": "Hello"}}), [("delta", "lo")])
        # a second message goes on after a blank line
        self.assertEqual(read.feed({"type": "item.completed", "item": {"id": "b", "type": "agent_message", "text": "More"}}), [("delta", "\n\nMore")])
        self.assertEqual(read.feed({"type": "item.completed", "item": {"id": "c", "type": "command_execution", "text": "ls"}}), [])
        self.assertEqual(read.feed({"type": "turn.failed", "error": {"message": "Quota"}}), [("error", "Quota")])
        self.assertEqual(read.feed({"type": "error", "message": "Lost"}), [("error", "Lost")])


class Prompts(unittest.TestCase):
    def test_one_message_alone(self):
        self.assertEqual(ai_run.transcript([{"role": "user", "content": "Hi"}]), "Hi")

    def test_conversation(self):
        text = ai_run.transcript([{"role": "system", "content": "Be nice"}, {"role": "user", "content": "A?"},
                                  {"role": "assistant", "content": "B."}, {"role": "user", "content": "C?"}])
        self.assertEqual(text, "<conversation>\nUser: A?\n\nAssistant: B.\n\n</conversation>\n\nThe user's new message:\nC?")
        system = ai_run.system_prompt([{"role": "system", "content": "Be nice"}], short=True)
        self.assertTrue(system.startswith(ai_run.SYSTEM))
        self.assertIn("Be nice", system)
        self.assertTrue(system.endswith(ai_run.SHORT))

    def test_pictures_of_the_last_message(self):
        messages = [{"role": "user", "content": "x", "images": ["old"]}, {"role": "user", "content": "y", "images": ["iVBORw0KGgo=", "/9j/4AAQ"]}]
        self.assertEqual(ai_run.last_images(messages), ["iVBORw0KGgo=", "/9j/4AAQ"])
        self.assertEqual([ai_run.media_type(i) for i in ai_run.last_images(messages)], ["image/png", "image/jpeg"])

    def test_labels(self):
        self.assertEqual(ai_run.claude_label("opus", "claude-opus-5-5"), "Opus 5.5")
        self.assertEqual(ai_run.claude_label("sonnet", "claude-sonnet-4-20250514"), "Sonnet 4")
        self.assertEqual(ai_run.claude_label("haiku", ""), "Haiku")
        self.assertEqual(ai_run.from_launcher_name("codex/default"), ("codex", ""))
        self.assertEqual(ai_run.from_launcher_name("claude/sonnet"), ("claude", "sonnet"))
        self.assertEqual(ai_run.from_launcher_name("llava:7b"), ("ollama", "llava:7b"))
        self.assertEqual(ai_run.launcher_name({"provider": "codex", "model": ""}), "codex/default")


class Default(unittest.TestCase):
    doc = {"default": {"provider": "ollama", "model": "qwen:14b", "pc": "iseeu"},
           "fallback": {"provider": "claude", "model": "sonnet", "pc": "cogi"}}

    def test_the_default_where_it_is(self):
        found = ai_run.resolve(self.doc, "ISEEU", ["qwen:14b"], {"claude": True})
        self.assertEqual(found, {"provider": "ollama", "model": "qwen:14b", "pc": "iseeu", "fallback": False})

    def test_another_pc_takes_the_fallback(self):
        found = ai_run.resolve(self.doc, "cogi", ["llava:7b"], {"claude": True})
        self.assertEqual(found, {"provider": "claude", "model": "sonnet", "pc": "cogi", "fallback": True})

    def test_a_model_not_installed_here_is_no_use(self):
        self.assertIsNone(ai_run.resolve(self.doc, "iseeu", [], {"claude": False}))

    def test_claude_runs_on_any_pc_that_has_it(self):
        doc = {"default": {"provider": "claude", "model": "opus", "pc": "iseeu"}}
        self.assertEqual(ai_run.resolve(doc, "cogi", [], {"claude": True})["model"], "opus")
        self.assertIsNone(ai_run.resolve(doc, "cogi", [], {"claude": False}))

    def test_nothing_chosen(self):
        self.assertIsNone(ai_run.resolve({}, "cogi", ["x"], {"claude": True}))


class Commands(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.mkdtemp(prefix="ai-run-test-")
        claude = os.path.join(self.dir, "claude")
        with open(claude, "w") as handle:
            handle.write(FAKE_CLAUDE)
        os.chmod(claude, 0o755)
        self.env = dict(os.environ, PSHELL_CLAUDE=claude, PSHELL_CODEX=os.path.join(self.dir, "none"),
                        XDG_STATE_HOME=os.path.join(self.dir, "state"), XDG_RUNTIME_DIR=self.dir)

    def call(self, *args, given=None):
        done = subprocess.run([sys.executable, os.path.join(HERE, "ai_run.py"), *args], input=json.dumps(given or {}),
                              capture_output=True, text=True, env=self.env, timeout=30)
        return [json.loads(line) for line in done.stdout.splitlines()]

    def test_run_and_ollama_chat(self):
        said = self.call("run", given={"provider": "claude", "model": "opus", "messages": [{"role": "user", "content": "Hi"}]})
        self.assertEqual(said, [{"delta": "Hel"}, {"delta": "lo"}, {"done": True}])
        said = self.call("ollama-chat", given={"model": "claude/opus", "messages": [{"role": "user", "content": "Hi"}]})
        self.assertEqual([s["message"]["content"] for s in said], ["Hel", "lo", ""])
        self.assertTrue(said[-1]["done"])
        said = self.call("ollama-chat", given={"model": "codex/default", "messages": [{"role": "user", "content": "Hi"}]})
        self.assertIn("not installed", said[-1]["error"])
        self.assertEqual(self.call("complete", given={"provider": "claude", "model": "opus", "messages": [{"role": "user", "content": "Hi"}]}),
                         [{"text": "Hello"}])
        self.assertEqual(self.call("models")[0]["tools"][0]["models"][0], {"id": "opus", "name": "Opus 5.5"})

    def test_default_command(self):
        os.makedirs(os.path.join(self.dir, "state", "pshell"))
        with open(os.path.join(self.dir, "state", "pshell", "ai-default.json"), "w") as handle:
            json.dump({"default": {"provider": "ollama", "model": "qwen:14b", "pc": "elsewhere"},
                       "fallback": {"provider": "claude", "model": "haiku", "pc": "elsewhere"}}, handle)
        self.assertEqual(self.call("default", "--installed", "qwen:14b"), [{"provider": "claude", "model": "haiku", "pc": "elsewhere", "fallback": True}])

    def test_todos_and_mail_follow_the_default(self):
        """classify.py and assist.py without a model of their own: the default, here Claude (no Ollama)"""
        os.makedirs(os.path.join(self.dir, "state", "pshell"))
        with open(os.path.join(self.dir, "state", "pshell", "ai-default.json"), "w") as handle:
            json.dump({"default": {"provider": "claude", "model": "haiku", "pc": "elsewhere"}}, handle)
        env = dict(self.env, OLLAMA_HOST="http://127.0.0.1:9", FAKE_SAY='{"category": "Work"}')
        done = subprocess.run([sys.executable, os.path.join(HERE, "todos", "classify.py"), "classify",
                               json.dumps({"group": "Job", "categories": ["Work", "Home"], "title": "Deploy"})],
                              capture_output=True, text=True, env=env, timeout=30)
        self.assertEqual(json.loads(done.stdout), {"category": "Work"}, done.stderr)
        env["FAKE_SAY"] = '{"thanks": "Danke für die schnelle Antwort.", "content": "Der Fix ist live.", "closing": "Melde dich gern."}'
        request = {"me": "Philipp", "to": [{"name": "Tom Muster", "email": "tom@x.de"}], "thread": [], "chat": [{"role": "user", "text": "fix live"}]}
        done = subprocess.run([sys.executable, os.path.join(HERE, "messages", "assist.py"), "write", json.dumps(request)],
                              capture_output=True, text=True, env=env, timeout=30)
        said = json.loads(done.stdout.splitlines()[-1])
        self.assertTrue(said.get("done"), said)
        self.assertIn("Der Fix ist live.", said["text"])


if __name__ == "__main__":
    unittest.main()
