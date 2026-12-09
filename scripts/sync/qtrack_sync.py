"""qtrack on pcore: the time tracking (scripts/qtrack/qtrack-local, its
tracker.db) as the sync collection `qtrack` (user scope), so a timer started
on the phone runs on every PC and stops anywhere (docs/work-app.md).

Records:

- `s:<uid>` a session: `p`, `d` (project, description), `task`, `tproj`,
  `tname`, `tpname`, `turl` (the Teamwork task), `bill`, `created`,
  `updated` and `run` – state, started, paused, stopped and the segments
  `[[start, end | null], …]` in one field, so a pause, resume or stop from
  one device never mixes with another's.
- `d:<YYYY-MM-DD>` a day: one field per checked entry (`c_<h>` {p, d, at}),
  per shifted entry (`o_<h>` {p, d, s, e, at}) and per range booked in
  Teamwork (`t_<h>` {p, d, task, rs, re, log, at}); a field that went is
  null. `lock` {by, until} while a device sends the day to Teamwork.
  `<h>`: the first 16 hex of sha1 of the normalised parts joined by \\x1f
  (`p, d` for c_ and o_, `p, d, task, rs, re` for t_).
- `f:<id>` a focus session (the phone's): start (ms), minutes, end (ms or
  null), uid, p, d, dnd, by. The PC turns the running one into
  `<state>/focus.json` for its do-not-disturb.

Sessions get a `uid` column in tracker.db (added here, not by qtrack-local):
`l<created_ts>` for the old ones (the same on every PC that merged the same
history, scripts/qtrack/merge.py), random for new ones.

Only one timer runs: when two came together (started on two devices while
apart), the one started last stays and the others end where it began
(`one_running`), the same on every device and in the app.

Sending a day to Teamwork (`SendLock`): the sender first takes `lock` on the
day's record on pcore, waits, looks again – whoever's lock is there then
sends, everybody else stops – and gets the day's `t_` fields fresh from
pcore with it, so no range is booked twice from two devices.
"""
import hashlib
import json
import os
import secrets
import socket
import sqlite3
import subprocess
import time

HERE = os.path.dirname(os.path.abspath(__file__))
TABLE = ("c_", "o_", "t_")
RUN_STATES = ("active", "paused", "stopped")
PROBE = "000000000000000-0000-probe"
LOCK_SECONDS = 180
LOCK_SETTLE = 3.0


def norm(text):
    return " ".join(str(text or "").strip().split())


def digest(*parts):
    return hashlib.sha1("\x1f".join(str(part) for part in parts).encode("utf-8")).hexdigest()[:16]


def check_field(project, description):
    return "c_" + digest(norm(project), norm(description))


def offset_field(project, description):
    return "o_" + digest(norm(project), norm(description))


def sync_field(project, description, task, started, ended):
    return "t_" + digest(norm(project), norm(description), int(task), int(started), int(ended))


def as_int(value):
    if value is None or isinstance(value, bool):
        return None
    try:
        return int(value)
    except (TypeError, ValueError):
        return None


# ── tracker.db ────────────────────────────────────────────────────────────
def connect(path):
    conn = sqlite3.connect(path, timeout=10)
    conn.row_factory = sqlite3.Row
    conn.execute("PRAGMA foreign_keys = ON")
    return conn


def has_schema(conn):
    names = {row[0] for row in conn.execute("SELECT name FROM sqlite_master WHERE type='table'")}
    return {"sessions", "segments", "day_entry_checks", "teamwork_time_syncs", "day_entry_time_offsets"} <= names


def columns(conn, table):
    return {row[1] for row in conn.execute(f"PRAGMA table_info({table})")}


