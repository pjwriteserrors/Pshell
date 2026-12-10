"""What the watch measured, kept as a history for the shell's >watch.

The face hands it over now and then ({"t":"health","d":…}, watch/face/lib/
health.js): last night's sleep with its stages, the heart through the day
in 10-minute means, stress and blood oxygen by the hour, skin temperature by
the half hour, the day's activity. The watch counts minutes from 0:00 of
its day; `at` (ms) and `minute` (now, in that count) place them in time.

Kept in watch-health.json: nights by the day they ended, days by their
date, workouts by their start (epoch seconds, as a string), all for DAYS
days. The topic "watch" (owner daemon, local) is what
the shell sees: the last nights and days, today in full.
"""

import json
import os
import time
from datetime import date, datetime, timedelta

from . import config

FILE = config.STATE / "watch-health.json"
DAYS = 120
STAGES = ("wake", "rem", "light", "deep")


def _number(value, default=0):
    try:
        number = float(value)
    except (TypeError, ValueError):
        return default
    return number if number == number else default  # NaN


def _series(values, length, low=None):
    """A list of at most `length` numbers; what is not one becomes 0."""
    out = []
    for value in list(values or [])[:length] if isinstance(values, list) else []:
        number = round(_number(value), 1)
        out.append(0 if low is not None and number <= low else number)
    return out


def _day(stamp):
    return datetime.fromtimestamp(stamp).date().isoformat()


def sane_night(night, today=None):
    """A night that can be: under 24 h, after going to bed, not in the future,
    dated by the day it ended. An unfinished sleep record of the watch once
    made a night of 65 536 minutes, dated weeks ahead."""
    if not isinstance(night, dict) or not isinstance(night.get("date"), str):
        return False
    today = today or date.today().isoformat()
    try:
        total = float(night.get("total") or 0)
        bed, wake = int(night.get("bed") or 0), int(night.get("wake") or 0)
    except (TypeError, ValueError):
        return False
    if not 0 < total < 1440 or not 0 < wake - bed <= 24 * 3600:
        return False
    return night["date"] <= today and night["date"] == _day(wake)


def clean_spo2(night):
    """SpO₂ in sleep that is only the watch's placeholder (every reading 100 %,
    synced before 2026-12-10) is no reading: those fields go."""
    samples = night.get("spo2Samples") if isinstance(night, dict) else None
    if isinstance(night, dict) and "spo2" in night and (not isinstance(samples, list) or all(
            isinstance(s, list) and len(s) > 1 and _number(s[1]) >= 100 for s in samples)):
        return {k: v for k, v in night.items() if k not in ("spo2", "spo2Min", "spo2Samples")}
    return night


def sane_workout(workout, today=None):
    """A workout that can be: it ends after it starts, within 24 h, dated by
    the local day it started, not in the future (zepp/healthbuild.py)."""
    if not isinstance(workout, dict) or not isinstance(workout.get("date"), str):
        return False
    try:
        start, end = int(workout.get("start") or 0), int(workout.get("end") or 0)
    except (TypeError, ValueError):
        return False
    if start <= 0 or not 0 < end - start <= 24 * 3600:
        return False
    return workout["date"] <= (today or date.today().isoformat()) and workout["date"] == _day(start)


def sane_day(day, today=None):
    return isinstance(day, dict) and isinstance(day.get("date"), str) and day["date"] <= (today or date.today().isoformat())


