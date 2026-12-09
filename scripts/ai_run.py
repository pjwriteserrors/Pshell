#!/usr/bin/env python3
"""Claude Code and Codex as chat models, and the shared default model
(docs/chat-app.md). Standard library only: the phone daemon (features/chat.py),
the launcher's chat (AiChat.qml), Todos (todos/classify.py) and the mail
assistant (messages/assist.py) all use it.

  ai_run.py models                → {host, claude, codex, tools}
  ai_run.py run                   stdin {provider, model, messages, think, short}
                                  → JSON lines {"thinking"} {"delta"} … {"done": true} | {"error"}
  ai_run.py ollama-chat           stdin an Ollama /api/chat body with model claude/<alias> or
                                  codex/<model|default> → Ollama-shaped JSON lines
  ai_run.py complete              stdin {provider, model, messages, think} → {"text"} | {"error"}
  ai_run.py default [--installed a,b]
                                  → {provider, model, pc, fallback} or {}: the shared default
                                  (ai-default.json) as it can be used on this PC

No model gets a tool: Claude runs with `--tools ""`, an empty strict MCP
config, `--safe-mode` (no hooks, plugins, skills, CLAUDE.md) and the
permission mode dontAsk; Codex with the read-only sandbox, its shell tool,
hooks, plugins, apps, computer and browser use off, approvals never, without
the user's config and rules. Both run in an empty folder of their own that is
removed afterwards, and keep no session.
"""
import base64
import json
import os
import re
import shutil
import signal
import socket
import subprocess
import sys
import tempfile
import time
import urllib.request

SHORT = "Answer briefly and directly. Keep the response short, usually 1-3 concise sentences, unless the user explicitly asks for detail."
SYSTEM = ("You are a helpful assistant in a chat app. You have no tools: you cannot run commands, read or change files "
          "or browse; answer from what you know and what the user gives you.")
TIMEOUT = 600
CLAUDE_ALIASES = ("opus", "sonnet", "haiku")
PROVIDERS = ("ollama", "claude", "codex")
LABELS = {"claude": "Claude Code", "codex": "Codex"}


class Failure(Exception):
    pass


# ── where things are ─────────────────────────────────────────────────────────
def host():
    return socket.gethostname().split(".")[0] or "pc"


def state_dir():
    return os.path.join(os.environ.get("XDG_STATE_HOME") or os.path.expanduser("~/.local/state"), "pshell")


def work_root():
    base = os.environ.get("XDG_RUNTIME_DIR") or tempfile.gettempdir()
    return os.path.join(base, "pshell", "ai-run")


def binary(provider):
    """the CLI's path, None when it is not installed (PSHELL_CLAUDE / PSHELL_CODEX point elsewhere)"""
    override = os.environ.get(f"PSHELL_{provider.upper()}")
    if override:
        return override if os.access(override, os.X_OK) else None
    found = shutil.which(provider)
    if found:
        return found
    # a service's PATH may lack the user's own folders
    for folder in ("~/.local/bin", "~/.npm-global/bin", "~/.claude/local", "/usr/local/bin"):
        candidate = os.path.join(os.path.expanduser(folder), provider)
        if os.access(candidate, os.X_OK):
            return candidate
    return None


def read_json(path, default):
    try:
        with open(path, encoding="utf-8") as handle:
            data = json.load(handle)
        return data if isinstance(data, type(default)) else default
    except (OSError, ValueError):
        return default


def write_json(path, data):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    temp = f"{path}.{os.getpid()}.tmp"
    with open(temp, "w", encoding="utf-8") as handle:
        json.dump(data, handle, indent=2, ensure_ascii=False)
    os.replace(temp, path)


# ── the models of the CLIs ───────────────────────────────────────────────────
def known_models():
    return read_json(os.path.join(state_dir(), "ai-models.json"), {})


