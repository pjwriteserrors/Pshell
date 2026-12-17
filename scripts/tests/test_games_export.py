#!/usr/bin/python3
"""What scripts/games.py hands the phone's Games app through the sync
(docs/games-app.md): records per PC, Steam's public pictures, sessions with
where they were played, guides, the streamed marks; no desktop, no network.

  python3 -m unittest scripts/tests/test_games_export.py
"""

import json
import os
import sys
import tempfile
import time
import unittest
from pathlib import Path
from unittest import mock

SCRIPTS = Path(__file__).resolve().parents[1]
TEMP = tempfile.mkdtemp(prefix="games-export-test-")
os.environ["XDG_CACHE_HOME"] = os.path.join(TEMP, "cache")
os.environ["XDG_STATE_HOME"] = os.path.join(TEMP, "state")
sys.path.insert(0, str(SCRIPTS))

import games  # noqa: E402

NOW = 1_800_000_000


def library():
    return {"steam": True, "games": [
        {"id": "steam:1245620", "kind": "steam", "appid": "1245620", "name": "ELDEN RING", "playtime": 8880, "lastPlayed": NOW - 7200,
         "week": 190, "art": {"cover": "/s/c.jpg", "hero": "/s/h.jpg", "logo": "/s/l.png"}, "coop": ["online"], "genres": ["RPG", "Action"]},
        {"id": "custom:ab12", "kind": "custom", "name": "Tiny Glade", "playtime": 30, "lastPlayed": NOW - 86400 * 90,
         "art": {"cover": "/c/cover.jpg"}, "artChoice": "sgdb:9", "coop": None, "hidden": True, "missing": True},
        {"id": "shortcut:" + "9" * 80, "kind": "shortcut", "name": "Too long", "art": {}},
    ]}


