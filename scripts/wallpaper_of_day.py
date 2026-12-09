#!/usr/bin/env python3

"""The pictures of the day of Bing, NASA (APOD), Wikimedia Commons,
Wallhaven, MoeWalls and MotionBGs.

Every source's picture is kept in ~/.local/state/quickshell-theme/daily with
its preview and its wallust colours, so the theme picker shows them at once:

  --fetch-all        fetch what is new from every source, one JSON line each
  --list             what is kept, without asking anyone
  --provider NAME    make NAME's picture the "Wallpaper of the day" theme
                     (--cached: the one that is kept, without asking)
  --upscale NAME     make NAME's kept picture as big as the largest screen
                     with Real-ESRGAN on the Radeon ("progress <0-1> <text>"
                     lines, then the entry); one that is big enough already is
                     shrunk first and redrawn sharper; --original NAME takes
                     it back

A picture smaller than the largest screen is "small" in the list. With the
plugin studio-wallpaper-upscale on, a new small one is made bigger as soon as
it is fetched.
"""

from __future__ import annotations

import argparse
import fcntl
import hashlib
import html
import json
import mimetypes
import os
import re
import shutil
import subprocess
import sys
import time
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ElementTree
from concurrent.futures import ThreadPoolExecutor, as_completed
from datetime import date, datetime, timedelta, timezone
from email.utils import parsedate_to_datetime
from pathlib import Path


USER_AGENT = "quickshell-wallpaper-of-the-day/1.0"
SELECTION_VERSION = 9
PROVIDERS = ("bing", "apod", "commons", "wallhaven", "moewalls", "motionbgs")
# Providers whose pick can change during the day and is rechecked on every run.
CHANGING_PROVIDERS = ("bing", "apod", "commons")
APOD_FEED = "https://science.nasa.gov/feed/apod-basic/"
APOD_NS = "{https://science.nasa.gov/apod/}"
COMMONS_FEED = "https://api.wikimedia.org/feed/v1/wikipedia/en/featured/"
COMMONS_API = "https://commons.wikimedia.org/w/api.php"
# Commons' pictures are often far bigger than any screen; its thumbnail of
# this width is asked for instead (a smaller one is taken as it is)
COMMONS_WIDTH = 3840
IMAGE_SUFFIXES = {".jpg", ".jpeg", ".png", ".webp"}
BING_MARKETS = ("de-DE", "en-GB", "en-US", "en-CA", "en-IN", "fr-FR", "ja-JP", "zh-CN")
WALLHAVEN_PREFERENCES = ("fantasy landscape", "landscape", "minimal", "minimalistic")
MOEWALLS_SFW_PREFERENCES = (
    "abstract",
    "architecture",
    "aurora",
    "beach",
    "city",
    "cloud",
    "forest",
    "galaxy",
    "landscape",
    "minimal",
    "minimalist",
    "mountain",
    "nature",
    "ocean",
    "planet",
    "rain",
    "river",
    "scenery",
    "sky",
    "snow",
    "space",
    "star",
    "sunrise",
    "sunset",
    "technology",
    "vehicle",
    "water",
    "waterfall",
    "weather",
    "winter",
)
MOEWALLS_BLOCKED_PREFERENCES = (
    "anime",
    "bikini",
    "cleavage",
    "comic",
    "category-games",
    "dc comics",
    "disney",
    "ecchi",
    "erotic",
    "lingerie",
    "manga",
    "marvel",
    "movie",
    "naked",
    "nude",
    "nsfw",
    "pixar",
    "sexy",
    "star wars",
    "superhero",
    "swimsuit",
    "video game",
)
MOTIONBGS = "https://motionbgs.com"
# its newest uploads are almost all anime and games, so the first page of
# each of these motif tags is read; it counts no views, so the newest 4K one
# not shown lately is the one of the day
MOTIONBGS_TAGS = (
    "nature", "landscape", "space", "rain", "sunset", "sunrise", "ocean",
    "beach", "forest", "mountain", "snow", "winter", "waterfall", "city",
    "night", "abstract", "minimalistic", "technology", "autumn-leaves",
)
# its tags (slugs) that mean a figure, a game or a franchise, beside the words
# MoeWalls is kept from
MOTIONBGS_BLOCKED_TAGS = {
    "anime", "anime-nature", "games", "girl", "boy", "tv", "cartoon",
    "superhero", "manga", "hentai", "waifu", "vtuber", "hololive", "celebrity",
}
HOME = Path.home()
SCRIPT_DIR = Path(__file__).resolve().parent
def library_dir():
    if os.environ.get("THEME_LIBRARY_DIR"):
        return Path(os.environ["THEME_LIBRARY_DIR"])
    result = subprocess.run([sys.executable, str(SCRIPT_DIR / "host.py"), "get", "wallpapers"], capture_output=True, text=True)
    return Path(result.stdout.strip() or HOME / "Pictures" / "Wallpapers")


THEME_LIBRARY_DIR = library_dir()
STATE_DIR = Path(os.environ.get("THEME_STATE_DIR", HOME / ".local" / "state" / "quickshell-theme"))
THEME_DIR = THEME_LIBRARY_DIR / "Wallpaper of the day"
METADATA_FILE = STATE_DIR / "wallpaper-of-day.json"
PROVIDER_FILE = STATE_DIR / "wallpaper-of-day-provider"
HISTORY_FILE = STATE_DIR / "wallpaper-of-day-history.json"
CACHE_DIR = STATE_DIR / "daily"
PREVIEW_DIR = Path(os.environ.get("THEME_PREVIEW_DIR", STATE_DIR / "previews"))
WALLUST_CONFIG_FILE = Path(os.environ.get("WALLUST_CONFIG_FILE", HOME / ".config" / "wallust" / "wallust.toml"))
# the picture viewer's Real-ESRGAN (scripts/viewer/viewer.py), shared
UPSCALE_DIR = Path(os.environ.get("XDG_DATA_HOME") or HOME / ".local" / "share") / "pshell" / "viewer-upscale"
UPSCALE_ZIP = "realesrgan-ncnn-vulkan-20220424-ubuntu.zip"
UPSCALE_URL = "https://github.com/xinntao/Real-ESRGAN/releases/download/v0.2.5.0/" + UPSCALE_ZIP
# the same file through the API, for when the download link answers 504
UPSCALE_ASSET = "https://api.github.com/repos/xinntao/Real-ESRGAN/releases/assets/63494485"
# UltraSharp (from Upscayl's models): realesrgan-x4plus takes faint stars
# for noise and wipes them away, UltraSharp keeps them and invents nothing
UPSCALE_MODEL = "ultrasharp-4x"
UPSCALE_MODELS = UPSCALE_DIR / "wallpaper-models"
UPSCALE_MODEL_URL = "https://raw.githubusercontent.com/upscayl/upscayl/6cfaf45b2aae2847cba4f2313b57ca20a0ddd79c/resources/models/"
UPSCALE_MODEL_SHA256 = {
    ".param": "0136ca83686809a8f17f7111f11b951e8db93610e24b7f4137c9ffe4dbc4a806",
    ".bin": "fb3e279d40d4cddb44db4e684d59e68d0aa39852c8cc14dc3f23ccc7e6eee9c1",
}
UPSCALE_MAX = 120_000_000
# smaller than the screen by less than this is left as it is
UPSCALE_SLACK = 1.05
# what the model is given is at most half the size the picture ends at, so
# its four times bigger result is brought down to it: blur goes, and a picture
# big enough already keeps its size
SHARPEN_SHRINK = 2


