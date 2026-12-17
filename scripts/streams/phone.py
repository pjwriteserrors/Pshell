"""The Streams app on the phone (docs/streams-app.md).

What the app needs while every PC is off goes to pcore as records of the sync
collection `streams` (user scope). This daemon writes them to
`<state>/streams/phone.json`; scripts/sync (adapters.py `Streams`) sends what
changed and hands what came from the phone back through the op `phoneApply`.

- `export(d)` → {record id: fields}, made from what the shell sees too
- `apply(d, records)` → the ids taken in: progress (`w:<video>`) and the
  phone's decisions (`do:<id>`, applied once and then deleted by the adapter)
- `phone_streams(info)` (pure): what a phone's own player plays

Record ids and fields are listed in docs/streams-app.md. Nothing here needs
a model, the analysis or the local player: those stay on the PC.
"""
import json
import os
import re
import time

import net

ID = re.compile(r"^[A-Za-z0-9_.:-]{1,80}$")
CHUNK = 150                   # episodes or feed entries in one record (≤ 64 KB)
FEED = 180                    # the newest videos of all channels
PROGRESS = 3000               # progress records, most recent first
MARKS_PER_SERIES = 3          # episodes ahead whose marks go along
SILENCES = 200
EVERY = 60                    # an export at most this often while things change
SOON = 3                      # after something came from the phone
OPS = ("follow", "dismiss", "teach", "mark", "source", "series", "add", "unfollow", "settings")
PHONE_SETTINGS = ("sponsorBlock", "autoNext", "trimSilence")


def ok_id(value):
    return bool(ID.match(str(value or "")))


def raw_thumb(video_id, url):
    """"" where the phone can make it from the id (YouTube's own pictures)."""
    url = str(url or "")
    if url.startswith("http") and f"/vi/{video_id}/" in url and "ytimg.com" in url:
        return ""
    return url if url.startswith("http") else ""


def web_picture(value):
    """A picture the phone can load itself: an address, never a file here."""
    value = str(value or "")
    return value if value.startswith(("http://", "https://")) else ""


def compact_rule(rule):
    rule = rule if isinstance(rule, dict) else {}
    keep = {key: rule[key] for key in ("title", "desc", "not", "tags", "noShorts", "minMinutes", "maxMinutes", "match") if key in rule}
    return keep


def chunks(items, size=CHUNK):
    return [items[start:start + size] for start in range(0, len(items), size)] or [[]]


def avatar_of(d, source):
    """The channel's picture as an address: the shell keeps only a file, so the
    address is asked once (YouTube's channel page, Twitch's) and kept."""
    known = d.store.get_meta(f"avatar-url:{source['id']}", None)
    if isinstance(known, dict):
        return known.get("url", "") if known.get("url") or time.time() - known.get("at", 0) < 86400 else None
    return web_picture(source["avatar"]) or None


def find_avatars(d, limit=3):
    """A few missing channel pictures per export (one request each)."""
    asked = 0
    for source in d.store.all("SELECT * FROM source WHERE hidden = 0"):
        if asked >= limit:
            return
        if avatar_of(d, source) is not None:
            continue
        asked += 1
        url = ""
        try:
            if source["kind"] == "youtube":
                url = net.channel_avatar(source["ref"]) or ""
            elif source["kind"] == "twitch":
                url = net.twitch_page(source["ref"])[1] or ""
        except Exception:  # noqa: BLE001 – a missing picture is no reason to stop
            url = ""
        d.store.set_meta(f"avatar-url:{source['id']}", {"url": web_picture(url), "at": time.time()})


