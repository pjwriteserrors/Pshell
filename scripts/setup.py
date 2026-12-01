#!/usr/bin/env python3
"""Sets the shell up on a machine and checks that everything it needs is there.

  setup.py install [--host PROFILE [--base PROFILE]] [--dry-run] [--migrate-from DIR]
      links the dotfiles (dotfiles/manifest), maps this machine to a host
      profile (a new one is copied from --base), moves runtime state of the
      old ~/.config/quickshell/main over and enables the user services, then
      runs `doctor`.
  setup.py deps [--optional] [--all] [--no-system] [--dry-run] [--yes]
      installs the Arch packages of system/packages that this machine's
      plugins and theme hooks need (pacman, the AUR through yay or paru).
  setup.py rules [--dry-run]
      writes /etc/udev/rules.d/70-pshell-devices.rules (sudo): /dev/uinput,
      keyboards and mice, and the devices of the plugins that are on.
  setup.py export [FILE]
      packs this user's shell state (state, theme, qtrack, keyring, PDF
      certificate) into a tarball for another machine.
  setup.py import FILE [--force] [--dry-run]
      unpacks such a tarball into this home and rewrites the old home's
      paths in it (see rehome).
  setup.py pull USER@HOST [--state-only|--files-only] [--force] [--dry-run]
      the same as export there and import here, over ssh, plus the files of
      system/pull (wallpapers, todo, niri config, Floorp, ~/.ssh, …) by rsync.
  setup.py theme [--dry-run]
      after a fresh install, in the session: applies the current theme with
      its hooks, draws and wears the Pshell cursors, picks oomox-wal and
      Papirus-Wal where GNOME's defaults are still set.
  setup.py rehome --from /home/OLD [--dry-run]
      rewrites paths of another home in the shell's state files.
  setup.py doctor
      programs, python modules, fonts, dotfiles and config the enabled
      plugins and theme hooks rely on. Exit 1 when something required is
      missing.
"""

from __future__ import annotations

import argparse
import datetime
import importlib.util
import glob
import json
import os
import re
import shutil
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
HOME = Path.home()
CONFIG_DIR = HOME / ".config" / "quickshell" / "shell"
OLD_SHELL = HOME / ".config" / "quickshell" / "main"
OLD_STATE_FILES = [
    "notes.json", "dnd.json", "updates.json", "launcher-usage.json", "launcher-ai-state.json",
    "todo-pins.json", "beautify-presets.json", "color-history.json", "rpg-state.json",
]

sys.path.insert(0, str(ROOT / "scripts"))
import host  # noqa: E402

STATE_DIR = host.state_dir()

# (program, why) per plugin; "core" is every machine
PROGRAMS = {
    "core": [
        ("quickshell", "the shell"), ("niri", "compositor"), ("python3", "scripts"),
        ("wl-copy", "clipboard"), ("wl-paste", "clipboard"),
        ("grim", "screenshots"), ("slurp", "recording"), ("wf-recorder", "recording"),
        ("magick", "screenshot editor"), ("tesseract", "OCR"), ("zbarimg", "QR codes"),
        ("ffmpeg", "wallpaper frames"), ("wallust", "colours"),
        ("mpvpaper", "video wallpapers"),
        ("app2unit", "launching apps"), ("curl", "weather, updates, exchange rates"), ("nmcli", "network"),
        ("wpctl", "audio"), ("pactl", "audio"), ("cava", "media spectrum"),
        ("pacman", "updates"), ("yay", "AUR updates"), ("fakeroot", "update check"),
        ("kitty", "terminal for updates and SSH"), ("gio", "moving wallpapers to the trash"),
        ("notify-send", "failure notices"), ("gsettings", "GTK, icons, cursor"),
        ("flock", "theme scripts"), ("git", "style switching"),
    ],
    "song-detection": [("parec", "listening to what plays")],
    "backlight": [("brightnessctl", "screen brightness")],
    "ddc": [("ddcutil", "monitor brightness")],
    "power-profiles": [("powerprofilesctl", "power profiles: power-profiles-daemon")],
    "phone": [("qrencode", "pairing code"), ("ip", "finding this PC's addresses")],
    "phone-keyboard": [("wtype", "typing from the phone")],
    "fingerprint": [("fprintd-list", "fingerprint unlock")],
    "ssh": [("secret-tool", "SSH passwords")],
    "sounds": [("udevadm", "USB sounds"), ("findmnt", "drive sounds"), ("ffmpeg", "installing sound packs")],
    "connections": [("ss", "the sockets of the apps")],
    "printer": [("orca-slicer", "slicing STL and 3MF models (OrcaSlicer)")],
    "streams": [("yt-dlp", "older videos, lengths, subtitles, offline copies"), ("mpv", "playing in a window, picture in picture"), ("secret-tool", "Twitch and YouTube keys"), ("ffmpeg", "listening to episodes: silence, loudness"), ("fpcalc", "finding intros and outros")],
    "filemanager": [("fd", "searching names"), ("rg", "searching contents"), ("pdftoppm", "PDF thumbnails"),
                    ("git", "what changed in a repository"), ("rsync", "syncing two folders, sending to a server"),
                    ("tesseract", "text in pictures: names for screenshots, search"), ("curl", "sharing a link"),
                    ("mpv", "playing and queueing music"),
                    ("ffmpeg", "video thumbnails, album covers"), ("ffprobe", "video and music details"),
                    ("bsdtar", "packing"), ("7z", "extracting 7z, rar and others"), ("pdfinfo", "PDF details"),
                    ("gs", "compressing PDFs, PDF/A"), ("pdftotext", "PDF text, comparing, blacking out"),
                    ("tesseract", "OCR of PDFs"), ("magick", "converting pictures"), ("secret-tool", "VirusTotal key"), ("clamd", "virus scan on this PC (clamav)"), ("yara", "YARA rules in the virus scan"),
                    ("wine", "Windows programs (or Proton from Steam)"), ("soffice", "office files to PDF and back (optional)")],
    "files-default": [("xdg-mime", "folders open in the file manager")],
    "viewer": [("wl-paste", "pictures from the clipboard"), ("wl-copy", "copying the changed picture"),
               ("heif-convert", "HEIC photos (libheif)"), ("dcraw_emu", "camera RAW files (libraw)"), ("vips", "JPEG XL pictures"),
               ("exiv2", "camera data of HEIC and RAW in the copy")],
    "viewer-default": [("xdg-mime", "pictures open in the picture viewer")],
    "music": [("mpv", "playing"), ("ffprobe", "tags and length of songs"), ("ffmpeg", "covers and the waveform"), ("cava", "the moving bars (optional)")],
    "music-default": [("xdg-mime", "music opens in the music player")],
    "mail": [("secret-tool", "mail passwords"), ("xdg-open", "attachments, sign-in page"), ("wl-copy", "sign-in code")],
    "microsoft-calendar": [("wl-copy", "sign-in code"), ("xdg-open", "sign-in page, joining meetings")],
    "whatsapp": [("go", "building the WhatsApp bridge"), ("ffmpeg", "voice messages, GIFs, stickers, videos"), ("ffprobe", "length of what is sent"),
                 ("xdg-open", "videos and documents"), ("wl-copy", "copying a message")],
}
OPTIONAL_PROGRAMS = [
    ("swaybg", "the wallpaper while the shell does not draw it"), ("awww", "the same, with a transition"),
    ("chromium", "mails and signatures drawn as they were laid out"),
    ("ollama", "launcher chat and >ollama"), ("pdftotext", "chat attachments"), ("pandoc", "chat attachments"),
    ("upower", "battery and mouse battery: the UPower daemon"), ("qsb", "shader animation previews"),
    ("gst-inspect-1.0", "live pins (with gst-plugin-pipewire)"),
]
HOOK_PROGRAMS = {
    "kitty": [("kitty", "")], "pywalfox": [("pywalfox", "")], "telegram": [("wal-telegram", "")],
    "openrgb": [("openrgb", "")], "openrgb-leds": [("openrgb", "")], "oomox": [("oomox-cli", ""), ("gtk-update-icon-cache", "")],
    "spicetify": [("spicetify", "")],
}
PYTHON_MODULES = {
    "core": [("numpy", "scrolling screenshots, live pins, song detection, sound packs"), ("dbus", "bluetooth pairing, live pins"), ("gi", "bluetooth pairing, live pins")],
    "hook:openrgb": [("PIL", "lighting")],
    "hook:openrgb-leds": [("PIL", "lighting")],
    "filemanager": [("gi", "folders, jobs, drives (python-gobject; gnome-desktop-4 for thumbnails, gvfs for phones and shares)"), ("PIL", "fast thumbnails"),
                    ("pikepdf", "PDF tools (python-pikepdf)"), ("vdf", "adding games to Steam (python-vdf)")],
    "files-default": [("dbus", "\"Show in folder\" of other apps")],
    "printer": [("cryptography", "the printer's LAN handshake (python-cryptography)"), ("PIL", "the layer pictures"), ("numpy", "laying an STL on a face")],
    "torrents": [("libtorrent", "the torrent daemon (libtorrent-rasterbar's python bindings)")],
    "keyboard": [("yaml", "the key rules (python-yaml)")],
    "touchpad": [("evdev", "keys and buttons of the gestures (python-evdev)")],
    "streams": [("websockets", "Twitch chat (python-websockets)")],
    "webcam": [("cv2", "the camera picture (python-opencv)")],
    "hp-camera": [("cv2", "the camera picture (python-opencv)")],
}
# the phone daemon runs with the system's python, whatever `python3` is in the shell
PHONE_PYTHON = "/usr/bin/python3"
PHONE_MODULES = [("aiohttp", "the port phones talk to"), ("zeroconf", "being found on the LAN"), ("cryptography", "certificates"), ("PIL", "wallpaper for the app")]
OPTIONAL_MODULES = [("cv2", "smart select finds cards, fields and panels (python-opencv)")]
FONTS = [("Symbols Nerd Font", "icons"), ("Adwaita Sans", "text")]


