#!/usr/bin/env python3
"""The game library (`games` plugin, core/services/Games.qml).

    scripts/games.py list                 every game as JSON: Steam's installed ones, its
                                          non-Steam shortcuts and the ones added here
    scripts/games.py art [id …]           fetches the pictures a game lacks (cover, hero,
                                          logo); a JSON line per game that got some
    scripts/games.py search <name>        cover candidates for a name (Steam's store, and
                                          SteamGridDB when a key is kept)
    scripts/games.py guess <path>         a name and a runner for a program
    scripts/games.py add '<json>'         adds a game: { exe, name, runner, art }
    scripts/games.py update '<json>'      changes one: { id, name?, runner?, art?, favorite?,
                                          hidden?, args? }
    scripts/games.py remove <id>          forgets a game added here
    scripts/games.py launch <id> [runner] starts it: through Steam, Proton, Wine or as it is
    scripts/games.py steam-add <id> [tool] adds a game of here to Steam as a non-Steam game
                                          (Steam is restarted for it), progress as JSON lines
    scripts/games.py protondb <steam:appid|name> [steam]  the Proton ProtonDB's reports favour
                                          among the installed ones (protondb.py), its tier
    scripts/games.py tiers                ProtonDB's rating of every game with a store app: a
                                          line of the kept ones, then one with the asked ones
    scripts/games.py protondb-update      fetches ProtonDB's newest dump when the index is a month old
    scripts/games.py tool <id> [<tool>]   the Proton Steam runs a game of Steam's with (Steam's name
                                          for it, nothing for Steam's own choice); Steam is
                                          restarted for it, progress as JSON lines
    scripts/games.py steam-pads           turns Steam's desktop layout off for every non-Steam
                                          game, so the controller reaches the game (Steam is
                                          restarted for it when it runs)
    scripts/games.py running              the ids of the games that run right now, and since when
    scripts/games.py stop <id>            ends a game that runs (games_stop.py): its windows closed,
                                          after 10 s what is left of it terminated; its session kept
    scripts/games.py key [<key>]          the SteamGridDB API key, kept in the keyring
    scripts/games.py stats <id>           the landing page of a game: play time, the sessions
                                          of the last weeks, how long it takes to beat
                                          (HowLongToBeat, cached), Steam's achievements
    scripts/games.py brief                how far along every game is, from what is cached
    scripts/games.py session <id> <from> <to>  keeps one session of play (seconds since epoch)
    scripts/games.py goal <id> <main|plus|full|done|''>  what "beaten" means for this game
    scripts/games.py genres               fetches the genres a game lacks and how it is played
                                          together (Steam's store); a JSON line per game that got them
    scripts/games.py shelves '<json>'     keeps the user's shelves: [{ id, name, games: [id …] }]
    scripts/games.py export               what the Games app on the phone shows (docs/games-app.md):
                                          the library, sessions and guides as sync records in
                                          ~/.local/state/pshell/games/phone.json (also after list and
                                          a session); the sync's `games` collection takes it to pcore
    scripts/games.py streamed <id> <device>  notes that a start of the game was streamed to a phone
    scripts/games.py remote               the games of the other PCs, from the sync (`games`
                                          collection in sync.db): a line at once, another once
                                          their pictures are fetched into the cache
    scripts/games.py owned                what the user has, for the store pages (GameDeals.qml):
                                          Steam's apps the account ever played or has installed,
                                          every game of the library by its normal name

Games added here live in ~/.local/state/pshell/games.json with what the user
set for any game (name, cover, favourite, hidden). Pictures come from
Steam's own library cache, its grid folder (custom art of shortcuts) or are
fetched into ~/.cache/pshell/games; Steam's store answers without a key.
"""

import concurrent.futures
import difflib
import fcntl
import json
import os
import re
import shutil
import subprocess
import sys
import time
import urllib.parse
import urllib.request
import uuid
from pathlib import Path

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), "files"))
import windows  # noqa: E402
import host  # noqa: E402
import feral  # noqa: E402
import protondb  # noqa: E402

HOME = Path.home()
STATE = host.state_dir()
CACHE = Path(os.environ.get("XDG_CACHE_HOME") or HOME / ".cache") / "pshell/games"
STORE = STATE / "games.json"
ART = CACHE / "art"
FOUND = CACHE / "search"
RUNNING = CACHE / "running"
LOG = CACHE / "launch.log"
SESSIONS = STATE / "game-sessions.json"
# what the phone's Games app gets through the sync (scripts/sync/adapters.py Games)
EXPORT = STATE / "games" / "phone.json"
STREAMED = STATE / "game-streamed.json"
GUIDES = STATE / "game-guides.json"
EXPORT_DAYS = 60
EXPORT_SESSIONS = 80
# Steam's store addresses of the phone's pictures (newer apps keep them in
# hashed folders), by appid, asked again after a week
PUBLIC_ART = CACHE / "public-art.json"
PUBLIC_KEEP = 7 * 86400
# a small cover in the record for a game whose pictures are the PC's own
# (the phone shows it while the PC is off): pixels, the most it may weigh
THUMB_SIZE = (200, 300)
THUMB_MAX = 20_000
THUMBS = CACHE / "thumbs"
HLTB = CACHE / "hltb.json"
HLTB_SITE = "https://howlongtobeat.com"
# a time to beat is asked again after this, one that was not found sooner
HLTB_KEEP = 30 * 86400
HLTB_RETRY = 86400

ASSETS = "https://shared.cloudflare.steamstatic.com/store_item_assets/"
CDN = "https://cdn.cloudflare.steamstatic.com/steam/apps/"
AGENT = "Mozilla/5.0 (X11; Linux x86_64) Pshell games"
# Steam's own tools are no games
TOOLS = re.compile(r"^(proton\b|steam linux runtime|legacy steam runtime|steamworks common|proton easyanticheat|proton battleye|steamvr$|steam vr)", re.I)
WINDOWS = re.compile(r"\.(exe|msi|bat|cmd|lnk)$", re.I)
# folders that say nothing about the game they are in
GENERIC = {"bin", "bin32", "bin64", "binaries", "win32", "win64", "x64", "x86", "x86_64", "bin_ship", "game", "games",
           "release", "shipping", "retail", "app", "build", "windows", "windowsnoeditor", "common", "data"}
NOISE = re.compile(r"(soundtrack|\bost\b|artbook|\bdemo\b|\bdlc\b|season pass|playtest|dedicated server|\bsdk\b)", re.I)
ART_KINDS = ("cover", "hero", "logo", "header")


def out(data):
    print(json.dumps(data, separators=(",", ":")), flush=True)


def fail(message, code=1):
    out({"error": str(message)})
    sys.exit(code)


# ── what the user keeps ────────────────────────────────────────────────────
class Store:
    """games.json under a lock: read, changed, written back."""

    def __enter__(self):
        STATE.mkdir(parents=True, exist_ok=True)
        self.lock = open(STATE / ".games.lock", "w")
        fcntl.flock(self.lock, fcntl.LOCK_EX)
        self.data = load()
        return self.data

    def __exit__(self, kind, value, trace):
        if kind is None:
            temporary = STORE.with_suffix(".tmp")
            temporary.write_text(json.dumps(self.data, indent="\t", ensure_ascii=False) + "\n")
            os.replace(temporary, STORE)
        fcntl.flock(self.lock, fcntl.LOCK_UN)
        self.lock.close()


def load():
    try:
        data = json.loads(STORE.read_text())
    except (OSError, ValueError):
        data = {}
    data.setdefault("custom", [])
    # by game id: name, art, favorite, hidden, runner, lastPlayed, playtime
    data.setdefault("games", {})
    return data


# ── Steam ──────────────────────────────────────────────────────────────────
def vdf_load(path):
    import vdf
    try:
        with open(path, encoding="utf-8", errors="replace") as file:
            return vdf.load(file)
    except (OSError, SyntaxError, ValueError):
        return {}


def lower_keys(mapping):
    return {str(key).lower(): value for key, value in (mapping or {}).items()}


def libraries(root):
    data = lower_keys(vdf_load(os.path.join(root, "steamapps/libraryfolders.vdf")).get("libraryfolders"))
    paths = [root]
    for entry in data.values():
        if isinstance(entry, dict) and entry.get("path"):
            paths.append(entry["path"])
    seen, unique = set(), []
    for path in paths:
        real = os.path.realpath(path)
        if real not in seen:
            seen.add(real)
            unique.append(path)
    return unique


def steam_apps(root):
    """Installed Steam games: [{appid, name, size, lastPlayed, dir}]."""
    games = {}
    for library in libraries(root):
        steamapps = os.path.join(library, "steamapps")
        try:
            names = os.listdir(steamapps)
        except OSError:
            continue
        for name in names:
            if not (name.startswith("appmanifest_") and name.endswith(".acf")):
                continue
            state = lower_keys(vdf_load(os.path.join(steamapps, name)).get("AppState"))
            appid, title = str(state.get("appid", "")), str(state.get("name", ""))
            if not appid or not title or TOOLS.search(title):
                continue
            flags = int(state.get("stateflags") or 0)
            if not flags & 4:
                continue
            games[appid] = {
                "appid": appid, "name": title, "size": int(state.get("sizeondisk") or 0),
                "lastPlayed": int(state.get("lastplayed") or 0),
                "dir": os.path.join(steamapps, "common", str(state.get("installdir", ""))),
                "updating": bool(flags & 2) or bool(flags & 1024),
            }
    return list(games.values())


def playtimes(root, account):
    """{appid: (minutes, last played)} from the account's localconfig.vdf."""
    if not account:
        return {}
    data = vdf_load(os.path.join(root, "userdata", account, "config/localconfig.vdf"))
    node = data
    for key in ("UserLocalConfigStore", "Software", "Valve", "Steam"):
        node = lower_keys(node).get(key.lower(), {}) if isinstance(node, dict) else {}
    apps = lower_keys(node).get("apps", {})
    result = {}
    for appid, entry in apps.items():
        if isinstance(entry, dict):
            entry = lower_keys(entry)
            result[str(appid)] = (int(entry.get("playtime") or 0), int(entry.get("lastplayed") or 0))
    return result


def shortcut_time(times, appid):
    """A non-Steam game's (minutes, last played): Steam keeps them under the
    signed 32-bit appid (-1322682421), sometimes the unsigned one."""
    unsigned = int(appid) & 0xFFFFFFFF
    signed = unsigned - (1 << 32) if unsigned >= 1 << 31 else unsigned
    found = [times.get(str(key)) for key in (signed, unsigned)]
    found = [entry for entry in found if entry]
    return (max(entry[0] for entry in found), max(entry[1] for entry in found)) if found else (0, 0)