def remember_model(provider, alias, full):
    """what a CLI said it runs for an alias ("opus" → "claude-opus-5-5"), for its label"""
    if not alias or not full or alias == full:
        return
    known = known_models()
    if known.get(provider, {}).get(alias) == full:
        return
    known.setdefault(provider, {})[alias] = full
    try:
        write_json(os.path.join(state_dir(), "ai-models.json"), known)
    except OSError:
        pass


def claude_label(alias, full=""):
    """"Opus 5.5" from claude-opus-5-5 (the alias' name alone while it is not known)"""
    found = re.match(r"^claude-([a-z]+)-(\d{1,2})(?:-(\d{1,2}))?(?:-|$)", full or "")
    if found and found.group(1) == alias:
        return f"{alias.capitalize()} {found.group(2)}" + (f".{found.group(3)}" if found.group(3) else "")
    return alias.capitalize()


def claude_models():
    known = known_models().get("claude", {})
    return [{"id": alias, "name": claude_label(alias, known.get(alias, ""))} for alias in CLAUDE_ALIASES]


def codex_home():
    return os.environ.get("CODEX_HOME") or os.path.expanduser("~/.codex")


def codex_config_model():
    """`model = "…"` at the top of Codex's config.toml (before any [table])"""
    try:
        with open(os.path.join(codex_home(), "config.toml"), encoding="utf-8") as handle:
            for line in handle:
                if line.lstrip().startswith("["):
                    break
                found = re.match(r'^\s*model\s*=\s*"([^"]+)"', line)
                if found:
                    return found.group(1)
    except OSError:
        pass
    return ""


def codex_models():
    """Codex's default, then what its model cache lists (nothing of ours hardcoded)"""
    found = [{"id": "", "name": "Default model", "note": "from Codex's config"}]
    cache = read_json(os.path.join(codex_home(), "models_cache.json"), {})
    for model in cache.get("models") or []:
        if not isinstance(model, dict) or model.get("visibility") not in (None, "list"):
            continue
        slug = str(model.get("slug") or "")
        if slug and all(entry["id"] != slug for entry in found):
            found.append({"id": slug, "name": str(model.get("display_name") or slug)})
    return found


def tools():
    found = []
    if binary("claude"):
        found.append({"provider": "claude", "label": LABELS["claude"], "models": claude_models()})
    if binary("codex"):
        found.append({"provider": "codex", "label": LABELS["codex"], "models": codex_models()})
    return found


# ── one conversation as one prompt ───────────────────────────────────────────
def turns(messages):
    return [m for m in messages or [] if isinstance(m, dict) and m.get("role") in ("user", "assistant")]


def system_prompt(messages, short=False):
    parts = [SYSTEM] + [str(m.get("content") or "") for m in messages or [] if isinstance(m, dict) and m.get("role") == "system"]
    if short and SHORT not in parts:
        parts.append(SHORT)
    return "\n\n".join(part for part in parts if part.strip())


def transcript(messages):
    """The conversation for a CLI that takes one prompt: the last message alone,
    or the earlier turns in <conversation> and the last one after it."""
    said = turns(messages)
    if not said:
        return ""
    last = str(said[-1].get("content") or "")
    if len(said) == 1:
        return last
    lines = ["<conversation>"]
    for message in said[:-1]:
        lines.append(f"{'User' if message['role'] == 'user' else 'Assistant'}: {message.get('content') or ''}")
        lines.append("")
    lines.append("</conversation>")
    lines.append("")
    lines.append("The user's new message:")
    lines.append(last)
    return "\n".join(lines)


def last_images(messages):
    said = turns(messages)
    if not said or said[-1].get("role") != "user":
        return []
    return [str(image) for image in said[-1].get("images") or [] if isinstance(image, str) and image][:6]


def media_type(data):
    try:
        head = base64.b64decode(data[:24] + "=" * (-len(data[:24]) % 4))
    except (ValueError, TypeError):
        return "image/jpeg"
    if head.startswith(b"\x89PNG"):
        return "image/png"
    if head.startswith(b"GIF8"):
        return "image/gif"
    if head[:4] == b"RIFF" and head[8:12] == b"WEBP":
        return "image/webp"
    return "image/jpeg"


