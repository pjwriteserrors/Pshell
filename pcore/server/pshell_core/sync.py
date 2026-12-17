"""Sync (docs/core.md "Sync"): core is where every device's data lives; the
PCs, the laptop, the phone and the portal keep a copy and send what they
changed. Two kinds of things share one feed per collection:

- **Records**: JSON objects merged field by field. Each field carries the
  hybrid logical clock (HLC) of its last change, `"<ms, 15 digits>-<counter,
  4 hex>-<node>"`, which sorts as text; the higher clock wins a field, so no
  change is refused and two devices end up with the same record whatever
  order their changes came in. A deletion is the field `_deleted: true` and
  loses to a later change like any other field.
- **Documents**: CRDTs (Automerge) for free text. Core does not read them: it
  keeps the binary changes a device sends, in order, and hands them on;
  merging is the devices' job, and applying a change twice does nothing. A
  device that holds the whole document may send it as a snapshot, which
  replaces every change up to the seq it names (compaction, the Pi's memory).

Scope: `user` (the member's, on all of their devices), `device` (one
device's own, e.g. its bar layout; any device of the member may read it, to
take it over) or `household` (one copy for every member, stored under the
owner `@household`, which no user name can be; only the collections in
`HOUSEHOLD_COLS`, so private data cannot be moved there by mistake). Every stored thing gets a `seq` from one counter; a device
asks for what came after the last `cursor` it saw. Deleted records are
dropped after 30 days; a device whose cursor is older than that gets
`reset: true` and everything again, and drops what it holds that is not in
it (except what it has not sent yet).

Any signed-in member or device (a device counts as its owner), as reading
in the browser. Kept in core.db (`sync_records`, `sync_changes`); the
event `sync {col, scope, device, cursor, by}` goes to the owner only, for
`household` to every member.
"""
import base64
import json
import re
import time

from .auth import Refused
from .services import body

NAME = re.compile(r"^[a-z][a-z0-9_-]{0,39}$")
ID = re.compile(r"^[A-Za-z0-9_.:-]{1,80}$")
FIELD = re.compile(r"^[A-Za-z_][A-Za-z0-9_.-]{0,63}$")
HLC = re.compile(r"^(\d{15})-([0-9a-f]{4})-([A-Za-z0-9_.:-]{1,64})$")
SCOPES = ("user", "device", "household")
HOUSEHOLD = "@household"       # the owner of scope household (a user name starts with a letter or digit)
HOUSEHOLD_COLS = ("food", "ai", "kitchen")     # the collections that may be shared that way (ai: requests to a member's PC, skinai.py/kitchenai.py; kitchen: the Kitchen app)
RESERVED = ("vault",)          # written through vault.py's rules as well, see there
MAX_RECORD = 64 * 1024         # JSON of one record's fields
MAX_CHANGE = 256 * 1024        # one CRDT change or snapshot, decoded
MAX_BATCH = 500
PAGE_BYTES = 2 * 1024 * 1024
FUTURE = 24 * 3600 * 1000      # a clock further ahead than this is a broken clock
KEEP_DELETED = 30 * 86400
MAX_OWNER_BYTES = 256 * 1024 * 1024

SCHEMA = """
CREATE TABLE IF NOT EXISTS sync_seq (id INTEGER PRIMARY KEY CHECK (id = 1), value INTEGER);
CREATE TABLE IF NOT EXISTS sync_records (owner TEXT, col TEXT, scope TEXT, id TEXT, seq INTEGER,
    fields TEXT, clocks TEXT, deleted INTEGER DEFAULT 0, size INTEGER, updated REAL, by TEXT,
    PRIMARY KEY (owner, col, scope, id));
CREATE INDEX IF NOT EXISTS sync_records_seq ON sync_records(owner, col, scope, seq);
CREATE INDEX IF NOT EXISTS sync_records_all ON sync_records(seq);
CREATE TABLE IF NOT EXISTS sync_changes (seq INTEGER PRIMARY KEY, owner TEXT, col TEXT, scope TEXT, id TEXT,
    kind TEXT, data BLOB, size INTEGER, at REAL, by TEXT);
CREATE INDEX IF NOT EXISTS sync_changes_feed ON sync_changes(owner, col, scope, seq);
CREATE INDEX IF NOT EXISTS sync_changes_doc ON sync_changes(owner, col, scope, id, seq);
"""


