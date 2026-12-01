#!/usr/bin/env python3
"""Merges the time tracking of another machine into this one.

    merge.py <user@host | tracker.db> [--dry-run]

Takes over what was tracked there and is missing here: sessions with their
segments, checked entries, shifted times and what was booked in Teamwork
(so nothing is booked twice). A session that exists on both sides keeps the
version changed last. Running it again only adds what is new since.

A timer still running there is taken over as running when none runs here,
otherwise stopped now. This database is copied to
tracker.db.pre-merge-<date> first.
"""

from __future__ import annotations

import argparse
import os
import sqlite3
import subprocess
import sys
import tempfile
import time
from datetime import datetime
from pathlib import Path

REMOTE_DUMP = r"""
import os, sqlite3, sys, tempfile
base = os.environ.get("QTRACK_STATE_DIR") or os.path.join(
    os.environ.get("XDG_STATE_HOME") or os.path.expanduser("~/.local/state"), "qtrack")
src = os.path.join(base, "tracker.db")
if not os.path.exists(src):
    sys.stderr.write("no time tracking there: " + src + "\n")
    sys.exit(3)
fd, tmp = tempfile.mkstemp(suffix=".db")
os.close(fd)
try:
    s = sqlite3.connect(src, timeout=10)
    d = sqlite3.connect(tmp)
    s.backup(d)
    d.close(); s.close()
    with open(tmp, "rb") as f:
        sys.stdout.buffer.write(f.read())
finally:
    os.unlink(tmp)
"""

SESSION_FIELDS = (
    "project", "description", "teamwork_task_id", "teamwork_project_id",
    "teamwork_task_name", "teamwork_project_name", "teamwork_task_url",
    "teamwork_billable", "state", "created_ts", "started_ts", "paused_ts",
    "stopped_ts", "updated_ts",
)


def local_db() -> Path:
    base = os.environ.get("QTRACK_STATE_DIR") or os.path.join(
        os.environ.get("XDG_STATE_HOME") or os.path.expanduser("~/.local/state"), "qtrack")
    return Path(base) / "tracker.db"


def fetch(source: str, workdir: Path) -> Path:
    if Path(source).is_file():
        return Path(source)
    target = workdir / "remote.db"
    with target.open("wb") as out:
        result = subprocess.run(["ssh", source, "python3", "-"], input=REMOTE_DUMP.encode(), stdout=out)
    if result.returncode != 0 or target.stat().st_size == 0:
        sys.exit(f"could not read the tracking of {source}" +
                 ("" if result.returncode == 3 else " (sshd running there? sudo systemctl start sshd)"))
    return target


def tables(db: sqlite3.Connection) -> dict[str, str]:
    return {r[0]: r[1] for r in db.execute("SELECT name, sql FROM sqlite_master WHERE type='table'")}


def columns(db: sqlite3.Connection, table: str) -> list[str]:
    return [r[1] for r in db.execute(f"PRAGMA table_info({table})")]


def when(ts) -> str:
    return datetime.fromtimestamp(int(ts)).strftime("%d.%m. %H:%M") if ts else "–"


def duration(db: sqlite3.Connection, session_id: int, now: int) -> str:
    total = sum((end or now) - start for start, end in db.execute(
        "SELECT started_ts, ended_ts FROM segments WHERE session_id = ?", (session_id,)))
    return f"{total // 3600}:{total % 3600 // 60:02d}"


def find_local(here: sqlite3.Connection, row: sqlite3.Row):
    candidates = here.execute("SELECT * FROM sessions WHERE created_ts = ?", (row["created_ts"],)).fetchall()
    for match in candidates:
        if match["id"] == row["id"]:
            return match
    for match in candidates:
        if (match["project"], match["description"]) == (row["project"], row["description"]):
            return match
    return None


