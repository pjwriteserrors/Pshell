"""The music library (docs/nas.md "Music", docs/music-app.md): every audio
file of the index with its tags, grouped into albums and artists the way the
Music app groups them (its `Library.kt` follows the same rules).

- **Tags** come from the `music` task (tasks/music.py, ffprobe) that the
  feeder (taskqueue.feed_music) starts for new and changed songs; a file
  without tags is a song all the same: its name is the title, its folder the
  album. What lies in a hidden folder (a `.pshell` of Rhymes, `.thumbnails`)
  is no song, as it is no photo. `music_folders` (default /Songs) makes the
  library; every other audio file is read too and listed apart
  (`/api/music/songs?scope=other`).
- **Albums**: by album artist and album; without an album artist by album
  and folder, so two albums called "Greatest Hits" stay two.
- **Covers**: the song's own picture (the thumbnail task takes it out), else
  a picture beside it (cover.jpg, folder.jpg, …, else any), as thumbnails.
- **Waves**: how loud a song is along its length, 360 points, as the
  desktop player draws it (scripts/music/music.py `wave_of`), kept beside
  the thumbnails.
- **Lyrics**: an `.lrc` beside the song, else LRCLIB through
  scripts/lyrics.py (the desktop's own code, deployed with scripts/files);
  answers kept in `results` (misses for a week).
- **Recognize**: a clip from the phone's microphone named by Shazam through
  scripts/song_detect.py (`identify`), and found again in the library. On
  the NAS because it runs on the Pi beside core with numpy and ffmpeg, also
  while every PC is off, and holds the library for "in your library".
"""
import asyncio
import hashlib
import json
import os
import re
import subprocess
import time

from aiohttp import web

from .api import body_error, nas_of, ok
from .areas import clean
from .auth import need

HIDDEN = "%/.%"
COVER_NAMES = ("cover", "folder", "front", "album", "albumart", "artwork", "scan", "art")
WAVE_POINTS = 360
LYRICS_MISS_DAYS = 7
NUMBERED = re.compile(r"^\s*(\d{1,3}[\s._-]+(-\s+)?)")
_wave_lock = asyncio.Lock()


# ── the index ─────────────────────────────────────────────────────────────
def folders_where(nas, alias="f", inside=True):
    """SQL limiting rows to the library's folders (`music_folders`, default
    /Songs), or with inside=False to every other audio file."""
    folders = nas.settings.get("music_folders") or ["/Songs"]
    if "/" in folders:
        return ("", []) if inside else (" AND 0", [])
    test = " OR ".join(f"{alias}.path LIKE ?" for _ in folders)
    return (" AND (" if inside else " AND NOT (") + test + ")", [clean(f).rstrip("/") + "/%" for f in folders]


def unread_songs(nas, limit):
    # every audio file is read: the library's folders make the library, the
    # rest is listed apart ("other audio files")
    rows = nas.db.all("SELECT f.path FROM files f LEFT JOIN music m ON m.path=f.path WHERE f.kind='audio' AND f.dir=0 "
                      "AND f.path NOT LIKE ? AND (m.path IS NULL OR m.mtime IS NOT f.mtime) LIMIT ?",
                      HIDDEN, limit)
    return [row["path"] for row in rows]


def forget_gone(nas):
    nas.db.run("DELETE FROM music WHERE NOT EXISTS (SELECT 1 FROM files f WHERE f.path=music.path AND f.dir=0)")


def store_songs(nas, songs):
    now = time.time()
    with nas.db.transaction() as conn:
        for path, song in songs.items():
            conn.execute("INSERT OR REPLACE INTO music(path, mtime, size, title, artist, albumartist, album, track, disc, "
                         "year, genre, duration, cover, at) VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
                         (path, song.get("mtime"), song.get("size"), song.get("title") or "", song.get("artist") or "",
                          song.get("albumartist") or "", song.get("album") or "", int(song.get("track") or 0),
                          int(song.get("disc") or 0), int(song.get("year") or 0), song.get("genre") or "",
                          float(song.get("duration") or 0), int(bool(song.get("cover"))), now))


