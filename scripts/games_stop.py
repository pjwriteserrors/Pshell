"""Ending a game that runs (scripts/games.py stop, the phone's Games app).

A game's processes are found the way games.py running and games_guard.py
find them: Steam's reaper (`reaper SteamLaunch AppId=<id>`, a subreaper, so
what the game starts stays below it) and everything under it, or a watcher of
games.py (`_play`, its marker in ~/.cache/pshell/games/running) – then the
processes below the watcher and those of its session (it starts the game in a
session of its own; Proton's wine processes leave the tree but not the
session), the watcher itself spared so it keeps the session of play.

The game is asked first: its windows are closed through niri (what the close
button does) and it gets `wait` seconds; whatever of it is left then gets
SIGTERM, and SIGKILL after `grace` seconds. Nothing else is ever signalled: a
pid counts only with the start time it had when it was found.
"""

import json
import os
import re
import signal
import subprocess
import time

SUFFIX = re.compile(r"\.(exe|x86_64|x86|x64|bin|sh|appimage)$", re.I)
STEAM_APP = re.compile(r"^steam_app_(\d+)$")
# helpers whose names say nothing about the game (games_guard.py)
PLAIN_NAMES = {"reaper", "steamlaunch", "python3", "python", "proton", "wine", "wine64", "wineserver", "wine64preloader",
               "winepreloader", "sh", "bash", "pressurevesselwrap", "pv", "srt", "steamlinuxruntime"}
# Steam's and Wine's own windows are never the game's
NEVER = re.compile(r"^(steam|steamwebhelper|explorer\.exe|winecfg\.exe|winedbg\.exe|wineboot\.exe|rundll32\.exe|"
                   r"msiexec\.exe|regedit\.exe|control\.exe|conhost\.exe|services\.exe)$", re.I)


def plain(name):
    return re.sub(r"[^a-z0-9]+", "", SUFFIX.sub("", name or "").lower())


def _boot():
    try:
        with open("/proc/stat") as file:
            for line in file:
                if line.startswith("btime "):
                    return int(line.split()[1])
    except OSError:
        pass
    return 0


TICKS = os.sysconf("SC_CLK_TCK") if hasattr(os, "sysconf") else 100


def table(proc="/proc"):
    """{pid: {ppid, sid, start (seconds since epoch), parts}} of everything that runs."""
    boot = _boot()
    found = {}
    for pid in os.listdir(proc):
        if not pid.isdigit():
            continue
        try:
            with open(f"{proc}/{pid}/stat", "rb") as file:
                stat = file.read()
            with open(f"{proc}/{pid}/cmdline", "rb") as file:
                parts = [part.decode("utf-8", "replace") for part in file.read().split(b"\0") if part]
        except OSError:
            continue
        fields = stat[stat.rfind(b")") + 2:].split()
        # state ppid pgrp session … (field 22 of stat, 20 after the name: starttime)
        try:
            found[int(pid)] = {"ppid": int(fields[1]), "sid": int(fields[3]), "start": boot + int(fields[19]) / TICKS,
                               "parts": parts, "zombie": fields[0] == b"Z"}
        except (IndexError, ValueError):
            continue
    return found


def appids_of(game_id, steam_appid=""):
    """The AppIds Steam's reaper names for a game: steam:<n>, shortcut:<n>, a game of here added to Steam."""
    kind, _, rest = game_id.partition(":")
    ids = set()
    if kind in ("steam", "shortcut") and rest.isdigit():
        ids.add(rest)
    if str(steam_appid or "").isdigit():
        ids.add(str(steam_appid))
    return ids


def roots(procs, game_id, appids, markers):
    """[(pid, "reaper"|"watcher")] the game runs under: Steam's reapers of its
    AppIds, the games.py watchers whose marker names the game."""
    found = []
    for pid, proc in procs.items():
        parts = proc["parts"]
        if parts and parts[0].endswith("reaper") and "SteamLaunch" in parts:
            appid = next((part[6:] for part in parts if part.startswith("AppId=")), "")
            if appid and appid in appids:
                found.append((pid, "reaper"))
    for entry in markers:
        try:
            pid = int(entry.get("pid"))
        except (TypeError, ValueError):
            continue
        if entry.get("id") == game_id and pid in procs:
            started = entry.get("started")
            # a pid used again by something else since the marker was written
            if isinstance(started, (int, float)) and procs[pid]["start"] > started + 5:
                continue
            found.append((pid, "watcher"))
    return found


def members(procs, found, spare=()):
    """The pids that are the game: below its roots (a reaper itself too), and
    the processes of a watcher's session; never a watcher, this process or
    what it runs under."""
    children = {}
    for pid, proc in procs.items():
        children.setdefault(proc["ppid"], []).append(pid)
    keep = set(spare) | {os.getpid(), 1}
    parent = os.getppid()
    while parent > 1 and parent not in keep:
        keep.add(parent)
        parent = procs.get(parent, {}).get("ppid", 0)
    pids = set()
    for root, kind in found:
        todo = [root]
        while todo:
            pid = todo.pop()
            if pid in pids:
                continue
            pids.add(pid)
            todo += children.get(pid, [])
        if kind == "watcher":
            pids |= {pid for pid, proc in procs.items() if proc["sid"] == root}
    watchers = {root for root, kind in found if kind == "watcher"}
    return {pid for pid in pids if pid not in keep and pid not in watchers}