# ── what goes to the phone ─────────────────────────────────────────────────
def export(d):
    out = {}
    now = time.time()
    sources = d.store.all("SELECT * FROM source")
    names = {row["id"]: row["name"] for row in sources}
    avatars = {row["id"]: avatar_of(d, row) or "" for row in sources}
    out["pc"] = {"at": round(now), "sponsorBlock": bool(d.settings.get("sponsorBlock", True)), "autoNext": bool(d.settings.get("autoNext", True)),
                 "trimSilence": bool(d.settings.get("trimSilence", False))}
    for row in sources:
        if row["hidden"] or not ok_id("ch:" + row["id"]):
            continue
        out["ch:" + row["id"]] = {
            "name": row["name"], "kind": row["kind"], "ref": row["ref"], "url": row["url"], "avatar": avatars[row["id"]], "favorite": bool(row["favorite"]),
            "notify": row["notify"], "group": row["grp"], "live": row["id"] in d.live, "colors": d_loads(row["colors"], None),
        }
    marks_for = []
    for row in d.store.all("SELECT * FROM series ORDER BY created"):
        if not ok_id(f"ep:{row['id']}:0"):
            continue
        view = d.series_view(row)
        episodes, guess = d.episodes(row)
        thumbs = {item["id"]: item["thumb"] for item in d.store.all("SELECT v.id, v.thumb FROM member m JOIN video v ON v.id = m.video WHERE m.series = ? AND m.state = 'sure'", row["id"])}
        items = [{"i": e["id"], "n": e["n"], "e": e["number"], "t": e["title"], "d": round(e["duration"] or 0), "p": round(e["published"] or 0), "th": raw_thumb(e["id"], thumbs.get(e["id"])),
                  "nw": 1 if e["new"] else 0, "g": 1 if e["guessed"] else 0} for e in episodes]
        parts = chunks(items)
        out["se:" + row["id"]] = {
            "name": row["name"], "sources": view["sources"], "channels": view["sourceNames"], "avatar": next((avatars.get(one, "") for one in view["sources"] if avatars.get(one)), ""),
            "status": row["status"], "total": view["total"], "watched": view["watched"], "left": view["left"], "next": (view["next"] or {}).get("id", ""), "fresh": view["fresh"],
            "maybe": view["maybe"], "rule": compact_rule(view["rule"]), "notify": row["notify"], "orderMode": row["order_mode"], "created": round(row["created"]),
            "lastWatched": round(view["lastWatched"] or 0), "colors": view["colors"], "remaining": round(view["remaining"]), "guess": round(guess or 0), "parts": len(parts), "playlist": bool(row["playlist"]),
        }
        for index, part in enumerate(parts):
            out[f"ep:{row['id']}:{index}"] = {"items": part}
        left = [e["id"] for e in episodes if not e["watched"]]
        marks_for += left[:MARKS_PER_SERIES]
    live = d.live_view()["streams"]
    out["live"] = {"items": [{"source": item["source"], "name": item["name"], "title": item.get("title", ""), "category": item.get("category", ""), "viewers": item.get("viewers", 0),
                              "started": round(item.get("started") or 0), "url": item.get("url", ""), "avatar": avatars.get(item["source"], ""), "kind": item.get("kind", ""),
                              "picture": web_picture(item.get("pictureUrl") or item.get("picture")), "favorite": bool(item.get("favorite")), "platform": item.get("platform", "")} for item in live]}
    plan = d.plan()
    moment = time.localtime(now)
    monday = time.mktime((moment.tm_year, moment.tm_mon, moment.tm_mday - moment.tm_wday, 0, 0, 0, 0, 0, -1))
    out["plan"] = {"monday": round(monday), "items": [{"source": item["source"], "name": item["name"], "starts": round(item["starts"]), "ends": round(item.get("ends") or 0), "title": item.get("title", ""),
                                                       "category": item.get("category", ""), "sure": bool(item.get("sure")), "past": bool(item.get("past")), "live": bool(item.get("live")),
                                                       "missed": bool(item.get("missed")), "avatar": avatars.get(item["source"], "")} for item in plan]}
    tonight = d.tonight({"minutes": d.store.get_meta("phone-tonight-minutes", 120) or 120})
    out["tonight"] = {"minutes": tonight["minutes"], "items": [{"id": item["id"], "series": item["series"], "seriesName": item["seriesName"], "title": item["title"], "n": item["n"],
                                                               "seconds": round(item["seconds"]), "recap": recap_seconds(d, item["series"], item["id"])} for item in tonight["items"]]}
    marks_for += [item["id"] for item in tonight["items"]]
    out["explore"] = {"items": [{"key": item["key"], "name": item["name"], "sourceName": item["sourceName"], "sources": item["sources"], "count": item["count"], "seconds": round(item["seconds"]),
                                 "newest": round(item["newest"] or 0), "why": list(item["why"])[:4], "kind": item["kind"], "playlist": bool(item["playlist"]), "numbered": bool(item["numbered"]),
                                 "detected": bool(item.get("detected")), "videos": [picture["id"] for picture in item["pictures"][:3]], "latest": item["latest"]} for item in d.discovered[:40]]}
    try:
        meets = d.explore_extras({}).get("meets", [])
    except Exception:  # noqa: BLE001 – Explore's extras are a nicety
        meets = []
    out["together"] = {"items": [{"id": item["id"], "title": item["title"], "duration": round(item["duration"] or 0), "published": round(item["published"] or 0), "with": item["with"],
                                  "watched": bool(item["watched"])} for item in meets[:16]]}
    out["maybe"] = {"items": [maybe_item(d, item) for item in d.inbox()[:60]]}
    feed = d.feed({"limit": FEED})["videos"]
    entries = [{"i": v["id"], "t": v["title"], "s": v["source"], "d": round(v["duration"] or 0), "p": round(v["published"] or 0), "th": raw_thumb(v["id"], (d.store.one("SELECT thumb FROM video WHERE id = ?", v["id"]) or {}).get("thumb")),
                "k": v["kind"], "wl": 1 if was_live(d, v) else 0} for v in feed]
    for index, part in enumerate(chunks(entries, 60)[:3]):
        out[f"feed:{index}"] = {"items": part}
    for row in d.store.all("SELECT * FROM watch WHERE position > 0 OR watched = 1 ORDER BY updated DESC LIMIT ?", PROGRESS):
        if ok_id("w:" + row["video"]):
            out["w:" + row["video"]] = progress_fields(row)
    for video_id in dict.fromkeys(marks_for):
        marks = d.marks_of(video_id)
        if not marks or not ok_id("mk:" + video_id):
            continue
        fields = {key: marks[key] for key in ("intro", "outro") if marks.get(key)}
        if marks.get("silences"):
            fields["silences"] = marks["silences"][:SILENCES]
        if fields:
            out["mk:" + video_id] = fields
    return out