class Export(unittest.TestCase):
    def test_records(self):
        sessions = {"steam:1245620": [[NOW - 86400 * 100, NOW - 86400 * 100 + 3600], [NOW - 7200 - 6600, NOW - 7200], [NOW - 600, NOW - 60]]}
        streamed = [[NOW - 300, "PJ's A55"], ["bad", "x"]]
        guides = {"steam:1245620": {"name": "ELDEN RING", "tabs": [{"url": "https://eldenring.wiki.fextralife.com/", "title": "Wiki", "host": "fextralife"},
                                                                   {"url": "file:///etc/passwd", "title": "no"}]}}
        with mock.patch.object(games, "load", return_value={"games": {}, "custom": []}):
            records = games.export_records(library(), sessions, streamed, guides, "iseeu", "pc", NOW, partydeck=True, kept={})
        self.assertEqual(set(records), {"pc:iseeu", "g:iseeu:steam:1245620", "g:iseeu:custom:ab12"})
        self.assertEqual(records["pc:iseeu"], {"name": "iseeu", "kind": "pc", "at": NOW, "steam": True, "partydeck": True, "count": 2})
        elden = records["g:iseeu:steam:1245620"]
        self.assertEqual(elden["cover"], games.ASSETS + "steam/apps/1245620/library_600x900.jpg")
        self.assertEqual(elden["header"], games.ASSETS + "steam/apps/1245620/header.jpg")
        self.assertEqual(elden["art"], ["cover", "hero"])
        # the session of 100 days ago is left out; the streamed one says where
        self.assertEqual(elden["sessions"], [[NOW - 13800, NOW - 7200, ""], [NOW - 600, NOW - 60, "PJ's A55"]])
        self.assertEqual(elden["guides"], [{"url": "https://eldenring.wiki.fextralife.com/", "title": "Wiki", "host": "fextralife"}])
        self.assertEqual((elden["playtime"], elden["last"], elden["week"], elden["coop"]), (8880, NOW - 7200, 190, ["online"]))
        glade = records["g:iseeu:custom:ab12"]
        # its own cover from SteamGridDB: no store pictures, the PC's through the link
        self.assertEqual((glade["cover"], glade["art"], glade["hidden"], glade["installed"]), ("", ["cover"], True, False))
        self.assertTrue(all(len(rid) <= 80 for rid in records))
        json.dumps(records)

    def test_written_atomically_with_host(self):
        with mock.patch.object(games, "collect", return_value=library()), \
                mock.patch.object(games, "store_items", return_value=None), \
                mock.patch.object(games.host, "hostname", return_value="iseeu.lan"), \
                mock.patch.object(games.host, "profile_name", return_value="pc"):
            games.write_export()
        data = json.loads(games.EXPORT.read_text())
        self.assertEqual(data["host"], "iseeu")
        self.assertIn("g:iseeu:steam:1245620", data["records"])
        self.assertEqual([p.name for p in games.EXPORT.parent.iterdir()], ["phone.json"])

    def test_public_addresses_and_thumb(self):
        """Steam's own addresses (hashed folders of newer apps) as public_art
        found them; a game without a public cover carries a small one."""
        public = {"1245620": {"cover": games.ASSETS + "steam/apps/1245620/abc/library_600x900.jpg?t=1", "hero": "", "header": "h"}}
        made = []

        def thumb(path):
            made.append(path)
            return "QUJD"
        records = games.export_records(library(), {}, [], {}, "iseeu", "pc", NOW, kept={}, public=public, thumb=thumb)
        elden = records["g:iseeu:steam:1245620"]
        self.assertEqual((elden["cover"], elden["hero"], elden["header"]), (public["1245620"]["cover"], "", "h"))
        self.assertNotIn("thumb", elden)
        self.assertEqual(records["g:iseeu:custom:ab12"]["thumb"], "QUJD")
        self.assertEqual(made, ["/c/cover.jpg"])
        # a store app the store does not know: no address, the thumb instead
        unknown = {"id": "steam:4690330", "kind": "steam", "appid": "4690330", "name": "Gone", "art": {"header": "/g/header.jpg"}}
        records = games.export_records({"games": [unknown]}, {}, [], {}, "iseeu", "pc", NOW, kept={},
                                       public={"4690330": {"cover": "", "hero": "", "header": ""}}, thumb=thumb)
        self.assertEqual((records["g:iseeu:steam:4690330"]["cover"], records["g:iseeu:steam:4690330"]["thumb"]), ("", "QUJD"))

    def test_public_art_asks_the_store_once_a_week(self):
        games.PUBLIC_ART.unlink(missing_ok=True)
        assets = {"asset_url_format": "steam/apps/3527290/${FILENAME}?t=9", "library_capsule": "aa/library_600x900.jpg",
                  "library_capsule_2x": "aa/library_600x900_2x.jpg", "library_hero_2x": "bb/library_hero_2x.jpg", "header": "cc/header.jpg"}
        asked = []

        def items(appids):
            asked.append(list(appids))
            return {"3527290": assets}
        found = games.public_art(["3527290", "4690330", ""], now=NOW, items=items)
        self.assertEqual(found["3527290"], {"cover": games.ASSETS + "steam/apps/3527290/aa/library_600x900.jpg?t=9",
                                            "hero": games.ASSETS + "steam/apps/3527290/bb/library_hero_2x.jpg?t=9",
                                            "header": games.ASSETS + "steam/apps/3527290/cc/header.jpg?t=9"})
        self.assertEqual(found["4690330"], {"cover": "", "hero": "", "header": ""})
        self.assertEqual(asked, [["3527290", "4690330"]])
        games.public_art(["3527290"], now=NOW + 86400, items=items)
        self.assertEqual(len(asked), 1)
        games.public_art(["3527290"], now=NOW + 8 * 86400, items=items)
        self.assertEqual(asked[-1], ["3527290"])

    def test_list_does_not_wait_for_the_store(self):
        games.PUBLIC_ART.unlink(missing_ok=True)
        with mock.patch.object(games, "store_items", side_effect=AssertionError("asked")), \
                mock.patch.object(games, "export_later") as later, \
                mock.patch.object(games.host, "hostname", return_value="iseeu"), \
                mock.patch.object(games.host, "profile_name", return_value="pc"):
            games.write_export(library(), ask=False)
        later.assert_called_once()
        self.assertEqual(json.loads(games.EXPORT.read_text())["records"]["g:iseeu:steam:1245620"]["cover"], games.cdn_art("1245620")["cover"])

    def test_public_art_without_the_store(self):
        games.PUBLIC_ART.unlink(missing_ok=True)
        found = games.public_art(["1245620"], now=NOW, items=lambda appids: None)
        self.assertEqual(found["1245620"], games.cdn_art("1245620"))
        self.assertFalse(games.PUBLIC_ART.exists())

    def test_thumb(self):
        try:
            from PIL import Image
        except ImportError:
            self.skipTest("no Pillow")
        import base64
        import io
        path = Path(TEMP) / "wide.png"
        Image.effect_noise((1920, 620), 80).convert("RGB").save(path)
        text = games.thumb_of(str(path))
        self.assertTrue(0 < len(text) <= games.THUMB_MAX)
        image = Image.open(io.BytesIO(base64.b64decode(text)))
        self.assertEqual((image.format, image.size), ("JPEG", games.THUMB_SIZE))
        self.assertEqual(games.thumb_of(str(path)), text)
        self.assertEqual(games.thumb_of(str(Path(TEMP) / "none.png")), "")

    def test_streamed_marks(self):
        with mock.patch("sys.stdout"):
            games.cmd_streamed(["steam:1", "PJ's  A55"])
        marks = json.loads(games.STREAMED.read_text())
        self.assertEqual(marks[-1][1], "PJ's A55")
        self.assertLess(abs(marks[-1][0] - time.time()), 5)