def request(url: str, *, timeout: int = 30) -> urllib.response.addinfourl:
    req = urllib.request.Request(
        url,
        headers={"User-Agent": USER_AGENT, "Accept": "application/json,text/html,*/*"},
    )
    return urllib.request.urlopen(req, timeout=timeout)


def get_json(url: str) -> object:
    with request(url) as response:
        return json.load(response)


def get_text(url: str) -> str:
    with request(url) as response:
        return response.read().decode("utf-8", "replace")


def bing_market_image(market: str) -> dict[str, object]:
    query = urllib.parse.urlencode({"format": "js", "idx": "0", "n": "1", "mkt": market})
    data = get_json(f"https://www.bing.com/HPImageArchive.aspx?{query}")
    images = data.get("images", []) if isinstance(data, dict) else []
    if not images or not isinstance(images[0], dict) or not images[0].get("urlbase"):
        raise RuntimeError(f"Bing returned no image for {market}")
    return {**images[0], "market": market}


def bing_details(market: str, name: str) -> dict[str, object]:
    """The texts Bing's homepage shows around its image; empty when unavailable."""
    query = urllib.parse.urlencode({"mkt": market})
    try:
        data = get_json(f"https://www.bing.com/hp/api/model?{query}")
    except Exception:
        return {}
    contents = data.get("MediaContents", []) if isinstance(data, dict) else []
    content = next(
        (item for item in contents if isinstance(item, dict) and item.get("Name") == name), None
    )
    if not content:
        return {}
    image = content.get("ImageContent") or {}

    def absolute(link: object) -> str:
        return urllib.parse.urljoin("https://www.bing.com/", str(link)) if link else ""

    fact = image.get("QuickFact") or {}
    map_link = image.get("MapLink") or {}
    return {
        "headline": str(image.get("Headline") or ""),
        "image_title": str(image.get("Title") or ""),
        "credit": str(image.get("Copyright") or ""),
        "description": str(image.get("Description") or ""),
        "quick_fact": str(fact.get("MainText") or ""),
        "map_url": absolute(map_link.get("Link") or map_link.get("Url")),
        "quiz_url": absolute(image.get("TriviaUrl")),
        "backstage_url": absolute(image.get("BackstageUrl")),
        "date_label": str(content.get("FullDateString") or ""),
        "market": market,
    }


def bing_candidate() -> dict[str, object]:
    # Every market has its own daily image and switches at its own midnight,
    # so the newest image of the day is the latest start across markets.
    with ThreadPoolExecutor(len(BING_MARKETS)) as pool:
        futures = [pool.submit(bing_market_image, market) for market in BING_MARKETS]
    images = []
    for future in futures:
        try:
            images.append(future.result())
        except Exception:
            continue
    if not images:
        raise RuntimeError("Bing returned no wallpaper")

    def name(image: dict[str, object]) -> str:
        return str(image["urlbase"]).split("OHR.", 1)[-1].split("_", 1)[0]

    newest = max(images, key=lambda image: str(image.get("fullstartdate") or ""))
    # The same image appears under every market; take the earliest listed
    # market so its download URL and title stay stable between runs.
    image = next(image for image in images if name(image) == name(newest))
    link = str(image.get("copyrightlink") or "")
    return {
        **bing_details(str(image["market"]), name(image)),
        "provider": "bing",
        "title": image.get("copyright") or "Bing image of the day",
        "source_url": urllib.parse.urljoin("https://www.bing.com/", link) if link else "https://www.bing.com/",
        "download_url": f"https://www.bing.com{image['urlbase']}_UHD.jpg",
        "views": None,
        "candidate_id": name(image),
    }


def plain_text(markup: object) -> str:
    text = html.unescape(re.sub(r"<[^>]+>", "", str(markup or "")))
    return re.sub(r"\s+", " ", text).strip()


def lead(text: str, limit: int = 420) -> str:
    """The first sentences of a text, as many as fit."""
    if len(text) <= limit:
        return text
    cut = text.rfind(". ", 0, limit)
    return text[: cut + 1] if cut > 0 else text[:limit].rsplit(" ", 1)[0] + "…"


def apod_candidate() -> dict[str, object]:
    with request(APOD_FEED) as response:
        feed = ElementTree.fromstring(response.read())
    # newest first; a day whose picture is a video has no image to hang up
    for item in feed.iterfind("./channel/item"):
        image = (item.findtext(APOD_NS + "hdurl") or "").strip()
        if Path(urllib.parse.urlparse(image).path).suffix.lower() not in IMAGE_SUFFIXES:
            continue
        try:
            published = parsedate_to_datetime(item.findtext("pubDate") or "")
        except (TypeError, ValueError):
            continue
        title = plain_text(item.findtext("title")) or "Astronomy Picture of the Day"
        explanation = plain_text(item.findtext(APOD_NS + "explanation"))
        explanation = re.sub(r"^Explanation:\s*", "", explanation)
        explanation = re.sub(r"\s*Tomorrow's picture:.*$", "", explanation)
        credit = plain_text(item.findtext(APOD_NS + "credit") or item.findtext(APOD_NS + "copyright"))
        credit = re.sub(r"^(Image )?Credit[^:]*:\s*", "", credit)
        return {
            "provider": "apod",
            "title": title,
            "headline": title,
            "credit": credit,
            "description": lead(explanation),
            "explanation": explanation,
            "date_label": f"{published:%B} {published.day}, {published.year}",
            "source_url": (item.findtext("link") or "https://science.nasa.gov/apod/").strip(),
            "download_url": image,
            "views": None,
            "candidate_id": published.strftime("%Y-%m-%d"),
        }
    raise RuntimeError("NASA's feed has no picture")


