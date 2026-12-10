"""studio: wallpapers and styles of the shell, from the phone.

The library is what Studio → Wallpaper shows (scripts/theme_catalog.sh);
applying one runs the same pipeline (apply_theme_selection.sh): wallpaper,
wallust colours, theme hooks. A photo of the phone can join the library.

The look of this PC as a whole (scripts/look.py, synced per PC as `looks`)
can be taken over from another PC (`take`), and the pictures of the day of
every source are listed (`dailies`); one source can put its picture on once
a day by itself (`dailyAuto`, ~/.local/state/pshell/daily-auto.json).
"""

import asyncio
import json
import os
import re
import shutil
import time
from pathlib import Path
from urllib.parse import unquote

from aiohttp import web

from .. import config
from ..hub import Refused, expand

SCRIPTS = config.ROOT / "scripts"


def library():
    return expand(config.host.profile().get("wallpapers") or "~/Pictures/Wallpapers")


PROVIDERS = {"bing": "Bing", "apod": "NASA", "commons": "Commons", "wallhaven": "Wallhaven", "moewalls": "MoeWalls", "motionbgs": "MotionBGs"}
PICTURES = (".jpg", ".jpeg", ".png", ".webp")
MOTION = re.compile(r"(style|shader|nirimation):[\w.-]+")
NAME = re.compile(r"[\w .+@-]+")


def auto_file():
    return config.host.state_dir() / "daily-auto.json"


def read_auto():
    try:
        data = json.loads(auto_file().read_text())
    except (OSError, ValueError):
        return {}
    return data if isinstance(data, dict) else {}


def write_auto(data):
    path = auto_file()
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps(data, indent="\t") + "\n")


def dailies_of(listing, offer):
    """wallpaper_of_day.py --list → one item per source, in its order; a
    source with nothing kept has an empty title and no pictures."""
    entries = {entry.get("provider"): entry for entry in listing.get("entries", []) if isinstance(entry, dict)}
    applied = listing.get("applied") or {}
    out = []
    for provider, name in PROVIDERS.items():
        entry = entries.get(provider) or {}
        kind = "video" if entry.get("media_type") == "video" else "image"
        media = str(entry.get("media_path") or "")
        preview = str(entry.get("preview_path") or "")
        out.append({
            "provider": provider, "name": name,
            "title": str(entry.get("headline") or entry.get("title") or ""),
            "detail": str(entry.get("image_title") or entry.get("title") or ""),
            "credit": str(entry.get("credit") or ""), "date": str(entry.get("date") or ""), "kind": kind,
            "preview": offer(preview) if preview else None,
            "picture": offer(media) if media and kind == "image" else None,
            "current": bool(entry) and applied.get("provider") == provider and applied.get("candidate_id") == entry.get("candidate_id"),
        })
    return out


def find_theme(look, folder):
    """Where the wallpaper of a look lies here: its library entry by path,
    else the picture by its file name anywhere in the library (its entry),
    else an entry of the same name; "" when it is not here."""
    theme = str(look.get("theme") or "")
    if theme and os.path.exists(theme):
        return theme
    folder = Path(folder)
    name = str(look.get("wallpaperName") or "")
    if name and folder.is_dir():
        for root, dirs, files in os.walk(folder):
            dirs[:] = sorted(d for d in dirs if not d.startswith("."))
            if name in files:
                found = Path(root) / name
                relative = found.relative_to(folder)
                return str(folder / relative.parts[0]) if len(relative.parts) > 1 else str(found)
    entry = str(look.get("themeName") or "")
    if entry and (folder / entry).exists():
        return str(folder / entry)
    return ""