def ensure_uids(conn):
    """The uid column, and a uid for every session that has none yet."""
    if "uid" not in columns(conn, "sessions"):
        conn.execute("ALTER TABLE sessions ADD COLUMN uid TEXT")
    conn.execute("CREATE UNIQUE INDEX IF NOT EXISTS idx_sessions_uid ON sessions(uid)")
    missing = conn.execute("SELECT id, created_ts FROM sessions WHERE uid IS NULL ORDER BY id").fetchall()
    if not missing:
        return
    taken = {row[0] for row in conn.execute("SELECT uid FROM sessions WHERE uid IS NOT NULL")}
    for row in missing:
        base = f"l{int(row['created_ts'])}"
        uid, n = base, 1
        while uid in taken:
            n += 1
            uid = f"{base}-{n}"
        taken.add(uid)
        conn.execute("UPDATE sessions SET uid = ? WHERE id = ?", (uid, row["id"]))


def new_uid():
    return secrets.token_hex(8)


def session_fields(row, segments):
    return {
        "p": str(row["project"]),
        "d": str(row["description"]),
        "task": as_int(row["teamwork_task_id"]),
        "tproj": as_int(row["teamwork_project_id"]),
        "tname": str(row["teamwork_task_name"] or ""),
        "tpname": str(row["teamwork_project_name"] or ""),
        "turl": str(row["teamwork_task_url"] or ""),
        "bill": bool(int(row["teamwork_billable"] if row["teamwork_billable"] is not None else 1)),
        "created": int(row["created_ts"]),
        "updated": int(row["updated_ts"]),
        "run": {
            "state": str(row["state"]),
            "started": int(row["started_ts"]),
            "paused": as_int(row["paused_ts"]),
            "stopped": as_int(row["stopped_ts"]),
            "segs": [[int(s), as_int(e)] for s, e in segments],
        },
    }


def snapshot(conn):
    """{rid: fields} of everything tracker.db holds, as records."""
    out = {}
    segments = {}
    for row in conn.execute("SELECT session_id, started_ts, ended_ts FROM segments ORDER BY started_ts, id"):
        segments.setdefault(row[0], []).append((row[1], row[2]))
    for row in conn.execute("SELECT * FROM sessions WHERE uid IS NOT NULL"):
        out[f"s:{row['uid']}"] = session_fields(row, segments.get(row["id"], []))
    days = {}
    for row in conn.execute("SELECT day, project, description, checked_ts FROM day_entry_checks"):
        days.setdefault(row["day"], {})[check_field(row["project"], row["description"])] = {
            "p": norm(row["project"]), "d": norm(row["description"]), "at": int(row["checked_ts"])}
    for row in conn.execute("SELECT * FROM day_entry_time_offsets"):
        legacy = int(row["offset_minutes"] or 0)
        start, end = int(row["start_offset_minutes"] or 0), int(row["end_offset_minutes"] or 0)
        if legacy and start == 0 and end == 0:
            start = end = legacy
        days.setdefault(row["day"], {})[offset_field(row["project"], row["description"])] = {
            "p": norm(row["project"]), "d": norm(row["description"]), "s": start, "e": end, "at": int(row["updated_ts"])}
    for row in conn.execute("SELECT * FROM teamwork_time_syncs"):
        days.setdefault(row["day"], {})[sync_field(row["project"], row["description"], row["teamwork_task_id"],
                                                   row["rounded_started_ts"], row["rounded_ended_ts"])] = {
            "p": norm(row["project"]), "d": norm(row["description"]), "task": int(row["teamwork_task_id"]),
            "rs": int(row["rounded_started_ts"]), "re": int(row["rounded_ended_ts"]),
            "log": as_int(row["timelog_id"]), "at": int(row["synced_ts"])}
    for day, fields in days.items():
        out[f"d:{day}"] = fields
    return out


def valid_session(fields):
    run = fields.get("run")
    if not isinstance(run, dict) or run.get("state") not in RUN_STATES:
        return False
    if not norm(fields.get("p")) or not norm(fields.get("d")):
        return False
    if as_int(fields.get("created")) is None or as_int(run.get("started")) is None:
        return False
    segs = run.get("segs")
    return isinstance(segs, list) and all(isinstance(s, list) and len(s) == 2 and as_int(s[0]) is not None for s in segs)


