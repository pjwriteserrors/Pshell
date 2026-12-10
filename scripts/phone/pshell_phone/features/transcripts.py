"""transcript: what a coding agent said last. Claude Code writes every
session to ~/.claude/projects/<cwd>/<id>.jsonl (with an `ai-title` line that
is also the terminal's title), Codex to ~/.codex/sessions/…; the phone shows
the last answer of the session whose title matches the agent's window, and
its recent turns for the Work app's transcript (`turns`)."""

import difflib
import json
import os
import re
from pathlib import Path

from ..hub import Refused

TAIL = 400 * 1024
# the transcript page: this much of the file, at most TURNS turns, texts cut
TURNS_TAIL = 2 * 1024 * 1024
TURNS = 40
TEXT = 4000
STEP = 120


def homes():
    home = Path.home()
    # a second HOME some tools are started with (a sandboxed one)
    return [home] + [p for p in home.glob(".claude-*") if (p / ".claude").is_dir()]


def claude_files():
    files = []
    for base in homes():
        root = base / ".claude" / "projects"
        if not root.is_dir():
            continue
        for path in root.glob("*/*.jsonl"):
            try:
                files.append((path.stat().st_mtime, path))
            except OSError:
                pass
    return [path for _, path in sorted(files, reverse=True)][:40]


def codex_files():
    root = Path.home() / ".codex" / "sessions"
    if not root.is_dir():
        return []
    files = []
    for path in root.rglob("*.jsonl"):
        try:
            files.append((path.stat().st_mtime, path))
        except OSError:
            pass
    return [path for _, path in sorted(files, reverse=True)][:20]


def tail_lines(path, tail=TAIL):
    """The last lines of a transcript, newest file part only: they are long."""
    with path.open("rb") as handle:
        handle.seek(0, os.SEEK_END)
        size = handle.tell()
        handle.seek(max(0, size - tail))
        data = handle.read()
    lines = data.split(b"\n")
    return lines[1:] if size > tail else lines


def cut(text, limit):
    text = str(text or "").strip()
    return text if len(text) <= limit else text[: limit - 1].rstrip() + "…"


REMINDER = re.compile(r"<system-reminder>.*?</system-reminder>", re.S)


def said(content):
    """What the user typed: a string or text blocks, without what Claude Code
    adds itself (reminders, slash commands and their output)."""
    if isinstance(content, list):
        content = "\n\n".join(str(b.get("text", "")) for b in content if isinstance(b, dict) and b.get("type") == "text")
    text = REMINDER.sub("", str(content or "")).strip()
    if not text or text.startswith(("<command-", "<local-command", "Caveat:", "<environment_context", "<user_instructions")):
        return ""
    return text


def lines_changed(old, new):
    plus = minus = 0
    for line in difflib.ndiff(str(old or "").splitlines(), str(new or "").splitlines()):
        if line.startswith("+ "):
            plus += 1
        elif line.startswith("- "):
            minus += 1
    return plus, minus


def step(name, args):
    """A tool use as one short line: (tool, verb, subject, plus, minus)."""
    args = args if isinstance(args, dict) else {}
    base = Path(str(args.get("file_path") or args.get("notebook_path") or args.get("path") or "")).name
    if name == "Read":
        return name, "Read", base, 0, 0
    if name in ("Edit", "MultiEdit"):
        edits = args.get("edits") if name == "MultiEdit" and isinstance(args.get("edits"), list) else [args]
        plus = minus = 0
        for edit in edits:
            if isinstance(edit, dict):
                p, m = lines_changed(edit.get("old_string"), edit.get("new_string"))
                plus, minus = plus + p, minus + m
        return "Edit", "Edited", base, plus, minus
    if name == "Write":
        return name, "Wrote", base, len(str(args.get("content") or "").splitlines()), 0
    if name == "NotebookEdit":
        return "Edit", "Edited", base, 0, 0
    if name == "Bash":
        lines = str(args.get("description") or args.get("command") or "").strip().splitlines()
        return name, "Ran", lines[0] if lines else "", 0, 0
    if name in ("Grep", "Glob"):
        return name, "Searched", str(args.get("pattern") or ""), 0, 0
    if name == "WebSearch":
        return name, "Searched the web for", str(args.get("query") or ""), 0, 0
    if name == "WebFetch":
        return name, "Fetched", re.sub(r"^https?://", "", str(args.get("url") or "")).split("/")[0], 0, 0
    if name in ("Agent", "Task"):
        return "Agent", "Agent:", str(args.get("description") or ""), 0, 0
    if name == "TodoWrite":
        return name, "Updated the todos", "", 0, 0
    return name, name, "", 0, 0


