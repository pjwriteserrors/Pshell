#!/usr/bin/python3
"""Studio's look and pictures of the day (features/studio.py) without the
theme pipeline: the scripts are scripted, nothing is applied.

  scripts/phone/test_studio.py
"""

import asyncio
import json
import os
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

from pshell_phone.features import studio  # noqa: E402


def look(**changes):
    base = {"device": "pc", "wallpaper": "/home/lu/Pictures/Wallpapers/Space/space.png", "wallpaperName": "space.png",
            "theme": "/home/lu/Pictures/Wallpapers/Space", "themeName": "Space", "backend": "pshell", "palette": "pro",
            "style": "dark", "combination": "", "motion": "style:unfold", "branch": "main", "icons": "Papirus-Wal",
            "cursor": "Pshell", "cursorSize": 22}
    return dict(base, **changes)


def everything(_plugin):
    return True


class Dailies(unittest.TestCase):
    LISTING = {
        "entries": [
            {"provider": "bing", "headline": "A breath of wild", "image_title": "Deer at dawn", "title": "Deer at dawn (© someone)",
             "credit": "© someone", "date": "2026-12-10", "candidate_id": "Deer", "media_type": "image",
             "media_path": "/d/bing/media.jpg", "preview_path": "/p/bing.png"},
            {"provider": "moewalls", "title": "Winter cat", "date": "2026-12-01", "candidate_id": "21851", "media_type": "video",
             "media_path": "/d/moe/media.mp4", "preview_path": "/p/moe.png"},
        ],
        "applied": {"provider": "bing", "candidate_id": "Deer"},
    }

    def test_every_source_in_order(self):
        items = studio.dailies_of(self.LISTING, lambda path: f"/blob/{path}")
        self.assertEqual([i["provider"] for i in items], ["bing", "apod", "commons", "wallhaven", "moewalls", "motionbgs"])
        self.assertEqual([i["name"] for i in items], ["Bing", "NASA", "Commons", "Wallhaven", "MoeWalls", "MotionBGs"])
        bing = items[0]
        self.assertEqual((bing["title"], bing["detail"], bing["credit"], bing["kind"]), ("A breath of wild", "Deer at dawn", "© someone", "image"))
        self.assertEqual((bing["preview"], bing["picture"], bing["current"]), ("/blob//p/bing.png", "/blob//d/bing/media.jpg", True))

    def test_video_has_no_picture_and_empty_sources_nothing(self):
        items = {i["provider"]: i for i in studio.dailies_of(self.LISTING, lambda path: f"/blob/{path}")}
        moe = items["moewalls"]
        self.assertEqual((moe["kind"], moe["picture"], moe["current"], moe["title"]), ("video", None, False, "Winter cat"))
        self.assertEqual((items["apod"]["title"], items["apod"]["preview"], items["apod"]["picture"], items["apod"]["current"]), ("", None, None, False))


