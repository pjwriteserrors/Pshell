"""What a sync collection stands for on this device (engine.py).

An adapter has `col`, `paths` (what to watch), `read()` → `{id: {"fields",
"text"}}` or None when there is nothing to read yet, `write(view, seen)`
and `conflict(id, fields, text)` → `(new id, fields)` for a local copy that
lost against pcore's (kept beside it, never dropped).

- `NotesJson`: the sticky notes (`notes.json`, core/services/Notes.qml):
  title, pinned and the order as fields, the body as text.
- `Progress`: how far a video was watched and a PDF read, found again by
  name and size, and the fast reader's texts (reader.json `texts`).
- `Shelves`: the shelves and their things (shelf.json), files through the NAS.
- `TextFolder`: markdown files below a folder (`~/todo`: Tasks.md and
  notes/*.md, core/services/Todos.qml), one record per file (`path`), its
  content as text. A file deleted elsewhere goes to the trash here.
- `Streams`: what the Streams app on the phone needs (the streams daemon's
  export, phone.json), and its progress and decisions back to the daemon.
- `Games`: what the Games app on the phone shows of this PC (games.py's
  export, games/phone.json); every PC owns its own records (`pc:<host>`,
  `g:<host>:<id>`) and leaves the other PCs' alone.
- `Rhymes`: the lyrics library (~/Music/Lyrics, docs/rhymes-app.md): songs,
  daily beats' days, versions, ideas, the daily log; sound files through the NAS.
- `Qtrack`: the time tracking (qtrack's tracker.db, docs/work-app.md):
  sessions, checked/shifted entries and the Teamwork bookings, both ways
  (qtrack_sync.py); the phone's focus sessions into focus.json.
- `ScreenTime`: this PC's screen time per day (screentime.json) for the Work
  app's "all devices" sum; the other devices' records are theirs.
- `Words`: the dictionary's and the translator's history (dictionary.json
  `history`, translations.json), shared with the Words app (docs/words-app.md).
- `Music`: playlists as .m3u8 files of NAS songs (~/Music/Playlists) and the
  songs the PC recognized (song.json), shared with the Music app (docs/music-app.md).
- `Chats`: the launcher's AI chats (launcher-ai-state.json `chats`) and the
  default model for other apps (ai-default.json), shared with the AI Chat app
  (docs/chat-app.md).
- `MailShared`: what the Messages panel (Mail.qml, mail-shared.json) and the
  Messages app share: snoozed chats, drafts and each mailbox's notify level
  (docs/messages-app.md). The mails themselves stay in the mailboxes.
- `Customers`: the customers (customers.json, Customers.qml) of the panel and
  the Messages app.
- `FileLibraryShared`: the file manager's tags, favourites and collections
  (files.json, FileLibrary.qml), shared by the PCs and the Files app
  (docs/files-app.md); views, history and notes stay on the PC.
- `Health`: water, breaks and screen of each day (breaks.json), the headache
  log with strength, place and what was taken, and the watch's days and
  nights (the phone daemon's watch-health.json), shared with the Health app
  (docs/health-app.md).
- `Looks`: each PC's look (scripts/look.py: wallpaper, palette, motion, style,
  icons, cursor, colours) as `look:<host>`, for the phone's System app; each
  PC writes only its own.
- `Mirror`: a collection kept only as a local copy (`<state>/sync/<col>.json`,
  photos left out), nothing on the PC writes it through files: `training`
  (the workout planner, docs/health-app.md; foodai.py answers its `aq:`
  requests) and `food` (scope `household`).
"""
import hashlib
import importlib
import json
import os
import re
import shutil
import socket
import sqlite3
import stat
import subprocess
import sys
import time

ID = re.compile(r"^[A-Za-z0-9_.:-]{1,80}$")
MAX_TEXT = 1024 * 1024


def host():
    return socket.gethostname().split(".")[0] or "pc"


def write_in_place(path, text):
    """In place, not renamed: the shell's file watchers keep their file."""
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "r+" if os.path.exists(path) else "w", encoding="utf-8") as handle:
        handle.seek(0)
        handle.write(text)
        handle.truncate()


def trash(path):
    if shutil.which("gio") and subprocess.run(["gio", "trash", path], capture_output=True).returncode == 0:
        return
    os.remove(path)


class NotesJson:
    col = "notes"

    def __init__(self, path):
        self.path = path
        self.paths = [os.path.dirname(path)]
        self.watch_files = [path]

    @staticmethod
    def rid(note, index):
        raw = str(note.get("id") or f"legacy-{index}")
        return raw if ID.match(raw) else "n-" + hashlib.sha1(raw.encode()).hexdigest()[:20]

    def read(self):
        try:
            with open(self.path, encoding="utf-8") as handle:
                data = json.load(handle)
        except FileNotFoundError:
            return {}
        except ValueError:
            return None              # half written: next time
        if not isinstance(data, list):
            return None
        found = {}
        for index, note in enumerate(data):
            if not isinstance(note, dict):
                continue
            found[self.rid(note, index)] = {"fields": {"title": str(note.get("title") or ""), "pinned": note.get("pinned") is not False,
                                                       "order": index},
                                            "text": str(note.get("body") or "")}
        return found

    def write(self, view, seen):
        notes = sorted(view.items(), key=lambda item: (item[1]["fields"].get("order", 0), item[0]))
        data = [{"id": rid, "title": item["fields"].get("title", ""), "body": item.get("text") or "",
                 "pinned": item["fields"].get("pinned", True) is not False} for rid, item in notes]
        write_in_place(self.path, json.dumps(data, indent=2, ensure_ascii=False))

    def conflict(self, rid, fields, text):
        title = fields.get("title") or "Note"
        return f"{rid}-{host()}-{int(time.time())}"[:80], dict(fields, title=f"{title} ({host()})", order=10 ** 6)


class TextFolder:
    def __init__(self, col, root, suffix=".md"):
        self.col = col
        self.root = root
        self.suffix = suffix
        self.paths = [root]

    @staticmethod
    def rid(rel):
        return "f-" + hashlib.sha1(rel.encode()).hexdigest()[:24]

    def files(self):
        for current, dirs, names in os.walk(self.root):
            dirs[:] = sorted(d for d in dirs if not d.startswith("."))
            for name in sorted(names):
                if name.startswith(".") or not name.endswith(self.suffix):
                    continue
                full = os.path.join(current, name)
                if os.path.islink(full) or os.path.getsize(full) > MAX_TEXT:
                    continue
                yield os.path.relpath(full, self.root)

    def read(self):
        if not os.path.isdir(self.root):
            return {}
        found = {}
        for rel in self.files():
            try:
                with open(os.path.join(self.root, rel), encoding="utf-8") as handle:
                    text = handle.read()
            except (OSError, UnicodeDecodeError):
                continue
            found[self.rid(rel)] = {"fields": {"path": rel}, "text": text}
        return found

    def safe(self, rel):
        full = os.path.normpath(os.path.join(self.root, rel))
        if not full.startswith(os.path.normpath(self.root) + os.sep) or not rel.endswith(self.suffix):
            return None
        return full

    def write(self, view, seen):
        wanted = {}
        for rid, item in view.items():
            full = self.safe(str(item["fields"].get("path") or ""))
            if full:
                wanted[full] = item.get("text") or ""
        for rid, (fields, _) in seen.items():
            full = self.safe(str(fields.get("path") or ""))
            if full and full not in wanted and os.path.exists(full):
                trash(full)
        for full, text in wanted.items():
            try:
                with open(full, encoding="utf-8") as handle:
                    if handle.read() == text:
                        continue
            except (OSError, UnicodeDecodeError):
                pass
            write_in_place(full, text)

    def conflict(self, rid, fields, text):
        rel = str(fields.get("path") or "note.md")
        stem = rel[: -len(self.suffix)]
        new = f"{stem} (conflict {host()} {time.strftime('%Y-%m-%d %H%M')}){self.suffix}"
        return self.rid(new), dict(fields, path=new)


class Shelves:
    """The shelves (shelf.json, core/services/Shelf.qml): which there are,
    open or closed, and what lies on them – the same on every device. Where a
    shelf stands (output, x, y, docked, grid) stays this device's own; a shelf
    from elsewhere comes without a place and the shell puts it on a screen.

    A file on a shelf goes through the NAS (`/Shelf/.pshell/<item>/<name>`, up
    to 100 MB, no folders – those stay on their device) and lands in the
    stash on the others (`shelf/sync/<item>/`). `nas` is a NAS client (or a
    stand-in in the tests); `files` maps item → {path, size, mtime, nas}."""

    col = "shelves"
    MAX_FILE = 100 * 1024 * 1024
    PLACE = ("output", "x", "y", "docked", "grid")
    ITEM = ("kind", "name", "text", "url", "site", "dir", "size", "mime", "width", "height")

    def __init__(self, path, stash, nas, files):
        self.path = path
        self.stash = stash
        self.nas = nas            # () → client or None
        self.files = files        # a dict-like store: item id → {path, size, mtime, nas}
        self.paths = [os.path.dirname(path)]
        self.watch_files = [path]

    def load(self):
        try:
            with open(self.path, encoding="utf-8") as handle:
                data = json.load(handle)
        except FileNotFoundError:
            return {}
        except ValueError:
            return None
        return data if isinstance(data, dict) else None

    def shared(self, item):
        """Whether an item goes to the other devices at all."""
        if item.get("kind") != "file":
            return item.get("kind") in ("text", "link")
        if item.get("dir"):
            return False
        try:
            return os.path.getsize(item.get("path") or "") <= self.MAX_FILE
        except OSError:
            return False

    def upload(self, iid, item):
        path = item["path"]
        st = os.stat(path)
        known = self.files.get(iid)
        if known and known.get("path") == path and known.get("size") == st.st_size and known.get("mtime") == st.st_mtime and known.get("nas"):
            return known["nas"]
        client = self.nas()
        if client is None:
            return ""
        folder = f"/Shelf/.pshell/{iid}"
        nas_path = f"{folder}/{os.path.basename(path)}"
        try:
            client.mkdirs(folder)
            client.upload(path, nas_path)
        except Exception:  # noqa: BLE001 – the NAS away: again next round
            return ""
        self.files[iid] = {"path": path, "size": st.st_size, "mtime": st.st_mtime, "nas": nas_path}
        return nas_path

    def read(self):
        data = self.load()
        if data is None:
            return None
        found = {}
        for open_, key in ((True, "shelves"), (False, "recent")):
            for order, shelf in enumerate(data.get(key) or []):
                if not isinstance(shelf, dict) or not ID.match(str(shelf.get("id") or "")):
                    continue
                sid = str(shelf["id"])
                found[f"s:{sid}"] = {"fields": {"type": "shelf", "name": str(shelf.get("name") or ""), "open": open_, "order": order},
                                     "text": None}
                for index, item in enumerate(shelf.get("items") or []):
                    iid = str(item.get("id") or "")
                    if not ID.match(iid) or not self.shared(item):
                        continue
                    fields = {"type": "item", "shelf": sid, "order": index}
                    fields.update({k: item[k] for k in self.ITEM if k in item and k != "kind"})
                    fields["kind"] = item.get("kind")
                    if item.get("kind") == "file":
                        fields["nas"] = self.upload(iid, item)
                    found[f"i:{iid}"] = {"fields": fields, "text": None}
        return found

    def local_path(self, iid, fields):
        """The item's file here: the original on the device it came from, else
        the copy fetched into the stash (None while it cannot be fetched)."""
        known = self.files.get(iid)
        if known and known.get("nas") == fields.get("nas") and os.path.exists(known.get("path") or ""):
            return known["path"]
        if not fields.get("nas"):
            return None
        target = os.path.join(self.stash, "sync", iid, os.path.basename(fields["nas"]))
        if not os.path.exists(target):
            client = self.nas()
            if client is None:
                return None
            try:
                client.download(fields["nas"], target)
            except Exception:  # noqa: BLE001
                return None
        st = os.stat(target)
        self.files[iid] = {"path": target, "size": st.st_size, "mtime": st.st_mtime, "nas": fields["nas"]}
        return target

    def write(self, view, seen):
        data = self.load() or {}
        before = {}
        local_items = {}
        for key in ("shelves", "recent"):
            for shelf in data.get(key) or []:
                if isinstance(shelf, dict) and shelf.get("id"):
                    before[str(shelf["id"])] = shelf
                    for item in shelf.get("items") or []:
                        local_items[str(item.get("id") or "")] = (str(shelf["id"]), item)
        shelves = {rid[2:]: item["fields"] for rid, item in view.items() if rid.startswith("s:")}
        items = {}
        skipped = set()
        for rid, item in view.items():
            if not rid.startswith("i:"):
                continue
            iid, fields = rid[2:], item["fields"]
            if fields.get("shelf") not in shelves:
                skipped.add(rid)
                continue
            entry = {"id": iid, "kind": fields.get("kind")}
            entry.update({k: fields[k] for k in self.ITEM if k in fields and k != "kind"})
            old = local_items.get(iid, (None, {}))[1]
            for keep in ("preview",):
                if keep in old:
                    entry[keep] = old[keep]
            if entry["kind"] == "file":
                path = old.get("path") if old.get("path") and os.path.exists(old["path"]) else self.local_path(iid, fields)
                if not path:
                    skipped.add(rid)
                    continue
                entry["path"] = path
            items.setdefault(fields["shelf"], []).append((fields.get("order", 0), entry))
        # what lies here but does not go along (folders, big files) stays where it was
        for iid, (sid, item) in local_items.items():
            if f"i:{iid}" not in view and not self.shared(item) and sid in shelves:
                items.setdefault(sid, []).append((10 ** 6, item))
        lists = {"shelves": [], "recent": []}
        for sid, fields in sorted(shelves.items(), key=lambda pair: (pair[1].get("order", 0), pair[0])):
            old = before.get(sid, {})
            shelf = {"id": sid, "name": fields.get("name", "")}
            for key in self.PLACE:
                shelf[key] = old.get(key, {"output": "", "x": 0, "y": 0, "docked": False, "grid": True}[key])
            shelf["items"] = [entry for _, entry in sorted(items.get(sid, []), key=lambda pair: pair[0])]
            lists["shelves" if fields.get("open") else "recent"].append(shelf)
        data.update(lists)
        write_in_place(self.path, json.dumps(data, ensure_ascii=False))
        return skipped

    def conflict(self, rid, fields, text):
        return rid, fields