def commons_candidate() -> dict[str, object]:
    # Commons' picture of the day changes at midnight UTC; a day whose
    # picture is a video, a sound or an animation is passed over for the one before
    today = datetime.now(timezone.utc).date()
    for back in range(7):
        day = today - timedelta(days=back)
        try:
            data = get_json(COMMONS_FEED + day.strftime("%Y/%m/%d"))
        except Exception:
            if back == 0:
                continue
            raise
        image = data.get("image") if isinstance(data, dict) else None
        if not isinstance(image, dict) or not image.get("title"):
            continue
        query = urllib.parse.urlencode({
            "action": "query", "format": "json", "formatversion": "2", "prop": "imageinfo",
            "iiprop": "url|size|mime", "iiurlwidth": str(COMMONS_WIDTH), "titles": image["title"],
        })
        pages = get_json(f"{COMMONS_API}?{query}").get("query", {}).get("pages", [])
        info = ((pages[0].get("imageinfo") or [{}])[0]) if pages else {}
        mime = str(info.get("mime") or "")
        if not mime.startswith("image/") or mime == "image/gif":
            continue
        original = str(info.get("url") or "")
        native = Path(urllib.parse.urlparse(original).path).suffix.lower() in IMAGE_SUFFIXES
        if native and int(info.get("width") or 0) <= COMMONS_WIDTH:
            url = original
        else:
            url = str(info.get("thumburl") or "")
        if not url:
            continue
        description = plain_text((image.get("description") or {}).get("text"))
        caption = plain_text((image.get("structured") or {}).get("captions", {}).get("en"))
        name = re.sub(r"\.[A-Za-z0-9]+$", "", str(image["title"]).removeprefix("File:"))
        artist = plain_text((image.get("artist") or {}).get("text"))
        licence = str((image.get("license") or {}).get("type") or "")
        return {
            "provider": "commons",
            "title": caption or description or name,
            "headline": caption or name,
            "image_title": name,
            "credit": " · ".join(part for part in (artist, licence) if part),
            "description": lead(description) if description != caption else "",
            "date_label": f"{day:%B} {day.day}, {day.year}",
            "source_url": str(image.get("file_page") or info.get("descriptionurl") or "https://commons.wikimedia.org/"),
            "download_url": url,
            "views": None,
            "candidate_id": day.isoformat(),
        }
    raise RuntimeError("Wikimedia Commons has no picture of the day")


def load_history() -> dict[str, list[dict[str, str]]]:
    try:
        data = json.loads(HISTORY_FILE.read_text())
        return data if isinstance(data, dict) else {}
    except (OSError, json.JSONDecodeError):
        return {}


def rotating_candidates(
    items: list[dict[str, object]], provider: str, score_field: str
) -> list[dict[str, object]]:
    unique: dict[str, dict[str, object]] = {}
    for item in items:
        candidate_id = str(item.get("id") or item.get("link") or item.get("path") or "")
        if candidate_id:
            unique[candidate_id] = item
    ranked = sorted(
        unique.values(), key=lambda item: int(item.get(score_field) or 0), reverse=True
    )
    history = load_history().get(provider, [])
    recent_entries = history[:14]
    recent_set = {
        str(value)
        for entry in recent_entries
        for value in (entry.get("candidate_id"), entry.get("source_url"), entry.get("title"))
        if value
    }
    last_entry = recent_entries[0] if recent_entries else {}

    current = load_metadata()
    if current.get("provider") == provider:
        for key in ("candidate_id", "source_url", "title"):
            if current.get(key):
                recent_set.add(str(current[key]))
        if not last_entry:
            last_entry = current

    def identities(item: dict[str, object]) -> set[str]:
        title = item.get("title")
        if isinstance(title, dict):
            title = title.get("rendered")
        return {
            str(value)
            for value in (item.get("id"), item.get("link"), item.get("path"), title)
            if value
        }

    last_set = {
        str(value)
        for value in (last_entry.get("candidate_id"), last_entry.get("source_url"), last_entry.get("title"))
        if value
    }

    unseen = [item for item in ranked if identities(item).isdisjoint(recent_set)]
    seen_but_different = [
        item
        for item in ranked
        if not identities(item).isdisjoint(recent_set)
        and identities(item).isdisjoint(last_set)
    ]
    repeated_last = [
        item for item in ranked if not identities(item).isdisjoint(last_set)
    ]
    return unseen + seen_but_different + repeated_last


def wallhaven_candidate() -> dict[str, object]:
    base = "https://wallhaven.cc/api/v1/search"
    query = urllib.parse.urlencode({
        "categories": "111",
        "purity": "100",
        "sorting": "toplist",
        "order": "desc",
        "topRange": "1d",
        "atleast": "1920x1080",
        "ratios": "16x9",
    })
    payload = get_json(f"{base}?{query}")
    candidates = [
        item
        for item in (payload.get("data", []) if isinstance(payload, dict) else [])
        if isinstance(item, dict) and item.get("path")
    ]
    if not candidates:
        raise RuntimeError("Wallhaven returned no wallpaper of the day")

    ranked = rotating_candidates(candidates, "wallhaven", "views")

    # The broad daily listing is never restricted by tags. Details are only
    # inspected to softly prefer landscape/fantasy-landscape/minimal results,
    # all of them side by side.
    def preferred(item: dict[str, object]) -> bool:
        item_id = str(item.get("id") or "")
        if not item_id:
            return False
        try:
            details = get_json(f"https://wallhaven.cc/api/v1/w/{urllib.parse.quote(item_id)}")
        except Exception:
            return False
        data = details.get("data", {}) if isinstance(details, dict) else {}
        tags = data.get("tags", []) if isinstance(data, dict) else []
        tag_text = " ".join(
            str(tag.get("name") or "") for tag in tags if isinstance(tag, dict)
        ).lower()
        return any(preference in tag_text for preference in WALLHAVEN_PREFERENCES)

    with ThreadPoolExecutor(8) as pool:
        matches = list(pool.map(preferred, ranked))
    best = next((item for item, match in zip(ranked, matches) if match), ranked[0])
    return {
        "provider": "wallhaven",
        "title": f"Wallhaven {best.get('id', '')}".strip(),
        "source_url": best.get("url") or "https://wallhaven.cc/",
        "download_url": str(best["path"]),
        "views": int(best.get("views") or 0),
        "candidate_id": str(best.get("id") or best["path"]),
    }