def was_live(d, video):
    """A video that is what was streamed: it started when the channel went live."""
    return bool(video["published"] and d.store.one("SELECT 1 AS x FROM live_log WHERE source = ? AND ABS(started - ?) < 3 * 3600", video["source"], video["published"]))


def d_loads(text, default):
    try:
        return json.loads(text) if text else default
    except ValueError:
        return default


def progress_fields(row):
    return {"pos": round(float(row["position"] or 0), 1), "dur": round(float(row["duration"] or 0), 1), "watched": bool(row["watched"]), "at": round(float(row["updated"] or 0), 3)}


def recap_seconds(d, series_id, video_id):
    """How long the recap before this episode runs, 0 without one."""
    series = d.store.one("SELECT * FROM series WHERE id = ?", series_id)
    if not series:
        return 0
    episodes, _ = d.episodes(series)
    index = next((i for i, episode in enumerate(episodes) if episode["id"] == video_id), -1)
    if index <= 0:
        return 0
    found = d.recap_for(episodes[index - 1]["id"])
    if not found:
        return 0
    row = d.store.one("SELECT seconds FROM recap_clip WHERE video = ?", found)
    return round(row["seconds"]) if row else 0


def maybe_item(d, item):
    """A "maybe" with the words that made it one, around where they stand."""
    video = d.store.one("SELECT title, description FROM video WHERE id = ?", item["video"]) or {}
    series = d.store.one("SELECT rule FROM series WHERE id = ?", item["series"]) or {}
    words = [word for key in ("title", "desc") for word in (d_loads(series.get("rule"), {}) or {}).get(key, []) if word]
    return {"series": item["series"], "seriesName": item["seriesName"], "video": item["video"], "title": item["title"], "published": round(item["published"] or 0),
            "duration": round(item["duration"] or 0), "why": item["why"], "hit": hit_of(video.get("description") or "", words)}