class Progress:
    """How far a video was watched and a PDF read (video-progress.json,
    pdf-files.json), so it goes on there on another device. A file is known by
    kind, name and size; where it lies is kept as a NAS path (`nas:/…`, under
    the NAS mount), a path below home (`~/…`) or as it is, and found again on
    the other device there, with the same size. Progress of a file that is not
    there is kept and written once it is. Nothing here is ever deleted
    elsewhere (`deletes = False`); a round for a local change waits 30 s
    (`settle`), a player saves often."""

    col = "progress"
    deletes = False
    settle = 30
    # the fast reader's texts kept in reader.json (core/services/Reader.qml)
    READ_KEEP = 20

    def __init__(self, state, home, mount=None):
        self.video = os.path.join(state, "video-progress.json")
        self.pdf = os.path.join(state, "pdf-files.json")
        self.reader = os.path.join(state, "reader.json")
        self.home = home
        self.mount = mount         # () → the NAS mount folder or None
        self.paths = [state]
        self.watch_files = [self.video, self.pdf, self.reader]

    @staticmethod
    def load(path):
        try:
            with open(path, encoding="utf-8") as handle:
                data = json.load(handle)
            return data if isinstance(data, dict) else None
        except FileNotFoundError:
            return {}
        except ValueError:
            return None

    def where(self, path):
        mount = self.mount() if self.mount else None
        if mount and path.startswith(mount.rstrip("/") + "/"):
            return "nas:/" + os.path.relpath(path, mount)
        if path.startswith(self.home.rstrip("/") + "/"):
            return "~/" + os.path.relpath(path, self.home)
        return path

    def resolve(self, where, size):
        if where.startswith("nas:/"):
            mount = self.mount() if self.mount else None
            if not mount:
                return None
            path = os.path.join(mount, where[5:])
        elif where.startswith("~/"):
            path = os.path.join(self.home, where[2:])
        else:
            path = where
        try:
            return path if os.path.getsize(path) == size else None
        except OSError:
            return None

    @staticmethod
    def rid(kind, name, size):
        return f"{kind[0]}-" + hashlib.sha1(f"{kind}|{name}|{size}".encode()).hexdigest()[:24]

    def read(self):
        videos, pdfs, reader = self.load(self.video), self.load(self.pdf), self.load(self.reader)
        if videos is None or pdfs is None or reader is None:
            return None
        found = {}
        # a text of the fast reader: where it stood, the text itself as a document
        for kept in reader.get("texts") or []:
            if not isinstance(kept, dict) or not ID.match(str(kept.get("id") or "")) or not str(kept.get("text") or ""):
                continue
            fields = {"kind": "read", "title": str(kept.get("title") or ""), "index": int(kept.get("index") or 0),
                      "count": int(kept.get("count") or 0), "wpm": int(kept.get("wpm") or 0), "at": int(kept.get("at") or 0)}
            found[str(kept["id"])] = {"fields": fields, "text": str(kept["text"])}
        for path, kept in videos.items():
            try:
                size = os.path.getsize(path)
            except OSError:
                continue
            name = os.path.basename(path)
            fields = {"kind": "video", "name": name, "size": size, "where": self.where(path)}
            fields.update({k: kept[k] for k in ("pos", "dur", "watched", "at") if k in kept})
            found[self.rid("video", name, size)] = {"fields": fields, "text": None}
        for path, kept in pdfs.items():
            if not isinstance(kept, dict) or not isinstance(kept.get("view"), dict):
                continue
            try:
                size = os.path.getsize(path)
            except OSError:
                continue
            name = os.path.basename(path)
            fields = {"kind": "pdf", "name": name, "size": size, "where": self.where(path),
                      "page": kept["view"].get("page", 0), "pages": kept.get("pages", 0), "at": kept.get("at", 0)}
            found[self.rid("pdf", name, size)] = {"fields": fields, "text": None}
        return found

    def write(self, view, seen):
        videos, pdfs = self.load(self.video) or {}, self.load(self.pdf) or {}
        by_id = {}
        for table, kind in ((videos, "video"), (pdfs, "pdf")):
            for path in table:
                try:
                    by_id[self.rid(kind, os.path.basename(path), os.path.getsize(path))] = path
                except OSError:
                    continue
        changed = {"video": False, "pdf": False}
        skipped = set()
        for rid, item in view.items():
            fields = item["fields"]
            if fields.get("kind") == "read":
                continue
            path = by_id.get(rid) or self.resolve(str(fields.get("where") or ""), fields.get("size"))
            if not path:
                skipped.add(rid)
                continue
            if fields.get("kind") == "video":
                old = videos.get(path, {})
                new = dict(old, **{k: fields[k] for k in ("pos", "dur", "watched", "at") if k in fields})
                if new != old:
                    videos[path], changed["video"] = new, True
            elif fields.get("kind") == "pdf":
                old = pdfs.get(path, {})
                view_ = dict(old.get("view") or {"zoom": 1, "fit": "width", "night": False}, page=fields.get("page", 0))
                new = dict(old, view=view_, pages=fields.get("pages", old.get("pages", 0)), at=fields.get("at", old.get("at", 0)))
                if new != old:
                    pdfs[path], changed["pdf"] = new, True
        if changed["video"]:
            write_in_place(self.video, json.dumps(videos))
        if changed["pdf"]:
            write_in_place(self.pdf, json.dumps(pdfs) + "\n")
        self.write_reader(view)
        return skipped

    def write_reader(self, view):
        """The newest texts of the view into reader.json; its settings stay."""
        reader = self.load(self.reader)
        if reader is None:
            return
        texts = [dict(id=rid, title=item["fields"].get("title", ""), text=item["text"], index=item["fields"].get("index", 0),
                      count=item["fields"].get("count", 0), wpm=item["fields"].get("wpm", 0), at=item["fields"].get("at", 0))
                 for rid, item in view.items() if item["fields"].get("kind") == "read" and item.get("text")]
        texts.sort(key=lambda text: (-int(text["at"] or 0), text["id"]))
        texts = texts[:self.READ_KEEP]
        if texts == (reader.get("texts") or []):
            return
        write_in_place(self.reader, json.dumps(dict(reader, texts=texts), indent="\t", ensure_ascii=False) + "\n")

    def conflict(self, rid, fields, text):
        return rid, fields


class Streams:
    """The collection `streams` (docs/streams-app.md): the streams daemon
    writes what the phone needs to `<state>/streams/phone.json`
    (scripts/streams/phone.py); those records are the PC's and go when they
    are gone from the export. Records of the phone come back to the daemon
    through `phoneApply`: progress (`w:<video>`, newer `at` wins) and
    decisions (`do:<id>`, run once, then deleted here). What else the phone
    keeps there (`tn:` …) is left alone. Without the daemon nothing is taken
    in yet and it is tried again next round."""

    col = "streams"
    settle = 5
    OWN = ("pc", "live", "plan", "tonight", "explore", "together", "maybe", "ch:", "se:", "ep:", "feed:", "mk:")
    KEEP_APPLIED = 60 * 86400

    def __init__(self, folder, store, call=None):
        self.path = os.path.join(folder, "phone.json")
        self.paths = [folder]
        self.watch_files = [self.path]
        self.store = store
        self.call = call or streams_call

    def export(self):
        try:
            with open(self.path, encoding="utf-8") as handle:
                data = json.load(handle)
        except FileNotFoundError:
            return None
        except ValueError:
            return None
        records = data.get("records") if isinstance(data, dict) else None
        return records if isinstance(records, dict) else None

    def own(self, rid):
        return rid in self.OWN or rid.startswith(tuple(prefix for prefix in self.OWN if prefix.endswith(":")))

    def applied(self):
        return self.store.meta("streams:applied") or {} if self.store else {}

    def read(self):
        export = self.export()
        if export is None:
            return None             # the daemon never wrote one: nothing to say
        seen = self.store.seen(self.col) if self.store else {}
        applied = self.applied()
        found = {}
        for rid, fields in export.items():
            if not ID.match(rid) or not isinstance(fields, dict) or not fields:
                continue
            last = seen.get(rid)
            # the phone's progress, newer than what the daemon took in so far
            if rid.startswith("w:") and last and float(last[0].get("at") or 0) > float(fields.get("at") or 0):
                fields = last[0]
            found[rid] = {"fields": fields, "text": None}
        for rid, (fields, _) in seen.items():
            if rid in found or self.own(rid) or (rid.startswith("do:") and rid in applied):
                continue
            found[rid] = {"fields": {k: v for k, v in fields.items() if not k.startswith("_")}, "text": None}
        return found

    def write(self, view, seen):
        export = self.export() or {}
        applied = self.applied()
        send = {}
        for rid, item in view.items():
            fields = item["fields"]
            if rid.startswith("do:") and rid not in applied:
                send[rid] = fields
            elif rid.startswith("w:"):
                mine = export.get(rid) or {}
                last = (seen.get(rid) or ({},))[0]
                if float(fields.get("at") or 0) > float(mine.get("at") or 0) and last != fields:
                    send[rid] = fields
        if not send:
            return set()
        try:
            done = set((self.call("phoneApply", {"records": send}) or {}).get("done") or [])
        except Exception:  # noqa: BLE001 – the daemon is not running: next round
            return set(send)
        now = time.time()
        if self.store:
            kept = {rid: at for rid, at in applied.items() if now - at < self.KEEP_APPLIED}
            kept.update({rid: now for rid in done if rid.startswith("do:")})
            self.store.set_meta("streams:applied", kept)
        return set(send) - done

    def conflict(self, rid, fields, text):
        return rid, fields


class Games:
    """The collection `games` (docs/games-app.md): scripts/games.py writes
    what the phone needs of this PC to `<state>/games/phone.json` (`{host,
    records}`: `pc:<host>` and `g:<host>:<game>`; after a list, a session
    and `games.py export`). This PC's records are those of the export, one
    gone from it goes; the other PCs' records are theirs and stay as they
    are. The phone writes nothing here."""

    col = "games"
    settle = 3

    def __init__(self, folder):
        self.path = os.path.join(folder, "phone.json")
        self.paths = [folder]
        self.watch_files = [self.path]
        self.store = None

    def export(self):
        try:
            with open(self.path, encoding="utf-8") as handle:
                data = json.load(handle)
        except (OSError, ValueError):
            return None
        if not isinstance(data, dict) or not isinstance(data.get("records"), dict):
            return None
        name = str(data.get("host") or "")
        if not re.match(r"^[A-Za-z0-9_.-]{1,40}$", name):
            return None
        return name, data["records"]

    def mine(self, rid, name):
        return rid == f"pc:{name}" or rid.startswith(f"g:{name}:")

    def read(self):
        export = self.export()
        if export is None:
            return None             # never exported: nothing to say
        name, records = export
        seen = self.store.seen(self.col) if self.store else {}
        found = {}
        for rid, fields in records.items():
            if self.mine(rid, name) and ID.match(rid) and isinstance(fields, dict) and fields:
                found[rid] = {"fields": fields, "text": None}
        for rid, (fields, _) in seen.items():
            if rid not in found and not self.mine(rid, name):
                found[rid] = {"fields": {k: v for k, v in fields.items() if not k.startswith("_")}, "text": None}
        return found

    def write(self, view, seen):
        return set()

    def conflict(self, rid, fields, text):
        return rid, fields