def moewalls_candidate() -> dict[str, object]:
    query = urllib.parse.urlencode({"range": "last24hours", "limit": "200"})
    payload = get_json(
        "https://moewalls.com/wp-json/wordpress-popular-posts/v1/popular-posts?" + query
    )
    if not isinstance(payload, list):
        raise RuntimeError("MoeWalls popular-posts endpoint returned invalid data")

    dated_candidates: list[tuple[datetime, dict[str, object]]] = []
    last_day = (datetime.now(timezone.utc) - timedelta(days=1)).date()
    for item in payload:
        if not isinstance(item, dict):
            continue

        # The API range limits when views were counted, not when a post was
        # published. Match MoeWalls' "Last Day" as the previous calendar day,
        # otherwise yesterday's uploads disappear after their exact 24h mark.
        published_raw = str(item.get("date_gmt") or "")
        try:
            published = datetime.fromisoformat(published_raw).replace(tzinfo=timezone.utc)
        except ValueError:
            continue
        dated_candidates.append((published, item))
    if not dated_candidates:
        raise RuntimeError("MoeWalls returned no dated wallpapers")

    # Prefer the previous calendar day. If MoeWalls published nothing then,
    # use its newest available publication day instead of failing outright.
    candidates = [item for published, item in dated_candidates if published.date() == last_day]
    selected_day = last_day
    if not candidates:
        selected_day = max(published.date() for published, _ in dated_candidates)
        candidates = [item for published, item in dated_candidates if published.date() == selected_day]

    def searchable_text(item: dict[str, object]) -> str:
        title = item.get("title")
        if isinstance(title, dict):
            title = title.get("rendered")
        seo = item.get("yoast_head_json")
        keywords: object = []
        sections: object = []
        if isinstance(seo, dict):
            schema = seo.get("schema")
            graph = schema.get("@graph", []) if isinstance(schema, dict) else []
            article = graph[0] if isinstance(graph, list) and graph and isinstance(graph[0], dict) else {}
            keywords = article.get("keywords", [])
            sections = article.get("articleSection", [])
        return json.dumps(
            {
                "title": title,
                "link": item.get("link"),
                "classes": item.get("class_list"),
                "keywords": keywords,
                "sections": sections,
            },
            ensure_ascii=False,
        ).lower()

    # Movie, comic, anime and explicit entries are hard exclusions, including
    # for the fallback. If a day contains only excluded posts, move backwards
    # to the newest publication day that has at least one neutral wallpaper.
    safe_candidates = [
        item
        for item in candidates
        if not any(blocked in searchable_text(item) for blocked in MOEWALLS_BLOCKED_PREFERENCES)
    ]
    if not safe_candidates:
        for fallback_day in sorted(
            {published.date() for published, _ in dated_candidates}, reverse=True
        ):
            day_candidates = [
                item for published, item in dated_candidates if published.date() == fallback_day
            ]
            day_safe = [
                item
                for item in day_candidates
                if not any(
                    blocked in searchable_text(item)
                    for blocked in MOEWALLS_BLOCKED_PREFERENCES
                )
            ]
            if day_safe:
                selected_day = fallback_day
                safe_candidates = day_safe
                break
    if not safe_candidates:
        raise RuntimeError(
            "MoeWalls returned no neutral non-movie, non-comic, non-anime, non-game SFW wallpaper"
        )

    preferred = []
    for item in safe_candidates:
        text = searchable_text(item)
        if any(preference in text for preference in MOEWALLS_SFW_PREFERENCES):
            preferred.append(item)

    # Motif tags are a preference, never a hard requirement. The fallback is
    # tag-free but still respects the hard content/category exclusions above.
    selection_pool = preferred if preferred else safe_candidates

    errors: list[str] = []
    for best in rotating_candidates(selection_pool, "moewalls", "pageviews"):
        page_url = str(best.get("link") or "")
        try:
            page = get_text(page_url)
            match = re.search(
                r'id=["\']moe-download["\'][^>]*data-url=["\']([^"\']+)',
                page,
                re.IGNORECASE,
            )
            if not match:
                raise RuntimeError("download token missing")
            token = html.unescape(match.group(1))
            title_data = best.get("title")
            title = title_data.get("rendered") if isinstance(title_data, dict) else title_data
            return {
                "provider": "moewalls",
                "title": html.unescape(str(title or "MoeWalls live wallpaper")),
                "source_url": page_url,
                "download_url": "https://go.moewalls.com/download.php?video=" + token,
                "views": int(best.get("pageviews") or 0),
                "candidate_id": str(best.get("id") or page_url),
                "publication_day": selected_day.isoformat(),
                "preference_match": bool(preferred),
            }
        except Exception as error:
            errors.append(f"{page_url}: {error}")
    raise RuntimeError("MoeWalls candidates had no working download link: " + "; ".join(errors[:3]))


def motionbgs_candidate() -> dict[str, object]:
    def listing(tag: str) -> list[dict[str, object]]:
        try:
            text = get_text(f"{MOTIONBGS}/tag:{tag}/")
        except Exception:
            return []
        return [
            {
                "id": media_id,
                "link": MOTIONBGS + path,
                "title": re.sub(r"\s+(live|animated) wallpaper$", "", html.unescape(title), flags=re.I),
                "number": int(media_id),
            }
            for title, path, media_id in re.findall(
                r'<a title="([^"]*)" href=(/[^ >]+)>\s*<figure>(?:(?!</a>).)*?/media/(\d+)/[^ >]*?3840x2160\.jpg',
                text,
            )
        ]

    with ThreadPoolExecutor(8) as pool:
        listed = [item for found in pool.map(listing, MOTIONBGS_TAGS) for item in found]
    if not listed:
        raise RuntimeError("MotionBGs listed no 4K wallpapers")

    def blocked(text: str) -> bool:
        return any(word in text for word in MOEWALLS_BLOCKED_PREFERENCES)

    ranked = [
        item for item in rotating_candidates(listed, "motionbgs", "number")
        if not blocked(str(item["title"]).lower())
    ]

    def tags(item: dict[str, object]) -> list[str] | None:
        try:
            page = get_text(str(item["link"]))
        except Exception:
            return None
        block = re.search(r'<ul class="subtags[^>]*>(.*?)</ul>', page, re.S)
        return re.findall(r"href=/tag:([a-z0-9-]+)/", block.group(1)) if block else []

    # a motif tag says little about the rest (an anime figure in the rain),
    # so its own page is read, a few at a time, newest first
    best: dict[str, object] | None = None
    with ThreadPoolExecutor(8) as pool:
        for start in range(0, len(ranked), 8):
            batch = ranked[start:start + 8]
            for item, found in zip(batch, pool.map(tags, batch)):
                if found is None:
                    continue
                text = " ".join([str(item["title"]).lower(), *(tag.replace("-", " ") for tag in found)])
                if not MOTIONBGS_BLOCKED_TAGS.intersection(found) and not blocked(text):
                    best = {**item, "tags": found}
                    break
            if best:
                break
    if not best:
        raise RuntimeError("MotionBGs listed no neutral non-anime, non-game wallpaper")

    screen = screen_size()
    quality = "4k" if screen[0] > 1920 or screen[1] > 1080 else "hd"
    return {
        "provider": "motionbgs",
        "title": str(best["title"]) or "MotionBGs live wallpaper",
        "source_url": str(best["link"]),
        "download_url": f"{MOTIONBGS}/dl/{quality}/{best['id']}/",
        "candidate_id": str(best["id"]),
        "tags": best["tags"],
    }

def resolve(provider: str) -> dict[str, object]:
    if provider == "bing":
        return bing_candidate()
    if provider == "apod":
        return apod_candidate()
    if provider == "commons":
        return commons_candidate()
    if provider == "wallhaven":
        return wallhaven_candidate()
    if provider == "motionbgs":
        return motionbgs_candidate()
    return moewalls_candidate()


def load_metadata() -> dict[str, object]:
    try:
        data = json.loads(METADATA_FILE.read_text())
        return data if isinstance(data, dict) else {}
    except (OSError, json.JSONDecodeError):
        return {}