# ── command lines ────────────────────────────────────────────────────────────
def claude_command(path, model, think, system):
    command = [path, "-p", "--input-format", "stream-json", "--output-format", "stream-json", "--verbose",
               "--include-partial-messages", "--tools", "", "--strict-mcp-config", "--mcp-config", '{"mcpServers":{}}',
               "--disable-slash-commands", "--no-session-persistence", "--safe-mode", "--permission-mode", "dontAsk",
               "--effort", "high" if think else "low", "--system-prompt", system]
    if model:
        command += ["--model", model]
    return command


def claude_input(prompt, images):
    content = [{"type": "text", "text": prompt}]
    content += [{"type": "image", "source": {"type": "base64", "media_type": media_type(image), "data": image}} for image in images]
    return json.dumps({"type": "user", "message": {"role": "user", "content": content}}) + "\n"


def codex_command(path, model, think, workdir, pictures):
    command = [path, "exec", "--json", "--sandbox", "read-only", "--skip-git-repo-check", "--ephemeral",
               "--ignore-user-config", "--ignore-rules",
               "--disable", "shell_tool", "--disable", "hooks", "--disable", "plugins", "--disable", "apps",
               "--disable", "computer_use", "--disable", "browser_use",
               "-c", 'approval_policy="never"', "-c", f'model_reasoning_effort="{"high" if think else "low"}"',
               "-C", workdir]
    model = model or codex_config_model()
    if model:
        command += ["-m", model]
    for picture in pictures:
        command += ["-i", picture]
    return command + ["-"]


def prepare(provider, model, messages, think, short, workdir):
    """→ (argv, stdin text) for claude or codex; pictures go into workdir for codex"""
    path = binary(provider)
    if provider not in ("claude", "codex"):
        raise Failure(f"Not a CLI: {provider}")
    if not path:
        raise Failure(f"{LABELS[provider]} is not installed on {host()}")
    prompt = transcript(messages)
    if not prompt.strip():
        raise Failure("Nothing was asked")
    images = last_images(messages)
    if provider == "claude":
        return claude_command(path, model, think, system_prompt(messages, short)), claude_input(prompt, images)
    pictures = []
    for index, image in enumerate(images):
        name = os.path.join(workdir, f"picture-{index}{'.png' if media_type(image) == 'image/png' else '.jpg'}")
        with open(name, "wb") as handle:
            handle.write(base64.b64decode(image))
        pictures.append(name)
    return codex_command(path, model, think, workdir, pictures), system_prompt(messages, short) + "\n\n" + prompt


def workdir():
    root = work_root()
    os.makedirs(root, mode=0o700, exist_ok=True)
    return tempfile.mkdtemp(prefix="run-", dir=root)


# ── reading what they say ────────────────────────────────────────────────────
class ClaudeReader:
    """claude --output-format stream-json → [(kind, text)], kinds delta, thinking, error, model"""

    def __init__(self):
        self.streamed = False
        self.failed = False

    def feed(self, event):
        kind = event.get("type")
        if kind == "system" and event.get("subtype") == "init":
            return [("model", str(event.get("model") or ""))]
        if kind == "stream_event":
            inner = event.get("event") or {}
            if inner.get("type") == "content_block_delta":
                delta = inner.get("delta") or {}
                if delta.get("type") == "text_delta" and delta.get("text"):
                    self.streamed = True
                    return [("delta", delta["text"])]
                if delta.get("type") == "thinking_delta" and delta.get("thinking"):
                    return [("thinking", delta["thinking"])]
            return []
        if kind == "assistant" and not self.streamed:
            # no partial messages came: the whole message at once
            blocks = (event.get("message") or {}).get("content") or []
            text = "".join(block.get("text", "") for block in blocks if isinstance(block, dict) and block.get("type") == "text")
            if text:
                self.streamed = True
                return [("delta", text)]
            return []
        if kind == "result" and (event.get("is_error") or event.get("subtype") not in (None, "success")):
            self.failed = True
            errors = event.get("errors") or []
            return [("error", str(event.get("result") or (errors[0] if errors else "") or "Claude failed")[:500])]
        return []


