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
import zlib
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


# real-shaped bytes of the watch, the same in mobile/lib/zepp/src/test/.../WorkoutTest.kt
RUN = bytes.fromhex(
    "00800a02763112120890c8d4d80628a1e1e69501308098edd90f1a040801100022050d33e3bb453a0808981510da14183e52"
    "0a0d8ab0e13e15ec51b83e5a0f0d14ae2740150000404018572092366a0c08a84610d83628e82030bc1e820103089c039a01"
    "0808940110b001185caa010f259a9959402d9a99993f308001382fb2011a0801120a687c9101a501ba01cf011a0a3eac02bc"
    "05cc08f40332d202050d6666663f")
STRENGTH = bytes.fromhex(
    "00801a04083410013a0608880e10880e82010308be019a010708701097011800aa010a250000f0402d66660640b2010f1800"
    "18d80418840718ac0218001800")
DETAIL = bytes.fromhex(
    "010c000000008882b456a2010000040400000100080300005f08032003610803140563080334086508033011000803e01568"
    "0803ac26fa0803e02e6e0803187980021400000000000000000000000000000000000000001f09066400393000003081c800"
    "0000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000"
    "0000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000"
    "0000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000"
    "000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000f"
    "220000000000000000000000000000000c0000e100ffffffffffffffffffffffffffff010c00000000206cb556a201000008"
    "0370fe830803b80b850f220000000000000000000000000000000a0000ffffffffffffffffffffffffffffffff080100")
SPO2_SLEEP = bytes.fromhex(
    "020cfa156b603c6161616161615a5a5a5a5a5a5050505050504000000000002c16166b5b3c6161616161615a5a5a5a5a5a50"
    "50505050504000000000006a32166b613c6161616161615a5a5a5a5a5a5050505050504000000000005c40166bff3c616161"
    "6161615a5a5a5a5a5a505050505050400000000000")
# the Active 2 itself (2026-12-10, the first three records of the night of 2026-12-07): placeholders, no reading
REAL_SPO2_SLEEP = bytes.fromhex(
    "027cf3156b6440646464646464636363636363000000000000400000000000c0fa156b644064646464646463636363636300"
    "00000000004000000000000402166b6440646464646464636363636363000000000000400000000000")
# the run's start: 2026-12-06 10:00, the strength workout's 2026-12-08 18:30 (Berlin)
RUN_START, STRENGTH_START = 1796547600, 1796751000
RUN_WORKOUT = {"t": RUN_START, "end": RUN_START + 2712, "duration": 2712, "active": 2650, "pause": 62, "type": 1, "kind": "outdoor_running",
               "avgHr": 148, "maxHr": 176, "minHr": 92, "distance": 6012, "calories": 412, "steps": 6930, "stride": 87, "cadence": 157,
               "maxCadence": 180, "pace": 441, "bestPace": 360, "zones": [62, 300, 700, 1100, 500, 50],
               "zoneMax": [104, 124, 145, 165, 186, 207], "aerobic": 3.4, "anaerobic": 1.2, "load": 128, "vo2max": 47, "ascent": 42, "descent": 39}
STRENGTH_WORKOUT = {"t": STRENGTH_START, "end": STRENGTH_START + 1800, "duration": 1800, "active": 1800, "type": 0x34, "kind": "strength_training",
                    "auto": True, "avgHr": 112, "maxHr": 151, "calories": 190, "zones": [0, 600, 900, 300, 0, 0], "anaerobic": 2.1}
