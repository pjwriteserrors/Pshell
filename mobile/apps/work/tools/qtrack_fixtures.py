#!/usr/bin/env python3
"""Test vectors for the Work app's port of qtrack-local (Tracker.kt): random
days of sessions run through qtrack-local's own code, written to
src/test/resources/qtrack_parity.json. Run again after changing qtrack's
rounding or day logic:

    TZ=Europe/Berlin python3 mobile/apps/work/tools/qtrack_fixtures.py

Never touches the real tracker.db (a temp one each) or Teamwork (faked).
"""
import importlib.machinery
import importlib.util
import json
import os
import random
import sys
import tempfile
import time
from pathlib import Path

os.environ.setdefault("TZ", "Europe/Berlin")
time.tzset()

HERE = Path(__file__).resolve().parent
SHELL = HERE.parents[3]
sys.path.insert(0, str(SHELL / "scripts" / "sync"))
loader = importlib.machinery.SourceFileLoader("qtrack_local", str(SHELL / "scripts" / "qtrack" / "qtrack-local"))
spec = importlib.util.spec_from_loader("qtrack_local", loader)
q = importlib.util.module_from_spec(spec)
sys.modules["qtrack_local"] = q
loader.exec_module(q)
import qtrack_sync  # noqa: E402

TEAMWORK = q.TeamworkClient

OUT = HERE.parent / "src" / "test" / "resources" / "qtrack_parity.json"
rng = random.Random(4812)


def rounding():
    cases = []
    for _ in range(300):
        seconds = rng.choice([0, 1, 59, 60, 449, 450, 451, 899, 900, 901, 1349, 1350, 1351]) if rng.random() < .3 else rng.randint(0, 5 * 3600)
        balance = rng.randint(-900, 900)
        start = 1765270800 + rng.randint(-4000, 4000)
        end = start + rng.randint(0, 9000)
        minutes = rng.choice([0, 15, 30, 45, 60, 75, 90, 120])
        floor = None if rng.random() < .5 else start + rng.randint(-1200, 1200)
        segs = [{"started_ts": start + i * 2000, "duration_seconds": rng.randint(0, 3000), "is_running": rng.random() < .15}
                for i in range(rng.randint(1, 4))]
        total = rng.choice([0, 15, 30, 45, 60, 90, 105, 180])
        cases.append({
            "seconds": seconds, "balance": balance,
            "candidates": q.tracking_minute_candidates(seconds),
            "balanced": q.balanced_tracking_minutes(seconds, balance),
            "window": {"start": start, "end": end, "minutes": minutes, "floor": floor,
                       "result": list(q.rounded_tracking_window(start, end, minutes, min_started_ts=floor))},
            "allocate": {"segments": segs, "total": total, "result": q.allocate_segment_tracking_minutes(segs, total)},
            "round": [q.round_timestamp_to_tracking_step(start + 0.5 * (end - start)), q.floor_timestamp_to_tracking_step(end),
                      q.ceil_timestamp_to_tracking_step(end)],
        })
    return cases


PROJECTS = [("Shop relaunch / Checkout: address validation", 4812, 261),
            ("Shop relaunch / Product import", 4806, 261),
            ("Internal / Daily stand-up", 4790, 99),
            ("Review shipping plugin", None, None)]
DESCRIPTIONS = ["Bugfix for the postcode check", "Daily", "price rounding", "Review", "mails"]