def streams_call(op, args, timeout=30):
    """One request to the streams daemon ($RUNTIME/streams.sock)."""
    runtime = os.environ.get("PSHELL_RUNTIME_DIR") or os.path.join(os.environ.get("XDG_RUNTIME_DIR") or "/tmp", "pshell")
    with socket.socket(socket.AF_UNIX, socket.SOCK_STREAM) as sock:
        sock.settimeout(timeout)
        sock.connect(os.path.join(runtime, "streams.sock"))
        sock.sendall((json.dumps({"rid": "sync", "op": op, **args}) + "\n").encode())
        buffer = b""
        while True:
            chunk = sock.recv(1 << 16)
            if not chunk:
                raise OSError("the streams daemon went")
            buffer += chunk
            while b"\n" in buffer:
                line, buffer = buffer.split(b"\n", 1)
                try:
                    reply = json.loads(line)
                except ValueError:
                    continue
                if reply.get("rid") == "sync":
                    if not reply.get("ok"):
                        raise RuntimeError(reply.get("error") or "refused")
                    return reply.get("data")


RHYMES_DIR = os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "rhymes")


def rhymes_module(name):
    """A module of scripts/rhymes (timed, library). Its folder goes last on the
    path, so it never hides this folder's own engine.py."""
    if RHYMES_DIR not in sys.path:
        sys.path.append(RHYMES_DIR)
    return importlib.import_module(name)


def runtime_dir():
    return os.environ.get("PSHELL_RUNTIME_DIR") or os.path.join(os.environ.get("XDG_RUNTIME_DIR") or "/tmp", "pshell")


def start_keep(date):
    """`rhymes.py keep <date>` on its own: it streams the beat, that takes a while."""
    subprocess.Popen(["python3", os.path.join(RHYMES_DIR, "rhymes.py"), "keep", date], stdin=subprocess.DEVNULL,
                     stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, start_new_session=True)


class Rhymes:
    """The lyrics library (scripts/rhymes/library.py, docs/rhymes-app.md "The
    collection `rhymes`"): a song is `s:<folder>`, a daily beat's day
    `d:<date>`, both with song.json as fields and lyrics.txt as text; `times`
    go as `timed` ([[line, time], …]) and are matched to the merged words
    again by their lines. Versions `v:`, ideas `i:`, the daily log `log:<date>`
    and `daily-config` are records of their own.

    Sound files (beat, takes, the mixdown) go through the NAS
    (`/Lyrics/.pshell/<folder>/<name>`, up to 200 MB); what cannot be fetched
    yet is tried again at the next read, the words land anyway. `files` maps
    the file (relative to the library) → {size, mtime, nas}. A song deleted
    elsewhere goes to the trash. A day the phone wants kept (`keep`) is kept
    once by `rhymes.py keep`. After a write `rhymes-sync.json` in the runtime
    dir tells the window which songs changed."""

    col = "rhymes"
    settle = 3              # the window saves 0.9 s after typing
    deletes = True
    MAX_FILE = 200 * 1024 * 1024
    DERIVED = ("folder", "timed", "beat", "mix", "takes", "keep")
    RESHAPED = ("times", "beat", "bounce", "takes")
    IDEA = ("text", "created", "source", "pinned", "used")
    DATE = re.compile(r"^\d{4}-\d{2}-\d{2}$")
    NAME = re.compile(r"^[^/\\\0]{1,120}$")

    def __init__(self, root, store=None, nas=None, files=None, runtime=None, keep=None):
        self.root = root
        self.store = store
        self.nas = nas or (lambda: None)       # () → client or None
        self.files = files if files is not None else {}
        self.runtime = runtime or runtime_dir()
        self.keep = keep or start_keep
        self.paths = [root]
        self.memo = {}
        self.waiting = {}
        self.timed = rhymes_module("timed")

    # ── bookkeeping in sync.db ──
    def meta(self, key, default):
        value = self.store.meta(f"rhymes:{key}") if self.store else self.memo.get(key)
        return default if value is None else value

    def set_meta(self, key, value):
        if self.store:
            self.store.set_meta(f"rhymes:{key}", value)
        else:
            self.memo[key] = value

    # ── names ──
    @staticmethod
    def song_rid(folder):
        if folder.startswith(".daily/"):
            return "d:" + folder[7:]
        rid = f"s:{folder}"
        return rid if ID.match(rid) else "s:h-" + hashlib.sha1(folder.encode()).hexdigest()[:20]

    @staticmethod
    def version_rid(song, name):
        rid = f"v:{song[2:]}:{name}"
        return rid if ID.match(rid) else "v:h-" + hashlib.sha1(f"{song}:{name}".encode()).hexdigest()[:20]

    @staticmethod
    def idea_rid(idea):
        raw = str(idea.get("id") or idea.get("text") or "")
        return f"i:{raw}" if ID.match(f"i:{raw}") else "i:h-" + hashlib.sha1(raw.encode()).hexdigest()[:20]

    def folder_of(self, rid, fields):
        """The record's folder when it is one this library may have, else None."""
        folder = (fields or {}).get("folder")
        if not isinstance(folder, str) or not folder or len(folder) > 80 or "\0" in folder:
            return None
        if rid.startswith("d:"):
            return folder if self.DATE.match(rid[2:]) and folder == ".daily/" + rid[2:] else None
        if "/" in folder or "\\" in folder or folder.startswith(".") or not folder.strip() or self.song_rid(folder) != rid:
            return None
        return folder

    def safe_name(self, name):
        return isinstance(name, str) and bool(self.NAME.match(name)) and not name.startswith(".")

    def path(self, *parts):
        return os.path.join(self.root, *parts)

    # ── reading ──
    @staticmethod
    def load(path, default):
        """The JSON file, `default` when it is not there; ValueError while half written."""
        try:
            with open(path, encoding="utf-8") as handle:
                return json.load(handle)
        except FileNotFoundError:
            return default

    def upload(self, rel, full, st):
        known = self.files.get(rel)
        if known and known.get("size") == st.st_size and known.get("mtime") == st.st_mtime and known.get("nas"):
            return known["nas"]
        if st.st_size > self.MAX_FILE:
            return ""
        client = self.nas()
        if client is None:
            return ""
        nas_path = f"/Lyrics/.pshell/{rel}"
        try:
            client.mkdirs(os.path.dirname(nas_path))
            client.upload(full, nas_path)
        except Exception:  # noqa: BLE001 – the NAS away: again next round
            return ""
        self.files[rel] = {"size": st.st_size, "mtime": st.st_mtime, "nas": nas_path}
        return nas_path

    def sound(self, rel, last):
        """(nas, size) of a sound file of a song, put on the NAS when it is new
        there. One not here (yet) or still to be fetched reads as the record
        had it (`last`), so nothing goes out for it."""
        full = self.path(rel)
        if last and rel in self.waiting:
            return last
        try:
            st = os.stat(full)
        except OSError:
            return last or ("", 0)
        if not stat.S_ISREG(st.st_mode):
            return "", 0
        return self.upload(rel, full, st), st.st_size

    def song_fields(self, folder, meta, text, last):
        fields = {k: v for k, v in meta.items() if k not in self.RESHAPED and k not in self.DERIVED}
        fields["folder"] = folder
        times = meta.get("times") if isinstance(meta.get("times"), list) else []
        fields["timed"] = self.timed.pairs(text, times)
        for key, name in (("beat", meta.get("beat")), ("mix", meta.get("bounce"))):
            if not isinstance(name, str) or not name:
                fields[key] = None
                continue
            before = last.get(key) if isinstance(last.get(key), dict) else {}
            known = (before.get("nas") or "", before.get("size") or 0) if before.get("name") == name else None
            nas, size = self.sound(f"{folder}/{name}", known)
            fields[key] = {"name": name, "nas": nas, "size": size}
        before = {t.get("file"): t for t in last.get("takes") or [] if isinstance(t, dict)}
        takes = []
        for clip in meta.get("takes") or []:
            if not isinstance(clip, dict) or not isinstance(clip.get("file"), str):
                continue
            entry = {k: v for k, v in clip.items() if k not in ("nas", "size")}
            known = before.get(clip["file"])
            nas, size = self.sound(f"{folder}/takes/{clip['file']}", (known.get("nas") or "", known.get("size") or 0) if known else None)
            takes.append(dict(entry, nas=nas, size=size))
        fields["takes"] = takes
        if folder.startswith(".daily/") and "keep" in last:
            fields["keep"] = last["keep"]        # the phone's wish, never on disk
        return fields

    def read(self):
        self.retry()
        self.waiting = self.meta("pending", {})
        if not os.path.isdir(self.root):
            return {}
        seen = self.store.seen(self.col) if self.store else {}
        try:
            return self.read_all(seen)
        except ValueError:
            return None             # a file half written: next time

    def read_all(self, seen):
        found = {}
        folders = sorted(n for n in os.listdir(self.root) if not n.startswith("."))
        try:
            folders += [f".daily/{d}" for d in sorted(os.listdir(self.path(".daily"))) if self.DATE.match(d)]
        except OSError:
            pass
        for folder in folders:
            if len(folder) > 80 or not os.path.isfile(self.path(folder, "song.json")):
                continue
            try:
                meta = self.load(self.path(folder, "song.json"), {})
                with open(self.path(folder, "lyrics.txt"), encoding="utf-8") as handle:
                    text = handle.read()
            except FileNotFoundError:
                text = ""
            except (OSError, UnicodeDecodeError):
                continue
            if not isinstance(meta, dict):
                continue
            rid = self.song_rid(folder)
            found[rid] = {"fields": self.song_fields(folder, meta, text, (seen.get(rid) or ({},))[0]), "text": text}
            versions = self.path(folder, "versions")
            try:
                names = sorted(n for n in os.listdir(versions) if n.endswith(".txt") and not n.startswith("."))
            except OSError:
                names = []
            for name in names:
                stem = name[:-4]
                try:
                    with open(os.path.join(versions, name), encoding="utf-8") as handle:
                        words = handle.read()
                    at = os.path.getmtime(os.path.join(versions, name))
                except (OSError, UnicodeDecodeError):
                    continue
                info = self.load(os.path.join(versions, stem + ".json"), {})
                info = info if isinstance(info, dict) else {}
                found[self.version_rid(rid, stem)] = {"fields": {"song": rid, "name": stem, "at": info.get("at") or at,
                                                                 "why": info.get("why") or "", "text": words}, "text": None}
        ideas = self.load(self.path("ideas.json"), [])
        for idea in ideas if isinstance(ideas, list) else []:
            if isinstance(idea, dict):
                found[self.idea_rid(idea)] = {"fields": {k: idea[k] for k in self.IDEA if k in idea}, "text": None}
        log = self.load(self.path(".daily", "log.json"), {})
        for date, entry in (log.items() if isinstance(log, dict) else ()):
            if ID.match(f"log:{date}") and isinstance(entry, dict):
                found[f"log:{date}"] = {"fields": entry, "text": None}
        config = self.load(self.path(".daily", "config.json"), None)
        if isinstance(config, dict):
            found["daily-config"] = {"fields": {k: config[k] for k in ("categories", "words") if k in config}, "text": None}
        return found

    # ── sound files from the NAS ──
    def fetch(self, folder, rel, nas, size):
        """The file from the NAS unless it is here with that size; what fails
        waits in `pending` for the next read."""
        full = self.path(rel)
        try:
            if not size or os.path.getsize(full) == size:
                if os.path.isfile(full):
                    return
        except OSError:
            pass
        pending = self.meta("pending", {})
        client = self.nas()
        try:
            if client is None:
                raise OSError("no NAS")
            client.download(nas, full)
            st = os.stat(full)
            self.files[rel] = {"size": st.st_size, "mtime": st.st_mtime, "nas": nas}
            pending.pop(rel, None)
        except Exception:  # noqa: BLE001 – the NAS away: the next read tries again
            pending[rel] = {"folder": folder, "nas": nas, "size": size}
        self.set_meta("pending", pending)

    def retry(self):
        for rel, wanted in list(self.meta("pending", {}).items()):
            if not os.path.isfile(self.path(wanted.get("folder") or "-", "song.json")):
                pending = self.meta("pending", {})
                pending.pop(rel, None)
                self.set_meta("pending", pending)
                continue
            self.fetch(wanted["folder"], rel, wanted["nas"], wanted.get("size"))

    # ── writing ──
    def write_json(self, path, data):
        os.makedirs(os.path.dirname(path), exist_ok=True)
        part = os.path.join(os.path.dirname(path), f".{os.path.basename(path)}.part")
        with open(part, "w", encoding="utf-8") as handle:
            handle.write(json.dumps(data, indent=1, ensure_ascii=False))
        os.replace(part, path)

    def write_song(self, rid, folder, fields, text, last):
        """→ whether song.json or the words changed, None when it cannot be here."""
        full = self.path(folder)
        if os.path.exists(full) and not os.path.isdir(full):
            return None
        os.makedirs(full, exist_ok=True)
        try:
            old = self.load(os.path.join(full, "song.json"), {})
        except ValueError:
            old = {}
        old = old if isinstance(old, dict) else {}
        try:
            with open(os.path.join(full, "lyrics.txt"), encoding="utf-8") as handle:
                before = handle.read()
        except (OSError, UnicodeDecodeError):
            before = None
        fields = {k: v for k, v in fields.items() if not k.startswith("_")}
        new = dict(old)
        new.update({k: v for k, v in fields.items() if k not in self.DERIVED})
        timed = fields.get("timed") if isinstance(fields.get("timed"), list) else self.timed.pairs(before or "", old.get("times") or [])
        new["times"] = self.timed.align_times(timed, text)
        wanted = []
        for key, name in (("beat", "beat"), ("mix", "bounce")):
            if key not in fields:
                continue
            sound = fields[key] if isinstance(fields[key], dict) and self.safe_name(fields[key].get("name")) else None
            if sound:
                new[name] = sound["name"]
                wanted.append((sound["name"], sound))
            elif name == "beat":
                new["beat"] = ""
            else:
                new.pop("bounce", None)
        if isinstance(fields.get("takes"), list):
            clips = [{k: v for k, v in clip.items() if k not in ("nas", "size")} for clip in fields["takes"] if isinstance(clip, dict)]
            files = {clip.get("file") for clip in clips}
            synced = {t.get("file") for t in ((last or ({},))[0].get("takes") or []) if isinstance(t, dict)}
            # a take recorded here since the last round stays
            clips += [c for c in old.get("takes") or [] if isinstance(c, dict) and c.get("file") not in files | synced]
            new["takes"] = clips
            wanted += [(f"takes/{clip['file']}", clip) for clip in fields["takes"]
                       if isinstance(clip, dict) and self.safe_name(clip.get("file"))]
        changed = False
        if new != old:
            self.write_json(os.path.join(full, "song.json"), new)
            changed = True
        if before != text:
            write_in_place(os.path.join(full, "lyrics.txt"), text)
            changed = True
        for name, sound in wanted:
            if sound.get("nas"):
                self.fetch(folder, f"{folder}/{name}", sound["nas"], sound.get("size"))
        if rid.startswith("d:") and isinstance(fields.get("keep"), (int, float)):
            kept = self.meta("kept", {})
            if fields["keep"] > kept.get(rid[2:], 0):
                kept[rid[2:]] = fields["keep"]
                self.set_meta("kept", kept)
                self.keep(rid[2:])
        return changed

    def write_version(self, folder, fields, rid):
        name = fields.get("name") or rid.rpartition(":")[2]
        if not self.safe_name(name) or len(name) > 80:
            return None
        base = self.path(folder, "versions", name)
        text = str(fields.get("text") or "")
        info = {"at": fields.get("at") or 0, "why": fields.get("why") or ""}
        changed = False
        try:
            with open(base + ".txt", encoding="utf-8") as handle:
                same = handle.read() == text
        except (OSError, UnicodeDecodeError):
            same = False
        if not same:
            os.makedirs(os.path.dirname(base), exist_ok=True)
            write_in_place(base + ".txt", text)
            changed = True
        try:
            same = self.load(base + ".json", None) == info
        except ValueError:
            same = False
        if not same:
            self.write_json(base + ".json", info)
            changed = True
        return changed

    def trash_folder(self, path):
        try:
            trash(path)
        except OSError:
            away = self.path(".trash")
            os.makedirs(away, exist_ok=True)
            shutil.move(path, os.path.join(away, f"{os.path.basename(path)}-{int(time.time())}"))

    def write(self, view, seen):
        skipped = set()
        news = {"songs": [], "versions": [], "ideas": False, "daily": False}
        folders = {}
        for rid, item in sorted(view.items()):
            if not rid.startswith(("s:", "d:")):
                continue
            folder = self.folder_of(rid, item["fields"])
            if not folder:
                skipped.add(rid)
                continue
            folders[rid] = folder
            if seen.get(rid) == (item["fields"], item.get("text")) and os.path.isdir(self.path(folder)):
                continue
            changed = self.write_song(rid, folder, item["fields"], item.get("text") or "", seen.get(rid))
            if changed is None:
                skipped.add(rid)
            elif changed:
                news["songs"].append(folder)
        for rid, item in sorted(view.items()):
            if not rid.startswith("v:"):
                continue
            folder = folders.get(item["fields"].get("song"))
            changed = self.write_version(folder, item["fields"], rid) if folder else None
            if changed is None:
                skipped.add(rid)
            elif changed and folder not in news["versions"]:
                news["versions"].append(folder)
        news["ideas"] = self.write_ideas(view, seen)
        news["daily"] = self.write_log(view, seen) | self.write_config(view)
        # deleted elsewhere
        for rid, (fields, _) in sorted(seen.items()):
            if rid in view:
                continue
            if rid.startswith(("s:", "d:")):
                folder = self.folder_of(rid, fields)
                if folder and os.path.isdir(self.path(folder)):
                    self.trash_folder(self.path(folder))
                    news["songs"].append(folder)
            elif rid.startswith("v:"):
                song = fields.get("song")
                folder = folders.get(song) or self.folder_of(song or "", (seen.get(song) or ({},))[0])
                name = fields.get("name") or rid.rpartition(":")[2]
                if folder and self.safe_name(name):
                    for suffix in (".txt", ".json"):
                        try:
                            os.remove(self.path(folder, "versions", name + suffix))
                            news["versions"].append(folder)
                        except OSError:
                            pass
        if news["songs"]:
            self.export(news["songs"])
        if any(news.values()):
            write_in_place(os.path.join(self.runtime, "rhymes-sync.json"),
                           json.dumps({"at": time.time(), "songs": sorted(set(news["songs"])), "ideas": news["ideas"],
                                       "versions": sorted(set(news["versions"])), "daily": news["daily"]}))
        return skipped

    def write_ideas(self, view, seen):
        rows = {rid: item["fields"] for rid, item in view.items() if rid.startswith("i:")}
        try:
            disk = self.load(self.path("ideas.json"), [])
        except ValueError:
            return False
        disk = disk if isinstance(disk, list) else []
        if not rows and not disk and not any(rid.startswith("i:") for rid in seen):
            return False
        here = {self.idea_rid(idea): idea for idea in disk if isinstance(idea, dict)}
        out = []
        for rid, fields in rows.items():
            idea = dict(here.get(rid) or {"id": rid[2:]})
            idea.update({k: fields[k] for k in self.IDEA if k in fields})
            out.append(idea)
        # one added here since the last round stays
        out += [idea for rid, idea in here.items() if rid not in rows and rid not in seen]
        out.sort(key=lambda idea: -float(idea.get("created") or 0))
        if out == disk:
            return False
        self.write_json(self.path("ideas.json"), out)
        return True

    def write_log(self, view, seen):
        rows = {rid[4:]: {k: v for k, v in item["fields"].items() if not k.startswith("_")}
                for rid, item in view.items() if rid.startswith("log:")}
        try:
            disk = self.load(self.path(".daily", "log.json"), {})
        except ValueError:
            return False
        disk = disk if isinstance(disk, dict) else {}
        out = dict(rows)
        out.update({date: entry for date, entry in disk.items() if date not in rows and f"log:{date}" not in seen})
        if out == disk:
            return False
        self.write_json(self.path(".daily", "log.json"), dict(sorted(out.items())))
        return True

    def write_config(self, view):
        item = view.get("daily-config")
        if not item:
            return False
        try:
            disk = self.load(self.path(".daily", "config.json"), {})
        except ValueError:
            return False
        disk = disk if isinstance(disk, dict) else {}
        new = dict(disk, **{k: v for k, v in item["fields"].items() if not k.startswith("_")})
        if new == disk:
            return False
        self.write_json(self.path(".daily", "config.json"), new)
        return True

    def export(self, folders):
        """The timed words beside the music and the playlist, as the window would."""
        try:
            from pathlib import Path
            library = rhymes_module("library").Library(Path(self.root))
            for folder in folders:
                if os.path.isdir(self.path(folder)):
                    library.export(folder)
        except Exception:  # noqa: BLE001 – the player's extras only
            pass

    def conflict(self, rid, fields, text):
        """A song's words that lost on first meeting: kept as a song of their own."""
        if not rid.startswith(("s:", "d:")):
            return rid, fields
        fields = dict(fields)
        if rid.startswith("d:"):
            day = fields.pop("daily", None) or {}
            fields.pop("keep", None)
            fields["source"] = {k: day.get(k) for k in ("date", "category", "word", "video", "credit", "creditRequired", "limit", "license")}
            stem = rid[2:]
        else:
            stem = str(fields.get("folder") or rid[2:])
        stem = re.sub(r"[/\\\0]", "-", stem).lstrip(".")[:60] or "song"
        base = f"{stem}-{host()}"[:76]
        folder, n = base, 2
        while os.path.exists(self.path(folder)):
            folder, n = f"{base}-{n}", n + 1
        title = fields.get("title") or stem
        return self.song_rid(folder), dict(fields, folder=folder, title=f"{title} ({host()})")


