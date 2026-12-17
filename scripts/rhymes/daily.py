"""Daily beats: every day a beat from one of the user's categories ("$uicideboy$
type beat", "Lil Peep type beat" …) and a word that has to be in the words.

  <library>/.daily/<YYYY-MM-DD>/   the day: a song folder like any other (lyrics.txt,
                                   song.json with "daily", takes), never in the song list
  <library>/.daily/config.json     {categories: [{name, query}], words: [...]}
  <library>/.daily/log.json        every day ever drawn: beat, word, first line, kept or gone

The beat is not kept: it is streamed into a small buffer in the cache (the
last few days only) and streamed again when an older day is opened. A day
stays writable for KEEP_DAYS days, then it goes, words and takes, unless it
was kept: then it becomes an ordinary song (beat downloaded into it, no takes).

Only beats their maker gives away for profit (Spotify and the like): the title
has to say "free for profit", the description must not take it back (non-profit
only, a lease needed for streaming) and has to grant the use itself; what it
asks for (credit, a stream limit) is kept with the day.
"""

from __future__ import annotations

import datetime
import importlib.util
import json
import os
import random
import re
import shutil
import sqlite3
import threading
import time
from pathlib import Path

from library import Library, read_json, streamed, write

KEEP_DAYS = 30
BUFFERED = 3
DATE = re.compile(r"\d{4}-\d{2}-\d{2}")
CACHE = Path(os.environ.get("XDG_CACHE_HOME") or Path.home() / ".cache") / "pshell" / "rhymes" / "daily"


def _streams_net():
    """The Streams' yt-dlp: when YouTube takes it for a bot it borrows the browser's
    sign-in. Loaded by path, the folder's other modules stay out of sys.path."""
    spec = importlib.util.spec_from_file_location("streams_net", Path(__file__).resolve().parent.parent / "streams" / "net.py")
    module = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    module.YTDLP = os.environ.get("PSHELL_YTDLP", module.YTDLP)
    return module


net = _streams_net()


def sign_in_setting():
    """The Streams' "youtubeSignIn" switch holds here too (on unless turned off)."""
    db = Path(os.environ.get("XDG_STATE_HOME") or Path.home() / ".local" / "state") / "pshell" / "streams" / "streams.db"
    settings = {}
    try:
        con = sqlite3.connect(f"file:{db}?mode=ro", uri=True, timeout=2)
        try:
            row = con.execute("SELECT value FROM meta WHERE key = 'settings'").fetchone()
            settings = json.loads(row[0]) if row else {}
        finally:
            con.close()
    except (sqlite3.Error, ValueError):
        pass
    net.USE_BROWSER_SIGN_IN = bool((settings or {}).get("youtubeSignIn", True))


DEFAULT_CATEGORIES = [
    {"name": "$uicideboy$", "query": "suicideboys type beat"},
    {"name": "Lil Peep", "query": "lil peep type beat"},
    {"name": "Bones", "query": "bones type beat"},
    {"name": "Ghostemane", "query": "ghostemane type beat"},
    {"name": "Juice WRLD", "query": "juice wrld type beat"},
    {"name": "XXXTentacion", "query": "xxxtentacion type beat"},
]

# the title has to claim it
FOR_PROFIT = re.compile(r"free\s*(for|4|fo)\s*profit|\bf4p\b", re.I)
# the description takes it back
NOT_FOR_PROFIT = re.compile(
    r"non[\s-]*profit|not\s+for\s+profit|non[\s-]*commercial|personal\s+use\s+only|free\s+(download\s+)?for\s+non"
    r"|(for\s+profit|commercial(ly)?|monetiz\w+|streaming|spotify|distribut\w+)[^.!\n]{0,60}(must|need\s+to|have\s+to|please)\s+(purchase|buy|get)\s+(a\s+)?(lease|license|licence)"
    r"|(purchase|buy)\s+(a\s+)?(lease|license|licence)\s+(to|for|before)\s+(use|upload|releas|stream|monetiz|distribut|profit)",
    re.I)