def hit_of(text, words, around=60):
    """`…before <mark>word</mark> after…` as {before, word, after}; {} when none stands there."""
    lowered = text.lower()
    for word in words:
        at = lowered.find(word.lower())
        if at >= 0:
            start = max(0, at - around)
            end = min(len(text), at + len(word) + around)
            return {"before": ("…" if start else "") + " ".join(text[start:at].split()), "word": text[at:at + len(word)],
                    "after": " ".join(text[at + len(word):end].split()) + ("…" if end < len(text) else "")}
    return {}


def wanted(runtime):
    """Whether the sync daemon keeps the collection `streams` (its status file):
    without it nobody reads the export."""
    try:
        with open(os.path.join(runtime, "sync.json"), encoding="utf-8") as handle:
            return "streams" in (json.load(handle).get("collections") or {})
    except (OSError, ValueError, AttributeError):
        return False


def write(d, path):
    """The export as a file, replaced whole (the sync daemon watches it)."""
    find_avatars(d)
    data = export(d)
    text = json.dumps({"records": data}, sort_keys=True, separators=(",", ":"))
    try:
        with open(path, encoding="utf-8") as handle:
            if handle.read() == text:
                return False
    except OSError:
        pass
    temp = path + ".tmp"
    with open(temp, "w", encoding="utf-8") as handle:
        handle.write(text)
    os.replace(temp, path)
    return True


# ── what comes from the phone ──────────────────────────────────────────────
def apply(d, records):
    """{id: fields} from the phone → the ids taken in. Progress goes in when it
    is newer than what is known here; a decision runs once."""
    done = []
    for rid, fields in (records or {}).items():
        if not isinstance(fields, dict):
            continue
        try:
            if rid.startswith("w:"):
                take_progress(d, rid[2:], fields)
            elif rid.startswith("do:"):
                decide(d, fields)
            else:
                continue
        except net.Failure as error:
            print("phone:", rid, error, flush=True)
        except (KeyError, TypeError, ValueError) as error:
            print("phone:", rid, repr(error), flush=True)
        done.append(rid)
    if done:
        d.changed()
    return done


def take_progress(d, video_id, fields):
    at = float(fields.get("at") or 0)
    known = d.store.one("SELECT * FROM watch WHERE video = ?", video_id)
    if known and known["updated"] >= at:
        return False
    video = d.store.one("SELECT duration FROM video WHERE id = ?", video_id)
    if not video:
        return False
    position = max(0.0, float(fields.get("pos") or 0))
    duration = float(fields.get("dur") or 0) or float(video["duration"] or 0)
    watched = bool(fields.get("watched")) or (duration > 0 and position / duration >= 0.9)
    if known and not known["watched"]:
        passed = position - known["position"]
        if 0 < passed < 4 * 3600:
            day = time.strftime("%Y-%m-%d", time.localtime(at))
            d.store.run("INSERT INTO watch_day (video, day, seconds) VALUES (?, ?, ?) ON CONFLICT(video, day) DO UPDATE SET seconds = seconds + excluded.seconds", video_id, day, passed)
    d.store.run("INSERT INTO watch (video, position, duration, watched, updated) VALUES (?,?,?,?,?) ON CONFLICT(video) DO UPDATE SET position = excluded.position, duration = excluded.duration, watched = excluded.watched, updated = excluded.updated",
                video_id, position, duration, int(watched), at)
    if not video["duration"] and duration:
        d.store.run("UPDATE video SET duration = ? WHERE id = ?", duration, video_id)
    if watched and not (known and known["watched"]):
        d.after_watched(video_id)
    return True