# ── songs, albums, artists ───────────────────────────────────────────────
def plain(text):
    return re.sub(r"[^\w]+", " ", str(text or "").casefold()).strip()


def title_of_name(path):
    """`03 - Paper Moon.flac` → `Paper Moon`"""
    stem = os.path.splitext(path.rsplit("/", 1)[-1])[0]
    return NUMBERED.sub("", stem).strip() or stem


def folder_of(path):
    return path.rsplit("/", 1)[0] or "/"


def album_key(song):
    if song["albumartist"]:
        return "a\0" + song["albumartist"].casefold() + "\0" + song["album"].casefold()
    return "f\0" + song["album"].casefold() + "\0" + folder_of(song["path"])


def album_id(song):
    return hashlib.sha1(album_key(song).encode()).hexdigest()[:12]


def song_json(row, lrcs):
    path = row["path"]
    folder = folder_of(path)
    song = {
        "path": path, "title": row["title"] or title_of_name(path), "artist": row["artist"] or row["albumartist"] or "",
        "albumartist": row["albumartist"] or "", "album": row["album"] or folder.rsplit("/", 1)[-1] or "",
        "track": row["track"] or 0, "disc": row["disc"] or 0, "year": row["year"] or 0, "genre": row["genre"] or "",
        "duration": row["duration"] or 0, "cover": bool(row["cover"]), "lrc": os.path.splitext(path)[0] in lrcs,
        "size": row["size"] or 0, "mtime": row["mtime"] or 0,
    }
    song["albumId"] = album_id(song)
    return song


def all_songs(nas, inside=True):
    where, args = folders_where(nas, "m", inside)
    rows = nas.db.all("SELECT m.* FROM music m WHERE m.path NOT LIKE ?" + where, HIDDEN, *args)
    lrcs = {os.path.splitext(row["path"])[0] for row in nas.db.all(
        "SELECT path FROM files WHERE dir=0 AND (path LIKE '%.lrc' OR path LIKE '%.LRC') AND path NOT LIKE ?", HIDDEN)}
    songs = [song_json(row, lrcs) for row in rows]
    songs.sort(key=lambda s: (s["artist"].casefold(), s["album"].casefold(), s["disc"], s["track"], s["title"].casefold()))
    return songs


def version(nas):
    row = nas.db.one("SELECT COUNT(*) AS n, MAX(at) AS at FROM music")
    lrc = nas.db.value("SELECT COUNT(*) FROM files WHERE dir=0 AND path LIKE '%.lrc'") or 0
    folders = ",".join(sorted(nas.settings.get("music_folders") or ["/Songs"]))
    return f"{row['n']}-{row['at'] or 0:.3f}-{lrc}-{hashlib.sha1(folders.encode()).hexdigest()[:6]}"


def in_order(songs):
    return sorted(songs, key=lambda s: (s["disc"], s["track"], s["title"].casefold()))


def albums_of(songs):
    groups = {}
    for song in songs:
        groups.setdefault(song["albumId"], []).append(song)
    out = []
    for ident, members in groups.items():
        members = in_order(members)
        first = members[0]
        artists = {s["artist"] for s in members if s["artist"]}
        artist = first["albumartist"] or (next(iter(artists)) if len(artists) == 1 else ("Various artists" if artists else ""))
        cover = next((s["path"] for s in members if s["cover"]), first["path"])
        out.append({"id": ident, "title": first["album"], "artist": artist, "year": max(s["year"] for s in members),
                    "count": len(members), "duration": round(sum(s["duration"] for s in members), 2), "cover": cover,
                    "songs": [s["path"] for s in members]})
    out.sort(key=lambda a: (a["artist"].casefold(), a["year"], a["title"].casefold()))
    return out


def artist_of(song):
    return song["albumartist"] or song["artist"]


def artists_of(songs, albums=None):
    albums = albums if albums is not None else albums_of(songs)
    by_id = {album["id"]: album for album in albums}
    groups = {}
    for song in songs:
        name = artist_of(song)
        if not name:
            continue
        entry = groups.setdefault(name.casefold(), {"name": name, "songs": 0, "albums": set(), "cover": ""})
        entry["songs"] += 1
        entry["albums"].add(song["albumId"])
    out = []
    for entry in groups.values():
        ids = sorted(entry["albums"])
        cover = next((by_id[i]["cover"] for i in ids if i in by_id), "")
        out.append({"name": entry["name"], "songs": entry["songs"], "albums": len(ids), "albumIds": ids, "cover": cover})
    out.sort(key=lambda a: a["name"].casefold())
    return out


