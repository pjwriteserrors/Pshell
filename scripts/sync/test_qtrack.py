#!/usr/bin/env python3
"""The collection `qtrack` (qtrack_sync.py, adapters.Qtrack) and
`screentime` against pcore in-process: two PCs with their own tracker.db
(made by qtrack-local's TrackerStore, never its CLI) and a phone that
speaks pcore's API like the Work app. Run with the venv's python:

    ~/.local/share/pshell/sync-venv/bin/python scripts/sync/test_qtrack.py

- legacy sessions get the same uid on both PCs (merged history): no doubles
- a timer started on the phone runs on the PC; stopped on the PC, stopped
  on the phone's record
- two timers started apart: the one started last runs, the other ends there
- checks, shifts and bookings as day fields both ways; a row gone is null
- a session deleted on one PC goes on the other; a change made here since
  the last read is not written over
- the send lock: a second sender is refused; the next one gets the first
  one's bookings and books nothing twice (Teamwork faked)
- the phone's focus session becomes focus.json
- screen time: this PC's days go out, the phone's stay
"""
import asyncio
import importlib.machinery
import importlib.util
import json
import os
import sqlite3
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
sys.path.insert(0, os.path.join(HERE, "..", "..", "pcore", "server", "tests"))

import adapters  # noqa: E402
import engine as engine_mod  # noqa: E402
import hlc  # noqa: E402
import qtrack_sync  # noqa: E402
from daemon import Remote  # noqa: E402

from common import Client, Core, run  # noqa: E402

loader = importlib.machinery.SourceFileLoader("qtrack_local", os.path.join(HERE, "..", "qtrack", "qtrack-local"))
spec = importlib.util.spec_from_loader("qtrack_local", loader)
qtrack = importlib.util.module_from_spec(spec)
sys.modules["qtrack_local"] = qtrack
loader.exec_module(qtrack)

DAY = "2026-12-07"
T0 = qtrack.day_bounds(DAY)[0] + 9 * 3600      # 09:00 local


class Pc:
    def __init__(self, name, base, token, root):
        self.name = name
        self.folder = os.path.join(root, "qtrack")
        self.state = os.path.join(root, "state")
        os.makedirs(self.folder, exist_ok=True)
        os.makedirs(self.state, exist_ok=True)
        self.db = os.path.join(self.folder, "tracker.db")
        qtrack.TrackerStore(qtrack.Path(self.db)).close()
        self.remote = Remote([base], token, timeout=10)
        self.store = engine_mod.Store(os.path.join(root, "sync.db"))
        self.adapter = adapters.Qtrack(self.folder, self.store, self.state)
        self.engine = engine_mod.Engine(self.store, self.adapter, self.remote, hlc.Clock(name))

    def tracker(self):
        return qtrack.TrackerStore(qtrack.Path(self.db))

    def do(self, method, *args, **kwargs):
        store = self.tracker()
        try:
            return getattr(store, method)(*args, **kwargs)
        finally:
            store.close()

    async def round(self):
        return await asyncio.to_thread(self.engine.round)

    def sql(self, query, *args):
        conn = sqlite3.connect(self.db)
        conn.row_factory = sqlite3.Row
        try:
            return conn.execute(query, args).fetchall()
        finally:
            conn.close()


class Phone:
    """The Work app as far as pcore sees it: records with its own clock."""

    def __init__(self, base, token):
        self.remote = Remote([base], token, timeout=10)
        self.clock = hlc.Clock("phone")

    def put(self, rid, fields):
        stamp = self.clock.now()
        return self.remote.call("POST", "/api/sync/qtrack", {"records": [{"id": rid, "fields": fields, "clocks": {k: stamp for k in fields}}]})

    def all(self, col="qtrack"):
        found, since = {}, 0
        while True:
            page = self.remote.call("GET", f"/api/sync/{col}?since={since}")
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


def session(project, description, created, segs, state="stopped", task=None):
    run_ = {"state": state, "started": segs[0][0], "paused": segs[-1][1] if state == "paused" else None,
            "stopped": segs[-1][1] if state == "stopped" else None, "segs": [list(s) for s in segs]}
    return {"p": project, "d": description, "task": task, "tproj": 77 if task else None, "tname": "Ticket" if task else "",
            "tpname": "Shop" if task else "", "turl": "", "bill": False, "created": created, "updated": created, "run": run_}