class Health:
    def __init__(self, path=None):
        self.path = path or FILE
        self.nights = {}
        self.days = {}
        self.workouts = {}
        self.synced = 0
        self.battery = -1
        # who holds the watch's link on the phone side and whether the phone is in use (health.phone)
        self.phone = {}
        try:
            data = json.loads(self.path.read_text())
            self.nights = {k: clean_spo2(v) for k, v in (data.get("nights") or {}).items() if sane_night(v)}
            self.days = {k: v for k, v in (data.get("days") or {}).items() if sane_day(v)}
            self.workouts = {k: v for k, v in (data.get("workouts") or {}).items() if sane_workout(v) and k == str(v["start"])}
            self.synced = data.get("synced") or 0
            self.battery = data.get("battery", -1)
        except (OSError, ValueError, AttributeError):
            pass

    def save(self):
        self.path.parent.mkdir(parents=True, exist_ok=True)
        temporary = self.path.with_suffix(".tmp")
        descriptor = os.open(temporary, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
        with os.fdopen(descriptor, "w") as handle:
            json.dump({"nights": self.nights, "days": self.days, "workouts": self.workouts, "synced": self.synced, "battery": self.battery}, handle, separators=(",", ":"))
        temporary.replace(self.path)

    # ── taking it in ───────────────────────────────────────────────────────
    def add(self, d, now=None):
        """Takes one handover; returns False when it is not one."""
        if not isinstance(d, dict):
            return False
        now = now or time.time()
        at = _number(d.get("at")) / 1000 or now
        # the watch's clock wins for where its day starts, ours if it is off
        if abs(at - now) > 6 * 3600:
            at = now
        minute = int(_number(d.get("minute"), -1))
        if not 0 <= minute < 1440:
            local = datetime.fromtimestamp(at)
            minute = local.hour * 60 + local.minute
        midnight = int(at // 60 * 60) - minute * 60
        today = _day(midnight + 3600)

        self.synced = int(at)
        self.battery = int(_number(d.get("battery"), -1))
        night = self._night(d.get("sleep"), midnight, minute)
        if night and sane_night(night):
            self.nights[night["date"]] = night
        self._today(today, d, midnight, at)
        self._week(d, midnight)
        self._trim(today)
        self.save()
        return True

    def _night(self, sleep, midnight, minute):
        if not isinstance(sleep, dict):
            return None
        total = int(_number(sleep.get("total")))
        if total <= 0:
            return None
        end = int(_number(sleep.get("end"))) % 1440
        start = int(_number(sleep.get("start"))) % 1440
        # it ended today, or yesterday if that time has not come yet today
        wake = midnight + end * 60
        if end > minute + 5:
            wake -= 86400
        length = (end - start) % 1440 or total
        bed = wake - length * 60

        def place(m):
            back = (end - int(_number(m)) % 1440) % 1440
            # a stage may run on a little past the end the watch gives
            if back > 1380:
                back -= 1440
            return wake - back * 60

        stages = []
        sums = dict.fromkeys(STAGES, 0)
        for stage in sleep.get("stages") or []:
            if not isinstance(stage, list) or len(stage) < 3:
                continue
            kind = stage[0] if stage[0] in STAGES else "light"
            begin, stop = place(stage[1]), place(stage[2])
            if stop <= begin:
                continue
            # minutes from going to bed: compact, and the shell needs no dates
            stages.append([kind, round((begin - bed) / 60), round((stop - bed) / 60)])
            sums[kind] += round((stop - begin) / 60)
        stages.sort(key=lambda s: s[1])
        naps = []
        for nap in sleep.get("naps") or []:
            if isinstance(nap, list) and len(nap) >= 2:
                begin = midnight + int(_number(nap[0])) % 1440 * 60
                stop = midnight + int(_number(nap[1])) % 1440 * 60
                if stop > begin:
                    naps.append([begin, stop])
        deep = int(_number(sleep.get("deep"))) or sums["deep"]
        return {
            "date": _day(wake),
            "bed": bed,
            "wake": wake,
            "total": total,
            "score": int(_number(sleep.get("score"))),
            "deep": deep,
            "light": sums["light"],
            "rem": sums["rem"],
            "awake": sums["wake"],
            "stages": stages,
            "naps": naps,
        }

    def _today(self, key, d, midnight, at):
        day = dict(self.days.get(key) or {})
        day["date"] = key
        for name in ("steps", "calories", "stand", "fat"):
            part = d.get(name)
            if isinstance(part, dict):
                day[name] = int(_number(part.get("now")))
                day[name + "Goal"] = int(_number(part.get("goal")))
        if "distance" in d:
            day["distance"] = int(_number(d.get("distance")))
        heart = d.get("heart")
        if isinstance(heart, dict):
            day["heart"] = _series(heart.get("day"), 144)
            day["resting"] = int(_number(heart.get("resting")))
            day["last"] = int(_number(heart.get("last")))
            day["max"] = int(_number(heart.get("max")))
            day["maxAt"] = int(_number(heart.get("maxAt")))
        stress = d.get("stress")
        if isinstance(stress, dict):
            day["stress"] = _series(stress.get("hours"), 24)
            day["stressNow"] = int(_number(stress.get("now")))
        oxygen = d.get("oxygen")
        if isinstance(oxygen, dict):
            # the last 24 hours up to now, oldest first
            day["oxygen"] = _series(oxygen.get("hours"), 24)
            day["oxygenNow"] = int(_number(oxygen.get("now")))
        if "temperature" in d:
            day["temperature"] = _series(d.get("temperature"), 48, low=-100)
        pai = d.get("pai")
        if isinstance(pai, dict):
            day["pai"] = round(_number(pai.get("total")))
            day["paiToday"] = round(_number(pai.get("today")))
        day["at"] = int(at)
        self.days[key] = day

    def _week(self, d, midnight):
        """The last week's stress and PAI by the day fill days the face
        did not reach."""
        stress = (d.get("stress") or {}).get("week") if isinstance(d.get("stress"), dict) else None
        pai = (d.get("pai") or {}).get("week") if isinstance(d.get("pai"), dict) else None
        for name, values in (("stressDay", stress), ("paiDay", pai)):
            if not isinstance(values, list):
                continue
            for back, value in enumerate(reversed(values[:7])):
                key = _day(midnight + 3600 - back * 86400)
                number = round(_number(value))
                if number > 0:
                    day = self.days.setdefault(key, {"date": key})
                    day[name] = number

    def _trim(self, today):
        oldest = (date.fromisoformat(today) - timedelta(days=DAYS)).isoformat()
        self.nights = {k: v for k, v in self.nights.items() if k >= oldest}
        self.days = {k: v for k, v in self.days.items() if k >= oldest}
        self.workouts = {k: v for k, v in self.workouts.items() if v["date"] >= oldest}

    def merge(self, days, nights, synced=None, battery=None, workouts=None):
        """Days and nights built from the watch's own data (scripts/amazfit or
        the phone app): each replaces the one of its date, keeping what the
        face had sent that the fetch has not (calories, goals). Workouts by
        their start: the newer `at` wins; one within a minute of another of
        the same type is that one."""
        changed = 0
        for workout in workouts or []:
            if not sane_workout(workout):
                continue
            key = str(int(workout["start"]))
            old = self.workouts.get(key)
            if old and (workout.get("at") or 0) < (old.get("at") or 0):
                continue
            if any(k != key and w.get("type") == workout.get("type") and abs(int(k) - int(key)) < 60 for k, w in self.workouts.items()):
                continue
            self.workouts[key] = workout
            changed += 1
        for day in days or []:
            if sane_day(day):
                old = self.days.get(day["date"]) or {}
                self.days[day["date"]] = {**old, **day}
                changed += 1
        for night in nights or []:
            night = clean_spo2(night)
            if sane_night(night):
                old = self.nights.get(night["date"])
                # an estimate from the minutes never replaces the watch's own night
                if old and night.get("estimated") and not old.get("estimated"):
                    continue
                self.nights[night["date"]] = night
                changed += 1
        if changed:
            self.synced = int(synced or time.time())
            if battery is not None:
                self.battery = int(battery)
            self._trim(date.today().isoformat())
            self.save()
        return changed

    def phone_side(self, device, owner, in_use, at=None):
        """The Health app on the phone: whether it holds the watch's link and
        whether the phone is in use – the shell forwards to the watch only
        when neither the phone nor the PC is."""
        self.phone = {"device": str(device or ""), "owner": bool(owner), "inUse": bool(in_use), "at": int(at or time.time())}

    # ── what the shell sees ────────────────────────────────────────────────
    def view(self, link=None):
        today = date.today().isoformat()
        days = []
        for key in sorted(self.days)[-60:]:
            day = self.days[key]
            hours = [v for v in day.get("stress") or [] if v > 0]
            days.append({
                "date": key,
                "steps": day.get("steps", 0),
                "stepsGoal": day.get("stepsGoal", 0),
                "calories": day.get("calories", 0),
                "resting": day.get("resting", 0),
                "stress": round(sum(hours) / len(hours)) if hours else day.get("stressDay", 0),
                "pai": day.get("paiDay", day.get("paiToday", 0)),
            })
        latest = self.days.get(today) or (self.days[max(self.days)] if self.days else {})
        return {
            "synced": self.synced,
            "battery": self.battery,
            "link": link or {},
            "phone": self.phone,
            "nights": [self.nights[k] for k in sorted(self.nights)[-60:]],
            "days": days,
            "workouts": [self.workouts[k] for k in sorted(self.workouts)[-60:]],
            "today": latest,
        }