def shortcuts(root, account):
    """Steam's non-Steam games: [{appid (unsigned), gameid, name, exe, dir, lastPlayed}]."""
    import vdf
    if not account:
        return []
    try:
        with open(os.path.join(root, "userdata", account, "config/shortcuts.vdf"), "rb") as file:
            data = vdf.binary_load(file)
    except Exception:
        return []
    result = []
    for entry in (data.get("shortcuts") or {}).values():
        entry = lower_keys(entry)
        appid = int(entry.get("appid") or 0) & 0xFFFFFFFF
        exe = str(entry.get("exe") or "").strip().strip('"')
        name = str(entry.get("appname") or "")
        if not appid or str(entry.get("ishidden") or 0) == "1":
            continue
        result.append({
            "appid": str(appid), "gameid": str((appid << 32) | 0x02000000), "name": name, "exe": exe,
            "dir": str(entry.get("startdir") or "").strip().strip('"'), "lastPlayed": int(entry.get("lastplaytime") or 0),
        })
    return result


def first_file(folder, names):
    """A file of one of `names` in `folder` or a folder below it (Steam keeps
    newer art in hashed subfolders)."""
    if not os.path.isdir(folder):
        return ""
    for name in names:
        path = os.path.join(folder, name)
        if os.path.isfile(path):
            return path
    try:
        subs = [os.path.join(folder, sub) for sub in os.listdir(folder)]
    except OSError:
        return ""
    for name in names:
        for sub in subs:
            path = os.path.join(sub, name)
            if os.path.isfile(path):
                return path
    return ""


def steam_art(root, appid):
    """What Steam's library cache holds of an app."""
    folder = os.path.join(root, "appcache/librarycache", str(appid))
    return {
        "cover": first_file(folder, ["library_600x900_2x.jpg", "library_600x900.jpg", "library_capsule.jpg"]),
        "hero": first_file(folder, ["library_hero_2x.jpg", "library_hero.jpg"]),
        "logo": first_file(folder, ["logo_2x.png", "logo.png"]),
        "header": first_file(folder, ["header.jpg", "library_header.jpg"]),
    }


def grid_art(root, account, appid):
    """Custom art the user gave a shortcut in Steam."""
    folder = os.path.join(root, "userdata", account, "config/grid")
    found = {}
    for kind, stem in (("cover", f"{appid}p"), ("hero", f"{appid}_hero"), ("logo", f"{appid}_logo"), ("header", f"{appid}")):
        for ext in (".png", ".jpg", ".jpeg", ".webp"):
            path = os.path.join(folder, stem + ext)
            if os.path.isfile(path):
                found[kind] = path
                break
    return found


def cached_art(key):
    folder = ART / safe(key)
    found = {}
    for kind in ART_KINDS:
        for ext in (".jpg", ".png", ".webp"):
            path = folder / (kind + ext)
            if path.is_file() and path.stat().st_size > 0:
                found[kind] = str(path)
                break
    return found


def safe(text):
    return re.sub(r"[^A-Za-z0-9._-]+", "_", str(text))


# ── names ──────────────────────────────────────────────────────────────────
def normal(name):
    name = re.sub(r"[™®©]", "", name.lower())
    name = re.sub(r"[^a-z0-9]+", " ", name)
    return re.sub(r"\s+", " ", name).strip()


def pretty(name):
    """tiny-glade.exe → Tiny Glade"""
    name = re.sub(r"\.(exe|bat|cmd|sh|x86_64|appimage)$", "", name, flags=re.I)
    name = re.sub(r"[_\-.]+", " ", name)
    # DragonAgeInquisition, but not PowerWash Simulator
    if " " not in name.strip():
        name = re.sub(r"(?<=[a-z])(?=[A-Z])", " ", name)
    name = re.sub(r"\s+", " ", name).strip()
    return name[:1].upper() + name[1:] if name.islower() else name


def guess_name(path):
    """The name of the game a program belongs to: its folder, unless that
    says nothing (Binaries/Win64), else the program."""
    parts = Path(path).parent.parts
    for part in reversed(parts):
        if part.lower() not in GENERIC and not re.fullmatch(r"[a-z]:|/|mnt|home|games|non-steam|steam", part.lower()):
            folder = part
            break
    else:
        folder = ""
    exe = pretty(Path(path).name)
    if not folder:
        return exe
    # "Dragon Age/Dragon Age II/bin_ship" → "Dragon Age II"; a folder that is
    # just the program's name is fine too
    return pretty(folder) if len(folder) > 2 else exe


def guess_runner(path):
    if WINDOWS.search(path):
        return "proton" if windows.protons() else ("wine" if shutil.which("wine") else "proton")
    return "native"


def similarity(a, b):
    a, b = normal(a), normal(b)
    if not a or not b:
        return 0
    if a == b:
        return 1
    ratio = difflib.SequenceMatcher(None, a, b).ratio()
    if a.startswith(b) or b.startswith(a):
        ratio = max(ratio, 0.8)
    # "Morrowind" is "The Elder Scrolls III: Morrowind GOTY"
    elif min(len(a), len(b)) >= 6 and (f" {a} " in f" {b} " or f" {b} " in f" {a} "):
        ratio = max(ratio, 0.74)
    return ratio


# ── fetching ───────────────────────────────────────────────────────────────
def get(url, timeout=12, headers=None):
    request = urllib.request.Request(url, headers={"User-Agent": AGENT, **(headers or {})})
    with urllib.request.urlopen(request, timeout=timeout) as response:
        return response.read()


def get_json(url, timeout=12, headers=None):
    return json.loads(get(url, timeout, headers).decode("utf-8", "replace"))


def download(url, target):
    """Fetches `url` into `target` (atomically); True when it is there."""
    try:
        data = get(url, 20)
    except Exception:
        return False
    if len(data) < 512:
        return False
    target.parent.mkdir(parents=True, exist_ok=True)
    temporary = target.with_suffix(target.suffix + ".part")
    temporary.write_bytes(data)
    os.replace(temporary, target)
    return True


def store_search(term, limit=8):
    """Steam's store search: [{appid, name}], the best first, without
    soundtracks and demos unless asked for."""
    query = urllib.parse.urlencode({"term": term, "l": "english", "cc": "US"})
    try:
        items = get_json(f"https://store.steampowered.com/api/storesearch/?{query}").get("items", [])
    except Exception:
        return []
    wants_noise = bool(NOISE.search(term))
    found = []
    for item in items:
        if item.get("type") != "app" or (not wants_noise and NOISE.search(item.get("name", ""))):
            continue
        found.append({"appid": str(item["id"]), "name": item.get("name", "")})
    return found[:limit]


def store_assets(appids):
    """The library pictures Steam's store has for apps: {appid: {cover, hero, logo, header}} as URLs."""
    if not appids:
        return {}
    payload = {"ids": [{"appid": int(appid)} for appid in appids], "context": {"language": "english", "country_code": "US"},
               "data_request": {"include_assets": True}}
    url = "https://api.steampowered.com/IStoreBrowseService/GetItems/v1/?" + urllib.parse.urlencode({"input_json": json.dumps(payload)})
    try:
        items = get_json(url).get("response", {}).get("store_items", [])
    except Exception:
        items = []
    result = {}
    for item in items:
        appid = str(item.get("appid") or item.get("id") or "")
        assets = item.get("assets") or {}
        pattern = assets.get("asset_url_format", "")
        if not appid or not pattern:
            continue

        def url_of(*names):
            for name in names:
                if assets.get(name):
                    return ASSETS + pattern.replace("${FILENAME}", assets[name])
            return ""
        result[appid] = {
            "cover": url_of("library_capsule_2x", "library_capsule"),
            "hero": url_of("library_hero_2x", "library_hero"),
            "logo": url_of("library_logo_2x", "library_logo") or f"{CDN}{appid}/logo.png",
            "header": url_of("header_2x", "header"),
            "name": item.get("name", ""),
        }
    for appid in appids:
        result.setdefault(str(appid), {"cover": f"{CDN}{appid}/library_600x900_2x.jpg", "hero": f"{CDN}{appid}/library_hero.jpg",
                                       "logo": f"{CDN}{appid}/logo.png", "header": f"{CDN}{appid}/header.jpg", "name": ""})
    return result


# ── SteamGridDB (optional, needs a key) ────────────────────────────────────
def sgdb_key():
    # the keyring is asked only when a key was kept: without one it may hang
    if not load().get("gridKey") or not shutil.which("secret-tool"):
        return ""
    try:
        return subprocess.run(["secret-tool", "lookup", "service", "pshell-steamgriddb"], capture_output=True, text=True, timeout=5).stdout.strip()
    except (OSError, subprocess.SubprocessError):
        return ""


def sgdb(path, key):
    return get_json(f"https://www.steamgriddb.com/api/v2/{path}", headers={"Authorization": f"Bearer {key}"})


def sgdb_search(term, key, limit=4):
    try:
        games = sgdb(f"search/autocomplete/{urllib.parse.quote(term)}", key).get("data", [])[:limit]
    except Exception:
        return []

    def pictures(game):
        found = {"id": f"sgdb:{game['id']}", "name": game.get("name", ""), "source": "SteamGridDB"}
        for kind, path in (("cover", f"grids/game/{game['id']}?dimensions=600x900,342x482,660x930"),
                           ("hero", f"heroes/game/{game['id']}"), ("logo", f"logos/game/{game['id']}")):
            try:
                data = sgdb(path, key).get("data", [])
                found[kind] = data[0]["url"] if data else ""
            except Exception:
                found[kind] = ""
        return found
    with concurrent.futures.ThreadPoolExecutor(4) as pool:
        return [entry for entry in pool.map(pictures, games) if entry.get("cover")]


# ── art ────────────────────────────────────────────────────────────────────
def art_urls(art):
    """Where the pictures of an art choice ("steam:<appid>", "sgdb:<id>") are."""
    if not art or art == "none":
        return {}
    kind, _, ident = art.partition(":")
    if kind == "steam":
        return store_assets([ident]).get(ident, {})
    if kind == "sgdb":
        key = sgdb_key()
        if not key:
            return {}
        found = {}
        for name, path in (("cover", f"grids/game/{ident}?dimensions=600x900,342x482,660x930"), ("hero", f"heroes/game/{ident}"), ("logo", f"logos/game/{ident}")):
            try:
                data = sgdb(path, key).get("data", [])
                found[name] = data[0]["url"] if data else ""
            except Exception:
                found[name] = ""
        return found
    return {}