# and has to grant it in its own words
GRANTS = re.compile(
    r"free\s*(for|4)\s*profit|100\s*%\s*(free\s+for\s+)?profit|(used|use\s+it|use\s+this\s+beat)\s+for\s+(100\s*%\s*)?profit|free\s+(to\s+use\s+)?for\s+(any|all|commercial)|free\s+for\s+any\s+use|any\s+use|all\s+platforms"
    r"|streaming\s+(services|platforms)|free\s+to\s+use|(use|release)\s+(it\s+)?(on|for)\s+(spotify|streaming)",
    re.I)
LIMIT = re.compile(r"((max(imum)?|up\s+to|limit(ed)?(\s+(of|to))?|first)\s*(of\s*)?[\d.,]+\s*[km]?\s*(monetized\s+|monetised\s+)?(streams|plays|sales|units|views))", re.I)
CREDIT = re.compile(r"\bcredit", re.I)
PRODUCER = re.compile(r"prod(?:uced)?\.?\s*(?:by\s*)?[:\-]?\s*([^\]\)\[\(|\"“”'\n]{2,32})", re.I)
TERMS = re.compile(r"free|profit|credit|stream|lease|licen[cs]e|monetiz|content\s*id|spotify|royalt", re.I)
QUOTED = re.compile(r"[\"“”']{1,2}([^\"“”']{2,40})[\"“”']{1,2}")

STOP = set("""about after again against almost alone along already also although always among another anyone anything around
because become before behind being below between both cannot could didn does doing done down during each either else enough
even ever every everyone everything from gonna gotta have having here hers herself himself into itself just know like little
made make many maybe might mine more most much must myself never nothing okay only other ours over really same should since
some something somebody someone still such sure than that their them themselves then there these they thing things think this
those though through thus together under until upon very want wanna well were what whatever when where whether which while who
whom whose will with within without would yeah year years your yours yourself""".split())


def today() -> str:
    return datetime.date.today().isoformat()


def ago(date: str) -> int:
    try:
        return (datetime.date.today() - datetime.date.fromisoformat(date)).days
    except ValueError:
        return 0


def song_id(date: str) -> str:
    return f".daily/{date}"