def search_in(songs, q, limit=50):
    words = plain(q).split()
    if not words:
        return {"songs": [], "albums": [], "artists": []}

    def hit(*texts):
        hay = " ".join(plain(text) for text in texts)
        return all(word in hay for word in words)
    found = [s for s in songs if hit(s["title"], s["artist"], s["albumartist"], s["album"])]
    albums = [a for a in albums_of(songs) if hit(a["title"], a["artist"])]
    artists = [a for a in artists_of(songs) if hit(a["name"])]
    return {"songs": found[:limit], "albums": albums[:limit], "artists": artists[:limit]}


def library_match(nas, title, artist):
    """The library's song of a recognized one: the same title (tidied) and an artist one of them contains."""
    if not title:
        return None
    want_title, want_artist = plain(title), plain(artist)
    words = [word for word in want_title.split() if len(word) >= 3][:2] or want_title.split()[:1]
    sql = "SELECT * FROM music WHERE path NOT LIKE ?" + "".join(" AND title LIKE ?" for _ in words)
    rows = nas.db.all(sql, HIDDEN, *[f"%{word}%" for word in words])
    for row in rows:
        if plain(row["title"]) != want_title and plain(re.sub(r"\s*[\(\[].*?[\)\]]", "", row["title"] or "")) != want_title:
            continue
        theirs = plain(row["artist"] or row["albumartist"])
        if want_artist and theirs and not (want_artist in theirs or theirs in want_artist):
            continue
        return song_json(row, set())
    return None


# ── handlers ──────────────────────────────────────────────────────────────
async def songs_handler(request):
    nas = nas_of(request)
    need(request, "files")
    q = request.query
    current = await asyncio.to_thread(version, nas)
    if q.get("v") and q["v"] == current:
        return ok({"same": True, "version": current})
    songs = await asyncio.to_thread(all_songs, nas, q.get("scope") != "other")
    if q.get("album"):
        songs = in_order([s for s in songs if s["albumId"] == q["album"]])
    if q.get("artist"):
        name = q["artist"].casefold()
        songs = [s for s in songs if artist_of(s).casefold() == name]
    if q.get("q"):
        songs = search_in(songs, q["q"], 500)["songs"]
    pending = nas.db.value("SELECT COUNT(*) FROM files f LEFT JOIN music m ON m.path=f.path WHERE f.kind='audio' "
                           "AND f.dir=0 AND f.path NOT LIKE ? AND m.path IS NULL", HIDDEN) or 0
    return ok({"songs": songs, "version": current, "pending": pending})


async def albums_handler(request):
    nas = nas_of(request)
    need(request, "files")
    songs = await asyncio.to_thread(all_songs, nas)
    return ok({"albums": albums_of(songs)})


async def artists_handler(request):
    nas = nas_of(request)
    need(request, "files")
    songs = await asyncio.to_thread(all_songs, nas)
    return ok({"artists": artists_of(songs)})


async def search_handler(request):
    nas = nas_of(request)
    need(request, "files")
    songs = await asyncio.to_thread(all_songs, nas)
    return ok(search_in(songs, request.query.get("q", ""), min(200, int(request.query.get("limit", "50")))))


def folder_picture(nas, path):
    """A picture beside the song: cover.jpg, folder.png, … before any other."""
    rows = nas.db.all("SELECT path, name FROM files WHERE parent=? AND kind='image' AND dir=0 ORDER BY name",
                      folder_of(path))
    named = [row for row in rows if os.path.splitext(row["name"])[0].casefold() in COVER_NAMES]
    named.sort(key=lambda row: COVER_NAMES.index(os.path.splitext(row["name"])[0].casefold()))
    picked = (named or rows)[:1]
    return picked[0]["path"] if picked else None


def picture(response_file):
    response = web.FileResponse(response_file)
    response.content_type = "image/webp"
    response.headers["Cache-Control"] = "private, max-age=86400"
    return response