def lyrics_root():
    """The library: PSHELL_LYRICS_DIR, else Lyrics in the XDG music folder (as library.py)."""
    return str(rhymes_module("library").ROOT)


def nas_mount():
    try:
        import config
        path = config.mount_path()
        return str(path) if os.path.isdir(path) else None
    except Exception:  # noqa: BLE001
        return None


class FileMap:
    """item → {path, size, mtime, nas} for Shelves (a file of the library →
    {size, mtime, nas} for Rhymes), kept in sync.db."""

    def __init__(self, store, col):
        self.store = store
        self.key = f"files:{col}"

    def get(self, iid):
        return (self.store.meta(self.key) or {}).get(iid)

    def __setitem__(self, iid, value):
        data = self.store.meta(self.key) or {}
        data[iid] = value
        self.store.set_meta(self.key, data)


_nas = {"client": None, "at": 0.0}


class Qtrack:
    """The collection `qtrack` (qtrack_sync.py): tracker.db's sessions as
    `s:<uid>`, each day's checks, shifts and Teamwork bookings as `d:<day>`,
    and the phone's focus sessions `f:<id>` (kept as they come; the running
    one is written to focus.json for the shell's do-not-disturb). A record
    from elsewhere goes into tracker.db unless the same thing changed here
    since the last read (then this device's change goes out next round)."""

    col = "qtrack"
    settle = 1.0

    def __init__(self, folder, store, state):
        self.folder = folder
        self.db = os.path.join(folder, "tracker.db")
        self.paths = [folder]
        self.watch_files = [self.db, self.db + "-wal"]
        self.store = store
        self.focus_path = os.path.join(state, "focus.json")

    def open(self):
        import qtrack_sync
        conn = qtrack_sync.connect(self.db)
        if not qtrack_sync.has_schema(conn):
            conn.close()
            return None
        with conn:
            qtrack_sync.ensure_uids(conn)
        return conn

    def read(self):
        import qtrack_sync
        if not os.path.exists(self.db):
            return None
        try:
            conn = self.open()
        except sqlite3.Error:
            return None             # busy: next round
        if conn is None:
            return None
        try:
            mine = qtrack_sync.snapshot(conn)
        finally:
            conn.close()
        seen = self.store.seen(self.col) if self.store else {}
        found = {}
        for rid, fields in mine.items():
            last = {k: v for k, v in (seen.get(rid) or ({},))[0].items() if not k.startswith("_")}
            merged = dict(last)
            if rid.startswith("d:"):
                # a row that went: its field becomes null (the engine only sees fields it is given)
                for name in last:
                    if name.startswith(qtrack_sync.TABLE):
                        merged[name] = None
            merged.update(fields)
            if rid.startswith("s:") and not merged.get("by"):
                merged["by"] = host()       # where it was started (the first device that sent it)
            found[rid] = {"fields": merged, "text": None}
        for rid, (fields, _) in seen.items():
            if rid in found:
                continue
            if rid.startswith("s:"):
                continue            # gone from tracker.db: deleted here
            kept = {k: v for k, v in fields.items() if not k.startswith("_")}
            if rid.startswith("d:"):
                kept = {k: (None if k.startswith(qtrack_sync.TABLE) else v) for k, v in kept.items()}
            found[rid] = {"fields": kept, "text": None}
        return found

    def write(self, view, seen):
        import qtrack_sync
        if not os.path.exists(self.db) or self.open_schema_missing():
            os.makedirs(self.folder, exist_ok=True)
            qtrack_sync.make_schema(self.db)
        conn = self.open()
        if conn is None:
            return set(view)
        try:
            with conn:
                current = qtrack_sync.snapshot(conn)
                for rid, item in view.items():
                    fields = item["fields"]
                    last = (seen.get(rid) or ({},))[0]
                    if fields == last:
                        continue
                    if rid.startswith("s:"):
                        here = current.get(rid)
                        mine = {k: last.get(k) for k in here} if here and last else None
                        if here is not None and mine is not None and here != mine:
                            continue        # changed here since the last read: that goes out
                        qtrack_sync.apply_session(conn, rid[2:], fields)
                    elif rid.startswith("d:"):
                        day = rid[2:]
                        here = current.get(rid) or {}
                        rows = qtrack_sync.day_rows(conn, day)
                        for name, value in fields.items():
                            if not name.startswith(qtrack_sync.TABLE) or last.get(name) == value:
                                continue
                            if here.get(name) != last.get(name):
                                continue
                            qtrack_sync.apply_day_field(conn, day, name, value, rows)
                for rid, (fields, _) in seen.items():
                    if rid.startswith("s:") and rid not in view:
                        here = current.get(rid)
                        if here is not None and here == {k: fields.get(k) for k in here}:
                            conn.execute("DELETE FROM sessions WHERE uid = ?", (rid[2:],))
                qtrack_sync.one_running(conn)
        finally:
            conn.close()
        self.write_focus(view)
        return set()

    def open_schema_missing(self):
        import qtrack_sync
        try:
            conn = qtrack_sync.connect(self.db)
            try:
                return not qtrack_sync.has_schema(conn)
            finally:
                conn.close()
        except sqlite3.Error:
            return False

    def write_focus(self, view):
        import qtrack_sync
        focus = qtrack_sync.focus_now({rid: item["fields"] for rid, item in view.items()})
        text = json.dumps(focus)
        try:
            with open(self.focus_path, encoding="utf-8") as handle:
                if handle.read() == text:
                    return
        except OSError:
            pass
        write_in_place(self.focus_path, text)

    def conflict(self, rid, fields, text):
        return rid, fields