def extension_for(url: str, content_type: str, disposition: str) -> str:
    filename = re.search(r"filename\*?=(?:UTF-8''|\")?([^\";]+)", disposition, re.I)
    if filename:
        suffix = Path(urllib.parse.unquote(filename.group(1))).suffix.lower()
        if suffix in {".jpg", ".jpeg", ".png", ".webp", ".mp4"}:
            return ".jpg" if suffix == ".jpeg" else suffix
    suffix = Path(urllib.parse.urlparse(url).path).suffix.lower()
    if suffix in {".jpg", ".jpeg", ".png", ".webp", ".mp4"}:
        return ".jpg" if suffix == ".jpeg" else suffix
    guessed = mimetypes.guess_extension(content_type.split(";", 1)[0].strip()) or ""
    return ".mp4" if "video" in content_type else (guessed or ".jpg")


def media_size(path: Path) -> tuple[int, int]:
    """Width and height of a picture or video, (0, 0) when ffprobe cannot tell."""
    try:
        probe = subprocess.run(
            ["ffprobe", "-v", "error", "-select_streams", "v:0",
             "-show_entries", "stream=width,height", "-of", "json", str(path)],
            check=True, capture_output=True, text=True,
        )
        stream = json.loads(probe.stdout).get("streams", [{}])[0]
        return int(stream.get("width") or 0), int(stream.get("height") or 0)
    except (OSError, ValueError, IndexError, subprocess.CalledProcessError):
        return 0, 0


def with_size(entry: dict[str, object]) -> dict[str, object]:
    """The entry with the media's own size, which the picker offers to scale
    down from; entries kept before it was recorded get it measured here."""
    if entry and not entry.get("width") and entry.get("media_path"):
        width, height = media_size(Path(str(entry["media_path"])))
        if width and height:
            entry = {**entry, "width": width, "height": height}
            write_json_atomic(CACHE_DIR / str(entry["provider"]) / "entry.json", entry)
    return entry


def download(candidate: dict[str, object], directory: Path) -> Path:
    directory.mkdir(parents=True, exist_ok=True)
    url = str(candidate["download_url"])
    with request(url, timeout=60) as response:
        extension = extension_for(
            response.geturl(),
            response.headers.get("Content-Type", ""),
            response.headers.get("Content-Disposition", ""),
        )
        # a live wallpaper may be large, a picture that large is a mistake
        limit = (750 if extension == ".mp4" else 120) * 1024 * 1024
        target = directory / f"media{extension}"
        temporary = directory / f".media.part.{os.getpid()}"
        size = 0
        try:
            with temporary.open("wb") as output:
                while chunk := response.read(1024 * 1024):
                    size += len(chunk)
                    if size > limit:
                        raise RuntimeError(f"daily wallpaper exceeds the {limit >> 20} MiB safety limit")
                    output.write(chunk)
            if size == 0:
                raise RuntimeError("downloaded daily wallpaper is empty")
            # kept at its own size: the picker scales a live one down on
            # request (theme_scale_media in theme_paths.sh)
            os.replace(temporary, target)
        finally:
            temporary.unlink(missing_ok=True)
    return target


def write_json_atomic(path: Path, data: dict[str, object]) -> None:
    temporary = path.with_name(path.name + f".tmp.{os.getpid()}")
    temporary.write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n")
    os.replace(temporary, path)


def record_history(candidate: dict[str, object], selected_date: str) -> None:
    provider = str(candidate.get("provider") or "")
    candidate_id = str(candidate.get("candidate_id") or candidate.get("download_url") or "")
    if not provider or not candidate_id:
        return
    history = load_history()
    entries = history.get(provider, [])
    entry = {
        "candidate_id": candidate_id,
        "date": selected_date,
        "title": str(candidate.get("title") or ""),
        "source_url": str(candidate.get("source_url") or ""),
    }
    history[provider] = [entry] + [
        old for old in entries if str(old.get("candidate_id") or "") != candidate_id
    ][:29]
    write_json_atomic(HISTORY_FILE, history)


# ── the kept pictures ──────────────────────────────────────────────────────
# daily/<provider>/entry.json describes the picture that is kept, and
# daily/<provider>/<picture>/media.* is the picture: a folder of its own per
# picture, so its preview and colours are never mistaken for the last one's.


def cached_entry(provider: str) -> dict[str, object]:
    try:
        entry = json.loads((CACHE_DIR / provider / "entry.json").read_text())
    except (OSError, json.JSONDecodeError):
        return {}
    if (
        not isinstance(entry, dict)
        or entry.get("selection_version") != SELECTION_VERSION
        or not Path(str(entry.get("media_path") or "")).is_file()
    ):
        return {}
    return entry


def wallust_backend() -> str:
    try:
        match = re.search(r'^backend\s*=\s*"([^"]+)"', WALLUST_CONFIG_FILE.read_text(), re.M)
    except OSError:
        match = None
    return match.group(1) if match else "fastresize"


def prepare(directory: Path) -> dict[str, str]:
    """The preview of a kept picture, and its wallust colours made ready."""
    catalog = str(SCRIPT_DIR / "theme_catalog.sh")
    line = subprocess.run(
        ["bash", catalog, "entry", str(directory)], capture_output=True, text=True
    ).stdout.strip()
    fields = line.split("\t")
    if len(fields) < 5:
        return {"preview_path": "", "media_type": "image"}
    # its colours, then what applying it needs (its palette, GTK theme and
    # icons), in the background: the picker shows the picture as soon as its
    # preview is there and asks for a cell itself when it is not made yet
    subprocess.Popen(
        ["setsid", "-f", "bash", "-c", 'bash "$1" prewarm "$2" "$3" "$4"; exec bash "$5" "$2"', "prewarm",
         catalog, str(directory), fields[3], wallust_backend(), str(SCRIPT_DIR / "theme_prewarm.sh")],
        stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL,
    )
    return {"preview_path": fields[3], "media_type": fields[4]}


def forget(directory: Path) -> None:
    """A picture that is no longer kept, with its preview and its colours."""
    key = hashlib.sha1(str(directory).encode()).hexdigest()
    shutil.rmtree(directory, ignore_errors=True)
    (PREVIEW_DIR / f"{key}.png").unlink(missing_ok=True)
    shutil.rmtree(STATE_DIR / "wallust-preview-cache" / key, ignore_errors=True)