def apply_session(conn, uid, fields):
    """A session as the record says: updated in place (game_runs hang on its
    id), its segments replaced; a new one inserted."""
    if not valid_session(fields):
        return False
    run = fields["run"]
    values = (
        norm(fields.get("p")), norm(fields.get("d")),
        as_int(fields.get("task")), as_int(fields.get("tproj")),
        str(fields.get("tname") or ""), str(fields.get("tpname") or ""), str(fields.get("turl") or ""),
        1 if fields.get("bill") else 0, run["state"],
        int(fields["created"]), int(run["started"]), as_int(run.get("paused")), as_int(run.get("stopped")),
        as_int(fields.get("updated")) or int(fields["created"]),
    )
    row = conn.execute("SELECT id FROM sessions WHERE uid = ?", (uid,)).fetchone()
    if row:
        session_id = row[0]
        conn.execute("""UPDATE sessions SET project = ?, description = ?, teamwork_task_id = ?, teamwork_project_id = ?,
                        teamwork_task_name = ?, teamwork_project_name = ?, teamwork_task_url = ?, teamwork_billable = ?,
                        state = ?, created_ts = ?, started_ts = ?, paused_ts = ?, stopped_ts = ?, updated_ts = ?
                        WHERE id = ?""", values + (session_id,))
        conn.execute("DELETE FROM segments WHERE session_id = ?", (session_id,))
    else:
        session_id = conn.execute("""INSERT INTO sessions (project, description, teamwork_task_id, teamwork_project_id,
                        teamwork_task_name, teamwork_project_name, teamwork_task_url, teamwork_billable, state,
                        created_ts, started_ts, paused_ts, stopped_ts, updated_ts, uid)
                        VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""", values + (uid,)).lastrowid
    conn.executemany("INSERT INTO segments (session_id, started_ts, ended_ts) VALUES (?, ?, ?)",
                     [(session_id, int(s), as_int(e)) for s, e in run["segs"]])
    return True


def day_rows(conn, day):
    """{field: (table, project, description, extra)} of a day's rows, to find a field's row."""
    found = {}
    for row in conn.execute("SELECT project, description FROM day_entry_checks WHERE day = ?", (day,)):
        found[check_field(row[0], row[1])] = ("day_entry_checks", row[0], row[1], None)
    for row in conn.execute("SELECT project, description FROM day_entry_time_offsets WHERE day = ?", (day,)):
        found[offset_field(row[0], row[1])] = ("day_entry_time_offsets", row[0], row[1], None)
    for row in conn.execute("SELECT project, description, teamwork_task_id, rounded_started_ts, rounded_ended_ts "
                            "FROM teamwork_time_syncs WHERE day = ?", (day,)):
        found[sync_field(*row)] = ("teamwork_time_syncs", row[0], row[1], (row[2], row[3], row[4]))
    return found