def fetch_art(key, urls, kinds=ART_KINDS):
    """Downloads what `urls` has into the cache of `key`; returns what is there."""
    folder = ART / safe(key)
    have = cached_art(key)
    jobs = []
    for kind in kinds:
        url = urls.get(kind)
        if not url or kind in have:
            continue
        ext = ".png" if kind == "logo" or url.lower().split("?")[0].endswith(".png") else ".jpg"
        jobs.append((kind, url, folder / (kind + ext)))
    with concurrent.futures.ThreadPoolExecutor(4) as pool:
        list(pool.map(lambda job: download(job[1], job[2]), jobs))
    return cached_art(key)


def drop_art(key):
    shutil.rmtree(ART / safe(key), ignore_errors=True)


def auto_art(name):
    """The store's game for a name when it is clearly that one."""
    best, score = None, 0
    for entry in store_search(name, 5):
        value = similarity(name, entry["name"])
        if value > score:
            best, score = entry, value
    return f"steam:{best['appid']}" if best and score >= 0.72 else ""


# ── genres ─────────────────────────────────────────────────────────────────
GENRES = CACHE / "genres.json"
# what Steam's store calls a genre but says nothing about the game
NO_GENRE = {"indie", "free to play", "free-to-play", "early access", "massively multiplayer", "utilities", "education",
            "software training", "design & illustration", "animation & modeling", "audio production", "video production",
            "photo editing", "web publishing", "game development", "accounting", "movie", "documentary", "episodic",
            "short", "tutorial", "360 video", "violent", "gore", "nudity", "sexual content"}
# a store answer that had nothing is asked again after this
GENRES_RETRY = 7 * 86400


def store_appid(game, kept=None):
    """The store's app of a game: its own, the one its pictures came from, or
    the one its name found (kept as `store`)."""
    if game["kind"] == "steam":
        return game["appid"]
    choice = game.get("artChoice") or ""
    if choice.startswith("steam:"):
        return choice[6:]
    own = (kept if kept is not None else load()["games"]).get(game["id"], {})
    return own.get("store") or ""


def genres_cache():
    try:
        return json.loads(GENRES.read_text())
    except (OSError, ValueError):
        return {}


def genres_of(appid, cache):
    entry = cache.get(str(appid)) if appid else None
    return list(entry.get("genres") or []) if isinstance(entry, dict) else []


# Steam's store categories that say how a game is played together
COOP = {38: "online", 48: "lan", 9: "coop", 39: "local", 24: "local"}


def coop_of(appid, cache):
    """How the game is played together ["online", "lan", "coop", "local"], None
    while the store was not asked for it."""
    entry = cache.get(str(appid)) if appid else None
    if not isinstance(entry, dict) or "cats" not in entry:
        return None
    return sorted({COOP[cat] for cat in entry["cats"] if cat in COOP})


def store_genres(appid):
    """([genre, …], [category id, …]) from Steam's store, None when it did not answer."""
    query = urllib.parse.urlencode({"appids": appid, "l": "english", "filters": "genres,categories"})
    try:
        answer = get_json(f"https://store.steampowered.com/api/appdetails?{query}").get(str(appid)) or {}
    except Exception:
        return None
    if not answer.get("success"):
        return [], []
    found = []
    data = answer.get("data") or {}
    for genre in data.get("genres") or []:
        name = str(genre.get("description") or "").strip()
        if name and name.lower() not in NO_GENRE and name not in found:
            found.append(name)
    cats = sorted({int(cat["id"]) for cat in data.get("categories") or [] if str(cat.get("id", "")).isdigit()})
    return found, cats


def cmd_genres(_args):
    library = collect()["games"]
    cache = genres_cache()
    kept = load()["games"]
    now = int(time.time())
    todo = []
    for game in library:
        appid = store_appid(game, kept)
        if not appid:
            own = kept.get(game["id"], {})
            if now - int(own.get("storeTried") or 0) < GENRES_RETRY:
                continue
            match = auto_art(game["name"])
            with Store() as data:
                own = data["games"].setdefault(game["id"], {})
                if match:
                    own["store"] = appid = match[6:]
                    own.pop("storeTried", None)
                else:
                    own["storeTried"] = now
            if not appid:
                continue
        entry = cache.get(appid)
        if isinstance(entry, dict) and "cats" in entry and (entry.get("genres") or now - int(entry.get("at") or 0) < GENRES_RETRY):
            continue
        todo.append((game["id"], appid))

    def work(item):
        game_id, appid = item
        return game_id, appid, store_genres(appid)

    with concurrent.futures.ThreadPoolExecutor(4) as pool:
        for game_id, appid, answer in pool.map(work, todo):
            if answer is None:
                continue
            cache[appid] = {"genres": answer[0], "cats": answer[1], "at": now}
            out({"id": game_id, "genres": answer[0], "coop": coop_of(appid, cache)})
    if todo:
        CACHE.mkdir(parents=True, exist_ok=True)
        temporary = GENRES.with_suffix(".tmp")
        temporary.write_text(json.dumps(cache, indent="\t", ensure_ascii=False) + "\n")
        os.replace(temporary, GENRES)
    out({"done": True})


# ── the user's shelves ─────────────────────────────────────────────────────
def cmd_shelves(args):
    wanted = json.loads(args[0]) if args else []
    shelves = []
    for shelf in wanted if isinstance(wanted, list) else []:
        if not isinstance(shelf, dict) or not str(shelf.get("name") or "").strip():
            continue
        games = []
        for game_id in shelf.get("games") or []:
            if isinstance(game_id, str) and game_id not in games:
                games.append(game_id)
        shelves.append({"id": str(shelf.get("id") or uuid.uuid4().hex[:8]), "name": str(shelf["name"]).strip(), "games": games})
    with Store() as data:
        data["shelves"] = shelves
    out({"shelves": shelves})


# ── a game's colours ───────────────────────────────────────────────────────
COLORS = CACHE / "colors.json"


def palette_of(path):
    """The colours of a picture: {accent, deep} as #rrggbb – accent a vivid
    one that reads on dark (the game's own light), deep a dark one of its
    mood – or None (no PIL, no picture, nothing but greys)."""
    import colorsys
    try:
        from PIL import Image
        image = Image.open(path).convert("RGB")
    except Exception:  # noqa: BLE001 – no PIL or a broken picture
        return None
    image.thumbnail((64, 64))
    quantized = image.quantize(colors=8, method=Image.Quantize.MEDIANCUT)
    raw = quantized.getpalette()[:24]
    counts = sorted(quantized.getcolors() or [], reverse=True)
    total = sum(count for count, _ in counts) or 1
    swatches = []
    for count, index in counts:
        r, g, b = (value / 255 for value in raw[index * 3:index * 3 + 3])
        h, s, v = colorsys.rgb_to_hsv(r, g, b)
        swatches.append((count / total, h, s, v))
    if not swatches:
        return None

    def hex_of(h, s, v):
        r, g, b = colorsys.hsv_to_rgb(h, s, v)
        return "#%02x%02x%02x" % (round(r * 255), round(g * 255), round(b * 255))

    # the accent: colourful and bright enough, weighed by how much of it there is
    lively = [(share * (s ** 1.3) * (0.35 + v), h, s, v) for share, h, s, v in swatches if s > 0.22 and v > 0.25]
    if not lively:
        return None
    _, h, s, v = max(lively)
    accent = hex_of(h, min(0.85, max(0.5, s)), min(0.95, max(0.78, v)))
    # the mood: the most of the picture that has a colour, kept dark
    moody = [entry for entry in swatches if entry[2] > 0.12] or swatches
    _, dh, ds, _ = max(moody)
    deep = hex_of(dh, min(0.75, max(0.35, ds)), 0.2)
    return {"accent": accent, "deep": deep}


def colors_for(games):
    """Each game's colours, from its cover (else hero, header), kept by picture."""
    try:
        cache = json.loads(COLORS.read_text())
    except (OSError, ValueError):
        cache = {}
    changed = False
    for game in games:
        art = game.get("art") or {}
        path = art.get("cover") or art.get("hero") or art.get("header") or ""
        if not path or not os.path.exists(path):
            continue
        stamp = f"{os.path.getmtime(path):.0f}"
        entry = cache.get(path)
        if not entry or entry.get("at") != stamp:
            entry = {"at": stamp, "colors": palette_of(path)}
            cache[path] = entry
            changed = True
        if entry.get("colors"):
            game["colors"] = entry["colors"]
    if changed:
        try:
            COLORS.parent.mkdir(parents=True, exist_ok=True)
            COLORS.write_text(json.dumps(cache))
        except OSError:
            pass


# ── the library ────────────────────────────────────────────────────────────
def _mounts():
    try:
        with open("/proc/self/mounts") as file:
            return [line.split()[1].replace("\\040", " ") for line in file]
    except OSError:
        return ["/"]


def gone(path):
    """The program is no longer there, and the drive it was on is: a drive
    unmounted, asleep or freed for the VM says nothing about it."""
    if not path or os.path.exists(path):
        return False
    path = os.path.abspath(path)
    mount = max((each for each in _mounts() if path == each or path.startswith(each.rstrip("/") + "/")), key=len, default="/")
    if mount == "/" and path.startswith(("/mnt/", "/media/", "/run/media/")):
        return False
    try:
        with os.scandir(mount) as entries:
            if not any(True for _ in entries):
                return False
    except OSError:
        return False
    return True


def forget(data, game_ids):
    """A game out of the library: its own entry, its settings, its shelves;
    one of Steam's non-Steam games stays in Steam."""
    for game_id in game_ids:
        data["custom"] = [entry for entry in data["custom"] if entry["id"] != game_id]
        data["games"].pop(game_id, None)
        if game_id.startswith("shortcut:") and game_id not in data.setdefault("dropped", []):
            data["dropped"].append(game_id)
        for shelf in data.get("shelves") or []:
            shelf["games"] = [each for each in shelf.get("games") or [] if each != game_id]
        drop_art(game_id)


