#!/usr/bin/env python3
"""What the watch measured: the bytes of each type decoded (zepp/fetch.py) and
the days and nights built from them (zepp/healthbuild.py), against a real
night (2026-12-07, as the phone app built it from the watch) and the records
that broke the old builder (an unfinished sleep record: "1092 h of sleep")."""

import os
import struct
import sys
import tempfile
import time
import unittest
from datetime import date, datetime, timedelta
from pathlib import Path
from unittest import mock

os.environ["TZ"] = "Europe/Berlin"
time.tzset()
sys.path.insert(0, str(Path(__file__).resolve().parent))
from zepp import fetch, healthbuild  # noqa: E402

KINDS = {"light": 4, "deep": 5, "rem": 8, "wake": 7}

# the night of 2026-12-07 as it came from the watch (phone daemon's health view on cogi)
REAL = {"date": "2026-12-07", "bed": 1796598780, "wake": 1796626980, "total": 468, "score": 79, "deep": 65, "light": 329,
        "rem": 74, "awake": 1, "avgHr": 57, "stages": [
            ["light", 0, 12], ["deep", 12, 20], ["light", 20, 27], ["deep", 27, 32], ["light", 32, 46], ["deep", 46, 67],
            ["light", 67, 116], ["deep", 116, 125], ["light", 125, 155], ["rem", 155, 186], ["light", 186, 236],
            ["deep", 236, 239], ["light", 239, 282], ["wake", 282, 283], ["light", 283, 320], ["rem", 320, 346],
            ["light", 346, 375], ["deep", 375, 394], ["light", 394, 410], ["rem", 410, 417], ["light", 417, 453],
            ["rem", 453, 463], ["light", 463, 469]]}


def midnight_before(t):
    """the local midnight the watch counts minutes from: the one of the day before the record's day"""
    day = datetime.fromtimestamp(t).date()
    return int(datetime(day.year, day.month, day.day).timestamp())


def sleep_record(ts, bed, wake, stages, score=79, hr=57, sums=None, end_minute=None):
    """594 bytes as the watch writes them: minutes from (midnight at 4) − 1 day."""
    midnight = midnight_before(wake)
    base = midnight - 86400
    r = bytearray(594)
    struct.pack_into("<II", r, 0, ts, midnight)
    start_m = (bed - base) // 60
    end_m = end_minute if end_minute is not None else (wake - base) // 60 - 1
    struct.pack_into("<HH", r, 0x0A, start_m, end_m)
    r[0x15], r[0x16] = hr, score
    r[0x54] = len(stages)
    for n, (kind, a, b) in enumerate(stages):
        struct.pack_into("<HHB", r, 0x56 + 5 * n, start_m + a, start_m + b - 1, KINDS[kind])
    if sums is not None:
        struct.pack_into("<HHHH", r, 0x24A, *sums)
    return bytes(r)


def minute_record(kind=1, intensity=10, steps=0, hr=60, sleep=0, deep=0, rem=0):
    return bytes([kind, intensity, steps, hr, 0, sleep, deep, rem])


class Base(unittest.TestCase):
    def setUp(self):
        self.folder = tempfile.TemporaryDirectory()
        self.store = healthbuild.Store(Path(self.folder.name) / "h.json")
        # "today" is after every date used here
        self.today = mock.patch.object(healthbuild, "date", wraps=date)
        patched = self.today.start()
        patched.today.return_value = date(2026, 12, 10)
        patched.fromisoformat = date.fromisoformat

    def tearDown(self):
        self.today.stop()
        self.folder.cleanup()