class Report:
    def __init__(self):
        self.failures = 0

    def section(self, title):
        print(f"\n{title}")

    def ok(self, text):
        print(f"  ✓ {text}")

    def warn(self, text):
        print(f"  ! {text}")

    def fail(self, text):
        self.failures += 1
        print(f"  ✗ {text}")


def manifest_entries():
    for line in (ROOT / "dotfiles" / "manifest").read_text().splitlines():
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        mode, source, target, when = line.split()
        yield mode, ROOT / "dotfiles" / source, Path(os.path.expanduser(target)), when


def applies(when, profile_name, profile):
    if when == "all":
        return True
    if when == "system":
        # install.sh --no-system: zsh, nano and kitty stay as they are
        return os.environ.get("PSHELL_NO_SYSTEM") != "1"
    kind, _, value = when.partition(":")
    if kind == "host":
        return value == profile_name
    if kind == "plugin":
        return host.plugins().get(value) is True
    if kind == "hook":
        return value in host.hooks()
    raise ValueError(f"unknown condition in dotfiles/manifest: {when}")


# Qt keeps its tools outside PATH; build_animation_preview.py looks here too
QT_TOOL_DIRS = ["/usr/lib/qt6/bin", "/usr/lib/qt/bin", "/usr/local/lib/qt6/bin"]


def installed(program):
    if shutil.which(program):
        return True
    return any(os.access(f"{d}/{program}", os.X_OK) for d in QT_TOOL_DIRS)


def module_available(name):
    return importlib.util.find_spec(name) is not None


def font_available(family):
    result = subprocess.run(["fc-list", family], capture_output=True, text=True)
    return bool(result.stdout.strip())


