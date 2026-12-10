"""What the watch measured, fetched over Zepp OS (endpoint 0x004B controls,
characteristic 0x0005 carries the data), the way Gadgetbridge fetches it.

One type at a time: `01 type since(8)` → `10 01 01 length(4) start(8)`,
`02` → the data in numbered packets on 0x0005 → `10 02 01 crc32(4)`,
`03 09` acks and keeps the data on the watch (so Gadgetbridge or the other
side still gets it) → `10 03 …`. A type with more than one batch is asked
again from where the last one ended. Times are y y m d h m s tz (quarter
hours, DST included).

Workouts come one at a time (Gadgetbridge's FetchSportsSummaryOperation.java
and FetchSportsDetailsOperation.java): 0x05 gives the summary of the first
workout from `since` on, 0x06 asked from its start its track (heart rate,
strength sets), and the next summary is asked from its end.
"""

import math
import struct
import time
import zlib

DATA = "00000005-0000-3512-2118-0009af100700"
CONTROL = "00000004-0000-3512-2118-0009af100700"
ENDPOINT = 0x004B

TYPES = {
    "activity": 0x01, "heart_manual": 0x02, "pai": 0x0D, "stress_manual": 0x12, "stress": 0x13, "spo2": 0x25,
    "temperature": 0x2E, "breathing": 0x38, "resting": 0x3A, "heart_max": 0x3D, "sleep": 0x48, "hrv": 0x49,
    "spo2_sleep": 0x26, "workout": 0x05,
}
# asked only right after a workout's summary, from its start (HuamiFetchDataType.java SPORTS_DETAILS)
CODES = dict(TYPES, workout_detail=0x06)