def collect():
    data = load()
    # programs that are gone leave the library by themselves
    vanished = [entry["id"] for entry in data["custom"] if gone(entry.get("exe", ""))]
    if vanished:
        with Store() as stored:
            forget(stored, vanished)
        data = load()
    dropped = set(data.get("dropped") or [])
    kept = data["games"]
    root = windows.steam_root()
    account = windows.steam_account(root) if root else ""
    games = []
    times = playtimes(root, account) if root else {}
    sessions = load_sessions()

    def merged(game):
        own = kept.get(game["id"], {})
        if own.get("name"):
            game["name"] = own["name"]
        game["favorite"] = bool(own.get("favorite"))
        game["hidden"] = bool(own.get("hidden"))
        game["lastPlayed"] = max(int(game.get("lastPlayed") or 0), int(own.get("lastPlayed") or 0))
        game["playtime"] = int(game.get("playtime") or 0) + int(own.get("playtime") or 0)
        # what the shell saw running counts too (a game Steam keeps no time
        # for, a non-Steam game started in Steam, a watcher that was killed)
        played = sessions_of(game, sessions)
        seen = sum(end - start for start, end in played) // 60
        game["playtime"] = max(game["playtime"], seen)
        week_ago = time.time() - 7 * 86400
        game["week"] = round(sum(max(0, end - max(start, week_ago)) for start, end in played) / 60)
        if played:
            game["lastPlayed"] = max(game["lastPlayed"], played[-1][1])
        game["artChoice"] = own.get("art", "")
        # what the user picked wins over Steam's pictures
        if own.get("art"):
            picked = cached_art(game["id"])
            if picked:
                game["art"] = {**game.get("art", {}), **picked}
        return game

    owned_exes = {}
    for entry in data["custom"]:
        owned_exes[os.path.realpath(entry.get("exe", ""))] = entry

    if root:
        for app in steam_apps(root):
            minutes, last = times.get(app["appid"], (0, 0))
            art = steam_art(root, app["appid"])
            missing = {kind: path for kind, path in cached_art(f"steam:{app['appid']}").items() if not art.get(kind)}
            games.append(merged({
                "id": f"steam:{app['appid']}", "kind": "steam", "name": app["name"], "appid": app["appid"],
                "gameid": app["appid"], "dir": app["dir"], "size": app["size"], "updating": app["updating"],
                "lastPlayed": max(app["lastPlayed"], last), "playtime": minutes, "art": {**art, **missing},
                "runner": "steam",
            }))
        for shortcut in shortcuts(root, account):
            exe = os.path.realpath(shortcut["exe"]) if shortcut["exe"] else ""
            own = owned_exes.get(exe)
            if own is not None:
                own["_steam"] = shortcut
                continue
            name = shortcut["name"]
            if WINDOWS.search(name) or name.lower() == Path(shortcut["exe"]).name.lower():
                name = guess_name(shortcut["exe"]) or pretty(name)
            game_id = f"shortcut:{shortcut['appid']}"
            if game_id in dropped or gone(shortcut["exe"]):
                continue
            minutes, last = shortcut_time(times, shortcut["appid"])
            art = {**cached_art(game_id), **grid_art(root, account, shortcut["appid"])}
            games.append(merged({
                "id": game_id, "kind": "shortcut", "name": name, "appid": shortcut["appid"], "gameid": shortcut["gameid"],
                "exe": shortcut["exe"], "dir": shortcut["dir"], "lastPlayed": max(shortcut["lastPlayed"], last), "playtime": minutes, "art": art,
                "runner": "steam", "windows": bool(WINDOWS.search(shortcut["exe"])),
            }))

    for entry in data["custom"]:
        steam = entry.pop("_steam", None)
        game_id = entry["id"]
        art = cached_art(game_id)
        steam_minutes, steam_last = shortcut_time(times, steam["appid"]) if steam else (0, 0)
        if steam and root:
            art = {**art, **grid_art(root, account, steam["appid"])}
        games.append(merged({
            "id": game_id, "kind": "custom", "name": entry.get("name") or guess_name(entry.get("exe", "")),
            "exe": entry.get("exe", ""), "dir": os.path.dirname(entry.get("exe", "")), "args": entry.get("args", ""),
            "runner": entry.get("runner") or guess_runner(entry.get("exe", "")), "added": entry.get("added", 0),
            "gameid": steam["gameid"] if steam else entry.get("gameid", ""), "inSteam": bool(steam),
            "steamAppid": steam["appid"] if steam else "", "playtime": steam_minutes,
            "lastPlayed": max(int(entry.get("lastPlayed") or 0), int(steam["lastPlayed"]) if steam else 0, steam_last),
            "art": art, "missing": not os.path.exists(entry.get("exe", "")), "windows": bool(WINDOWS.search(entry.get("exe", ""))),
        }))

    # the Proton Steam runs each with, when one is set for it
    tools = windows.tool_mapping(root) if root else {}
    runner_list = windows.runners()["runners"]
    for game in games:
        appid = game.get("steamAppid") or (game.get("appid") if game["kind"] in ("steam", "shortcut") else "")
        game["tool"] = tools.get(str(appid), "") if appid else ""
        # what ProtonDB's reports favour, for the Proton menu
        best = protondb.recommend(store_appid(game, kept), runner_list, steam=True) if game["kind"] in ("steam", "shortcut") else None
        game["protonDb"] = {"tool": best["tool"], "label": best["label"]} if best else None
    colors_for(games)
    genres = genres_cache()
    for game in games:
        game["genres"] = genres_of(store_appid(game, kept), genres)
        game["coop"] = coop_of(store_appid(game, kept), genres)
        game.setdefault("art", {})
        game["needsArt"] = not game["art"].get("cover") and game.get("artChoice") != "none"
    return {
        "steam": bool(root) and bool(shutil.which("steam")), "steamRunning": windows.steam_running() if root else False,
        "games": games, "runners": windows.runners()["runners"], "gridKey": bool(data.get("gridKey")),
        "shelves": data.get("shelves") or [],
    }


def cmd_list(_args):
    library = collect()
    try:
        write_export(library, ask=False)
    except Exception:  # noqa: BLE001 – the phone's copy is no reason to fail the list
        pass
    out(library)


def cmd_art(args):
    """Fetches what is missing, a line per game that got something."""
    library = collect()["games"]
    wanted = set(args)
    todo = [game for game in library if (not wanted or game["id"] in wanted) and (game["needsArt"] or not game["art"].get("hero") or not game["art"].get("logo"))]
    with Store() as data:
        kept = data["games"]
        choices = {}
        for game in todo:
            choice = kept.get(game["id"], {}).get("art", "")
            if not choice and game["kind"] == "steam":
                choice = f"steam:{game['appid']}"
            choices[game["id"]] = choice
    now = int(time.time())

    def tried(game_id):
        with Store() as data:
            data["games"].setdefault(game_id, {})["artTried"] = now

    def work(game):
        choice = choices.get(game["id"], "")
        if choice == "none":
            return None
        # what found nothing is asked again a week later
        if not wanted and now - int(load()["games"].get(game["id"], {}).get("artTried") or 0) < 7 * 86400:
            return None
        if not choice:
            choice = auto_art(game["name"])
            with Store() as data:
                own = data["games"].setdefault(game["id"], {})
                if choice:
                    own["art"] = choice
                else:
                    own["artTried"] = now
            if not choice:
                return None
        kinds = [kind for kind in ART_KINDS if not game["art"].get(kind)]
        if not kinds:
            return None
        before = cached_art(game["id"])
        found = fetch_art(game["id"], art_urls(choice), kinds)
        if found != before:
            return {"id": game["id"], "art": {**game["art"], **found}, "artChoice": choice}
        tried(game["id"])
        return None

    with concurrent.futures.ThreadPoolExecutor(6) as pool:
        for result in pool.map(work, todo):
            if result:
                out(result)
    out({"done": True})


def cmd_search(args):
    term = " ".join(args).strip()
    if not term:
        out({"results": []})
        return
    hits = store_search(term, 8)
    assets = store_assets([hit["appid"] for hit in hits])
    results = []
    for hit in hits:
        urls = assets.get(hit["appid"], {})
        results.append({"id": f"steam:{hit['appid']}", "name": hit["name"], "source": "Steam", **{kind: urls.get(kind, "") for kind in ART_KINDS}})
    key = sgdb_key()
    if key:
        results += sgdb_search(term, key)
    results.sort(key=lambda entry: -similarity(term, entry["name"]) if similarity(term, entry["name"]) >= 0.95 else 0)

    # the covers are fetched here, so the sheet shows them at once
    def thumb(entry):
        url = entry.get("cover") or entry.get("header")
        if not url:
            return entry
        target = FOUND / (safe(entry["id"]) + (".png" if url.lower().split("?")[0].endswith(".png") else ".jpg"))
        if (target.is_file() and target.stat().st_size > 0) or download(url, target):
            entry["preview"] = str(target)
            entry["wide"] = not entry.get("cover")
        return entry
    with concurrent.futures.ThreadPoolExecutor(8) as pool:
        results = [entry for entry in pool.map(thumb, results) if entry.get("preview")]
    out({"query": term, "results": results})


def cmd_guess(args):
    path = args[0] if args else ""
    out({"name": guess_name(path), "runner": guess_runner(path), "windows": bool(WINDOWS.search(path))})


def apply_art(game_id, choice):
    """A new art choice: the old pictures go, the new ones come."""
    drop_art(game_id)
    if choice and choice != "none":
        fetch_art(game_id, art_urls(choice))


def cmd_add(args):
    request = json.loads(args[0])
    exe = os.path.realpath(os.path.expanduser(request.get("exe", "")))
    if not os.path.isfile(exe):
        fail("That program is not there")
    with Store() as data:
        for entry in data["custom"]:
            if os.path.realpath(entry.get("exe", "")) == exe:
                game_id = entry["id"]
                entry.update({key: request[key] for key in ("name", "runner", "args") if key in request})
                break
        else:
            game_id = f"custom:{uuid.uuid4().hex[:10]}"
            data["custom"].append({
                "id": game_id, "exe": exe, "name": request.get("name") or guess_name(exe),
                "runner": request.get("runner") or guess_runner(exe), "args": request.get("args", ""), "added": int(time.time()),
            })
        if "art" in request:
            data["games"].setdefault(game_id, {})["art"] = request["art"]
    if "art" in request:
        apply_art(game_id, request["art"])
    game = next((game for game in collect()["games"] if game["id"] == game_id), None)
    out({"game": game})


def cmd_update(args):
    request = json.loads(args[0])
    game_id = request.get("id", "")
    with Store() as data:
        own = data["games"].setdefault(game_id, {})
        for key in ("favorite", "hidden"):
            if key in request:
                own[key] = bool(request[key])
        if "name" in request:
            own.pop("name", None)
        custom = next((entry for entry in data["custom"] if entry["id"] == game_id), None)
        if custom is not None:
            for key in ("name", "runner", "args"):
                if key in request:
                    custom[key] = request[key]
        elif request.get("name"):
            own["name"] = request["name"]
        if "art" in request:
            own["art"] = request["art"]
            own.pop("artTried", None)
    if "art" in request:
        apply_art(game_id, request["art"])
    game = next((game for game in collect()["games"] if game["id"] == game_id), None)
    out({"game": game})