def doctor():
    report = Report()
    name = host.profile_name()
    profile = host.profile()

    report.section("Host")
    if not Path("/etc/hostname").exists():
        report.fail(f"/etc/hostname is missing; the shell finds no profile without it (hostnamectl hostname {host.hostname()})")
    if not name:
        hostname = host.hostname()
        report.fail(f"{hostname} is not in hosts/machines.json (setup.py install --host <profile>)")
    elif not profile:
        report.fail(f"hosts/{name}.json is missing or not valid JSON")
    else:
        report.ok(f"profile {name}")

    if ROOT != CONFIG_DIR.resolve():
        report.warn(f"repository is at {ROOT}; `quickshell -c shell` expects {CONFIG_DIR}")

    report.section("Programs")
    before = report.failures
    plugins = ["core"] + [key for key, on in host.plugins().items() if on]
    for plugin in plugins:
        for program, why in PROGRAMS.get(plugin, []):
            if installed(program):
                continue
            label = why if plugin == "core" else f"{why} ({plugin})"
            report.fail(f"{program} – {label}")
    for program, why in OPTIONAL_PROGRAMS:
        if not installed(program):
            report.warn(f"{program} – {why}")
    if report.failures == before:
        report.ok("everything required is installed")

    report.section("Python modules")
    hooks = host.hooks()
    groups = plugins + [f"hook:{hook}" for hook in hooks]
    missing = [(module, why) for group in groups for module, why in PYTHON_MODULES.get(group, []) if not module_available(module)]
    for module, why in missing:
        report.fail(f"{module} – {why}")
    for module, why in OPTIONAL_MODULES:
        if not module_available(module):
            report.warn(f"{module} – {why}")
    if not missing:
        report.ok("all present")

    if "phone" in plugins:
        report.section("Phone app")
        before = report.failures
        for module, why in PHONE_MODULES + ([("evdev", "the touchpad")] if "phone-touchpad" in plugins else []):
            if subprocess.run([PHONE_PYTHON, "-c", f"import {module}"], capture_output=True).returncode != 0:
                report.fail(f"{module} for {PHONE_PYTHON} – {why}")
        if "phone-touchpad" in plugins:
            if not os.access("/dev/uinput", os.W_OK):
                report.fail("/dev/uinput is not writable – the touchpad (setup.py rules)")
            config = Path(os.path.expanduser("~/.config/niri/config.kdl"))
            block = re.search(r"^\s*touchpad\s*\{(.*?)^\s*\}", config.read_text() if config.exists() else "", re.S | re.M)
            if block and re.search(r"^\s*off\b", block.group(1), re.M):
                report.warn("niri has `touchpad { off }` – it ignores the phone's touchpad as well")
        active = subprocess.run(["systemctl", "--user", "is-active", "pshell-phone.service"], capture_output=True, text=True).stdout.strip()
        if active != "active":
            report.fail("pshell-phone.service is not running (systemctl --user enable --now pshell-phone)")
        if report.failures == before:
            report.ok("daemon running, everything it needs is there")

    if "autocorrect" in plugins:
        import autocorrect

        report.section("Autocorrect")
        before = report.failures
        if not module_available("evdev"):
            report.fail("evdev – reading the keyboard (python-evdev)")
        for language, package in (("de", "hunspell-de"), ("en", "hunspell-en_us")):
            if not autocorrect.dictionary_path(language):
                report.fail(f"no hunspell dictionary for {language} ({package})")
        keyboards = glob.glob("/dev/input/by-path/*-event-kbd") + glob.glob("/dev/input/by-id/*-event-kbd")
        if not any(os.access(path, os.R_OK) for path in keyboards):
            report.fail("the keyboard is not readable (setup.py rules)")
        if not os.access("/dev/uinput", os.W_OK):
            report.fail("/dev/uinput is not writable – typing the corrections (setup.py rules)")
        if not any(autocorrect.usage_file(language).exists() for language in autocorrect.LANGUAGES):
            report.warn("no word usage lists yet (fetched when it first runs); the likely word is a guess without them")
        if report.failures == before:
            report.ok("dictionaries, keyboard and uinput are there")

    if "multicursor" in plugins:
        report.section("Multicursor")
        before = report.failures
        if not module_available("evdev"):
            report.fail("evdev – taking the keyboard (python-evdev)")
        keyboards = glob.glob("/dev/input/by-path/*-event-kbd") + glob.glob("/dev/input/by-id/*-event-kbd")
        if not any(os.access(path, os.R_OK) for path in keyboards):
            report.fail("the keyboard is not readable (setup.py rules)")
        if not os.access("/dev/uinput", os.W_OK):
            report.fail("/dev/uinput is not writable – handing the keys on (setup.py rules)")
        if report.failures == before:
            report.ok("keyboard and uinput are there")

    if "find-mouse" in plugins:
        report.section("Find my mouse")
        mice = glob.glob("/dev/input/by-path/*-event-mouse") + glob.glob("/dev/input/by-id/*-event-mouse")
        if any(os.access(path, os.R_OK) for path in mice):
            report.ok("the mouse is readable")
        else:
            report.fail("the mouse is not readable (setup.py rules)")

    if "touchpad" in plugins:
        report.section("Touchpad")
        sys.path.insert(0, str(Path(__file__).resolve().parent / "touchpad"))
        import ptp
        pads = ptp.find()
        if not pads:
            report.ok("no Precision Touchpad here (the plugin waits for one)")
        for pad in pads:
            if os.access(pad["hidraw"], os.R_OK | os.W_OK):
                report.ok(f"{pad['name']} – its settings ({pad['hidraw']})")
            else:
                report.fail(f"{pad['name']} – {pad['hidraw']} is not readable (setup.py rules)")
            wakeup = Path(pad["i2c"]) / "power" / "wakeup" if pad["i2c"] else None
            if wakeup and wakeup.exists() and not os.access(wakeup, os.W_OK):
                report.warn("waking the PC from the touchpad cannot be switched (setup.py rules)")

    report.section("Fonts")
    for family, why in FONTS:
        (report.ok if font_available(family) else report.fail)(f"{family} – {why}")
    if "whatsapp" in plugins:
        (report.ok if font_available("Noto Color Emoji") else report.fail)("Noto Color Emoji – emoji in WhatsApp (noto-fonts-emoji)")
        webp = any(os.path.isfile(f"{folder}/imageformats/libqwebp.so") for folder in ("/usr/lib/qt6/plugins", "/usr/lib/qt/plugins", "/usr/lib64/qt6/plugins"))
        (report.ok if webp else report.warn)("WebP in Qt – stickers as they are, animated ones smoothly (qt6-imageformats)")

    if "browser-workspaces" in plugins:
        report.section("Floorp workspaces")
        # Floorp's API writes ~/.floorp/os-server-token; a real ~/.floorp becomes Floorp's profile folder
        legacy = Path.home() / ".floorp"
        config = Path(os.environ.get("XDG_CONFIG_HOME") or Path.home() / ".config") / "floorp"
        if legacy.is_symlink() and legacy.resolve() == config.resolve():
            report.ok("~/.floorp links to Floorp's profile folder (workspaces)")
        elif legacy.is_dir() and not config.exists():
            report.ok("~/.floorp is Floorp's profile folder (workspaces)")
        elif legacy.exists():
            report.fail("~/.floorp is a folder: Floorp starts with the profiles in it (close Floorp, move it away, scripts/floorp_theme.py api)")
        else:
            report.warn("~/.floorp is missing: floorp.os.enabled would make Floorp start with a new profile (scripts/floorp_theme.py api)")

    report.section("Theme")
    library =Path(os.path.expanduser(profile.get("wallpapers", "~/Pictures/Wallpapers")))
    if library.is_dir() and any(library.iterdir()):
        report.ok(f"wallpapers in {library}")
    else:
        report.fail(f"no wallpapers in {library}")
    for hook in hooks:
        script = ROOT / "scripts" / "theme-hooks" / f"{hook}.sh"
        if not script.exists():
            report.fail(f"theme hook {hook}: no {script.relative_to(ROOT)}")
            continue
        absent = [program for program, _ in HOOK_PROGRAMS.get(hook, []) if not installed(program)]
        config = profile.get("hookConfig", {}).get(hook, {})
        paths = [Path(os.path.expanduser(value)) for key, value in config.items() if key in ("generator", "script")]
        gone = [str(path) for path in paths if not path.exists()]
        if absent or gone:
            report.warn(f"theme hook {hook}: missing {', '.join(absent + gone)} (skipped when applying)")
        else:
            report.ok(f"theme hook {hook}")
    if "pywalfox" in hooks:
        state = subprocess.run([sys.executable, str(ROOT / "scripts" / "floorp_theme.py"), "status"],
                               capture_output=True, text=True).stdout
        started = next((line for line in state.splitlines() if "(starts with Floorp)" in line), "")
        if started.endswith(": installed"):
            report.ok("Floorp in the shell's look")
        elif started:
            report.warn("Floorp has its own look (scripts/floorp_theme.py install for the shell's)")

    report.section("Dotfiles")
    before = report.failures
    for mode, source, target, when in manifest_entries():
        if not applies(when, name, profile):
            continue
        if mode == "link" and not (target.is_symlink() and target.resolve() == source.resolve()):
            report.fail(f"{target} is not linked to {source.relative_to(ROOT)}")
        elif mode == "seed" and not target.exists():
            report.fail(f"{target} does not exist")
    if report.failures == before:
        report.ok("linked")

    report.section("Machine")
    before = report.failures
    if not os.access("/dev/uinput", os.W_OK):
        report.fail("/dev/uinput is not writable – ydotool, autocorrect, multicursor, the phone's touchpad (setup.py rules)")
    wanted_rules = udev_rules()
    current = UDEV_RULES.read_text() if UDEV_RULES.exists() else ""
    if wanted_rules.strip() != current.strip():
        report.warn(f"{UDEV_RULES} is {'missing' if not current else 'not up to date'} for the plugins that are on (setup.py rules)")
    cred = STATE_DIR / "keyring.cred"
    if cred.exists() and shutil.which("systemd-creds"):
        readable = subprocess.run(["systemd-creds", "--user", "--name=keyring-unlock", "decrypt", str(cred), "-"],
                                  stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL).returncode == 0
        if not readable:
            report.warn("the stored keyring password belongs to another machine's TPM (scripts/keyring_unlock.py enroll)")
    units = HOME / ".config" / "systemd" / "user"
    dangling = [path for path in units.glob("**/*.service") if path.is_symlink() and not path.exists()]
    for path in dangling:
        report.warn(f"{path} points to {os.readlink(path)}, which is gone")
    foreign = foreign_homes()
    if foreign:
        olds = ", ".join(sorted(foreign))
        report.warn(f"state files name another home ({olds}): setup.py rehome --from {sorted(foreign)[0]}")
    if report.failures == before and not dangling and not foreign:
        report.ok("system access and state fit this machine")

    report.section("niri")
    niri_config = HOME / ".config" / "niri" / "config.kdl"
    text = niri_config.read_text() if niri_config.exists() else ""
    if 'include "pshell.kdl"' in text:
        report.ok("config.kdl includes pshell.kdl")
    else:
        report.fail('add `include "pshell.kdl"` to ~/.config/niri/config.kdl')
    for stale in ('"quickshell -c main"', '"-c" "main"', "qs -c main"):
        if stale in text:
            report.fail(f"config.kdl still starts or calls the old shell ({stale})")
            break

    print()
    if report.failures:
        print(f"{report.failures} problem(s)")
        return 1
    print("all good")
    return 0


