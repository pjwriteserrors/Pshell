"""train: the PC as the workout's coach (docs/health-app.md, "The PC and the
watch as coach"). The Health app runs the session; while it does, it sends
the session's state here and the shell shows it big (core/services/TrainCoach.qml).

  coach {id, day, started, exercise, name, index, total, set, sets, reps, kg,
         hold, rest_ms, rest_total, hr, next, done_sets, playlist, paused,
         paused_ms}  (phone)
      → event "coach" to the shell, rest_ms turned into rest_until on this
        PC's clock (in a pause rest_held, the rest left; paused_ms into
        paused_since); with playlist true the workout playlist's file once
  end {id}                                            (phone) → event "end"
  card {name, rarity, sub, number, frame, foil}       (phone) → event "card"
  get                                                 (shell) → {session}
  act {action: done | more | skip | end | pause | resume}  (shell) → event "action"
      to the phone that runs the session

A session that has not been heard of for STALE seconds ends by itself (the
phone sends at least every minute).
"""

import asyncio
import json
import os
import time
from pathlib import Path

from .. import config
from ..hub import Refused

STALE = 15 * 60
ACTIONS = ("done", "more", "skip", "end", "pause", "resume")
RARITIES = ("common", "uncommon", "rare", "epic", "legendary", "mythic")
DEFAULT_PLAYLIST = "Workout"
# what a playlist for training is called when the chosen one is not there
LIKELY = ("workout", "training", "gym", "sport", "fitness")


def now_ms():
    return int(time.time() * 1000)


def playlists_root():
    override = os.environ.get("PSHELL_PLAYLISTS_DIR")
    return Path(override) if override else Path.home() / "Music" / "Playlists"


def playlist_name():
    """The music player's setting `workoutPlaylist` (music.json), else "Workout"."""
    try:
        value = json.loads((config.host.state_dir() / "music.json").read_text()).get("workoutPlaylist")
    except (OSError, ValueError, AttributeError):
        value = None
    return str(value).strip() if isinstance(value, str) and value.strip() else DEFAULT_PLAYLIST


def playlists(folder):
    """[(name, path)] of the .m3u8 files there: the #PLAYLIST: line, else the file's name."""
    out = []
    try:
        names = sorted(os.listdir(folder))
    except OSError:
        return out
    for name in names:
        if not name.lower().endswith((".m3u8", ".m3u")) or name.startswith("."):
            continue
        path = Path(folder) / name
        title = Path(name).stem
        try:
            with open(path, encoding="utf-8", errors="replace") as handle:
                for _, line in zip(range(5), handle):
                    if line.startswith("#PLAYLIST:"):
                        title = line[len("#PLAYLIST:"):].strip() or title
                        break
        except OSError:
            continue
        out.append((title, str(path)))
    return out


def find_playlist(wanted, folder=None):
    """The playlist of that name (or file name), else one that sounds like training; (name, path) or None."""
    found = playlists(folder or playlists_root())
    key = wanted.strip().lower()
    for title, path in found:
        if title.lower() == key or Path(path).stem.lower() == key:
            return title, path
    for title, path in found:
        if any(word in title.lower() for word in LIKELY):
            return title, path
    return None


def number(value, low, high, default=0):
    try:
        out = float(value)
    except (TypeError, ValueError):
        return default
    if out != out:
        return default
    return max(low, min(high, out))


def text(value, limit=120):
    return str(value or "").strip()[:limit]


def step(value):
    """The next exercise: {name, sets, reps, kg, hold}."""
    if not isinstance(value, dict) or not text(value.get("name")):
        return None
    return {"name": text(value.get("name")), "sets": int(number(value.get("sets"), 0, 99)), "reps": int(number(value.get("reps"), 0, 9999)),
            "kg": round(number(value.get("kg"), 0, 1000), 2), "hold": value.get("hold") is True}