class Daily:
    def __init__(self, library: Library, phonetics=None):
        self.library = library
        self.ph = phonetics
        self.root = library.root / ".daily"
        # one draw at a time: the morning notice and an open can ask at once
        self.lock = threading.Lock()

    # ── what is kept ─────────────────────────────────────────────────────
    def config(self) -> dict:
        data = read_json(self.root / "config.json", None)
        if not isinstance(data, dict):
            data = {"categories": DEFAULT_CATEGORIES, "words": []}
        data.setdefault("categories", [])
        data.setdefault("words", [])
        return data

    def set_config(self, changes: dict) -> dict:
        data = self.config()
        if isinstance(changes.get("categories"), list):
            cats = []
            for c in changes["categories"]:
                name = str(c.get("name", "")).strip()
                query = str(c.get("query", "")).strip() or (f"{name} type beat" if name else "")
                if name and query:
                    cats.append({"name": name, "query": query})
            data["categories"] = cats
        if isinstance(changes.get("words"), list):
            data["words"] = sorted({str(w).strip().lower() for w in changes["words"] if str(w).strip()})
        write(self.root / "config.json", json.dumps(data, indent=1))
        return data

    def log(self) -> dict:
        data = read_json(self.root / "log.json", {})
        return data if isinstance(data, dict) else {}

    def note(self, date: str, changes: dict):
        data = self.log()
        data[date] = {**data.get(date, {}), **changes}
        write(self.root / "log.json", json.dumps(data, indent=1, ensure_ascii=False))

    def folder(self, date: str) -> Path:
        return self.root / date

    # ── the days ─────────────────────────────────────────────────────────
    def days(self) -> dict:
        """Every day of the log, newest first, with what is left of it."""
        self.purge()
        out = []
        for date, entry in self.log().items():
            folder = self.folder(date)
            here = (folder / "song.json").is_file()
            text, first, words = "", "", 0
            if here:
                try:
                    text = (folder / "lyrics.txt").read_text(encoding="utf-8")
                except OSError:
                    text = ""
                lines = [l.strip() for l in text.split("\n") if l.strip() and not re.fullmatch(r"\s*\[[^\]]+\]\s*", l)]
                first = lines[0] if lines else ""
                words = sum(len(l.split()) for l in lines)
            out.append({**entry, "date": date, "id": song_id(date) if here else "", "here": here, "title": self.title_of(date, entry), "first": first or entry.get("first", ""),
                        "words": words if here else entry.get("words", 0), "used": used(text, entry.get("word", "")) if here else entry.get("used", False),
                        "left": max(0, KEEP_DAYS - ago(date)) if here else 0})
        out.sort(key=lambda d: d["date"], reverse=True)
        return {"days": out, "today": today(), "streak": streak(out), "config": self.config(), "keepDays": KEEP_DAYS}

    def title_of(self, date: str, entry: dict) -> str:
        """What the day is called now: its song's title, the kept song's, or what the log kept."""
        if (self.folder(date) / "song.json").is_file():
            return read_json(self.folder(date) / "song.json", {}).get("title") or ""
        if entry.get("kept"):
            try:
                return read_json(self.library.folder(entry["kept"]) / "song.json", {}).get("title") or entry.get("title", "")
            except ValueError:
                pass
        return entry.get("title") or entry.get("name") or ""

    def rename(self, date: str, title: str) -> dict:
        title = title.strip() or "Untitled"
        entry = self.log().get(date, {})
        if (self.folder(date) / "song.json").is_file():
            self.library.rename(song_id(date), title)
        elif entry.get("kept") and (self.library.root / entry["kept"] / "song.json").is_file():
            self.library.rename(entry["kept"], title)
        self.note(date, {"title": title})
        return {"date": date, "title": title}

    def today_entry(self) -> dict | None:
        date = today()
        if (self.folder(date) / "song.json").is_file():
            return {"id": song_id(date), "date": date}
        return None

    def purge(self) -> list[str]:
        """Days older than KEEP_DAYS go, whole; the log keeps what they were."""
        gone = []
        try:
            folders = [p for p in self.root.iterdir() if p.is_dir() and DATE.fullmatch(p.name)]
        except OSError:
            return gone
        for folder in folders:
            if ago(folder.name) < KEEP_DAYS:
                continue
            try:
                text = (folder / "lyrics.txt").read_text(encoding="utf-8")
            except OSError:
                text = ""
            entry = self.log().get(folder.name, {})
            lines = [l.strip() for l in text.split("\n") if l.strip() and not re.fullmatch(r"\s*\[[^\]]+\]\s*", l)]
            self.note(folder.name, {"gone": True, "title": read_json(folder / "song.json", {}).get("title", ""), "first": lines[0] if lines else "", "words": sum(len(l.split()) for l in lines),
                                    "used": used(text, entry.get("word", ""))})
            shutil.rmtree(folder, ignore_errors=True)
            gone.append(folder.name)
        return gone

    # ── drawing a day ────────────────────────────────────────────────────
    def draw(self, progress=lambda *_: None, again: str = "") -> dict:
        """Today's day, drawn when it is not yet. `again`: "beat" or "word" draws that anew
        (only while nothing is written)."""
        with self.lock:
            return self._draw(progress, again)

    def _draw(self, progress, again):
        date = today()
        folder = self.folder(date)
        meta = read_json(folder / "song.json", None)
        if meta and not again:
            return {"id": song_id(date), "date": date, **summary(meta["daily"])}
        if meta and again:
            try:
                written = (folder / "lyrics.txt").read_text(encoding="utf-8").strip()
            except OSError:
                written = ""
            if written:
                raise RuntimeError("The day has words already")
            if (meta["daily"].get("redrawn") or {}).get(again):
                raise RuntimeError(f"The {again} was drawn anew today already")
        log = self.log()
        rng = random.Random(f"{date}:{again}:{time.time() if again else ''}")
        day = dict(meta["daily"]) if meta else {"date": date}
        if not meta or again == "word":
            day["word"] = self.word(rng)
        if not meta or again == "beat":
            used_ids = {e.get("video", {}).get("id") for e in log.values()} | {day.get("video", {}).get("id")}
            yesterday = log.get((datetime.date.fromisoformat(date) - datetime.timedelta(days=1)).isoformat(), {}).get("category")
            category, video = self.beat(rng, used_ids, {yesterday, day.get("category")} if again else {yesterday}, progress)
            day.update({"category": category["name"], "query": category["query"], **video})
            for name in ("beat", "beatName"):
                (meta or {}).pop(name, None)
        if again:
            day["redrawn"] = {**(day.get("redrawn") or {}), again: True}
        day["expires"] = (datetime.date.fromisoformat(date) + datetime.timedelta(days=KEEP_DAYS)).isoformat()
        now = time.time()
        title = day.get("name") or day["category"]
        if meta:
            meta.update({"daily": day, "modified": now})
            if again == "beat":
                meta.update({"title": title, "bpm": day.get("bpm", 0), "offset": 0, "key": None, "times": [], "cue": 0, "loop": None})
        else:
            meta = {"title": title, "artist": "", "created": now, "modified": now, "beat": "", "bpm": day.get("bpm", 0), "offset": 0,
                    "bar": 4, "times": [], "takes": [], "daily": day}
            write(folder / "lyrics.txt", "")
        write(folder / "song.json", json.dumps(meta, indent=1, ensure_ascii=False))
        self.note(date, {k: day.get(k) for k in ("category", "word", "video", "credit", "creditRequired", "limit", "license", "name")})
        return {"id": song_id(date), "date": date, "drawn": True, **summary(day)}

    def word(self, rng: random.Random) -> str:
        own = self.config().get("words") or []
        if own:
            return rng.choice(own)
        pool = []
        if self.ph is not None and getattr(self.ph, "ready", False):
            for word, rank in self.ph.rank.items():
                if 900 <= rank <= 9000 and word.isalpha() and len(word) >= 4 and word not in STOP and word in self.ph.words:
                    pool.append(word)
        pool.sort()
        return rng.choice(pool) if pool else rng.choice(["mirror", "smoke", "glass", "winter", "ghost", "river", "chain", "ashes"])

    def beat(self, rng, used_ids, avoid, progress):
        categories = self.config()["categories"] or DEFAULT_CATEGORIES
        order = [c for c in categories if c["name"] not in avoid] or list(categories)
        rng.shuffle(order)
        order += [c for c in categories if c not in order]
        tried = 0
        for category in order[:4]:
            progress(0.1 + 0.2 * tried, f"Looking for {category['name']}")
            tried += 1
            found = search(f"{category['query']} free for profit", 40)
            candidates = [e for e in found if e.get("id") and e["id"] not in used_ids and FOR_PROFIT.search(e.get("title") or "")
                          and not NOT_FOR_PROFIT.search(e.get("title") or "") and 60 <= (e.get("duration") or 0) <= 330]
            rng.shuffle(candidates)
            for entry in candidates[:6]:
                info = details(entry["id"])
                if not info:
                    continue
                verdict = license_of(info.get("title") or "", info.get("description") or "")
                if verdict["ok"]:
                    return category, video_of(info, verdict)
        raise RuntimeError("No beat free for profit found, try again later")

    # ── the beat, streamed ───────────────────────────────────────────────
    def buffered(self, video_id: str) -> Path | None:
        found = streamed(video_id)
        return Path(found) if found else None

    def stream(self, date: str, progress=lambda *_: None) -> dict:
        """The day's beat into the buffer (when it is not there), the oldest out."""
        meta = read_json(self.folder(date) / "song.json", {})
        video = (meta.get("daily") or {}).get("video") or {}
        if not video.get("id"):
            raise RuntimeError("The day has no beat")
        path = self.buffered(video["id"])
        if not path:
            progress(0.2, "Streaming")
            CACHE.mkdir(parents=True, exist_ok=True)
            sign_in_setting()
            result = net.ytdlp_run(["--no-playlist", "--no-progress", "-q", "-f", "bestaudio/best", "-o", str(CACHE / "%(id)s.%(ext)s"),
                                    "--", video["id"]], 240)
            path = self.buffered(video["id"])
            if not path:
                raise RuntimeError("The beat could not be streamed: " + (result.stderr.strip().splitlines() or ["gone?"])[-1][:160])
        os.utime(path)
        self.trim(keep=path)
        return {"id": song_id(date), "path": str(path)}

    def trim(self, keep: Path | None = None):
        try:
            files = sorted((p for p in CACHE.iterdir() if p.is_file()), key=lambda p: p.stat().st_mtime, reverse=True)
        except OSError:
            return
        for path in files[BUFFERED:]:
            if path != keep:
                path.unlink(missing_ok=True)

    # ── kept ─────────────────────────────────────────────────────────────
    def keep(self, date: str, progress=lambda *_: None) -> dict:
        """The day into the library as an ordinary song: the words, their times and versions, the beat
        downloaded into it; the takes stay behind and go with the day."""
        folder = self.folder(date)
        meta = read_json(folder / "song.json", None)
        if not meta:
            raise RuntimeError("The day is gone")
        source = self.stream(date, progress)["path"]
        progress(0.7, "Keeping")
        day = meta.get("daily") or {}
        song = self.library.create(meta.get("title") or day.get("category") or date)
        target = self.library.folder(song["id"])
        shutil.copy2(folder / "lyrics.txt", target / "lyrics.txt")
        if (folder / "versions").is_dir():
            shutil.copytree(folder / "versions", target / "versions", dirs_exist_ok=True)
        beat = "beat" + Path(source).suffix.lower()
        shutil.copy2(source, target / beat)
        kept = {k: meta[k] for k in ("artist", "bpm", "offset", "bar", "times", "key", "cue", "loop", "latency") if k in meta}
        new = read_json(target / "song.json", {})
        new.update(kept)
        new.update({"beat": beat, "beatName": day.get("video", {}).get("title", ""), "takes": [], "modified": time.time(),
                    "source": {k: day.get(k) for k in ("date", "category", "word", "video", "credit", "creditRequired", "limit", "license")}})
        write(target / "song.json", json.dumps(new, indent=1, ensure_ascii=False))
        self.library.export(song["id"])
        try:
            text = (folder / "lyrics.txt").read_text(encoding="utf-8")
        except OSError:
            text = ""
        lines = [l.strip() for l in text.split("\n") if l.strip() and not re.fullmatch(r"\s*\[[^\]]+\]\s*", l)]
        self.note(date, {"kept": song["id"], "first": lines[0] if lines else "", "words": sum(len(l.split()) for l in lines),
                         "used": used(text, day.get("word", ""))})
        shutil.rmtree(folder, ignore_errors=True)
        return {"date": date, "id": song["id"]}