def link(source, target, dry_run):
    if target.is_symlink() and target.resolve() == source.resolve():
        return
    if target.exists() or target.is_symlink():
        backup = target.with_name(f"{target.name}.pre-pshell-{datetime.date.today():%Y%m%d}")
        print(f"  backup {target} → {backup.name}")
        if not dry_run:
            target.rename(backup)
    print(f"  link   {target}")
    if not dry_run:
        target.parent.mkdir(parents=True, exist_ok=True)
        target.symlink_to(source)


def install(profile_arg, dry_run, old_shell=OLD_SHELL, base=""):
    hostname = host.hostname()
    if not Path("/etc/hostname").exists():
        print(f"/etc/hostname is missing; the shell reads the machine's name from there (hostnamectl hostname {hostname})",
              file=sys.stderr)
        return 1
    machines_path = ROOT / "hosts" / "machines.json"
    machines = json.loads(machines_path.read_text())

    if profile_arg:
        profile_path = ROOT / "hosts" / f"{profile_arg}.json"
        if not profile_path.exists():
            if not base:
                print(f"no hosts/{profile_arg}.json: --base laptop|pc makes it from another profile", file=sys.stderr)
                return 1
            source = ROOT / "hosts" / f"{base}.json"
            if not source.exists():
                print(f"no hosts/{base}.json", file=sys.stderr)
                return 1
            data = json.loads(source.read_text())
            # outputs and RGB devices belong to the other machine's hardware
            for key in ("primaryOutput", "lighting"):
                data.pop(key, None)
            print(f"new profile hosts/{profile_arg}.json from {base} (without primaryOutput and lighting)")
            if not dry_run:
                profile_path.write_text(json.dumps(data, indent="\t") + "\n")
        if machines.get(hostname) != profile_arg:
            print(f"map {hostname} → {profile_arg} in hosts/machines.json")
            machines[hostname] = profile_arg
            if not dry_run:
                machines_path.write_text(json.dumps(machines, indent="\t") + "\n")
    elif hostname not in machines:
        print(f"{hostname} has no profile yet: setup.py install --host <profile>", file=sys.stderr)
        return 1

    name = profile_arg or machines[hostname]
    profile_path = ROOT / "hosts" / f"{name}.json"
    profile = json.loads(profile_path.read_text()) if profile_path.exists() else {}

    if ROOT != CONFIG_DIR.resolve() and not CONFIG_DIR.exists():
        print(f"link   {CONFIG_DIR} → {ROOT}")
        if not dry_run:
            CONFIG_DIR.symlink_to(ROOT)

    print("dotfiles")
    for mode, source, target, when in manifest_entries():
        if not applies(when, name, profile):
            continue
        if mode == "link":
            link(source, target, dry_run)
        elif mode == "seed" and not target.exists():
            print(f"  seed   {target}")
            if not dry_run:
                target.parent.mkdir(parents=True, exist_ok=True)
                shutil.copy2(source, target)

    moved = [file for file in OLD_STATE_FILES if (old_shell / file).exists() and not (STATE_DIR / file).exists()]
    if moved:
        print(f"state from {old_shell}")
        for file in moved:
            print(f"  copy   {file}")
            if not dry_run:
                STATE_DIR.mkdir(parents=True, exist_ok=True)
                shutil.copy2(old_shell / file, STATE_DIR / file)

    units = [target.name for mode, _, target, when in manifest_entries()
             if target.suffix == ".service" and target.parent.name == "user" and target.parent.parent.name == "systemd"
             and applies(when, name, profile)]
    if units and not dry_run:
        subprocess.run(["systemctl", "--user", "daemon-reload"], check=False)
        subprocess.run(["systemctl", "--user", "enable", "--now", *units], check=False)
    for unit in units:
        print(f"enable {unit}")

    print()
    return doctor()


# --- packages -------------------------------------------------------------

PACKAGES = ROOT / "system" / "packages"


def package_entries():
    for line in PACKAGES.read_text().splitlines():
        line = line.split("#", 1)[0].split()
        if line:
            yield tuple(line)


def wanted_packages(optional=False, everything=False, system=True):
    plugins = host.plugins()
    hooks = set(host.hooks())
    wanted = {}
    for package, source, when in package_entries():
        kind, _, value = when.partition(":")
        take = (everything or when == "all" or (kind == "optional" and optional) or (kind == "system" and system)
                or (kind == "plugin" and plugins.get(value) is True) or (kind == "hook" and value in hooks))
        if take:
            wanted.setdefault(package, source)
    return wanted


def aur_helper():
    return next((helper for helper in ("yay", "paru") if shutil.which(helper)), "")