def clean(args, at):
    """What the shell gets: known fields only, the rest on this PC's clock."""
    session = text(args.get("id"), 40)
    if not session:
        raise Refused("bad-args", "id is missing")
    rest_ms = int(number(args.get("rest_ms"), 0, 3600_000))
    paused = args.get("paused") is True
    hr = int(number(args.get("hr"), 0, 260))
    logged = args.get("logged") if isinstance(args.get("logged"), list) else []
    return {
        "id": session,
        "day": text(args.get("day")),
        "started": int(number(args.get("started"), 0, 1e14)),
        "exercise": text(args.get("exercise"), 80),
        "name": text(args.get("name")),
        "index": int(number(args.get("index"), 0, 999)),
        "total": int(number(args.get("total"), 0, 999)),
        "set": int(number(args.get("set"), 0, 99)),
        "sets": int(number(args.get("sets"), 0, 99)),
        "reps": int(number(args.get("reps"), 0, 9999)),
        "kg": round(number(args.get("kg"), 0, 1000), 2),
        "hold": args.get("hold") is True,
        "logged": [{"reps": int(number(s.get("reps"), 0, 9999)), "kg": round(number(s.get("kg"), 0, 1000), 2)} for s in logged[:30] if isinstance(s, dict)],
        "rest_until": at + rest_ms if rest_ms > 0 and not paused else 0,
        "rest_held": rest_ms if paused else 0,
        "paused": paused,
        "paused_since": at - int(number(args.get("paused_ms"), 0, 1e10)) if paused else 0,
        "rest_total": int(number(args.get("rest_total"), 0, 3600)),
        "hr": hr or None,
        "next": step(args.get("next")),
        "done_sets": int(number(args.get("done_sets"), 0, 999)),
        "total_sets": int(number(args.get("total_sets"), 0, 999)),
        "playlist": args.get("playlist") is True,
    }


def card(args):
    name = text(args.get("name"))
    if not name:
        raise Refused("bad-args", "name is missing")
    rarity = text(args.get("rarity"), 20).lower()
    return {"name": name, "rarity": rarity if rarity in RARITIES else "common", "sub": text(args.get("sub")),
            "number": text(args.get("number"), 12), "frame": text(args.get("frame"), 60), "foil": args.get("foil") is True,
            "kick": text(args.get("kick"), 60)}


class Coach:
    """The one session shown (a newer one of any phone takes its place)."""

    def __init__(self, hub, folder=None):
        self.hub = hub
        self.folder = folder
        self.session = None  # the cleaned state, plus device and playlist
        self.heard = 0.0
        self.music = {}  # session id → (name, path) or None

    async def tell(self, name, data):
        shell = self.hub.shell()
        if shell is not None:
            await self.hub.send(shell, {"type": "event", "topic": "train", "name": name, "data": data})

    def playlist_for(self, session):
        if session not in self.music:
            self.music = {session: find_playlist(playlist_name(), self.folder)}
        return self.music[session]

    async def coach(self, peer, args):
        state = clean(args, now_ms())
        state["device"] = getattr(peer, "device_id", None) or ""
        if state["playlist"]:
            found = self.playlist_for(state["id"])
            if found:
                state["playlist_name"], state["playlist_path"] = found
        self.session = state
        self.heard = time.monotonic()
        await self.tell("coach", state)
        return {"shown": self.hub.shell() is not None}

    async def end(self, _peer, args):
        session = text(args.get("id"), 40)
        if self.session is None or (session and session != self.session["id"]):
            return {}
        ended = self.session["id"]
        self.session = None
        self.music.pop(ended, None)
        await self.tell("end", {"id": ended})
        return {}

    async def act(self, _peer, args):
        action = text(args.get("action"), 10)
        if action not in ACTIONS:
            raise Refused("bad-args", f"action is one of {', '.join(ACTIONS)}")
        if self.session is None:
            raise Refused("no-session", "No workout runs")
        await self.hub.emit("train", "action", {"action": action, "id": self.session["id"]}, device_id=self.session["device"] or None)
        return {}

    async def expire(self):
        if self.session is not None and time.monotonic() - self.heard > STALE:
            await self.end(None, {})


def setup(hub, daemon):
    coach = Coach(hub)
    daemon.train_coach = coach

    hub.action("train", "coach", kinds=("phone", "cli"))(coach.coach)
    hub.action("train", "end", kinds=("phone", "cli"))(coach.end)
    hub.action("train", "act", kinds=("shell", "cli"))(coach.act)

    @hub.action("train", "card", kinds=("phone", "cli"))
    async def show_card(_peer, args):
        await coach.tell("card", card(args))
        return {"shown": hub.shell() is not None}

    @hub.action("train", "get", kinds=("shell", "cli"))
    async def get(_peer, _args):
        return {"session": coach.session}

    async def watch():
        while True:
            await asyncio.sleep(30)
            await coach.expire()

    daemon.background.append(watch)
