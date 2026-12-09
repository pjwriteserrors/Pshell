#!/usr/bin/env python3
"""phone.py: the export for the Streams app and what comes back from it, on a
daemon with state of its own (no socket, no player, no network)."""
import atexit
import json
import os
import shutil
import sys
import tempfile
import time
import unittest

TMP = tempfile.mkdtemp(prefix="streams-phone-test-")
atexit.register(shutil.rmtree, TMP, True)
os.environ["XDG_STATE_HOME"] = os.path.join(TMP, "state")
os.environ["XDG_CACHE_HOME"] = os.path.join(TMP, "cache")
os.environ["PSHELL_RUNTIME_DIR"] = os.path.join(TMP, "run")
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

import chat  # noqa: E402
import daemon  # noqa: E402
import mpris  # noqa: E402
import net  # noqa: E402
import phone  # noqa: E402
import player  # noqa: E402
import together  # noqa: E402


class Nothing:
    def __init__(self, *args, **kwargs):
        pass

    def __getattr__(self, name):
        return lambda *args, **kwargs: {}


def make_daemon():
    for module, name in ((mpris, "Mpris"), (player, "Mpv"), (chat, "Chat"), (together, "Together")):
        setattr(module, name, Nothing)
    daemon.STATE = tempfile.mkdtemp(dir=TMP)
    d = daemon.Daemon()
    d.explore_extras = lambda _args: {"meets": [{"id": "x1", "title": "Two meet", "duration": 600, "published": 1, "with": "B", "watched": False}]}
    return d


def video(d, vid, title, published, duration=1200, source="yt:a", description=""):
    d.store.upsert_video(source, {"id": vid, "title": title, "published": published, "duration": duration, "description": description,
                                  "thumb": f"https://i.ytimg.com/vi/{vid}/hqdefault.jpg", "url": f"https://www.youtube.com/watch?v={vid}"})