def apply_day_field(conn, day, name, value, rows=None):
    """One field of a day record into its table; null removes its row."""
    if not name.startswith(TABLE):
        return
    if value is None:
        found = (rows if rows is not None else day_rows(conn, day)).get(name)
        if not found:
            return
        table, project, description, extra = found
        if table == "teamwork_time_syncs":
            conn.execute("DELETE FROM teamwork_time_syncs WHERE day = ? AND project = ? AND description = ? AND teamwork_task_id = ?"
                         " AND rounded_started_ts = ? AND rounded_ended_ts = ?", (day, project, description, *extra))
        else:
            conn.execute(f"DELETE FROM {table} WHERE day = ? AND project = ? AND description = ?", (day, project, description))
        return
    if not isinstance(value, dict) or not norm(value.get("p")) or not norm(value.get("d")):
        return
    project, description = norm(value["p"]), norm(value["d"])
    if name.startswith("c_"):
        conn.execute("INSERT INTO day_entry_checks (day, project, description, checked_ts) VALUES (?, ?, ?, ?) "
                     "ON CONFLICT(day, project, description) DO UPDATE SET checked_ts = excluded.checked_ts",
                     (day, project, description, as_int(value.get("at")) or 0))
    elif name.startswith("o_"):
        conn.execute("INSERT INTO day_entry_time_offsets (day, project, description, offset_minutes, start_offset_minutes,"
                     " end_offset_minutes, updated_ts) VALUES (?, ?, ?, 0, ?, ?, ?) ON CONFLICT(day, project, description)"
                     " DO UPDATE SET offset_minutes = 0, start_offset_minutes = excluded.start_offset_minutes,"
                     " end_offset_minutes = excluded.end_offset_minutes, updated_ts = excluded.updated_ts",
                     (day, project, description, as_int(value.get("s")) or 0, as_int(value.get("e")) or 0,
                      as_int(value.get("at")) or 0))
    else:
        task, started, ended = as_int(value.get("task")), as_int(value.get("rs")), as_int(value.get("re"))
        if task is None or started is None or ended is None:
            return
        conn.execute("INSERT OR REPLACE INTO teamwork_time_syncs (day, project, description, teamwork_task_id,"
                     " rounded_started_ts, rounded_ended_ts, timelog_id, synced_ts) VALUES (?, ?, ?, ?, ?, ?, ?, ?)",
                     (day, project, description, task, started, ended, as_int(value.get("log")), as_int(value.get("at")) or 0))


def one_running(conn):
    """Only one timer runs: the one started last stays, an older running one
    ends where it began, an older paused one where it paused."""
    rows = conn.execute("SELECT id, uid, state, created_ts, started_ts, paused_ts FROM sessions"
                        " WHERE state IN ('active', 'paused') ORDER BY created_ts DESC, uid DESC").fetchall()
    if len(rows) <= 1:
        return False
    cut = int(rows[0]["created_ts"])
    for row in rows[1:]:
        if row["state"] == "active":
            open_seg = conn.execute("SELECT id, started_ts FROM segments WHERE session_id = ? AND ended_ts IS NULL"
                                    " ORDER BY id DESC LIMIT 1", (row["id"],)).fetchone()
            end = max(int(open_seg["started_ts"]), cut) if open_seg else cut
            if open_seg:
                conn.execute("UPDATE segments SET ended_ts = ? WHERE id = ?", (end, open_seg["id"]))
        else:
            end = int(row["paused_ts"] if row["paused_ts"] is not None else cut)
        conn.execute("UPDATE sessions SET state = 'stopped', stopped_ts = ?, paused_ts = NULL WHERE id = ?", (end, row["id"]))
    return True


def focus_now(records, now_ms=None):
    """The focus session that runs, from the `f:` records: {until, start, project, description, dnd} or {}."""
    now_ms = now_ms if now_ms is not None else int(time.time() * 1000)
    best = None
    for rid, fields in records.items():
        if not rid.startswith("f:") or fields.get("end"):
            continue
        start, minutes = as_int(fields.get("start")), as_int(fields.get("minutes"))
        if start is None or not minutes:
            continue
        until = start + minutes * 60000
        if until > now_ms and (best is None or start > best["start"]):
            best = {"until": until, "start": start, "project": str(fields.get("p") or ""),
                    "description": str(fields.get("d") or ""), "dnd": fields.get("dnd") is not False}
    return best or {}


# ── the send lock (qtrack-local sync-teamwork; the app does the same) ──────
def runtime_dir():
    return os.environ.get("PSHELL_RUNTIME_DIR") or os.path.join(os.environ.get("XDG_RUNTIME_DIR") or "/tmp", "pshell")


def active():
    """Whether this device's sync daemon keeps `qtrack` (then the phone may book too, and the lock counts)."""
    try:
        with open(os.path.join(runtime_dir(), "sync.json")) as handle:
            status = json.load(handle)
        os.kill(int(status.get("pid") or 0), 0)
    except (OSError, ValueError, TypeError):
        return False
    return "qtrack" in (status.get("collections") or {})


