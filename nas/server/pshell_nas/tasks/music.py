"""A song's tags for the music library (music.py): title, artists, album,
track and disc, year, genre, length and whether it carries a cover – read
with ffprobe, which the Pi has and which reads the PC's inputs as URLs.
Untagged files still get a row: their name is the title, the folder the
album (music.py), so they are not asked for again and again."""
import re

from .media import probe

ALBUMARTIST = ("album_artist", "albumartist", "album artist", "album_artist_sort")


def number(value):
    """3 of "3/12", 2024 of "2024-05-01"; 0 when there is none."""
    found = re.match(r"\s*(\d+)", str(value or ""))
    return int(found.group(1)) if found else 0


def tags_of(info):
    """ffprobe's tags of the file and its audio stream, keys in lower case."""
    tags = {}
    for stream in info.get("streams") or []:
        if stream.get("codec_type") == "audio":
            for key, value in (stream.get("tags") or {}).items():
                tags.setdefault(key.lower(), value)
    for key, value in (info.get("format", {}).get("tags") or {}).items():
        tags[key.lower()] = value
    return tags


def has_cover(info):
    return any(stream.get("codec_type") == "video" and (stream.get("disposition", {}).get("attached_pic")
                                                         or stream.get("codec_name") in ("mjpeg", "png"))
               for stream in info.get("streams") or [])


def song_of(info):
    tags = tags_of(info)
    try:
        duration = round(float(info.get("format", {}).get("duration") or 0), 2)
    except (TypeError, ValueError):
        duration = 0.0
    year = number(tags.get("date") or tags.get("year") or tags.get("originaldate"))
    return {
        "title": str(tags.get("title") or "").strip(),
        "artist": str(tags.get("artist") or "").strip(),
        "albumartist": next((str(tags[key]).strip() for key in ALBUMARTIST if tags.get(key)), ""),
        "album": str(tags.get("album") or "").strip(),
        "track": number(tags.get("track") or tags.get("tracknumber")),
        "disc": number(tags.get("disc") or tags.get("discnumber")),
        "year": year if 1000 <= year <= 3000 else 0,
        "genre": str(tags.get("genre") or "").strip(),
        "duration": duration,
        "cover": 1 if has_cover(info) else 0,
    }


def run(ctx, inputs, options):
    found = {}
    for number_, item in enumerate(inputs):
        ctx.check()
        try:
            song = song_of(probe(ctx, item))
        except Exception as error:  # noqa: BLE001 – unreadable: a row all the same, not asked again
            if type(error).__name__ == "Cancelled":
                raise
            song = song_of({})
        song["mtime"] = item.get("mtime")
        song["size"] = item.get("size")
        found[item["path"]] = song
        ctx.progress((number_ + 1) / len(inputs))
    return {"music": found}