async def cover_handler(request):
    nas = nas_of(request)
    need(request, "files")
    path = clean(request.query["path"])
    size = 1024 if request.query.get("size") == "1024" else 256
    row = nas.db.one("SELECT cover FROM music WHERE path=?", path)
    candidates = []
    if row is None or row["cover"]:
        candidates.append(path)
    beside = await asyncio.to_thread(folder_picture, nas, path)
    if beside:
        candidates.append(beside)
    for candidate in candidates:
        try:
            st = os.stat(nas.store.real(candidate))
        except OSError:
            continue
        file = nas.store.thumb_file(st, size)
        if file.exists():
            return picture(file)
        if file.with_name(nas.store.thumb_key(st) + "-none").exists():
            continue
        if nas.tasks:
            nas.tasks.want_thumb(candidate)
        return body_error("No cover yet – it is being made", 404, "queued")
    # 410, not 404: nothing is being made, a client need not ask again
    return body_error("This song has no cover", 410, "none")


def wave_of(real, points=WAVE_POINTS):
    """music.py's wave_of: the loudness of each bit, between its mean and its peak."""
    import numpy as np
    try:
        raw = subprocess.run(["ffmpeg", "-v", "quiet", "-i", real, "-vn", "-ac", "1", "-ar", "4000", "-f", "s16le", "-"],
                             capture_output=True, timeout=120).stdout
    except (OSError, subprocess.SubprocessError):
        return []
    samples = np.frombuffer(raw[:len(raw) // 2 * 2], dtype=np.int16).astype(np.float32)
    if samples.size < points:
        return []
    usable = samples.size // points * points
    buckets = np.abs(samples[:usable]).reshape(points, -1)
    level = np.sqrt((buckets ** 2).mean(axis=1)) * 0.65 + np.percentile(buckets, 98, axis=1) * 0.35
    top = float(np.percentile(level, 99)) or 1.0
    return [round(float(v), 3) for v in np.clip(level / top, 0, 1) ** 0.8]


async def wave_handler(request):
    nas = nas_of(request)
    need(request, "files")
    path = clean(request.query["path"])
    real = nas.store.real(path)
    st = os.stat(real)
    key = nas.store.thumb_key(st)
    file = nas.store.thumb_dir / key[:2] / f"{key}-wave.json"
    if file.exists():
        return ok({"points": json.loads(file.read_text())})
    async with _wave_lock:          # one at a time: the Pi decodes it
        if not file.exists():
            points = await asyncio.to_thread(wave_of, real)
            if not points:
                return ok({"points": []})
            file.parent.mkdir(parents=True, exist_ok=True)
            temp = file.with_suffix(".tmp")
            temp.write_text(json.dumps(points))
            os.replace(temp, file)
    return ok({"points": json.loads(file.read_text())})


def scripts(name):
    from .tasks import files
    return files(name)


def lrc_beside(nas, path):
    stem = os.path.splitext(path)[0]
    for candidate in (stem + ".lrc", stem + ".LRC"):
        try:
            with open(nas.store.real(candidate), encoding="utf-8", errors="replace") as handle:
                text = handle.read()
        except OSError:
            continue
        if text.strip():
            return text
    return None


def find_lyrics(nas, path, refresh=False):
    lyrics = scripts("lyrics")
    text = lrc_beside(nas, path)
    if text is not None:
        lines = lyrics.timed(text)
        if any(line["text"] for line in lines):
            return {"state": "found", "synced": True, "lines": lines, "source": "lrc"}
        return {"state": "found", "synced": False, "lines": lyrics.untimed(text), "source": "lrc"}
    kept = nas.db.one("SELECT data, at FROM results WHERE path=? AND type='lyrics'", path)
    if kept and not refresh:
        data = json.loads(kept["data"])
        if data.get("state") == "found" or time.time() - kept["at"] < LYRICS_MISS_DAYS * 86400:
            return data
    row = nas.db.one("SELECT * FROM music WHERE path=?", path) or {}
    title = row.get("title") or title_of_name(path)
    artist = row.get("artist") or row.get("albumartist") or ""
    try:
        record = lyrics.find(title, artist, row.get("album") or "", float(row.get("duration") or 0))
    except Exception as error:  # noqa: BLE001 – LRCLIB away: no answer kept
        return {"state": "error", "error": str(getattr(error, "reason", error))[:200]}
    data = dict(lyrics.answer(record), source="lrclib")
    nas.db.run("INSERT OR REPLACE INTO results(path, type, data, at) VALUES (?, 'lyrics', ?, ?)", path, json.dumps(data),
               time.time())
    return data


def lyrics_by_name(title, artist, duration=0.0):
    """A song that is not in the library (one recognized): LRCLIB alone, not kept."""
    lyrics = scripts("lyrics")
    try:
        return dict(lyrics.answer(lyrics.find(title, artist, "", duration)), source="lrclib")
    except Exception as error:  # noqa: BLE001
        return {"state": "error", "error": str(getattr(error, "reason", error))[:200]}


async def lyrics_handler(request):
    nas = nas_of(request)
    need(request, "files")
    q = request.query
    if not q.get("path"):
        if not q.get("title"):
            raise ValueError("Give a path, or a title and an artist")
        return ok(await asyncio.to_thread(lyrics_by_name, q["title"], q.get("artist", ""), float(q.get("duration") or 0)))
    path = clean(q["path"])
    nas.store.real(path)
    refresh = q.get("refresh") in ("1", "true")
    return ok(await asyncio.to_thread(find_lyrics, nas, path, refresh))


def decode_clip(data, rate):
    """16 kHz mono int16 samples of what the phone recorded: raw PCM at `rate`, or anything ffmpeg reads."""
    import numpy as np
    if rate == 16000:
        return np.frombuffer(data[:len(data) // 2 * 2], dtype=np.int16)
    source = ["-f", "s16le", "-ac", "1", "-ar", str(rate)] if rate else []
    out = subprocess.run(["ffmpeg", "-v", "quiet", *source, "-i", "pipe:0", "-f", "s16le", "-ac", "1", "-ar", "16000", "-"],
                         input=data, capture_output=True, timeout=60).stdout
    return np.frombuffer(out[:len(out) // 2 * 2], dtype=np.int16)


def recognize(nas, data, rate):
    detect = scripts("song_detect")
    samples = decode_clip(data, rate)
    if detect.silent(samples):
        return {"state": "none", "silent": True}
    try:
        found = detect.identify(samples)
    except Exception as error:  # noqa: BLE001 – Shazam not reachable
        return {"state": "error", "error": str(getattr(error, "reason", error))[:200]}
    if not found:
        return {"state": "none", "silent": False}
    return dict(found, state="found", library=library_match(nas, found.get("title"), found.get("artist")))


async def recognize_handler(request):
    nas = nas_of(request)
    need(request, "files")
    data = await request.read()
    if not data or len(data) > 8 * 1024 * 1024:
        raise ValueError("Send a clip of up to 8 MB")
    rate = int(request.query.get("pcm") or 0)
    return ok(await asyncio.to_thread(recognize, nas, data, rate))


async def status_handler(request):
    nas = nas_of(request)
    need(request, "files")
    pending = nas.db.value("SELECT COUNT(*) FROM files f LEFT JOIN music m ON m.path=f.path WHERE f.kind='audio' "
                           "AND f.dir=0 AND f.path NOT LIKE ? AND (m.path IS NULL OR m.mtime IS NOT f.mtime)", HIDDEN) or 0
    return ok({"songs": nas.db.value("SELECT COUNT(*) FROM music WHERE path NOT LIKE ?", HIDDEN) or 0,
               "pending": pending, "version": version(nas)})


def routes(app):
    r = app.router
    r.add_get("/api/music/songs", songs_handler)
    r.add_get("/api/music/albums", albums_handler)
    r.add_get("/api/music/artists", artists_handler)
    r.add_get("/api/music/search", search_handler)
    r.add_get("/api/music/cover", cover_handler)
    r.add_get("/api/music/wave", wave_handler)
    r.add_get("/api/music/lyrics", lyrics_handler)
    r.add_post("/api/music/recognize", recognize_handler)
    r.add_get("/api/music/status", status_handler)
