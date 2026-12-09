"""rhymes-pc: what the Rhymes app on the phone asks of this PC
(docs/rhymes-app.md). The library itself comes through the sync (collection
`rhymes`); these need the PC: the speech model, the mixdown, drawing the
daily beat, keeping a day.

  status                 → {whisper: the speech model installed, root: the library}
  align {song, take}     → {times}: each line's start from a take
  mixdown {song}         → {name, path}: the beat and the takes mixed down
  daily                  → today's daily beat and word, drawn when they are not yet
  keep {date}            → {date, id}: the day kept as an ordinary song

`song` is the helper's song id (the folder, or `.daily/<date>`). A take the
phone just recorded comes through the sync and the NAS: align and mixdown
wait up to 90 s for it. Each runs `scripts/rhymes/rhymes.py` on its own
(PSHELL_RHYMES_PY points elsewhere), the window's helper need not run.
Only while the plugin `rhymes` is on.
"""

import asyncio
import json
import os
import re
from pathlib import Path

from .. import config
from ..hub import Refused

SONG = re.compile(r"^(\.daily/\d{4}-\d{2}-\d{2}|[^/\\.\0][^/\\\0]{0,79})$")
FILE = re.compile(r"^[^/\\.\0][^/\\\0]{0,119}$")
DATE = re.compile(r"^\d{4}-\d{2}-\d{2}$")
SLOW = 900        # the speech model, fetched the first time, or a long mixdown
found = {}


def script():
    return os.environ.get("PSHELL_RHYMES_PY") or str(config.ROOT / "scripts" / "rhymes" / "rhymes.py")


def wait_seconds():
    return float(os.environ.get("PSHELL_RHYMES_WAIT") or 90)


def whisper_ready():
    data = Path(os.environ.get("XDG_DATA_HOME") or Path.home() / ".local" / "share") / "pshell" / "video-venv"
    return (data / ".pshell-ready").exists() and (data / "bin" / "python").exists()


async def library_root():
    """PSHELL_LYRICS_DIR, else Lyrics in the XDG music folder (as library.py)."""
    if os.environ.get("PSHELL_LYRICS_DIR"):
        return Path(os.environ["PSHELL_LYRICS_DIR"])
    if "root" not in found:
        music = ""
        try:
            process = await asyncio.create_subprocess_exec("xdg-user-dir", "MUSIC", stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.DEVNULL)
            out, _ = await asyncio.wait_for(process.communicate(), 3)
            music = out.decode().strip()
        except (OSError, asyncio.TimeoutError):
            pass
        found["root"] = (Path(music) if music and music != str(Path.home()) else Path.home() / "Music") / "Lyrics"
    return found["root"]


async def run(args, timeout):
    """rhymes.py <args> → its JSON; its error as Refused("rhymes")."""
    process = await asyncio.create_subprocess_exec("python3", script(), *args, stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.PIPE)
    try:
        out, err = await asyncio.wait_for(process.communicate(), timeout)
    except asyncio.TimeoutError:
        process.kill()
        await process.wait()
        raise Refused("timeout", "Rhymes took too long") from None
    lines = out.decode(errors="replace").strip().splitlines()
    try:
        data = json.loads(lines[-1])
    except (ValueError, IndexError):
        data = None
    if process.returncode != 0 or not isinstance(data, dict) or "error" in data:
        problem = data.get("error") if isinstance(data, dict) else ""
        tail = err.decode(errors="replace").strip().splitlines()
        raise Refused("rhymes", str(problem or (tail[-1] if tail else "Rhymes failed"))[:300])
    return data


def read_meta(folder):
    try:
        meta = json.loads((folder / "song.json").read_text(encoding="utf-8"))
        return meta if isinstance(meta, dict) else None
    except (OSError, ValueError):
        return None


async def until(ready, seconds):
    """Waits for `ready()` (the sync bringing a take); → whether it came."""
    deadline = asyncio.get_running_loop().time() + seconds
    while not ready():
        if asyncio.get_running_loop().time() >= deadline:
            return False
        await asyncio.sleep(0.5)
    return True


def song_arg(args):
    song = str(args.get("song") or "")
    if not SONG.match(song) or song in (".", ".."):
        raise Refused("bad-args", "song is missing")
    return song


def setup(hub, _daemon):
    topic = "rhymes-pc"

    def guard():
        if not hub.on("rhymes"):
            raise Refused("plugin-off", topic)

    @hub.action(topic, "status", kinds=("phone", "cli"))
    async def status(_peer, _args):
        guard()
        return {"whisper": whisper_ready(), "root": str(await library_root())}

    @hub.action(topic, "align", kinds=("phone", "cli"))
    async def align(_peer, args):
        guard()
        song = song_arg(args)
        take = str(args.get("take") or "")
        if not FILE.match(take):
            raise Refused("bad-args", "take is missing")
        folder = await library_root() / song

        def here():
            meta = read_meta(folder)
            return bool(meta) and (folder / "takes" / take).is_file() and any(
                isinstance(t, dict) and t.get("file") == take for t in meta.get("takes") or [])
        if not await until(here, wait_seconds()):
            raise Refused("not-here", "The take has not reached this PC")
        data = await run(["align", song, take], SLOW)
        return {"times": data.get("times") or []}

    @hub.action(topic, "mixdown", kinds=("phone", "cli"))
    async def mixdown(_peer, args):
        guard()
        song = song_arg(args)
        folder = await library_root() / song

        def here():
            meta = read_meta(folder)
            if not meta:
                return False
            takes = [t for t in meta.get("takes") or [] if isinstance(t, dict) and t.get("on", True) is not False]
            return all(FILE.match(str(t.get("file") or "")) and (folder / "takes" / t["file"]).is_file() for t in takes)
        if not await until(here, wait_seconds()):
            raise Refused("not-here", "The takes have not reached this PC")
        data = await run(["bounce", song], SLOW)
        return {"name": data.get("name", ""), "path": data.get("path", "")}

    @hub.action(topic, "daily", kinds=("phone", "cli"))
    async def daily(_peer, _args):
        guard()
        return await run(["daily"], 300)

    @hub.action(topic, "keep", kinds=("phone", "cli"))
    async def keep(_peer, args):
        guard()
        date = str(args.get("date") or "")
        if not DATE.match(date):
            raise Refused("bad-args", "date is missing")
        return await run(["keep", date], 300)
