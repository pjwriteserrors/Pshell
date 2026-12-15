"""The device's side of pcore sync (docs/core.md "Sync"): a local copy of
each collection, what is still to be sent, and the files it stands for.

A collection is fed by an adapter (adapters.py) that reads its files into
`{id: {"fields": {...}, "text": str | None}}` and writes such a view back.
One round (`Engine.round`) does, in this order:

1. read the files and take in what changed there since the last round:
   changed fields get a new clock, a vanished id a `_deleted`, changed text
   goes into its Automerge document – all into the outbox;
2. fetch what pcore has after the cursor and merge it (fields by clock,
   documents by Automerge);
3. write the files when the merged view differs from what is on disk;
4. send the outbox.

So an edit made on disk is never written over: it is taken in before
anything from elsewhere is merged. Without pcore steps 2 and 4 wait; the
outbox and the documents are kept (sync.db) until they went out.

The first time a text id is met, pcore is asked first: when it already holds
a different text, pcore's wins in the file and the local one is kept beside
it as a conflict copy (the adapter decides where), so a second device
joining with its own copy never doubles the text.
"""
import base64
import json
import os
import sqlite3
import time

import hlc
from offline import Offline  # noqa: F401 – re-exported
from textdoc import TextDoc

SCHEMA = """
CREATE TABLE IF NOT EXISTS meta (key TEXT PRIMARY KEY, value TEXT);
CREATE TABLE IF NOT EXISTS records (col TEXT, id TEXT, fields TEXT, clocks TEXT, PRIMARY KEY (col, id));
CREATE TABLE IF NOT EXISTS docs (col TEXT, id TEXT, data BLOB, sent TEXT, changes INTEGER DEFAULT 0, PRIMARY KEY (col, id));
CREATE TABLE IF NOT EXISTS outbox (col TEXT, id TEXT, fields TEXT, clocks TEXT, PRIMARY KEY (col, id));
CREATE TABLE IF NOT EXISTS seen (col TEXT, id TEXT, fields TEXT, text TEXT, PRIMARY KEY (col, id));
"""
COMPACT_AFTER = 200      # changes of one document before a snapshot replaces them