def cmd_remove(args):
    game_id = args[0]
    gone_too = []
    # one of the shell's that is in Steam as well would come back as Steam's
    entry = next((each for each in load()["custom"] if each["id"] == game_id), None)
    root = windows.steam_root() if entry else None
    if root:
        exe = os.path.realpath(entry.get("exe", ""))
        account = windows.steam_account(root)
        gone_too = [f"shortcut:{each['appid']}" for each in shortcuts(root, account) if each["exe"] and os.path.realpath(each["exe"]) == exe]
    with Store() as data:
        forget(data, [game_id] + gone_too)
    out({"removed": game_id})


# ── playing ────────────────────────────────────────────────────────────────
def find(game_id):
    game = next((game for game in collect()["games"] if game["id"] == game_id), None)
    if not game:
        fail("That game is gone")
    return game


def steam_url(gameid):
    return f"steam://rungameid/{gameid}"


def pads():
    """How many controllers are plugged in and on (each has a joystick node)."""
    try:
        with open("/proc/bus/input/devices") as file:
            text = file.read()
    except OSError:
        return -1
    count = 0
    for block in text.split("\n\n"):
        # the mouse daemon's virtual pad (game haptics) is not one
        if re.search(r"^H: Handlers=.*\bjs\d+", block, re.M) and "Pshell" not in block:
            count += 1
    return count


def cmd_launch(args):
    game = find(args[0])
    runner = args[1] if len(args) > 1 and args[1] else game.get("runner", "")
    if game["kind"] in ("steam", "shortcut") or (runner == "steam" and game.get("gameid")):
        if not shutil.which("steam"):
            fail("Steam is not installed")
        # a closed Steam can take the controller fix for its non-Steam games on the way
        if game["kind"] != "steam" and not windows.steam_running():
            try:
                windows.pads_to_games()
            except Exception:  # noqa: BLE001 – the game starts anyway
                pass
        subprocess.Popen(["steam", steam_url(game["gameid"])], stdin=subprocess.DEVNULL, stdout=subprocess.DEVNULL,
                         stderr=subprocess.DEVNULL, start_new_session=True)
        out({"via": "Steam", "id": game["id"], "pads": pads()})
        return
    exe = game.get("exe", "")
    if not os.path.isfile(exe):
        fail("The game's program is not there any more")
    # the game runs under a watcher that keeps its time
    watcher = subprocess.Popen([sys.executable, os.path.abspath(__file__), "_play", game["id"], runner or "auto"],
                               stdin=subprocess.DEVNULL, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, start_new_session=True)
    line = watcher.stdout.readline().decode("utf-8", "replace").strip()
    try:
        answer = json.loads(line)
    except ValueError:
        answer = {"error": "The game did not start"}
    if answer.get("error"):
        fail(answer["error"])
    out({"via": answer.get("via", ""), "id": game["id"], "pid": answer.get("pid"), "pads": pads()})


def unreal_target(exe):
    """An Unreal bootstrapper (the small Game.exe next to Engine/) only starts
    <Project>/Binaries/Win64/*-Shipping.exe and, failing that under Proton,
    claims the VC++ runtime is missing – so start the real one directly."""
    base = os.path.dirname(exe)
    try:
        if os.path.getsize(exe) > 8 * 1024 * 1024 or not os.path.isdir(os.path.join(base, "Engine")):
            return exe
        stem = os.path.splitext(os.path.basename(exe))[0].lower()
        found = []
        for project in os.listdir(base):
            win64 = os.path.join(base, project, "Binaries", "Win64")
            if project == "Engine" or not os.path.isdir(win64):
                continue
            found += [os.path.join(win64, name) for name in os.listdir(win64)
                      if re.fullmatch(r".+-win64-shipping\.exe", name, re.I)]
    except OSError:
        return exe
    found.sort(key=lambda path: not os.path.basename(path).lower().startswith(stem))
    return found[0] if found else exe


def cmd_play(args):
    """(the watcher) starts the game, waits for it and keeps the time it ran."""
    game_id, runner = args[0], args[1] if len(args) > 1 else "auto"
    game = find(game_id)
    exe = game["exe"]
    try:
        if game.get("windows") or runner in ("wine", "proton") or runner.startswith("proton:"):
            if runner in ("native", "steam", ""):
                runner = "auto"
            exe = unreal_target(exe)
            command, env, via = windows.prepare(exe, runner, prefix=safe(game_id.split(":", 1)[-1]))
        else:
            if not os.access(exe, os.X_OK) and not exe.endswith(".sh"):
                os.chmod(exe, os.stat(exe).st_mode | 0o100)
            command, env, via = ([exe] if not exe.endswith(".sh") else ["sh", exe]), windows.clean_env(), "Linux"
        if game.get("args"):
            import shlex
            command += shlex.split(game["args"])
        command = feral.wrap(command)
        LOG.parent.mkdir(parents=True, exist_ok=True)
        log = open(LOG, "ab")
        log.write(f"\n=== {time.strftime('%F %T')} {game['name']}: {' '.join(command)}\n".encode())
        log.flush()
        process = subprocess.Popen(command, cwd=os.path.dirname(exe), env=env, stdin=subprocess.DEVNULL, stdout=log, stderr=log)
    except Exception as error:  # noqa: BLE001 – any failure is the answer
        out({"error": str(error)})
        return
    RUNNING.mkdir(parents=True, exist_ok=True)
    marker = RUNNING / (safe(game_id) + ".json")
    started = int(time.time())
    marker.write_text(json.dumps({"id": game_id, "pid": os.getpid(), "started": started, "name": game["name"]}))
    out({"via": via, "pid": process.pid})
    sys.stdout.close()
    with Store() as data:
        data["games"].setdefault(game_id, {})["lastPlayed"] = started
    process.wait()
    # Proton's own wine processes may outlive the launcher; the time counts
    # until the launcher is gone, which is when the game's window closed
    minutes = max(0, int(time.time()) - started) // 60
    with Store() as data:
        own = data["games"].setdefault(game_id, {})
        own["playtime"] = int(own.get("playtime") or 0) + minutes
        own["lastPlayed"] = int(time.time())
    marker.unlink(missing_ok=True)
    if keep_session(game_id, started, int(time.time())):
        try:
            write_export()
        except Exception:  # noqa: BLE001
            pass


def cmd_running(_args):
    import games_stop
    running = set()
    since = {}
    procs = games_stop.table()
    # Steam starts each game under its reaper: `reaper SteamLaunch AppId=<id> …`
    for pid, proc in procs.items():
        parts = proc["parts"]
        if len(parts) > 2 and parts[0].endswith("reaper") and "SteamLaunch" in parts:
            for part in parts:
                if part.startswith("AppId="):
                    appid = part[6:]
                    for key in (f"steam:{appid}", f"shortcut:{appid}"):
                        running.add(key)
                        since[key] = min(since.get(key, proc["start"]), proc["start"])
    if RUNNING.is_dir():
        for marker in RUNNING.glob("*.json"):
            try:
                entry = json.loads(marker.read_text())
                os.kill(int(entry["pid"]), 0)
                running.add(entry["id"])
                if isinstance(entry.get("started"), (int, float)):
                    since[entry["id"]] = entry["started"]
            except (OSError, ValueError, KeyError):
                marker.unlink(missing_ok=True)
    # a custom game in Steam runs as its shortcut
    data = load()
    root = windows.steam_root()
    if root:
        account = windows.steam_account(root)
        exes = {os.path.realpath(entry.get("exe", "")): entry["id"] for entry in data["custom"]}
        for shortcut in shortcuts(root, account):
            own = exes.get(os.path.realpath(shortcut["exe"])) if shortcut["exe"] else None
            if own and f"shortcut:{shortcut['appid']}" in running:
                running.add(own)
                since.setdefault(own, since.get(f"shortcut:{shortcut['appid']}", 0))
    out({"running": sorted(running), "since": {key: int(since[key]) for key in sorted(since) if key in running}})


def markers():
    found = []
    if RUNNING.is_dir():
        for marker in RUNNING.glob("*.json"):
            try:
                found.append(json.loads(marker.read_text()))
            except (OSError, ValueError):
                continue
    return found


def cmd_stop(args):
    """Ends a game that runs: {running, since, closed, ended, terminated, killed, left, kept}."""
    import games_stop
    if not args or not args[0]:
        fail("Which game?")
    game_id = args[0]
    steam_appid = ""
    if not game_id.startswith(("steam:", "shortcut:")):
        game = next((game for game in collect()["games"] if game["id"] == game_id), None)
        steam_appid = (game or {}).get("steamAppid") or ""
    appids = games_stop.appids_of(game_id, steam_appid)
    found = markers()
    watched = any(entry.get("id") == game_id for entry in found)
    report = games_stop.stop(game_id, appids, found)
    report["kept"] = False
    # the watcher keeps its own session; one of Steam's is kept here (the
    # shell keeps it too when it saw it, the two are one session)
    if report["running"] and not watched and report["since"]:
        report["kept"] = keep_session(game_id, report["since"], int(time.time()))
        if report["kept"]:
            export_later()
    out(report)


# ── a game's landing page ──────────────────────────────────────────────────
def hltb_search(name):
    """HowLongToBeat's best match for a name: {id, name, main, plus, full (hours), image}
    or None. Their site asks for a token first (search/site/init), then takes
    the search; times come in seconds."""
    agent = "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Safari/537.36"
    headers = {"User-Agent": agent, "Referer": HLTB_SITE + "/", "Origin": HLTB_SITE}
    init = json.loads(urllib.request.urlopen(urllib.request.Request(
        f"{HLTB_SITE}/api/search/site/init?t={int(time.time() * 1000)}", headers=headers), timeout=10).read())
    words = re.sub(r"[™®©:]", " ", name).split()
    body = {
        "searchType": "games", "searchTerms": words, "searchPage": 1, "size": 8,
        "searchOptions": {
            "games": {"userId": 0, "platform": "", "sortCategory": "popular", "rangeCategory": "main",
                      "rangeTime": {"min": None, "max": None},
                      "gameplay": {"perspective": "", "flow": "", "genre": "", "difficulty": ""},
                      "rangeYear": {"min": "", "max": ""}, "modifier": ""},
            "users": {"sortCategory": "postcount"}, "lists": {"sortCategory": "follows"},
            "filter": "", "sort": 0, "randomizer": 0},
        "useCache": True,
    }
    body.update({key: value for key, value in init.items() if key != "token"})
    request = urllib.request.Request(f"{HLTB_SITE}/api/search/site", data=json.dumps(body).encode(),
                                     headers={**headers, "Content-Type": "application/json", "x-auth-token": init.get("token", "")})
    found = json.loads(urllib.request.urlopen(request, timeout=10).read()).get("data") or []
    best, score = None, 0.0
    for entry in found:
        candidate = similarity(name, entry.get("game_name") or "")
        if candidate > score:
            best, score = entry, candidate
    if not best or score < 0.55:
        return None
    hours = lambda seconds: round(int(seconds or 0) / 3600, 1)  # noqa: E731
    return {"id": best.get("game_id"), "name": best.get("game_name"), "main": hours(best.get("comp_main")),
            "plus": hours(best.get("comp_plus")), "full": hours(best.get("comp_100")),
            "image": f"{HLTB_SITE}/games/{best['game_image']}" if best.get("game_image") else "",
            "url": f"{HLTB_SITE}/game/{best.get('game_id')}"}


