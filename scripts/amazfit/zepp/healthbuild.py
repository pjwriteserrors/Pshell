"""What was fetched from the watch (zepp/fetch.py) or imported from a
Gadgetbridge database, kept raw, and turned into the days and nights the
shell shows (the format of scripts/phone/pshell_phone/health.py: nights by
the day they ended with their stages in minutes from going to bed; days with
the heart in 10-minute means, stress and blood oxygen by the hour, skin
temperature by the half hour, steps, PAI; workouts by their start). The
phone app builds the same from the same samples (mobile/lib/zepp
HealthStore.kt).
"""

import json
import os
import sqlite3
import time
from datetime import date, datetime, timedelta
from pathlib import Path

KEEP_DAYS = 120
VERSION = 2
NOT_WORN, CHARGING, SLEEP = 115, 118, 120


class Store:
    """Raw samples by kind, each keyed by its time: {kind: {t: sample}}."""

    def __init__(self, path, now=time.time):
        self.path = Path(path)
        self.now = now
        self.kinds = {}
        self.since = {}
        try:
            data = json.loads(self.path.read_text())
            self.kinds = {k: {int(t): s for t, s in v.items()} for k, v in (data.get("kinds") or {}).items()}
            self.since = data.get("since") or {}
            if (data.get("version") or 1) < VERSION:
                # SpO₂ in sleep read before 2026-12-10: the watch's placeholders (100 %) as readings
                self.kinds.pop("spo2_sleep", None)
        except (OSError, ValueError, AttributeError):
            pass

    def no_data(self, kind, since):
        """The watch has nothing of a kind from `since` on: kept, so the kind has
        a since (the next fetch asks from there, not from 30 days back)."""
        self.since.setdefault(kind, int(since))

    def reached(self, kind, until):
        """A kind kept a minute at a time has its data up to `until`, minutes
        without a value included (stress not measured: 0xFF): `since` moves on
        past them, except over the last 36 h – a minute may still be filled in."""
        from .fetch import REREAD
        to = min(int(until), int(self.now() - REREAD))
        if to > self.since.get(kind, 0):
            self.since[kind] = to

    def add(self, kind, samples):
        """→ the local dates the samples touch. A sleep record the watch has
        not finished (`incomplete`) is not kept, and the next fetch starts
        no later than it, so the finished one comes again; the same for a
        workout that would end in the future. A workout summary that could
        not be read (`broken`) is passed over."""
        from .fetch import REREAD, next_since
        part = self.kinds.setdefault(kind, {})
        dates = set()
        now = self.now()
        if kind == "workout":
            samples = [{"t": s["t"], "incomplete": True} if s.get("end", 0) > now + 300 else s for s in samples]
        valid = [s for s in samples if not s.get("incomplete")]
        # never past an unfinished record of the last 36 h: it comes again once the watch closed it;
        # one older than that the watch never closes (one from 2026-11-13 held the phone's sleep back for four weeks)
        window = now - REREAD
        unfinished = [int(s["t"]) for s in samples if s.get("incomplete") and s["t"] >= window]
        given = [int(s["t"]) + 60 for s in samples if s.get("incomplete") and s["t"] < window]
        for s in valid:
            if s.get("broken"):
                continue
            t = int(s["t"])
            if kind == "sleep":
                # the same session again under another record time: the newer one stays
                twins = [o for o, x in part.items() if o != t and x.get("bed") == s.get("bed") and x.get("wake") == s.get("wake")]
                if any(o > t for o in twins):
                    continue
                for o in twins:
                    del part[o]
            part[t] = s
            dates.add(_day(s.get("wake", t)))
            if kind == "sleep":
                dates.add(_day(s.get("bed", t)))
            elif kind in ("spo2_sleep", "breathing"):
                # in the night: it belongs to the night that ends that day or the next
                dates.add(_day(t + 12 * 3600))
        nxt = next_since(kind, valid)
        if nxt is not None:
            self.since[kind] = max(self.since.get(kind, 0), nxt)
        if given:
            self.since[kind] = max(self.since.get(kind, 0), max(given))
        if unfinished:
            self.since[kind] = min(self.since.get(kind, min(unfinished)), min(unfinished))
        today = date.today().isoformat()
        return {d for d in dates if d <= today}

    def trim(self):
        oldest = time.time() - KEEP_DAYS * 86400
        for kind in self.kinds:
            self.kinds[kind] = {t: s for t, s in self.kinds[kind].items() if t >= oldest}

    def save(self):
        self.trim()
        self.path.parent.mkdir(parents=True, exist_ok=True)
        tmp = self.path.with_suffix(".tmp")
        fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
        with os.fdopen(fd, "w") as f:
            json.dump({"version": VERSION, "kinds": self.kinds, "since": self.since}, f, separators=(",", ":"))
        tmp.replace(self.path)

    def between(self, kind, start, end):
        return [s for t, s in sorted(self.kinds.get(kind, {}).items()) if start <= t < end]