def decide(d, fields):
    op = str(fields.get("op") or "")
    args = fields.get("args") if isinstance(fields.get("args"), dict) else {}
    if op not in OPS:
        raise ValueError(f"not an op of the phone: {op}")
    if op == "follow":
        return d.follow_discovery({"key": args["key"]})
    if op == "dismiss":
        return d.handle(None, {"op": "dismissSuggestion", "key": str(args["key"])})
    if op == "teach":
        answer = args.get("answer")
        if answer not in ("yes", "no", ""):
            raise ValueError("answer is yes, no or nothing")
        return d.teach({"series": str(args["series"]), "video": str(args["video"]), "answer": answer})
    if op == "mark":
        mark = {"video": str(args["video"]), "watched": bool(args.get("watched", True))}
        if args.get("upTo"):
            mark["upTo"] = str(args["upTo"])
        return d.mark(mark)
    if op == "source":
        change = {"id": str(args["id"])}
        if args.get("notify") in ("all", "live", "silent"):
            change["notify"] = args["notify"]
        if "favorite" in args:
            change["favorite"] = bool(args["favorite"])
        return d.update_source(change)
    if op == "series":
        change = {"id": str(args["id"])}
        if args.get("notify") in ("all", "silent"):
            change["notify"] = args["notify"]
        if isinstance(args.get("rule"), dict):
            known = d_loads((d.store.one("SELECT rule FROM series WHERE id = ?", change["id"]) or {}).get("rule"), {})
            change["rule"] = {**known, **compact_rule(args["rule"])}
        if args.get("pauseDays") is not None:
            change["pauseDays"] = int(args["pauseDays"])
        if args.get("resume"):
            change["resume"] = True
        return d.update_series(change)
    if op == "add":
        return d.add_source({"input": str(args["input"])})
    if op == "unfollow":
        return d.unfollow_series({"id": str(args["id"])})
    if op == "settings":
        return d.set_settings({key: bool(args[key]) for key in PHONE_SETTINGS if key in args})
    return None


# ── a phone's own player ───────────────────────────────────────────────────
def phone_streams(info, quality=1080):
    """yt-dlp's -J → {video, audio, hls, height, duration, title, live, expires}:
    a live stream as HLS with sound inside; a video as one picture file and
    the original sound beside it (ExoPlayer merges them), never a dub; else
    one file with both."""
    formats = info.get("formats") or []
    out = {"duration": info.get("duration") or 0, "title": info.get("title") or "", "live": bool(info.get("is_live")), "video": "", "audio": "", "hls": "", "height": 0}
    if out["live"] or not any(f.get("protocol") in ("https", "http") for f in formats):
        hls = [f for f in formats if str(f.get("protocol", "")).startswith("m3u8") and f.get("url") and f.get("vcodec") not in (None, "none")]
        fitting = [f for f in hls if (f.get("height") or 0) <= quality] or hls
        if fitting:
            best = max(fitting, key=lambda f: ((f.get("height") or 0), f.get("tbr") or 0))
            out.update(hls=best["url"], height=best.get("height") or 0)
            out["expires"] = expires_of(best["url"])
            return out
    pictures = [f for f in formats if f.get("protocol") in ("https", "http") and f.get("url") and f.get("vcodec") not in (None, "none") and f.get("acodec") in (None, "none")
                and (f.get("height") or 0) <= quality and f.get("dynamic_range") in (None, "SDR")]
    pictures.sort(key=lambda f: (f.get("height") or 0, str(f.get("vcodec")).startswith("avc"), f.get("tbr") or 0), reverse=True)
    sounds = net.original_audio([f for f in formats if f.get("protocol") in ("https", "http") and f.get("url") and f.get("vcodec") in (None, "none") and f.get("acodec") not in (None, "none")
                                 and str(f.get("acodec")).startswith("mp4a")], info.get("language"))
    if pictures and sounds:
        out.update(video=pictures[0]["url"], audio=sounds[0]["url"], height=pictures[0].get("height") or 0)
        out["expires"] = expires_of(pictures[0]["url"])
        return out
    many = len({f.get("language") for f in formats if f.get("language")}) > 1
    whole = [f for f in formats if f.get("url") and f.get("vcodec") not in (None, "none") and f.get("acodec") not in (None, "none") and (f.get("height") or 0) <= quality
             and not (many and "dubbed" in str(f.get("format_note")).lower())]
    if whole:
        best = max(whole, key=lambda f: f.get("height") or 0)
        key = "hls" if str(best.get("protocol", "")).startswith("m3u8") else "video"
        out.update({key: best["url"], "height": best.get("height") or 0})
        out["expires"] = expires_of(best["url"])
        return out
    raise net.Failure("No stream a phone can play")


def expires_of(url):
    found = re.search(r"expire[=/](\d+)", url or "")
    return int(found.group(1)) if found else int(time.time() + 3 * 3600)

