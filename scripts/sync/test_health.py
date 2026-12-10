#!/usr/bin/env python3
"""The collection `health` (adapters.Health) against pcore in-process: two PCs
with their own breaks.json and phone daemon's watch-health.json, and a phone
that speaks pcore's API like the Health app. Run with the venv's python:

    ~/.local/share/pshell/sync-venv/bin/python scripts/sync/test_health.py

- each PC's days go out as `day:<host>:<date>`, the phone's stay as they are
- a headache logged on a PC goes out as `h:<at>`; one logged on the phone
  (strength, where, taken) lands in breaks.json of both PCs, an edit too,
  a deletion takes it out
- a headache the shell wrote over is put back, never deleted everywhere
- the watch's days and nights: the newer `at` wins, what comes in is handed
  to the phone daemon, an impossible night (an unfinished record) never goes
  anywhere, and nothing goes back and forth; workouts (`wo:<start>`) the same
- a quiet round leaves breaks.json alone
"""
import asyncio
import json
import os
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
sys.path.insert(0, os.path.join(HERE, "..", "..", "pcore", "server", "tests"))

import adapters  # noqa: E402
import engine as engine_mod  # noqa: E402
import hlc  # noqa: E402
from daemon import Remote  # noqa: E402

from common import Client, Core, run  # noqa: E402

NIGHT = {"date": "2026-12-07", "bed": 1796598780, "wake": 1796626980, "total": 468, "score": 79, "deep": 65, "light": 329,
         "rem": 74, "awake": 1, "stages": [["light", 0, 469]], "naps": [], "avgHr": 57, "breathing": 13.4, "at": 1796630000}
BOGUS = {"date": "2026-12-08", "bed": 1796685000, "wake": 1796685000 + 65536 * 60, "total": 65000, "score": 0, "deep": 0,
         "light": 0, "rem": 0, "awake": 0, "stages": [], "naps": [], "at": 1796700000}
RUN = {"start": 1796547600, "end": 1796550312, "date": "2026-12-06", "duration": 2712, "type": 1, "kind": "outdoor_running",
       "avgHr": 148, "maxHr": 176, "distance": 6012, "calories": 412, "hr": [[0, 120], [5, 131]], "at": 1796560000}
HEADACHE = {"at": 1794233252360, "ml": 1850, "screen": 23100, "sinceMove": 42, "hPa": 1017.7, "change3h": -2.2}


class Pc:
    def __init__(self, name, base, token, root):
        self.state = os.path.join(root, "state")
        os.makedirs(os.path.join(self.state, "phone"), exist_ok=True)
        self.handed = []
        self.workouts = []
        self.remote = Remote([base], token, timeout=10)
        self.store = engine_mod.Store(os.path.join(root, "sync.db"))
        self.adapter = adapters.Health(self.state, self.store, name=name, add=self.add)
        self.engine = engine_mod.Engine(self.store, self.adapter, self.remote, hlc.Clock(name))

    def add(self, days, nights, workouts=None):
        # what the phone daemon does with `health add`: takes them in
        self.handed.append((days, nights))
        self.workouts += workouts or []
        watch = self.file("phone/watch-health.json")
        for workout in workouts or []:
            watch.setdefault("workouts", {})[str(workout["start"])] = workout
        for day in days:
            watch.setdefault("days", {})[day["date"]] = dict(watch.get("days", {}).get(day["date"], {}), **day)
        for night in nights:
            watch.setdefault("nights", {})[night["date"]] = night
        self.put("phone/watch-health.json", watch)
        return True

    async def round(self):
        return await asyncio.to_thread(self.engine.round)

    def file(self, name):
        with open(os.path.join(self.state, name), encoding="utf-8") as handle:
            return json.load(handle)

    def put(self, name, data):
        with open(os.path.join(self.state, name), "w", encoding="utf-8") as handle:
            json.dump(data, handle)

    def headaches(self):
        # an entry of the shell before ids has none: its id is h:<at>
        return [dict(h, id=h.get("id") or f"h:{h['at']}") for day in self.file("breaks.json")["days"].values() for h in day.get("headaches", [])]


