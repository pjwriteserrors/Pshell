"""chat: the PC's AI models answer the phone (docs/chat-app.md). The model runs
on the PC; the phone sends the conversation and gets the answer word by word
(events `thinking`, `delta`, then `done`).

  models                → {host, gpu, ollama, models, disk, tools, pulls}
  send {id, provider, model, messages, think, short}
                        → {}; events thinking/delta {id, text}, done {id[, stopped | error]}
  stop {id}
  pull {model}          → {}; events pull {model, status, completed, total, speed, eta}, pulled {model[, error]}
  cancel-pull {model}, remove {model}

`provider` is `ollama` (the local Ollama, OLLAMA_HOST), `claude` or `codex`
(the CLIs, run without any tool by scripts/ai_run.py). Only while the plugin
`chat` is on (protocol.json).
"""

import asyncio
import json
import os
import re
import shutil
import signal
import time
from pathlib import Path

import aiohttp

from .. import config
from ..hub import Refused

import ai_run  # noqa: E402,I001  scripts/ai_run.py (config puts scripts/ on the path)

MODEL = re.compile(r"^[A-Za-z0-9._:/@+-]{1,160}$")
CHAT_ID = re.compile(r"^[A-Za-z0-9_.:-]{1,80}$")
LINE_LIMIT = 16 << 20


def ollama_base():
    base = os.environ.get("OLLAMA_HOST") or "http://127.0.0.1:11434"
    if not base.startswith("http"):
        base = "http://" + base
    return base.rstrip("/")


def used_file():
    return config.host.state_dir() / "ai-used.json"


def mark_used(name):
    path = used_file()
    try:
        used = json.loads(path.read_text())
    except (OSError, ValueError):
        used = {}
    used = used if isinstance(used, dict) else {}
    used[name] = int(time.time() * 1000)
    try:
        path.parent.mkdir(parents=True, exist_ok=True)
        temp = path.with_suffix(".tmp")
        temp.write_text(json.dumps(used, indent=1))
        temp.replace(path)
    except OSError:
        pass


def read_used():
    try:
        used = json.loads(used_file().read_text())
        return used if isinstance(used, dict) else {}
    except (OSError, ValueError):
        return {}


def models_dir():
    """where Ollama keeps its models: OLLAMA_MODELS, the user's, the service's"""
    candidates = [os.environ.get("OLLAMA_MODELS"), str(Path.home() / ".ollama" / "models"),
                  "/usr/share/ollama/.ollama/models", "/var/lib/ollama"]
    for candidate in candidates:
        if candidate and os.path.isdir(candidate):
            return candidate
    return str(Path.home())


def vision_by_name(entry):
    families = [str(f).lower() for f in ((entry.get("details") or {}).get("families") or [])]
    name = str(entry.get("name") or "").lower()
    return any(f in ("clip", "mllama") for f in families) or any(word in name for word in ("llava", "vision", "-vl", "moondream", "bakllava"))


def model_arg(args):
    name = str(args.get("model") or "").strip()
    if not MODEL.match(name):
        raise Refused("bad-args", "model is missing")
    return name