STRENGTH_TRACK = {"t": STRENGTH_START, "hr": [[2, 101], [6, 104], [12, 110], [31, 128], [63, 133]], "sets": [[12, 22.5], [10, 0]]}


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
        self.store.now = lambda: 1796610000 + 3600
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
        self.store.now = lambda: 1796800000 + 3600
        self.store.add("sleep", fetch.parse("sleep", 0, data))
        self.assertEqual(self.store.since["sleep"], 1796627060)
        later = sleep_record(1796800000, REAL["bed"] + 86400, REAL["wake"] + 86400, [], end_minute=0xFFFF)
        self.store.add("sleep", fetch.parse("sleep", 0, self.real(ts=1796627000) + later))
        self.assertEqual(self.store.since["sleep"], 1796627060)

    def test_an_unfinished_record_the_watch_never_closes_is_given_up_after_36_hours(self):
        # the phone, 2026-12-10: a record of 2026-11-13 17:21 still open, since stuck there for four weeks
        zombie = sleep_record(1794586888, REAL["bed"] - 24 * 86400, REAL["wake"] - 24 * 86400, [], end_minute=0xFFFF)
        self.store.since["sleep"] = 1794586888
        self.store.now = lambda: 1796610000 + 30 * 3600
        data = zombie + self.real(ts=1796627000)
        self.store.add("sleep", fetch.parse("sleep", 0, data))
        self.assertEqual(self.store.since["sleep"], 1796627060)
        # only the zombie left (the night already stored): past it all the same
        self.store.since["sleep"] = 1794586888
        self.store.add("sleep", fetch.parse("sleep", 0, zombie))
        self.assertEqual(self.store.since["sleep"], 1794586948)
        # a night still open within 36 h still holds since back, the old one does not
        tonight = sleep_record(1796700000, REAL["bed"] + 86400, REAL["wake"] + 86400, [], end_minute=0xFFFF)
        self.store.since["sleep"] = 1794586888
        self.store.add("sleep", fetch.parse("sleep", 0, zombie + tonight + self.real(ts=1796727000)))
        self.assertEqual(self.store.since["sleep"], 1796700000)
        # read again from there: the same night once
        dates = self.store.add("sleep", fetch.parse("sleep", 0, self.real(ts=1796727000)))
        self.assertEqual(list(self.store.kinds["sleep"]), [1796727000])
        self.assertEqual([n["total"] for n in healthbuild.build(self.store, dates)["nights"]], [468])

    def test_minutes_without_a_value_move_since_on_but_not_over_the_last_36_hours(self):
        now = 1796610000
        self.store.now = lambda: now
        self.store.since["stress"] = now - 28 * 86400
        # a few readings, then four weeks of "not measured"
        data = bytes([30, 40]) + b"\xff" * (28 * 1440 - 2)
        start = now - 28 * 86400
        self.store.add("stress", fetch.parse("stress", start, data))
        self.assertEqual(self.store.since["stress"], start + 120)
        self.store.reached("stress", start + len(data) * 60)
        self.assertEqual(self.store.since["stress"], now - 36 * 3600)
        # never back
        self.store.reached("stress", start)
        self.assertEqual(self.store.since["stress"], now - 36 * 3600)
        # read again over the window: the readings once each
        self.store.add("stress", fetch.parse("stress", now - 36 * 3600, bytes([50]) + b"\xff" * 10))
        self.store.add("stress", fetch.parse("stress", now - 36 * 3600, bytes([50]) + b"\xff" * 10))
        self.assertEqual(sorted(self.store.kinds["stress"]), [start, start + 60, now - 36 * 3600])

    def test_the_fetch_goes_on_past_minutes_without_a_value(self):
        now = int(time.time()) // 60 * 60
        sent, reached, got, finished = [], [], [], []
        f = fetch.Fetcher(sent.append, lambda kind, samples, until: got.append(kind), lambda: finished.append(1),
                          reached=lambda kind, until: reached.append((kind, until)))
        f.start({k: now - 2 * 86400 for k in fetch.TYPES})
        served = {0x13: [(now - 2 * 86400, b"\xff" * 600), (now - 2 * 86400 + 600 * 60, bytes([25]) * 10)]}
        asked = []
        for _ in range(100):
            if finished:
                break
            p = sent[-1]
            asked.append((p[1], fetch.parse_time(p[2:10])))
            start, data = (served.get(p[1]) or [(0, b"")]).pop(0) if served.get(p[1]) else (0, b"")
            f.on_control(b"\x10\x01\x01" + struct.pack("<I", len(data)) + fetch.time_bytes(start or now))
            if data:
                f.on_data(b"\x00" + data)
                f.on_control(b"\x10\x02\x01" + struct.pack("<I", zlib.crc32(data)))
            f.on_control(b"\x10\x03\x01")
        stress = [t for c, t in asked if c == 0x13]
        self.assertEqual(stress, [now - 2 * 86400, now - 2 * 86400 + 600 * 60, now - 2 * 86400 + 610 * 60])
        self.assertEqual(reached[:2], [("stress", now - 2 * 86400 + 600 * 60), ("stress", now - 2 * 86400 + 610 * 60)])
        self.assertEqual(got, ["stress"])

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


