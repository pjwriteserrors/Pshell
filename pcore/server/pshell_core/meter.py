"""The electricity meter: readings the user types in (`provider.readings` in
smarthome.json), and what they say about the whole home next to the plugs.

A reading is `{id, at, kwh, old?}`; `old` is the last number of a meter that
was replaced at `at` (the reading is then the new meter's first). Between two
readings the home used their difference, spread evenly over the time between.
After the last one, the meter is estimated: what the plugs counted since, plus
the rest of the home (meter minus plugs over the last weeks between readings)
per day. Ahead of now, the recent rate goes on, shaped like the same time a
year before when the readings reach back that far.

The billing year starts on `provider.year_from` ("MM-DD", else the first
reading's day); its forecast in kWh and € (price and base fee per day, with
`provider.changes` for a new price from a day on) against twelve payments
gives the back payment (> 0) or the credit (< 0).
"""
import calendar
import datetime
import secrets
import time

DAY = 86400
RECENT = 28                 # days the rate looks back
HIGH = 10_000_000           # kWh a meter can show
REMIND_HOUR = 9


def number(value):
    return value if isinstance(value, (int, float)) and not isinstance(value, bool) else None


def local(at):
    return datetime.datetime.fromtimestamp(at)


def midnight(day):
    return datetime.datetime.combine(day, datetime.time()).timestamp()