def setup(hub, _daemon):
    running = {}            # chat id → task
    pulls = {}              # model → {"task", "state"}
    shown = {}              # digest → {"vision", "thinking"}
    gpu = {}

    async def say(peer, name, data):
        await hub.send(peer, {"type": "event", "topic": "chat", "name": name, "data": data})

    async def tell_phones(name, data):
        for peer in hub.phones():
            await say(peer, name, data)

    # ── what this PC has ─────────────────────────────────────────────────────
    async def graphics():
        if "text" in gpu:
            return gpu["text"]
        text = "CPU"
        try:
            process = await asyncio.create_subprocess_exec(
                "nvidia-smi", "--query-gpu=name,memory.total", "--format=csv,noheader,nounits",
                stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.DEVNULL)
            out, _ = await asyncio.wait_for(process.communicate(), 4)
            first = out.decode(errors="replace").strip().splitlines()[0] if process.returncode == 0 and out.strip() else ""
            if first and "," in first:
                name, memory = (part.strip() for part in first.rsplit(",", 1))
                name = re.sub(r"^(NVIDIA\s+)?(GeForce\s+)?", "", name)
                text = f"{name} · {round(float(memory) / 1024)} GB"
        except (OSError, asyncio.TimeoutError, ValueError, IndexError):
            pass
        gpu["text"] = text
        return text

    async def capabilities(session, entry):
        digest = str(entry.get("digest") or entry.get("name"))
        if digest not in shown:
            found = {"vision": vision_by_name(entry), "thinking": False}
            try:
                async with session.post(f"{ollama_base()}/api/show", json={"model": entry["name"]}) as response:
                    if response.status == 200:
                        caps = (await response.json()).get("capabilities") or []
                        if caps:
                            found = {"vision": "vision" in caps, "thinking": "thinking" in caps}
            except (aiohttp.ClientError, asyncio.TimeoutError, ValueError):
                pass
            shown[digest] = found
        return shown[digest]

    @hub.action("chat", "models", kinds=("phone", "cli"))
    async def models(_peer, _args):
        listed, loaded, up = [], set(), False
        try:
            async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=8)) as session:
                async with session.get(f"{ollama_base()}/api/tags") as response:
                    listed = (await response.json()).get("models", [])
                up = True
                try:
                    async with session.get(f"{ollama_base()}/api/ps") as response:
                        loaded = {m.get("name") for m in (await response.json()).get("models", [])}
                except (aiohttp.ClientError, asyncio.TimeoutError, ValueError):
                    pass
                found = await asyncio.gather(*(capabilities(session, entry) for entry in listed))
        except (aiohttp.ClientError, asyncio.TimeoutError, ValueError):
            listed, found = [], []
        used = read_used()
        result = []
        for entry, caps in zip(listed, found):
            details = entry.get("details") or {}
            name = entry["name"]
            result.append({
                "name": name, "size": entry.get("size", 0), "parameters": details.get("parameter_size", ""),
                "family": details.get("family", ""), "vision": caps["vision"], "thinking": caps["thinking"],
                "loaded": name in loaded, "used": int(used.get(name, 0)),
            })
        try:
            free = shutil.disk_usage(models_dir()).free
        except OSError:
            free = 0
        return {
            "host": ai_run.host(), "gpu": await graphics(), "ollama": up, "models": result,
            "disk": {"used": sum(m["size"] for m in result), "free": free},
            "tools": await asyncio.to_thread(ai_run.tools),
            "pulls": [dict(p["state"]) for p in pulls.values()],
        }

    # ── answers ──────────────────────────────────────────────────────────────
    async def answer_ollama(peer, chat_id, model, messages, think):
        body = {"model": model, "messages": messages, "stream": True, "think": bool(think), "keep_alive": "10m"}
        async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=None, sock_read=300)) as session:
            for attempt in (0, 1):
                async with session.post(f"{ollama_base()}/api/chat", json=body) as response:
                    if response.status != 200:
                        text = (await response.text())[:300]
                        if attempt == 0 and "think" in text:
                            # a model that cannot think refuses the switch
                            body.pop("think", None)
                            continue
                        try:
                            text = json.loads(text).get("error") or text
                        except ValueError:
                            pass
                        raise Refused("failed", text)
                    async for line in response.content:
                        if not line.strip():
                            continue
                        chunk = json.loads(line)
                        if chunk.get("error"):
                            raise Refused("failed", str(chunk["error"]))
                        message = chunk.get("message") or {}
                        if message.get("thinking"):
                            await say(peer, "thinking", {"id": chat_id, "text": message["thinking"]})
                        if message.get("content"):
                            await say(peer, "delta", {"id": chat_id, "text": message["content"]})
                        if chunk.get("done"):
                            return
                    return

    async def answer_cli(peer, chat_id, provider, model, messages, think, short):
        folder = await asyncio.to_thread(ai_run.workdir)
        process = None
        try:
            try:
                argv, given = await asyncio.to_thread(ai_run.prepare, provider, model, messages, think, short, folder)
            except ai_run.Failure as error:
                raise Refused("failed", str(error)) from None
            process = await asyncio.create_subprocess_exec(
                *argv, cwd=folder, stdin=asyncio.subprocess.PIPE, stdout=asyncio.subprocess.PIPE,
                stderr=asyncio.subprocess.PIPE, start_new_session=True, limit=LINE_LIMIT, env=dict(os.environ, NO_COLOR="1"))
            errors = asyncio.ensure_future(process.stderr.read())
            process.stdin.write(given.encode())
            await process.stdin.drain()
            process.stdin.close()
            read = ai_run.reader(provider)
            failed = None

            async def lines():
                nonlocal failed
                async for line in process.stdout:
                    try:
                        event = json.loads(line)
                    except ValueError:
                        continue
                    for kind, text in read.feed(event) if isinstance(event, dict) else []:
                        if kind == "model":
                            await asyncio.to_thread(ai_run.note_model, provider, model, text)
                        elif kind == "error":
                            failed = failed or text
                        else:
                            await say(peer, kind, {"id": chat_id, "text": text})

            try:
                await asyncio.wait_for(lines(), ai_run.TIMEOUT)
            except asyncio.TimeoutError:
                raise Refused("timeout", f"{ai_run.LABELS[provider]} took too long") from None
            await process.wait()
            tail = (await errors).decode(errors="replace").strip().splitlines()
            if failed:
                raise Refused("failed", failed)
            if process.returncode:
                raise Refused("failed", (tail[-1] if tail else f"{ai_run.LABELS[provider]} failed")[:300])
        finally:
            if process and process.returncode is None:
                try:
                    os.killpg(process.pid, signal.SIGTERM)
                except OSError:
                    pass
            shutil.rmtree(folder, ignore_errors=True)

    async def answer(peer, chat_id, provider, model, messages, think, short):
        try:
            if provider == "ollama":
                if short:
                    messages = [{"role": "system", "content": ai_run.SHORT}] + messages
                await answer_ollama(peer, chat_id, model, messages, think)
            else:
                await answer_cli(peer, chat_id, provider, model, messages, think, short)
            await say(peer, "done", {"id": chat_id})
        except asyncio.CancelledError:
            await say(peer, "done", {"id": chat_id, "stopped": True})
        except Refused as error:
            await say(peer, "done", {"id": chat_id, "error": error.message})
        except (aiohttp.ClientError, asyncio.TimeoutError, ValueError, OSError) as error:
            text = str(error) if provider != "ollama" else "Ollama is not running on the PC"
            await say(peer, "done", {"id": chat_id, "error": text or "failed"})
        finally:
            running.pop(chat_id, None)

    @hub.action("chat", "send", kinds=("phone", "cli"))
    async def send(peer, args):
        chat_id = str(args.get("id", ""))
        provider = str(args.get("provider") or "ollama")
        model = str(args.get("model") or "")
        messages = []
        for m in args.get("messages", []):
            if not isinstance(m, dict) or m.get("role") not in ("system", "user", "assistant"):
                continue
            message = {"role": str(m["role"]), "content": str(m.get("content", ""))}
            # pictures, base64, for models that see
            images = [str(image) for image in m.get("images", []) if isinstance(image, str)][:6]
            if images:
                message["images"] = images
            messages.append(message)
        if provider not in ai_run.PROVIDERS:
            raise Refused("bad-request", "Unknown provider")
        if not CHAT_ID.match(chat_id) or not messages or (provider == "ollama" and not model) or (model and not MODEL.match(model)):
            raise Refused("bad-request", "A model and a message are needed")
        if chat_id in running:
            raise Refused("busy", "That chat is answering already")
        await asyncio.to_thread(mark_used, model if provider == "ollama" else f"{provider}/{model or 'default'}")
        running[chat_id] = hub.spawn(answer(peer, chat_id, provider, model, messages, bool(args.get("think")), bool(args.get("short"))))
        return {}

    @hub.action("chat", "stop", kinds=("phone", "cli"))
    async def stop(_peer, args):
        task = running.get(str(args.get("id", "")))
        if task:
            task.cancel()
        return {}

    # ── installing and removing ──────────────────────────────────────────────
    async def pulling(name):
        state = pulls[name]["state"]
        last = 0.0
        samples = []
        try:
            async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=None, sock_read=600)) as session:
                async with session.post(f"{ollama_base()}/api/pull", json={"model": name, "name": name, "stream": True}) as response:
                    if response.status != 200:
                        text = (await response.text())[:300]
                        try:
                            text = json.loads(text).get("error") or text
                        except ValueError:
                            pass
                        raise Refused("failed", text)
                    async for line in response.content:
                        if not line.strip():
                            continue
                        chunk = json.loads(line)
                        if chunk.get("error"):
                            raise Refused("failed", str(chunk["error"]))
                        state["status"] = str(chunk.get("status") or "")
                        if chunk.get("total"):
                            if chunk.get("digest") != state.get("digest"):
                                state["digest"] = chunk.get("digest")
                                samples = []
                            state["total"] = int(chunk["total"])
                            state["completed"] = int(chunk.get("completed") or 0)
                            now = time.monotonic()
                            samples = [s for s in samples if now - s[0] < 5] + [(now, state["completed"])]
                            if len(samples) > 1 and samples[-1][0] > samples[0][0]:
                                state["speed"] = int((samples[-1][1] - samples[0][1]) / (samples[-1][0] - samples[0][0]))
                            left = state["total"] - state["completed"]
                            state["eta"] = int(left / state["speed"]) if state.get("speed") else 0
                        now = time.monotonic()
                        if now - last >= 0.5 or chunk.get("status") == "success":
                            last = now
                            await tell_phones("pull", {k: v for k, v in state.items() if k != "digest"})
                        if chunk.get("status") == "success":
                            break
            await tell_phones("pulled", {"model": name})
        except asyncio.CancelledError:
            await tell_phones("pulled", {"model": name, "error": "Cancelled"})
        except Refused as error:
            await tell_phones("pulled", {"model": name, "error": error.message})
        except (aiohttp.ClientError, asyncio.TimeoutError, ValueError):
            await tell_phones("pulled", {"model": name, "error": "Ollama is not running on the PC"})
        finally:
            pulls.pop(name, None)

    @hub.action("chat", "pull", kinds=("phone", "cli"))
    async def pull(_peer, args):
        name = model_arg(args)
        if name not in pulls:
            pulls[name] = {"state": {"model": name, "status": "starting", "completed": 0, "total": 0, "speed": 0, "eta": 0}}
            pulls[name]["task"] = hub.spawn(pulling(name))
        return {}

    @hub.action("chat", "cancel-pull", kinds=("phone", "cli"))
    async def cancel_pull(_peer, args):
        entry = pulls.get(model_arg(args))
        if entry and entry.get("task"):
            entry["task"].cancel()
        return {}

    @hub.action("chat", "remove", kinds=("phone", "cli"))
    async def remove(_peer, args):
        name = model_arg(args)
        try:
            async with aiohttp.ClientSession(timeout=aiohttp.ClientTimeout(total=30)) as session:
                async with session.delete(f"{ollama_base()}/api/delete", json={"model": name, "name": name}) as response:
                    if response.status == 404:
                        raise Refused("missing", f"{name} is not installed")
                    if response.status != 200:
                        raise Refused("failed", (await response.text())[:200])
        except (aiohttp.ClientError, asyncio.TimeoutError):
            raise Refused("no-ollama", "Ollama is not running on the PC") from None
        return {}
