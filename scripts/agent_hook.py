#!/usr/bin/env python3
"""Hook for coding agents: tells the shell (core/services/Agents.qml) when an
agent works and on which question it waits (the Work app answers it from
the phone, core/phone/AgentsTopic.qml).

    agent_hook.py busy <Agent>      the agent works (needed where the title shows no spinner)
    agent_hook.py idle <Agent>      the turn ended, nothing asked
    agent_hook.py waiting <Agent>   the agent waits for an answer; the question
                                    from the hook's JSON on stdin: `message`
                                    (Claude Code's Notification), else the
                                    last assistant text of `transcript_path`
                                    (Claude Code's Stop), else
                                    `last-assistant-message` (Codex notify)

Claude Code (~/.claude/settings.json, "hooks"):
    UserPromptSubmit -> agent_hook.py busy Claude
    Notification     -> agent_hook.py waiting Claude
    Stop             -> agent_hook.py waiting Claude

Codex: UserPromptSubmit -> agent_hook.py busy Codex,
       Stop             -> agent_hook.py waiting Codex   (or idle Codex)

Finds the niri window the agent runs in (the nearest ancestor process that
owns a window) and reports through scripts/ipc.sh (`agents report` for busy
and idle, `agents wait` with the question). Never fails the agent: every
error ends quietly.
"""
import json
import os
import subprocess
import sys

SHELL = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
LIMIT = 600


def parent(pid):
    try:
        with open(f"/proc/{pid}/stat") as stat:
            # the command name may contain spaces and parentheses
            return int(stat.read().rsplit(")", 1)[1].split()[1])
    except (OSError, IndexError, ValueError):
        return 0


def text_of(content):
    """The text parts of a message's content (a string or a list of blocks)."""
    if isinstance(content, str):
        return content
    if isinstance(content, list):
        return "\n".join(str(block.get("text") or "") for block in content
                         if isinstance(block, dict) and block.get("type") in ("text", "output_text")).strip()
    return ""


def last_assistant(path):
    """The last assistant text of a Claude Code transcript (JSON lines)."""
    found = ""
    try:
        with open(path, encoding="utf-8", errors="replace") as handle:
            for line in handle:
                try:
                    entry = json.loads(line)
                except ValueError:
                    continue
                message = entry.get("message") if isinstance(entry, dict) else None
                if not isinstance(message, dict) or message.get("role") != "assistant":
                    continue
                text = text_of(message.get("content"))
                if text:
                    found = text
    except OSError:
        return ""
    return found


def shorten(text):
    text = " ".join(str(text or "").split())
    return text if len(text) <= LIMIT else text[:LIMIT - 1].rstrip() + "…"


def question(raw):
    try:
        data = json.loads(raw) if raw.strip() else {}
    except ValueError:
        data = {}
    if not isinstance(data, dict):
        return ""
    if data.get("message"):
        return shorten(data["message"])
    if data.get("transcript_path"):
        found = last_assistant(os.path.expanduser(str(data["transcript_path"])))
        if found:
            return shorten(found)
    return shorten(data.get("last-assistant-message") or data.get("last_assistant_message") or "")


def main():
    raw = sys.stdin.read() if not sys.stdin.isatty() else ""
    state = sys.argv[1] if len(sys.argv) > 1 else ""
    agent = sys.argv[2] if len(sys.argv) > 2 else "Agent"
    if state not in ("busy", "idle", "waiting"):
        return
    windows = json.loads(subprocess.run(["niri", "msg", "-j", "windows"], capture_output=True, text=True, timeout=3).stdout or "[]")
    by_pid = {w.get("pid"): w["id"] for w in windows if w.get("pid")}
    pid = os.getpid()
    while pid > 1:
        if pid in by_pid:
            if state == "waiting":
                call = ["agents", "wait", str(by_pid[pid]), agent, question(raw)]
            else:
                call = ["agents", "report", str(by_pid[pid]), state, agent]
            subprocess.run([f"{SHELL}/scripts/ipc.sh", *call], capture_output=True, timeout=3)
            return
        pid = parent(pid)


try:
    main()
except Exception:
    pass