# ── YouTube ──────────────────────────────────────────────────────────────
def search(query: str, count: int) -> list[dict]:
    try:
        sign_in_setting()
        return net.ytdlp_json(["--flat-playlist", "--", f"ytsearch{count}:{query}"], timeout=60).get("entries") or []
    except net.Failure:
        return []


def details(video_id: str) -> dict | None:
    try:
        sign_in_setting()
        return net.ytdlp_json(["--skip-download", "--no-playlist", "--", video_id], timeout=60)
    except net.Failure:
        return None


STREAMING = re.compile(r"spotify|apple\s*music|tidal|deezer|amazon\s*music|streaming|distribut\w*|dsps?\b|other\s+platforms|all\s+platforms|monetiz\w*|for\s+profit|commercial", re.I)
NEEDS_LEASE = re.compile(r"(need|must|have|has|required?|please)\s+(to\s+)?(get|buy|purchase|grab|acquire)\s+(a\s+|an\s+)?(lease|licen[cs]e)|(lease|licen[cs]e)\s+(is\s+)?(needed|required|necessary)", re.I)
# "after 10k streams you must buy a lease": a limit, not a refusal
AFTER_LIMIT = re.compile(r"after|over|exceed|beyond|more\s+than|once\s+you|reach|above|past|then|max\w*|limit|until|up\s+to|\d[\d.,]*\s*k?\s*(streams|plays)", re.I)
# the untagged file "for streaming" is sold: streaming is not free
SOLD_FOR_STREAMING = re.compile(r"(purchase|buy|lease|licen[cs]e)[^\n]{0,60}\(?\s*for\s+(streaming|spotify|distribution)|for\s+streaming\s+(services\s+)?(use\s+)?(you\s+)?(need|must|purchase|buy)", re.I)
# free, but a share of the royalties goes to the maker
ROYALTY_SPLIT = re.compile(r"royalt(y|ies)[^.\n]{0,80}(retain|split|%|percent|owed|goes)|\d+\s*%\s*(of\s+)?(the\s+)?(master|publishing|royalt)", re.I)
# "free for profit for youtube and soundcloud": not for Spotify
ONLY_SOME = re.compile(r"free\s*(for|4)\s*profit\s+(only\s+)?(for|on)\s+(youtube|soundcloud|yt|sc)\b(?![^.!\n]{0,60}(spotify|streaming|all|apple|every))", re.I)