def plan_take(look, here, theme, combinations, branches, on):
    """What to run to wear `look` here: [(parts, command)], and the parts that
    cannot be (missing). theme: find_theme()'s answer; combinations, branches:
    the names known here; on(plugin). A combination known here stands for
    the wallpaper, its palette and the motion."""
    steps, missing = [], []

    def differs(*fields):
        return any(look.get(field) not in (None, "") and look.get(field) != here.get(field) for field in fields)

    covered = False
    combination = str(look.get("combination") or "")
    if combination and combination != here.get("combination") and on("studio-combinations") and combination in combinations:
        steps.append((["combination"], ["python3", "combinations.py", "apply", "--name", combination, "--skip-branch"]))
        covered = True
    if not covered:
        wallpaper = (theme != here.get("theme") or differs("wallpaperName")) if theme else differs("theme", "wallpaperName")
        # a palette's names belong to its engine (wallust's kmeans, the own engine's vivid, …)
        engine = look.get("backend", here.get("backend")) == here.get("backend")
        palette = differs("style") or (engine and differs("palette"))
        if wallpaper and not theme:
            missing.append("wallpaper")
        elif wallpaper or palette:
            options = []
            if look.get("style") in ("dark", "light"):
                options += ["--style", look["style"]]
            if engine and look.get("palette") and NAME.fullmatch(str(look["palette"])):
                options += ["--palette", str(look["palette"])]
            parts = (["wallpaper"] if wallpaper else []) + (["palette"] if palette else [])
            steps.append((parts, ["bash", "apply_theme_selection.sh", theme or str(here.get("theme") or ""), *options]))
        if differs("motion"):
            if on("studio-motion") and MOTION.fullmatch(str(look["motion"])):
                steps.append((["motion"], ["bash", "apply_niri_animation.sh", "--animation", str(look["motion"])]))
            else:
                missing.append("motion")
    dress, parts = [], []
    if differs("icons"):
        dress += ["--icon", str(look["icons"])]
        parts.append("icons")
    if differs("cursor", "cursorSize"):
        if look.get("cursor"):
            dress += ["--cursor", str(look["cursor"])]
        if int(look.get("cursorSize") or 0) > 0:
            dress += ["--cursor-size", str(int(look["cursorSize"]))]
        parts.append("cursor")
    if parts:
        if on("studio-dress"):
            steps.append((parts, ["python3", "appearance_themes.py", "apply", *dress]))
        else:
            missing += parts
    # last: switching the style branch reloads the shell
    if differs("branch"):
        if on("studio-styles") and look["branch"] in branches:
            steps.append((["branch"], ["python3", "branch_styles.py", "switch", str(look["branch"])]))
        else:
            missing.append("branch")
    return steps, missing


def free_target(folder, name):
    """name in folder, or "name (1).jpg", … when it is taken."""
    folder.mkdir(parents=True, exist_ok=True)
    target = folder / name
    count = 1
    while target.exists():
        target = folder / f"{Path(name).stem} ({count}){Path(name).suffix}"
        count += 1
    return target


def adoptable(path, downloads):
    """A picture the phone uploaded into the downloads folder, or None."""
    try:
        found = Path(path).expanduser().resolve(strict=True)
        found.relative_to(Path(downloads).expanduser().resolve())
    except (OSError, ValueError, RuntimeError):
        return None
    return found if found.is_file() and found.suffix.lower() in PICTURES else None