def clock(value):
    """A valid HLC string, or ValueError."""
    text = str(value or "")
    found = HLC.match(text)
    if not found:
        raise ValueError(f"Not a clock: {text[:80]!r}")
    if int(found.group(1)) > time.time() * 1000 + FUTURE:
        raise ValueError("A clock runs more than a day ahead")
    return text


def collection(value):
    name = str(value or "")
    if not NAME.match(name):
        raise ValueError("A collection is named a-z, 0-9, _ or -, starting with a letter")
    return name


def ident(value):
    text = str(value or "")
    if not ID.match(text):
        raise ValueError("An id is 1–80 of A-Z a-z 0-9 _ . : -")
    return text


def decode(value):
    try:
        data = base64.b64decode(str(value or ""), validate=True)
    except (ValueError, TypeError):
        raise ValueError("data must be base64")
    if not data:
        raise ValueError("data is empty")
    if len(data) > MAX_CHANGE:
        raise ValueError("A change is larger than 256 KB")
    return data


def merge(fields, clocks, incoming, stamps):
    """Fields and clocks after taking in `incoming` with its `stamps`; the
    higher clock wins a field, an equal one keeps what is there."""
    fields, clocks, changed = dict(fields), dict(clocks), False
    for name, value in incoming.items():
        stamp = stamps[name]
        if name not in clocks or stamp > clocks[name]:
            fields[name], clocks[name], changed = value, stamp, True
    return fields, clocks, changed