class Sleep(Base):
    def real(self, ts=1796627000):
        sums = (REAL["rem"], REAL["light"], REAL["deep"], REAL["awake"])
        return sleep_record(ts, REAL["bed"], REAL["wake"], REAL["stages"], sums=sums)

    def test_the_real_night_comes_out_as_the_watch_had_it(self):
        sessions = fetch.parse("sleep", 0, self.real())
        self.assertEqual(len(sessions), 1)
        dates = self.store.add("sleep", sessions)
        night = healthbuild.build(self.store, dates)["nights"][0]
        for key in ("date", "bed", "wake", "total", "score", "deep", "light", "rem", "awake", "avgHr", "stages"):
            self.assertEqual(night[key], REAL[key], key)
        self.assertLess(night["total"], 24 * 60)
        self.assertLessEqual(night["total"], (night["wake"] - night["bed"]) / 60)
        for kind, field in (("deep", "deep"), ("light", "light"), ("rem", "rem"), ("wake", "awake")):
            minutes = sum(b - a for k, a, b in night["stages"] if k == kind)
            self.assertLessEqual(abs(minutes - night[field]), 2, kind)
        self.assertEqual(night["naps"], [])

    def test_an_unfinished_record_is_no_night_and_is_fetched_again(self):
        # the watch is still writing it: end 0xFFFF, the sums 0 – it used to make 65 536 minutes ≈ 1092 h
        unfinished = sleep_record(1796610000, REAL["bed"], REAL["wake"], REAL["stages"][:5], sums=(0, 0, 0, 0), end_minute=0xFFFF)
        sessions = fetch.parse("sleep", 0, unfinished)
        self.assertEqual(sessions, [{"t": 1796610000, "incomplete": True}])
        self.store.since["sleep"] = 1796500000
        dates = self.store.add("sleep", sessions)
        self.assertEqual(dates, set())
        self.assertEqual(self.store.kinds["sleep"], {})
        self.assertLessEqual(self.store.since["sleep"], 1796610000)
        self.assertEqual(healthbuild.build(self.store, {"2026-12-07", "2027-01-21"})["nights"], [])
        # the finished record under the same time replaces nothing broken
        dates = self.store.add("sleep", fetch.parse("sleep", 0, self.real(ts=1796610000)))
        nights = healthbuild.build(self.store, dates)["nights"]
        self.assertEqual([n["total"] for n in nights], [468])

    def test_a_batch_with_an_unfinished_record_keeps_since_before_it(self):
        data = self.real(ts=1796627000) + sleep_record(1796700000, REAL["bed"] + 86400, REAL["wake"] + 86400, [], end_minute=0xFFFF)
        self.store.add("sleep", fetch.parse("sleep", 0, data))
        self.assertEqual(self.store.since["sleep"], 1796627060)
        later = sleep_record(1796800000, REAL["bed"] + 86400, REAL["wake"] + 86400, [], end_minute=0xFFFF)
        self.store.add("sleep", fetch.parse("sleep", 0, self.real(ts=1796627000) + later))
        self.assertEqual(self.store.since["sleep"], 1796627060)

    def test_the_same_session_under_two_record_times_is_one_night(self):
        self.store.add("sleep", fetch.parse("sleep", 0, self.real(ts=1796627000)))
        dates = self.store.add("sleep", fetch.parse("sleep", 0, self.real(ts=1796630000)))
        self.assertEqual(list(self.store.kinds["sleep"]), [1796630000])
        self.assertEqual(len(healthbuild.build(self.store, dates)["nights"]), 1)
        # the older one coming late changes nothing
        self.store.add("sleep", fetch.parse("sleep", 0, self.real(ts=1796627000)))
        self.assertEqual(list(self.store.kinds["sleep"]), [1796630000])

    def test_a_nap_goes_with_its_day(self):
        nap_bed = int(datetime(2026, 12, 7, 14, 0).timestamp())
        nap = sleep_record(1796660000, nap_bed, nap_bed + 20 * 60, [["light", 0, 20]], score=0, hr=60, sums=(0, 20, 0, 0))
        dates = self.store.add("sleep", fetch.parse("sleep", 0, self.real() + nap))
        nights = {n["date"]: n for n in healthbuild.build(self.store, dates)["nights"]}
        self.assertEqual(nights["2026-12-07"]["total"], 468)
        self.assertEqual(nights["2026-12-07"]["naps"], [[nap_bed, nap_bed + 1200]])
        self.assertNotIn("2026-12-08", nights)

    def test_impossible_sums_are_taken_from_the_stages(self):
        broken = sleep_record(1796627000, REAL["bed"], REAL["wake"], REAL["stages"], sums=(60000, 60000, 0, 0))
        s = fetch.parse("sleep", 0, broken)[0]
        self.assertEqual((s["deep"], s["light"], s["rem"], s["awake"]), (65, 329, 74, 1))
        none = sleep_record(1796627000, REAL["bed"], REAL["wake"], REAL["stages"], score=250, hr=7)
        s = fetch.parse("sleep", 0, none)[0]
        self.assertEqual((s["score"], s["avgHr"]), (0, 0))
        self.assertEqual(s["deep"] + s["light"] + s["rem"] + s["awake"], 469)

    def test_too_many_stages_are_cut_at_a_hundred(self):
        record = bytearray(self.real())
        record[0x54] = 250
        s = fetch.parse("sleep", 0, bytes(record))[0]
        self.assertLessEqual(len(s["stages"]), 100)
        self.assertLess(s["light"] + s["deep"] + s["rem"], 24 * 60)

    def test_a_night_in_the_future_is_never_built(self):
        bed = int(datetime(2026, 12, 11, 23, 0).timestamp())
        record = sleep_record(bed + 30000, bed, bed + 7 * 3600, [["light", 0, 420]], sums=(0, 420, 0, 0))
        dates = self.store.add("sleep", fetch.parse("sleep", 0, record))
        self.assertEqual(dates, set())
        self.assertEqual(healthbuild.build(self.store, {"2026-12-12"})["nights"], [])


