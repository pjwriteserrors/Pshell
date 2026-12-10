#!/usr/bin/env python3
"""This PC's look as one record: the wallpaper and its theme entry, the
palette, the motion, the style branch, icons and cursor, and the colours
they made. What the sync collection `looks` keeps per PC (scripts/sync,
adapter Looks) and what Studio on the phone shows and takes over to
another PC (features/studio.py `look` / `take`).

    look.py current      this PC's look as JSON
    look.py files        the files it is read from, one per line (to watch)

Fields: device, wallpaper (the picture or video itself), wallpaperName,
theme (the library entry apply_theme_selection.sh takes), themeName,
backend, palette, style, combination (the saved one it matches, or ""),
motion, branch, icons, cursor, cursorSize, background, foreground, colors
(16 hex). Unknown is "". Reads files and git only: no network."""

import json
import os
import socket
import sys
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE))
import combinations  # noqa: E402

HOME = Path(os.environ.get("HOME", "~")).expanduser()
CACHE = Path(os.environ.get("XDG_CACHE_HOME") or HOME / ".cache")
COLORS = CACHE / "wal" / "colors.json"
STATE = combinations.STATE_DIR


def device():
    return socket.gethostname().split(".")[0] or "pc"


def colors():
    try:
        data = json.loads(COLORS.read_text())
    except (OSError, ValueError):
        return {}
    return data if isinstance(data, dict) else {}


def wallpaper(wal):
    """The picture or video itself: the theme's media; the rendered frame
    colors.json names lies in the state folder and means nothing elsewhere."""
    media = STATE / "current" / "media"
    try:
        if media.is_symlink() or media.exists():
            path = os.path.realpath(media)
            if os.path.exists(path):
                return path
    except OSError:
        pass
    return str(wal.get("wallpaper") or "")


def matching(entries, state):
    """The saved combination whose every field is what the desktop wears now."""
    for entry in entries:
        fields = [field for field in combinations.FIELDS if entry.get(field) not in (None, "", 0)]
        if fields and all(str(entry[field]) == str(state.get(field, "")) for field in fields):
            return str(entry.get("name") or "")
    return ""


def current():
    wal = colors()
    state = combinations.current_state()
    picture = wallpaper(wal)
    special = wal.get("special") if isinstance(wal.get("special"), dict) else {}
    palette = wal.get("colors") if isinstance(wal.get("colors"), dict) else {}
    return {
        "device": device(),
        "wallpaper": picture,
        "wallpaperName": os.path.basename(picture),
        "theme": state.get("theme", ""),
        "themeName": state.get("themeName", ""),
        "backend": state.get("backend", ""),
        "palette": state.get("palette", ""),
        "style": state.get("style", ""),
        "combination": matching(combinations.load(), state),
        "motion": state.get("animation", ""),
        "branch": state.get("branch", ""),
        "icons": state.get("icons", ""),
        "cursor": state.get("cursor", ""),
        "cursorSize": int(state.get("cursorSize") or 0),
        "background": str(special.get("background") or ""),
        "foreground": str(special.get("foreground") or ""),
        "colors": [str(palette.get(f"color{i}") or "") for i in range(16)] if palette else [],
    }


def files():
    """What a change of the look touches."""
    shell = Path(os.environ.get("QUICKSHELL_SHELL_DIR") or HERE.parent)
    state = Path(os.environ.get("XDG_STATE_HOME") or HOME / ".local/state")
    config = Path(os.environ.get("XDG_CONFIG_HOME") or HOME / ".config")
    return [str(path) for path in (
        COLORS, STATE / "current-theme-dir", STATE / "current-animation", combinations.STORE,
        state / "pshell" / "palette.json", config / "wallust" / "wallust.toml",
        config / "niri" / "config.kdl", config / "dconf" / "user", shell / ".git" / "HEAD",
    )]


def main(args):
    if args == ["current"]:
        print(json.dumps(current(), ensure_ascii=False))
        return 0
    if args == ["files"]:
        print("\n".join(files()))
        return 0
    print(__doc__.strip(), file=sys.stderr)
    return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