class Sync:
    def __init__(self, db, hub):
        self.db = db
        self.hub = hub
        db.conn().executescript(SCHEMA)
        if db.value("SELECT value FROM sync_seq WHERE id=1") is None:
            db.run("INSERT OR IGNORE INTO sync_seq(id, value) VALUES (1, 0)")

    @staticmethod
    def next_seq(conn):
        value = conn.execute("SELECT value FROM sync_seq WHERE id=1").fetchone()[0] + 1
        conn.execute("UPDATE sync_seq SET value=? WHERE id=1", (value,))
        return value

    def cursor(self):
        return self.db.value("SELECT value FROM sync_seq WHERE id=1") or 0

    def floor_key(self, owner, col, scope):
        return f"sync_floor:{owner}:{col}:{scope}"

    def used(self, owner):
        return ((self.db.value("SELECT COALESCE(SUM(size), 0) FROM sync_records WHERE owner=?", owner) or 0)
                + (self.db.value("SELECT COALESCE(SUM(size), 0) FROM sync_changes WHERE owner=?", owner) or 0))

    # ── writing ──
    def check_records(self, records):
        checked = []
        for item in records:
            if not isinstance(item, dict):
                raise ValueError("A record is an object")
            fields, clocks = item.get("fields") or {}, item.get("clocks") or {}
            if not isinstance(fields, dict) or not isinstance(clocks, dict):
                raise ValueError("fields and clocks are objects")
            if not fields:
                raise ValueError("A record without fields")
            stamps = {}
            for name in fields:
                if not FIELD.match(name):
                    raise ValueError(f"Not a field name: {name[:70]!r}")
                stamps[name] = clock(clocks.get(name))
            if "_deleted" in fields and not isinstance(fields["_deleted"], bool):
                raise ValueError("_deleted is true or false")
            checked.append((ident(item.get("id")), fields, stamps))
        return checked

    def push(self, owner, col, scope, records=(), changes=(), by=""):
        """Takes records and CRDT changes in → {cursor, records: [the merged
        record of each id sent], seqs: [the seq of each change]}."""
        if len(records) + len(changes) > MAX_BATCH:
            raise ValueError(f"At most {MAX_BATCH} records and changes at once")
        checked = self.check_records(records)
        blobs = []
        for item in changes:
            if not isinstance(item, dict):
                raise ValueError("A change is an object")
            blobs.append((ident(item.get("id")), decode(item.get("data"))))
        incoming = sum(len(json.dumps(f)) for _, f, _ in checked) + sum(len(b) for _, b in blobs)
        if self.used(owner) + incoming > MAX_OWNER_BYTES:
            raise Refused(507, "The member's sync space is full", "full")
        now = time.time()
        merged, seqs, moved = [], [], False
        with self.db.transaction() as conn:
            for rid, fields, stamps in checked:
                row = conn.execute("SELECT fields, clocks FROM sync_records WHERE owner=? AND col=? AND scope=? AND id=?",
                                   (owner, col, scope, rid)).fetchone()
                old_fields, old_clocks = (json.loads(row["fields"]), json.loads(row["clocks"])) if row else ({}, {})
                new_fields, new_clocks, changed = merge(old_fields, old_clocks, fields, stamps)
                text = json.dumps(new_fields, separators=(",", ":"))
                if len(text) > MAX_RECORD:
                    raise ValueError(f"Record {rid} is larger than 64 KB")
                if changed:
                    seq = self.next_seq(conn)
                    conn.execute("INSERT OR REPLACE INTO sync_records(owner, col, scope, id, seq, fields, clocks, deleted, size, updated, by)"
                                 " VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                                 (owner, col, scope, rid, seq, text, json.dumps(new_clocks, separators=(",", ":")),
                                  int(new_fields.get("_deleted") is True), len(text), now, by))
                    moved = True
                else:
                    seq = conn.execute("SELECT seq FROM sync_records WHERE owner=? AND col=? AND scope=? AND id=?",
                                       (owner, col, scope, rid)).fetchone()[0]
                merged.append({"id": rid, "seq": seq, "fields": new_fields, "clocks": new_clocks})
            for did, data in blobs:
                seq = self.next_seq(conn)
                conn.execute("INSERT INTO sync_changes(seq, owner, col, scope, id, kind, data, size, at, by) VALUES (?, ?, ?, ?, ?, 'change', ?, ?, ?, ?)",
                             (seq, owner, col, scope, did, data, len(data), now, by))
                seqs.append(seq)
                moved = True
        cursor = self.cursor()
        if moved:
            self.changed(owner, col, scope, cursor, by)
        return {"cursor": cursor, "records": merged, "seqs": seqs}

    def compact(self, owner, col, scope, did, snapshot, upto, by=""):
        """A device's whole document replaces its changes up to `upto` (a seq
        it has seen). The snapshot gets a new seq, so devices behind get it."""
        did = ident(did)
        data = decode(snapshot)
        upto = int(upto)
        with self.db.transaction() as conn:
            last = conn.execute("SELECT MAX(seq) FROM sync_changes WHERE owner=? AND col=? AND scope=? AND id=?",
                                (owner, col, scope, did)).fetchone()[0]
            if last is None:
                raise Refused(404, "No such document", "missing")
            if upto > last:
                raise ValueError("upto is past the document's last change")
            conn.execute("DELETE FROM sync_changes WHERE owner=? AND col=? AND scope=? AND id=? AND seq<=?",
                         (owner, col, scope, did, upto))
            seq = self.next_seq(conn)
            conn.execute("INSERT INTO sync_changes(seq, owner, col, scope, id, kind, data, size, at, by) VALUES (?, ?, ?, ?, ?, 'snapshot', ?, ?, ?, ?)",
                         (seq, owner, col, scope, did, data, len(data), time.time(), by))
        cursor = self.cursor()
        self.changed(owner, col, scope, cursor, by)
        return {"cursor": cursor, "seq": seq}

    def members(self):
        return {row["name"] for row in self.db.all("SELECT name FROM users")}

    def changed(self, owner, col, scope, cursor, by):
        if scope == "household":
            self.hub.emit("sync", to=self.members(), col=col, scope="household", device="", cursor=cursor, by=by)
            return
        device = scope if scope != "user" else ""
        self.hub.emit("sync", to={owner}, col=col, scope="device" if device else "user", device=device, cursor=cursor, by=by)

    # ── reading ──
    def pull(self, owner, col, scope, since=0, limit=MAX_BATCH):
        """What came after `since`, oldest first: {records, changes, cursor,
        more, reset}. `cursor` is what to ask with next time."""
        since = max(0, int(since))
        limit = max(1, min(MAX_BATCH, int(limit)))
        reset = False
        if since and since < self.db.meta(self.floor_key(owner, col, scope), 0):
            since, reset = 0, True
        rows = self.db.all("SELECT 'record' AS what, id, seq, fields, clocks, NULL AS kind, NULL AS data, size FROM sync_records"
                           " WHERE owner=? AND col=? AND scope=? AND seq>?"
                           " UNION ALL SELECT 'change', id, seq, NULL, NULL, kind, data, size FROM sync_changes"
                           " WHERE owner=? AND col=? AND scope=? AND seq>? ORDER BY seq LIMIT ?",
                           owner, col, scope, since, owner, col, scope, since, limit + 1)
        more = len(rows) > limit
        rows = rows[:limit]
        records, changes, total, last = [], [], 0, since
        for row in rows:
            total += row["size"] or 0
            if total > PAGE_BYTES and (records or changes):
                more = True
                break
            if row["what"] == "record":
                records.append({"id": row["id"], "seq": row["seq"], "fields": json.loads(row["fields"]),
                                "clocks": json.loads(row["clocks"])})
            else:
                changes.append({"id": row["id"], "seq": row["seq"], "kind": row["kind"],
                                "data": base64.b64encode(row["data"]).decode()})
            last = row["seq"]
        cursor = last if more else max(last, self.cursor())
        return {"records": records, "changes": changes, "cursor": cursor, "more": more, "reset": reset}

    def live_ids(self, owner, col, scope):
        return {row["id"] for row in self.db.all("SELECT id FROM sync_records WHERE owner=? AND col=? AND scope=? AND deleted=0",
                                                 owner, col, scope)}

    def document(self, owner, col, scope, did):
        """One document whole: its snapshot (if any) and the changes after it."""
        rows = self.db.all("SELECT seq, kind, data FROM sync_changes WHERE owner=? AND col=? AND scope=? AND id=? ORDER BY seq",
                           owner, col, scope, ident(did))
        if not rows:
            raise Refused(404, "No such document", "missing")
        return {"id": did, "changes": [{"seq": row["seq"], "kind": row["kind"], "data": base64.b64encode(row["data"]).decode()}
                                       for row in rows]}

    def collections(self, owner):
        rows = self.db.all("SELECT col, scope, COUNT(*) AS n, MAX(seq) AS seq, SUM(size) AS size FROM ("
                           " SELECT col, scope, seq, size FROM sync_records WHERE owner=? AND deleted=0"
                           " UNION ALL SELECT col, scope, seq, size FROM sync_changes WHERE owner=?)"
                           " GROUP BY col, scope ORDER BY col, scope", owner, owner)
        return [{"col": row["col"], "scope": row["scope"] if row["scope"] in ("user", "household") else "device",
                 "device": "" if row["scope"] in ("user", "household") else row["scope"], "count": row["n"],
                 "seq": row["seq"], "size": row["size"] or 0} for row in rows]

    # ── housekeeping ──
    def purge(self, now=None):
        """Drops deleted records older than 30 days and raises the floor of
        their collection, so a device that slept longer starts over."""
        now = time.time() if now is None else now
        old = self.db.all("SELECT owner, col, scope, MAX(seq) AS seq FROM sync_records WHERE deleted=1 AND updated<?"
                          " GROUP BY owner, col, scope", now - KEEP_DELETED)
        for row in old:
            key = self.floor_key(row["owner"], row["col"], row["scope"])
            self.db.set_meta(key, max(self.db.meta(key, 0), row["seq"]))
            self.db.run("DELETE FROM sync_records WHERE owner=? AND col=? AND scope=? AND deleted=1 AND updated<?",
                        row["owner"], row["col"], row["scope"], now - KEEP_DELETED)
        return len(old)

    def forget_device(self, device):
        """A device that was removed takes its own scope along."""
        self.db.run("DELETE FROM sync_records WHERE scope=?", device)
        self.db.run("DELETE FROM sync_changes WHERE scope=?", device)


