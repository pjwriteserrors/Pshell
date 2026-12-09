"""streams-pc: what the Streams app on the phone asks of this PC's streams
daemon (scripts/streams/daemon.py, docs/streams-app.md). Everything else the
app has from pcore; these need the PC: the subtitles, the sheets, the model,
the sound analysis, yt-dlp with the browser's sign-in, the PC's player.

  resolve {video | source, quality?}   → addresses the phone's player plays (phoneStreams)
  recap {video}                        → the recap before this episode: {file: /blob/…, seconds, lines} or {}
  who {series, video, at}              → people named in the last 90 s (whoNow)
  ask {series, video, at, question}    → an answer with its quote (askSeries)
  highlights {video}                   → moments that stand out (highlights)
  clip {video, at, seconds?}           → keeps the last 30 s (clipAdd)
  play {video, at} | {source}          → plays on this PC ("On PC")
  story {series} · sheets {series} · said {query}

Each forwards one request to `$RUNTIME/streams.sock`; the daemon runs while
the shell does. Without it: `unavailable`.
"""

import asyncio
import itertools
import json
import os
from pathlib import Path

from .. import config
from ..hub import Refused

SLOW = 240        # the model and yt-dlp take their time
ids = itertools.count(1)


def socket_path():
    runtime = os.environ.get("PSHELL_RUNTIME_DIR")
    return Path(runtime) / "streams.sock" if runtime else config.RUNTIME / "streams.sock"


async def ask(op, args, timeout=30):
    """One request to the streams daemon; its error as Refused("streams")."""
    try:
        reader, writer = await asyncio.wait_for(asyncio.open_unix_connection(str(socket_path()), limit=16 * 1024 * 1024), 3)
    except (OSError, asyncio.TimeoutError):
        raise Refused("unavailable", "Streams is not running on this PC") from None
    rid = f"phone-{next(ids)}"
    try:
        writer.write((json.dumps({"rid": rid, "op": op, **args}) + "\n").encode())
        await writer.drain()

        async def answer():
            # the daemon tells everybody its events on the same line: only the answer counts
            while line := await reader.readline():
                try:
                    reply = json.loads(line)
                except ValueError:
                    continue
                if reply.get("rid") == rid:
                    return reply
            raise Refused("unavailable", "Streams stopped")

        try:
            reply = await asyncio.wait_for(answer(), timeout)
        except asyncio.TimeoutError:
            raise Refused("timeout", "Streams did not answer") from None
    finally:
        writer.close()
    if not reply.get("ok"):
        raise Refused("streams", str(reply.get("error") or "Streams refused"))
    return reply.get("data")


def text(args, key, limit=200):
    value = str(args.get(key) or "").strip()
    if not value or len(value) > limit:
        raise Refused("bad-args", f"{key} is missing")
    return value


def number(args, key):
    try:
        return max(0.0, float(args.get(key) or 0))
    except (TypeError, ValueError):
        raise Refused("bad-args", f"{key} is a number") from None


def setup(hub, _daemon):
    topic = "streams-pc"

    @hub.action(topic, "resolve", kinds=("phone", "cli"))
    async def resolve(_peer, args):
        wanted = {"quality": int(number(args, "quality") or 1080)}
        if args.get("source"):
            wanted["source"] = text(args, "source")
        else:
            wanted["video"] = text(args, "video")
        return await ask("phoneStreams", wanted, SLOW)

    @hub.action(topic, "recap", kinds=("phone", "cli"))
    async def recap(_peer, args):
        found = await ask("phoneRecap", {"video": text(args, "video")})
        if not found or not found.get("file"):
            return {}
        return hub.blobs.wrap({**found, "file": {"$blob": found["file"]}})

    @hub.action(topic, "who", kinds=("phone", "cli"))
    async def who(_peer, args):
        return await ask("whoNow", {"series": text(args, "series"), "video": text(args, "video"), "at": number(args, "at")})

    @hub.action(topic, "ask", kinds=("phone", "cli"))
    async def question(_peer, args):
        return await ask("askSeries", {"series": text(args, "series"), "video": text(args, "video"), "at": number(args, "at"),
                                       "question": text(args, "question", 500)}, SLOW)

    @hub.action(topic, "highlights", kinds=("phone", "cli"))
    async def highlights(_peer, args):
        return await ask("highlights", {"video": text(args, "video")}, 60)

    @hub.action(topic, "clip", kinds=("phone", "cli"))
    async def clip(_peer, args):
        return await ask("clipAdd", {"video": text(args, "video"), "at": number(args, "at"), "seconds": number(args, "seconds") or 30})

    @hub.action(topic, "play", kinds=("phone", "cli"))
    async def play(_peer, args):
        if args.get("source"):
            return await ask("playLive", {"source": text(args, "source")})
        return await ask("play", {"video": text(args, "video"), "at": number(args, "at")})

    @hub.action(topic, "story", kinds=("phone", "cli"))
    async def story(_peer, args):
        return await ask("timeline", {"series": text(args, "series")}, 60)

    @hub.action(topic, "sheets", kinds=("phone", "cli"))
    async def sheets(_peer, args):
        return await ask("sheets", {"series": text(args, "series")}, 60)

    @hub.action(topic, "said", kinds=("phone", "cli"))
    async def said(_peer, args):
        return await ask("searchAll", {"query": text(args, "query")}, 60)
