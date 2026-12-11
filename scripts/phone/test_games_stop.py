#!/usr/bin/python3
"""Ending a game from the phone (scripts/games_stop.py, games.py stop): which
processes are the game (Steam's reaper and what is below it, a games.py
watcher's tree and session, never the watcher or anything else), its
windows, and the way it ends – asked through its windows, then SIGTERM,
then SIGKILL. The last tests end processes the test started itself.

  scripts/phone/test_games_stop.py
"""

import os
import signal
import subprocess
import sys
import textwrap
import time
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))

import games_stop  # noqa: E402


def proc(ppid, parts, sid=None, start=100.0, zombie=False):
    return {"ppid": ppid, "sid": sid if sid is not None else ppid, "start": start, "parts": parts, "zombie": zombie}


def world():
    """steam (10) → reaper of 1245620 (20) → proton (21) → eldenring.exe (22);
    a reaper of another game (30); a games.py watcher (40) of custom:hk with
    its game (41) and a wine process that left its tree (42, still its session);
    the user's other things (50, 51)."""
    return {
        10: proc(1, ["/usr/bin/steam"]),
        20: proc(10, ["/home/u/.steam/ubuntu12_32/reaper", "SteamLaunch", "AppId=1245620", "--", "proton"], start=500.0),
        21: proc(20, ["python3", "/proton", "waitforexitandrun", "eldenring.exe"]),
        22: proc(21, ["Z:\\games\\ELDEN RING\\Game\\eldenring.exe"]),
        30: proc(10, ["/home/u/.steam/ubuntu12_32/reaper", "SteamLaunch", "AppId=570", "--", "dota2"]),
        31: proc(30, ["/games/dota2"]),
        40: proc(1, ["python3", "games.py", "_play", "custom:hk"], sid=40, start=900.0),
        41: proc(40, ["/games/hk/hollow_knight.x86_64"], sid=40),
        42: proc(1, ["wineserver"], sid=40),
        50: proc(1, ["firefox"], sid=50),
        51: proc(50, ["firefox", "-contentproc"], sid=50),
    }


class Finding(unittest.TestCase):
    def test_appids(self):
        self.assertEqual(games_stop.appids_of("steam:1245620"), {"1245620"})
        self.assertEqual(games_stop.appids_of("shortcut:3000000001"), {"3000000001"})
        self.assertEqual(games_stop.appids_of("custom:hk", "3000000002"), {"3000000002"})
        self.assertEqual(games_stop.appids_of("custom:hk"), set())

    def test_a_steam_game_is_its_reaper_and_below(self):
        procs = world()
        found = games_stop.roots(procs, "steam:1245620", {"1245620"}, [])
        self.assertEqual(found, [(20, "reaper")])
        self.assertEqual(games_stop.members(procs, found), {20, 21, 22})
        self.assertEqual(games_stop.since(procs, found), 500)

    def test_a_watched_game_is_its_tree_and_session_not_the_watcher(self):
        procs = world()
        markers = [{"id": "custom:hk", "pid": 40, "started": 899}, {"id": "custom:other", "pid": 50, "started": 1}]
        found = games_stop.roots(procs, "custom:hk", set(), markers)
        self.assertEqual(found, [(40, "watcher")])
        self.assertEqual(games_stop.members(procs, found), {41, 42})
        self.assertEqual(games_stop.since(procs, found, markers), 899)

    def test_a_marker_whose_pid_is_used_again_is_no_game(self):
        procs = world()
        self.assertEqual(games_stop.roots(procs, "custom:hk", set(), [{"id": "custom:hk", "pid": 40, "started": 100}]), [])

    def test_never_this_process_or_what_it_runs_under(self):
        procs = world()
        me, parent = os.getpid(), os.getppid()
        procs[parent] = proc(20, ["sh"])
        procs[me] = proc(parent, ["python3", "test"])
        self.assertEqual(games_stop.members(procs, [(20, "reaper")]), {21, 22})

    def test_windows_of_the_game(self):
        procs = world()
        procs[60] = proc(10, ["/usr/bin/gamescope", "-f", "--"])
        procs[20]["ppid"] = 60
        windows = [
            {"id": 1, "app_id": "steam_app_1245620", "pid": 999},        # Proton's, by its AppId
            {"id": 2, "app_id": "eldenring.exe", "pid": 7},              # Wine through xwayland-satellite, by name
            {"id": 3, "app_id": "gamescope", "pid": 60},                 # the gamescope it runs in
            {"id": 4, "app_id": "steam", "pid": 22},                     # Steam's own: never
            {"id": 5, "app_id": "firefox", "pid": 50},
            {"id": 6, "app_id": "steam_app_570", "pid": 31},             # another game
        ]
        pids = games_stop.members(procs, [(20, "reaper")])
        self.assertEqual(games_stop.windows_of(windows, procs, pids, {"1245620"}), [1, 2, 3])


class World:
    """Processes that end when asked the way they are told to."""

    def __init__(self, procs, on_close=(), on_term=(), stubborn=()):
        self.procs = procs
        self.on_close, self.on_term, self.stubborn = set(on_close), set(on_term), set(stubborn)
        self.closed, self.signals, self.now = [], [], 0.0

    def read(self):
        return {pid: dict(entry) for pid, entry in self.procs.items()}

    def close(self, wid):
        self.closed.append(wid)
        for pid in self.on_close:
            self.procs.pop(pid, None)

    def kill(self, pid, sig):
        if pid not in self.procs:
            raise ProcessLookupError(pid)
        self.signals.append((pid, sig))
        if sig == signal.SIGKILL or (sig == signal.SIGTERM and pid not in self.stubborn):
            self.procs.pop(pid, None)

    def sleep(self, seconds):
        self.now += seconds

    def clock(self):
        return self.now