class ScreenTime:
    """The collection `screentime`: this PC's seconds at the screen per day
    (`st:<host>:<day>` {device, kind, day, seconds}, the last two weeks, in
    steps of five minutes) from the shell's screentime.json; the phone and
    the other PCs write their own, which stay as they are."""

    col = "screentime"
    settle = 30
    DAYS = 14

    def __init__(self, state, store, name=None):
        self.path = os.path.join(state, "screentime.json")
        self.paths = [state]
        self.watch_files = [self.path]
        self.store = store
        self.name = name or host()

    def mine(self, rid):
        return rid.startswith(f"st:{self.name}:")

    def read(self):
        try:
            with open(self.path, encoding="utf-8") as handle:
                data = json.load(handle)
        except FileNotFoundError:
            return None
        except (OSError, ValueError):
            return None
        days = data.get("days") if isinstance(data, dict) and isinstance(data.get("days"), dict) else data
        if not isinstance(days, dict):
            return None
        found = {}
        for day in sorted((k for k in days if re.match(r"^\d{4}-\d{2}-\d{2}$", str(k))), reverse=True)[:self.DAYS]:
            entry = days[day]
            total = entry.get("total") if isinstance(entry, dict) else None
            if not isinstance(total, (int, float)):
                continue
            found[f"st:{self.name}:{day}"] = {"fields": {"device": self.name, "kind": "pc", "day": day,
                                                          "seconds": int(total) // 300 * 300}, "text": None}
        seen = self.store.seen(self.col) if self.store else {}
        for rid, (fields, _) in seen.items():
            if rid not in found:
                # another device's, or one of ours older than two weeks: left as it is
                found[rid] = {"fields": {k: v for k, v in fields.items() if not k.startswith("_")}, "text": None}
        return found

    def write(self, view, seen):
        return set()

    def conflict(self, rid, fields, text):
        return rid, fields


class Looks:
    """The collection `looks`: each PC's look (`look:<host>`, scripts/look.py
    current: wallpaper, theme, palette, motion, style branch, icons, cursor,
    colours) and `at`, when it last changed, for the phone's System app to
    show and to take over to another PC. The other devices' records are
    theirs and stay as they are."""

    col = "looks"
    settle = 10
    LOOK = os.path.join(os.path.dirname(os.path.dirname(os.path.abspath(__file__))), "look.py")

    def __init__(self, store, name=None, source=None, files=None):
        self.store = store
        self.name = name or host()
        self.source = source or self.current
        self.watch_files = files if files is not None else self.files()
        self.paths = sorted({os.path.dirname(path) for path in self.watch_files if os.path.isdir(os.path.dirname(path))})

    def rid(self):
        return f"look:{self.name}"

    def files(self):
        try:
            out = subprocess.run([sys.executable, self.LOOK, "files"], capture_output=True, text=True, timeout=10).stdout
        except (OSError, subprocess.SubprocessError):
            return []
        return [line for line in out.splitlines() if line]

    def current(self):
        try:
            out = subprocess.run([sys.executable, self.LOOK, "current"], capture_output=True, text=True, timeout=20).stdout
            data = json.loads(out)
        except (OSError, subprocess.SubprocessError, ValueError):
            return None
        return data if isinstance(data, dict) else None

    def read(self):
        look = self.source()
        if not look:
            return None
        seen = self.store.seen(self.col) if self.store else {}
        found = {}
        for rid, (fields, _) in seen.items():
            found[rid] = {"fields": {k: v for k, v in fields.items() if not k.startswith("_")}, "text": None}
        fields = dict(look, device=self.name)
        before = found.get(self.rid(), {}).get("fields", {})
        same = {k: v for k, v in before.items() if k != "at"} == fields
        # only a change of the look moves `at`
        fields["at"] = before.get("at") if same and before.get("at") else int(time.time() * 1000)
        found[self.rid()] = {"fields": fields, "text": None}
        return found

    def write(self, view, seen):
        return set()

    def conflict(self, rid, fields, text):
        return rid, fields


class Mirror:
    """A collection this PC only keeps a copy of (`<state>/sync/<col>.json`,
    written when it changed, `photo` fields left out). Nothing is read from
    files: what this PC writes there goes straight to pcore (foodai.py)."""

    paths = ()
    watch_files = ()
    deletes = False

    def __init__(self, col, state, scope="user"):
        self.col = col
        self.scope = scope
        self.path = os.path.join(state, "sync", f"{col}.json")

    def read(self):
        return None

    def write(self, view, seen):
        copy = {rid: {k: v for k, v in item["fields"].items() if k != "photo"} for rid, item in view.items()}
        os.makedirs(os.path.dirname(self.path), exist_ok=True)
        temp = self.path + ".tmp"
        with open(temp, "w", encoding="utf-8") as handle:
            json.dump(copy, handle, ensure_ascii=False)
        os.replace(temp, self.path)
        return set()

    def conflict(self, rid, fields, text):
        return rid, fields


def word_id(word):
    """`d:<hash>` of a word looked up, the same on the phone (Words app)"""
    return "d:" + hashlib.sha1(str(word).strip().lower().encode()).hexdigest()[:16]


def translation_id(text, target):
    """`t:<hash>` of a text and the language it went to, the same on the phone"""
    return "t:" + hashlib.sha1(f"{str(text).strip().lower()}\n{target}".encode()).hexdigest()[:16]


class Words:
    """The collection `words`: the history of the launcher's dictionary (>d,
    dictionary.json `history`: word, lang, gloss, at) as `d:<hash>` and of its
    translator (>t, translations.json `history`: text, result, source, target,
    at) as `t:<hash>`, shared with the phone's Words app. The services keep
    the newest 100 of each; what falls out goes everywhere."""

    col = "words"
    LIMIT = 100

    def __init__(self, state):
        self.dictionary = os.path.join(state, "dictionary.json")
        self.translations = os.path.join(state, "translations.json")
        self.paths = [state]
        self.watch_files = [self.dictionary, self.translations]

    @staticmethod
    def load(path):
        """the file's data; {} when it is not there, None when half written"""
        try:
            with open(path, encoding="utf-8") as handle:
                data = json.load(handle)
        except FileNotFoundError:
            return {}
        except (OSError, ValueError):
            return None
        return data if isinstance(data, dict) else {}

    @staticmethod
    def number(value):
        return int(value) if isinstance(value, (int, float)) and not isinstance(value, bool) else 0

    def read(self):
        looked, translated = self.load(self.dictionary), self.load(self.translations)
        if looked is None or translated is None:
            return None
        found = {}
        for item in looked.get("history") or []:
            word = str(item.get("word") or "").strip() if isinstance(item, dict) else ""
            if word and word_id(word) not in found:
                found[word_id(word)] = {"fields": {"kind": "d", "word": word, "lang": str(item.get("lang") or ""),
                                                   "gloss": str(item.get("gloss") or ""), "at": self.number(item.get("at"))}, "text": None}
        for item in translated.get("history") or []:
            text = str(item.get("text") or "").strip() if isinstance(item, dict) else ""
            target = str(item.get("target") or "") if text else ""
            if text and translation_id(text, target) not in found:
                found[translation_id(text, target)] = {"fields": {"kind": "t", "text": text, "result": str(item.get("result") or ""),
                                                                  "source": str(item.get("source") or ""), "target": target,
                                                                  "at": self.number(item.get("at"))}, "text": None}
        return found

    def write(self, view, seen):
        def newest(kind):
            items = [item["fields"] for rid, item in view.items() if item["fields"].get("kind") == kind]
            return sorted(items, key=lambda f: -self.number(f.get("at")))

        looked = self.load(self.dictionary) or {}
        history = [{"word": f.get("word", ""), "lang": f.get("lang", ""), "gloss": f.get("gloss", ""), "at": self.number(f.get("at"))}
                   for f in newest("d") if f.get("word")]
        recent = []
        for item in history:
            if len(recent) < 8 and item["word"].lower() not in (w.lower() for w in recent):
                recent.append(item["word"])
        self.put(self.dictionary, dict(looked, recent=recent, history=history))
        translated = self.load(self.translations) or {}
        history = [{"text": f.get("text", ""), "result": f.get("result", ""), "source": f.get("source", ""), "target": f.get("target", ""),
                    "at": self.number(f.get("at"))} for f in newest("t") if f.get("text")]
        self.put(self.translations, dict(translated, history=history))
        return set()

    @staticmethod
    def put(path, data):
        """only when it differs: the services watch the files"""
        text = json.dumps(data, indent=2, ensure_ascii=False)
        try:
            with open(path, encoding="utf-8") as handle:
                if handle.read() == text:
                    return
        except OSError:
            pass
        write_in_place(path, text)

    def conflict(self, rid, fields, text):
        return rid, fields


def found_id(title, artist):
    """`f:<hash>` of a recognized song, the same on the phone (Music app)"""
    return "f:" + hashlib.sha1(f"{str(title).strip().lower()}\n{str(artist).strip().lower()}".encode()).hexdigest()[:16]


def playlists_root(home):
    override = os.environ.get("PSHELL_PLAYLISTS_DIR")
    if override:
        return os.path.expanduser(override)
    return os.path.join(home, "Music", "Playlists")


def mount_folder():
    """Where the NAS is mounted (or would be): playlists name songs below it."""
    try:
        import config
        return str(config.mount_path())
    except Exception:  # noqa: BLE001
        return os.path.expanduser("~/NAS")


class Music:
    """The collection `music` (docs/music-app.md), shared with the Music app:

    - `p:<id>` a playlist {kind: "p", name, songs: [NAS paths]} as
      `<name>.m3u8` in ~/Music/Playlists, the songs as paths below the NAS
      mount, so the desktop player opens it as it is. `#PSHELL:<id>` keeps
      the id; a playlist made here without one is `p:<hash of its file name>`.
      Lines that are not below the mount stay in the file, here only.
      A file deleted here deletes the playlist everywhere, and the other way.
    - `f:<hash>` a recognized song {kind: "f", title, artist, album, cover,
      at (ms), where, path}: the PC's song.json (song_detect.py) goes out
      once per song found; the phone's come from its microphone. They are
      never deleted here.

    lyrics.json holds only whether the media panel's lyrics are folded out,
    which stays each device's.
    """

    col = "music"

    def __init__(self, folder, state, store=None, mount=mount_folder):
        self.folder = folder
        self.song = os.path.join(state, "song.json")
        self.store = store
        self.mount = mount
        self.paths = [folder, state]
        self.watch_files = [self.song]

    def mount_root(self):
        return os.path.abspath(os.path.expanduser(self.mount() if callable(self.mount) else self.mount))

    def to_nas(self, line):
        path = line
        if path.startswith("file://"):
            from urllib.parse import unquote
            path = unquote(path[7:])
        if not os.path.isabs(path):
            path = os.path.join(self.folder, path)
        path = os.path.abspath(path)
        root = self.mount_root()
        if path.startswith(root + os.sep):
            return "/" + os.path.relpath(path, root)
        return None

    def parse(self, path):
        """(id or None, name, NAS paths, the other lines)"""
        rid, name, songs, other = None, os.path.splitext(os.path.basename(path))[0], [], []
        with open(path, encoding="utf-8", errors="replace") as handle:
            for raw in handle.read().splitlines():
                line = raw.strip()
                if line.startswith("#PSHELL:"):
                    rid = line[8:].strip() if ID.match(line[8:].strip()) else None
                elif line.startswith("#PLAYLIST:"):
                    name = line[10:].strip() or name
                elif line and not line.startswith("#"):
                    nas = self.to_nas(line)
                    if nas:
                        songs.append(nas)
                    else:
                        other.append(line)
        return rid, name, songs, other

    def files(self):
        """{id: (file, name, songs, other)} of the playlists here."""
        out = {}
        try:
            names = sorted(os.listdir(self.folder))
        except OSError:
            return out
        for name in names:
            if not name.lower().endswith(".m3u8") or name.startswith("."):
                continue
            full = os.path.join(self.folder, name)
            try:
                rid, title, songs, other = self.parse(full)
            except OSError:
                continue
            rid = rid or "p:" + hashlib.sha1(name.encode()).hexdigest()[:12]
            out.setdefault(rid, (full, title, songs, other))
        return out

    def read(self):
        found = {}
        for rid, (_, name, songs, _) in self.files().items():
            found[rid] = {"fields": {"kind": "p", "name": name, "songs": songs}, "text": None}
        seen = self.store.seen(self.col) if self.store else {}
        for rid, (fields, _) in seen.items():
            if rid.startswith("f:"):
                found[rid] = {"fields": {k: v for k, v in fields.items() if not k.startswith("_")}, "text": None}
        song = self.load_song()
        if song:
            rid = found_id(song["title"], song.get("artist", ""))
            mark = [rid, song.get("at")]
            told = self.store.meta("music:found") if self.store else None
            if rid not in found and told != mark:
                found[rid] = {"fields": {"kind": "f", "title": song["title"], "artist": str(song.get("artist") or ""),
                                         "album": str(song.get("album") or ""), "cover": str(song.get("cover") or ""),
                                         "at": song.get("at") or 0, "where": host(), "path": ""}, "text": None}
            if self.store:
                self.store.set_meta("music:found", mark)
        return found

    def load_song(self):
        try:
            with open(self.song, encoding="utf-8") as handle:
                data = json.load(handle)
            at = int(os.path.getmtime(self.song) * 1000)
        except (OSError, ValueError):
            return None
        if not isinstance(data, dict) or not str(data.get("title") or "").strip():
            return None
        return dict(data, title=str(data["title"]).strip(), at=at)

    def render(self, rid, fields, other):
        root = self.mount_root()
        lines = ["#EXTM3U", f"#PLAYLIST:{fields.get('name') or 'Playlist'}", f"#PSHELL:{rid}"]
        for song in fields.get("songs") or []:
            if isinstance(song, str) and song.startswith("/") and "\0" not in song and "/../" not in song + "/":
                lines.append(root + song)
        return "\n".join(lines + list(other)) + "\n"

    def safe(self, name):
        cleaned = re.sub(r"\s+", " ", re.sub(r'[\\/:*?"<>|\x00-\x1f]+', " ", str(name or ""))).strip(" .") or "Playlist"
        return cleaned[:120]

    def write(self, view, seen):
        here = self.files()
        wanted = {rid: item["fields"] for rid, item in view.items() if item["fields"].get("kind") == "p"}
        if not wanted and not here:
            return set()
        os.makedirs(self.folder, exist_ok=True)
        used = set()
        for rid, fields in sorted(wanted.items(), key=lambda item: str(item[1].get("name") or "")):
            old = here.get(rid)
            base = self.safe(fields.get("name"))
            target = os.path.join(self.folder, base + ".m3u8")
            number = 2
            while target in used or (os.path.exists(target) and (not old or os.path.abspath(old[0]) != target)):
                target = os.path.join(self.folder, f"{base} ({number}).m3u8")
                number += 1
            used.add(target)
            text = self.render(rid, fields, old[3] if old else [])
            if old and os.path.abspath(old[0]) != target:
                os.replace(old[0], target)
            try:
                with open(target, encoding="utf-8") as handle:
                    if handle.read() == text:
                        continue
            except OSError:
                pass
            write_in_place(target, text)
        for rid, (full, _, _, _) in here.items():
            if rid not in wanted and rid in seen:
                trash(full)
        return set()

    def conflict(self, rid, fields, text):
        return rid, fields


def ai_names(name):
    """(provider, model) of a launcher model name: claude/<alias>, codex/<model|default>, else Ollama's"""
    name = str(name or "")
    for provider in ("claude", "codex"):
        if name.startswith(provider + "/"):
            model = name[len(provider) + 1:]
            return provider, "" if provider == "codex" and model == "default" else model
    return "ollama", name


def launcher_model(provider, model):
    if provider in ("claude", "codex"):
        return f"{provider}/{model or 'default'}"
    return str(model or "")


def escaped_length(fields):
    return len(json.dumps(fields, separators=(",", ":")))


def fit(fields, limit=60000):
    """Cuts the longest text of a message record (content, thinking, an
    attachment) by a fifth until its JSON – as pcore measures it – fits."""
    while escaped_length(fields) > limit:
        texts = [("content", None), ("thinking", None)] + [("attachments", i) for i in range(len(fields.get("attachments") or []))]

        def length(key):
            name, index = key
            return len(fields[name][index]["content"]) if index is not None else len(fields.get(name) or "")
        longest = max(texts, key=length)
        size = length(longest)
        if size <= 1:
            break
        name, index = longest
        if index is None:
            fields[name] = fields[name][:size * 4 // 5] + "…"
        else:
            fields[name][index] = dict(fields[name][index], content=fields[name][index]["content"][:size * 4 // 5] + "…")
    return fields


def cut(text, limit):
    text = str(text or "")
    return text if len(text) <= limit else text[:limit] + "…"


class Chats:
    """The collection `chats` (docs/chat-app.md): the launcher's AI chats
    (launcher-ai-state.json `chats`, core/services/AiChat.qml) as `c:<chat>`
    and one `m:<chat>:<message>` per message, shared with the phone's AI
    Chat app and every other PC; and the default model for other apps
    (`default`) as ai-default.json, which AiActions.qml, todos/classify.py
    and messages/assist.py read. Pictures stay where they were attached; an
    answer that is still coming is not sent."""

    col = "chats"
    LIMIT = 100
    TEXT = 30000
    THINKING = 8000

    def __init__(self, state, here=None):
        self.file = os.path.join(state, "launcher-ai-state.json")
        self.default_file = os.path.join(state, "ai-default.json")
        self.paths = [state]
        self.watch_files = [self.file, self.default_file]
        self.here = here or host()

    load = staticmethod(Words.load)
    number = staticmethod(Words.number)
    put = staticmethod(Words.put)

    def chat_fields(self, chat):
        provider, model = ai_names(chat.get("model"))
        return {"kind": "chat", "title": str(chat.get("title") or ""), "provider": provider, "model": model,
                "pc": str(chat.get("pc") or self.here), "thinking": bool(chat.get("thinkingEnabled")),
                "short": bool(chat.get("shortResponseEnabled")), "created": self.number(chat.get("createdAt")),
                "updated": self.number(chat.get("updatedAt"))}

    def message_fields(self, cid, seq, message, chat_fields):
        provider, model = ai_names(message.get("model")) if message.get("model") else (chat_fields["provider"], chat_fields["model"])
        attachments = []
        for attachment in message.get("attachments") or []:
            if isinstance(attachment, dict):
                kind = str(attachment.get("kind") or "text")
                attachments.append({"name": str(attachment.get("name") or "file"), "kind": kind,
                                    "content": "" if kind == "image" else cut(attachment.get("content"), self.TEXT)})
        fields = {"kind": "msg", "chat": cid, "seq": seq, "role": str(message.get("role") or "user"),
                  "content": cut(message.get("content"), self.TEXT), "thinking": cut(message.get("thinking"), self.THINKING),
                  "provider": provider, "model": model, "at": self.number(message.get("at")), "attachments": attachments}
        if message.get("thought"):
            # seconds the phone saw it think ("Thought for 4 s"), kept for it
            fields["thought"] = self.number(message.get("thought"))
        return fit(fields)

    @staticmethod
    def message_id(cid, seq, message):
        rid = f"m:{cid}:{message.get('id') or ''}"
        return rid if message.get("id") and ID.match(rid) else f"m:{cid}:i{seq}"

    def read(self):
        data, chosen = self.load(self.file), self.load(self.default_file)
        if data is None or chosen is None:
            return None
        found = {}
        for chat in data.get("chats") or []:
            cid = str(chat.get("id") or "") if isinstance(chat, dict) else ""
            if not cid or not ID.match(f"m:{cid}:assistant-0000000000000-000000"):
                continue
            fields = self.chat_fields(chat)
            found[f"c:{cid}"] = {"fields": fields, "text": None}
            for seq, message in enumerate(chat.get("messages") or []):
                if not isinstance(message, dict) or message.get("streaming"):
                    break
                if message.get("role") not in ("user", "assistant"):
                    continue
                found[self.message_id(cid, seq, message)] = {"fields": self.message_fields(cid, seq, message, fields), "text": None}
        if isinstance(chosen.get("default"), dict) and chosen["default"].get("provider"):
            first, second = chosen["default"], chosen.get("fallback") if isinstance(chosen.get("fallback"), dict) else {}
            found["default"] = {"fields": {"kind": "default", "provider": str(first.get("provider") or ""), "model": str(first.get("model") or ""),
                                           "pc": str(first.get("pc") or ""), "fbProvider": str(second.get("provider") or ""),
                                           "fbModel": str(second.get("model") or ""), "fbPc": str(second.get("pc") or ""),
                                           "at": self.number(chosen.get("at"))}, "text": None}
        return found

    def attachment(self, old, given):
        if isinstance(old, dict) and old.get("name") == given.get("name") and old.get("kind") == given.get("kind"):
            if given["kind"] == "image" or str(old.get("content") or "").startswith(given["content"].rstrip("…")):
                return old
        content = str(given.get("content") or "")
        digest = hashlib.sha1(f"{given.get('name')}\n{content}".encode()).hexdigest()[:12]
        return {"id": f"attachment-{digest}", "path": "", "name": given.get("name") or "file",
                "mimeType": "", "size": len(content), "kind": given.get("kind") or "text", "status": "ready" if content else "unavailable",
                "content": content, "data": "", "source": "sync"}

    def write(self, view, seen):
        data = self.load(self.file)
        if data is None:
            return set(view)
        local = {str(chat.get("id")): chat for chat in data.get("chats") or [] if isinstance(chat, dict) and chat.get("id")}
        chats, messages, chosen = {}, {}, None
        for rid, item in view.items():
            fields = item["fields"]
            if rid.startswith("c:") and fields.get("kind") == "chat":
                chats[rid[2:]] = fields
            elif rid.startswith("m:") and fields.get("kind") == "msg":
                messages.setdefault(str(fields.get("chat") or rid.split(":")[1]), []).append((rid, fields))
            elif rid == "default" and fields.get("kind") == "default":
                chosen = fields
        known = {rid[2:] for rid in seen if rid.startswith("c:")}
        result = []
        for cid, fields in chats.items():
            old = local.get(cid) or {}
            if any(isinstance(m, dict) and m.get("streaming") for m in old.get("messages") or []) \
                    or self.number(old.get("updatedAt")) > self.number(fields.get("updated")):
                # answering now, or changed here after the round began: the launcher's stays
                result.append(old)
                continue
            before = {self.message_id(cid, seq, m): m for seq, m in enumerate(old.get("messages") or []) if isinstance(m, dict)}
            listed = []
            for rid, message in sorted(messages.get(cid, []), key=lambda pair: (self.number(pair[1].get("seq")), pair[0])):
                prev = before.get(rid) or {}
                had = [a for a in prev.get("attachments") or [] if isinstance(a, dict)]
                given = [a for a in message.get("attachments") or [] if isinstance(a, dict)]
                attachments = [self.attachment(had[i] if i < len(had) else None, a) for i, a in enumerate(given)]
                entry = dict(prev)
                entry.update({"id": rid.split(":", 2)[2], "role": message.get("role") or "user", "content": str(message.get("content") or ""),
                              "thinking": str(message.get("thinking") or ""), "attachments": attachments, "streaming": False})
                if message.get("role") == "assistant":
                    entry["model"] = launcher_model(message.get("provider") or fields.get("provider"), message.get("model"))
                if message.get("at"):
                    entry["at"] = self.number(message.get("at"))
                if message.get("thought"):
                    entry["thought"] = self.number(message.get("thought"))
                listed.append(entry)
            chat = dict(old)
            chat.update({"id": cid, "title": str(fields.get("title") or ""), "model": launcher_model(fields.get("provider"), fields.get("model")),
                         "pc": str(fields.get("pc") or ""), "thinkingEnabled": bool(fields.get("thinking")),
                         "shortResponseEnabled": bool(fields.get("short")), "createdAt": self.number(fields.get("created")),
                         "updatedAt": self.number(fields.get("updated")), "messages": listed})
            result.append(chat)
        # made here while the round ran: not gone, just not taken in yet
        for cid, chat in local.items():
            if cid not in chats and cid not in known:
                result.append(chat)
        result.sort(key=lambda chat: -self.number(chat.get("updatedAt")))
        self.put(self.file, dict(data, chats=result[:self.LIMIT]))
        if chosen is not None:
            doc = {"default": {"provider": chosen.get("provider", ""), "model": chosen.get("model", ""), "pc": chosen.get("pc", "")},
                   "fallback": {"provider": chosen.get("fbProvider", ""), "model": chosen.get("fbModel", ""), "pc": chosen.get("fbPc", "")}
                   if chosen.get("fbProvider") else None, "at": self.number(chosen.get("at"))}
            self.put(self.default_file, doc)
        return set()

    def conflict(self, rid, fields, text):
        return rid, fields


def short_id(prefix, key):
    """`<prefix>:<hash>` of a key that may hold any character (a chat id)"""
    return f"{prefix}:" + hashlib.sha1(str(key).encode()).hexdigest()[:20]


def html_text(markup):
    """the words of a draft's HTML, a line per paragraph"""
    import html as htmlmod
    text = re.sub(r"<br\s*/?>|</(?:p|div|li|tr)>", "\n", str(markup or ""), flags=re.I)
    text = htmlmod.unescape(re.sub(r"<[^>]+>", "", text))
    return re.sub(r"\n{3,}", "\n\n", text).strip()


def text_html(text):
    """a draft written on the phone as the panel's HTML"""
    import html as htmlmod
    return "".join(f"<p>{htmlmod.escape(line) or '<br>'}</p>" for line in str(text or "").split("\n"))


class JsonFile:
    """a JSON object in a file, read and written whole"""

    def __init__(self, path):
        self.path = path

    def load(self):
        """the data; {} when it is not there, None when half written"""
        try:
            with open(self.path, encoding="utf-8") as handle:
                data = json.load(handle)
        except FileNotFoundError:
            return {}
        except (OSError, ValueError):
            return None
        return data

    def put(self, data):
        """only when it differs: the services watch the files"""
        text = json.dumps(data, indent="\t", ensure_ascii=False) + "\n"
        try:
            with open(self.path, encoding="utf-8") as handle:
                if handle.read() == text:
                    return
        except OSError:
            pass
        os.makedirs(os.path.dirname(self.path), exist_ok=True)
        write_in_place(self.path, text)


class MailShared:
    """The collection `mail`: what the Messages panel keeps in mail-shared.json
    and the Messages app on the phone shares (docs/messages-app.md):

    - `z:<hash>` {kind: "snooze", chat, until}: a chat put away until `until` (ms)
    - `d:<hash>` {kind: "draft", key, account, to, cc, bcc, subject, text, html, at}:
      what is written in a chat (`key`: its id, or "new"); attached files stay here
    - `n:<hash>` {kind: "notify", account, level}: important | all | never

    Mail.qml watches the file; the mails stay in the mailboxes."""

    col = "mail"

    def __init__(self, state):
        self.file = JsonFile(os.path.join(state, "mail-shared.json"))
        self.paths = [state]
        self.watch_files = [self.file.path]

    @staticmethod
    def addresses(value):
        return [str(entry) for entry in value] if isinstance(value, list) else []

    def read(self):
        data = self.file.load()
        if data is None:
            return None
        if not isinstance(data, dict):
            data = {}
        found = {}
        for chat, until in (data.get("snoozed") or {}).items():
            if isinstance(until, (int, float)) and not isinstance(until, bool):
                found[short_id("z", chat)] = {"fields": {"kind": "snooze", "chat": str(chat), "until": int(until)}, "text": None}
        for key, draft in (data.get("drafts") or {}).items():
            if not isinstance(draft, dict):
                continue
            markup = str(draft.get("html") or "")
            text = str(draft["text"]) if isinstance(draft.get("text"), str) else html_text(markup)
            found[short_id("d", key)] = {"fields": {
                "kind": "draft", "key": str(key), "account": str(draft.get("account") or ""),
                "to": self.addresses(draft.get("to")), "cc": self.addresses(draft.get("cc")), "bcc": self.addresses(draft.get("bcc")),
                "subject": str(draft.get("subject") or ""), "text": text[:20000], "html": markup[:40000],
                "at": int(draft.get("at") or 0) if isinstance(draft.get("at"), (int, float)) else 0}, "text": None}
        for account, level in (data.get("notify") or {}).items():
            if level in ("important", "all", "never"):
                found[short_id("n", account)] = {"fields": {"kind": "notify", "account": str(account), "level": level}, "text": None}
        return found

    def write(self, view, seen):
        data = self.file.load()
        if not isinstance(data, dict):
            data = {}
        before = data.get("drafts") or {}
        snoozed, drafts, notify = {}, {}, {}
        for item in view.values():
            f = item["fields"]
            if f.get("kind") == "snooze" and f.get("chat"):
                snoozed[f["chat"]] = int(f.get("until") or 0)
            elif f.get("kind") == "draft" and f.get("key"):
                old = before.get(f["key"]) if isinstance(before.get(f["key"]), dict) else {}
                text = str(f.get("text") or "")
                # written on the phone: as HTML for the panel's editor; what was written here stays as it is
                markup = str(f.get("html") or "") or text_html(text)
                if old.get("html") and html_text(old["html"]) == text and not f.get("html"):
                    markup = old["html"]
                draft = {"html": markup, "files": old.get("files") or [], "text": text}
                for key in ("to", "cc", "bcc"):
                    if f.get(key):
                        draft[key] = list(f[key])
                for key in ("subject", "account"):
                    if f.get(key):
                        draft[key] = f[key]
                if f.get("at"):
                    draft["at"] = f["at"]
                drafts[f["key"]] = draft
            elif f.get("kind") == "notify" and f.get("account") and f.get("level") in ("important", "all", "never"):
                notify[f["account"]] = f["level"]
        self.file.put(dict(data, snoozed=snoozed, drafts=drafts, notify=notify))
        return set()

    def conflict(self, rid, fields, text):
        return rid, fields


class Customers:
    """The collection `customers`: customers.json of Customers.qml, `c:<id>`
    {name, account, people, declined}, shared with the Messages app."""

    col = "customers"

    def __init__(self, state):
        self.file = JsonFile(os.path.join(state, "customers.json"))
        self.paths = [state]
        self.watch_files = [self.file.path]

    @staticmethod
    def rid(ident):
        ident = str(ident)
        return "c:" + ident if ID.match("c:" + ident) else short_id("c", ident)

    def read(self):
        data = self.file.load()
        if data is None:
            return None
        found = {}
        for customer in data if isinstance(data, list) else []:
            if not isinstance(customer, dict) or not customer.get("id") or not isinstance(customer.get("people"), list):
                continue
            found[self.rid(customer["id"])] = {"fields": {
                "id": str(customer["id"]), "name": str(customer.get("name") or ""), "account": str(customer.get("account") or ""),
                "people": sorted({str(email).lower() for email in customer["people"]}),
                "declined": sorted({str(email).lower() for email in customer.get("declined") or []})}, "text": None}
        return found

    def write(self, view, seen):
        data = self.file.load()
        old = {str(c.get("id")): c for c in data if isinstance(c, dict)} if isinstance(data, list) else {}
        out = []
        for rid, item in sorted(view.items(), key=lambda pair: str(pair[1]["fields"].get("name") or "").lower()):
            f = item["fields"]
            ident = str(f.get("id") or rid.split(":", 1)[1])
            customer = dict(old.get(ident) or {})
            customer.update(id=ident, name=str(f.get("name") or ""), account=str(f.get("account") or ""),
                            people=list(f.get("people") or []), declined=list(f.get("declined") or []))
            if not customer["account"]:
                customer.pop("account")
            if not customer["declined"]:
                customer.pop("declined")
            out.append(customer)
        # the order the panel had stays; new ones at the end
        order = {ident: index for index, ident in enumerate(old)}
        out.sort(key=lambda c: order.get(c["id"], len(order)))
        self.file.put(out)
        return set()

    def conflict(self, rid, fields, text):
        return rid, fields


def _sane_night(night, today):
    """the phone daemon's rule (pshell_phone/health.py sane_night)"""
    if not isinstance(night, dict) or not isinstance(night.get("date"), str):
        return False
    try:
        total = float(night.get("total") or 0)
        bed, wake = int(night.get("bed") or 0), int(night.get("wake") or 0)
    except (TypeError, ValueError):
        return False
    if not 0 < total < 1440 or not 0 < wake - bed <= 24 * 3600:
        return False
    return night["date"] <= today and night["date"] == time.strftime("%Y-%m-%d", time.localtime(wake))


def _sane_workout(workout, today):
    """the phone daemon's rule (pshell_phone/health.py sane_workout)"""
    if not isinstance(workout, dict) or not isinstance(workout.get("date"), str):
        return False
    try:
        start, end = int(workout.get("start") or 0), int(workout.get("end") or 0)
    except (TypeError, ValueError):
        return False
    if start <= 0 or not 0 < end - start <= 24 * 3600:
        return False
    return workout["date"] <= today and workout["date"] == time.strftime("%Y-%m-%d", time.localtime(start))


def phone_health_add(days, nights, workouts=None):
    """Hands days, nights and workouts to the phone daemon (`health add`), which
    keeps the watch's history for >watch; quietly nothing when it does not run."""
    import socket as _socket
    path = os.path.join(os.environ.get("XDG_RUNTIME_DIR") or f"/run/user/{os.getuid()}", "pshell", "phone.sock")
    try:
        with _socket.socket(_socket.AF_UNIX) as sock:
            sock.settimeout(5)
            sock.connect(path)
            handle = sock.makefile("rw")
            handle.write(json.dumps({"type": "hello", "role": "cli"}) + "\n")
            handle.write(json.dumps({"type": "call", "id": "h1", "topic": "health", "action": "add",
                                     "args": {"days": days, "nights": nights, "workouts": workouts or []}, "timeout": 10}) + "\n")
            handle.flush()
            for line in handle:
                message = json.loads(line)
                if message.get("type") == "result" and message.get("id") == "h1":
                    return bool(message.get("ok"))
    except (OSError, ValueError):
        pass
    return False


class Health:
    """The collection `health` (docs/health-app.md), shared with the Health app:

    - `day:<device>:<date>` {device, kind, date, ml, glasses, screen, breaks,
      pressure?}: what Breaks.qml counted that day (breaks.json, 60 days);
      the phone and the other PCs write their own, which stay as they are.
    - `h:<at ms>` a headache {id, at, date, device, strength 0–5, where,
      taken, ml, screen, sinceMove, hPa, change3h}: logged here or on the
      phone, kept in breaks.json days[date].headaches (with the id).
    - `wd:<date>`, `wn:<date>`: the watch's days and nights as the phone
      daemon keeps them (phone/watch-health.json); whichever device fetched
      them, the newer `at` wins, and what comes in goes to the daemon.
    - `wo:<start>`: the watch's workouts by their start (epoch seconds), the
      same way.
    """

    col = "health"
    settle = 20
    DAYS = 60
    deletes = False   # a headache the shell lost in a race is put back, never deleted everywhere

    def __init__(self, state, store, name=None, add=None):
        self.breaks = os.path.join(state, "breaks.json")
        self.watch = os.path.join(state, "phone", "watch-health.json")
        self.paths = [state, os.path.join(state, "phone")]
        self.watch_files = [self.breaks, self.watch]
        self.store = store
        self.name = name or host()
        self.add = add or phone_health_add

    @staticmethod
    def load(path):
        try:
            with open(path, encoding="utf-8") as handle:
                data = json.load(handle)
        except FileNotFoundError:
            return {}
        except (OSError, ValueError):
            return None
        return data if isinstance(data, dict) else {}

    @staticmethod
    def number(value):
        return value if isinstance(value, (int, float)) and not isinstance(value, bool) else 0

    def headache(self, entry, day):
        at = int(self.number(entry.get("at")))
        fields = {k: v for k, v in entry.items() if not str(k).startswith("_")}
        fields.update({
            "id": str(entry.get("id") or f"h:{at}"), "at": at, "date": str(entry.get("date") or day),
            "device": str(entry.get("device") or self.name),
            "strength": max(0, min(5, int(self.number(entry.get("strength"))))),
            "where": [str(w) for w in entry.get("where") or [] if isinstance(w, str)],
            "taken": [str(w) for w in entry.get("taken") or [] if isinstance(w, str)],
        })
        return fields

    @staticmethod
    def at_of(fields, night):
        value = fields.get("at") if isinstance(fields, dict) else None
        if not isinstance(value, (int, float)) and night and isinstance(fields, dict):
            value = fields.get("wake")
        return value if isinstance(value, (int, float)) else 0

    def read(self):
        data = self.load(self.breaks)
        watch = self.load(self.watch)
        if data is None or watch is None:
            return None
        seen = self.store.seen(self.col) if self.store else {}
        found = {}
        days = data.get("days") if isinstance(data.get("days"), dict) else {}
        for day in sorted((k for k in days if re.match(r"^\d{4}-\d{2}-\d{2}$", str(k))), reverse=True):
            entry = days[day] if isinstance(days[day], dict) else {}
            if len([r for r in found if r.startswith("day:")]) < self.DAYS:
                fields = {"device": self.name, "kind": "pc", "date": day, "ml": int(self.number(entry.get("ml"))),
                          "glasses": int(self.number(entry.get("glasses"))), "screen": int(self.number(entry.get("screen"))),
                          "breaks": int(self.number(entry.get("breaks")))}
                if isinstance(entry.get("pressure"), dict):
                    fields["pressure"] = {"mean": self.number(entry["pressure"].get("mean")), "swing": self.number(entry["pressure"].get("swing"))}
                found[f"day:{self.name}:{day}"] = {"fields": fields, "text": None}
            for headache in entry.get("headaches") or []:
                if isinstance(headache, dict) and self.number(headache.get("at")):
                    fields = self.headache(headache, day)
                    found[fields["id"]] = {"fields": fields, "text": None}
        lost = []
        for rid, (fields, _) in seen.items():
            if rid in found or rid.startswith(("wd:", "wn:", "wo:")):
                continue
            clean = {k: v for k, v in fields.items() if not k.startswith("_")}
            if rid.startswith("h:"):
                lost.append(clean)
            found[rid] = {"fields": clean, "text": None}
        if lost:
            # written here before and overwritten by the shell meanwhile: back in
            self.put_headaches(data, lost, [])
        today = time.strftime("%Y-%m-%d")
        for kind, prefix, night in (("days", "wd:", False), ("nights", "wn:", True), ("workouts", "wo:", False)):
            items = watch.get(kind) if isinstance(watch.get(kind), dict) else {}
            for key, item in items.items():
                if kind == "workouts":
                    if not _sane_workout(item, today) or str(key) != str(item.get("start")):
                        continue
                elif not isinstance(item, dict) or str(key) > today or (night and not _sane_night(item, today)):
                    continue
                rid = prefix + str(key)
                before = seen.get(rid)
                if before is None or self.at_of(item, night) > self.at_of(before[0], night):
                    found[rid] = {"fields": dict(item), "text": None}
            for rid, (fields, _) in seen.items():
                if rid.startswith(prefix) and rid not in found:
                    found[rid] = {"fields": {k: v for k, v in fields.items() if not k.startswith("_")}, "text": None}
        return found

    def put_headaches(self, data, upserts, removed):
        days = dict(data.get("days") or {})
        changed = False
        gone = set(removed)
        for key in list(days):
            entry = days[key]
            if not isinstance(entry, dict):
                continue
            kept = [h for h in entry.get("headaches") or [] if not (isinstance(h, dict) and str(h.get("id") or f"h:{int(self.number(h.get('at')))}") in gone)]
            if len(kept) != len(entry.get("headaches") or []):
                days[key] = dict(entry, headaches=kept)
                changed = True
        for fields in upserts:
            day = str(fields.get("date") or time.strftime("%Y-%m-%d", time.localtime(self.number(fields.get("at")) / 1000)))
            entry = dict(days.get(day) or {"ml": 0, "glasses": 0, "screen": 0, "breaks": 0, "headaches": []})
            listed = list(entry.get("headaches") or [])
            index = next((i for i, h in enumerate(listed) if isinstance(h, dict)
                          and str(h.get("id") or f"h:{int(self.number(h.get('at')))}") == fields["id"]), None)
            if index is None:
                listed.append(dict(fields))
            elif {k: v for k, v in listed[index].items()} != dict(listed[index], **fields):
                listed[index] = dict(listed[index], **fields)
            else:
                continue
            days[day] = dict(entry, headaches=sorted(listed, key=lambda h: self.number(h.get("at")) if isinstance(h, dict) else 0))
            changed = True
        if changed:
            JsonFile(self.breaks).put(dict(data, days=days))

    def write(self, view, seen):
        data = self.load(self.breaks)
        if data is not None:
            local = {}
            for day, entry in (data.get("days") or {}).items():
                for headache in (entry.get("headaches") or []) if isinstance(entry, dict) else []:
                    if isinstance(headache, dict) and self.number(headache.get("at")):
                        fields = self.headache(headache, day)
                        local[fields["id"]] = fields
            upserts, removed = [], []
            for rid, item in view.items():
                if not rid.startswith("h:"):
                    continue
                fields = {k: v for k, v in item["fields"].items() if not k.startswith("_")}
                if item["fields"].get("_deleted"):
                    removed.append(rid)
                elif local.get(rid) != self.headache(dict(fields, id=rid), fields.get("date") or ""):
                    upserts.append(self.headache(dict(fields, id=rid), fields.get("date") or ""))
            removed += [rid for rid in seen if rid.startswith("h:") and rid not in view]
            if upserts or removed:
                self.put_headaches(data, upserts, removed)
        watch = self.load(self.watch) or {}
        today = time.strftime("%Y-%m-%d")
        days, nights, workouts = [], [], []
        for kind, prefix, night, out in (("days", "wd:", False, days), ("nights", "wn:", True, nights), ("workouts", "wo:", False, workouts)):
            local = watch.get(kind) if isinstance(watch.get(kind), dict) else {}
            for rid, item in view.items():
                if not rid.startswith(prefix) or item["fields"].get("_deleted"):
                    continue
                fields = {k: v for k, v in item["fields"].items() if not k.startswith("_")}
                key = rid[len(prefix):]
                if kind == "workouts":
                    if not _sane_workout(fields, today) or str(fields.get("start")) != key:
                        continue
                elif key > today or (night and not _sane_night(fields, today)) or fields.get("date") != key:
                    continue
                if key not in local or self.at_of(fields, night) > self.at_of(local[key], night):
                    out.append(fields)
        if workouts:
            self.add(days, nights, workouts)
        elif days or nights:
            self.add(days, nights)
        return set()

    def conflict(self, rid, fields, text):
        return rid, fields



class FileLibraryShared:
    """The collection `files`: what the file manager (FileLibrary.qml,
    files.json) keeps about files and the Files app shares:

    - `t:<id>` {kind: "tag", id, name, color}: color one of the shell's roles
      (danger, warning, success, primary, secondary, tertiary, text)
    - `c:<id>` {kind: "collection", id, name, icon, paths}
    - `f:<hash>` {kind: "favorite", path, order}: a folder in the sidebar
    - `g:<hash>` {kind: "tagged", path, tags}: the tags of one path

    Paths below the home are written `~/…`, so PCs with another home agree.
    Views, searches, notes, what was opened and the chooser stay on the PC."""

    col = "files"

    def __init__(self, state, home):
        self.file = JsonFile(os.path.join(state, "files.json"))
        self.home = home.rstrip("/") or "/"
        self.paths = [state]
        self.watch_files = [self.file.path]

    def portable(self, path):
        path = str(path)
        if path == self.home:
            return "~"
        if path.startswith(self.home + "/"):
            return "~" + path[len(self.home):]
        return path

    def local(self, path):
        path = str(path)
        if path == "~":
            return self.home
        if path.startswith("~/"):
            return self.home + path[1:]
        return path

    @staticmethod
    def rid(prefix, ident):
        ident = str(ident)
        return f"{prefix}:{ident}" if ID.match(f"{prefix}:{ident}") else short_id(prefix, ident)

    def read(self):
        data = self.file.load()
        if data is None:
            return None
        if not isinstance(data, dict):
            data = {}
        found = {}
        for tag in data.get("tags") or []:
            if isinstance(tag, dict) and tag.get("id"):
                found[self.rid("t", tag["id"])] = {"fields": {
                    "kind": "tag", "id": str(tag["id"]), "name": str(tag.get("name") or ""), "color": str(tag.get("color") or "")}, "text": None}
        for collection in data.get("collections") or []:
            if isinstance(collection, dict) and collection.get("id"):
                found[self.rid("c", collection["id"])] = {"fields": {
                    "kind": "collection", "id": str(collection["id"]), "name": str(collection.get("name") or ""),
                    "icon": str(collection.get("icon") or ""),
                    "paths": [self.portable(p) for p in collection.get("paths") or [] if isinstance(p, str)]}, "text": None}
        for order, path in enumerate(p for p in data.get("favorites") or [] if isinstance(p, str)):
            path = self.portable(path)
            found[short_id("f", path)] = {"fields": {"kind": "favorite", "path": path, "order": order}, "text": None}
        tagged = data.get("tagged") if isinstance(data.get("tagged"), dict) else {}
        for path, tags in tagged.items():
            if isinstance(tags, list) and tags:
                path = self.portable(path)
                found[short_id("g", path)] = {"fields": {"kind": "tagged", "path": path, "tags": [str(t) for t in tags]}, "text": None}
        return found

    def write(self, view, seen):
        data = self.file.load()
        if data is None:
            return set(view)             # half written: again next round
        if not isinstance(data, dict):
            data = {}
        items = [item["fields"] for item in view.values()]
        old_tags = {str(t.get("id")): t for t in data.get("tags") or [] if isinstance(t, dict)}
        old_collections = {str(c.get("id")): c for c in data.get("collections") or [] if isinstance(c, dict)}
        tags, collections, favorites, tagged = [], [], [], {}
        for f in items:
            kind = f.get("kind")
            if kind == "tag" and f.get("id"):
                tags.append(dict(old_tags.get(f["id"]) or {}, id=f["id"], name=str(f.get("name") or ""), color=str(f.get("color") or "")))
            elif kind == "collection" and f.get("id"):
                collection = dict(old_collections.get(f["id"]) or {}, id=f["id"], name=str(f.get("name") or ""),
                                  paths=[self.local(p) for p in f.get("paths") or []])
                if f.get("icon"):
                    collection["icon"] = f["icon"]
                collections.append(collection)
            elif kind == "favorite" and f.get("path"):
                favorites.append((int(f.get("order") or 0), self.local(f["path"])))
            elif kind == "tagged" and f.get("path") and f.get("tags"):
                tagged[self.local(f["path"])] = [str(t) for t in f["tags"]]
        # the order the file manager had stays; new ones at the end
        for listed, old in ((tags, old_tags), (collections, old_collections)):
            order = {ident: index for index, ident in enumerate(old)}
            listed.sort(key=lambda entry: (order.get(entry["id"], len(order)), str(entry.get("name") or "").lower()))
        favorites.sort(key=lambda pair: pair[0])
        self.file.put(dict(data, tags=tags, collections=collections, favorites=[path for _, path in favorites], tagged=tagged))
        return set()

    def conflict(self, rid, fields, text):
        return rid, fields


def qtrack_folder(home):
    override = os.environ.get("QTRACK_STATE_DIR")
    if override:
        return os.path.expanduser(override)
    return os.path.join(os.environ.get("XDG_STATE_HOME") or os.path.join(home, ".local", "state"), "qtrack")


def nas_client():
    """The NAS client of scripts/nas (which address answers is asked once a
    minute), or None while it cannot be reached."""
    if _nas["client"] is not None and time.time() - _nas["at"] < 60:
        return _nas["client"]
    try:
        import client
        _nas["client"] = client.Nas.from_config()
    except Exception:  # noqa: BLE001
        _nas["client"] = None
    _nas["at"] = time.time()
    return _nas["client"]


def games_adapter(folder, store):
    adapter = Games(folder)
    adapter.store = store
    return adapter


def for_collections(names, home=None, state=None, store=None, nas=None, mount=nas_mount):
    home = home or os.path.expanduser("~")
    state = state or os.path.join(os.environ.get("XDG_STATE_HOME") or os.path.join(home, ".local", "state"), "pshell")
    known = {
        "notes": lambda: NotesJson(os.path.join(state, "notes.json")),
        "todo": lambda: TextFolder("todo", os.path.join(home, "todo")),
        "progress": lambda: Progress(state, home, mount),
        "streams": lambda: Streams(os.path.join(state, "streams"), store),
        "games": lambda: games_adapter(os.path.join(state, "games"), store),
        "shelves": lambda: Shelves(os.path.join(state, "shelf.json"), os.path.join(state, "shelf"), nas or nas_client,
                                   FileMap(store, "shelves") if store else {}),
        "rhymes": lambda: Rhymes(lyrics_root(), store, nas or nas_client, FileMap(store, "rhymes") if store else {}),
        "qtrack": lambda: Qtrack(qtrack_folder(home), store, state),
        "screentime": lambda: ScreenTime(state, store),
        "words": lambda: Words(state),
        "chats": lambda: Chats(state),
        "music": lambda: Music(playlists_root(home), state, store),
        "mail": lambda: MailShared(state),
        "customers": lambda: Customers(state),
        "files": lambda: FileLibraryShared(state, home),
        "looks": lambda: Looks(store),
        "health": lambda: Health(state, store),
        "training": lambda: Mirror("training", state),
        "food": lambda: Mirror("food", state, scope="household"),
        "kitchen": lambda: Mirror("kitchen", state, scope="household"),
        # the household's AI requests (Skin's product ratings, skinai.py; Kitchen's recipe imports, kitchenai.py): a copy only
        "ai": lambda: Mirror("ai", state, scope="household"),
        # netcore's Ideas; this PC writes the mockups of the ones that ask (ideaai.py): a copy only
        "ideas": lambda: Mirror("ideas", state),
    }
    return [known[name]() for name in names if name in known]