def month_start(day, add=0):
    index = day.year * 12 + day.month - 1 + add
    return datetime.date(index // 12, index % 12 + 1, 1)


def same_day(year, month_day):
    """`MM-DD` in a year; Feb 29 is Feb 28 in other years."""
    month, day = (int(x) for x in month_day.split("-"))
    return datetime.date(year, month, min(day, calendar.monthrange(year, month)[1]))


def clean(readings):
    out = []
    for r in readings or []:
        if isinstance(r, dict) and number(r.get("at")) is not None and number(r.get("kwh")) is not None:
            out.append(r)
    return sorted(out, key=lambda r: r["at"])


def year_from(provider, readings):
    value = provider.get("year_from")
    if isinstance(value, str) and len(value) == 5:
        try:
            same_day(2024, value)
            return value
        except ValueError:
            pass
    return local(readings[0]["at"]).strftime("%m-%d") if readings else "01-01"


def tariff(provider, day):
    """(ct per kWh, € base a month) on a day: the provider's, or the last change from that day or before."""
    price, base = number(provider.get("price")), number(provider.get("base"))
    for change in sorted(provider.get("changes") or [], key=lambda c: c.get("from") or ""):
        if change.get("from") and change["from"] <= day.isoformat():
            price = number(change.get("price")) if number(change.get("price")) is not None else price
            base = number(change.get("base")) if number(change.get("base")) is not None else base
    return price, base


class Meter:
    def __init__(self, provider, plugs, now=None):
        """`plugs(day_iso)` → kWh all plugs counted that day, `plugs.first` the first day any counted (or None)."""
        self.provider = provider
        self.plugs = plugs
        self.now = now or time.time()
        self.readings = clean(provider.get("readings"))
        # the home's use since the first reading, through meter changes
        self.points = []
        used = 0.0
        for i, r in enumerate(self.readings):
            if i:
                before = self.readings[i - 1]["kwh"]
                used += (r["old"] if number(r.get("old")) is not None else r["kwh"]) - before
            self.points.append((r["at"], used))
        self.estimate()

    # ── plugs ──
    def plugs_between(self, a, b):
        if b <= a:
            return 0.0
        total, day = 0.0, local(a).date()
        while midnight(day) < b:
            start, end = midnight(day), midnight(day + datetime.timedelta(days=1))
            # today: what the plugs counted so far is all of it
            span = min(end, self.now) - start
            part = (min(b, end) - max(a, start)) / span if span > 0 else 0
            if part > 0:
                total += self.plugs(day.isoformat()) * min(part, 1)
            day += datetime.timedelta(days=1)
        return total

    def plugs_cover(self, at):
        first = getattr(self.plugs, "first", None)
        return first is not None and first <= local(at).date().isoformat()

    # ── the estimate after the last reading ──
    def estimate(self):
        self.rest = None
        self.span_rate = None
        self.now_used = self.points[-1][1] if self.points else None
        if len(self.points) < 2:
            if self.points:
                self.now_used += self.plugs_between(self.points[-1][0], self.now)
            return
        last_at, last_used = self.points[-1]
        # back from the last reading to one at least RECENT days before it
        k = len(self.points) - 2
        while k > 0 and last_at - self.points[k][0] < RECENT * DAY:
            k -= 1
        k_at, k_used = self.points[k]
        days = max((last_at - k_at) / DAY, 1 / 24)
        self.span_rate = (last_used - k_used) / days
        since = max(self.now - last_at, 0) / DAY
        if self.plugs_cover(k_at):
            self.rest = max(self.span_rate - self.plugs_between(k_at, last_at) / days, 0.0)
            self.now_used = last_used + self.plugs_between(last_at, self.now) + self.rest * since
        else:
            self.now_used = last_used + self.span_rate * since

    def rate(self):
        """kWh a day over the last RECENT days (estimate included)."""
        if len(self.points) < 2:
            return None
        start = max(self.points[0][0], self.now - RECENT * DAY)
        days = (self.now - start) / DAY
        if days < 1:
            return self.span_rate
        return (self.now_used - self.used_at(start)) / days

    def used_at(self, at):
        """The home's use since the first reading at a time (before it: negative)."""
        pts = self.points
        first_at, first_used = pts[0]
        if at <= first_at:
            first_rate = (pts[1][1] - first_used) / max((pts[1][0] - first_at) / DAY, 1 / 24)
            return first_used - first_rate * (first_at - at) / DAY
        last_at, last_used = pts[-1]
        if at <= last_at:
            for (a, ua), (b, ub) in zip(pts, pts[1:]):
                if a <= at <= b:
                    return ua + (ub - ua) * (at - a) / (b - a) if b > a else ub
        if at <= self.now:
            return last_used + (self.now_used - last_used) * (at - last_at) / max(self.now - last_at, 1)
        return self.now_used + self.ahead(at)

    def ahead(self, at):
        """Use from now to a later time: the recent rate, shaped like a year before when known."""
        rate = self.rate() or 0.0
        flat = rate * (at - self.now) / DAY
        year = 365 * DAY
        back_from, back_to = self.now - year, at - year
        window = back_from - RECENT * DAY
        if window < self.points[0][0] or back_to > self.points[-1][0]:
            return flat
        then_rate = (self.used_at(back_from) - self.used_at(window)) / RECENT
        if then_rate <= 0:
            return flat
        return (self.used_at(back_to) - self.used_at(back_from)) * rate / then_rate

    # ── money ──
    def cost(self, start, end):
        """€ for the home from one time to another: kWh at the day's price, the base fee per day."""
        total, day = 0.0, local(start).date()
        while midnight(day) < end:
            a, b = max(start, midnight(day)), min(end, midnight(day + datetime.timedelta(days=1)))
            price, base = tariff(self.provider, day)
            if price is None:
                return None
            total += (self.used_at(b) - self.used_at(a)) * price / 100
            total += (base or 0) / calendar.monthrange(day.year, day.month)[1] * (b - a) / DAY
            day += datetime.timedelta(days=1)
        return total

    def view(self):
        if not self.readings:
            return None
        last = self.readings[-1]
        out = {"readings": [], "last": {"at": last["at"], "kwh": last["kwh"]}, "now": None, "rate": None,
               "rest": None, "year": None, "months": []}
        for i, r in enumerate(self.readings):
            item = {"id": r.get("id"), "at": r["at"], "kwh": r["kwh"]}
            if number(r.get("old")) is not None:
                item["old"] = r["old"]
            if i:
                used = self.points[i][1] - self.points[i - 1][1]
                item["used"] = round(used, 1)
                item["per_day"] = round(used / max((r["at"] - self.readings[i - 1]["at"]) / DAY, 1 / 24), 2)
            out["readings"].append(item)
        out["readings"].reverse()
        out["now"] = round(last["kwh"] + self.now_used - self.points[-1][1], 1)
        if len(self.points) < 2:
            return out
        rate = self.rate()
        out["rate"] = None if rate is None else round(rate, 2)
        out["rest"] = None if self.rest is None else round(self.rest, 2)
        today = local(self.now).date()
        month_day = year_from(self.provider, self.readings)
        start = same_day(today.year, month_day)
        if start > today:
            start = same_day(today.year - 1, month_day)
        end = same_day(start.year + 1, month_day)
        a, b = midnight(start), midnight(end)
        kwh = self.used_at(b) - self.used_at(a)
        cost = self.cost(a, b)
        monthly = number(self.provider.get("monthly"))
        months_in = (today.year - start.year) * 12 + today.month - start.month + (1 if today.day >= start.day else 0)
        out["year"] = {"from": start.isoformat(), "to": end.isoformat(), "kwh": round(kwh, 1),
                       "so_far": round(self.now_used - self.used_at(a), 1),
                       "cost": None if cost is None else round(cost, 2),
                       "payments": None if monthly is None else round(monthly * 12, 2),
                       "paid": None if monthly is None else round(monthly * min(months_in, 12), 2),
                       "back": None if cost is None or monthly is None else round(cost - monthly * 12, 2)}
        first = month_start(start)
        for m in range(12):
            ma, mb = month_start(first, m), month_start(first, m + 1)
            ta, tb = midnight(max(ma, start)), midnight(min(mb, end))
            part = "past" if tb <= self.now else "future" if ta > self.now else "now"
            out["months"].append({"month": ma.strftime("%Y-%m"), "kwh": round(self.used_at(tb) - self.used_at(ta), 1), "part": part})
        return out

    def month(self):
        """This calendar month for the whole home: kWh so far, forecast, € so far and forecast (None without two readings)."""
        if len(self.points) < 2:
            return None
        today = local(self.now).date()
        a, b = midnight(today.replace(day=1)), midnight(month_start(today, 1))
        cost, forecast_cost = self.cost(a, self.now), self.cost(a, b)
        return {"kwh": self.now_used - self.used_at(a), "forecast": self.used_at(b) - self.used_at(a),
                "cost": cost, "forecast_cost": forecast_cost}


# ── changes ──
def add_reading(provider, kwh, at, old=None):
    """→ the readings after adding one (a reading on the same day is replaced). ValueError, or LookupError
    ("below", the reading before) when the number is lower than the one before and no `old` says why."""
    kwh = float(kwh)
    if not 0 <= kwh <= HIGH:
        raise ValueError(f"kwh is 0–{HIGH}")
    if old is not None:
        old = float(old)
        if not 0 <= old <= HIGH:
            raise ValueError(f"old is 0–{HIGH}")
    at = float(at)
    day = local(at).date()
    readings = [r for r in clean(provider.get("readings")) if local(r["at"]).date() != day]
    before = [r for r in readings if r["at"] < at]
    after = [r for r in readings if r["at"] > at]
    if before:
        if old is not None and old < before[-1]["kwh"]:
            raise ValueError("old is below the reading before")
        if old is None and kwh < before[-1]["kwh"]:
            raise LookupError(before[-1])
    if after and number(after[0].get("old")) is None and (old is None and kwh > after[0]["kwh"]):
        raise ValueError("above the reading after it")
    reading = {"id": "rd_" + secrets.token_hex(4), "at": round(at, 3), "kwh": round(kwh, 3)}
    if old is not None:
        reading["old"] = round(old, 3)
    return sorted(readings + [reading], key=lambda r: r["at"])


def reading_time(data, now=None):
    """`at` (epoch) or `day` (YYYY-MM-DD, noon; today: now)."""
    now = now or time.time()
    if number(data.get("at")) is not None:
        at = float(data["at"])
    elif data.get("day"):
        day = datetime.date.fromisoformat(str(data["day"]))
        at = now if day == local(now).date() else midnight(day) + DAY / 2
    else:
        at = now
    if at > now + 300:
        raise ValueError("a reading is not in the future")
    return at


def due(provider, now=None):
    """Whether to ask for a reading: the meter is in use and this month has none yet (from 9 o'clock)."""
    readings = clean(provider.get("readings"))
    if not readings:
        return False
    when = local(now or time.time())
    month = when.strftime("%Y-%m")
    return (when.hour >= REMIND_HOUR and provider.get("asked") != month
            and local(readings[-1]["at"]).strftime("%Y-%m") != month)