def time_bytes(epoch):
    t = time.localtime(epoch)
    return struct.pack("<HBBBBBb", t.tm_year, t.tm_mon, t.tm_mday, t.tm_hour, t.tm_min, 0, t.tm_gmtoff // 900)


def parse_time(b):
    y, mo, d, h, mi, s = struct.unpack_from("<HBBBBB", b)
    tz = struct.unpack_from("<b", b, 7)[0] if len(b) >= 8 else 0
    # the watch's local time with its offset → epoch
    import calendar
    return calendar.timegm((y, mo, d, h, mi, s, 0, 0, 0)) - tz * 900


# ── what each type's bytes are ───────────────────────────────────────────
def parse(kind, start, data):
    """→ list of samples (dicts with "t", epoch seconds)."""
    out = []
    if kind == "activity":
        # 8 bytes a minute: kind, intensity, steps, heart rate, ?, sleep, deep, rem
        for i in range(0, len(data) - 7, 8):
            k, inten, steps, hr, _, sl, deep, rem = data[i:i + 8]
            out.append({"t": start + (i // 8) * 60, "k": k, "i": inten, "s": steps, "h": hr, "sl": sl, "d": deep, "r": rem})
    elif kind in ("stress",):
        for i, b in enumerate(data):
            if b not in (0, 0xFF):
                out.append({"t": start + i * 60, "v": b})
    elif kind == "temperature":
        for i in range(0, len(data) - 7, 8):
            v = struct.unpack_from("<h", data, i + 2)[0]
            if -1000 < v < 6000 and v != 0:
                out.append({"t": start + (i // 8) * 60, "v": v / 100})
    elif kind == "spo2":
        if data and data[0] == 2:
            for i in range(1, len(data) - 64, 65):
                ts, raw = struct.unpack_from("<Ib", data, i)
                v = raw + 128 if raw < 0 else raw
                if 70 <= v <= 100:
                    out.append({"t": ts, "v": v, "auto": raw < 0})
    elif kind in ("resting", "heart_manual", "heart_max"):
        for i in range(0, len(data) - 5, 6):
            ts, tz, hr = struct.unpack_from("<IbB", data, i)
            if 25 <= hr <= 230:
                out.append({"t": ts, "v": hr})
    elif kind == "hrv":
        for i in range(0, len(data) - 5, 6):
            ts, _, v = struct.unpack_from("<IbB", data, i)
            if 1 <= v <= 250:
                out.append({"t": ts, "v": v})
    elif kind == "breathing":
        for i in range(0, len(data) - 7, 8):
            ts, tz, rate = struct.unpack_from("<IbB", data, i)
            if 4 <= rate <= 40:
                out.append({"t": ts, "v": rate})
    elif kind == "pai":
        for i in range(0, len(data) - 101, 102):
            typ, ts = struct.unpack_from("<BI", data, i)
            if typ != 5:
                continue
            low, mod, high = struct.unpack_from("<fff", data, i + 37)
            tl, tm, th = struct.unpack_from("<hhh", data, i + 49)
            today, total = struct.unpack_from("<ff", data, i + 55)
            out.append({"t": ts, "low": round(low, 1), "mod": round(mod, 1), "high": round(high, 1),
                        "minLow": tl, "minMod": tm, "minHigh": th, "today": round(today, 1), "total": round(total, 1)})
    elif kind == "stress_manual":
        for i in range(0, len(data) - 4, 5):
            ts, v = struct.unpack_from("<IB", data, i)
            if v not in (0, 0xFF):
                out.append({"t": ts, "v": v})
    elif kind == "sleep":
        for i in range(0, len(data) - 593, 594):
            out.append(sleep_session(data[i:i + 594]))
    elif kind == "spo2_sleep":
        # FetchSpo2SleepOperation.java: version 2, then 30 bytes each – time(4) spo2 duration
        # high(6) low(6) signal quality(8) extend(4); anything else is not read at all.
        # The Active 2 without measurements (2026-12-10, every record of three nights):
        # spo2 100, high 100 ×6, low 99 ×6, the six quality bytes 0 – no reading: a record
        # counts only when one of the six windows has a signal.
        if data and data[0] == 2 and (len(data) - 1) % 30 == 0:
            for i in range(1, len(data), 30):
                ts, v = struct.unpack_from("<IB", data, i)
                if 70 <= v <= 100 and any(data[i + 18:i + 24]):
                    out.append({"t": ts, "v": v})
    elif kind == "workout":
        if start:
            out.append(workout_summary(start, data))
    elif kind == "workout_detail":
        detail = workout_detail(start, data)
        if detail:
            out.append(detail)
    return out


def next_since(kind, samples):
    """Where the next fetch of a kind starts after these samples; None when
    none of them is finished. A workout's next summary is asked from its end,
    one minute later when it began and ended in the same minute
    (FetchSportsDetailsOperation.java), past an unreadable one by a minute."""
    done = [s for s in samples if not s.get("incomplete")]
    if not done:
        return None
    if kind == "workout":
        return max(s["t"] + 60 if s.get("broken") else s["end"] + (60 if s["end"] // 60 == s["t"] // 60 else 0) for s in done)
    return max(int(s["t"]) for s in done) + 60


STAGE_KINDS = {4: "light", 5: "deep", 8: "rem", 7: "wake"}
MAX_SPAN = 1200   # minutes: no night (or nap) of the watch is longer than 20 h
PER_MINUTE = {"activity": 8, "stress": 1, "temperature": 8}   # the kinds kept a minute at a time: bytes a minute
# what is fetched again every time (s): a record still open (a night, a workout going on)
# holds `since` back only this long, minutes without a value are asked again only this far back
REREAD = 36 * 3600


def sleep_session(s):
    """One sleep record (594 bytes): times are minutes from the midnight
    before the day at offset 4. A session the watch has not finished yet
    carries 0xFFFF as its end (and zeros for the sums) – read as it was, that
    made a night of 65 536 minutes ("1092 h", dated weeks ahead). Such a
    record comes back as {"t", "incomplete": True}."""
    ts, midnight = struct.unpack_from("<II", s, 0)
    start_m, end_m = struct.unpack_from("<HH", s, 0x0A)
    if start_m == 0xFFFF or end_m == 0xFFFF or end_m < start_m or not 1 <= end_m + 1 - start_m <= MAX_SPAN:
        return {"t": ts, "incomplete": True}
    span = end_m + 1 - start_m
    base = midnight - 86400
    stages = []
    sums = {"light": 0, "deep": 0, "rem": 0, "wake": 0}
    for n in range(min(s[0x54], 100)):
        a, b, typ = struct.unpack_from("<HHB", s, 0x56 + 5 * n)
        if a == 0xFFFF or b == 0xFFFF or a > b or a < start_m - 5 or b > end_m + 5:
            continue
        kind = STAGE_KINDS.get(typ, "light")
        stages.append([kind, base + a * 60, base + (b + 1) * 60])
        sums[kind] += b + 1 - a
    rem, light, deep, awake = struct.unpack_from("<HHHH", s, 0x24A)
    summary = (rem, light, deep, awake)
    if any(v > span for v in summary) or sum(summary) > span + 5 or (not any(summary) and stages):
        rem, light, deep, awake = sums["rem"], sums["light"], sums["deep"], sums["wake"]
    score, hr = s[0x16], s[0x15]
    return {"t": ts, "bed": base + start_m * 60, "wake": base + (end_m + 1) * 60, "avgHr": hr if 30 <= hr <= 200 else 0,
            "score": score if score <= 100 else 0, "stages": stages, "rem": rem, "light": light, "deep": deep, "awake": awake}


# ── workouts ─────────────────────────────────────────────────────────────
# ZeppOsActivityType.java: the summary's type code → Gadgetbridge's ActivityKind
WORKOUT_KINDS = {
    0x01: "outdoor_running", 0x02: "treadmill", 0x03: "walking", 0x04: "outdoor_cycling", 0x05: "free_training",
    0x06: "pool_swim", 0x07: "swimming_openwater", 0x08: "indoor_cycling", 0x09: "elliptical_trainer",
    0x0A: "outdoor_cycling", 0x0F: "hiking", 0x11: "tennis", 0x15: "jump_roping", 0x17: "rowing",
    0x18: "indoor_fitness", 0x28: "indoor_walking", 0x29: "curling", 0x2C: "ice_skating", 0x2D: "indoor_ice_skating",
    0x30: "bmx", 0x31: "hiit", 0x32: "core_training", 0x33: "aerobic_combo", 0x34: "strength_training",
    0x35: "stretching", 0x36: "stair_climber", 0x37: "flexibility", 0x39: "stepper", 0x3B: "gymnastics", 0x3C: "yoga",
    0x3D: "pilates", 0x40: "fishing", 0x41: "sailing", 0x42: "rowing", 0x43: "skateboarding", 0x45: "roller_skating",
    0x46: "rock_climbing", 0x47: "ballet", 0x48: "belly_dance", 0x49: "square_dance", 0x4A: "street_dance",
    0x4B: "ballroom_dance", 0x4C: "dance", 0x4D: "zumba", 0x4E: "cricket", 0x4F: "baseball", 0x50: "bowling",
    0x51: "squash", 0x55: "basketball", 0x56: "softball", 0x57: "gateball", 0x58: "volleyball", 0x59: "table_tennis",
    0x5B: "handball", 0x5C: "badminton", 0x5D: "archery", 0x5E: "horse_riding", 0x5F: "kendo", 0x60: "karate",
    0x61: "boxing", 0x62: "judo", 0x63: "wrestling", 0x64: "tai_chi", 0x65: "muay_thai", 0x66: "taekwondo",
    0x67: "martial_arts", 0x68: "kickboxing", 0x6D: "aerobics", 0x6F: "mass_gymnastics", 0x70: "latin_dance",
    0x71: "jazz_dance", 0x72: "cardio_combat", 0x73: "hula_hoop", 0x74: "frisbee", 0x75: "darts", 0x76: "kite_flying",
    0x77: "tug_of_war", 0x7A: "beach_volleyball", 0x81: "parkour", 0x82: "cross_training", 0x83: "race_walking",
    0x84: "driving", 0x8A: "dragon_boat", 0x8C: "kayaking", 0x8F: "spinning", 0x90: "air_walker", 0x91: "wall_ball",
    0x92: "folk_dance", 0x93: "jujitsu", 0x94: "fencing", 0x95: "horizontal_bar", 0x96: "parallel_bars",
    0x97: "billiards", 0x98: "sepak_takraw", 0x99: "dodgeball", 0x9A: "water_polo", 0x9B: "finswimming",
    0x9C: "artistic_swimming", 0x9D: "snorkeling", 0x9E: "ice_hockey", 0x9F: "swing", 0xA0: "shuffleboard",
    0xA1: "table_football", 0xA2: "shuttlecock", 0xA3: "somatosensory_game", 0xA4: "futsal", 0xA5: "hip_hop",
    0xA6: "pole_dance", 0xA7: "battle_rope", 0xA8: "breaking", 0xA9: "hacky_sack", 0xAA: "bocce", 0xAB: "jai_alai",
    0xAC: "flowriding", 0xAD: "chess", 0xAE: "checkers", 0xAF: "weiqi", 0xB0: "bridge", 0xB1: "board_game",
    0xB8: "bouldering", 0xB9: "modern_dance", 0xBC: "floorball", 0xBD: "esports", 0xBF: "soccer", 0xCE: "e_bike",
}
SWIMS = (0x06, 0x07)
MAX_WORKOUT = 86400   # seconds


def _round(x, places=0):
    """half up, as Kotlin's Math.round (Python's round() rounds half to even)"""
    f = 10 ** places
    v = math.floor(x * f + 0.5) / f
    return int(v) if places == 0 else v


def _varint(b, i):
    v, shift = 0, 0
    while i < len(b) and shift < 70:
        c = b[i]
        i += 1
        v |= (c & 0x7F) << shift
        shift += 7
        if not c & 0x80:
            return v & 0xFFFFFFFFFFFFFFFF, i
    return None, i


def proto(b):
    """A protobuf message → {field: [(wire type, value)]}: varints as numbers,
    fixed64/32 and length-delimited as bytes; None when it is not one."""
    out = {}
    i = 0
    while i < len(b):
        key, i = _varint(b, i)
        if key is None or key >> 3 == 0:
            return None
        field, wire = key >> 3, key & 7
        if wire == 0:
            v, i = _varint(b, i)
            if v is None:
                return None
        elif wire in (1, 5):
            n = 8 if wire == 1 else 4
            if i + n > len(b):
                return None
            v, i = bytes(b[i:i + n]), i + n
        elif wire == 2:
            n, i = _varint(b, i)
            if n is None or i + n > len(b):
                return None
            v, i = bytes(b[i:i + n]), i + n
        else:
            return None
        out.setdefault(field, []).append((wire, v))
    return out


def _int32(v):
    v &= 0xFFFFFFFF
    return v - (1 << 32) if v >= 1 << 31 else v


def _pint(m, f):
    """an int32 field (proto3: missing is 0)"""
    vals = [v for w, v in (m or {}).get(f, []) if w == 0]
    return _int32(vals[-1]) if vals else 0


def _pfloat(m, f):
    vals = [v for w, v in (m or {}).get(f, []) if w == 5]
    return struct.unpack("<f", vals[-1])[0] if vals else 0.0


def _psub(m, f):
    vals = [v for w, v in (m or {}).get(f, []) if w == 2]
    return proto(vals[-1]) if vals else None


def _pints(m, f):
    """a repeated int32, packed or not"""
    out = []
    for w, v in (m or {}).get(f, []):
        if w == 0:
            out.append(_int32(v))
        elif w == 2:
            i = 0
            while i < len(v):
                x, i = _varint(v, i)
                if x is None:
                    return []
                out.append(_int32(x))
    return out


def workout_summary(start, data):
    """One workout's summary: 2 bytes version (0x8000), then the protobuf
    WorkoutSummary of Gadgetbridge's huami.proto, read as
    ZeppOsActivitySummaryParser.java does. `start` is the fetch's start time
    (Gadgetbridge takes it from there too). Values a body or a watch cannot
    have are left out; without a usable duration it is {"t", "broken"}."""
    broken = {"t": start, "broken": True}
    m = proto(data[2:]) if len(data) >= 2 else None
    if m is None or 7 not in m:
        return broken
    tm = _psub(m, 7)
    total = _pint(tm, 1)
    if tm is None or not 0 < total <= MAX_WORKOUT:
        return broken
    w = {"t": start, "end": start + total, "duration": total}
    active, pause = _pint(tm, 2), _pint(tm, 3)
    if 0 < active <= total:
        w["active"] = active
    if 0 < pause <= total:
        w["pause"] = pause
    ty = _psub(m, 3)
    code = _pint(ty, 1)
    # Gadgetbridge looks the code up as a byte
    w["type"] = code
    w["kind"] = WORKOUT_KINDS.get(code & 0xFF, "unknown")
    if _pint(ty, 2) == 1:
        w["auto"] = True
    hr = _psub(m, 19)
    for f, name in ((1, "avgHr"), (2, "maxHr"), (3, "minHr")):
        v = _pint(hr, f)
        if 25 <= v <= 230:
            w[name] = v
    if "avgHr" in w and "maxHr" in w and w["avgHr"] > w["maxHr"]:
        del w["avgHr"], w["maxHr"]
    dist = _pfloat(_psub(m, 4), 1)
    if math.isfinite(dist) and 0 < dist < 1e6:
        w["distance"] = _round(dist)
    cal = _pint(_psub(m, 16), 1)
    if 0 < cal <= 20000:
        w["calories"] = cal
    st = _psub(m, 11)
    if st is not None:
        steps, stride = _pint(st, 4), _pint(st, 3)
        if 0 < steps <= 200000:
            w["steps"] = steps
        if 0 < stride <= 300:
            w["stride"] = stride
        for f, name in ((1, "cadence"), (2, "maxCadence")):
            c = _pfloat(st, f) * 60   # steps a second → a minute
            if math.isfinite(c) and 1 <= c <= 300:
                w[name] = _round(c)
    pace = _psub(m, 10)
    if pace is not None:
        # seconds a metre: × 1000 → s/km; swimming × 100 → s/100 m
        swim = code & 0xFF in SWIMS
        for f, name in ((1, "pace100" if swim else "pace"), (2, "bestPace100" if swim else "bestPace")):
            p = _pfloat(pace, f) * (100 if swim else 1000)
            if math.isfinite(p) and 30 <= p <= 3600:
                w[name] = _round(p)
    zones = _psub(m, 22)
    if zones is not None:
        # N/A, warm-up, fat burn, aerobic, anaerobic, extreme: seconds in each, and each zone's upper bpm
        secs, tops = _pints(zones, 3), _pints(zones, 2)
        if len(secs) == 6 and all(0 <= v <= total + 60 for v in secs) and sum(secs) <= total + 60:
            w["zones"] = secs
        if len(tops) == 6 and all(0 <= v <= 250 for v in tops):
            w["zoneMax"] = tops
    te = _psub(m, 21)
    if te is not None:
        for f, name in ((4, "aerobic"), (5, "anaerobic")):
            v = _pfloat(te, f)
            if math.isfinite(v) and 0 < v <= 5:
                w[name] = _round(v, 1)
        load, vo2 = _pint(te, 6), _pint(te, 7)
        if 0 < load <= 1000:
            w["load"] = load
        if 10 <= vo2 <= 100:
            w["vo2max"] = vo2
    alt = _psub(m, 13)
    if alt is not None:
        for f, name in ((5, "ascent"), (6, "descent")):
            v = _pint(alt, f)   # cm
            if 0 < v <= 2000000:
                w[name] = _round(v / 100)
    jumps = _pint(_psub(m, 5), 1)
    if 0 < jumps <= 100000:
        w["jumps"] = jumps
    laps = _pint(_psub(m, 9), 2)
    if 0 < laps <= 10000:
        w["laps"] = laps
    return w


HR_STEP = 5   # seconds: a workout's heart rate is kept at most every 5 s


def workout_detail(start, data):
    """A workout's track (0x06), the TLVs of ZeppOsActivityDetailsParser.java
    (BER tags and lengths): 1 a time (4 bytes ?, ms as 8), 8 heart rate (ms
    offset from that time as a signed short, bpm), 15 a strength set (reps
    at 15, kg × 10 at 18, 0xFFFF none). The rest (GPS, speed, laps …) is
    skipped. → {"t": start, "hr": [[s from start, bpm]], "sets": [[reps,
    kg]]}, or None when it has neither."""
    i, ts = 0, 0
    beats, sets = {}, []
    n = len(data)
    while i < n:
        tag = data[i]
        i += 1
        if tag & 0x1F == 0x1F:
            while i < n:
                b = data[i]
                i += 1
                tag = (tag << 8) | b
                if not b & 0x80:
                    break
        if i >= n:
            break
        length = data[i]
        i += 1
        if length & 0x80:
            k = length & 0x7F
            if k == 0 or k > 4 or i + k > n:
                break
            length = int.from_bytes(data[i:i + k], "big")
            i += k
        if i + length > n:
            break
        v = data[i:i + length]
        i += length
        if tag == 1 and length == 12:
            ts = struct.unpack_from("<q", v, 4)[0]
        elif tag == 8 and length == 3 and ts > 0:
            offset, bpm = struct.unpack_from("<hB", v)
            sec = (ts + offset + 500) // 1000
            # the last for the same second wins (Gadgetbridge upserts the point)
            if 25 <= bpm <= 230 and start <= sec <= start + MAX_WORKOUT:
                beats[sec] = bpm
        elif tag == 15 and length == 34:
            reps, weight = struct.unpack_from("<H", v, 15)[0], struct.unpack_from("<H", v, 18)[0]
            if 0 < reps < 1000:
                sets.append([reps, 0 if weight == 0xFFFF else weight / 10])
    thin = {}
    for sec in sorted(beats):
        thin[(sec - start) // HR_STEP] = [sec - start, beats[sec]]
    if not thin and not sets:
        return None
    out = {"t": start}
    if thin:
        out["hr"] = [thin[k] for k in sorted(thin)]
    if sets:
        out["sets"] = sets
    return out


class Fetcher:
    """send(payload) writes to endpoint 0x004B; done(kind, samples, until)
    after each type; finished() when all are through."""

    def __init__(self, send, done, finished, log=lambda t: None, nothing=lambda kind, since: None, reached=lambda kind, until: None):
        """nothing(kind, since): the watch has nothing of that kind from `since` on;
        reached(kind, until): a kind kept a minute at a time has its data up to
        there, minutes without a value included"""
        self.send, self.done, self.finished, self.log, self.nothing, self.reached = send, done, finished, log, nothing, reached
        self.queue = []
        self.current = None

    def start(self, since):
        """since: {kind: epoch} – from where each type is wanted."""
        self.queue = [(k, since.get(k, time.time() - 30 * 86400)) for k in TYPES]
        self.rounds = {}
        self.next()

    def busy(self):
        return self.current is not None

    def next(self):
        if not self.queue:
            self.current = None
            self.finished()
            return
        kind, since = self.queue.pop(0)
        self.current = {"kind": kind, "since": since, "buf": bytearray(), "counter": -1, "ok": True, "start": None, "length": 0}
        self.send(bytes([0x01, CODES[kind]]) + time_bytes(since))

    def on_data(self, value):
        c = self.current
        if not c or not value:
            return
        if (c["counter"] + 1) & 0xFF == value[0]:
            c["counter"] = value[0]
            c["buf"] += value[1:]
        else:
            c["ok"] = False

    def on_control(self, p):
        c = self.current
        if not c or len(p) < 3 or p[0] != 0x10:
            return
        if p[1] == 0x01:
            if p[2] != 0x01:
                self.log(f"fetch {c['kind']}: refused ({p[2]:02x})")
                self.next()
                return
            c["length"] = struct.unpack_from("<I", p, 3)[0]
            c["start"] = parse_time(p[7:15])
            if c["length"] == 0:
                self.log(f"fetch {c['kind']}: nothing since {time.strftime('%F %R', time.localtime(c['since']))}")
                if self.rounds.get(c["kind"], 0) == 0:
                    self.nothing(c["kind"], c["since"])
                self.send(b"\x03\x09")
                return
            self.send(b"\x02")
        elif p[1] == 0x02:
            kind = c["kind"]
            crc_ok = len(p) < 7 or struct.unpack_from("<I", p, 3)[0] == zlib.crc32(bytes(c["buf"]))
            # a workout's track belongs to the start it was asked from
            start = c["since"] if kind == "workout_detail" else c["start"]
            samples = parse(kind, start, bytes(c["buf"])) if c["ok"] and crc_ok else []
            self.send(b"\x03\x09")   # keep it on the watch
            until = max([s["t"] for s in samples if not s.get("incomplete")], default=0)
            # a kind kept a minute at a time covers its minutes whether they hold a value or not
            per = PER_MINUTE.get(kind)
            reach = c["start"] + len(c["buf"]) // per * 60 if per and c["ok"] and crc_ok and c["start"] and len(c["buf"]) >= per else None
            stamp = lambda t: time.strftime('%F %R', time.localtime(t or 0))
            unfinished = [s["t"] for s in samples if s.get("incomplete")]
            self.log(f"fetch {kind}: {len(c['buf'])} bytes, {len(samples) - len(unfinished)} samples"
                     + (f", unfinished {', '.join(map(stamp, unfinished))}" if unfinished else "")
                     + f" from {stamp(c['start'])}" + (f" to {stamp(reach)}" if reach else "")
                     + ("" if c["ok"] and crc_ok else " (broken)"))
            if samples:
                self.done(kind, samples, until)
            if reach:
                self.reached(kind, reach)
            n = self.rounds.get(kind, 0) + 1
            self.rounds[kind] = n
            if kind == "workout":
                # one workout a round: its track, then the next from its end
                nxt = next_since(kind, samples)
                if nxt is not None and nxt < time.time() - 120 and n < 10 and nxt > c["since"]:
                    self.queue.insert(0, (kind, nxt))
                w = samples[0] if samples else {}
                if w.get("end") and w["end"] <= time.time():
                    self.queue.insert(0, ("workout_detail", w["t"]))
            # more than one batch: on from where this one ended (at most 10 rounds a type)
            elif kind != "workout_detail":
                nxt = max(until + 60 if until else 0, reach or 0)
                if c["since"] < nxt < time.time() - 120 and n < 10:
                    self.queue.insert(0, (kind, nxt))
        elif p[1] == 0x03:
            self.next()