def scenario(index):
    tmp = tempfile.mkdtemp(prefix="qtrack-fixture-")
    store = q.TrackerStore(Path(tmp) / "tracker.db")
    conn = store.connection
    day = "2026-12-%02d" % (2 + index % 20)
    start_of_day = q.day_bounds(day)[0]
    now = start_of_day + rng.choice([14 * 3600 + rng.randint(0, 3600), 30 * 3600])  # during the day, or after it
    cursor = start_of_day + rng.choice([-2 * 3600, 6 * 3600, 8 * 3600])               # sometimes from the day before
    running_left = rng.random() < .4
    count = rng.randint(1, 7)
    for n in range(count):
        project, task, tproj = rng.choice(PROJECTS)
        description = rng.choice(DESCRIPTIONS)
        created = cursor
        segs = []
        for _ in range(rng.randint(1, 3)):
            s = cursor + rng.randint(0, 900)
            e = s + rng.randint(60, 7200)
            segs.append([s, e])
            cursor = e + rng.randint(0, 1800)
        state = "stopped"
        last = n == count - 1
        if last and running_left and segs[-1][0] < now:
            if rng.random() < .7:
                state = "active"
                segs[-1][1] = None
            else:
                state = "paused"
        paused = segs[-1][1] if state == "paused" else None
        stopped = segs[-1][1] if state == "stopped" else None
        bill = 1 if rng.random() < .5 else 0
        sid = conn.execute(
            "INSERT INTO sessions (project, description, teamwork_task_id, teamwork_project_id, teamwork_task_name,"
            " teamwork_project_name, teamwork_task_url, teamwork_billable, state, created_ts, started_ts, paused_ts,"
            " stopped_ts, updated_ts) VALUES (?, ?, ?, ?, ?, ?, '', ?, ?, ?, ?, ?, ?, ?)",
            (project, description, task, tproj, project.split(" / ")[-1] if task else "", project.split(" / ")[0] if task else "",
             bill, state, created, segs[0][0], paused, stopped, segs[-1][1] or segs[-1][0])).lastrowid
        conn.executemany("INSERT INTO segments (session_id, started_ts, ended_ts) VALUES (?, ?, ?)", [(sid, s, e) for s, e in segs])
    conn.commit()
    qtrack_sync.ensure_uids(conn)
    conn.commit()
    payload = store.day_entries(day, now)
    # checks, shifts and some bookings on the day's entries
    for entry in payload["entries"]:
        if rng.random() < .6:
            conn.execute("INSERT OR REPLACE INTO day_entry_checks VALUES (?, ?, ?, ?)",
                         (day, entry["project"], entry["description"], rng.choice([entry["last_ended_ts"], entry["last_ended_ts"] - 600, now])))
        if rng.random() < .3:
            conn.execute("INSERT OR REPLACE INTO day_entry_time_offsets VALUES (?, ?, ?, ?, ?, ?, ?)",
                         (day, entry["project"], entry["description"], rng.choice([0, 15]), rng.choice([0, -15, 15, 30]),
                          rng.choice([0, -15, 15]), now))
        if entry.get("teamwork_task_id") and rng.random() < .4 and entry["rounded_range_timestamps"]:
            r = entry["rounded_range_timestamps"][0]
            shift = rng.choice([0, 0, 900])
            conn.execute("INSERT OR REPLACE INTO teamwork_time_syncs VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                         (day, entry["project"], entry["description"], entry["teamwork_task_id"], r["started_ts"] + shift,
                          r["ended_ts"] + shift, 500 + rng.randint(0, 99), now))
    conn.commit()
    records = qtrack_sync.snapshot(conn)
    payload = store.day_entries(day, now)
    ready = store.sync_ready_entries(payload, now)
    days = store.tracked_days(now)

    made = []

    class Fake:
        def __init__(self):
            pass

        def create_time_entry(self, **kw):
            made.append({"kind": "create", **kw})
            return {"timelog": {"id": 7000 + len(made)}}

        def update_time_entry(self, **kw):
            made.append({"kind": "update", **kw})
            return {"timelog": {"id": kw["timelog_id"]}}

    q.TeamworkClient = Fake
    try:
        sent = store.sync_checked_teamwork_entries_here(day, now)
        error = ""
    except q.TrackerError as failure:
        sent, error = None, str(failure)
    after = {name: value for name, value in qtrack_sync.snapshot(conn).get(f"d:{day}", {}).items() if name.startswith("t_")}
    store.close()

    keep = ("project", "description", "entry_number", "duration_seconds", "tracking_minutes", "rounded_range_timestamps",
            "checked", "teamwork_synced", "teamwork_sync_pending", "is_running", "teamwork_billable", "teamwork_task_id",
            "teamwork_synced_ranges", "first_started_ts", "last_ended_ts", "stale_checked")
    return {
        "day": day, "now": now, "records": records,
        "entries": [{k: e.get(k) for k in keep} for e in payload["entries"]],
        "total_seconds": payload["total_seconds"],
        "ready": [{"project": e["project"], "description": e["description"], "ranges": e.get("rounded_range_timestamps") or []} for e in ready],
        "made": [{"kind": m["kind"], "task_id": m["task_id"], "project_id": m["project_id"], "description": m["description"],
                  "started_ts": m["started_ts"], "minutes": m["minutes"], "billable": m["billable"], "timelog_id": m.get("timelog_id"),
                  "payload": TEAMWORK.timelog_payload(None, project_id=m["project_id"], task_id=m["task_id"],
                                                                      description=m["description"], started_ts=m["started_ts"],
                                                                      minutes=m["minutes"], billable=m["billable"])}
                 for m in made],
        "error": error,
        "booked_after": after,
        "days": [d for d in days["days"] if d["day"] == day],
    }


def main():
    data = {
        "offset_seconds": int(q.datetime.now().astimezone().utcoffset().total_seconds()),
        "rounding": rounding(),
        "scenarios": [scenario(i) for i in range(60)],
        "fields": [{"p": p, "d": d, "task": t, "rs": rs, "re": re_,
                    "check": qtrack_sync.check_field(p, d), "offset": qtrack_sync.offset_field(p, d),
                    "sync": qtrack_sync.sync_field(p, d, t, rs, re_)}
                   for p, d, t, rs, re_ in [("Shop / Ticket", "Import  x", 11, 100, 1000), ("Ä ö ü", "ß", 1, 0, 900)]],
    }
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps(data, ensure_ascii=False, indent=0))
    print(f"{OUT}: {len(data['scenarios'])} scenarios, {len(data['rounding'])} rounding cases")


if __name__ == "__main__":
    main()