class CodexReader:
    """codex exec --json → [(kind, text)]: an item's text as it grows"""

    def __init__(self):
        self.seen = {}
        self.answered = False
        self.failed = False

    def feed(self, event):
        kind = event.get("type")
        if kind in ("item.started", "item.updated", "item.completed"):
            item = event.get("item") or {}
            what = {"agent_message": "delta", "reasoning": "thinking"}.get(item.get("type") or item.get("item_type"))
            text = str(item.get("text") or "")
            if not what or not text:
                return []
            key = str(item.get("id") or what)
            before = self.seen.get(key, "")
            self.seen[key] = text
            new = text[len(before):] if text.startswith(before) else text
            if what == "delta" and not before and self.answered:
                new = "\n\n" + new
            if what == "delta" and new:
                self.answered = True
            return [(what, new)] if new else []
        if kind == "error":
            self.failed = True
            return [("error", str(event.get("message") or "Codex failed")[:500])]
        if kind == "turn.failed":
            self.failed = True
            return [("error", str((event.get("error") or {}).get("message") or "Codex failed")[:500])]
        return []


def reader(provider):
    return ClaudeReader() if provider == "claude" else CodexReader()


def note_model(provider, model, said):
    if provider == "claude" and model in CLAUDE_ALIASES:
        remember_model("claude", model, said)


# ── running one ──────────────────────────────────────────────────────────────
def run(provider, model, messages, think=False, short=False, timeout=TIMEOUT):
    """Yields (kind, text): thinking, delta, then one error when it failed."""
    folder = workdir()
    process = None
    try:
        argv, given = prepare(provider, model, messages, think, short, folder)
        process = subprocess.Popen(argv, cwd=folder, stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.PIPE,
                                   text=True, start_new_session=True, env=dict(os.environ, NO_COLOR="1"))
        process.stdin.write(given)
        process.stdin.close()
        read = reader(provider)
        deadline = time.monotonic() + timeout
        failed = False
        for line in process.stdout:
            if time.monotonic() > deadline:
                yield "error", f"{LABELS[provider]} took too long"
                failed = True
                break
            try:
                event = json.loads(line)
            except ValueError:
                continue
            for kind, text in read.feed(event) if isinstance(event, dict) else []:
                if kind == "model":
                    note_model(provider, model, text)
                    continue
                if kind == "error":
                    failed = True
                yield kind, text
        process.wait(timeout=10)
        if process.returncode and not failed:
            tail = process.stderr.read().strip().splitlines()
            yield "error", (tail[-1] if tail else f"{LABELS[provider]} failed")[:500]
    except Failure as error:
        yield "error", str(error)
    except (OSError, subprocess.SubprocessError) as error:
        yield "error", str(error)[:300]
    finally:
        if process and process.poll() is None:
            try:
                os.killpg(process.pid, signal.SIGTERM)
            except OSError:
                pass
        shutil.rmtree(folder, ignore_errors=True)


def complete(provider, model, messages, think=False, short=False):
    text = []
    for kind, part in run(provider, model, messages, think, short):
        if kind == "error":
            raise Failure(part)
        if kind == "delta":
            text.append(part)
    return "".join(text)


# ── the shared default ───────────────────────────────────────────────────────
def default_doc():
    return read_json(os.path.join(state_dir(), "ai-default.json"), {})


def ollama_installed(base=None, timeout=3):
    base = base or os.environ.get("OLLAMA_HOST") or "http://127.0.0.1:11434"
    if not base.startswith("http"):
        base = "http://" + base
    try:
        with urllib.request.urlopen(base.rstrip("/") + "/api/tags", timeout=timeout) as response:
            return [str(m.get("name") or "") for m in json.load(response).get("models", [])]
    except (OSError, ValueError):
        return None