class FindTheme(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.library = Path(self.tmp.name)
        (self.library / "Space").mkdir()
        (self.library / "Space" / "space.png").write_bytes(b"x")
        (self.library / "loose.jpg").write_bytes(b"x")

    def tearDown(self):
        self.tmp.cleanup()

    def test_by_path_name_or_entry(self):
        here = str(self.library / "Space")
        self.assertEqual(studio.find_theme(look(theme=here), self.library), here)
        self.assertEqual(studio.find_theme(look(), self.library), here)
        self.assertEqual(studio.find_theme(look(wallpaperName="loose.jpg"), self.library), str(self.library / "loose.jpg"))
        self.assertEqual(studio.find_theme(look(wallpaperName="other.png"), self.library), here)
        self.assertEqual(studio.find_theme(look(wallpaperName="other.png", themeName="Gone"), self.library), "")


class PlanTake(unittest.TestCase):
    def test_nothing_differs(self):
        here = look(theme="/home/pj/Pictures/Wallpapers/Space")
        self.assertEqual(studio.plan_take(look(), here, here["theme"], [], [], everything), ([], []))

    def test_each_part(self):
        here = look(theme="/w/Plane", wallpaperName="plane.jpg", motion="style:fade", icons="Adwaita", cursorSize=24, branch="main")
        steps, missing = studio.plan_take(look(branch="neon"), here, "/w/Space", [], ["main", "neon"], everything)
        self.assertEqual([parts for parts, _ in steps], [["wallpaper"], ["motion"], ["icons", "cursor"], ["branch"]])
        self.assertEqual(steps[0][1], ["bash", "apply_theme_selection.sh", "/w/Space", "--style", "dark", "--palette", "pro"])
        self.assertEqual(steps[2][1], ["python3", "appearance_themes.py", "apply", "--icon", "Papirus-Wal", "--cursor", "Pshell", "--cursor-size", "22"])
        self.assertEqual(steps[3][1], ["python3", "branch_styles.py", "switch", "neon"])
        self.assertEqual(missing, [])

    def test_palette_of_another_engine_is_left_out(self):
        here = look(theme="/w/Space", backend="wallust", palette="kmeans", style="light")
        steps, missing = studio.plan_take(look(), here, "/w/Space", [], [], everything)
        self.assertEqual(steps, [(["palette"], ["bash", "apply_theme_selection.sh", "/w/Space", "--style", "dark"])])

    def test_a_wallpaper_not_here_is_missing(self):
        here = look(theme="/w/Plane", wallpaperName="plane.jpg")
        steps, missing = studio.plan_take(look(), here, "", [], [], everything)
        self.assertEqual((steps, missing), ([], ["wallpaper"]))

    def test_combination_stands_for_wallpaper_and_motion(self):
        here = look(theme="/w/Plane", wallpaperName="plane.jpg", motion="style:fade", combination="")
        steps, _ = studio.plan_take(look(combination="Evening"), here, "/w/Space", ["Evening"], [], everything)
        self.assertEqual(steps, [(["combination"], ["python3", "combinations.py", "apply", "--name", "Evening", "--skip-branch"])])
        # not saved here: the parts themselves
        steps, _ = studio.plan_take(look(combination="Evening"), here, "/w/Space", [], [], everything)
        self.assertEqual([parts for parts, _ in steps], [["wallpaper"], ["motion"]])

    def test_switched_off_parts_are_missing(self):
        here = look(theme="/w/Space", motion="style:fade", icons="Adwaita", branch="main")
        steps, missing = studio.plan_take(look(branch="neon"), here, "/w/Space", [], ["neon"], lambda plugin: plugin == "studio-wallpaper")
        self.assertEqual(steps, [])
        self.assertEqual(missing, ["motion", "icons", "branch"])
        _, missing = studio.plan_take(look(branch="gone"), here, "/w/Space", [], ["neon"], everything)
        self.assertIn("branch", missing)


class FakeHub:
    def __init__(self):
        self.actions = {}
        self.blobs = type("Blobs", (), {"offer": staticmethod(lambda path: f"/blob/{path}")})()

    def action(self, topic, name, kinds=("phone", "shell", "cli")):
        def register(function):
            self.actions[(topic, name)] = function
            return function
        return register

    def on(self, _plugin):
        return True


class Process:
    def __init__(self, code, out):
        self.returncode, self.out = code, out

    async def communicate(self):
        return self.out.encode(), b""


class Actions(unittest.TestCase):
    """take / dailies / dailyAuto with the scripts scripted."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.saved_env = os.environ.get("XDG_STATE_HOME")
        os.environ["XDG_STATE_HOME"] = self.tmp.name
        self.ran = []
        self.answers = {}

        async def exec_(*command, **_):
            self.ran.append([Path(part).name if "/" in part else part for part in command])
            script = Path(command[1]).name if len(command) > 1 else ""
            key = f"{script} {command[2] if len(command) > 2 else ''}".strip()
            return Process(0, self.answers.get(key, ""))

        self.saved = studio.asyncio.create_subprocess_exec
        studio.asyncio.create_subprocess_exec = exec_
        self.hub = FakeHub()
        self.daemon = type("Daemon", (), {"background": [], "server": type("Server", (), {"app": type("App", (), {
            "router": type("Router", (), {"add_put": staticmethod(lambda *a: None)})()})()})()})()
        studio.setup(self.hub, self.daemon)

    def tearDown(self):
        studio.asyncio.create_subprocess_exec = self.saved
        if self.saved_env is None:
            os.environ.pop("XDG_STATE_HOME", None)
        else:
            os.environ["XDG_STATE_HOME"] = self.saved_env
        self.tmp.cleanup()

    def call(self, name, args=None):
        return asyncio.run(self.hub.actions[("studio", name)](None, args or {}))

    def test_take_runs_what_differs(self):
        here = look(theme=self.tmp.name, icons="Adwaita")
        self.answers["look.py current"] = json.dumps(here)
        self.answers["combinations.py list"] = json.dumps({"combinations": []})
        result = self.call("take", {"look": look(theme=self.tmp.name)})
        self.assertEqual(result, {"applied": ["icons"], "missing": []})
        self.assertIn(["python3", "appearance_themes.py", "apply", "--icon", "Papirus-Wal"], self.ran)
        self.assertFalse(any("apply_theme_selection.sh" in command for command in self.ran))

    def test_dailies_and_auto(self):
        self.answers["wallpaper_of_day.py --list"] = json.dumps(Dailies.LISTING)
        data = self.call("dailies", {"fetch": True})
        self.assertEqual(self.ran[0][1:], ["wallpaper_of_day.py", "--fetch-all"])
        self.assertEqual((len(data["providers"]), data["auto"]), (6, ""))
        self.assertEqual(self.call("dailyAuto", {"provider": "apod"}), {"auto": "apod"})
        self.assertEqual(studio.read_auto(), {"provider": "apod", "applied": ""})
        self.assertEqual(self.call("dailies")["auto"], "apod")
        self.assertEqual(self.call("dailyAuto", {"provider": ""}), {"auto": ""})
        with self.assertRaises(studio.Refused):
            self.call("dailyAuto", {"provider": "nonsense"})
        self.assertEqual(len(self.daemon.background), 1)


class Adopt(unittest.TestCase):
    """adopt: a picture of the downloads folder moves into the library."""

    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        root = Path(self.tmp.name)
        self.downloads, self.library = root / "Downloads", root / "Wallpapers"
        self.downloads.mkdir()
        self.library.mkdir()
        (self.library / "beach.jpg").write_bytes(b"old")
        (self.downloads / "beach.jpg").write_bytes(b"new")
        (self.downloads / "notes.txt").write_text("x")
        (root / "elsewhere.png").write_bytes(b"x")
        self.saved = os.environ.get("PSHELL_PHONE_DOWNLOADS"), studio.library
        os.environ["PSHELL_PHONE_DOWNLOADS"] = str(self.downloads)
        studio.library = lambda: self.library
        self.hub = FakeHub()
        self.spawned = []
        self.hub.spawn = lambda coroutine: (self.spawned.append(coroutine), coroutine.close())
        daemon = type("Daemon", (), {"background": [], "server": type("Server", (), {"app": type("App", (), {
            "router": type("Router", (), {"add_put": staticmethod(lambda *a: None)})()})()})()})()
        studio.setup(self.hub, daemon)

    def tearDown(self):
        if self.saved[0] is None:
            os.environ.pop("PSHELL_PHONE_DOWNLOADS", None)
        else:
            os.environ["PSHELL_PHONE_DOWNLOADS"] = self.saved[0]
        studio.library = self.saved[1]
        self.tmp.cleanup()

    def adopt(self, path):
        return asyncio.run(self.hub.actions[("studio", "adopt")](None, {"path": str(path)}))

    def test_moved_under_a_free_name_and_applied(self):
        result = self.adopt(self.downloads / "beach.jpg")
        self.assertEqual(result, {"path": str(self.library / "beach (1).jpg")})
        self.assertEqual((self.library / "beach (1).jpg").read_bytes(), b"new")
        self.assertEqual((self.library / "beach.jpg").read_bytes(), b"old")
        self.assertFalse((self.downloads / "beach.jpg").exists())
        self.assertEqual(len(self.spawned), 1)

    def test_only_pictures_of_the_downloads_folder(self):
        for path in (self.downloads / "notes.txt", Path(self.tmp.name) / "elsewhere.png", self.downloads / "gone.jpg",
                     self.downloads / ".." / "elsewhere.png", ""):
            with self.assertRaises(studio.Refused) as caught:
                self.adopt(path)
            self.assertEqual(caught.exception.code, "bad-path")
        self.assertEqual(self.spawned, [])


if __name__ == "__main__":
    unittest.main()