def deps(optional, everything, dry_run, yes, system=True):
    if not shutil.which("pacman"):
        print("not an Arch system: install these by hand", file=sys.stderr)
        for package, source in wanted_packages(optional, everything).items():
            print(f"  {package} ({source})")
        return 1
    wanted = wanted_packages(optional, everything, system)
    # pacman -T names what nothing installed provides (quickshell-git counts as quickshell)
    missing = subprocess.run(["pacman", "-T", *wanted], capture_output=True, text=True).stdout.split()
    repo = [package for package in missing if wanted[package] == "repo"]
    aur = [package for package in missing if wanted[package] == "aur"]
    if not missing:
        print("every package is there")
        return 0
    print(f"repo ({len(repo)}): {' '.join(repo) or '–'}")
    print(f"AUR  ({len(aur)}): {' '.join(aur) or '–'}")
    if dry_run:
        return 0
    confirm = ["--noconfirm"] if yes else []
    if repo:
        if subprocess.run(["sudo", "pacman", "-Syu", "--needed", *confirm, *repo]).returncode:
            return 1
    if aur:
        # makepkg needs base-devel (pkgconf, gcc, make …) even where an AUR helper is there already
        tools = subprocess.run(["pacman", "-T", "base-devel", "git"], capture_output=True, text=True).stdout.split()
        if tools and subprocess.run(["sudo", "pacman", "-S", "--needed", *confirm, *tools]).returncode:
            return 1
        helper = aur_helper()
        if not helper:
            print("no AUR helper: building yay-bin")
            build = Path(os.environ.get("XDG_CACHE_HOME") or HOME / ".cache") / "pshell-yay-bin"
            shutil.rmtree(build, ignore_errors=True)
            if subprocess.run(["git", "clone", "--depth=1", "https://aur.archlinux.org/yay-bin.git", str(build)]).returncode:
                return 1
            if subprocess.run(["makepkg", "-si", *confirm], cwd=build).returncode:
                return 1
            helper = "yay"
        if subprocess.run([helper, "-S", "--needed", *confirm, *aur]).returncode:
            return 1
    return 0


# --- udev -----------------------------------------------------------------

UDEV_RULES = Path("/etc/udev/rules.d/70-pshell-devices.rules")
# (plugins, rules): a section goes in when one of its plugins is on; None is always
UDEV_SECTIONS = [
    (None, "# ydotool, autocorrect, multicursor and the phone's touchpad type through uinput",
     ['KERNEL=="uinput", SUBSYSTEM=="misc", TAG+="uaccess", OPTIONS+="static_node=uinput"']),
    (("autocorrect", "multicursor", "find-mouse", "mouse-capture", "rpg", "apex", "keyboard", "mouse"),
     "# keyboards, mice and touchpads read by the session (scripts/setup-input-access.sh did this before)",
     ['SUBSYSTEM=="input", KERNEL=="event*", ENV{ID_INPUT_KEYBOARD}=="1", TAG+="uaccess"',
      'SUBSYSTEM=="input", KERNEL=="event*", ENV{ID_INPUT_MOUSE}=="1", TAG+="uaccess"',
      'SUBSYSTEM=="input", KERNEL=="event*", ENV{ID_INPUT_TOUCHPAD}=="1", TAG+="uaccess"']),
    (("mouse", "keyboard", "mouse-battery", "haptics"),
     "# Logitech receivers and devices over HID++ (Solaar's rule did this before)",
     ['SUBSYSTEM=="hidraw", ATTRS{idVendor}=="046d", TAG+="uaccess"',
      'SUBSYSTEM=="hidraw", KERNELS=="0005:046D:*", TAG+="uaccess"']),
    (("apex",), "# SteelSeries Apex Pro TKL Gen 3",
     ['SUBSYSTEM=="hidraw", ATTRS{idVendor}=="1038", ATTRS{idProduct}=="1642", TAG+="uaccess"',
      'SUBSYSTEM=="input", KERNEL=="event*", ATTRS{idVendor}=="1038", ATTRS{idProduct}=="1642", TAG+="uaccess"']),
    (("ultimate",), "# 8BitDo controllers",
     ['SUBSYSTEM=="hidraw", ATTRS{idVendor}=="2dc8", TAG+="uaccess"']),
    (("headset",), "# Sennheiser headset (also scripts/headset/setup-access.sh)",
     ['SUBSYSTEM=="hidraw", ATTRS{idVendor}=="1395", TAG+="uaccess"',
      'SUBSYSTEM=="input", KERNEL=="event*", ATTRS{idVendor}=="1395", TAG+="uaccess"']),
    (("touchpad",), "# Precision Touchpads on I²C (ELAN): their settings over hidraw, waking the PC from them",
     ['SUBSYSTEM=="hidraw", KERNELS=="0018:04F3:*", TAG+="uaccess"',
      'ACTION=="add|change", SUBSYSTEM=="i2c", KERNEL=="i2c-ELAN*", ATTR{name}=="ELAN*", RUN+="/bin/sh -c \'chgrp %G /sys%p/power/wakeup; chmod g+w /sys%p/power/wakeup\'"']),
    (("evo4",), "# Audient EVO4: its USB control requests",
     ['SUBSYSTEM=="usb", ATTR{idVendor}=="2708", ATTR{idProduct}=="000[67]", TAG+="uaccess"']),
]


def udev_rules():
    plugins = host.plugins()
    lines = ["# Written by scripts/setup.py rules – device access for Pshell. Changes are overwritten."]
    import grp
    group = grp.getgrgid(os.getgid()).gr_name  # %G: the user's own group (sysfs files have no uaccess)
    for wanted, comment, rules in UDEV_SECTIONS:
        if wanted is None or any(plugins.get(plugin) is True for plugin in wanted):
            lines += ["", comment, *(rule.replace("%G", group) for rule in rules)]
    return "\n".join(lines) + "\n"


def rules(dry_run):
    text = udev_rules()
    current = UDEV_RULES.read_text() if UDEV_RULES.exists() else ""
    print(text)
    if text == current:
        print(f"{UDEV_RULES} is up to date")
        return 0
    if dry_run:
        print(f"would write {UDEV_RULES}")
        return 0
    write = subprocess.run(["sudo", "tee", str(UDEV_RULES)], input=text, text=True, stdout=subprocess.DEVNULL)
    if write.returncode:
        return 1
    subprocess.run(["sudo", "udevadm", "control", "--reload-rules"], check=False)
    for subsystem in ("misc", "input", "hidraw", "usb", "i2c"):
        subprocess.run(["sudo", "udevadm", "trigger", f"--subsystem-match={subsystem}"], check=False)
    print(f"wrote {UDEV_RULES}")
    return 0


# --- moving to another machine --------------------------------------------

XDG_STATE = Path(os.environ.get("XDG_STATE_HOME") or HOME / ".local" / "state")
XDG_DATA = Path(os.environ.get("XDG_DATA_HOME") or HOME / ".local" / "share")
XDG_CONFIG = Path(os.environ.get("XDG_CONFIG_HOME") or HOME / ".config")
# what export packs, relative to $HOME; caches, venvs and models are made again
EXPORT_PATHS = [
    STATE_DIR, XDG_STATE / "quickshell-theme", XDG_STATE / "qtrack", XDG_STATE / "quickshell-ssh-manager",
    XDG_CONFIG / "pshell", XDG_DATA / "pshell" / "pdf-cert.p12", XDG_DATA / "keyrings",
    XDG_CONFIG / "zsh" / "secrets.zsh",
]
# the TPM's copy of the keyring password only opens on the machine that made it
EXPORT_SKIP = ("keyring.cred", "*.lock", "apply-*.log", "*.log", "__pycache__")
# text files rehome rewrites
REHOME_ROOTS = [STATE_DIR, XDG_STATE / "quickshell-theme", XDG_STATE / "qtrack", XDG_STATE / "quickshell-ssh-manager", XDG_CONFIG / "pshell",
                XDG_CONFIG / "niri"]