class Phone(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.d = d = make_daemon()
        now = time.time()
        d.store.run("INSERT INTO source (id, kind, ref, name, url, avatar, favorite) VALUES ('yt:a', 'youtube', 'UCa', 'Rewinside', 'https://www.youtube.com/channel/UCa', '/cache/a.jpg', 1)")
        d.store.run("INSERT INTO source (id, kind, ref, name, url, avatar) VALUES ('tw:b', 'twitch', 'gronkh', 'Gronkh', 'https://www.twitch.tv/gronkh', 'https://static-cdn.jtvnw.net/b.png')")
        d.store.set_meta("avatar-url:yt:a", {"url": "https://yt3.ggpht.com/a.jpg", "at": now})
        for n in range(1, 4):
            video(d, f"vid{n:08d}xx", f"Horror Minecraft Ep. {n}", now - (5 - n) * 86400)
        video(d, "other0000xx", "Minecraft aber verflucht", now - 3600, description="heute wieder ein bisschen Horror Minecraft mit neuen Mods, diesmal aber anders")
        d.store.run("INSERT INTO series (id, name, sources, rule, created) VALUES ('s1', 'Horror Minecraft', '[\"yt:a\"]', ?, ?)", json.dumps({"title": ["Horror Minecraft"]}), now - 30 * 86400)
        for n in range(1, 4):
            d.store.run("INSERT INTO member (series, video, state) VALUES ('s1', ?, 'sure')", f"vid{n:08d}xx")
        d.store.run("INSERT INTO member (series, video, state, why) VALUES ('s1', 'other0000xx', 'maybe', 'Description')")
        d.store.run("INSERT INTO watch (video, position, duration, watched, updated) VALUES ('vid00000001xx', 1200, 1200, 1, ?)", now - 7200)
        d.store.run("INSERT INTO watch (video, position, duration, watched, updated) VALUES ('vid00000002xx', 300, 1200, 0, ?)", now - 3600)
        d.store.run("INSERT INTO audio (video, marks) VALUES ('vid00000002xx', ?)", json.dumps({"intro": [3, 33], "silences": [[100, 104]], "gains": [1, 2]}))
        d.live = {"tw:b": {"title": "Elden Ring", "viewers": 12400, "category": "Elden Ring", "started": now - 600, "url": "https://www.twitch.tv/gronkh", "picture": "https://x/p.jpg", "platform": "twitch"}}
        d.store.run("INSERT INTO live_log (source, started, ended, title, found) VALUES ('tw:b', ?, ?, 'Chatting', 'later')", now - 86400, now - 80000)
        d.discovered = [{"key": "yt:a:cave", "name": "Cave Horror Project", "sourceName": "Rewinside", "sources": ["yt:a"], "count": 9, "seconds": 9000, "newest": now, "why": ["Playlist", "Ep. numbers"],
                         "kind": "playlist", "playlist": "PL1", "numbered": True, "pictures": [{"id": "vid00000003xx", "thumb": ""}], "latest": "Cave 9", "parts": []}]
        cls.records = phone.export(d)

    def test_series_and_episodes(self):
        series = self.records["se:s1"]
        self.assertEqual((series["name"], series["total"], series["watched"], series["left"]), ("Horror Minecraft", 3, 1, 2))
        self.assertEqual(series["next"], "vid00000002xx")
        self.assertEqual(series["avatar"], "https://yt3.ggpht.com/a.jpg")
        self.assertEqual(series["maybe"], 1)
        self.assertEqual(series["rule"], {"title": ["Horror Minecraft"]})
        items = self.records["ep:s1:0"]["items"]
        self.assertEqual([item["i"] for item in items], ["vid00000001xx", "vid00000002xx", "vid00000003xx"])
        self.assertEqual([item["e"] for item in items], [1, 2, 3])
        # YouTube's own pictures are made from the id on the phone
        self.assertEqual(items[0]["th"], "")

    def test_channels_live_plan(self):
        self.assertEqual(self.records["ch:yt:a"]["avatar"], "https://yt3.ggpht.com/a.jpg")
        self.assertTrue(self.records["ch:yt:a"]["favorite"])
        self.assertEqual(self.records["ch:tw:b"]["avatar"], "https://static-cdn.jtvnw.net/b.png")
        self.assertTrue(self.records["ch:tw:b"]["live"])
        live = self.records["live"]["items"]
        self.assertEqual((live[0]["name"], live[0]["viewers"]), ("Gronkh", 12400))
        plan = self.records["plan"]
        self.assertTrue(plan["monday"] <= time.time())
        if any(item["missed"] for item in plan["items"]):
            self.assertEqual(next(item for item in plan["items"] if item["missed"])["title"], "Chatting")

    def test_progress_marks_maybe_explore(self):
        self.assertEqual(self.records["w:vid00000002xx"]["pos"], 300)
        self.assertTrue(self.records["w:vid00000001xx"]["watched"])
        self.assertEqual(self.records["mk:vid00000002xx"], {"intro": [3, 33], "silences": [[100, 104]]})
        maybe = self.records["maybe"]["items"][0]
        self.assertEqual(maybe["video"], "other0000xx")
        self.assertEqual(maybe["hit"]["word"], "Horror Minecraft")
        self.assertTrue(maybe["hit"]["before"].endswith("bisschen"))
        self.assertEqual(self.records["explore"]["items"][0]["videos"], ["vid00000003xx"])
        self.assertEqual(self.records["together"]["items"][0]["with"], "B")
        self.assertTrue(any(item["i"] == "other0000xx" for item in self.records["feed:0"]["items"]))
        self.assertEqual([item["id"] for item in self.records["tonight"]["items"]][:1], ["vid00000002xx"])
        # every record fits pcore's limits
        for rid, fields in self.records.items():
            self.assertTrue(phone.ok_id(rid), rid)
            self.assertLess(len(json.dumps(fields)), 64 * 1024, rid)

    def test_write_only_when_changed(self):
        path = os.path.join(TMP, "phone.json")
        self.assertTrue(phone.write(self.d, path))
        self.assertFalse(phone.write(self.d, path))
        with open(path) as handle:
            self.assertIn("se:s1", json.load(handle)["records"])


class FromThePhone(unittest.TestCase):
    def setUp(self):
        self.d = d = make_daemon()
        d.store.run("DELETE FROM watch")
        d.store.run("INSERT OR IGNORE INTO source (id, kind, ref, name, url) VALUES ('yt:a', 'youtube', 'UCa', 'Rewinside', '')")
        for n in range(1, 4):
            video(d, f"vid{n:08d}xx", f"Horror Minecraft Ep. {n}", 1000 + n)
        d.store.run("INSERT OR REPLACE INTO series (id, name, sources, rule, created) VALUES ('s1', 'Horror Minecraft', '[\"yt:a\"]', '{}', 0)")
        for n in range(1, 4):
            d.store.run("INSERT OR REPLACE INTO member (series, video, state) VALUES ('s1', ?, 'sure')", f"vid{n:08d}xx")

    def test_progress_newer_wins(self):
        d = self.d
        done = phone.apply(d, {"w:vid00000001xx": {"pos": 400, "dur": 1200, "watched": False, "at": 2000}})
        self.assertEqual(done, ["w:vid00000001xx"])
        row = d.store.one("SELECT * FROM watch WHERE video = 'vid00000001xx'")
        self.assertEqual((row["position"], row["updated"]), (400, 2000))
        # older than what is known: kept as it is
        phone.apply(d, {"w:vid00000001xx": {"pos": 10, "dur": 1200, "at": 1500}})
        self.assertEqual(d.store.one("SELECT position FROM watch WHERE video = 'vid00000001xx'")["position"], 400)
        # 90 % is watched, and the export says the same back
        phone.apply(d, {"w:vid00000001xx": {"pos": 1100, "dur": 1200, "at": 3000}})
        row = d.store.one("SELECT * FROM watch WHERE video = 'vid00000001xx'")
        self.assertEqual(row["watched"], 1)
        self.assertEqual(phone.progress_fields(row), {"pos": 1100, "dur": 1200, "watched": True, "at": 3000})
        # unknown videos are no error
        self.assertEqual(phone.apply(d, {"w:nothere": {"pos": 1, "at": 1}}), ["w:nothere"])

    def test_decisions(self):
        d = self.d
        d.store.run("INSERT OR REPLACE INTO member (series, video, state) VALUES ('s1', 'vid00000003xx', 'maybe')")
        phone.apply(d, {"do:1": {"op": "teach", "args": {"series": "s1", "video": "vid00000003xx", "answer": "yes"}, "at": 1}})
        self.assertEqual(d.store.one("SELECT state, taught FROM member WHERE video = 'vid00000003xx'"), {"state": "sure", "taught": "yes"})
        phone.apply(d, {"do:2": {"op": "mark", "args": {"video": "vid00000002xx", "upTo": "s1"}}})
        self.assertEqual(d.store.one("SELECT COUNT(*) AS n FROM watch WHERE watched = 1")["n"], 2)
        phone.apply(d, {"do:3": {"op": "dismiss", "args": {"key": "yt:a:x"}}})
        self.assertIn("yt:a:x", d.store.get_meta("dismissed-suggestions"))
        phone.apply(d, {"do:4": {"op": "source", "args": {"id": "yt:a", "favorite": True, "notify": "all"}}})
        self.assertEqual(d.store.one("SELECT favorite, notify FROM source WHERE id = 'yt:a'"), {"favorite": 1, "notify": "all"})
        phone.apply(d, {"do:5": {"op": "series", "args": {"id": "s1", "notify": "silent", "rule": {"not": ["Shorts"]}}}})
        self.assertEqual(json.loads(d.store.one("SELECT rule FROM series WHERE id = 's1'")["rule"]), {"not": ["Shorts"]})
        # what the phone may not ask for is dropped, and still counts as taken in
        self.assertEqual(phone.apply(d, {"do:6": {"op": "quit"}}), ["do:6"])
        self.assertFalse(d.stop)


class Streams(unittest.TestCase):
    def test_vod_picture_and_original_sound(self):
        info = {"duration": 600, "title": "x", "language": "de", "formats": [
            {"format_id": "137", "protocol": "https", "url": "https://v/137?expire=1999999999", "vcodec": "avc1.640028", "acodec": "none", "height": 1080, "tbr": 4000},
            {"format_id": "248", "protocol": "https", "url": "https://v/248", "vcodec": "vp9", "acodec": "none", "height": 1080, "tbr": 3000},
            {"format_id": "401", "protocol": "https", "url": "https://v/401", "vcodec": "av01", "acodec": "none", "height": 2160, "tbr": 9000},
            {"format_id": "140-1", "protocol": "https", "url": "https://a/en", "vcodec": "none", "acodec": "mp4a.40.2", "language": "en", "format_note": "English (dubbed-auto)", "abr": 129},
            {"format_id": "140-0", "protocol": "https", "url": "https://a/de", "vcodec": "none", "acodec": "mp4a.40.2", "language": "de", "format_note": "German original", "language_preference": 10, "abr": 129},
            {"format_id": "95", "protocol": "m3u8_native", "url": "https://h/95", "vcodec": "avc1", "acodec": "mp4a", "height": 720},
        ]}
        found = phone.phone_streams(info)
        self.assertEqual((found["video"], found["audio"], found["height"], found["hls"]), ("https://v/137?expire=1999999999", "https://a/de", 1080, ""))
        self.assertEqual(found["expires"], 1999999999)

    def test_live_is_hls(self):
        info = {"is_live": True, "formats": [
            {"protocol": "m3u8_native", "url": "https://h/160p", "vcodec": "avc1", "acodec": "mp4a", "height": 160},
            {"protocol": "m3u8_native", "url": "https://h/1080p", "vcodec": "avc1", "acodec": "mp4a", "height": 1080},
            {"protocol": "m3u8_native", "url": "https://h/audio", "vcodec": "none", "acodec": "mp4a"},
        ]}
        found = phone.phone_streams(info)
        self.assertEqual((found["hls"], found["live"]), ("https://h/1080p", True))

    def test_nothing_playable(self):
        with self.assertRaises(net.Failure):
            phone.phone_streams({"formats": []})


if __name__ == "__main__":
    unittest.main()