class Store:
    def __init__(self, path):
        os.makedirs(os.path.dirname(path), exist_ok=True)
        self.db = sqlite3.connect(path, isolation_level=None, check_same_thread=False)  # rounds run one at a time, in a worker thread
        self.db.row_factory = sqlite3.Row
        self.db.execute("PRAGMA journal_mode=WAL")
        self.db.executescript(SCHEMA)

    def meta(self, key, default=None):
        row = self.db.execute("SELECT value FROM meta WHERE key=?", (key,)).fetchone()
        return json.loads(row[0]) if row else default

    def set_meta(self, key, value):
        self.db.execute("INSERT OR REPLACE INTO meta(key, value) VALUES (?, ?)", (key, json.dumps(value)))

    def actor(self):
        found = self.meta("actor")
        if not found:
            found = os.urandom(16).hex()
            self.set_meta("actor", found)
        return bytes.fromhex(found)

    def records(self, col):
        return {row["id"]: (json.loads(row["fields"]), json.loads(row["clocks"]))
                for row in self.db.execute("SELECT * FROM records WHERE col=?", (col,))}

    def put_record(self, col, rid, fields, clocks):
        self.db.execute("INSERT OR REPLACE INTO records(col, id, fields, clocks) VALUES (?, ?, ?, ?)",
                        (col, rid, json.dumps(fields), json.dumps(clocks)))

    def doc(self, col, did, actor):
        row = self.db.execute("SELECT data FROM docs WHERE col=? AND id=?", (col, did)).fetchone()
        return TextDoc(f"{col}/{did}", actor, row["data"] if row else None), row is not None

    def doc_ids(self, col):
        return {row["id"] for row in self.db.execute("SELECT id FROM docs WHERE col=?", (col,))}

    def put_doc(self, col, did, doc, sent=None, changes=None):
        row = self.db.execute("SELECT sent, changes FROM docs WHERE col=? AND id=?", (col, did)).fetchone()
        sent = sent if sent is not None else (json.loads(row["sent"]) if row else [])
        changes = changes if changes is not None else (row["changes"] if row else 0)
        self.db.execute("INSERT OR REPLACE INTO docs(col, id, data, sent, changes) VALUES (?, ?, ?, ?, ?)",
                        (col, did, doc.save(), json.dumps(sent), changes))

    def sent_heads(self, col, did):
        row = self.db.execute("SELECT sent FROM docs WHERE col=? AND id=?", (col, did)).fetchone()
        return [bytes.fromhex(h) for h in json.loads(row["sent"])] if row else []

    def outbox(self, col):
        return [{"id": row["id"], "fields": json.loads(row["fields"]), "clocks": json.loads(row["clocks"])}
                for row in self.db.execute("SELECT * FROM outbox WHERE col=?", (col,))]

    def queue(self, col, rid, fields, clocks):
        row = self.db.execute("SELECT fields, clocks FROM outbox WHERE col=? AND id=?", (col, rid)).fetchone()
        old_f, old_c = (json.loads(row["fields"]), json.loads(row["clocks"])) if row else ({}, {})
        old_f.update(fields)
        old_c.update(clocks)
        self.db.execute("INSERT OR REPLACE INTO outbox(col, id, fields, clocks) VALUES (?, ?, ?, ?)",
                        (col, rid, json.dumps(old_f), json.dumps(old_c)))

    def unqueue(self, col, sent):
        """Drops what went out, unless it changed again meanwhile."""
        for item in sent:
            row = self.db.execute("SELECT clocks FROM outbox WHERE col=? AND id=?", (col, item["id"])).fetchone()
            if row and json.loads(row["clocks"]) == item["clocks"]:
                self.db.execute("DELETE FROM outbox WHERE col=? AND id=?", (col, item["id"]))

    def seen(self, col):
        return {row["id"]: (json.loads(row["fields"]), row["text"])
                for row in self.db.execute("SELECT * FROM seen WHERE col=?", (col,))}

    def set_seen(self, col, view):
        with self.db:
            self.db.execute("BEGIN")
            self.db.execute("DELETE FROM seen WHERE col=?", (col,))
            for rid, item in view.items():
                self.db.execute("INSERT INTO seen(col, id, fields, text) VALUES (?, ?, ?, ?)",
                                (col, rid, json.dumps(item["fields"]), item.get("text")))


def merge_fields(fields, clocks, incoming, stamps):
    fields, clocks = dict(fields), dict(clocks)
    for name, value in incoming.items():
        if name not in clocks or stamps[name] > clocks[name]:
            fields[name], clocks[name] = value, stamps[name]
    return fields, clocks