REHOME_SUFFIXES = {".json", ".txt", ".conf", ".ini", ".toml", ".md", ".kdl", ""}
# the browser's files that name paths in the home: prefs (Floorp OS binaries,
# last download folder), the downloads list and the native-messaging manifests
# (pshell_browser, pshell_downloads, pshell_streams). An old path in Floorp OS's
# prefs makes Floorp hang: its helper fails and Floorp spins on the closed pipe.
BROWSER_BASES = [HOME / ".floorp", XDG_CONFIG / "floorp", HOME / ".mozilla" / "firefox"]
BROWSER_PROFILE_FILES = ("prefs.js", "user.js", "downloads.json")
NATIVE_HOST_DIRS = [HOME / ".floorp" / "native-messaging-hosts", XDG_CONFIG / "floorp" / "native-messaging-hosts",
                    XDG_CONFIG / "mozilla" / "native-messaging-hosts",
                    HOME / ".mozilla" / "native-messaging-hosts"]


def browser_files():
    """Browser files for rehome. A running browser writes prefs.js again when it
    quits, so the profile files wait until it is closed."""
    running = [name for name in ("floorp", "firefox") if subprocess.run(
        ["pgrep", "-x", name], stdout=subprocess.DEVNULL).returncode == 0]
    if running:
        print(f"  {', '.join(running)} running: its profile is left alone, close it and run rehome again")
    else:
        for base in BROWSER_BASES:
            for name in BROWSER_PROFILE_FILES:
                yield from (Path(p) for p in sorted(glob.glob(str(base / "*" / name))))
    for folder in NATIVE_HOST_DIRS:
        yield from sorted(folder.glob("*.json")) if folder.is_dir() else ()


def export(target):
    import fnmatch
    import tarfile

    target = Path(target or f"pshell-state-{host.hostname()}-{datetime.date.today():%Y%m%d}.tar.gz").expanduser().resolve()

    def skip(info):
        name = Path(info.name).name
        return None if any(fnmatch.fnmatch(name, pattern) for pattern in EXPORT_SKIP) else info

    old_umask = os.umask(0o077)
    try:
        with tarfile.open(target, "w:gz") as tar:
            for path in EXPORT_PATHS:
                if path.exists():
                    print(f"  pack   {path}")
                    tar.add(path, arcname=str(path.relative_to(HOME)), filter=skip)
            meta = json.dumps({"home": str(HOME), "host": host.hostname(), "profile": host.profile_name()}).encode()
            import io
            info = tarfile.TarInfo("pshell-export.json")
            info.size = len(meta)
            tar.addfile(info, io.BytesIO(meta))
    finally:
        os.umask(old_umask)
    print(f"\n{target} ({target.stat().st_size // 1024 // 1024} MB)")
    print("It holds the keyring with every password the shell keeps: copy it over directly, then delete it.")
    return 0


def import_state(source, force, dry_run, meta=None):
    import tarfile

    source = Path(source).expanduser()
    with tarfile.open(source) as tar:
        if meta is None:
            try:
                meta = json.load(tar.extractfile("pshell-export.json"))
            except KeyError:
                print(f"{source} was not made by setup.py export", file=sys.stderr)
                return 1
        members = [m for m in tar.getmembers() if m.name != "pshell-export.json"]
        known = [path.relative_to(HOME) for path in EXPORT_PATHS]
        tops = sorted({next((top for top in known if Path(m.name) == top or top in Path(m.name).parents), Path(m.name))
                       for m in members})
        for member in members:
            if member.name.startswith("/") or ".." in Path(member.name).parts or not (member.isfile() or member.isdir() or member.issym()):
                print(f"refusing {member.name}", file=sys.stderr)
                return 1
        stamp = f"{datetime.date.today():%Y%m%d}"
        for top in tops:
            path = HOME / top
            if path.exists() and (path.is_file() or any(path.iterdir())):
                if not force:
                    print(f"{path} exists already: --force keeps it as {path.name}.pre-pshell-{stamp} and takes the imported one",
                          file=sys.stderr)
                    return 1
                print(f"  backup {path} → {path.name}.pre-pshell-{stamp}")
                if not dry_run:
                    path.rename(path.with_name(f"{path.name}.pre-pshell-{stamp}"))
        print(f"from {meta.get('host')} ({meta.get('home')}, profile {meta.get('profile') or '–'})")
        for top in tops:
            print(f"  unpack ~/{top}")
        old_home = meta.get("home", "")
        # a link nothing is unpacked through (no member below it)
        parents = {str(parent) for m in members for parent in Path(m.name).parents}

        def extract_filter(member, dest):
            # the theme keeps absolute links into the old home (current/media → the
            # wallpaper); "data" refuses those, so they point into this home instead
            if member.issym() and member.linkname.startswith("/") and member.name not in parents:
                link = member.linkname
                if old_home and (link == old_home or link.startswith(old_home + "/")):
                    link = str(HOME) + link[len(old_home):]
                return tarfile.tar_filter(member.replace(linkname=link), dest)
            return tarfile.data_filter(member, dest)

        if not dry_run:
            tar.extractall(HOME, members=members, filter=extract_filter)
    old_home = meta.get("home", "")
    if old_home and old_home != str(HOME):
        if dry_run:
            print(f"then: rehome --from {old_home}")
            return 0
        return rehome(old_home, dry_run)
    return 0



PULL_LIST = ROOT / "system" / "pull"


def pull_paths():
    paths = [line.strip() for line in PULL_LIST.read_text().splitlines() if line.strip() and not line.lstrip().startswith("#")]
    library = Path(os.path.expanduser(host.profile().get("wallpapers", "~/Pictures/Wallpapers")))
    try:
        paths.insert(0, str(library.relative_to(HOME)))
    except ValueError:
        print(f"  the wallpaper library {library} is outside the home: copy it by hand")
    return paths