def merge(here: sqlite3.Connection, there: sqlite3.Connection, now: int) -> dict[str, int]:
    stats = dict(new=0, updated=0, checks=0, bookings=0, offsets=0, games=0)
    fields = [f for f in SESSION_FIELDS if f in columns(there, "sessions")]
    running = here.execute(
        "SELECT id FROM sessions WHERE state IN ('active', 'paused') ORDER BY updated_ts DESC LIMIT 1").fetchone()
    running_id = running["id"] if running else None
    mapping: dict[int, int] = {}

    for row in there.execute("SELECT * FROM sessions ORDER BY created_ts, id"):
        segments = there.execute(
            "SELECT started_ts, ended_ts FROM segments WHERE session_id = ? ORDER BY started_ts", (row["id"],)).fetchall()
        values = {f: row[f] for f in fields}
        local = find_local(here, row)
        if local is not None and local["updated_ts"] >= row["updated_ts"]:
            mapping[row["id"]] = local["id"]
            continue

        label = f"{when(row['started_ts'])}  {row['project']} · {row['description']}"
        if row["state"] != "stopped" and running_id is not None and (local is None or running_id != local["id"]):
            # only one timer runs: the one here stays, the other one ends now
            end = now if row["state"] == "active" else (row["paused_ts"] or now)
            values.update(state="stopped", stopped_ts=end, paused_ts=None, updated_ts=now)
            segments = [(s, e if e is not None else end) for s, e in segments]
            label += f"  (was running there, stopped at {when(end)})"
        elif row["state"] != "stopped":
            running_id = local["id"] if local is not None else -1
            label += "  (runs on here)"

        if local is None:
            cols = ", ".join(values)
            cur = here.execute(f"INSERT INTO sessions ({cols}) VALUES ({', '.join('?' * len(values))})",
                               tuple(values.values()))
            session_id = cur.lastrowid
            if running_id == -1:
                running_id = session_id
            stats["new"] += 1
            print(f"  + {label}")
        else:
            session_id = local["id"]
            here.execute(f"UPDATE sessions SET {', '.join(f'{f} = ?' for f in values)} WHERE id = ?",
                         (*values.values(), session_id))
            here.execute("DELETE FROM segments WHERE session_id = ?", (session_id,))
            stats["updated"] += 1
            print(f"  ~ {label}")
        here.executemany("INSERT INTO segments (session_id, started_ts, ended_ts) VALUES (?, ?, ?)",
                         [(session_id, s, e) for s, e in segments])
        mapping[row["id"]] = session_id

    have = tables(there)
    if "day_entry_checks" in have:
        for r in there.execute("SELECT day, project, description, checked_ts FROM day_entry_checks"):
            cur = here.execute(
                "INSERT INTO day_entry_checks VALUES (?, ?, ?, ?) ON CONFLICT DO UPDATE "
                "SET checked_ts = excluded.checked_ts WHERE excluded.checked_ts > checked_ts", tuple(r))
            stats["checks"] += cur.rowcount
    if "teamwork_time_syncs" in have:
        cols = [c for c in columns(there, "teamwork_time_syncs") if c in columns(here, "teamwork_time_syncs")]
        for r in there.execute(f"SELECT {', '.join(cols)} FROM teamwork_time_syncs"):
            cur = here.execute(f"INSERT OR IGNORE INTO teamwork_time_syncs ({', '.join(cols)}) "
                               f"VALUES ({', '.join('?' * len(cols))})", tuple(r))
            stats["bookings"] += cur.rowcount
    if "day_entry_time_offsets" in have:
        cols = [c for c in columns(there, "day_entry_time_offsets") if c in columns(here, "day_entry_time_offsets")]
        update = ", ".join(f"{c} = excluded.{c}" for c in cols if c not in ("day", "project", "description"))
        for r in there.execute(f"SELECT {', '.join(cols)} FROM day_entry_time_offsets"):
            cur = here.execute(
                f"INSERT INTO day_entry_time_offsets ({', '.join(cols)}) VALUES ({', '.join('?' * len(cols))}) "
                f"ON CONFLICT DO UPDATE SET {update} WHERE excluded.updated_ts > updated_ts", tuple(r))
            stats["offsets"] += cur.rowcount
    for table in ("game_runs", "game_loot"):
        if table not in have:
            continue
        if table not in tables(here):
            here.execute(have[table])
        cols = columns(there, table)
        for r in there.execute(f"SELECT * FROM {table}"):
            values = dict(zip(cols, r))
            if values["session_id"] not in mapping:
                continue
            values["session_id"] = mapping[values["session_id"]]
            cur = here.execute(f"INSERT OR IGNORE INTO {table} ({', '.join(cols)}) "
                               f"VALUES ({', '.join('?' * len(cols))})", tuple(values.values()))
            stats["games"] += cur.rowcount
    return stats


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    parser.add_argument("source", help="user@host of the other machine, or a tracker.db")
    parser.add_argument("--dry-run", action="store_true", help="only show what would be taken over")
    args = parser.parse_args()

    target = local_db()
    if not target.exists():
        sys.exit(f"no time tracking here yet: {target} (start the timer once)")
    with tempfile.TemporaryDirectory() as tmp:
        there = sqlite3.connect(fetch(args.source, Path(tmp)))
        there.row_factory = sqlite3.Row
        here = sqlite3.connect(target, timeout=10, isolation_level=None)
        here.row_factory = sqlite3.Row
        here.execute("PRAGMA foreign_keys = ON")
        backup = None
        if not args.dry_run:
            backup = target.with_name(f"tracker.db.pre-merge-{datetime.now():%Y%m%d-%H%M%S}")
            copy = sqlite3.connect(backup)
            here.backup(copy)
            copy.close()
        here.execute("BEGIN IMMEDIATE")
        stats = merge(here, there, int(time.time()))
        if args.dry_run or not any(stats.values()):
            here.execute("ROLLBACK")
            if backup:
                backup.unlink()
                backup = None
        else:
            here.execute("COMMIT")
        here.close()
        there.close()

    summary = ", ".join(f"{v} {k}" for k, v in stats.items() if v) or "nothing new"
    print(("would take over: " if args.dry_run else "taken over: ") + summary)
    if backup:
        print(f"before: {backup}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