def _day(t):
    return datetime.fromtimestamp(t).date().isoformat()


def _midnight(key):
    return int(datetime.fromisoformat(key).timestamp())


def _next_midnight(key):
    """the end of a local day: 23 or 25 h after its start when the clocks change"""
    return _midnight((date.fromisoformat(key) + timedelta(days=1)).isoformat())


def _means(samples, start, slot, count, value, keep=lambda s: True):
    sums, ns = [0.0] * count, [0] * count
    for s in samples:
        i = int((s["t"] - start) // slot)
        v = value(s)
        if 0 <= i < count and v is not None and keep(s):
            sums[i] += v
            ns[i] += 1
    return [round(sums[i] / ns[i], 1) if ns[i] else 0 for i in range(count)]


def build_day(store, key):
    if key > date.today().isoformat():
        return None
    start = _midnight(key)
    end = _next_midnight(key)
    act = store.between("activity", start, end)
    worn = {s["t"] // 60 for s in act if s["k"] not in (NOT_WORN, CHARGING)}
    hr = lambda s: s["h"] if 0 < s["h"] < 255 else None
    day = {"date": key}
    if act:
        day["steps"] = sum(s["s"] for s in act)
        day["heart"] = _means(act, start, 600, 144, hr)
        beats = [(s["h"], s["t"]) for s in act if hr(s)]
        if beats:
            day["max"], at = max(beats)
            day["maxAt"] = at
            day["last"] = beats[-1][0]
        day["active"] = sum(1 for s in act if s["s"] > 0)
        day["worn"] = len(worn)
    top = [(s["v"], s["t"]) for s in store.between("heart_max", start, end) if 0 < s.get("v", 0) < 255]
    if top and max(top)[0] > day.get("max", 0):
        day["max"], day["maxAt"] = max(top)
    manual = [[s["t"], s["v"]] for s in store.between("heart_manual", start, end) if 0 < s.get("v", 0) < 255]
    if manual:
        day["manual"] = manual
    resting = store.between("resting", start, end)
    if resting:
        day["resting"] = resting[-1]["v"]
    elif day.get("heart"):
        means = [v for v in day["heart"] if v > 0]
        day["resting"] = round(sorted(means)[len(means) // 10]) if means else 0
    stress = sorted(store.between("stress", start, end) + store.between("stress_manual", start, end), key=lambda s: s["t"])
    if stress:
        day["stress"] = _means(stress, start, 3600, 24, lambda s: s["v"])
        day["stressNow"] = stress[-1]["v"]
        day["stressDay"] = round(sum(s["v"] for s in stress) / len(stress))
    spo2 = store.between("spo2", start, end)
    if spo2:
        day["oxygen"] = _means(spo2, start, 3600, 24, lambda s: s["v"])
        day["oxygenNow"] = spo2[-1]["v"]
    temp = store.between("temperature", start, end)
    if temp:
        # only while it was worn: off the wrist it measures the room
        day["temperature"] = _means(temp, start, 1800, 48, lambda s: s["v"], keep=lambda s: s["t"] // 60 in worn)
    pai = store.between("pai", start, end + 3600)
    if pai:
        day["pai"] = round(pai[-1]["total"])
        day["paiToday"] = round(pai[-1]["today"])
        day["paiDay"] = round(pai[-1]["total"])
    hrv = store.between("hrv", start, end)
    if hrv:
        day["hrv"] = round(sum(s["v"] for s in hrv) / len(hrv))
    day["at"] = int(time.time())
    return day if len(day) > 2 else None


def _night_from_session(store, s, naps=()):
    bed, wake = s["bed"], s["wake"]
    stages = sorted(([k, round((a - bed) / 60), round((b - bed) / 60)] for k, a, b in s["stages"]), key=lambda x: x[1])
    breathing = store.between("breathing", bed, wake)
    span = round((wake - bed) / 60)
    total = min(s["light"] + s["deep"] + s["rem"], span) or max(0, span - s["awake"])
    return {"date": _day(wake), "bed": bed, "wake": wake, "total": total,
            "score": s["score"], "deep": s["deep"], "light": s["light"], "rem": s["rem"], "awake": s["awake"],
            "stages": stages, "naps": [list(n) for n in naps], "avgHr": s["avgHr"],
            "breathing": round(sum(b["v"] for b in breathing) / len(breathing), 1) if breathing else 0,
            "at": int(time.time()), **_night_spo2(store, bed, wake)}


def _night_spo2(store, bed, wake):
    """SpO₂ while asleep (0x26): the mean, the lowest and each reading as
    [minutes from going to bed, %]; nothing when the watch measured none."""
    spo2 = store.between("spo2_sleep", bed, wake)
    # all 100: the watch's placeholder, not a night measured (see fetch.py)
    if not spo2 or all(s["v"] >= 100 for s in spo2):
        return {}
    values = [s["v"] for s in spo2]
    return {"spo2": int(sum(values) / len(values) + 0.5), "spo2Min": min(values),
            "spo2Samples": [[(s["t"] - bed + 30) // 60, s["v"]] for s in spo2]}


def _is_nap(s):
    """short and in the day: under 3 h, begun between 9:00 and 20:00"""
    return s["wake"] - s["bed"] < 3 * 3600 and 9 <= datetime.fromtimestamp(s["bed"]).hour < 20


def _sane_session(s):
    return not s.get("incomplete") and 0 < s.get("wake", 0) - s.get("bed", 0) <= 24 * 3600


def _nights_from_activity(store, start, end):
    """Without the watch's sleep sessions: the minutes it marked as sleep,
    with deep and REM by Gadgetbridge's thresholds."""
    act = [s for s in store.between("activity", start, end) if s["k"] == SLEEP]
    nights, run = [], []
    for s in act:
        if run and s["t"] - run[-1]["t"] > 30 * 60:
            nights.append(run)
            run = []
        run.append(s)
    if run:
        nights.append(run)
    out = []
    for run in nights:
        if len(run) < 90:
            continue
        bed, wake = run[0]["t"], run[-1]["t"] + 60
        stages, sums = [], {"light": 0, "deep": 0, "rem": 0, "wake": 0}
        for s in run:
            kind = "rem" if s["r"] & 127 > 55 else ("deep" if s["d"] & 127 > 42 else "light")
            m = round((s["t"] - bed) / 60)
            sums[kind] += 1
            if stages and stages[-1][0] == kind and stages[-1][2] == m:
                stages[-1][2] = m + 1
            else:
                stages.append([kind, m, m + 1])
        out.append({"date": _day(wake), "bed": bed, "wake": wake, "total": sums["light"] + sums["deep"] + sums["rem"], "score": 0,
                    "deep": sums["deep"], "light": sums["light"], "rem": sums["rem"], "awake": 0, "stages": stages, "naps": [],
                    "estimated": True, "at": int(time.time())})
    return out


def build_nights(store, dates):
    out = {}
    today = date.today().isoformat()
    sessions = [s for s in store.kinds.get("sleep", {}).values() if _sane_session(s)]
    for key in dates:
        if key > today:
            continue
        start = _midnight(key) - 86400 + 12 * 3600   # from noon the day before
        end = _midnight(key) + 18 * 3600
        mine = [s for s in sessions if start <= s["wake"] < end and not _is_nap(s)]
        # naps: the day's short sleeps in the day, not inside the night
        naps = sorted((s["bed"], s["wake"]) for s in sessions if _is_nap(s) and _day(s["bed"]) == key)
        if mine:
            best = max(mine, key=lambda s: (s["light"] + s["deep"] + s["rem"], s["t"]))
            naps = [n for n in naps if n[1] <= best["bed"] or n[0] >= best["wake"]]
            out[key] = _night_from_session(store, best, naps)
        else:
            for n in _nights_from_activity(store, start, end):
                if n["date"] == key and (key not in out or n["total"] > out[key]["total"]):
                    out[key] = n
    return out


def sane_workout(w, today=None):
    """A workout that can be (the same rule as pshell_phone/health.py and
    HealthStore.kt): it ends after it starts, within 24 h, dated by the
    local day it started, not in the future."""
    if not isinstance(w, dict) or not isinstance(w.get("date"), str):
        return False
    try:
        start, end = int(w.get("start") or 0), int(w.get("end") or 0)
    except (TypeError, ValueError):
        return False
    if start <= 0 or not 0 < end - start <= 24 * 3600:
        return False
    return w["date"] <= (today or date.today().isoformat()) and w["date"] == _day(start)


def build_workouts(store, dates):
    """The workouts begun on the given local dates, each its summary with its
    track (heart rate, strength sets) when that came: keyed by `start`."""
    out = []
    details = store.kinds.get("workout_detail", {})
    for t, s in sorted(store.kinds.get("workout", {}).items()):
        if s.get("broken") or s.get("incomplete") or _day(t) not in dates:
            continue
        w = {k: v for k, v in s.items() if k != "t"}
        w["start"] = int(t)
        w["date"] = _day(t)
        detail = details.get(t) or {}
        if detail.get("hr"):
            w["hr"] = detail["hr"]
        if detail.get("sets"):
            w["sets"] = detail["sets"]
        w["at"] = int(time.time())
        if sane_workout(w):
            out.append(w)
    return out


def build(store, dates):
    """→ {days: [day], nights: [night], workouts: [workout]} for the given local dates."""
    days = [d for d in (build_day(store, k) for k in sorted(dates)) if d]
    nights = list(build_nights(store, dates).values())
    return {"days": days, "nights": nights, "workouts": build_workouts(store, dates)}


# ── Gadgetbridge's database export ───────────────────────────────────────
GB_TABLES = {
    # kind: (table, columns → sample)
    "activity": ("HUAMI_EXTENDED_ACTIVITY_SAMPLE", "TIMESTAMP, RAW_KIND, RAW_INTENSITY, STEPS, HEART_RATE, SLEEP, DEEP_SLEEP, REM_SLEEP",
                 lambda r: {"t": r[0], "k": r[1], "i": r[2], "s": r[3], "h": r[4], "sl": r[5] or 0, "d": r[6] or 0, "r": r[7] or 0}),
    "stress": ("HUAMI_STRESS_SAMPLE", "TIMESTAMP, STRESS", lambda r: {"t": r[0] // 1000, "v": r[1]}),
    "spo2": ("HUAMI_SPO2_SAMPLE", "TIMESTAMP, SPO2", lambda r: {"t": r[0] // 1000, "v": r[1]}),
    "resting": ("HUAMI_HEART_RATE_RESTING_SAMPLE", "TIMESTAMP, HEART_RATE", lambda r: {"t": r[0] // 1000, "v": r[1]}),
    "hrv": ("GENERIC_HRV_VALUE_SAMPLE", "TIMESTAMP, VALUE", lambda r: {"t": r[0] // 1000, "v": r[1]}),
    "breathing": ("HUAMI_SLEEP_RESPIRATORY_RATE_SAMPLE", "TIMESTAMP, RATE", lambda r: {"t": r[0] // 1000, "v": r[1]}),
    "temperature": ("GENERIC_TEMPERATURE_SAMPLE", "TIMESTAMP, TEMPERATURE", lambda r: {"t": r[0] // 1000, "v": round(r[1], 2)}),
    "pai": ("HUAMI_PAI_SAMPLE", "TIMESTAMP, PAI_LOW, PAI_MODERATE, PAI_HIGH, TIME_LOW, TIME_MODERATE, TIME_HIGH, PAI_TODAY, PAI_TOTAL",
            lambda r: {"t": r[0] // 1000, "low": r[1], "mod": r[2], "high": r[3], "minLow": r[4], "minMod": r[5], "minHigh": r[6], "today": r[7], "total": r[8]}),
}


def import_gadgetbridge(store, db_path, name_hint="Active 2"):
    """Reads a Gadgetbridge database export (read only) into the store; → dates."""
    from . import fetch
    con = sqlite3.connect(f"file:{db_path}?mode=ro", uri=True)
    dates = set()
    try:
        dev = con.execute("SELECT _id FROM DEVICE WHERE NAME LIKE ? OR NAME LIKE 'Amazfit%' ORDER BY _id DESC", (f"%{name_hint}%",)).fetchall()
        ids = [d[0] for d in dev]
        if not ids:
            return dates
        marks = ",".join("?" * len(ids))
        for kind, (table, cols, conv) in GB_TABLES.items():
            try:
                rows = con.execute(f"SELECT {cols} FROM {table} WHERE DEVICE_ID IN ({marks})", ids).fetchall()
            except sqlite3.Error:
                continue
            dates |= store.add(kind, [conv(r) for r in rows if r[1] is not None])
        try:
            # workouts: the raw summary Gadgetbridge kept, its start in ms (no track: that is a file there)
            rows = con.execute(f"SELECT START_TIME, RAW_SUMMARY_DATA FROM BASE_ACTIVITY_SUMMARY WHERE DEVICE_ID IN ({marks})", ids).fetchall()
            dates |= store.add("workout", [fetch.workout_summary(int(r[0]) // 1000, bytes(r[1])) for r in rows if r[0] and r[1]])
        except sqlite3.Error:
            pass
        try:
            rows = con.execute(f"SELECT TIMESTAMP, DATA FROM HUAMI_SLEEP_SESSION_SAMPLE WHERE DEVICE_ID IN ({marks})", ids).fetchall()
            sessions = []
            for _, blob in rows:
                if blob and len(blob) >= 594:
                    sessions += [x for x in fetch.parse("sleep", 0, bytes(blob[:594])) if not x.get("incomplete")]
            dates |= store.add("sleep", sessions)
        except sqlite3.Error:
            pass
    finally:
        con.close()
    oldest = (date.today() - timedelta(days=KEEP_DAYS)).isoformat()
    return {d for d in dates if d >= oldest}