def pull(remote, force, dry_run, state=True, files=True):
    """Copies the shell's state and the files of system/pull from REMOTE over ssh."""
    import shlex
    import tempfile

    sys.stdout.reconfigure(line_buffering=True)
    runtime = os.environ.get("XDG_RUNTIME_DIR") or tempfile.gettempdir()
    # one password prompt for every ssh, tar and rsync of this run
    options = ["-o", "ControlMaster=auto", "-o", f"ControlPath={runtime}/pshell-pull-%C", "-o", "ControlPersist=300"]
    ssh = ["ssh", *options, remote]

    def remote_run(command, **kwargs):
        return subprocess.run([*ssh, command], **kwargs)

    found = remote_run('printf %s "$HOME"', capture_output=True, text=True)
    if found.returncode or not found.stdout.startswith("/"):
        print(f"no ssh to {remote}: {found.stderr.strip()}", file=sys.stderr)
        print("on the old machine: sudo systemctl start sshd", file=sys.stderr)
        return 1
    remote_home = found.stdout
    print(f"{remote}: {remote_home}")

    def existing(paths):
        listing = remote_run("cd ~ && for p in " + " ".join(shlex.quote(path) for path in paths) +
                             '; do [ -e "$p" ] || [ -L "$p" ] && printf "%s\\n" "$p"; done',
                             capture_output=True, text=True).stdout
        return [line for line in listing.splitlines() if line]

    def sizes(paths):
        if paths:
            remote_run("cd ~ && du -shc -- " + " ".join(shlex.quote(path) for path in paths) + " 2>/dev/null")

    status = 0
    if files:
        paths = pull_paths()
        # by process name: -f would find the shell that runs this very pgrep
        if remote_run("pgrep -x floorp >/dev/null || pgrep -x floorp-bin >/dev/null").returncode == 0:
            print("  Floorp runs there: its profile is skipped (close it and run pull again with --files-only)")
            paths = [path for path in paths if "floorp" not in path]
        there = existing(paths)
        print(f"files ({len(there)} of {len(paths)} there)")
        sizes(there)
        if there and not dry_run:
            stamp = f"{datetime.date.today():%Y%m%d}"
            rsync = ["rsync", "-aHR", "--info=progress2", "--backup", f"--suffix=.pre-pshell-{stamp}",
                     "--exclude=*.sock", "--exclude=.parentlock", "--exclude=lock", "--exclude=agent.*",
                     "-e", shlex.join(["ssh", *options])]
            # ./ marks where the path that is kept starts (relative to the home there)
            sources = [f"{remote}:./{path}" if index == 0 else f":./{path}" for index, path in enumerate(there)]
            if subprocess.run([*rsync, *sources, f"{HOME}/"]).returncode:
                print("rsync failed", file=sys.stderr)
                status = 1
            for secret in (HOME / ".ssh", HOME / ".android" / "debug.keystore"):
                if secret.exists():
                    secret.chmod(0o700 if secret.is_dir() else 0o600)

    if files:
        status = pull_vpn(remote_run, dry_run) or status

    if state:
        relative = [str(path.relative_to(HOME)) for path in EXPORT_PATHS]
        there = existing(relative)
        print(f"state ({len(there)} of {len(relative)} there)")
        sizes(there)
        if there:
            excludes = " ".join(f"--exclude={shlex.quote(pattern)}" for pattern in EXPORT_SKIP)
            command = ("cd ~ && tar -czf - --ignore-failed-read " + excludes + " -- " +
                       " ".join(shlex.quote(path) for path in there))
            old_umask = os.umask(0o077)
            try:
                with tempfile.NamedTemporaryFile(prefix="pshell-pull-", suffix=".tar.gz", dir=runtime, delete=False) as out:
                    archive = Path(out.name)
                    done = remote_run(command, stdout=out)
            finally:
                os.umask(old_umask)
            try:
                if done.returncode:
                    print("tar failed there", file=sys.stderr)
                    return 1
                meta = {"home": remote_home, "host": remote, "profile": host.profile_name()}
                status = import_state(archive, force, dry_run, meta) or status
            finally:
                archive.unlink(missing_ok=True)
    elif files and remote_home != str(HOME) and not dry_run:
        rehome(remote_home, dry_run)

    subprocess.run(["ssh", *options, "-O", "exit", remote], capture_output=True)
    return status


VPN_NAME = "pshell-vpn"


def pull_vpn(remote_run, dry_run):
    """Takes the old machine's WireGuard connection (scripts/phone/vpn-join) over,
    when that machine is the one this replaces: the key is its identity in wg-easy,
    two running machines with one key push each other out."""
    import getpass
    import tempfile

    def connections(lines):
        return dict(line.split(":", 1) for line in lines.splitlines() if ":" in line)

    local = subprocess.run(["nmcli", "-t", "-f", "NAME,FILENAME", "connection", "show"], capture_output=True, text=True)
    if VPN_NAME in connections(local.stdout):
        print(f"vpn: {VPN_NAME} is here already")
        return 0
    there = connections(remote_run("nmcli -t -f NAME,FILENAME connection show 2>/dev/null",
                                   capture_output=True, text=True).stdout)
    if VPN_NAME not in there:
        print(f"vpn: no {VPN_NAME} there (join with scripts/phone/vpn-join <client.conf> from wg-easy)")
        return 0
    remote_host = remote_run("cat /etc/hostname", capture_output=True, text=True).stdout.strip()
    if remote_host != host.hostname():
        print(f"vpn: {VPN_NAME} there is {remote_host}'s own client; this machine needs its own:")
        print("     wg-easy (http://192.168.178.22:51821, at home) → new client → scripts/phone/vpn-join <client.conf>")
        return 0
    path = there[VPN_NAME]
    print(f"vpn: {VPN_NAME} of {remote_host} ({path})")
    if dry_run:
        print("  would copy it into /etc/NetworkManager/system-connections and bring it up")
        return 0
    password = None

    def remote_sudo(command):
        nonlocal password
        if password is None:
            done = remote_run(f"sudo -n {command}", capture_output=True, text=True)
            if done.returncode == 0:
                password = ""
                return done
            password = getpass.getpass(f"  sudo password there ({remote_host}) for the VPN: ")
        if not password:
            return remote_run(f"sudo -n {command}", capture_output=True, text=True)
        return remote_run(f"sudo -S -p '' {command}", input=password + "\n", capture_output=True, text=True)

    got = remote_sudo(f"cat -- {shlex_quote(path)}")
    if got.returncode or "[wireguard]" not in got.stdout:
        print(f"  could not read it there: {got.stderr.strip()}", file=sys.stderr)
        return 1
    target = f"/etc/NetworkManager/system-connections/{VPN_NAME}.nmconnection"
    old_umask = os.umask(0o077)
    try:
        with tempfile.NamedTemporaryFile("w", prefix="pshell-vpn-", delete=False) as out:
            out.write(got.stdout)
            temp = out.name
    finally:
        os.umask(old_umask)
    try:
        if subprocess.run(["sudo", "install", "-m600", "-o", "root", "-g", "root", temp, target]).returncode:
            print(f"  could not write {target}", file=sys.stderr)
            return 1
    finally:
        os.unlink(temp)
    subprocess.run(["sudo", "nmcli", "connection", "reload"])
    up = subprocess.run(["nmcli", "connection", "up", VPN_NAME], capture_output=True, text=True, timeout=60)
    print(f"  {VPN_NAME} is up" if up.returncode == 0 else
          f"  {VPN_NAME} is set but not up yet ({up.stderr.strip()}); it comes up by itself")
    # the old machine would answer for the same key: off there (its phone daemon
    # leaves a connection with autoconnect off alone)
    off = remote_sudo(f"nmcli connection modify {VPN_NAME} connection.autoconnect no")
    remote_sudo(f"nmcli connection down {VPN_NAME}")
    print(f"  {VPN_NAME} is off on {remote_host} now (autoconnect no)" if off.returncode == 0 else
          f"  switch {VPN_NAME} off on {remote_host} by hand: nmcli connection modify {VPN_NAME} connection.autoconnect no; "
          f"nmcli connection down {VPN_NAME}")
    return 0


def shlex_quote(text):
    import shlex
    return shlex.quote(text)


def text_files(roots):
    for root in roots:
        if root.is_file():
            yield root
            continue
        for path in root.rglob("*") if root.is_dir() else ():
            if path.is_file() and not path.is_symlink() and path.suffix in REHOME_SUFFIXES and path.stat().st_size < 8 * 1024 * 1024:
                yield path