class Ending(unittest.TestCase):
    def run_stop(self, w, windows, game="steam:1245620", appids=("1245620",), markers=()):
        return games_stop.stop(game, set(appids), list(markers), read=w.read, windows=lambda: windows, close=w.close,
                               kill=w.kill, sleep=w.sleep, clock=w.clock)

    def test_the_window_closes_and_the_game_ends(self):
        w = World(world(), on_close={20, 21, 22})
        report = self.run_stop(w, [{"id": 7, "app_id": "steam_app_1245620", "pid": 22}])
        self.assertEqual((report["running"], report["closed"], report["ended"], report["terminated"]), (True, 1, True, 0))
        self.assertEqual(report["since"], 500)
        self.assertEqual((w.closed, w.signals), ([7], []))
        self.assertLess(w.now, 1)

    def test_a_game_that_stays_is_terminated_after_the_wait(self):
        w = World(world())
        report = self.run_stop(w, [{"id": 7, "app_id": "steam_app_1245620", "pid": 22}])
        self.assertEqual((report["ended"], report["terminated"], report["killed"]), (False, 3, 0))
        self.assertEqual(sorted(pid for pid, _sig in w.signals), [20, 21, 22])
        self.assertGreaterEqual(w.now, 10)
        # the other game and the rest are left alone
        self.assertTrue({10, 30, 31, 40, 41, 42, 50, 51} <= set(w.procs))

    def test_what_ignores_sigterm_is_killed(self):
        w = World(world(), stubborn={22})
        report = self.run_stop(w, [])
        self.assertEqual((report["closed"], report["terminated"], report["killed"], report["left"]), (0, 3, 1, 0))
        self.assertIn((22, signal.SIGKILL), w.signals)
        self.assertLess(w.now, 5)

    def test_a_watched_game_spares_its_watcher(self):
        w = World(world())
        report = self.run_stop(w, [], game="custom:hk", appids=(), markers=[{"id": "custom:hk", "pid": 40, "started": 899}])
        self.assertEqual(sorted(pid for pid, _sig in w.signals), [41, 42])
        self.assertIn(40, w.procs)
        self.assertEqual(report["since"], 899)

    def test_nothing_runs(self):
        w = World(world())
        report = self.run_stop(w, [], game="steam:1", appids=("1",))
        self.assertEqual((report["running"], report["closed"], report["terminated"]), (False, 0, 0))
        self.assertEqual(w.signals, [])


GAME = textwrap.dedent("""
    import os, signal, subprocess, sys, time
    if sys.argv[1] == "watcher":
        # games.py's watcher: the game in its session; it waits like _play does
        game = subprocess.Popen([sys.executable, __file__, "game"])
        print(game.pid, flush=True)
        game.wait()
        time.sleep(30)
    elif sys.argv[1] == "game":
        # a process that leaves the tree (Proton's wineserver), one that ignores SIGTERM
        if os.fork() == 0:
            if os.fork() == 0:
                time.sleep(60)
            os._exit(0)
        subprocess.Popen([sys.executable, __file__, "stubborn"])
        time.sleep(60)
    elif sys.argv[1] == "stubborn":
        signal.signal(signal.SIGTERM, signal.SIG_IGN)
        time.sleep(60)
    else:
        time.sleep(60)
""")


class RealProcesses(unittest.TestCase):
    """The test's own processes: a watcher with a game that forks one away
    and one that ignores SIGTERM, and a bystander in a session of its own."""

    def setUp(self):
        self.folder = Path(os.environ.get("TMPDIR", "/tmp")) / f"pshell-games-stop-{os.getpid()}"
        self.folder.mkdir(parents=True, exist_ok=True)
        self.script = self.folder / "fake_game.py"
        self.script.write_text(GAME)
        self.watcher = subprocess.Popen([sys.executable, str(self.script), "watcher"], stdout=subprocess.PIPE, start_new_session=True, text=True)
        self.game = int(self.watcher.stdout.readline())
        self.bystander = subprocess.Popen([sys.executable, str(self.script), "bystander"], start_new_session=True)
        time.sleep(0.6)

    def tearDown(self):
        for pid in self.session():
            try:
                os.kill(pid, signal.SIGKILL)
            except ProcessLookupError:
                pass
        for process in (self.watcher, self.bystander):
            if process.poll() is None:
                process.kill()
            process.wait()
        self.watcher.stdout.close()
        self.script.unlink(missing_ok=True)
        self.folder.rmdir()

    def session(self):
        return {pid for pid, entry in games_stop.table().items()
                if entry["sid"] == self.watcher.pid and pid != self.watcher.pid and not entry["zombie"]}

    def test_the_game_ends_its_watcher_and_others_stay(self):
        self.assertEqual(len(self.session()), 3, games_stop.table().get(self.game))
        markers = [{"id": "custom:test", "pid": self.watcher.pid, "started": int(time.time())}]
        report = games_stop.stop("custom:test", set(), markers, wait=1, grace=1.5, windows=lambda: [], close=lambda _wid: None)
        self.assertEqual((report["running"], report["terminated"], report["killed"], report["left"]), (True, 3, 1, 0), report)
        self.assertEqual(self.session(), set())
        self.assertIsNone(self.watcher.poll())
        self.assertIsNone(self.bystander.poll())


if __name__ == "__main__":
    unittest.main()