def time_to_beat(name, ask=True):
    """The cached answer for a name, asked anew when it is old (only what is
    cached without `ask`)."""
    key = normal(name)
    try:
        cache = json.loads(HLTB.read_text())
    except (OSError, ValueError):
        cache = {}
    entry = cache.get(key)
    now = time.time()
    if entry and (not ask or now - entry.get("at", 0) < (HLTB_KEEP if entry.get("found") else HLTB_RETRY)):
        return entry.get("found")
    if not ask:
        return None
    try:
        found = hltb_search(name)
    except Exception:  # noqa: BLE001 – offline or the site changed: keep what there was
        return entry.get("found") if entry else None
    cache[key] = {"at": int(now), "found": found}
    HLTB.parent.mkdir(parents=True, exist_ok=True)
    HLTB.write_text(json.dumps(cache))
    return found


def achievements(root, account, appid):
    """Steam's achievements of a game as its client keeps them (appcache/stats):
    {got, total, recent: [{name, desc, icon, time}]} or None."""
    import vdf
    folder = os.path.join(root, "appcache/stats")
    try:
        with open(os.path.join(folder, f"UserGameStatsSchema_{appid}.bin"), "rb") as file:
            schema = vdf.binary_load(file).get(str(appid), {}).get("stats", {})
    except (OSError, ValueError, SyntaxError):
        return None
    try:
        with open(os.path.join(folder, f"UserGameStats_{account}_{appid}.bin"), "rb") as file:
            mine = vdf.binary_load(file).get("cache", {})
    except (OSError, ValueError, SyntaxError):
        mine = {}
    got, total, unlocked = 0, 0, []
    for stat_id, stat in schema.items():
        if not isinstance(stat, dict) or str(stat.get("type")) not in ("ACHIEVEMENTS", "4"):
            continue
        bits = stat.get("bits") or {}
        own = mine.get(stat_id) or {}
        data = int(own.get("data") or 0)
        times = own.get("AchievementTimes") or {}
        for bit, info in bits.items():
            total += 1
            if not data >> int(bit) & 1:
                continue
            got += 1
            display = info.get("display") or {}
            icon = display.get("icon") or ""
            unlocked.append({
                "name": (display.get("name") or {}).get("english") or info.get("name", ""),
                "desc": (display.get("desc") or {}).get("english", ""),
                "icon": f"https://cdn.cloudflare.steamstatic.com/steamcommunity/public/images/apps/{appid}/{icon}" if icon else "",
                "time": int(times.get(bit) or 0),
            })
    if total == 0:
        return None
    unlocked.sort(key=lambda entry: -entry["time"])
    return {"got": got, "total": total, "recent": unlocked[:6]}


def load_sessions():
    try:
        return json.loads(SESSIONS.read_text())
    except (OSError, ValueError):
        return {}


def session_ids(game):
    """The ids a game's play was kept under: its own, and the shortcut it
    runs as when a game of here was added to Steam."""
    ids = [game["id"]]
    if game.get("steamAppid"):
        ids.append(f"shortcut:{game['steamAppid']}")
    return ids


def sessions_of(game, sessions):
    """A game's sessions [[from, to]] in order, the same play kept under two
    ids counted once."""
    spans = sorted(span for key in session_ids(game) for span in sessions.get(key, []))
    merged = []
    for start, end in spans:
        if merged and start <= merged[-1][1]:
            merged[-1][1] = max(merged[-1][1], end)
        else:
            merged.append([start, end])
    return merged


def keep_session(game_id, start, end):
    # a moment is no session (a launcher that closed at once)
    if end - start < 60:
        return False
    STATE.mkdir(parents=True, exist_ok=True)
    with open(STATE / ".games.lock", "w") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        sessions = load_sessions()
        own = sessions.setdefault(game_id, [])
        # the same play seen twice (the shell and games.py's watcher): one session
        for kept in own:
            if min(end, kept[1]) - max(start, kept[0]) > 0:
                kept[0], kept[1] = min(start, kept[0]), max(end, kept[1])
                break
        else:
            own.append([start, end])
        del own[:-400]
        temporary = SESSIONS.with_suffix(".tmp")
        temporary.write_text(json.dumps(sessions))
        os.replace(temporary, SESSIONS)
    return True


def cmd_session(args):
    kept = keep_session(args[0], int(float(args[1])), int(float(args[2])))
    if kept:
        export_later()
    out({"kept": kept})


# ── the phone's copy (docs/games-app.md) ───────────────────────────────────
def export_later():
    """A new export in a process of its own: the caller does not wait for collect()."""
    try:
        subprocess.Popen([sys.executable, os.path.abspath(__file__), "export"], stdin=subprocess.DEVNULL,
                         stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, start_new_session=True)
    except OSError:
        pass


def load_json(path, default):
    try:
        data = json.loads(Path(path).read_text())
        return data if isinstance(data, type(default)) else default
    except (OSError, ValueError):
        return default


def cdn_art(appid):
    """The pictures Steam's CDN has of a store app by their old fixed names
    (what is guessed while the store cannot be asked)."""
    if not str(appid or "").isdigit():
        return {}
    base = f"{ASSETS}steam/apps/{appid}/"
    return {"cover": base + "library_600x900.jpg", "hero": base + "library_hero.jpg", "header": base + "header.jpg"}


def store_items(appids):
    """Steam's store items of apps with their pictures ({appid: assets}), or
    None when the store did not answer. An app it does not know is left out."""
    found = {}
    appids = [str(appid) for appid in appids if str(appid).isdigit()]
    for start in range(0, len(appids), 50):
        payload = {"ids": [{"appid": int(appid)} for appid in appids[start:start + 50]],
                   "context": {"language": "english", "country_code": "US"}, "data_request": {"include_assets": True}}
        url = "https://api.steampowered.com/IStoreBrowseService/GetItems/v1/?" + urllib.parse.urlencode({"input_json": json.dumps(payload)})
        try:
            items = get_json(url).get("response", {}).get("store_items", [])
        except Exception:
            return None
        for item in items:
            appid = str(item.get("appid") or item.get("id") or "")
            if appid and appid != "0" and isinstance(item.get("assets"), dict):
                found[appid] = item["assets"]
    return found


def public_urls(assets):
    """The phone's pictures from a store item's assets: the 1x sizes first
    (a cover is 600×900, plenty for three a row), "" for what it lacks."""
    pattern = (assets or {}).get("asset_url_format", "")

    def url_of(*names):
        for name in names:
            if pattern and assets.get(name):
                return ASSETS + pattern.replace("${FILENAME}", assets[name])
        return ""
    return {"cover": url_of("library_capsule", "library_capsule_2x"), "hero": url_of("library_hero", "library_hero_2x"),
            "header": url_of("header", "header_2x")}


def public_stale(appids, now=None, kept=None):
    """The apps whose store addresses are not known or older than a week."""
    now = time.time() if now is None else now
    kept = load_json(PUBLIC_ART, {}) if kept is None else kept
    wanted = sorted({str(appid) for appid in appids if str(appid or "").isdigit()})
    return [appid for appid in wanted if not isinstance(kept.get(appid), dict) or now - kept[appid].get("at", 0) > PUBLIC_KEEP]


def public_art(appids, now=None, items=None, ask=True):
    """{appid: {cover, hero, header}}: the addresses Steam's store gives (kept
    a week in PUBLIC_ART; {} for an app it does not know, so no address that
    answers 404 goes to the phone), the old fixed names while it cannot be
    asked (or `ask` is off: what is kept then, however old)."""
    now = time.time() if now is None else now
    kept = load_json(PUBLIC_ART, {})
    wanted = sorted({str(appid) for appid in appids if str(appid or "").isdigit()})
    stale = public_stale(wanted, now, kept) if ask else []
    if stale:
        answer = (items or store_items)(stale)
        if answer is not None:
            for appid in stale:
                kept[appid] = {"at": int(now), **(public_urls(answer[appid]) if appid in answer else {})}
            try:
                PUBLIC_ART.parent.mkdir(parents=True, exist_ok=True)
                temporary = PUBLIC_ART.with_name(f".public-art.{os.getpid()}.tmp")
                temporary.write_text(json.dumps(kept))
                os.replace(temporary, PUBLIC_ART)
            except OSError:
                pass
    result = {}
    for appid in wanted:
        entry = kept.get(appid)
        if isinstance(entry, dict) and entry.get("at"):
            result[appid] = {kind: entry.get(kind, "") for kind in ("cover", "hero", "header")}
        else:
            result[appid] = cdn_art(appid)
    return result