def resolve(doc, here, installed, have):
    """The first of default and fallback that runs on this PC: an Ollama model of
    this host that is installed, Claude/Codex where the CLI is. → {provider, model,
    pc, fallback} or None."""
    installed = installed or []
    for key in ("default", "fallback"):
        ref = (doc or {}).get(key)
        if not isinstance(ref, dict) or ref.get("provider") not in PROVIDERS:
            continue
        provider, model, pc = ref["provider"], str(ref.get("model") or ""), str(ref.get("pc") or "")
        if provider == "ollama":
            if model and pc.lower() == here.lower() and model in installed:
                return {"provider": provider, "model": model, "pc": pc, "fallback": key == "fallback"}
        elif have.get(provider):
            return {"provider": provider, "model": model, "pc": pc, "fallback": key == "fallback"}
    return None


def local_default(installed=None):
    doc = default_doc()
    if not doc:
        return None
    if installed is None:
        refs = [doc.get(key) or {} for key in ("default", "fallback")]
        installed = ollama_installed() or [] if any(ref.get("provider") == "ollama" for ref in refs if isinstance(ref, dict)) else []
    return resolve(doc, host(), installed, {"claude": bool(binary("claude")), "codex": bool(binary("codex"))})


def launcher_name(ref):
    """the launcher's model name of a ref: claude/<alias>, codex/<model|default>, else Ollama's"""
    if ref["provider"] == "ollama":
        return ref["model"]
    return f"{ref['provider']}/{ref['model'] or 'default'}"


def from_launcher_name(name):
    """(provider, model) of a launcher model name"""
    name = str(name or "")
    for provider in ("claude", "codex"):
        if name.startswith(provider + "/"):
            model = name[len(provider) + 1:]
            return provider, "" if provider == "codex" and model == "default" else model
    return "ollama", name


# ── command line ─────────────────────────────────────────────────────────────
def say(data):
    sys.stdout.write(json.dumps(data, ensure_ascii=False) + "\n")
    sys.stdout.flush()


def stdin_json():
    try:
        data = json.loads(sys.stdin.read() or "{}")
    except ValueError:
        raise Failure("The request is not JSON")
    if not isinstance(data, dict):
        raise Failure("The request is not an object")
    return data


def main(args):
    # the launcher stops an answer by ending this process: the CLI's group goes with it
    signal.signal(signal.SIGTERM, lambda *_: sys.exit(143))
    command = args[0] if args else ""
    try:
        if command == "models":
            say({"host": host(), "claude": bool(binary("claude")), "codex": bool(binary("codex")), "tools": tools()})
        elif command == "run":
            request = stdin_json()
            for kind, text in run(str(request.get("provider") or ""), str(request.get("model") or ""), request.get("messages") or [],
                                  bool(request.get("think")), bool(request.get("short"))):
                say({kind: text})
                if kind == "error":
                    return 1
            say({"done": True})
        elif command == "ollama-chat":
            request = stdin_json()
            provider, model = from_launcher_name(request.get("model"))
            if provider == "ollama":
                raise Failure("Not a Claude or Codex model")
            for kind, text in run(provider, model, request.get("messages") or [], bool(request.get("think"))):
                if kind == "error":
                    say({"error": text})
                    return 1
                say({"model": request.get("model"), "message": {"role": "assistant", "content": text if kind == "delta" else "",
                                                                "thinking": text if kind == "thinking" else ""}, "done": False})
            say({"model": request.get("model"), "message": {"role": "assistant", "content": ""}, "done": True, "done_reason": "stop"})
        elif command == "complete":
            request = stdin_json()
            say({"text": complete(str(request.get("provider") or ""), str(request.get("model") or ""), request.get("messages") or [],
                                  bool(request.get("think")))})
        elif command == "default":
            installed = None
            if "--installed" in args:
                listed = args[args.index("--installed") + 1] if len(args) > args.index("--installed") + 1 else ""
                installed = [name for name in listed.split(",") if name]
            say(local_default(installed) or {})
        else:
            sys.stdout.write(__doc__)
            return 2
    except Failure as error:
        say({"error": str(error)})
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
