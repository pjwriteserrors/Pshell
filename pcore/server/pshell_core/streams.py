"""Streams on core (docs/streams-app.md): the light parts the phone needs
live while every PC is off. What the user follows comes from the PC through
the sync collection `streams`; this only answers what cannot wait for a PC.

- `GET /api/streams/play?video=<YouTube id>` | `?twitch=<login>` → addresses
  the phone's own player plays: `{video, audio, hls, height, duration, title,
  live, expires, cached}`. A video comes as one picture file and its original
  sound beside it (never an AI dub), a live stream as HLS. yt-dlp in the
  container (`CORE_YTDLP`, else `yt-dlp` on the PATH), one at a time, kept
  while the addresses hold. When YouTube asks whether it is a bot, YouTube is
  not asked again for half an hour (503 `bot_check`); Twitch goes on.
- `GET /api/streams/live?twitch=a,b` → `{streams: {login: {title, category,
  viewers, started}}}` of those live now, from Twitch's web GraphQL (no key),
  kept for a minute.

Any signed-in member or device. Nothing is stored.
"""
import asyncio
import json
import os
import re
import shutil
import time

import aiohttp

from .auth import Refused

YOUTUBE_ID = re.compile(r"^[A-Za-z0-9_-]{11}$")
LOGIN = re.compile(r"^[A-Za-z0-9_]{2,25}$")
BOT = re.compile(r"not a bot|sign in to confirm", re.I)
QUIET = 1800                 # after a bot check
TIMEOUT = 90
KEEP = 60                    # answers kept
LIVE_KEPT = 60
MAX_OUTPUT = 8 * 1024 * 1024
GQL = "https://gql.twitch.tv/gql"
GQL_CLIENT = "kimne78kx3ncx6brgo4mv6wki5h1ko"


def ytdlp():
    return os.environ.get("CORE_YTDLP") or shutil.which("yt-dlp") or ""


def expires_of(url):
    found = re.search(r"expire[=/](\d+)", url or "")
    return int(found.group(1)) if found else int(time.time() + 3 * 3600)


def original_audio(formats, language=None):
    """The sound as it was made: yt-dlp marks the original track; a dub never."""
    def note(item):
        return str(item.get("format_note") or "").lower()
    tracks = [item for item in formats if "dubbed" not in note(item) and "-drc" not in str(item.get("format_id"))]
    rank = lambda item: (item.get("abr") or item.get("tbr") or 0)  # noqa: E731
    marked = [item for item in tracks if (item.get("language_preference") or -1) >= 10 or "original" in note(item)]
    if marked:
        return sorted(marked, key=rank, reverse=True)
    languages = {item.get("language") for item in formats if item.get("language")}
    if len(languages) <= 1:
        return sorted(tracks, key=rank, reverse=True)
    if language:
        return sorted([item for item in tracks if item.get("language") == language], key=rank, reverse=True)
    return []


def pick(info, quality=1080):
    """yt-dlp's -J → what the phone plays (the same choice as the PC's
    scripts/streams/phone.py `phone_streams`); ValueError without any."""
    formats = info.get("formats") or []
    out = {"duration": info.get("duration") or 0, "title": info.get("title") or "", "live": bool(info.get("is_live")), "video": "", "audio": "", "hls": "", "height": 0}
    if out["live"] or not any(f.get("protocol") in ("https", "http") for f in formats):
        hls = [f for f in formats if str(f.get("protocol", "")).startswith("m3u8") and f.get("url") and f.get("vcodec") not in (None, "none")]
        fitting = [f for f in hls if (f.get("height") or 0) <= quality] or hls
        if fitting:
            best = max(fitting, key=lambda f: ((f.get("height") or 0), f.get("tbr") or 0))
            return {**out, "hls": best["url"], "height": best.get("height") or 0, "expires": expires_of(best["url"])}
    pictures = [f for f in formats if f.get("protocol") in ("https", "http") and f.get("url") and f.get("vcodec") not in (None, "none") and f.get("acodec") in (None, "none")
                and (f.get("height") or 0) <= quality and f.get("dynamic_range") in (None, "SDR")]
    pictures.sort(key=lambda f: (f.get("height") or 0, str(f.get("vcodec")).startswith("avc"), f.get("tbr") or 0), reverse=True)
    sounds = original_audio([f for f in formats if f.get("protocol") in ("https", "http") and f.get("url") and f.get("vcodec") in (None, "none")
                             and str(f.get("acodec")).startswith("mp4a")], info.get("language"))
    if pictures and sounds:
        return {**out, "video": pictures[0]["url"], "audio": sounds[0]["url"], "height": pictures[0].get("height") or 0, "expires": expires_of(pictures[0]["url"])}
    many = len({f.get("language") for f in formats if f.get("language")}) > 1
    whole = [f for f in formats if f.get("url") and f.get("vcodec") not in (None, "none") and f.get("acodec") not in (None, "none") and (f.get("height") or 0) <= quality
             and not (many and "dubbed" in str(f.get("format_note")).lower())]
    if whole:
        best = max(whole, key=lambda f: f.get("height") or 0)
        key = "hls" if str(best.get("protocol", "")).startswith("m3u8") else "video"
        return {**out, key: best["url"], "height": best.get("height") or 0, "expires": expires_of(best["url"])}
    raise ValueError("No stream a phone can play")