class Days(Base):
    def day(self, key):
        start = int(datetime.fromisoformat(key).timestamp())
        end = int(datetime.fromisoformat((date.fromisoformat(key) + timedelta(days=1)).isoformat()).timestamp())
        return start, (end - start) // 60

    def test_steps_are_the_sum_of_the_minutes(self):
        start, minutes = self.day("2026-12-07")
        data = bytearray()
        expected, beats = 0, []
        for m in range(minutes):
            kind = 115 if m < 60 else (118 if m < 90 else 1)    # off the wrist, charging, then worn
            steps = (m * 7) % 40 if 8 * 60 <= m < 20 * 60 else 0
            hr = 0 if m % 97 == 0 else (255 if m % 89 == 0 else 55 + m % 50)
            if m == 17 * 60 + 40:
                hr = 141
            data += minute_record(kind, 10, steps, hr)
            expected += steps
            if 0 < hr < 255:
                beats.append(hr)
        samples = fetch.parse("activity", start, bytes(data))
        self.assertEqual(len(samples), minutes)
        dates = self.store.add("activity", samples)
        day = healthbuild.build(self.store, dates)["days"][0]
        self.assertEqual(day["steps"], expected)
        self.assertEqual(day["max"], 141)
        self.assertEqual(day["maxAt"], start + (17 * 60 + 40) * 60)
        self.assertEqual(len(day["heart"]), 144)
        self.assertTrue(all(v == 0 or 50 <= v <= 141 for v in day["heart"]))
        self.assertEqual(day["worn"], minutes - 90)

    def test_heart_max_manual_and_manual_stress(self):
        start, _ = self.day("2026-12-07")
        self.store.add("activity", fetch.parse("activity", start + 3600, minute_record(hr=90)))
        rec = struct.pack("<IbB", start + 7200, 4, 152) + struct.pack("<IbB", start + 9000, 4, 255)
        self.store.add("heart_max", fetch.parse("heart_max", 0, rec))
        self.store.add("heart_manual", fetch.parse("heart_manual", 0, struct.pack("<IbB", start + 5000, 4, 71)))
        manual = fetch.parse("stress_manual", 0, struct.pack("<IB", start + 4000, 44) + struct.pack("<IB", start + 4100, 0xFF))
        self.assertEqual(manual, [{"t": start + 4000, "v": 44}])
        self.store.add("stress_manual", manual)
        self.store.add("stress", fetch.parse("stress", start + 3600, bytes([20, 0xFF, 30])))
        day = healthbuild.build_day(self.store, "2026-12-07")
        self.assertEqual((day["max"], day["maxAt"]), (152, start + 7200))
        self.assertEqual(day["manual"], [[start + 5000, 71]])
        self.assertEqual(day["stressDay"], round((20 + 30 + 44) / 3))
        self.assertEqual(day["stress"][1], round((20 + 30 + 44) / 3, 1))

    def test_the_day_the_clocks_go_back_has_25_hours(self):
        start, minutes = self.day("2026-10-25")
        self.assertEqual(minutes, 25 * 60)
        data = b"".join(minute_record(steps=1) for _ in range(minutes + 30))
        self.store.add("activity", fetch.parse("activity", start, data))
        self.assertEqual(healthbuild.build_day(self.store, "2026-10-25")["steps"], minutes)
        self.assertEqual(healthbuild.build_day(self.store, "2026-10-26")["steps"], 30)

    def test_a_future_day_is_never_built(self):
        start, _ = self.day("2026-12-12")
        dates = self.store.add("activity", fetch.parse("activity", start, minute_record(steps=5)))
        self.assertEqual(dates, set())
        self.assertIsNone(healthbuild.build_day(self.store, "2026-12-12"))


if __name__ == "__main__":
    unittest.main()