class Phone:
    def __init__(self, base, token):
        self.remote = Remote([base], token, timeout=10)
        self.clock = hlc.Clock("phone-1")

    def put(self, rid, fields):
        stamp = self.clock.now()
        return self.remote.call("POST", "/api/sync/health", {"records": [{"id": rid, "fields": fields, "clocks": {k: stamp for k in fields}}]})

    def all(self):
        found, since = {}, 0
        while True:
            page = self.remote.call("GET", f"/api/sync/health?since={since}")
            for item in page["records"]:
                found[item["id"]] = item["fields"]
                for stamp in item["clocks"].values():
                    self.clock.observe(stamp)
            since = page["cursor"]
            if not page["more"]:
                return {rid: f for rid, f in found.items() if not f.get("_deleted")}


async def device(admin, name, kind="pc"):
    status, made = await admin.post("/api/devices", {"name": name, "kind": kind, "scopes": {"nas": ["files"]}})
    assert status == 200, made
    return made["token"]


async def flow():
    core = await Core().start()
    core.add_user("lu", "lu password 1", "admin")
    admin = Client(core.base)
    tmp = tempfile.mkdtemp(prefix="pshell-health-test-")
    try:
        await admin.login("lu", "lu password 1")
        pc = Pc("cogi", core.base, await device(admin, "cogi"), os.path.join(tmp, "cogi"))
        lap = Pc("iseeu", core.base, await device(admin, "iseeu"), os.path.join(tmp, "iseeu"))
        phone = Phone(core.base, await device(admin, "phone", "phone"))

        # ── a PC's days and headaches go out ──
        pc.put("breaks.json", {"enabled": True, "bottleSize": 750, "days": {
            "2026-11-09": {"ml": 1850, "glasses": 0, "screen": 29700, "breaks": 9, "headaches": [dict(HEADACHE)], "pressure": {"mean": 1019.3, "swing": 8}},
            "2026-11-10": {"ml": 900, "glasses": 2, "screen": 1000, "breaks": 3, "headaches": []}}})
        pc.put("phone/watch-health.json", {"nights": {"2026-12-07": NIGHT, "2026-12-08": BOGUS}, "days": {
            "2026-12-07": {"date": "2026-12-07", "steps": 1884, "at": 1796653635}},
            "workouts": {"1796547600": RUN, "1796600000": dict(RUN, start=1796600000, end=1796600000 - 5)}})
        lap.put("breaks.json", {"days": {"2026-11-10": {"ml": 250, "glasses": 1, "screen": 50, "breaks": 1, "headaches": []}}})
        lap.put("phone/watch-health.json", {"nights": {}, "days": {}})
        await pc.round()
        records = await asyncio.to_thread(phone.all)
        assert records["day:cogi:2026-11-09"] == {"device": "cogi", "kind": "pc", "date": "2026-11-09", "ml": 1850, "glasses": 0,
                                                 "screen": 29700, "breaks": 9, "pressure": {"mean": 1019.3, "swing": 8}}, records
        h = records["h:1794233252360"]
        assert h["date"] == "2026-11-09" and h["device"] == "cogi" and h["strength"] == 0 and h["where"] == [] and h["ml"] == 1850, h
        assert records["wn:2026-12-07"]["total"] == 468 and records["wd:2026-12-07"]["steps"] == 1884
        assert "wn:2026-12-08" not in records, "an impossible night went out"
        assert records["wo:1796547600"]["calories"] == 412 and records["wo:1796547600"]["hr"] == [[0, 120], [5, 131]]
        assert "wo:1796600000" not in records, "an impossible workout went out"

        # ── the other PC gets the headache and the watch's history ──
        await lap.round()
        assert [x["id"] for x in lap.headaches()] == ["h:1794233252360"], lap.headaches()
        assert lap.file("phone/watch-health.json")["nights"]["2026-12-07"]["total"] == 468
        assert lap.file("phone/watch-health.json")["workouts"]["1796547600"]["distance"] == 6012
        assert lap.file("breaks.json")["days"]["2026-11-10"]["ml"] == 250

        # ── the phone's own day and a headache from the phone ──
        await asyncio.to_thread(phone.put, "day:phone-1:2026-11-10", {"device": "phone-1", "kind": "phone", "date": "2026-11-10", "ml": 500, "glasses": 2})
        new = {"id": "h:1794300000000", "at": 1794300000000, "date": "2026-11-10", "device": "phone-1", "strength": 4,
               "where": ["Temples"], "taken": ["Ibuprofen 400"], "ml": 750, "screen": 0, "sinceMove": 0, "hPa": None, "change3h": None}
        await asyncio.to_thread(phone.put, "h:1794300000000", new)
        await pc.round()
        await lap.round()
        for dev in (pc, lap):
            got = {x["id"]: x for x in dev.headaches()}
            assert got["h:1794300000000"]["strength"] == 4 and got["h:1794300000000"]["taken"] == ["Ibuprofen 400"], got
        assert pc.file("breaks.json")["bottleSize"] == 750
        records = await asyncio.to_thread(phone.all)
        assert records["day:phone-1:2026-11-10"]["ml"] == 500 and records["day:iseeu:2026-11-10"]["ml"] == 250

        # ── an edit on the phone, then a deletion ──
        await asyncio.to_thread(phone.put, "h:1794233252360", {"strength": 2, "where": ["Forehead"]})
        await pc.round()
        got = {x["id"]: x for x in pc.headaches()}["h:1794233252360"]
        assert got["strength"] == 2 and got["where"] == ["Forehead"] and got["sinceMove"] == 42, got
        await asyncio.to_thread(phone.put, "h:1794300000000", {"_deleted": True})
        await pc.round()
        assert [x["id"] for x in pc.headaches()] == ["h:1794233252360"], pc.headaches()

        # ── the shell wrote over a headache: it comes back, nothing is deleted ──
        data = pc.file("breaks.json")
        data["days"]["2026-11-09"]["headaches"] = []
        pc.put("breaks.json", data)
        await pc.round()
        assert [x["id"] for x in pc.headaches()] == ["h:1794233252360"]
        assert "h:1794233252360" in await asyncio.to_thread(phone.all)

        # ── the watch: a newer night from the phone wins and is handed over; an older one does not ──
        newer = dict(NIGHT, score=80, at=NIGHT["at"] + 100)
        await asyncio.to_thread(phone.put, "wn:2026-12-07", newer)
        await asyncio.to_thread(phone.put, "wn:2026-12-08", BOGUS)
        pc.handed.clear()
        await pc.round()
        assert pc.file("phone/watch-health.json")["nights"]["2026-12-07"]["score"] == 80
        assert all(n["date"] != "2026-12-08" for _, nights in pc.handed for n in nights), pc.handed
        assert pc.file("phone/watch-health.json")["nights"]["2026-12-08"] == BOGUS   # the daemon's own, left alone
        pc.handed.clear()
        await pc.round()
        await pc.round()
        assert pc.handed == [], pc.handed
        assert (await asyncio.to_thread(phone.all))["wn:2026-12-07"]["score"] == 80

        # ── a workout the phone fetched later (with its track): newer, handed over once ──
        await asyncio.to_thread(phone.put, "wo:1796547600", dict(RUN, calories=420, at=RUN["at"] + 50))
        pc.workouts.clear()
        await pc.round()
        assert [w["calories"] for w in pc.workouts] == [420], pc.workouts
        assert pc.file("phone/watch-health.json")["workouts"]["1796547600"]["calories"] == 420
        pc.workouts.clear()
        await pc.round()
        assert pc.workouts == []

        # ── a quiet round leaves the file alone ──
        path = os.path.join(lap.state, "breaks.json")
        await lap.round()
        before = os.stat(path).st_mtime_ns
        await lap.round()
        await lap.round()
        assert os.stat(path).st_mtime_ns == before
    finally:
        await admin.close()
        await core.stop()


if __name__ == "__main__":
    run(flow)