def license_of(title: str, description: str) -> dict:
    """Whether the maker gives the beat away for profit on streaming platforms, and on what terms."""
    text = re.sub(r"\s+", " ", description)
    if (not FOR_PROFIT.search(title) or NOT_FOR_PROFIT.search(title) or NOT_FOR_PROFIT.search(text) or ONLY_SOME.search(text)
            or SOLD_FOR_STREAMING.search(text) or ROYALTY_SPLIT.search(text)):
        return {"ok": False}
    # the grant in the maker's own words: not the title copied in, not the tags
    own = " ".join(line for line in description.split("\n")
                   if line.strip() and title.strip().lower()[:30] not in line.lower() and not tags(line))
    if not GRANTS.search(own):
        return {"ok": False}
    # a lease asked for when it goes to streaming, that is not just beyond a limit
    for need in NEEDS_LEASE.finditer(text):
        before = text[max(0, need.start() - 200):need.start()]
        if STREAMING.search(before) and not AFTER_LIMIT.search(text[max(0, need.start() - 45):need.start()]):
            return {"ok": False}
    terms = []
    for sentence in re.split(r"(?<=[.!?])\s+|\n+", description):
        sentence = sentence.strip(" *•-–🔴🟢✅⚠️")
        if (sentence and sentence != title.strip() and TERMS.search(sentence) and len(sentence) < 240 and not tags(sentence)
                and not re.search(r"https?://|@\w|instagram|e-?mail|discount|code\s+\w+|% off|cart|bundle|\d\s*\+\s*\d|sale\b", sentence, re.I)):
            terms.append(sentence[:220])
    limit = LIMIT.search(text)
    return {"ok": True, "terms": terms[:6], "limit": limit.group(1).strip() if limit else "", "creditRequired": bool(CREDIT.search(text))}