def fetch(provider: str, force: bool = False, retries: int = 1) -> dict[str, object]:
    """The picture of the day of a source, downloaded unless it is kept already."""
    home = CACHE_DIR / provider
    home.mkdir(parents=True, exist_ok=True)
    # one fetch per source at a time: whoever comes second finds it kept
    with (CACHE_DIR / f"{provider}.lock").open("w") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        entry = cached_entry(provider)
        today = date.today().isoformat()
        fresh = bool(entry) and entry.get("date") == today
        if fresh and not force and provider not in CHANGING_PROVIDERS:
            return entry

        candidate: dict[str, object] | None = None
        last_error: Exception | None = None
        for attempt in range(max(1, retries)):
            try:
                candidate = resolve(provider)
                break
            except Exception as error:  # retry DNS/network availability during login
                last_error = error
                if attempt + 1 < max(1, retries):
                    time.sleep(10)
        if candidate is None:
            if fresh and not force:
                return entry
            raise RuntimeError(str(last_error or "could not resolve daily wallpaper"))

        if entry and not force and candidate.get("candidate_id") == entry.get("candidate_id"):
            # same picture, but its texts may have been added or corrected since
            texts = {key: value for key, value in candidate.items() if key != "download_url"}
            refreshed = {**entry, **texts, "date": today}
            if refreshed != entry:
                write_json_atomic(home / "entry.json", refreshed)
            return refreshed

        name = re.sub(r"[^A-Za-z0-9_.-]+", "_", str(candidate.get("candidate_id") or today))[:60]
        directory = home / f"{name}-{int(time.time())}"
        try:
            media = download(candidate, directory)
        except Exception:
            forget(directory)
            raise
        result = {
            **candidate,
            "date": today,
            "selection_version": SELECTION_VERSION,
            "theme_path": str(directory),
            "media_path": str(media),
            **dict(zip(("width", "height"), media_size(media))),
            **prepare(directory),
        }
        write_json_atomic(home / "entry.json", result)
        record_history(candidate, today)
        for old in home.iterdir():
            if old.is_dir() and old != directory:
                forget(old)
        return result


def install(entry: dict[str, object]) -> Path:
    """Puts a kept picture into the library's "Wallpaper of the day" theme."""
    THEME_DIR.mkdir(parents=True, exist_ok=True)
    source = Path(str(entry["media_path"]))
    target = THEME_DIR / f"wallpaper-of-the-day{source.suffix}"
    if not (target.is_file() and target.samefile(source)):
        temporary = THEME_DIR / f".wallpaper-of-the-day.part.{os.getpid()}"
        temporary.unlink(missing_ok=True)
        try:
            os.link(source, temporary)
        except OSError:  # the library is on another disk
            shutil.copy2(source, temporary)
        os.replace(temporary, target)
    for old in THEME_DIR.glob("wallpaper-of-the-day.*"):
        if old != target and old.is_file():
            old.unlink()
    for partial in THEME_DIR.glob(".wallpaper-of-the-day.part.*"):
        if partial.is_file():
            partial.unlink()
    return target


# ── made bigger ────────────────────────────────────────────────────────────
# The upscaled picture gets a folder of its own (<picture>-ai) with the
# original beside it as .original.*, which the catalog does not see; taking it
# back makes a <picture>-orig folder of the original the same way.


def screen_size() -> tuple[int, int]:
    """The largest screen's pixels, 4K when niri cannot tell."""
    try:
        outputs = json.loads(subprocess.run(
            ["niri", "msg", "--json", "outputs"], capture_output=True, text=True, timeout=5,
        ).stdout)
        sizes = []
        for output in outputs.values():
            mode = output["modes"][output["current_mode"]]
            turned = (output.get("logical") or {}).get("transform", "Normal") in ("90", "270", "Flipped90", "Flipped270")
            sizes.append((mode["height"], mode["width"]) if turned else (mode["width"], mode["height"]))
        return max(sizes, key=lambda size: size[0] * size[1])
    except (OSError, ValueError, KeyError, IndexError, TypeError, AttributeError, subprocess.SubprocessError):
        return 3840, 2160


def needed_scale(entry: dict[str, object], screen: tuple[int, int]) -> float:
    """How much bigger the picture has to be to cover the screen."""
    width, height = int(entry.get("width") or 0), int(entry.get("height") or 0)
    if entry.get("media_type", "image") != "image" or not width or not height:
        return 1.0
    return max(screen[0] / width, screen[1] / height)


def described(entry: dict[str, object], screen: tuple[int, int]) -> dict[str, object]:
    entry = with_size(entry)
    return {**entry, "small": needed_scale(entry, screen) > UPSCALE_SLACK} if entry else entry


def auto_upscale() -> bool:
    return subprocess.run(
        [sys.executable, str(SCRIPT_DIR / "host.py"), "has", "studio-wallpaper-upscale"], capture_output=True
    ).returncode == 0


def say(fraction: float, text: str) -> None:
    print(f"progress {fraction:.3f} {text}", flush=True)


def esrgan() -> str:
    found = shutil.which("realesrgan-ncnn-vulkan")
    if found:
        return found
    for candidate in sorted(UPSCALE_DIR.glob("**/realesrgan-ncnn-vulkan")):
        if os.access(candidate, os.X_OK):
            return str(candidate)
    return ""


def fetch_file(sources, target: Path, progress, start: float, end: float, text: str) -> None:
    """The first of (url, accept) sources that answers, into target, telling
    how far between start and end."""
    for url, accept in sources:
        try:
            answer = urllib.request.urlopen(
                urllib.request.Request(url, headers={"User-Agent": USER_AGENT, "Accept": accept}), timeout=60
            )
            break
        except OSError as error:
            failure = error
    else:
        raise RuntimeError(f"{text} did not work ({failure})")
    shown = -1
    with answer as response, target.open("wb") as output:
        total = int(response.headers.get("Content-Length") or 0)
        done = 0
        while chunk := response.read(1 << 16):
            output.write(chunk)
            done += len(chunk)
            if total and done >> 20 != shown:
                shown = done >> 20
                progress(start + (end - start) * done / total, f"{text} ({shown} of {total >> 20} MB)")


def install_esrgan(progress) -> str:
    """Real-ESRGAN's Vulkan build where the viewer keeps it (about 45 MB)."""
    import zipfile
    UPSCALE_DIR.mkdir(parents=True, exist_ok=True)
    partial = UPSCALE_DIR / f"{UPSCALE_ZIP}.part.{os.getpid()}"
    try:
        sources = ((UPSCALE_URL, "*/*"), (UPSCALE_ASSET, "application/octet-stream"))
        fetch_file(sources, partial, progress, 0, 0.12, "Downloading Real-ESRGAN")
        with zipfile.ZipFile(partial) as packed:
            if any(member.startswith("/") or ".." in member.split("/") for member in packed.namelist()):
                raise RuntimeError("the Real-ESRGAN download looks wrong")
            packed.extractall(UPSCALE_DIR)
    finally:
        partial.unlink(missing_ok=True)
    for candidate in UPSCALE_DIR.glob("**/realesrgan-ncnn-vulkan"):
        candidate.chmod(0o755)
    found = esrgan()
    if not found:
        raise RuntimeError("the Real-ESRGAN download has no program in it")
    return found