class Engine:
    """One collection: `adapter` reads and writes its files, `remote` is
    pcore (see daemon.Remote; tests use the in-process server)."""

    def __init__(self, store, adapter, remote, clock):
        self.store = store
        self.adapter = adapter
        self.remote = remote
        self.clock = clock
        self.col = adapter.col
        self.actor = store.actor()

    # ── the view: what the files should say ──
    def view(self):
        view = {}
        for rid, (fields, _) in self.store.records(self.col).items():
            if fields.get("_deleted"):
                continue
            item = {"fields": {k: v for k, v in fields.items() if k != "_deleted"}, "text": None}
            if fields.get("_text"):
                doc, stored = self.store.doc(self.col, rid, self.actor)
                if not stored:
                    try:
                        doc = self.fetch_doc(rid)
                    except Offline:
                        continue    # written once its text is here
                item["text"] = doc.text()
            view[rid] = item
        return view

    # ── 1. what changed on disk ──
    def take_local(self, first=False):
        """Compares the files with what was last on disk (`seen`), not with
        the merged view: only what the user changed here goes out."""
        local = self.adapter.read()
        if local is None:            # the files are not there (yet): nothing to say
            return False
        records = self.store.records(self.col)
        seen = self.store.seen(self.col)
        moved = False
        for rid, item in local.items():
            fields = dict(item["fields"])
            text = item.get("text")
            if text is not None:
                fields["_text"] = True
            last = seen.get(rid)
            stored = records.get(rid)
            if last is None and stored and not stored[0].get("_deleted"):
                # met here for the first time and pcore knows it: pcore's fields stay,
                # only what it lacks goes out
                changed = {k: v for k, v in fields.items() if k not in stored[0]}
            elif last is None:
                changed = fields
                if stored and stored[0].get("_deleted"):
                    changed = dict(fields, _deleted=False)
            else:
                changed = {k: v for k, v in fields.items() if last[0].get(k) != v}
            if changed:
                stamp = self.clock.now()
                stamps = {k: stamp for k in changed}
                new_fields, new_clocks = merge_fields(*records.get(rid, ({}, {})), changed, stamps)
                self.store.put_record(self.col, rid, new_fields, new_clocks)
                self.store.queue(self.col, rid, changed, stamps)
                moved = True
            if text is not None:
                moved |= self.take_text(rid, fields, text, last[1] if last else None, bool(stored and stored[0].get("_text")))
        for rid in (seen if getattr(self.adapter, "deletes", True) else ()):
            fields, clocks = records.get(rid, ({}, {}))
            if rid not in local and fields and not fields.get("_deleted"):
                stamp = self.clock.now()
                new_fields, new_clocks = merge_fields(fields, clocks, {"_deleted": True}, {"_deleted": stamp})
                self.store.put_record(self.col, rid, new_fields, new_clocks)
                self.store.queue(self.col, rid, {"_deleted": True}, {"_deleted": stamp})
                moved = True
        self.store.set_seen(self.col, {rid: {"fields": dict(item["fields"], **({"_text": True} if item.get("text") is not None else {})),
                                             "text": item.get("text")} for rid, item in local.items()})
        return moved

    def keep_conflict(self, rid, fields, text):
        new_rid, new_fields = self.adapter.conflict(rid, {k: v for k, v in fields.items() if not k.startswith("_")}, text)
        new_fields = dict(new_fields, _text=True)
        stamp = self.clock.now()
        stamps = {k: stamp for k in new_fields}
        self.store.put_record(self.col, new_rid, new_fields, stamps)
        self.store.queue(self.col, new_rid, new_fields, stamps)
        doc, _ = self.store.doc(self.col, new_rid, self.actor)
        doc.set_text(text)
        self.store.put_doc(self.col, new_rid, doc)

    def take_text(self, rid, fields, text, last_text, remote):
        doc, stored = self.store.doc(self.col, rid, self.actor)
        if last_text is None:
            if remote:
                # met here for the first time and pcore has it: pcore's text stays,
                # ours is kept beside it when it differs
                if not stored:
                    doc = self.fetch_doc(rid)
                if doc.text() != text:
                    self.keep_conflict(rid, fields, text)
                    return True
                return False
            doc.set_text(text)
            self.store.put_doc(self.col, rid, doc)
            return True
        if doc.text() != last_text:
            # merged here but never written (a crash between): keep both
            if text != last_text:
                self.keep_conflict(rid, fields, text)
                return True
            return False
        if doc.set_text(text):
            self.store.put_doc(self.col, rid, doc)
            return True
        return False

    def fetch_doc(self, rid):
        data = self.remote.document(self.col, rid) or {"changes": []}
        doc, _ = self.store.doc(self.col, rid, self.actor)
        doc.apply([base64.b64decode(c["data"]) for c in data["changes"]])
        last = max((c["seq"] for c in data["changes"]), default=0)
        self.store.put_doc(self.col, rid, doc, sent=[h.hex() for h in doc.heads()], changes=len(data["changes"]))
        self.store.set_meta(f"lastseq:{self.col}:{rid}", last)
        return doc

    # ── 2. what pcore has ──
    def pull(self):
        since = self.store.meta(f"cursor:{self.col}") or 0
        texts = set()
        while True:
            page = self.remote.pull(self.col, since)
            for item in page["records"]:
                old = self.store.records(self.col).get(item["id"], ({}, {}))
                fields, clocks = merge_fields(*old, item["fields"], item["clocks"])
                self.store.put_record(self.col, item["id"], fields, clocks)
                for stamp in item["clocks"].values():
                    self.clock.observe(stamp)
            by_doc = {}
            for change in page["changes"]:
                by_doc.setdefault(change["id"], []).append(change)
            for did, changes in by_doc.items():
                texts.add(did)
                doc, stored = self.store.doc(self.col, did, self.actor)
                if not stored:
                    self.fetch_doc(did)      # met for the first time: whole
                    continue
                try:
                    doc.apply([base64.b64decode(c["data"]) for c in changes])
                except ValueError:
                    doc = self.fetch_doc(did)
                count = self.store.db.execute("SELECT changes FROM docs WHERE col=? AND id=?", (self.col, did)).fetchone()[0]
                self.store.put_doc(self.col, did, doc, changes=count + len(changes))
                self.store.set_meta(f"lastseq:{self.col}:{did}", changes[-1]["seq"])
            since = page["cursor"]
            self.store.set_meta(f"cursor:{self.col}", since)
            if not page["more"]:
                break
        return texts

    # ── 3. the files ──
    def write(self):
        view = self.view()
        seen = self.store.seen(self.col)
        now = {rid: (item["fields"], item.get("text")) for rid, item in view.items()}
        if now != seen:
            # what the adapter could not write yet (a file still to fetch) is not on
            # disk: it must not count as seen, or it would read as deleted here
            skipped = self.adapter.write(view, seen) or set()
            self.store.set_seen(self.col, {rid: item for rid, item in view.items() if rid not in skipped})
            return True
        return False

    # ── 4. what goes out ──
    def push(self):
        records = self.store.outbox(self.col)
        changes = []
        for did in self.store.doc_ids(self.col):
            doc, _ = self.store.doc(self.col, did, self.actor)
            for blob in doc.changes_since(self.store.sent_heads(self.col, did)):
                changes.append((did, blob, doc))
        if not records and not changes:
            return False
        # pcore takes 500 at once and a body of 1 MB: many records go in parts,
        # the documents with the last
        parts = batches(records)
        for part in parts[:-1]:
            result = self.remote.push(self.col, part, [])
            self.store.unqueue(self.col, part)
            for item in result["records"]:
                self.store.put_record(self.col, item["id"], item["fields"], item["clocks"])
        records = parts[-1]
        result = self.remote.push(self.col, records, [{"id": did, "data": base64.b64encode(blob).decode()} for did, blob, _ in changes])
        self.store.unqueue(self.col, records)
        for item in result["records"]:
            self.store.put_record(self.col, item["id"], item["fields"], item["clocks"])
        done = {}
        for (did, _, doc), seq in zip(changes, result["seqs"]):
            done[did] = (doc, seq)
        for did, (doc, seq) in done.items():
            count = self.store.db.execute("SELECT changes FROM docs WHERE col=? AND id=?", (self.col, did)).fetchone()[0]
            self.store.put_doc(self.col, did, doc, sent=[h.hex() for h in doc.heads()], changes=count + 1)
            self.store.set_meta(f"lastseq:{self.col}:{did}", seq)
        self.compact()
        return True

    def compact(self):
        for row in self.store.db.execute("SELECT id, changes FROM docs WHERE col=? AND changes>?", (self.col, COMPACT_AFTER)).fetchall():
            upto = self.store.meta(f"lastseq:{self.col}:{row['id']}")
            if not upto:
                continue
            doc, _ = self.store.doc(self.col, row["id"], self.actor)
            if doc.changes_since(self.store.sent_heads(self.col, row["id"])):
                continue            # not all of it went out yet
            self.remote.compact(self.col, row["id"], base64.b64encode(doc.save()).decode(), upto)
            self.store.put_doc(self.col, row["id"], doc, changes=0)

    def round(self):
        """→ {"local", "wrote", "sent", "online"}. Before the first answer
        of pcore nothing local is taken in: a device joining with its own
        copy must see pcore's first."""
        result = {"local": False, "wrote": False, "sent": False, "online": True}
        first = self.store.meta(f"cursor:{self.col}") is None
        try:
            if first:
                self.pull()
            result["local"] = self.take_local(first)
            self.pull()
        except Offline:
            result["online"] = False
            if first:
                return result
        result["wrote"] = self.write()
        self.store.set_meta("clock", self.clock.stamp())
        if result["online"]:
            try:
                result["sent"] = self.push()
            except Offline:
                result["online"] = False
        return result


def batches(records, count=200, size=400_000):
    """Records in parts of at most `count` and about `size` bytes of JSON; [[]] for none."""
    parts, part, used = [], [], 0
    for item in records:
        length = len(json.dumps(item))
        if part and (len(part) >= count or used + length > size):
            parts.append(part)
            part, used = [], 0
        part.append(item)
        used += length
    parts.append(part)
    return parts


def now_ms():
    return int(time.time() * 1000)


__all__ = ["Engine", "Store", "Offline", "hlc"]