def since(procs, found, markers=()):
    """When the game started: the earliest of its roots (a watcher's marker says it)."""
    starts = [procs[pid]["start"] for pid, _kind in found if pid in procs]
    for entry in markers:
        if any(str(pid) == str(entry.get("pid")) for pid, kind in found if kind == "watcher") and isinstance(entry.get("started"), (int, float)):
            starts.append(entry["started"])
    return int(min(starts)) if starts else 0


def names_of(procs, pids):
    """The plain names of the game's programs (an X11 or Wine window's app-id is one of them)."""
    names = set()
    for pid in pids:
        for part in procs.get(pid, {}).get("parts", [])[:2]:
            base = plain(re.split(r"[\\/]", part)[-1])
            if len(base) >= 3 and base not in PLAIN_NAMES:
                names.add(base)
    return names


def windows_of(windows, procs, pids, appids):
    """The niri windows that are the game's: its process, steam_app_<its AppId>, or an app-id
    that is the name of one of its programs (games_guard.py's way)."""
    owners = set(pids)
    # a game in gamescope: the window is gamescope's, above the reaper
    for pid in list(pids):
        parent = procs.get(pid, {}).get("ppid", 0)
        while parent in procs and procs[parent]["parts"] and os.path.basename(procs[parent]["parts"][0]).startswith("gamescope"):
            owners.add(parent)
            parent = procs[parent]["ppid"]
    names = names_of(procs, pids)
    found = []
    for window in windows:
        app = str(window.get("app_id") or "")
        if NEVER.match(app):
            continue
        steam = STEAM_APP.match(app)
        if window.get("pid") in owners or (steam and steam.group(1) in appids) or (plain(app) and plain(app) in names):
            found.append(window.get("id"))
    return [wid for wid in found if wid is not None]


def niri_windows():
    try:
        out = subprocess.run(["niri", "msg", "-j", "windows"], capture_output=True, text=True, timeout=3).stdout
        data = json.loads(out or "[]")
        return data if isinstance(data, list) else []
    except (OSError, ValueError, subprocess.SubprocessError):
        return []


def niri_close(wid):
    try:
        subprocess.run(["niri", "msg", "action", "close-window", "--id", str(wid)], capture_output=True, timeout=3)
    except (OSError, subprocess.SubprocessError):
        pass


def alive(snapshot, procs):
    """Which of {pid: start} still run as that same process (not a zombie)."""
    return {pid for pid, start in snapshot.items()
            if pid in procs and abs(procs[pid]["start"] - start) < 1 and not procs[pid].get("zombie")}


def signal_all(snapshot, sig, kill=os.kill):
    sent = 0
    for pid in sorted(snapshot):
        try:
            kill(pid, sig)
            sent += 1
        except (ProcessLookupError, PermissionError):
            pass
    return sent


def stop(game_id, appids, markers, wait=10.0, grace=3.0, step=0.25, read=table, windows=niri_windows, close=niri_close,
         kill=os.kill, sleep=time.sleep, clock=time.monotonic):
    """Ends a game. → {running, since, closed (windows), ended (gracefully), terminated, killed, left}"""
    procs = read()
    found = roots(procs, game_id, appids, markers)
    report = {"running": bool(found), "since": since(procs, found, markers), "closed": 0, "ended": False,
              "terminated": 0, "killed": 0, "left": 0}
    if not found:
        return report

    def snapshot(procs):
        now = roots(procs, game_id, appids, markers)
        return {pid: procs[pid]["start"] for pid in members(procs, now)}, now

    taken, _ = snapshot(procs)
    seen = dict(taken)
    wids = windows_of(windows(), procs, set(taken), appids)
    for wid in wids:
        close(wid)
    report["closed"] = len(wids)
    if wids:
        until = clock() + wait
        while clock() < until:
            sleep(step)
            procs = read()
            more, _ = snapshot(procs)
            seen.update(more)
            if not alive(seen, procs):
                report["ended"] = True
                return report
    procs = read()
    more, _ = snapshot(procs)
    seen.update(more)
    left = {pid: seen[pid] for pid in alive(seen, procs)}
    if not left:
        report["ended"] = True
        return report
    report["terminated"] = signal_all(left, signal.SIGTERM, kill)
    until = clock() + grace
    while clock() < until:
        sleep(step)
        procs = read()
        more, _ = snapshot(procs)
        # what the game started while it was asked to end
        for pid, start in more.items():
            if pid not in seen:
                seen[pid] = start
                signal_all({pid: start}, signal.SIGTERM, kill)
        left = {pid: seen[pid] for pid in alive(seen, procs)}
        if not left:
            return report
    report["killed"] = signal_all(left, signal.SIGKILL, kill)
    sleep(step)
    report["left"] = len(alive(left, read()))
    return report