def step_text(entry):
    subjects = ", ".join(entry["subjects"])
    text = f"{entry['verb']} {subjects}".strip()
    if entry["plus"] or entry["minus"]:
        text += f" (+{entry['plus']}" + (f" −{entry['minus']}" if entry["minus"] else "") + ")"
    return cut(text, STEP)


class Turns:
    """The conversation as the phone shows it: your messages, the agent's
    answers, its tool uses as one line each (a run of reads or edits as one)."""

    def __init__(self):
        self.turns = []

    def you(self, text, at):
        if text:
            self.turns.append({"kind": "you", "text": text, "at": at})

    def agent(self, text, at):
        text = str(text or "").strip()
        if not text:
            return
        last = self.turns[-1] if self.turns else None
        if last and last["kind"] == "agent":
            last["text"] += "\n\n" + text
            last["at"] = at
        else:
            self.turns.append({"kind": "agent", "text": text, "at": at})

    def tool(self, name, args, at):
        tool, verb, subject, plus, minus = step(name, args)
        last = self.turns[-1] if self.turns else None
        if last and last["kind"] == "tool" and last["tool"] == tool and tool in ("Read", "Edit", "Write", "Grep", "Glob"):
            if subject and subject not in last["subjects"]:
                last["subjects"].append(subject)
            last["plus"] += plus
            last["minus"] += minus
            last["at"] = at
            return
        self.turns.append({"kind": "tool", "tool": tool, "verb": verb, "subjects": [subject] if subject else [], "plus": plus, "minus": minus, "at": at})

    def done(self, limit=TURNS):
        out = []
        for turn in self.turns[-limit:]:
            if turn["kind"] == "tool":
                out.append({"kind": "tool", "tool": turn["tool"], "text": step_text(turn), "at": turn["at"]})
            else:
                out.append({"kind": turn["kind"], "text": cut(turn["text"], TEXT), "at": turn["at"]})
        return out


def claude_turns(path, limit=TURNS):
    turns = Turns()
    title, cwd = "", ""
    for raw in tail_lines(path, TURNS_TAIL):
        try:
            entry = json.loads(raw)
        except ValueError:
            continue
        kind = entry.get("type")
        if kind == "ai-title":
            title = str(entry.get("title") or entry.get("aiTitle") or entry.get("value") or title)
            continue
        if kind not in ("user", "assistant") or entry.get("isSidechain") or entry.get("isMeta"):
            continue
        at = str(entry.get("timestamp", ""))
        cwd = str(entry.get("cwd") or cwd)
        content = (entry.get("message") or {}).get("content")
        if kind == "user":
            if isinstance(content, list) and any(isinstance(b, dict) and b.get("type") == "tool_result" for b in content):
                continue
            turns.you(said(content), at)
            continue
        for block in content if isinstance(content, list) else []:
            if not isinstance(block, dict):
                continue
            if block.get("type") == "text":
                turns.agent(block.get("text"), at)
            elif block.get("type") == "tool_use":
                turns.tool(str(block.get("name", "")), block.get("input"), at)
    return {"agent": "Claude", "title": title, "cwd": cwd, "file": str(path), "turns": turns.done(limit)}


def codex_turns(path, limit=TURNS):
    turns = Turns()
    cwd = ""
    for raw in tail_lines(path, TURNS_TAIL):
        try:
            entry = json.loads(raw)
        except ValueError:
            continue
        payload = entry.get("payload") or {}
        at = str(entry.get("timestamp", ""))
        if entry.get("type") == "turn_context":
            cwd = str(payload.get("cwd") or cwd)
        if entry.get("type") != "response_item":
            continue
        if payload.get("type") == "message":
            text = "\n\n".join(str(b.get("text", "")) for b in payload.get("content", []) if isinstance(b, dict) and b.get("text"))
            if payload.get("role") == "user":
                turns.you(said(text), at)
            elif payload.get("role") == "assistant":
                turns.agent(text, at)
        elif payload.get("type") == "function_call":
            try:
                args = json.loads(payload.get("arguments") or "{}")
            except ValueError:
                args = {}
            command = args.get("command") if isinstance(args, dict) else None
            if isinstance(command, list):
                command = " ".join(str(part) for part in command)
            turns.tool("Bash", {"command": command or payload.get("name", "")}, at)
    return {"agent": "Codex", "title": "", "cwd": cwd, "file": str(path), "turns": turns.done(limit)}