class Streams:
    def __init__(self):
        self.lock = asyncio.Lock()
        self.kept = {}            # (kind, ref, quality) → answer
        self.quiet_until = 0      # YouTube asked whether we are a bot
        self.live = {}            # login → (at, stream | None)
        self.gql = None           # tests: async (query) → data

    async def run(self, url):
        """yt-dlp -J; Refused when it is missing, YouTube says no or it fails."""
        tool = ytdlp()
        if not tool:
            raise Refused(503, "yt-dlp is not installed on core", "no_ytdlp")
        try:
            process = await asyncio.create_subprocess_exec(
                tool, "-J", "--no-playlist", "--skip-download", "--ignore-no-formats-error", "--no-warnings", url,
                stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.PIPE)
        except OSError:
            raise Refused(503, "yt-dlp is not installed on core", "no_ytdlp") from None
        try:
            out, err = await asyncio.wait_for(process.communicate(), TIMEOUT)
        except asyncio.TimeoutError:
            process.kill()
            await process.wait()
            raise Refused(504, "yt-dlp did not answer", "timeout") from None
        error = err.decode(errors="replace")
        if BOT.search(error):
            return None, error
        if len(out) > MAX_OUTPUT:
            raise Refused(502, "yt-dlp answered too much", "ytdlp")
        try:
            data = json.loads(out or b"null")
        except ValueError:
            data = None
        if not isinstance(data, dict):
            lines = [line for line in error.strip().splitlines() if line.startswith("ERROR")] or error.strip().splitlines() or ["yt-dlp failed"]
            raise Refused(502, lines[-1][:200], "ytdlp")
        return data, error

    async def play(self, kind, ref, quality=1080):
        key = (kind, ref, quality)
        known = self.kept.get(key)
        if known and time.time() + (known.get("duration") or 600) + 600 < known["expires"]:
            return {**known, "cached": True}
        youtube = kind == "video"
        if youtube and time.time() < self.quiet_until:
            raise Refused(503, "YouTube wants a sign-in for now", "bot_check")
        url = f"https://www.youtube.com/watch?v={ref}" if youtube else f"https://www.twitch.tv/{ref}"
        async with self.lock:      # one yt-dlp at a time: core sits next to Pi-hole
            known = self.kept.get(key)
            if known and time.time() + (known.get("duration") or 600) + 600 < known["expires"]:
                return {**known, "cached": True}
            data, _ = await self.run(url)
        if data is None:
            if youtube:
                self.quiet_until = time.time() + QUIET
            raise Refused(503, "YouTube wants a sign-in for now", "bot_check")
        try:
            answer = pick(data, quality)
        except ValueError as error:
            raise Refused(502, str(error), "no_stream") from None
        if not answer["live"]:
            self.kept[key] = answer
            while len(self.kept) > KEEP:
                self.kept.pop(next(iter(self.kept)))
        return {**answer, "cached": False}

    async def ask_gql(self, query):
        if self.gql:
            return await self.gql(query)
        timeout = aiohttp.ClientTimeout(total=15)
        async with aiohttp.ClientSession(timeout=timeout) as session:
            async with session.post(GQL, json={"query": query}, headers={"Client-ID": GQL_CLIENT}) as response:
                return await response.json(content_type=None)

    async def live_now(self, logins):
        now = time.time()
        wanted = [login for login in logins if now - self.live.get(login, (0, None))[0] > LIVE_KEPT]
        for start in range(0, len(wanted), 20):
            chunk = wanted[start:start + 20]
            query = "{ " + " ".join(f"u{index}: user(login: {json.dumps(login)}) {{ stream {{ title viewersCount createdAt game {{ name }} }} }}" for index, login in enumerate(chunk)) + " }"
            try:
                answer = await self.ask_gql(query)
            except (aiohttp.ClientError, asyncio.TimeoutError, ValueError) as error:
                raise Refused(502, f"Twitch did not answer ({error})", "twitch") from None
            for index, login in enumerate(chunk):
                stream = (((answer or {}).get("data") or {}).get(f"u{index}") or {}).get("stream")
                found = None
                if stream:
                    found = {"title": stream.get("title") or "", "viewers": stream.get("viewersCount") or 0, "category": (stream.get("game") or {}).get("name") or "",
                             "started": stamp(stream.get("createdAt"))}
                self.live[login] = (now, found)
        return {login: self.live[login][1] for login in logins if login in self.live and self.live[login][1]}


def stamp(text):
    if not text:
        return 0
    try:
        from datetime import datetime
        return int(datetime.fromisoformat(str(text).replace("Z", "+00:00")).timestamp())
    except ValueError:
        return 0


def member(request):
    from .calendar import member_of, signed_in
    return member_of(request, signed_in(request))


async def play(request):
    member(request)
    query = request.query
    quality = int(query.get("quality") or 1080)
    if quality not in (360, 480, 720, 1080, 1440, 2160):
        raise ValueError("quality is 360, 480, 720, 1080, 1440 or 2160")
    if query.get("video"):
        if not YOUTUBE_ID.match(query["video"]):
            raise ValueError("Not a YouTube video id")
        return await request.app["streams"].play("video", query["video"], quality)
    if query.get("twitch"):
        if not LOGIN.match(query["twitch"]):
            raise ValueError("Not a Twitch login")
        return await request.app["streams"].play("twitch", query["twitch"].lower(), quality)
    raise ValueError("video or twitch is needed")


async def live(request):
    member(request)
    logins = [login.lower() for login in str(request.query.get("twitch") or "").split(",") if login]
    if not logins or len(logins) > 100 or not all(LOGIN.match(login) for login in logins):
        raise ValueError("twitch is a list of up to 100 logins")
    return {"streams": await request.app["streams"].live_now(logins)}


def routes(app):
    app["streams"] = Streams()
    app.router.add_get("/api/streams/play", play)
    app.router.add_get("/api/streams/live", live)