def tags(line: str) -> bool:
    """A line of search words, not a sentence of the maker's."""
    low = line.lower()
    return (line.lstrip().startswith("#") or "type beat" in low
            or (line.count(",") >= 3 and not re.search(r"\b(this|you|is|are|can|must|may|use|used)\b", low)))


def video_of(info: dict, verdict: dict) -> dict:
    title = info.get("title") or ""
    producer = PRODUCER.search(title) or PRODUCER.search((info.get("description") or "")[:400])
    credit = producer.group(1).strip(" .-") if producer else (info.get("channel") or info.get("uploader") or "")
    name = QUOTED.search(title) or re.search(r"type\s*beat\s*[-–—|:]\s*([^(\[|]{2,40})", title, re.I)
    bpm = re.search(r"(\d{2,3})\s*bpm|bpm\s*[:\-]?\s*(\d{2,3})", (info.get("description") or "") + " " + title, re.I)
    return {
        "video": {"id": info.get("id"), "title": title, "channel": info.get("channel") or info.get("uploader") or "",
                  "url": info.get("webpage_url") or f"https://www.youtube.com/watch?v={info.get('id')}", "duration": info.get("duration") or 0},
        "name": name.group(1).strip().title() if name else "",
        "credit": f"prod. {credit}" if credit and not credit.lower().startswith("prod") else credit,
        "creditRequired": verdict["creditRequired"], "limit": verdict["limit"], "license": verdict["terms"],
        "bpm": float(next(g for g in bpm.groups() if g)) if bpm else 0,
    }


def summary(day: dict) -> dict:
    return {k: day.get(k, "") for k in ("category", "word", "name", "credit")}


def used(text: str, word: str) -> bool:
    if not word:
        return False
    return re.search(rf"\b{re.escape(word)}\w*", text, re.I) is not None


def streak(days: list[dict]) -> int:
    """Days in a row with words, up to today (today counts once written, yesterday keeps it alive)."""
    written = {d["date"] for d in days if d.get("words")}
    day = datetime.date.today()
    if day.isoformat() not in written:
        day -= datetime.timedelta(days=1)
    count = 0
    while day.isoformat() in written:
        count += 1
        day -= datetime.timedelta(days=1)
    return count