def model_files(progress) -> Path:
    """The folder with the UltraSharp model, downloaded once (about 33 MB)."""
    UPSCALE_MODELS.mkdir(parents=True, exist_ok=True)
    for suffix, digest in UPSCALE_MODEL_SHA256.items():
        target = UPSCALE_MODELS / (UPSCALE_MODEL + suffix)
        if target.is_file():
            continue
        partial = target.with_name(target.name + f".part.{os.getpid()}")
        try:
            fetch_file([(UPSCALE_MODEL_URL + target.name, "*/*")], partial, progress, 0.12, 0.25, "Downloading the model")
            if hashlib.sha256(partial.read_bytes()).hexdigest() != digest:
                raise RuntimeError("the downloaded model is not the one expected")
            os.replace(partial, target)
        finally:
            partial.unlink(missing_ok=True)
    return UPSCALE_MODELS


# Real-ESRGAN picks its tile size from the memory the card reports; on an
# integrated Radeon (Renoir/Barcelo) one tile then takes longer than the
# driver allows, the GPU context is lost ("vkQueueSubmit failed -4") and the
# program still exits 0 with an all-black picture. Smaller tiles work, so a
# lost card means trying again smaller; the size that worked is kept next to
# the program, where the viewer's upscaling reads it too.
UPSCALE_TILE = UPSCALE_DIR / "tile"
UPSCALE_TILES = (128, 64, 32)
GPU_LOST = re.compile(r"vkQueueSubmit failed|vkWaitForFences failed|device lost|VK_ERROR_DEVICE_LOST", re.I)


def remembered_tile() -> int:
    try:
        return max(0, int(UPSCALE_TILE.read_text().strip()))
    except (OSError, ValueError):
        return 0


def esrgan_tiles() -> list[int]:
    """The tile sizes to try, the one that worked last first (0: Real-ESRGAN's own)."""
    first = remembered_tile()
    return [first] + [tile for tile in UPSCALE_TILES if not first or tile < first]


def remember_tile(tile: int) -> None:
    if tile != remembered_tile():
        UPSCALE_TILE.parent.mkdir(parents=True, exist_ok=True)
        UPSCALE_TILE.write_text(f"{tile}\n")


def run_esrgan(args: list[str], done) -> tuple[int, list[str], bool]:
    """Exit code, the last lines it said and whether the card was lost."""
    process = subprocess.Popen(args, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, stdin=subprocess.DEVNULL)
    tail: list[str] = []
    lost = False
    buffer = b""
    while chunk := process.stdout.read1(4096):  # type: ignore[union-attr]
        buffer += chunk
        *lines, buffer = re.split(rb"[\r\n]", buffer)
        for line in lines:
            text = line.decode("utf-8", "replace").strip()
            match = re.match(r"([\d.]+)%", text)
            if match:
                done(float(match.group(1)) / 100)
            elif text:
                lost = lost or bool(GPU_LOST.search(text))
                tail = (tail + [text])[-3:]
    return process.wait(), tail, lost


def all_black(picture: Path, given: Path) -> bool:
    """Whether Real-ESRGAN gave back black for a picture that is not."""
    from PIL import Image

    with Image.open(picture) as image:
        if any(high for _, high in image.convert("RGB").getextrema()):
            return False
    with Image.open(given) as image:
        return any(high for _, high in image.convert("RGB").getextrema())


def radeon() -> tuple[str, str]:
    """The Vulkan index and name of the Radeon (ncnn counts devices as
    vulkaninfo does), else of the first card; ("", "") when unknown."""
    try:
        summary = subprocess.run(["vulkaninfo", "--summary"], capture_output=True, text=True, timeout=20).stdout
    except (OSError, subprocess.SubprocessError):
        return "", ""
    cards = re.findall(r"^GPU(\d+):.*?deviceName\s*=\s*([^\n]+)", summary, re.M | re.S)
    # "AMD Radeon RX 5700 XT (RADV NAVI10)" is shown as "AMD Radeon RX 5700 XT"
    cards = [(index, re.sub(r"\s*\(.*\)$", "", name.strip())) for index, name in cards if "llvmpipe" not in name.lower()]
    for index, name in cards:
        if re.search(r"AMD|Radeon|RADV", name):
            return index, name
    return cards[0] if cards else ("", "")


def link_or_copy(source: Path, target: Path) -> None:
    try:
        os.link(source, target)
    except OSError:
        shutil.copy2(source, target)


def replace_kept(provider: str, entry: dict[str, object], directory: Path, extra: dict[str, object]) -> dict[str, object]:
    """The entry now kept in directory; the old folder goes, and the library's
    theme of the day follows when it is worn."""
    old = Path(str(entry["theme_path"]))
    media = next(path for path in sorted(directory.iterdir()) if path.name.startswith("media."))
    worn = applied()
    result = {
        **{key: value for key, value in entry.items() if key not in ("upscaled", "kept_small", "small")},
        "theme_path": str(directory),
        "media_path": str(media),
        **dict(zip(("width", "height"), media_size(media))),
        **extra,
        **prepare(directory),
    }
    write_json_atomic(CACHE_DIR / provider / "entry.json", result)
    forget(old)
    if worn.get("provider") == provider and worn.get("candidate_id") == entry.get("candidate_id"):
        result["worn"] = True
        update(provider, False, False, 1, cached=True)
    return result