class Busy(RuntimeError):
    pass


class SendLock:
    """`lock` of `d:<day>` on pcore while this device books the day in
    Teamwork. `remote` is daemon.Remote (call(method, path, body))."""

    def __init__(self, remote, me, day, clock=None, sleep=time.sleep, now=time.time):
        import hlc
        self.remote, self.me, self.day = remote, me, day
        self.clock = clock or hlc.Clock(me.replace("_", "-")[:40] or "qtrack")
        self.sleep, self.now = sleep, now
        self.rid = f"d:{day}"
        self.fields = {}

    def push(self, fields, stamp=None):
        stamp = stamp or self.clock.now()
        answer = self.remote.call("POST", "/api/sync/qtrack", {"records": [
            {"id": self.rid, "fields": fields, "clocks": {name: stamp for name in fields}}]})
        record = next((r for r in answer.get("records") or [] if r.get("id") == self.rid), {})
        for value in (record.get("clocks") or {}).values():
            self.clock.observe(value)
        self.fields = record.get("fields") or {}
        return self.fields

    def holder(self):
        lock = self.fields.get("lock")
        if isinstance(lock, dict) and float(lock.get("until") or 0) > self.now():
            return str(lock.get("by") or "")
        return ""

    def acquire(self):
        """→ the day's fields as pcore has them, once the lock is this device's; Busy otherwise."""
        self.push({"lock": None}, PROBE)
        holder = self.holder()
        if holder and holder != self.me:
            raise Busy(holder)
        self.push({"lock": {"by": self.me, "until": int(self.now()) + LOCK_SECONDS}})
        self.sleep(LOCK_SETTLE)
        self.push({"lock": None}, PROBE)
        holder = self.holder()
        if holder != self.me:
            raise Busy(holder or "another device")
        return dict(self.fields)

    def release(self, sent):
        """The day's t_ fields as booked here (sent: {t_field: value}; the
        ones pcore had that are gone here become null) and the lock off."""
        fields = {name: None for name, value in self.fields.items() if name.startswith("t_") and value is not None and name not in sent}
        fields.update(sent)
        fields["lock"] = None
        self.push(fields)


def sync_fields_of(conn, day):
    return {name: value for name, value in snapshot_day(conn, day).items() if name.startswith("t_")}


def snapshot_day(conn, day):
    out = {}
    for row in conn.execute("SELECT * FROM teamwork_time_syncs WHERE day = ?", (day,)):
        out[sync_field(row["project"], row["description"], row["teamwork_task_id"], row["rounded_started_ts"], row["rounded_ended_ts"])] = {
            "p": norm(row["project"]), "d": norm(row["description"]), "task": int(row["teamwork_task_id"]),
            "rs": int(row["rounded_started_ts"]), "re": int(row["rounded_ended_ts"]),
            "log": as_int(row["timelog_id"]), "at": int(row["synced_ts"])}
    return out


def take_sync_fields(conn, day, fields):
    """pcore's bookings of the day into teamwork_time_syncs before sending:
    what another device booked is known here, what it took back is gone."""
    rows = day_rows(conn, day)
    for name, value in fields.items():
        if name.startswith("t_"):
            apply_day_field(conn, day, name, value, rows)


def shared_lock(day):
    """A SendLock for `day` when this device syncs qtrack, else None (alone, as before)."""
    if not active():
        return None
    import daemon
    remote, _ = daemon.remote_from_config()
    if remote is None:
        return None
    return SendLock(remote, socket.gethostname().split(".")[0] or "pc", day)


def qtrack_cli():
    return os.path.join(HERE, "..", "qtrack", "qtrack-local")


def make_schema(db_path):
    """tracker.db with qtrack's tables (qtrack-local makes them on any call)."""
    env = dict(os.environ, QTRACK_STATE_DIR=os.path.dirname(db_path))
    subprocess.run(["python3", qtrack_cli(), "status", "--json"], capture_output=True, timeout=30, env=env)