class Remote(unittest.TestCase):
    """The other PCs' games as the library shows them (games.py remote)."""

    def records(self):
        records = games.export_records(library(), {"steam:1245620": [[NOW - 3600, NOW - 600]]}, [], {}, "tower", "pc", NOW,
                                       public={"1245620": {"cover": "https://x/c.jpg", "hero": "https://x/h.jpg"}}, thumb=lambda path: "")
        records["pc:here"] = {"name": "here", "kind": "laptop", "at": NOW, "count": 0}
        records["pc:empty"] = {"name": "empty", "kind": "pc", "at": NOW, "count": 0}
        return records

    def test_library(self):
        found = games.remote_library(self.records(), "here", NOW, lambda url: "/kept/" + url[8:] if "c.jpg" in url else url)
        self.assertEqual([pc["host"] for pc in found["pcs"]], ["tower"])           # not this PC, not one without games
        tower = {game["id"]: game for game in found["games"]["tower"]}
        self.assertNotIn("custom:ab12", tower)                                       # its program is gone there
        elden = tower["steam:1245620"]
        self.assertEqual(elden["pc"], "tower")
        self.assertEqual(elden["art"], {"cover": "/kept/x/c.jpg", "hero": "https://x/h.jpg"})
        self.assertEqual(elden["lastPlayed"], NOW - 7200)
        self.assertEqual(elden["stats"]["playtime"], 8880)
        self.assertEqual(len(elden["stats"]["days"]), 28)
        self.assertEqual(sum(elden["stats"]["days"]), 50)
        self.assertEqual(found["pcs"][0]["count"], len(found["games"]["tower"]))

    def test_sync_db(self):
        import sqlite3
        path = Path(TEMP) / "sync.db"
        db = sqlite3.connect(path)
        db.execute("CREATE TABLE records (col TEXT, id TEXT, fields TEXT, clocks TEXT)")
        db.execute("INSERT INTO records VALUES ('games', 'g:tower:a', ?, '{}')", (json.dumps({"id": "a"}),))
        db.execute("INSERT INTO records VALUES ('games', 'g:tower:b', ?, '{}')", (json.dumps({"id": "b", "_deleted": True}),))
        db.execute("INSERT INTO records VALUES ('notes', 'n', '{}', '{}')")
        db.commit()
        db.close()
        self.assertEqual(games.sync_records(path), {"g:tower:a": {"id": "a"}})
        self.assertEqual(games.sync_records(Path(TEMP) / "none.db"), {})

    def test_thumb(self):
        import base64
        data = base64.b64encode(b"\xff\xd8" + b"x" * 600).decode()
        path = games.remote_thumb(data)
        self.assertTrue(path.endswith(".jpg") and Path(path).read_bytes().startswith(b"\xff\xd8"))
        self.assertEqual(games.remote_thumb(data), path)
        self.assertEqual(games.remote_thumb(""), "")


if __name__ == "__main__":
    unittest.main()