def thumb_of(path):
    """A small JPEG of a picture as base64 (≤ THUMB_MAX), cut to the cover's
    2:3; "" without Pillow or a picture. Kept by the file's path, size and time."""
    try:
        st = os.stat(path)
    except (OSError, TypeError):
        return ""
    import hashlib
    key = hashlib.sha1(f"{path}|{st.st_size}|{st.st_mtime}|{THUMB_SIZE}".encode()).hexdigest()[:20]
    cached = THUMBS / f"{key}.b64"
    try:
        return cached.read_text()
    except OSError:
        pass
    try:
        import base64
        import io
        from PIL import Image
        image = Image.open(path).convert("RGB")
        width, height = image.size
        want = THUMB_SIZE[0] / THUMB_SIZE[1]
        if width / height > want:
            cut = int(height * want)
            image = image.crop(((width - cut) // 2, 0, (width - cut) // 2 + cut, height))
        else:
            cut = int(width / want)
            image = image.crop((0, (height - cut) // 2, width, (height - cut) // 2 + cut))
        image = image.resize(THUMB_SIZE, Image.LANCZOS)
        text = ""
        for quality in (75, 60, 45, 30):
            buffer = io.BytesIO()
            image.save(buffer, "JPEG", quality=quality, optimize=True)
            text = base64.b64encode(buffer.getvalue()).decode("ascii")
            if len(text) <= THUMB_MAX:
                break
        if len(text) > THUMB_MAX:
            return ""
    except Exception:
        return ""
    try:
        THUMBS.mkdir(parents=True, exist_ok=True)
        cached.write_text(text)
    except OSError:
        pass
    return text


def export_records(library, sessions, streamed, guides, host_name, kind, now, partydeck=False, kept=None, public=None, thumb=None):
    """The sync records of this PC's games: `pc:<host>` and `g:<host>:<id>`
    (pictures as Steam's public addresses – `public` {appid: urls} as
    public_art found them, else the old fixed names –, the PC's own ones
    through the link, `art` says which kinds it has; a game without a public
    cover carries `thumb`, a small cover made by `thumb(path)` from its own)."""
    kept = kept if kept is not None else {}
    since = now - EXPORT_DAYS * 86400
    marks = [(float(at), str(device)) for at, device in (streamed or []) if isinstance(at, (int, float))]
    records = {}
    count = 0
    for game in library.get("games", []):
        rid = f"g:{host_name}:{game['id']}"
        if len(rid) > 80:
            continue
        played = [span for span in sessions_of(game, sessions) if span[1] >= since][-EXPORT_SESSIONS:]
        spans = []
        for start, end in played:
            via = next((device for at, device in marks if start - 600 <= at <= end), "")
            spans.append([int(start), int(end), via])
        choice = game.get("artChoice") or ""
        appid = store_appid(game, kept) if not choice or choice.startswith("steam:") else ""
        urls = (public.get(str(appid)) if public is not None and appid else None) or cdn_art(appid)
        own = game.get("art") or {}
        local = sorted(kind_ for kind_, path in own.items() if kind_ in ("cover", "hero", "header") and path)
        small = ""
        if thumb and not urls.get("cover"):
            source = own.get("cover") or own.get("header") or own.get("hero")
            small = thumb(source) if source else ""
        tabs = (guides.get(game["id"]) or {}).get("tabs") or []
        records[rid] = {
            "pc": host_name, "id": game["id"], "name": game.get("name") or "", "kind": game.get("kind") or "",
            "runner": game.get("runner") or "", "appid": str(appid or ""),
            "cover": urls.get("cover", ""), "hero": urls.get("hero", ""), "header": urls.get("header", ""), "art": local,
            **({"thumb": small} if small else {}),
            "playtime": int(game.get("playtime") or 0), "last": int(game.get("lastPlayed") or 0), "week": int(game.get("week") or 0),
            "installed": not game.get("missing", False), "coop": game.get("coop"), "favorite": bool(game.get("favorite")),
            "hidden": bool(game.get("hidden")), "genres": list(game.get("genres") or [])[:4], "sessions": spans,
            "guides": [{"url": str(tab.get("url") or ""), "title": str(tab.get("title") or "")[:140], "host": str(tab.get("host") or "")}
                       for tab in tabs[:8] if isinstance(tab, dict) and str(tab.get("url") or "").startswith(("http://", "https://"))],
        }
        count += 1
    records[f"pc:{host_name}"] = {"name": host_name, "kind": kind, "at": int(now), "steam": bool(library.get("steam")),
                                  "partydeck": bool(partydeck), "count": count}
    return records


def write_export(library=None, ask=True):
    """The phone's copy; `ask` off (the shell's list waits for it): Steam's
    store is not asked here, a new export in the background does it when an
    address is missing or old."""
    library = library if library is not None else collect()
    name = host.hostname().split(".")[0] or "pc"
    kind = "laptop" if "laptop" in (host.profile_name() or "").lower() else "pc"
    kept = load()["games"]
    appids = [store_appid(game, kept) for game in library.get("games", []) if not game.get("artChoice") or game["artChoice"].startswith("steam:")]
    records = export_records(library, load_sessions(), load_json(STREAMED, []), load_json(GUIDES, {}), name, kind, time.time(),
                             partydeck=bool(shutil.which("partydeck")), kept=kept, public=public_art(appids, ask=ask), thumb=thumb_of)
    EXPORT.parent.mkdir(parents=True, exist_ok=True)
    temporary = EXPORT.with_name(f".phone.{os.getpid()}.tmp")
    temporary.write_text(json.dumps({"host": name, "records": records}, ensure_ascii=False, separators=(",", ":")))
    os.replace(temporary, EXPORT)
    if not ask and public_stale(appids):
        export_later()
    return records


def cmd_export(_args):
    records = write_export()
    out({"export": str(EXPORT), "games": len(records) - 1})


def cmd_streamed(args):
    """A start of the game streamed to a phone ([at, device]), for its session."""
    device = re.sub(r"\s+", " ", args[1] if len(args) > 1 else "").strip()[:64]
    STATE.mkdir(parents=True, exist_ok=True)
    with open(STATE / ".games.lock", "w") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        marks = [mark for mark in load_json(STREAMED, []) if isinstance(mark, list) and len(mark) == 2
                 and time.time() - float(mark[0]) < EXPORT_DAYS * 86400]
        marks.append([int(time.time()), device or "phone"])
        temporary = STREAMED.with_suffix(".tmp")
        temporary.write_text(json.dumps(marks[-200:]))
        os.replace(temporary, STREAMED)
    out({"kept": args[0]})


def cmd_goal(args):
    game_id, goal = args[0], args[1] if len(args) > 1 else ""
    if goal not in ("", "main", "plus", "full", "done"):
        fail("main, plus, full or done")
    with Store() as data:
        own = data["games"].setdefault(game_id, {})
        if goal:
            own["goal"] = goal
        else:
            own.pop("goal", None)
    out({"goal": goal})


def cmd_stats(args):
    game = find(args[0])
    kept = load()["games"].get(game["id"], {})
    sessions = sessions_of(game, load_sessions())
    # the last four weeks, a day each, in minutes (local days, a day of a
    # clock change is 23 or 25 hours long)
    today = time.localtime()
    days = [0] * 28
    for index in range(28):
        day_start = time.mktime((today.tm_year, today.tm_mon, today.tm_mday - (27 - index), 0, 0, 0, 0, 0, -1))
        day_end = time.mktime((today.tm_year, today.tm_mon, today.tm_mday - (26 - index), 0, 0, 0, 0, 0, -1))
        for start, end in sessions:
            days[index] += max(0, min(end, day_end) - max(start, day_start)) / 60
    beat = time_to_beat(game["name"])
    trophies = None
    if game["kind"] == "steam":
        root = windows.steam_root()
        account = windows.steam_account(root) if root else ""
        if root and account:
            trophies = achievements(root, account, game["appid"])
    played = [end - start for start, end in sessions]
    out({
        "id": game["id"], "name": game["name"], "playtime": game.get("playtime", 0), "lastPlayed": game.get("lastPlayed", 0),
        "goal": kept.get("goal", ""), "days": [round(minutes) for minutes in days],
        "sessions": len(sessions), "longest": max(played) // 60 if played else 0,
        "average": sum(played) // len(played) // 60 if played else 0,
        "firstSeen": sessions[0][0] if sessions else 0, "week": game.get("week", 0),
        "hltb": beat, "achievements": trophies,
    })


def cmd_brief(_args):
    """How far along every game is, from what is at hand (no asking the
    net): {id: {goal, hltb, achievements: {got, total}}} for the covers."""
    library = collect()["games"]
    kept = load()["games"]
    root = windows.steam_root()
    account = windows.steam_account(root) if root else ""
    result = {}
    for game in library:
        trophies = achievements(root, account, game["appid"]) if game["kind"] == "steam" and root and account else None
        result[game["id"]] = {
            "goal": kept.get(game["id"], {}).get("goal", ""), "hltb": time_to_beat(game["name"], ask=False),
            "achievements": {"got": trophies["got"], "total": trophies["total"]} if trophies else None,
        }
    out({"brief": result})


def cmd_steam_add(args):
    game = find(args[0])
    if game["kind"] != "custom":
        fail("Only a game added here can be added to Steam")
    tools = windows.protons()
    tool = args[1] if len(args) > 1 and args[1] else ""
    if not tool and game.get("windows"):
        wanted = game.get("runner", "")
        if wanted.startswith("proton:"):
            tool = next((each["id"] for each in tools if each["path"] == wanted.split(":", 1)[1]), "")
        tool = tool or (tools[0]["id"] if tools else "")
    report = lambda text: out({"progress": text})  # noqa: E731
    try:
        result = windows.add_to_steam(game["exe"], game["name"], tool, report=report)
    except Exception as error:  # noqa: BLE001
        fail(error)
    # the pictures of here become the shortcut's in Steam
    root = windows.steam_root()
    account = windows.steam_account(root)
    grid = Path(root, "userdata", account, "config/grid")
    grid.mkdir(parents=True, exist_ok=True)
    appid = result["appid"]
    for kind, stem in (("cover", f"{appid}p"), ("hero", f"{appid}_hero"), ("logo", f"{appid}_logo"), ("header", f"{appid}")):
        source = game["art"].get(kind)
        if source and os.path.isfile(source):
            shutil.copyfile(source, grid / (stem + Path(source).suffix))
    with Store() as data:
        for entry in data["custom"]:
            if entry["id"] == game["id"]:
                entry["runner"] = "steam"
    out({"done": True, "gameid": result["gameid"], "restarted": result.get("restarted", False)})


def cmd_tool(args):
    game = find(args[0])
    tool = args[1] if len(args) > 1 else ""
    appid = game.get("steamAppid") or (game.get("appid") if game["kind"] in ("steam", "shortcut") else "")
    if not appid:
        fail("The game is not in Steam")
    # closing Steam would end a game it runs
    if subprocess.run(["pgrep", "-f", "SteamLaunch"], capture_output=True).returncode == 0:
        fail("A game runs in Steam – close it first")
    try:
        result = windows.set_tool(appid, tool, report=lambda text: out({"progress": text}))
    except Exception as error:  # noqa: BLE001
        fail(error)
    out({"done": True, "tool": tool, **result})


def cmd_protondb(args):
    """{runner, tool, label, tier, reports} for a store app or a name; the
    index is fetched in the background when it is old or missing."""
    what = args[0] if args else ""
    steam = len(args) > 1 and args[1] == "steam"
    appid = what[6:] if what.startswith("steam:") else (auto_art(what)[6:] if what else "")
    if protondb.stale():
        subprocess.Popen([sys.executable, os.path.abspath(__file__), "protondb-update"], stdin=subprocess.DEVNULL,
                         stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, start_new_session=True)
    if not appid.isdigit():
        out({"appid": ""})
        return
    best = protondb.recommend(appid, windows.runners()["runners"], steam=steam) or {}
    out({"appid": appid, "tier": protondb.tier(appid), **best})


def cmd_tiers(_args):
    library = collect()["games"]
    kept = load()["games"]
    appids = {}
    for game in library:
        # a program that runs as it is on Linux has no rating worth showing
        if game["kind"] == "custom" and not game.get("windows"):
            continue
        appid = str(store_appid(game, kept) or "")
        if appid.isdigit():
            appids[game["id"]] = appid
    by_id = lambda known: {game_id: known[appid] for game_id, appid in appids.items() if known.get(appid)}  # noqa: E731
    out({"tiers": by_id(protondb.cached_tiers(list(appids.values())))})
    out({"tiers": by_id(protondb.tiers(list(appids.values())))})


def cmd_protondb_update(_args):
    # one fetch at a time
    CACHE.mkdir(parents=True, exist_ok=True)
    with open(CACHE / ".protondb.lock", "w") as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except OSError:
            out({"busy": True})
            return
        index = protondb.update()
    out({"source": index.get("source", ""), "apps": len(index.get("apps") or {})})


def cmd_steam_pads(_args):
    report = lambda text: out({"progress": text})  # noqa: E731
    try:
        result = windows.pads_to_games(report=report)
    except Exception as error:  # noqa: BLE001
        fail(error)
    out({"done": True, **result})


def cmd_owned(_args):
    games = collect()["games"]
    root = windows.steam_root()
    account = windows.steam_account(root) if root else ""
    steam = {appid for appid, (minutes, last) in (playtimes(root, account) if root else {}).items()
             if appid.isdigit() and int(appid) < 1 << 31 and (minutes or last)}
    steam |= {game["appid"] for game in games if game["kind"] == "steam"}
    steam |= {str(game.get("steamAppid")) for game in games if str(game.get("steamAppid") or "").isdigit()}
    kept = load()["games"]
    library = []
    for game in games:
        store = str(store_appid(game, kept) or "")
        library.append({"id": game["id"], "name": game["name"], "normal": normal(game["name"]), "kind": game["kind"],
                        "store": store if store.isdigit() else ""})
    out({"steam": sorted(steam, key=int), "games": library})


def cmd_key(args):
    if not args:
        out({"key": bool(load().get("gridKey"))})
        return
    key = args[0].strip()
    if not shutil.which("secret-tool"):
        fail("secret-tool is not installed")
    if not key:
        subprocess.run(["secret-tool", "clear", "service", "pshell-steamgriddb"], timeout=5)
        with Store() as data:
            data["gridKey"] = False
        out({"key": False})
        return
    try:
        sgdb("search/autocomplete/portal", key)
    except Exception:
        fail("SteamGridDB does not take that key")
    subprocess.run(["secret-tool", "store", "--label", "Pshell SteamGridDB", "service", "pshell-steamgriddb"], input=key, text=True, timeout=10, check=True)
    with Store() as data:
        data["gridKey"] = True
    out({"key": True})


# ── the other PCs' games (from the sync) ──────────────────────────────────
SYNC_DB = STATE / "sync" / "sync.db"
REMOTE_ART = CACHE / "remote"
REMOTE_DAYS = 28


def sync_records(path=None):
    """The `games` collection as the sync keeps it here: {id: fields}, the deleted left out."""
    import sqlite3
    path = Path(path or SYNC_DB)
    if not path.exists():
        return {}
    try:
        db = sqlite3.connect(f"file:{path}?mode=ro", uri=True, timeout=5)
        try:
            rows = db.execute("SELECT id, fields FROM records WHERE col='games'").fetchall()
        finally:
            db.close()
    except sqlite3.Error:
        return {}
    records = {}
    for rid, text in rows:
        try:
            fields = json.loads(text)
        except (TypeError, ValueError):
            continue
        if isinstance(fields, dict) and not fields.get("_deleted"):
            records[rid] = fields
    return records


def remote_art_path(url):
    import hashlib
    ext = ".png" if url.lower().split("?")[0].endswith(".png") else ".jpg"
    return REMOTE_ART / (hashlib.sha1(url.encode()).hexdigest()[:20] + ext)


def remote_thumb(data):
    """A record's thumb (base64 JPEG) as a file in the cache; its path or ""."""
    import base64
    import hashlib
    if not isinstance(data, str) or not data:
        return ""
    target = REMOTE_ART / ("thumb-" + hashlib.sha1(data.encode()).hexdigest()[:20] + ".jpg")
    if not target.exists():
        try:
            raw = base64.b64decode(data, validate=False)
        except ValueError:
            return ""
        target.parent.mkdir(parents=True, exist_ok=True)
        temporary = target.with_suffix(".part")
        temporary.write_bytes(raw)
        os.replace(temporary, target)
    return str(target)


def remote_days(sessions, now, days=REMOTE_DAYS):
    """Minutes a day of the last `days` days (oldest first) from [from, to, via] spans."""
    import datetime
    today = datetime.date.fromtimestamp(now)
    first = today - datetime.timedelta(days=days - 1)
    minutes = [0.0] * days
    for span in sessions or []:
        try:
            start, end = float(span[0]), float(span[1])
        except (TypeError, ValueError, IndexError):
            continue
        while start < end:
            day = datetime.date.fromtimestamp(start)
            midnight = datetime.datetime.combine(day + datetime.timedelta(days=1), datetime.time()).timestamp()
            part = min(end, midnight) - start
            index = (day - first).days
            if 0 <= index < days:
                minutes[index] += part / 60
            start = min(end, midnight)
    return [round(value) for value in minutes]


def remote_library(records, own, now, local=None):
    """The other PCs' games out of the sync records: {pcs: [{host, name, kind,
    at, count}], games: {host: [game]}} – a game shaped like the library's
    own (id, name, kind, art, playtime, lastPlayed, …) with `pc`, `stats`
    ({playtime, days}) and `installed`. `local(url)` gives a kept picture's
    path for an address, else the address stays."""
    local = local or (lambda url: url)
    pcs, games = [], {}
    for rid, fields in records.items():
        if not rid.startswith("pc:"):
            continue
        name = str(fields.get("name") or rid[3:])
        if name == own:
            continue
        pcs.append({"host": name, "name": name, "kind": str(fields.get("kind") or "pc"), "at": int(fields.get("at") or 0),
                    "steam": bool(fields.get("steam")), "count": 0})
    hosts = {pc["host"] for pc in pcs}
    for rid, fields in records.items():
        if not rid.startswith("g:"):
            continue
        pc = str(fields.get("pc") or rid.split(":", 2)[1])
        if pc not in hosts or not fields.get("id") or fields.get("installed") is False:
            continue
        art = {}
        for kind in ("cover", "hero", "header"):
            url = str(fields.get(kind) or "")
            if url.startswith(("https://", "http://")):
                art[kind] = local(url)
        if not art.get("cover") and fields.get("thumb"):
            art["cover"] = remote_thumb(fields["thumb"])
        sessions = fields.get("sessions") or []
        games.setdefault(pc, []).append({
            "id": str(fields["id"]), "pc": pc, "name": str(fields.get("name") or fields["id"]),
            "kind": str(fields.get("kind") or ""), "runner": str(fields.get("runner") or ""), "appid": str(fields.get("appid") or ""),
            "art": art, "playtime": int(fields.get("playtime") or 0), "lastPlayed": int(fields.get("last") or 0),
            "week": int(fields.get("week") or 0), "favorite": bool(fields.get("favorite")), "hidden": bool(fields.get("hidden")),
            "genres": list(fields.get("genres") or []), "coop": fields.get("coop"), "installed": True,
            "stats": {"playtime": int(fields.get("playtime") or 0), "days": remote_days(sessions, now)},
        })
    for pc in pcs:
        pc["count"] = len(games.get(pc["host"], []))
        games.setdefault(pc["host"], []).sort(key=lambda game: game["name"].lower())
    pcs = [pc for pc in pcs if pc["count"] > 0]
    pcs.sort(key=lambda pc: pc["name"].lower())
    return {"pcs": pcs, "games": {pc["host"]: games[pc["host"]] for pc in pcs}}


def cmd_remote(_args):
    records = sync_records()
    own = host.hostname().split(".")[0] or "pc"
    now = time.time()

    def kept(url):
        path = remote_art_path(url)
        return str(path) if path.exists() else url

    first = remote_library(records, own, now, kept)
    for games in first["games"].values():
        colors_for(games)
    out(first)
    jobs = {url for games in first["games"].values() for game in games for url in game["art"].values()
            if url.startswith(("https://", "http://"))}
    if not jobs:
        return
    with concurrent.futures.ThreadPoolExecutor(4) as pool:
        list(pool.map(lambda url: download(url, remote_art_path(url)), sorted(jobs)))
    second = remote_library(records, own, now, kept)
    for games in second["games"].values():
        colors_for(games)
    out(second)


COMMANDS = {
    "list": cmd_list, "art": cmd_art, "search": cmd_search, "guess": cmd_guess, "add": cmd_add, "update": cmd_update,
    "remove": cmd_remove, "launch": cmd_launch, "_play": cmd_play, "running": cmd_running, "stop": cmd_stop, "steam-add": cmd_steam_add,
    "steam-pads": cmd_steam_pads, "key": cmd_key, "stats": cmd_stats, "brief": cmd_brief, "session": cmd_session, "goal": cmd_goal,
    "genres": cmd_genres, "shelves": cmd_shelves, "tool": cmd_tool, "protondb": cmd_protondb,
    "tiers": cmd_tiers, "protondb-update": cmd_protondb_update, "owned": cmd_owned,
    "export": cmd_export, "streamed": cmd_streamed, "remote": cmd_remote,
}


def main():
    if len(sys.argv) < 2 or sys.argv[1] not in COMMANDS:
        print(__doc__)
        sys.exit(2)
    try:
        COMMANDS[sys.argv[1]](sys.argv[2:])
    except SystemExit:
        raise
    except Exception as error:  # noqa: BLE001 – the shell gets the reason
        fail(error)


if __name__ == "__main__":
    main()