# ── HTTP ───────────────────────────────────────────────────────────────────
def member(request):
    from .calendar import member_of, signed_in
    return member_of(request, signed_in(request))


def by_of(request):
    who = request["who"]
    return who.id if who.kind == "device" else f"user:{who.id}"


def place(request, col, data=None, write=False):
    """(owner, scope key) of a request: the member and their scope, or
    (`@household`, "household") for a collection that may be shared."""
    owner = member(request)
    source = data if data is not None else request.query
    if str(source.get("scope") or "") == "household":
        if col not in HOUSEHOLD_COLS:
            raise Refused(403, f"{col} is not shared with the household", "forbidden")
        return HOUSEHOLD, "household"
    return owner, scope_of(request, owner, data, write)


def scope_of(request, owner, data=None, write=False):
    """The scope key: "user", or the id of a device of the owner. Without a
    `device`, scope "device" means the caller itself. Writing another device's
    scope is for signed-in users (the portal), not for other devices."""
    source = data if data is not None else request.query
    scope = str(source.get("scope") or "user")
    if scope not in SCOPES or scope == "household":
        raise ValueError("scope is user, device or household")
    if scope == "user":
        return "user"
    who = request["who"]
    device = str(source.get("device") or "")
    if not device:
        if who.kind != "device":
            raise ValueError("Name the device")
        return who.id
    if device != who.id:
        if write and who.kind == "device":
            raise Refused(403, "A device writes only its own scope", "forbidden")
        from .calendar import member_of
        from .auth import Who
        row = request.app["auth"].device(device)
        if not row or member_of(request, Who("device", row["id"], row["name"])) != owner:
            raise Refused(404, "No such device", "missing")
    return device


