#!/usr/bin/env python3
"""The collection `chats` (adapters.Chats) against pcore in-process: two PCs
with their own launcher-ai-state.json and a phone that speaks pcore's API
like the AI Chat app. Run with the venv's python:

    ~/.local/share/pshell/sync-venv/bin/python scripts/sync/test_chats.py

- a launcher chat goes out as `c:` and one `m:` per message (claude/… and
  codex/… models as provider and model), an answer still coming does not
- the phone's chat and its answer come in, the launcher's other keys stay
- editing on the phone (later messages deleted) reaches the PCs
- a chat answering on the PC is left alone; one made during the round too
- the default (and fallback) becomes ai-default.json on every PC
- long and non-ASCII messages are cut to what pcore takes
- a quiet round leaves the files alone
"""
import asyncio
import json
import os
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
sys.path.insert(0, os.path.join(HERE, "..", "..", "pcore", "server", "tests"))

import adapters  # noqa: E402
import engine as engine_mod  # noqa: E402
import hlc  # noqa: E402
from daemon import Remote  # noqa: E402

from common import Client, Core, run  # noqa: E402


class Pc:
    def __init__(self, name, base, token, root):
        self.state = os.path.join(root, "state")
        os.makedirs(self.state, exist_ok=True)
        self.remote = Remote([base], token, timeout=10)
        self.store = engine_mod.Store(os.path.join(root, "sync.db"))
        self.adapter = adapters.Chats(self.state, here=name)
        self.engine = engine_mod.Engine(self.store, self.adapter, self.remote, hlc.Clock(name))

    async def round(self):
        return await asyncio.to_thread(self.engine.round)

    def file(self, name):
        with open(os.path.join(self.state, name), encoding="utf-8") as handle:
            return json.load(handle)

    def put(self, name, data):
        with open(os.path.join(self.state, name), "w", encoding="utf-8") as handle:
            json.dump(data, handle)


class Phone:
    def __init__(self, base, token):
        self.remote = Remote([base], token, timeout=10)
        self.clock = hlc.Clock("phone")

    def put(self, rid, fields):
        stamp = self.clock.now()
        return self.remote.call("POST", "/api/sync/chats", {"records": [{"id": rid, "fields": fields, "clocks": {k: stamp for k in fields}}]})

    def all(self):
        found, since = {}, 0
        while True:
            page = self.remote.call("GET", f"/api/sync/chats?since={since}")
            for item in page["records"]:
                found[item["id"]] = item["fields"]
                for stamp in item["clocks"].values():
                    self.clock.observe(stamp)
            since = page["cursor"]
            if not page["more"]:
                return {rid: f for rid, f in found.items() if not f.get("_deleted")}


async def device(admin, name, kind="pc"):
    status, made = await admin.post("/api/devices", {"name": name, "kind": kind, "scopes": {"nas": ["files"]}})
    assert status == 200, made
    return made["token"]


def units():
    big = adapters.Chats("/nonexistent", here="pc").message_fields("c1", 0, {"role": "assistant", "content": "ä" * 40000, "model": "claude/opus",
                                                                           "attachments": [{"name": "a.txt", "kind": "text", "content": "ö" * 40000}]},
                                                                  {"provider": "ollama", "model": "x"})
    assert adapters.escaped_length(big) <= 60000, adapters.escaped_length(big)
    assert big["content"].endswith("…") and big["provider"] == "claude" and big["model"] == "opus", big
    assert adapters.ai_names("codex/default") == ("codex", "") and adapters.launcher_model("codex", "") == "codex/default"


def chat(cid, model, messages, updated, **extra):
    return dict({"id": cid, "title": messages[0]["content"][:20], "model": model, "thinkingEnabled": False, "shortResponseEnabled": True,
                 "createdAt": updated - 10, "updatedAt": updated, "messages": messages}, **extra)