def setup(hub, daemon):
    state = {"applying": ""}
    previews = {}  # theme path → the preview picture its palettes are made from
    backend = "fastresize"  # what Studio on the desktop uses, so the caches are shared

    async def run(*command, timeout=120):
        process = await asyncio.create_subprocess_exec(*command, stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.DEVNULL)
        out, _ = await asyncio.wait_for(process.communicate(), timeout)
        return process.returncode, out.decode(errors="replace")

    @hub.action("studio", "themes")
    async def themes(_peer, _args):
        code, out = await run("bash", str(SCRIPTS / "theme_catalog.sh"), "list")
        entries = []
        for line in out.splitlines():
            fields = line.split("\t")
            if len(fields) >= 5:
                preview = hub.blobs.offer(fields[3]) if os.path.exists(fields[3]) else (hub.blobs.offer(fields[2]) if fields[4] == "image" else None)
                previews[fields[1]] = fields[3]
                entries.append({"name": fields[0], "path": fields[1], "kind": fields[4], "preview": preview})
        current = ""
        try:
            current = json.loads((Path(os.environ.get("XDG_CACHE_HOME") or Path.home() / ".cache") / "wal" / "colors.json").read_text()).get("wallpaper", "")
        except (OSError, ValueError):
            pass
        return {"themes": entries, "applying": state["applying"], "current": current, "daily": await daily_status()}

    async def daily_status():
        """What the wallpaper of the day is right now, and where it came from."""
        code, out = await run("python3", str(SCRIPTS / "wallpaper_of_day.py"), "--status", timeout=20)
        try:
            data = json.loads(out)
        except ValueError:
            return None
        picture = data.get("media_path", "")
        return {
            "provider": data.get("selected_provider") or data.get("provider") or "bing",
            "title": data.get("headline") or data.get("image_title") or data.get("title") or "",
            "detail": data.get("image_title") or data.get("title") or "",
            "credit": data.get("credit", ""),
            "date": data.get("date", ""),
            "path": picture,
            "picture": hub.blobs.offer(picture) if picture and os.path.exists(picture) and picture.lower().endswith((".jpg", ".jpeg", ".png", ".webp")) else None,
        }

    @hub.action("studio", "daily")
    async def daily(_peer, args):
        """Fetches today's wallpaper from a source (once a day per source) and puts it on."""
        source = str(args.get("provider", "bing"))
        if source not in ("bing", "apod", "commons", "wallhaven", "moewalls", "motionbgs"):
            raise Refused("bad-provider", source)
        code, out = await run("python3", str(SCRIPTS / "wallpaper_of_day.py"), "--provider", source, timeout=180)
        if code != 0:
            raise Refused("failed", f"{source} gave no wallpaper today")
        status = await daily_status()
        if not status or not status["path"]:
            raise Refused("failed", "The wallpaper of the day is missing")
        # the library entry is the folder the picture (or the video) lies in
        await apply(None, {"path": str(Path(status["path"]).parent)})
        return status

    @hub.action("studio", "palettes")
    async def palettes(_peer, args):
        """What the shell would look like with this wallpaper: the colours of
        every palette (kmeans, salience, ansi) in dark and light."""
        theme = str(args.get("path", ""))
        preview = previews.get(theme)
        if not preview or not os.path.exists(preview):
            raise Refused("no-preview", "No preview of that wallpaper yet")
        code, out = await run("bash", str(SCRIPTS / "theme_catalog.sh"), "matrix-json", theme, preview, backend, timeout=120)
        try:
            items = json.loads(out)["items"]
        except (ValueError, KeyError):
            raise Refused("failed", "The palettes could not be made") from None
        return {"palettes": [
            {"palette": item["colorSpace"], "style": item["palette"], "background": item["background"], "foreground": item["foreground"],
             "colors": [item["colors"].get(f"color{i}", "#808080") for i in range(16)]}
            for item in items
        ]}

    @hub.action("studio", "apply")
    async def apply(_peer, args):
        theme = str(args.get("path") or args.get("name") or "")
        if not theme:
            raise Refused("empty", "No theme named")
        if state["applying"]:
            raise Refused("busy", "A theme is being applied")
        options = []
        if args.get("palette") in ("kmeans", "salience", "ansi") and args.get("style") in ("dark", "light"):
            options = ["--backend", backend, "--palette", args["palette"], "--style", args["style"]]
        state["applying"] = theme
        try:
            code, _ = await run("bash", str(SCRIPTS / "apply_theme_selection.sh"), theme, *options, timeout=180)
        finally:
            state["applying"] = ""
        if code != 0:
            raise Refused("failed", "The theme could not be applied (see ~/.local/state/quickshell-theme)")
        return {}

    @hub.action("studio", "styles")
    async def styles(_peer, _args):
        if not hub.on("studio-styles"):
            raise Refused("plugin-off", "studio-styles")
        code, out = await run("python3", str(SCRIPTS / "branch_styles.py"), "catalog")
        try:
            return json.loads(out)
        except ValueError:
            raise Refused("failed", "branch_styles.py catalog failed") from None

    @hub.action("studio", "style")
    async def style(_peer, args):
        if not hub.on("studio-styles"):
            raise Refused("plugin-off", "studio-styles")
        branch = str(args.get("branch", ""))
        if not re.fullmatch(r"[\w./-]+", branch):
            raise Refused("bad-branch", branch)
        code, out = await run("python3", str(SCRIPTS / "branch_styles.py"), "switch", branch)
        if code != 0:
            raise Refused("failed", out.strip().split("\n")[-1] if out.strip() else "The style could not be switched")
        return {}

    # ── motion, dress, combinations: Studio's other pages ──────────────────
    @hub.action("studio", "motions")
    async def motions(_peer, _args):
        if not hub.on("studio-motion"):
            raise Refused("plugin-off", "studio-motion")
        code, out = await run("bash", str(SCRIPTS / "list_animations.sh"))
        current = ""
        try:
            current = json.loads((await run("python3", str(SCRIPTS / "combinations.py"), "current"))[1]).get("animation", "")
        except (ValueError, IndexError):
            pass
        return {"motions": [line.strip() for line in out.splitlines() if line.strip()], "current": current}

    @hub.action("studio", "motion")
    async def motion(_peer, args):
        if not hub.on("studio-motion"):
            raise Refused("plugin-off", "studio-motion")
        name = str(args.get("id", ""))
        if not re.fullmatch(r"(style|shader|nirimation):[\w.-]+", name):
            raise Refused("bad-motion", name)
        code, _ = await run("bash", str(SCRIPTS / "apply_niri_animation.sh"), "--animation", name, timeout=60)
        if code != 0:
            raise Refused("failed", "The animation could not be applied")
        return {}

    @hub.action("studio", "combinations")
    async def combinations(_peer, _args):
        if not hub.on("studio-combinations"):
            raise Refused("plugin-off", "studio-combinations")
        code, out = await run("python3", str(SCRIPTS / "combinations.py"), "list")
        try:
            data = json.loads(out)
        except ValueError:
            raise Refused("failed", "combinations.py list failed") from None
        for entry in data.get("combinations", []):
            preview = previews.get(entry.get("theme", ""))
            entry["preview"] = hub.blobs.offer(preview) if preview and os.path.exists(preview) else None
        return data

    @hub.action("studio", "combination")
    async def combination(_peer, args):
        if not hub.on("studio-combinations"):
            raise Refused("plugin-off", "studio-combinations")
        name = str(args.get("name", ""))
        if not name:
            raise Refused("empty", "No combination named")
        if state["applying"]:
            raise Refused("busy", "A theme is being applied")
        state["applying"] = name
        try:
            code, out = await run("python3", str(SCRIPTS / "combinations.py"), "apply", "--name", name, timeout=300)
        finally:
            state["applying"] = ""
        if code != 0:
            raise Refused("failed", out.strip().split("\n")[-1] if out.strip() else "The combination could not be applied")
        return {}

    @hub.action("studio", "dress")
    async def dress(_peer, _args):
        """Icon and cursor themes on the PC, with samples to look at."""
        if not hub.on("studio-dress"):
            raise Refused("plugin-off", "studio-dress")
        code, out = await run("python3", str(SCRIPTS / "appearance_themes.py"), "list", timeout=60)
        code2, now = await run("python3", str(SCRIPTS / "appearance_themes.py"), "current")
        try:
            data = json.loads(out)
            data["current"] = json.loads(now)
        except ValueError:
            raise Refused("failed", "appearance_themes.py failed") from None
        for theme in data.get("icons", []):
            theme["samples"] = [hub.blobs.offer(sample) for sample in theme.get("samples", [])[:4] if os.path.exists(sample)]
        for theme in data.get("cursors", []):
            preview = theme.get("preview", "")
            theme["preview"] = hub.blobs.offer(preview) if preview and os.path.exists(preview) else None
        return data

    @hub.action("studio", "wear")
    async def wear(_peer, args):
        if not hub.on("studio-dress"):
            raise Refused("plugin-off", "studio-dress")
        command = ["python3", str(SCRIPTS / "appearance_themes.py"), "apply"]
        if args.get("icons"):
            command += ["--icon", str(args["icons"])]
        if args.get("cursor"):
            command += ["--cursor", str(args["cursor"])]
        if args.get("cursorSize"):
            command += ["--cursor-size", str(int(args["cursorSize"]))]
        if len(command) == 4:
            raise Refused("empty", "Nothing to wear")
        code, out = await run(*command, timeout=120)
        if code != 0:
            raise Refused("failed", "The theme could not be applied")
        return {}

    # ── the look as a whole, and the pictures of the day ───────────────────
    async def current_look():
        code, out = await run("python3", str(SCRIPTS / "look.py"), "current", timeout=20)
        try:
            return json.loads(out)
        except ValueError:
            raise Refused("failed", "look.py failed") from None

    async def preview_of(look):
        code, out = await run("bash", str(SCRIPTS / "theme_catalog.sh"), "list")
        for line in out.splitlines():
            fields = line.split("\t")
            if len(fields) >= 5 and fields[1] == look.get("theme") and os.path.exists(fields[3]):
                return hub.blobs.offer(fields[3])
        picture = str(look.get("wallpaper") or "")
        return hub.blobs.offer(picture) if picture.lower().endswith(PICTURES) and os.path.exists(picture) else None

    @hub.action("studio", "look")
    async def look(_peer, _args):
        data = await current_look()
        data["preview"] = await preview_of(data)
        return data

    @hub.action("studio", "take")
    async def take(_peer, args):
        """Wears another PC's look here, as far as its parts are here too."""
        wanted = args.get("look")
        if not isinstance(wanted, dict):
            raise Refused("empty", "No look")
        if state["applying"]:
            raise Refused("busy", "A theme is being applied")
        state["applying"] = "look"
        try:
            here = await current_look()
            code, out = await run("python3", str(SCRIPTS / "combinations.py"), "list")
            try:
                known = [str(entry.get("name", "")) for entry in json.loads(out).get("combinations", [])]
            except (ValueError, AttributeError):
                known = []
            branches = []
            if hub.on("studio-styles") and wanted.get("branch") and wanted.get("branch") != here.get("branch"):
                code, out = await run("python3", str(SCRIPTS / "branch_styles.py"), "catalog")
                try:
                    branches = [entry["branch"] for entry in json.loads(out).get("branches", [])]
                except (ValueError, KeyError, TypeError):
                    branches = []
            theme = await asyncio.to_thread(find_theme, wanted, library())
            steps, missing = plan_take(wanted, here, theme, known, branches, hub.on)
            applied = []
            for parts, command in steps:
                try:
                    code, _ = await run(command[0], str(SCRIPTS / command[1]), *command[2:], timeout=300)
                except asyncio.TimeoutError:
                    code = 1
                (applied if code == 0 else missing).extend(parts)
        finally:
            state["applying"] = ""
        return {"applied": applied, "missing": missing}

    async def listing(fetch):
        if fetch:
            try:
                await run("python3", str(SCRIPTS / "wallpaper_of_day.py"), "--fetch-all", timeout=180)
            except asyncio.TimeoutError:
                pass  # what came in so far is listed
        code, out = await run("python3", str(SCRIPTS / "wallpaper_of_day.py"), "--list", timeout=30)
        try:
            data = json.loads(out)
        except ValueError:
            raise Refused("failed", "wallpaper_of_day.py --list failed") from None
        return data if isinstance(data, dict) else {}

    @hub.action("studio", "dailies")
    async def dailies(_peer, args):
        data = await listing(bool(args.get("fetch")))
        return {"providers": dailies_of(data, hub.blobs.offer), "auto": str(read_auto().get("provider") or "")}

    @hub.action("studio", "dailyAuto")
    async def daily_auto(_peer, args):
        provider = str(args.get("provider") or "")
        if provider and provider not in PROVIDERS:
            raise Refused("bad-provider", provider)
        saved = read_auto()
        if provider != saved.get("provider"):
            # a new source puts its picture on today as well
            saved = {"provider": provider, "applied": ""}
        write_auto(saved)
        return {"auto": provider}

    async def keep_daily():
        """The chosen source's picture of the day goes on once a day: on start
        when it is not on yet today, then when the date changes."""
        failed_at = None
        while True:
            saved = read_auto()
            provider = str(saved.get("provider") or "")
            today = time.strftime("%Y-%m-%d")
            if (provider in PROVIDERS and saved.get("applied") != today and hub.on("studio-wallpaper")
                    and not state["applying"] and (failed_at is None or time.monotonic() - failed_at > 1800)):
                try:
                    await daily(None, {"provider": provider})
                    if read_auto().get("provider") == provider:
                        write_auto({"provider": provider, "applied": today})
                except Exception as error:  # noqa: BLE001 – offline, the source has nothing: tried again later
                    failed_at = time.monotonic()
                    print(f"phone: daily wallpaper of {provider}: {error}", flush=True)
            await asyncio.sleep(60)

    daemon.background.append(keep_daily)

    @hub.action("studio", "adopt")
    async def adopt(_peer, args):
        """A picture the phone sent with PUT /upload/<name> joins the wallpaper library and is applied."""
        from .files import downloads
        found = adoptable(str(args.get("path") or ""), downloads())
        if found is None:
            raise Refused("bad-path", str(args.get("path") or ""))
        target = free_target(library(), found.name)
        await asyncio.to_thread(shutil.move, str(found), str(target))
        hub.spawn(apply(None, {"path": str(target)}))
        return {"path": str(target)}

    async def upload(request):
        """A picture of the phone joins the wallpaper library and is applied."""
        daemon.server.require(request)
        if not hub.allowed("studio"):
            raise web.HTTPForbidden()
        name = re.sub(r"[/\\\0]", "_", unquote(request.match_info["name"])).lstrip(".") or "phone.jpg"
        if Path(name).suffix.lower() not in (".jpg", ".jpeg", ".png", ".webp"):
            raise web.HTTPBadRequest()
        target = free_target(library(), name)
        with target.open("wb") as handle:
            async for chunk in request.content.iter_chunked(256 * 1024):
                handle.write(chunk)
        hub.spawn(apply(None, {"path": str(target)}))
        return web.json_response({"path": str(target)})

    daemon.server.app.router.add_put("/wallpaper/{name}", upload)