class FakeTeamwork:
    made = []

    def __init__(self):
        pass

    def create_time_entry(self, **kw):
        FakeTeamwork.made.append(("create", kw["task_id"], kw["started_ts"], kw["minutes"]))
        return {"timelog": {"id": 900 + len(FakeTeamwork.made)}}

    def update_time_entry(self, **kw):
        FakeTeamwork.made.append(("update", kw["timelog_id"], kw["started_ts"], kw["minutes"]))
        return {"timelog": {"id": kw["timelog_id"]}}


async def flow():
    core = await Core().start()
    core.add_user("lu", "lu password 1", "admin")
    admin = Client(core.base)
    tmp = tempfile.mkdtemp(prefix="pshell-qtrack-test-")
    try:
        await admin.login("lu", "lu password 1")
        pc = Pc("pc", core.base, await device(admin, "pc"), os.path.join(tmp, "pc"))
        lap = Pc("laptop", core.base, await device(admin, "laptop"), os.path.join(tmp, "laptop"))
        phone = Phone(core.base, await device(admin, "phone", "phone"))

        # ── the same history on both PCs (merge.py): one record each ──
        for dev in (pc, lap):
            dev.do("start", "Shop / Ticket", "Import", T0, teamwork_task_id=11, teamwork_project_id=77,
                   teamwork_task_name="Ticket", teamwork_project_name="Shop")
            dev.do("stop", T0 + 3600)
        await pc.round()
        await lap.round()
        records = await asyncio.to_thread(phone.all)
        sessions = {rid: f for rid, f in records.items() if rid.startswith("s:")}
        assert list(sessions) == [f"s:l{T0}"], sessions
        assert sessions[f"s:l{T0}"]["run"]["segs"] == [[T0, T0 + 3600]] and sessions[f"s:l{T0}"]["task"] == 11
        assert (await pc.round())["sent"] is False and (await lap.round())["sent"] is False

        # ── a timer started on the phone runs on the PC ──
        start = T0 + 4000
        await asyncio.to_thread(phone.put, "s:phone1", session("Shop / Ticket", "Checkout", start, [(start, None)], "active", 11))
        await pc.round()
        status = pc.do("status_payload", start + 60)
        assert status["tracking"] and status["session"]["description"] == "Checkout", status
        assert pc.sql("SELECT uid FROM sessions WHERE state='active'")[0]["uid"] == "phone1"
        # … and stops on the PC
        pc.do("stop", start + 1800)
        await pc.round()
        rec = (await asyncio.to_thread(phone.all))["s:phone1"]
        assert rec["run"]["state"] == "stopped" and rec["run"]["segs"] == [[start, start + 1800]], rec
        await lap.round()
        assert lap.sql("SELECT state FROM sessions WHERE uid='phone1'")[0]["state"] == "stopped"

        # ── started apart on the laptop and the phone: the later one runs ──
        a = T0 + 7200
        lap.do("start", "Internal", "Mails", a)
        uid = lap.sql("SELECT uid FROM sessions WHERE state='active'")[0]["uid"]
        assert len(uid) == 16 and not uid.startswith("l"), uid          # qtrack-local gives new sessions a uid of their own
        b = a + 600
        await asyncio.to_thread(phone.put, "s:phone2", session("Internal", "Call", b, [(b, None)], "active"))
        await lap.round()
        running = lap.sql("SELECT uid, state FROM sessions WHERE state IN ('active','paused')")
        assert [r["uid"] for r in running] == ["phone2"], [dict(r) for r in running]
        mails = lap.sql("SELECT s.state, s.stopped_ts, g.ended_ts FROM sessions s JOIN segments g ON g.session_id=s.id WHERE s.description='Mails'")[0]
        assert mails["state"] == "stopped" and mails["stopped_ts"] == b and mails["ended_ts"] == b, dict(mails)
        await lap.round()
        await pc.round()
        assert [r["uid"] for r in pc.sql("SELECT uid FROM sessions WHERE state='active'")] == ["phone2"]
        pc.do("stop", b + 900)
        await pc.round()
        await lap.round()

        # ── checks and shifts as day fields ──
        pc.do("set_day_entry_checked", DAY, T0 + 20000, checked=True, project="Shop / Ticket", description="Import")
        pc.do("shift_day_entry_time", DAY, T0 + 20000, minutes=15, edge="end", project="Shop / Ticket", description="Import")
        await pc.round()
        day = (await asyncio.to_thread(phone.all))[f"d:{DAY}"]
        check = qtrack_sync.check_field("Shop / Ticket", "Import")
        shift = qtrack_sync.offset_field("Shop / Ticket", "Import")
        assert day[check]["at"] == T0 + 20000 and day[shift]["e"] == 15 and day[shift]["s"] == 0, day
        await lap.round()
        assert lap.sql("SELECT checked_ts FROM day_entry_checks WHERE day=?", DAY)[0][0] == T0 + 20000
        # the phone takes the check back: the row goes
        await asyncio.to_thread(phone.put, f"d:{DAY}", {check: None})
        await lap.round()
        assert lap.sql("SELECT * FROM day_entry_checks WHERE day=?", DAY) == []
        await pc.round()
        assert pc.sql("SELECT * FROM day_entry_checks WHERE day=?", DAY) == []
        assert (await pc.round())["sent"] is False

        # ── a change made here since the last read wins over pcore's ──
        pc.do("edit_day_entry_description", DAY, T0 + 30000, new_description="Mails and calls", project="Internal", description="Mails")
        await asyncio.to_thread(phone.put, f"s:{lap.sql('SELECT uid FROM sessions WHERE description=?', 'Mails')[0][0]}",
                                {"d": "From the phone"})
        await pc.round()
        assert pc.sql("SELECT COUNT(*) FROM sessions WHERE description='Mails and calls'")[0][0] == 1
        await lap.round()
        assert lap.sql("SELECT COUNT(*) FROM sessions WHERE description='Mails and calls'")[0][0] == 1

        # ── a deleted entry goes everywhere ──
        lap.do("delete_day_entry", DAY, T0 + 30000, project="Internal", description="Call")
        await lap.round()
        await pc.round()
        assert pc.sql("SELECT COUNT(*) FROM sessions WHERE description='Call'")[0][0] == 0
        assert "s:phone2" not in await asyncio.to_thread(phone.all)

        # ── booking a day: one sender at a time, the next knows what was booked ──
        qtrack.TeamworkClient = FakeTeamwork
        pc.do("set_day_entry_checked", DAY, T0 + 40000, checked=True, project="Shop / Ticket", description="Checkout")
        lock_pc = qtrack_sync.SendLock(pc.remote, "pc", DAY, sleep=lambda s: None)
        lock_lap = qtrack_sync.SendLock(lap.remote, "laptop", DAY, sleep=lambda s: None)
        fields = await asyncio.to_thread(lock_pc.acquire)
        try:
            await asyncio.to_thread(lock_lap.acquire)
            raise AssertionError("two senders")
        except qtrack_sync.Busy as busy:
            assert str(busy) == "pc"
        tracker = pc.tracker()
        try:
            qtrack_sync.take_sync_fields(tracker.connection, DAY, fields)
            sent = tracker.sync_checked_teamwork_entries_here(DAY, T0 + 40000)
            assert sent["created_count"] == 1 and FakeTeamwork.made[-1][:2] == ("create", 11), (sent, FakeTeamwork.made)
            await asyncio.to_thread(lock_pc.release, qtrack_sync.sync_fields_of(tracker.connection, DAY))
        finally:
            tracker.close()
        # the laptop, before its sync round ran: the lock brings the booking along
        await asyncio.to_thread(lap.do, "set_day_entry_checked", DAY, T0 + 40000, checked=True, project="Shop / Ticket", description="Checkout")
        fields = await asyncio.to_thread(lock_lap.acquire)
        tracker = lap.tracker()
        try:
            qtrack_sync.take_sync_fields(tracker.connection, DAY, fields)
            tracker.connection.commit()
            made = len(FakeTeamwork.made)
            again = tracker.sync_checked_teamwork_entries_here(DAY, T0 + 40000)
            assert again["created_count"] == 0 and again["updated_count"] == 0 and len(FakeTeamwork.made) == made, again
            await asyncio.to_thread(lock_lap.release, qtrack_sync.sync_fields_of(tracker.connection, DAY))
        finally:
            tracker.close()
        day = (await asyncio.to_thread(phone.all))[f"d:{DAY}"]
        booked = [v for k, v in day.items() if k.startswith("t_") and v]
        assert len(booked) == 1 and booked[0]["task"] == 11 and booked[0]["log"] == 901 and day.get("lock") is None, day
        await pc.round()
        await lap.round()
        assert len(pc.sql("SELECT * FROM teamwork_time_syncs")) == len(lap.sql("SELECT * FROM teamwork_time_syncs")) == 1

        # ── qtrack-local's own send: refused while another device holds the day, then booked once ──
        other = qtrack_sync.SendLock(phone.remote, "Pixel", DAY, sleep=lambda s: None)
        await asyncio.to_thread(other.acquire)
        real = qtrack_sync.shared_lock
        qtrack_sync.shared_lock = lambda day: qtrack_sync.SendLock(pc.remote, "pc", day, sleep=lambda s: None)
        try:
            pc.do("set_day_entry_checked", DAY, T0 + 50000, checked=True, project="Internal", description="Mails and calls")
            try:
                await asyncio.to_thread(pc.do, "sync_checked_teamwork_entries", DAY, T0 + 50000)
                raise AssertionError("sent while the phone held the day")
            except qtrack.TrackerError as error:
                assert "Pixel is sending" in str(error), error
            await asyncio.to_thread(other.release, {})
            made = len(FakeTeamwork.made)
            result = await asyncio.to_thread(pc.do, "sync_checked_teamwork_entries", DAY, T0 + 50000)
            assert result["created_count"] == 0 and len(FakeTeamwork.made) == made, result     # no ticket: nothing to book …
        except qtrack.TrackerError as error:
            assert "no Teamwork task/project mapping" in str(error), error                  # … and it says so
        finally:
            qtrack_sync.shared_lock = real
        assert (await asyncio.to_thread(phone.all))[f"d:{DAY}"].get("lock") is None, "the lock stays after sending"

        # ── the phone's focus session → focus.json ──
        now_ms = int(qtrack.time.time() * 1000)
        await asyncio.to_thread(phone.put, "f:abc", {"start": now_ms, "minutes": 25, "end": None, "uid": "phone1",
                                                     "p": "Shop / Ticket", "d": "Checkout", "dnd": True, "by": "phone"})
        await pc.round()
        with open(os.path.join(pc.state, "focus.json")) as handle:
            focus = json.load(handle)
        assert focus["until"] == now_ms + 25 * 60000 and focus["dnd"] is True, focus
        await asyncio.to_thread(phone.put, "f:abc", {"end": now_ms + 1000})
        await pc.round()
        with open(os.path.join(pc.state, "focus.json")) as handle:
            assert json.load(handle) == {}
        assert "f:abc" in await asyncio.to_thread(phone.all), "the PC must not delete the phone's records"

        # ── nothing moves when nothing changed ──
        for dev in (pc, lap):
            assert (await dev.round())["sent"] is False, dev.name

        # ── screen time: the PC's days out, the phone's left alone ──
        with open(os.path.join(pc.state, "screentime.json"), "w") as handle:
            json.dump({"days": {"2026-12-08": {"total": 3725}, "2026-12-09": {"total": 120}}}, handle)
        st = adapters.ScreenTime(pc.state, pc.store, name="pc")
        st_engine = engine_mod.Engine(pc.store, st, pc.remote, hlc.Clock("pc"))
        await asyncio.to_thread(st_engine.round)
        stamp = phone.clock.now()
        await asyncio.to_thread(phone.remote.call, "POST", "/api/sync/screentime", {"records": [
            {"id": "st:phone:2026-12-09", "fields": {"device": "phone", "kind": "phone", "day": "2026-12-09", "seconds": 600},
             "clocks": {k: stamp for k in ("device", "kind", "day", "seconds")}}]})
        await asyncio.to_thread(st_engine.round)
        times = await asyncio.to_thread(phone.all, "screentime")
        assert times["st:pc:2026-12-08"]["seconds"] == 3600 and times["st:pc:2026-12-09"]["seconds"] == 0, times
        assert times["st:phone:2026-12-09"]["seconds"] == 600, times
    finally:
        await admin.close()
        await core.stop()


if __name__ == "__main__":
    run(flow)