async def flow():
    units()
    core = await Core().start()
    core.add_user("lu", "lu password 1", "admin")
    admin = Client(core.base)
    tmp = tempfile.mkdtemp(prefix="pshell-chats-test-")
    try:
        await admin.login("lu", "lu password 1")
        pc = Pc("iseeu", core.base, await device(admin, "pc"), os.path.join(tmp, "pc"))
        lap = Pc("cogi", core.base, await device(admin, "laptop"), os.path.join(tmp, "laptop"))
        phone = Phone(core.base, await device(admin, "phone", "phone"))

        # ── the launcher's chats go out; an answer still coming does not ──
        pc.put("launcher-ai-state.json", {"version": 1, "selectedModel": "qwen:14b", "thinkingEnabled": False, "chats": [
            chat("chat-2-1", "claude/sonnet", [
                {"id": "user-2-1", "role": "user", "content": "Explain this", "attachments": [
                    {"id": "a1", "name": "notes.txt", "kind": "text", "content": "Some notes", "status": "ready", "data": "", "path": "/x/notes.txt"},
                    {"id": "a2", "name": "cat.png", "kind": "image", "content": "", "status": "unavailable", "data": ""}]},
                {"id": "assistant-2-1", "role": "assistant", "content": "It says hi", "thinking": "", "model": "claude/sonnet"}], 2000,
                contextLimit=8192),
            chat("chat-1-1", "qwen:14b", [
                {"id": "user-1-1", "role": "user", "content": "Hello"},
                {"id": "assistant-1-1", "role": "assistant", "content": "", "streaming": True, "model": "qwen:14b"}], 1000)]})
        await pc.round()
        records = await asyncio.to_thread(phone.all)
        assert records["c:chat-2-1"] == {"kind": "chat", "title": "Explain this", "provider": "claude", "model": "sonnet", "pc": "iseeu",
                                         "thinking": False, "short": True, "created": 1990, "updated": 2000}, records
        answer = records["m:chat-2-1:assistant-2-1"]
        assert (answer["seq"], answer["role"], answer["content"], answer["provider"], answer["model"]) == (1, "assistant", "It says hi", "claude", "sonnet")
        assert records["m:chat-2-1:user-2-1"]["attachments"] == [{"name": "notes.txt", "kind": "text", "content": "Some notes"},
                                                                 {"name": "cat.png", "kind": "image", "content": ""}]
        assert "m:chat-1-1:user-1-1" in records and "m:chat-1-1:assistant-1-1" not in records, records

        # ── the phone starts a chat and continues the PC's ──
        await asyncio.to_thread(phone.put, "c:chat-3-7", {"kind": "chat", "title": "What plant is this?", "provider": "ollama", "model": "llava:7b",
                                                          "pc": "cogi", "thinking": False, "short": False, "created": 3000, "updated": 3100})
        await asyncio.to_thread(phone.put, "m:chat-3-7:user-3-7", {"kind": "msg", "chat": "chat-3-7", "seq": 0, "role": "user", "content": "What plant is this?",
                                                                   "thinking": "", "provider": "ollama", "model": "llava:7b", "at": 3000,
                                                                   "attachments": [{"name": "plant.jpg", "kind": "image", "content": ""}]})
        await asyncio.to_thread(phone.put, "m:chat-3-7:assistant-3-7", {"kind": "msg", "chat": "chat-3-7", "seq": 1, "role": "assistant", "content": "A fern.",
                                                                        "thinking": "Leaves…", "provider": "ollama", "model": "llava:7b", "at": 3100, "thought": 4, "attachments": []})
        await asyncio.to_thread(phone.put, "c:chat-2-1", {"updated": 3200})
        await asyncio.to_thread(phone.put, "m:chat-2-1:user-3-8", {"kind": "msg", "chat": "chat-2-1", "seq": 2, "role": "user", "content": "Shorter?",
                                                                   "thinking": "", "provider": "claude", "model": "sonnet", "at": 3200, "attachments": []})
        await asyncio.to_thread(phone.put, "default", {"kind": "default", "provider": "ollama", "model": "qwen:14b", "pc": "iseeu",
                                                       "fbProvider": "claude", "fbModel": "sonnet", "fbPc": "cogi", "at": 3300})
        await pc.round()
        await lap.round()
        for dev in (pc, lap):
            state = dev.file("launcher-ai-state.json")
            assert [c["id"] for c in state["chats"]][:2] == ["chat-2-1", "chat-3-7"], state["chats"]
            plant = next(c for c in state["chats"] if c["id"] == "chat-3-7")
            assert plant["model"] == "llava:7b" and plant["pc"] == "cogi", plant
            assert [(m["role"], m["content"]) for m in plant["messages"]] == [("user", "What plant is this?"), ("assistant", "A fern.")]
            assert plant["messages"][0]["attachments"][0]["status"] == "unavailable"
            assert plant["messages"][1]["thought"] == 4, plant
            first = next(c for c in state["chats"] if c["id"] == "chat-2-1")
            assert [m["content"] for m in first["messages"]] == ["Explain this", "It says hi", "Shorter?"], first
            assert dev.file("ai-default.json") == {"default": {"provider": "ollama", "model": "qwen:14b", "pc": "iseeu"},
                                                    "fallback": {"provider": "claude", "model": "sonnet", "pc": "cogi"}, "at": 3300}
        state = pc.file("launcher-ai-state.json")
        first = next(c for c in state["chats"] if c["id"] == "chat-2-1")
        assert first["contextLimit"] == 8192 and state["selectedModel"] == "qwen:14b"
        assert first["messages"][0]["attachments"][0]["path"] == "/x/notes.txt", first["messages"][0]
        # the chat answering on the PC is still the launcher's
        assert next(c for c in state["chats"] if c["id"] == "chat-1-1")["messages"][-1]["streaming"] is True

        assert (await asyncio.to_thread(phone.all))["m:chat-3-7:assistant-3-7"]["thought"] == 4

        # ── an edit on the phone: the later messages go ──
        await asyncio.to_thread(phone.put, "m:chat-3-7:assistant-3-7", {"_deleted": True})
        await asyncio.to_thread(phone.put, "m:chat-3-7:user-3-7", {"content": "Which fern?"})
        await asyncio.to_thread(phone.put, "c:chat-3-7", {"updated": 4000})
        await lap.round()
        plant = next(c for c in lap.file("launcher-ai-state.json")["chats"] if c["id"] == "chat-3-7")
        assert [m["content"] for m in plant["messages"]] == ["Which fern?"], plant

        # ── a chat deleted in the launcher goes everywhere ──
        state = lap.file("launcher-ai-state.json")
        state["chats"] = [c for c in state["chats"] if c["id"] != "chat-3-7"]
        lap.put("launcher-ai-state.json", state)
        await lap.round()
        await pc.round()
        records = await asyncio.to_thread(phone.all)
        assert not any(rid.startswith(("c:chat-3-7", "m:chat-3-7")) for rid in records), records
        assert "chat-3-7" not in [c["id"] for c in pc.file("launcher-ai-state.json")["chats"]]

        # ── a chat made on the PC while a round runs is not lost ──
        state = pc.file("launcher-ai-state.json")
        view = pc.engine.view()
        seen = pc.store.seen("chats")
        state["chats"].insert(0, chat("chat-5-1", "qwen:14b", [{"id": "user-5-1", "role": "user", "content": "New"}], 5000))
        pc.put("launcher-ai-state.json", state)
        pc.adapter.write(view, seen)
        assert pc.file("launcher-ai-state.json")["chats"][0]["id"] == "chat-5-1"
        await pc.round()
        assert "c:chat-5-1" in await asyncio.to_thread(phone.all)

        # ── a quiet round leaves the files alone ──
        paths = [os.path.join(lap.state, name) for name in ("launcher-ai-state.json", "ai-default.json")]
        await lap.round()
        before = [os.stat(path).st_mtime_ns for path in paths]
        await lap.round()
        await lap.round()
        assert [os.stat(path).st_mtime_ns for path in paths] == before
    finally:
        await admin.close()
        await core.stop()


if __name__ == "__main__":
    run(flow)
