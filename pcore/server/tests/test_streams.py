"""Streams on core (streams.py): addresses for the phone's player from a fake
yt-dlp (picture and the original sound, never a dub; HLS for live), kept while
they hold, one yt-dlp at a time, quiet after YouTube's bot check; Twitch's
live state from a faked GraphQL; signed in only."""
import asyncio
import json
import os
import stat
import tempfile
import time
from pathlib import Path

from common import Client, Core, run  # noqa: E402
from pshell_core import streams as mod  # noqa: E402

EXPIRE = int(time.time()) + 6 * 3600
VIDEO = {"duration": 600, "title": "Ep. 15", "language": "de", "formats": [
    {"format_id": "137", "protocol": "https", "url": f"https://v/137?expire={EXPIRE}", "vcodec": "avc1.640028", "acodec": "none", "height": 1080, "tbr": 4000},
    {"format_id": "313", "protocol": "https", "url": "https://v/313", "vcodec": "vp9", "acodec": "none", "height": 2160},
    {"format_id": "140-1", "protocol": "https", "url": "https://a/en", "vcodec": "none", "acodec": "mp4a.40.2", "language": "en", "format_note": "English (dubbed-auto)", "abr": 129},
    {"format_id": "140-0", "protocol": "https", "url": "https://a/de", "vcodec": "none", "acodec": "mp4a.40.2", "language": "de", "format_note": "original", "language_preference": 10, "abr": 129},
]}
LIVE = {"is_live": True, "title": "Live", "formats": [
    {"protocol": "m3u8_native", "url": "https://h/720", "vcodec": "avc1", "acodec": "mp4a", "height": 720},
    {"protocol": "m3u8_native", "url": "https://h/1080", "vcodec": "avc1", "acodec": "mp4a", "height": 1080},
]}


def fake_ytdlp(folder):
    """A yt-dlp that answers from <folder>/<last word of the address>.json and notes each call."""
    tool = Path(folder) / "yt-dlp"
    tool.write_text(f"""#!/usr/bin/env python3
import json, sys, time
folder = {str(folder)!r}
url = sys.argv[-1]
open(folder + "/calls", "a").write(url + "\\n")
name = url.rstrip("/").split("/")[-1].split("=")[-1]
try:
    answer = open(folder + "/" + name + ".json").read()
except OSError:
    print("ERROR: [youtube] " + name + ": Video unavailable", file=sys.stderr)
    print("null")
    sys.exit(1)
if answer == "BOT":
    print("ERROR: [youtube] x: Sign in to confirm you're not a bot", file=sys.stderr)
    sys.exit(1)
time.sleep(0.2)
print(answer)
""")
    tool.chmod(tool.stat().st_mode | stat.S_IEXEC)
    return tool


def units():
    found = mod.pick(VIDEO)
    assert (found["video"], found["audio"], found["height"], found["expires"]) == (f"https://v/137?expire={EXPIRE}", "https://a/de", 1080, EXPIRE), found
    assert mod.pick(LIVE)["hls"] == "https://h/1080" and mod.pick(LIVE, 720)["hls"] == "https://h/720"
    try:
        mod.pick({"formats": []})
        raise AssertionError("nothing to play")
    except ValueError:
        pass


async def main():
    units()
    folder = Path(tempfile.mkdtemp(prefix="core-streams-"))
    os.environ["CORE_YTDLP"] = str(fake_ytdlp(folder))
    (folder / "abcdefghijk.json").write_text(json.dumps(VIDEO))
    (folder / "gronkh.json").write_text(json.dumps(LIVE))
    (folder / "botbotbotbo.json").write_text("BOT")
    core = await Core().start()
    core.add_user("lu", "lu password 1", "admin")
    lu, stranger = Client(core.base), Client(core.base)
    try:
        assert (await stranger.get("/api/streams/play?video=abcdefghijk"))[0] == 401
        await lu.login("lu", "lu password 1")
        status, data = await lu.get("/api/streams/play?video=abcdefghijk")
        assert status == 200 and data["audio"] == "https://a/de" and not data["cached"], data
        # kept while the addresses hold, and two at once ask yt-dlp once
        both = await asyncio.gather(lu.get("/api/streams/play?video=abcdefghijk"), lu.get("/api/streams/play?video=abcdefghijk"))
        assert all(answer[1]["cached"] for answer in both), both
        assert (folder / "calls").read_text().count("abcdefghijk") == 1
        status, data = await lu.get("/api/streams/play?twitch=Gronkh")
        assert status == 200 and data["live"] and data["hls"] == "https://h/1080", data
        # a live stream is asked anew each time
        await lu.get("/api/streams/play?twitch=gronkh")
        assert (folder / "calls").read_text().count("gronkh") == 2
        status, data = await lu.get("/api/streams/play?video=unknownvidx")
        assert status == 502 and data["code"] == "ytdlp" and "unavailable" in data["error"], data
        assert (await lu.get("/api/streams/play?video=../etc"))[0] == 400
        assert (await lu.get("/api/streams/play"))[0] == 400
        # the bot check: YouTube rests, Twitch goes on
        status, data = await lu.get("/api/streams/play?video=botbotbotbo")
        assert status == 503 and data["code"] == "bot_check", data
        calls = (folder / "calls").read_text().count("\n")
        status, data = await lu.get("/api/streams/play?video=unknownvidy")
        assert status == 503 and data["code"] == "bot_check" and (folder / "calls").read_text().count("\n") == calls
        assert (await lu.get("/api/streams/play?twitch=gronkh"))[0] == 200
        # without yt-dlp
        os.environ["CORE_YTDLP"] = str(folder / "missing")
        core.app["streams"].quiet_until = 0
        status, data = await lu.get("/api/streams/play?video=zzzzzzzzzzz")
        assert status == 503 and data["code"] == "no_ytdlp", data

        # who is live on Twitch
        asked = []

        async def gql(query):
            asked.append(query)
            return {"data": {"u0": {"stream": {"title": "Elden Ring", "viewersCount": 12400, "createdAt": "2026-12-08T17:30:00Z", "game": {"name": "Elden Ring"}}}, "u1": {"stream": None}}}
        core.app["streams"].gql = gql
        status, data = await lu.get("/api/streams/live?twitch=gronkh,papaplatte")
        assert status == 200 and list(data["streams"]) == ["gronkh"] and data["streams"]["gronkh"]["viewers"] == 12400, data
        await lu.get("/api/streams/live?twitch=gronkh,papaplatte")
        assert len(asked) == 1
        assert (await lu.get("/api/streams/live?twitch=bad login"))[0] == 400
    finally:
        os.environ.pop("CORE_YTDLP", None)
        await lu.close()
        await stranger.close()
        await core.stop()


if __name__ == "__main__":
    run(main)