def foreign_homes():
    # a desktop home's folders, not paths on servers (/home/www/… over SSH)
    pattern = re.compile(r"/home/([A-Za-z0-9._-]+)/(?:\.config|\.local|\.cache|Pictures|Documents|Downloads|Music|Videos|Desktop|todo|Obsidian|NAS)\b")
    found = set()
    for path in text_files([STATE_DIR]):
        if path.suffix != ".json":
            continue
        try:
            text = path.read_text()
        except (OSError, UnicodeDecodeError):
            continue
        found.update(f"/home/{user}" for user in pattern.findall(text))
    found.discard(str(HOME))
    return found


def rehome(old_home, dry_run):
    old = str(old_home).rstrip("/")
    new = str(HOME)
    if old == new:
        print("nothing to do: that is this home")
        return 0
    # whole path components only: /home/lu must not touch /home/lucas
    pattern = re.compile(re.escape(old) + r"(?=[/\"'\s,;:)\]}]|$)", re.M)
    changed = 0
    for path in [*text_files(REHOME_ROOTS), *browser_files()]:
        try:
            text = path.read_text()
        except (OSError, UnicodeDecodeError):
            continue
        updated, count = pattern.subn(new, text)
        if count:
            changed += 1
            print(f"  {count:4}× {path}")
            if not dry_run:
                path.write_text(updated)
    print(f"{old} → {new} in {changed} file(s)" + (" (dry run)" if dry_run else ""))
    # absolute links into the old home: Floorp's chrome/CSS (pshell.css and its
    # companions, floorp_theme.py install) would load nothing
    relinked = 0
    link_roots = [*REHOME_ROOTS, *(base / "*" / "chrome" for base in (XDG_CONFIG / "floorp", HOME / ".floorp"))]
    for root in link_roots:
        for top in (Path(p) for p in glob.glob(str(root))):
            for path in [top, *top.rglob("*")] if top.is_dir() and not top.is_symlink() else [top]:
                if not path.is_symlink():
                    continue
                link = os.readlink(path)
                if pattern.match(link):
                    target = new + link[len(old):]
                    print(f"  link {path} → {target}")
                    relinked += 1
                    if not dry_run:
                        path.unlink()
                        path.symlink_to(target)
    if relinked:
        print(f"{relinked} link(s) moved to {new}" + (" (dry run)" if dry_run else ""))
    return 0


def theme(dry_run):
    """What the session wears after a fresh install: the theme applied once with
    every hook (GTK theme, Papirus-Wal, kitty, …), the Pshell cursors drawn and
    worn, the oomox GTK theme and Papirus-Wal picked. Each pick only when the
    session still has GNOME's defaults: a choice made here is kept."""
    if not os.environ.get("WAYLAND_DISPLAY"):
        print("theme: no session here (log in and run setup.py theme)")
        return 0

    def run(command, **kwargs):
        print("  " + " ".join(str(part) for part in command))
        return 0 if dry_run else subprocess.run(command, **kwargs).returncode

    def gsetting(key):
        return subprocess.run(["gsettings", "get", "org.gnome.desktop.interface", key],
                              capture_output=True, text=True).stdout.strip().strip("'")

    scripts = ROOT / "scripts"
    current = XDG_STATE / "quickshell-theme" / "current-theme-dir"
    if current.exists() and current.read_text().strip():
        run(["bash", str(scripts / "apply_theme_selection.sh"), current.read_text().strip()],
            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    else:
        print("  no theme picked yet: the shell's Studio applies the first one")
    if gsetting("cursor-theme") in ("Adwaita", "default", ""):
        run([sys.executable, str(scripts / "cursor_theme.py"), "apply", "--wear"], stdout=subprocess.DEVNULL)
    if "oomox" in host.hooks():
        if gsetting("gtk-theme") in ("Adwaita", "Adwaita-dark", "") and (HOME / ".themes" / "oomox-wal").exists():
            run(["gsettings", "set", "org.gnome.desktop.interface", "gtk-theme", "oomox-wal"])
        if gsetting("icon-theme") in ("Adwaita", "hicolor", "") and (XDG_DATA / "icons" / "Papirus-Wal").exists():
            run([sys.executable, str(scripts / "appearance_themes.py"), "apply", "--icon", "Papirus-Wal"],
                stdout=subprocess.DEVNULL)
    return 0


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = parser.add_subparsers(dest="command", required=True)
    install_parser = sub.add_parser("install")
    install_parser.add_argument("--host", default="")
    install_parser.add_argument("--base", default="", help="profile a new --host profile is copied from")
    install_parser.add_argument("--dry-run", action="store_true")
    install_parser.add_argument("--migrate-from", type=Path, default=OLD_SHELL,
                                help="old shell directory whose state files move over")
    deps_parser = sub.add_parser("deps")
    deps_parser.add_argument("--optional", action="store_true", help="also what only some features use")
    deps_parser.add_argument("--all", action="store_true", help="every package, whatever is switched on")
    deps_parser.add_argument("--dry-run", action="store_true")
    deps_parser.add_argument("--yes", action="store_true")
    deps_parser.add_argument("--no-system", action="store_true", help="without terminal, zsh, nano and system tools")
    rules_parser = sub.add_parser("rules")
    rules_parser.add_argument("--dry-run", action="store_true")
    export_parser = sub.add_parser("export")
    export_parser.add_argument("file", nargs="?", default="")
    import_parser = sub.add_parser("import")
    import_parser.add_argument("file")
    import_parser.add_argument("--force", action="store_true")
    import_parser.add_argument("--dry-run", action="store_true")
    pull_parser = sub.add_parser("pull")
    pull_parser.add_argument("remote", help="user@host of the old machine")
    pull_parser.add_argument("--force", action="store_true")
    pull_parser.add_argument("--dry-run", action="store_true")
    only = pull_parser.add_mutually_exclusive_group()
    only.add_argument("--state-only", action="store_true")
    only.add_argument("--files-only", action="store_true")
    rehome_parser = sub.add_parser("rehome")
    rehome_parser.add_argument("--from", dest="old", required=True)
    rehome_parser.add_argument("--dry-run", action="store_true")
    theme_parser = sub.add_parser("theme")
    theme_parser.add_argument("--dry-run", action="store_true")
    sub.add_parser("doctor")
    args = parser.parse_args()
    if args.command == "install":
        return install(args.host, args.dry_run, args.migrate_from.expanduser(), args.base)
    if args.command == "deps":
        return deps(args.optional, args.all, args.dry_run, args.yes, not args.no_system)
    if args.command == "rules":
        return rules(args.dry_run)
    if args.command == "export":
        return export(args.file)
    if args.command == "import":
        return import_state(args.file, args.force, args.dry_run)
    if args.command == "pull":
        return pull(args.remote, args.force, args.dry_run, not args.files_only, not args.state_only)
    if args.command == "theme":
        return theme(args.dry_run)
    if args.command == "rehome":
        return rehome(args.old, args.dry_run)
    return doctor()


if __name__ == "__main__":
    sys.exit(main())