class Workouts(Base):
    def test_a_run_reads_as_gadgetbridge_reads_it(self):
        self.assertEqual(fetch.parse("workout", RUN_START, RUN), [RUN_WORKOUT])

    def test_a_strength_workout_with_its_track(self):
        self.assertEqual(fetch.parse("workout", STRENGTH_START, STRENGTH), [STRENGTH_WORKOUT])
        # heart rate: zero and 250 dropped, the last of each second, one every 5 s; sets with their kg (none: 0)
        self.assertEqual(fetch.parse("workout_detail", STRENGTH_START, DETAIL), [STRENGTH_TRACK])
        dates = self.store.add("workout", fetch.parse("workout", STRENGTH_START, STRENGTH))
        dates |= self.store.add("workout_detail", fetch.parse("workout_detail", STRENGTH_START, DETAIL))
        self.assertEqual(dates, {"2026-12-08"})
        built = healthbuild.build(self.store, dates)["workouts"]
        self.assertEqual(len(built), 1)
        w = built[0]
        self.assertEqual((w["start"], w["end"], w["date"], w["kind"]), (STRENGTH_START, STRENGTH_START + 1800, "2026-12-08", "strength_training"))
        self.assertEqual((w["hr"], w["sets"]), (STRENGTH_TRACK["hr"], STRENGTH_TRACK["sets"]))
        self.assertNotIn("t", w)
        self.assertTrue(healthbuild.sane_workout(w, "2026-12-10"))
        # the next summary is asked from its end
        self.assertEqual(self.store.since["workout"], STRENGTH_START + 1800)

    def test_what_cannot_be_read_is_passed_over(self):
        self.assertEqual(fetch.parse("workout", RUN_START, b"\x00\x80\xff\xff"), [{"t": RUN_START, "broken": True}])
        # no duration, a duration of 0, no time at all
        for body in ("3a00", "3a020800", "1a020801"):
            self.assertEqual(fetch.parse("workout", RUN_START, bytes.fromhex("0080" + body)), [{"t": RUN_START, "broken": True}], body)
        self.store.since["workout"] = RUN_START - 3600
        self.assertEqual(self.store.add("workout", fetch.parse("workout", RUN_START, b"\x00\x80\xff")), set())
        self.assertEqual(self.store.kinds["workout"], {})
        self.assertEqual(self.store.since["workout"], RUN_START + 60)
        # heart rate before any time
        self.assertEqual(fetch.parse("workout_detail", RUN_START, b"\x08\x03\x00\x00\x50"), [])

    def test_a_workout_begun_and_ended_in_one_minute_moves_since_on(self):
        w = {"t": RUN_START, "end": RUN_START + 40, "duration": 40}
        self.assertEqual(fetch.next_since("workout", [w]), RUN_START + 100)
        self.assertEqual(fetch.next_since("workout", [RUN_WORKOUT]), RUN_START + 2712)

    def test_a_workout_still_going_is_fetched_again(self):
        start = int(time.time()) - 600
        self.store.since["workout"] = start - 86400
        self.assertEqual(self.store.add("workout", fetch.parse("workout", start, RUN)), set())
        self.assertEqual(self.store.kinds["workout"], {})
        self.assertEqual(self.store.since["workout"], start - 86400)

    def test_the_same_workout_twice_is_one(self):
        self.store.add("workout", fetch.parse("workout", RUN_START, RUN))
        dates = self.store.add("workout", fetch.parse("workout", RUN_START, RUN))
        self.assertEqual(list(self.store.kinds["workout"]), [RUN_START])
        self.assertEqual(len(healthbuild.build(self.store, dates)["workouts"]), 1)

    def test_a_workout_late_on_the_day_the_clocks_go_back(self):
        # 2026-10-25 23:30 (a 25 h day): midnight + 86 400 s would have put it on the 26th
        start = int(datetime(2026, 10, 25, 23, 30).timestamp())
        self.assertEqual(self.store.add("workout", fetch.parse("workout", start, RUN)), {"2026-10-25"})
        w = healthbuild.build(self.store, {"2026-10-25"})["workouts"][0]
        self.assertEqual((w["date"], w["start"]), ("2026-10-25", start))
        self.assertEqual(healthbuild.build(self.store, {"2026-10-26"})["workouts"], [])

    def test_the_fetch_asks_the_track_then_the_next_workout(self):
        sent, got, finished, nothing = [], [], [], []
        f = fetch.Fetcher(sent.append, lambda kind, samples, until: got.append((kind, samples)), lambda: finished.append(1),
                          nothing=lambda kind, since: nothing.append((kind, since)))
        f.start({k: RUN_START - 86400 for k in fetch.TYPES})
        served = {0x05: (STRENGTH_START, STRENGTH), 0x06: (STRENGTH_START, DETAIL)}
        asked = []
        for _ in range(100):
            if finished:
                break
            p = sent[-1]
            self.assertEqual(p[0], 0x01)
            code = p[1]
            asked.append((code, fetch.parse_time(p[2:10])))
            start, data = served.pop(code, (0, b""))
            f.on_control(b"\x10\x01\x01" + struct.pack("<I", len(data)) + fetch.time_bytes(start or RUN_START))
            if data:
                self.assertEqual(sent[-1], b"\x02")
                f.on_data(b"\x00" + data)
                f.on_control(b"\x10\x02\x01" + struct.pack("<I", zlib.crc32(data)))
            self.assertEqual(sent[-1], b"\x03\x09")
            f.on_control(b"\x10\x03\x01")
        self.assertTrue(finished)
        self.assertEqual(asked[-3:], [(0x05, RUN_START - 86400), (0x06, STRENGTH_START), (0x05, STRENGTH_START + 1800)])
        self.assertIn((0x26, RUN_START - 86400), asked)
        self.assertEqual([k for k, _ in got], ["workout", "workout_detail"])
        self.assertEqual(got[1][1], [STRENGTH_TRACK])
        # a kind without data is told, with where it was asked from; the workout's later empty round is not
        self.assertIn(("spo2", RUN_START - 86400), nothing)
        self.assertNotIn("workout", [k for k, _ in nothing])

    def test_no_workouts_still_get_a_since(self):
        self.store.no_data("workout", RUN_START)
        self.assertEqual(self.store.since["workout"], RUN_START)
        self.store.no_data("workout", RUN_START + 3600)
        self.assertEqual(self.store.since["workout"], RUN_START)


