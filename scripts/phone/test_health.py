#!/usr/bin/env python3
"""The watch's health history in the phone daemon (pshell_phone/health.py):
impossible nights never get in or stay, the phone's side (health.phone)."""

import json
import os
import sys
import tempfile
import time
import unittest
from pathlib import Path

os.environ["TZ"] = "Europe/Berlin"
time.tzset()
sys.path.insert(0, str(Path(__file__).resolve().parent))
from pshell_phone.health import Health, sane_night  # noqa: E402

# the real night of 2026-12-07 (cogi's phone daemon), in short
GOOD = {"date": "2026-12-07", "bed": 1796598780, "wake": 1796626980, "total": 468, "score": 79, "deep": 65, "light": 329,
        "rem": 74, "awake": 1, "stages": [["light", 0, 469]], "naps": []}
# what an unfinished sleep record of the watch made: the end 0xFFFF minutes from the midnight before
BASE = 1796598780 - 23 * 3600 - 13 * 60 - 86400 + 3600
BOGUS = {"date": "2027-01-21", "bed": 1796598780, "wake": BASE + 65536 * 60, "total": 65536 - 1453, "score": 0, "deep": 0,
         "light": 0, "rem": 0, "awake": 0, "stages": [], "naps": []}


class Nights(unittest.TestCase):
    def setUp(self):
        self.folder = tempfile.TemporaryDirectory()
        self.path = Path(self.folder.name) / "watch-health.json"

    def tearDown(self):
        self.folder.cleanup()

    def test_the_rules(self):
        self.assertTrue(sane_night(GOOD, "2026-12-10"))
        self.assertFalse(sane_night(BOGUS, "2026-12-10"))
        self.assertFalse(sane_night(dict(GOOD, total=0), "2026-12-10"))
        self.assertFalse(sane_night(dict(GOOD, total=1440), "2026-12-10"))
        self.assertFalse(sane_night(dict(GOOD, date="2026-12-06"), "2026-12-10"))
        self.assertFalse(sane_night(GOOD, "2026-12-06"))
        self.assertFalse(sane_night(dict(GOOD, wake=GOOD["bed"] + 25 * 3600, date="2026-12-08"), "2026-12-10"))

    def test_a_stored_bogus_night_is_dropped_on_load(self):
        self.path.write_text(json.dumps({"nights": {"2026-12-07": GOOD, "2027-01-21": BOGUS}, "days": {"2099-01-01": {"date": "2099-01-01"}}}))
        health = Health(self.path)
        self.assertEqual(list(health.nights), ["2026-12-07"])
        self.assertEqual(health.days, {})
        self.assertEqual(health.view()["nights"][-1]["total"], 468)

    def test_merge_takes_only_possible_nights(self):
        health = Health(self.path)
        self.assertEqual(health.merge([], [BOGUS, GOOD]), 1)
        self.assertEqual(list(health.nights), ["2026-12-07"])

    def test_the_phone_side_is_in_the_view(self):
        health = Health(self.path)
        self.assertEqual(health.view()["phone"], {})
        health.phone_side("85856323", True, False, at=1796900000)
        self.assertEqual(health.view()["phone"], {"device": "85856323", "owner": True, "inUse": False, "at": 1796900000})


if __name__ == "__main__":
    unittest.main()