def upscale(provider: str, progress=say) -> dict[str, object]:
    """The kept picture of a source, made as big as the largest screen; one
    that is big enough is made sharper at the size that covers the screen."""
    from PIL import Image

    with (CACHE_DIR / f"{provider}.lock").open("w") as lock, (CACHE_DIR / "upscale.lock").open("w") as gpu:
        fcntl.flock(lock, fcntl.LOCK_EX)
        entry = with_size(cached_entry(provider))
        if not entry:
            raise RuntimeError("no picture is kept for " + provider)
        if entry.get("upscaled"):
            return entry
        if entry.get("media_type", "image") != "image":
            raise RuntimeError("only pictures can be upscaled")
        scale = needed_scale(entry, screen_size())
        width, height = int(entry["width"]), int(entry["height"])
        factor = min(4.0, scale) if scale > UPSCALE_SLACK else min(1.0, scale)
        shrink = max(1.0, SHARPEN_SHRINK / factor)
        if width * height * 16 / (shrink * shrink) > UPSCALE_MAX:
            raise RuntimeError(f"{width} × {height} px is too big to be made four times bigger")
        fcntl.flock(gpu, fcntl.LOCK_EX)
        program = esrgan() or install_esrgan(progress)
        models = model_files(progress)
        index, card = radeon()

        source = Path(str(entry["media_path"]))
        base = re.sub(r"-(ai|orig)$", "", Path(str(entry["theme_path"])).name)
        directory = CACHE_DIR / provider / f"{base}-ai"
        shutil.rmtree(directory, ignore_errors=True)
        directory.mkdir(parents=True)
        try:
            link_or_copy(source, directory / f".original{source.suffix}")
            raw = directory / ".esrgan.png"
            given = source
            if shrink > 1:
                progress(0.26, "Shrinking")
                given = directory / ".shrunk.png"
                with Image.open(source) as image:
                    small = (max(1, round(width / shrink)), max(1, round(height / shrink)))
                    image.convert("RGB").resize(small, Image.Resampling.LANCZOS).save(given)
            args = [program, "-i", str(given), "-o", str(raw), "-n", UPSCALE_MODEL, "-s", "4", "-m", str(models)]
            if index:
                args += ["-g", index]
            label = f"Upscaling on the {card}" if card else "Upscaling"
            for attempt, tile in enumerate(esrgan_tiles()):
                if attempt:
                    label = f"Upscaling on the {card} in smaller pieces" if card else "Upscaling in smaller pieces"
                progress(0.27, label)
                raw.unlink(missing_ok=True)
                code, tail, lost = run_esrgan(
                    args + (["-t", str(tile)] if tile else []), lambda done: progress(0.27 + 0.6 * done, label)
                )
                if lost or (code == 0 and raw.is_file() and all_black(raw, given)):
                    continue
                if code != 0 or not raw.is_file():
                    raise RuntimeError("Real-ESRGAN did not work: " + (tail[-1] if tail else "it stopped"))
                remember_tile(tile)
                break
            else:
                raise RuntimeError("Real-ESRGAN did not work: the graphics card gave up even in small pieces")
            progress(0.9, "Saving")
            with Image.open(raw) as image:
                image = image.convert("RGB")
                size = (round(width * factor), round(height * factor))
                if image.size != size:
                    image = image.resize(size, Image.Resampling.LANCZOS)
                image.save(directory / "media.jpg", "JPEG", quality=95, subsampling=0)
            raw.unlink()
            if given != source:
                given.unlink()
        except BaseException:
            shutil.rmtree(directory, ignore_errors=True)
            raise
        progress(0.97, "Reading the colours")
        upscaled = {"width": width, "height": height, "model": UPSCALE_MODEL, "gpu": card}
        return replace_kept(provider, entry, directory, {"upscaled": upscaled})


def original(provider: str) -> dict[str, object]:
    """Takes an upscaled picture back to the one that was downloaded."""
    with (CACHE_DIR / f"{provider}.lock").open("w") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        entry = cached_entry(provider)
        if not entry.get("upscaled"):
            return entry
        old = Path(str(entry["theme_path"]))
        kept = next((path for path in old.iterdir() if path.name.startswith(".original.")), None)
        if kept is None:
            raise RuntimeError("the original picture is gone")
        directory = CACHE_DIR / provider / (re.sub(r"-(ai|orig)$", "", old.name) + "-orig")
        shutil.rmtree(directory, ignore_errors=True)
        directory.mkdir(parents=True)
        link_or_copy(kept, directory / ("media" + kept.suffix))
        # what was given back is not made bigger again on its own
        return replace_kept(provider, entry, directory, {"kept_small": True})


def grown(entry: dict[str, object], screen: tuple[int, int]) -> dict[str, object]:
    """A newly kept small picture, upscaled when the plugin says so."""
    if (
        not entry
        or entry.get("upscaled")
        or entry.get("kept_small")
        or needed_scale(entry, screen) <= UPSCALE_SLACK
        or not auto_upscale()
    ):
        return entry
    try:
        return upscale(str(entry["provider"]), lambda *_: None)
    except Exception as error:
        print(f"wallpaper of the day: upscaling failed: {error}", file=sys.stderr)
        return entry


def update(provider: str, force: bool, resolve_only: bool, retries: int, cached: bool = False) -> dict[str, object]:
    STATE_DIR.mkdir(parents=True, exist_ok=True)
    if resolve_only:
        return resolve(provider)
    entry = cached_entry(provider) if cached and not force else {}
    if not entry:
        entry = grown(fetch(provider, force, retries), screen_size())
    PROVIDER_FILE.write_text(provider + "\n")
    result = {
        key: value
        for key, value in entry.items()
        if key not in ("theme_path", "preview_path", "media_type")
    }
    result["media_path"] = str(install(entry))
    if result != load_metadata():
        write_json_atomic(METADATA_FILE, result)
    return result


def applied() -> dict[str, object]:
    """Which kept picture the desktop wears, if it wears one."""
    try:
        name = (STATE_DIR / "current-theme-name").read_text().strip()
    except OSError:
        name = ""
    if name != THEME_DIR.name:
        return {}
    metadata = load_metadata()
    return {"provider": metadata.get("provider"), "candidate_id": metadata.get("candidate_id")}


def fetch_all(force: bool) -> None:
    os.nice(10)
    CACHE_DIR.mkdir(parents=True, exist_ok=True)
    screen = screen_size()
    with ThreadPoolExecutor(len(PROVIDERS)) as pool:
        futures = {
            pool.submit(lambda provider: grown(fetch(provider, force), screen), provider): provider
            for provider in PROVIDERS
        }
        for future in as_completed(futures):
            provider = futures[future]
            try:
                line: dict[str, object] = {"provider": provider, "entry": described(future.result(), screen)}
            except Exception as error:
                line = {"provider": provider, "error": str(error)}
            print(json.dumps(line, ensure_ascii=False), flush=True)


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--provider", choices=PROVIDERS)
    parser.add_argument("--status", action="store_true")
    parser.add_argument("--list", action="store_true")
    parser.add_argument("--fetch-all", action="store_true")
    parser.add_argument("--cached", action="store_true")
    parser.add_argument("--force", action="store_true")
    parser.add_argument("--resolve-only", action="store_true")
    parser.add_argument("--retries", type=int, default=1)
    parser.add_argument("--upscale", choices=PROVIDERS)
    parser.add_argument("--original", choices=PROVIDERS)
    args = parser.parse_args()

    if args.upscale or args.original:
        try:
            entry = upscale(args.upscale) if args.upscale else original(args.original)
            print(json.dumps({"entry": described(entry, screen_size())}, ensure_ascii=False), flush=True)
            return 0
        except Exception as error:
            print(f"wallpaper of the day: {error}", file=sys.stderr)
            return 1
    if args.status:
        metadata = load_metadata()
        try:
            selected = PROVIDER_FILE.read_text().strip()
        except OSError:
            selected = str(metadata.get("provider") or "bing")
        print(json.dumps({**metadata, "selected_provider": selected}, ensure_ascii=False))
        return 0
    if args.list:
        screen = screen_size()
        entries = [described(entry, screen) for entry in map(cached_entry, PROVIDERS) if entry]
        print(json.dumps({"entries": entries, "applied": applied()}, ensure_ascii=False))
        return 0
    if args.fetch_all:
        fetch_all(args.force)
        return 0
    if not args.provider:
        parser.error("--provider is required unless --status, --list or --fetch-all is used")
    try:
        result = update(args.provider, args.force, args.resolve_only, args.retries, args.cached)
        print(json.dumps(result, ensure_ascii=False))
        return 0
    except Exception as error:
        print(f"wallpaper of the day: {error}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