def is_transcript(path):
    return any(str(path).startswith(str(base / ".claude" / "projects")) for base in homes()) and path.suffix == ".jsonl" and path.is_file()


def claude_session(path):
    title, last, cwd, when = "", "", "", ""
    for raw in tail_lines(path):
        try:
            entry = json.loads(raw)
        except ValueError:
            continue
        kind = entry.get("type")
        if kind == "ai-title":
            title = str(entry.get("title") or entry.get("aiTitle") or entry.get("value") or title)
        elif kind == "assistant":
            content = (entry.get("message") or {}).get("content")
            if isinstance(content, list):
                text = "\n\n".join(str(block.get("text", "")) for block in content if isinstance(block, dict) and block.get("type") == "text" and str(block.get("text", "")).strip())
                if text.strip():
                    last, when, cwd = text, str(entry.get("timestamp", "")), str(entry.get("cwd", ""))
    return {"agent": "Claude", "title": title, "text": last, "at": when, "cwd": cwd, "file": str(path)}


def codex_session(path):
    last, when = "", ""
    for raw in tail_lines(path):
        try:
            entry = json.loads(raw)
        except ValueError:
            continue
        payload = entry.get("payload") or {}
        if entry.get("type") == "response_item" and payload.get("type") == "message" and payload.get("role") == "assistant":
            text = "\n\n".join(str(block.get("text", "")) for block in payload.get("content", []) if isinstance(block, dict) and block.get("text"))
            if text.strip():
                last, when = text, str(entry.get("timestamp", ""))
    return {"agent": "Codex", "title": "", "text": last, "at": when, "cwd": "", "file": str(path)}


def setup(hub, daemon):
    @hub.action("transcript", "last")
    async def last(_peer, args):
        """The last answer of the session named like the agent's window, else the newest one."""
        wanted = str(args.get("topic", "")).strip().lower()
        agent = str(args.get("agent", "Claude"))
        sessions = []
        if agent.lower().startswith("codex"):
            for path in codex_files()[:5]:
                session = codex_session(path)
                if session["text"]:
                    return session
        for path in claude_files():
            session = claude_session(path)
            if not session["text"]:
                continue
            if wanted and session["title"].strip().lower() == wanted:
                return session
            sessions.append(session)
            if len(sessions) >= 12 and not wanted:
                break
        if not sessions:
            raise Refused("none", "No transcript found")
        # no title matched: the newest session, which is most likely the one in the window
        return sessions[0]

    @hub.action("transcript", "sessions")
    async def listing(_peer, _args):
        found = []
        for path in claude_files()[:15]:
            session = claude_session(path)
            if session["text"]:
                found.append({key: session[key] for key in ("agent", "title", "at", "cwd", "file")} | {"preview": session["text"][:160]})
        return {"sessions": found}

    @hub.action("transcript", "turns")
    async def recent(_peer, args):
        """The recent turns of the agent's session (the one named like its
        window, else the newest), or of `file` once the phone knows it."""
        limit = max(1, min(TURNS, int(args.get("limit") or TURNS)))
        known = str(args.get("file", ""))
        if known:
            path = Path(known)
            if is_transcript(path):
                return claude_turns(path, limit)
            if path.suffix == ".jsonl" and path.is_file() and str(path).startswith(str(Path.home() / ".codex" / "sessions")):
                return codex_turns(path, limit)
        wanted = str(args.get("topic", "")).strip().lower()
        if str(args.get("agent", "Claude")).lower().startswith("codex"):
            files = codex_files()[:1]
            if files:
                return codex_turns(files[0], limit)
        newest = None
        for path in claude_files():
            session = claude_session(path)
            if not session["text"]:
                continue
            if wanted and session["title"].strip().lower() == wanted:
                return claude_turns(path, limit)
            newest = newest or path
        if newest is None:
            raise Refused("none", "No transcript found")
        return claude_turns(newest, limit)

    @hub.action("transcript", "read")
    async def read(_peer, args):
        path = Path(str(args.get("file", "")))
        if not is_transcript(path):
            raise Refused("bad-file", "Not a transcript")
        return claude_session(path)