async def get_index(request):
    sync = request.app["sync"]
    shared = [c for c in sync.collections(HOUSEHOLD) if c["col"] in HOUSEHOLD_COLS]
    return {"collections": sync.collections(member(request)) + shared, "cursor": sync.cursor()}


async def get_feed(request):
    col = collection(request.match_info["col"])
    owner, scope = place(request, col)
    return request.app["sync"].pull(owner, col, scope, request.query.get("since", 0), request.query.get("limit", MAX_BATCH))


async def post_feed(request):
    col = collection(request.match_info["col"])
    data = await body(request)
    if col in RESERVED:
        raise Refused(403, f"{col} is written through its own API", "forbidden")
    records, changes = data.get("records") or [], data.get("changes") or []
    if not isinstance(records, list) or not isinstance(changes, list):
        raise ValueError("records and changes are lists")
    owner, scope = place(request, col, data, write=True)
    return request.app["sync"].push(owner, col, scope, records, changes, by_of(request))


async def get_doc(request):
    col = collection(request.match_info["col"])
    owner, scope = place(request, col)
    return request.app["sync"].document(owner, col, scope, request.match_info["id"])


async def put_doc(request):
    col = collection(request.match_info["col"])
    data = await body(request)
    if col in RESERVED:
        raise Refused(403, f"{col} is written through its own API", "forbidden")
    owner, scope = place(request, col, data, write=True)
    return request.app["sync"].compact(owner, col, scope, request.match_info["id"],
                                       data.get("snapshot"), data.get("upto"), by_of(request))


def routes(app):
    app.router.add_get("/api/sync", get_index)
    app.router.add_get("/api/sync/{col}", get_feed)
    app.router.add_post("/api/sync/{col}", post_feed)
    app.router.add_get("/api/sync/{col}/docs/{id}", get_doc)
    app.router.add_put("/api/sync/{col}/docs/{id}", put_doc)