class SleepSpo2(Base):
    def night(self):
        sums = (REAL["rem"], REAL["light"], REAL["deep"], REAL["awake"])
        return self.store.add("sleep", fetch.parse("sleep", 0, sleep_record(1796627000, REAL["bed"], REAL["wake"], REAL["stages"], sums=sums)))

    def test_the_readings_of_the_night(self):
        samples = fetch.parse("spo2_sleep", 0, SPO2_SLEEP)
        bed = REAL["bed"]
        # 0xFF is no reading
        self.assertEqual(samples, [{"t": bed + 3600, "v": 96}, {"t": bed + 3 * 3600, "v": 91}, {"t": bed + 5 * 3600 + 30, "v": 97}])
        dates = self.night() | self.store.add("spo2_sleep", samples)
        night = healthbuild.build(self.store, dates)["nights"][0]
        self.assertEqual((night["spo2"], night["spo2Min"]), (95, 91))
        self.assertEqual(night["spo2Samples"], [[60, 96], [180, 91], [301, 97]])
        self.assertEqual(night["total"], 468)

    def test_a_reading_before_midnight_rebuilds_the_night_after_it(self):
        late = int(datetime(2026, 12, 6, 23, 30).timestamp())
        self.assertEqual(self.store.add("spo2_sleep", [{"t": late, "v": 95}]), {"2026-12-06", "2026-12-07"})

    def test_other_shapes_are_not_read(self):
        self.assertEqual(fetch.parse("spo2_sleep", 0, SPO2_SLEEP[:-1]), [])
        self.assertEqual(fetch.parse("spo2_sleep", 0, b"\x01" + SPO2_SLEEP[1:]), [])

    def test_the_watchs_placeholders_are_no_readings(self):
        # the real bytes: spo2 100, high 100 ×6, low 99 ×6, no signal in any window
        self.assertEqual(len(REAL_SPO2_SLEEP), 91)
        self.assertEqual(fetch.parse("spo2_sleep", 0, REAL_SPO2_SLEEP), [])
        # readings that are all 100 make no SpO₂ of the night either
        dates = self.night() | self.store.add("spo2_sleep", [{"t": REAL["bed"] + 600 * n, "v": 100} for n in range(1, 5)])
        self.assertNotIn("spo2", healthbuild.build(self.store, dates)["nights"][0])

    def test_the_placeholders_kept_before_are_dropped_on_load(self):
        path = Path(self.folder.name) / "old.json"
        path.write_text('{"kinds": {"spo2_sleep": {"1796602380": {"t": 1796602380, "v": 100}}, "pai": {}}, "since": {"spo2_sleep": 1796610000}}')
        store = healthbuild.Store(path)
        self.assertNotIn("spo2_sleep", store.kinds)
        self.assertEqual(store.since["spo2_sleep"], 1796610000)
        store.add("spo2_sleep", [{"t": 1796602380, "v": 95}])
        store.save()
        self.assertEqual(healthbuild.Store(path).kinds["spo2_sleep"], {1796602380: {"t": 1796602380, "v": 95}})

    def test_no_readings_no_fields(self):
        self.assertNotIn("spo2", healthbuild.build(self.store, self.night())["nights"][0])


if __name__ == "__main__":
    unittest.main()
