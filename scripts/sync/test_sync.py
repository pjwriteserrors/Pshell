#!/usr/bin/env python3
"""pshell-sync against pcore in-process (pcore/server/tests/common.py): two
devices with their own folders and sync.db. Run with the venv's python:

    ~/.local/share/pshell/sync-venv/bin/python scripts/sync/test_sync.py

- text: splices, merge of edits made apart, repeats harmless
- notes.json both ways, fields by the later clock, a deletion
- the same line edited on two devices offline: both edits kept
- a device joining with its own Tasks.md: pcore's wins, its own is a conflict copy
- offline: the outbox waits, goes out later; a file deleted elsewhere goes
- compaction: a device far behind still ends with the same text
- progress: found again by name and size below home or on the NAS mount,
  kept until the file is there, never deleted elsewhere
- shelves: shelves and things alike everywhere, places stay each device's,
  files through the (stand-in) NAS, folders and big files stay home
- streams: the streams daemon's export goes out (in parts when it is many),
  the phone's progress and decisions come back to the daemon, once
- games: each PC's export goes out as its own records (pc:<host>,
  g:<host>:<id>), a game gone from it goes, the other PC's stay untouched
- rhymes: songs with words and times, edits on both merged, times following
  their lines, a song made on the phone, sound files through the (stand-in)
  NAS both ways and again after it was away, ideas, versions, the daily log
  and config, a deleted song into the trash, a day kept once, unsafe folders
  left out, a joining device's own words kept as a song, quiet rounds quiet
"""
import asyncio
import base64
import json
import os
import shutil
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
sys.path.insert(0, os.path.join(HERE, "..", "..", "pcore", "server", "tests"))

import adapters  # noqa: E402
import engine as engine_mod  # noqa: E402
import hlc  # noqa: E402
from daemon import Remote  # noqa: E402
from textdoc import TextDoc, splices  # noqa: E402

from common import Client, Core, run  # noqa: E402

trashed = []
adapters.trash = lambda path: (trashed.append(path), shutil.rmtree(path) if os.path.isdir(path) else os.remove(path))


def texts():
    for old, new in (("a\nb\nc\n", "a\nB\nc\n"), ("", "x"), ("abc", ""), ("one\ntwo", "one\nthree\ntwo"), ("same", "same")):
        doc = TextDoc("t/x", b"\x01" * 16)
        doc.set_text(old)
        doc.set_text(new)
        assert doc.text() == new, (old, new, doc.text())
    assert splices("a\nb\n", "a\nb\n") == []
    base = TextDoc("t/y", b"\x01" * 16)
    base.set_text("line one\nline two\nline three\n")
    left = TextDoc("t/y", b"\x02" * 16, base.save())
    right = TextDoc("t/y", b"\x03" * 16, base.save())
    left.set_text("line ONE\nline two\nline three\n")
    right.set_text("line one\nline two\nline THREE\n")
    l_changes, r_changes = left.changes_since(base.heads()), right.changes_since(base.heads())
    left.apply(r_changes)
    right.apply(l_changes)
    right.apply(l_changes)       # again: nothing
    assert left.text() == right.text() == "line ONE\nline two\nline THREE\n", left.text()
    # two devices that never met share the start
    a, b = TextDoc("t/z", b"\x04" * 16), TextDoc("t/z", b"\x05" * 16)
    a.set_text("A")
    b.set_text("B")
    a.apply(b.changes_since([]))
    assert sorted(a.text()) == ["A", "B"], a.text()
    clock = hlc.Clock("n", wall=lambda: 1000)
    first, second = clock.now(), clock.now()
    assert first < second
    clock.observe("000000000005000-0003-x")
    assert clock.now() > "000000000005000-0003-x"


class FolderNas:
    """The NAS as a folder: what Shelves uses of scripts/nas/client.py."""

    def __init__(self, root):
        self.root = root
        self.uploads = 0

    def mkdirs(self, path):
        os.makedirs(self.root + path, exist_ok=True)

    def upload(self, local, nas_path):
        import shutil
        self.uploads += 1
        shutil.copyfile(local, self.root + nas_path)

    def download(self, nas_path, local):
        import shutil
        os.makedirs(os.path.dirname(local), exist_ok=True)
        shutil.copyfile(self.root + nas_path, local)


class Device:
    def __init__(self, name, base, token, root, nas=None):
        self.name = name
        self.root = root
        self.home = os.path.join(root, "home")
        self.state = os.path.join(root, "state")
        os.makedirs(os.path.join(self.home, "todo", "notes"), exist_ok=True)
        os.makedirs(self.state, exist_ok=True)
        self.remote = Remote([base], token, timeout=10)
        self.store = engine_mod.Store(os.path.join(root, "sync.db"))
        clock = hlc.Clock(name)
        self.engines = {a.col: engine_mod.Engine(self.store, a, self.remote, clock)
                        for a in adapters.for_collections(["notes", "todo", "shelves", "progress"], home=self.home, state=self.state,
                                                          store=self.store, nas=(lambda: nas), mount=(lambda: self.mount))}
        self.mount = os.path.join(root, "mount")

    async def round(self, col):
        return await asyncio.to_thread(self.engines[col].round)

    @property
    def notes_path(self):
        return os.path.join(self.state, "notes.json")

    def notes(self):
        with open(self.notes_path) as handle:
            return json.load(handle)

    def set_notes(self, notes):
        with open(self.notes_path, "w") as handle:
            json.dump(notes, handle)

    def path(self, rel):
        return os.path.join(self.home, "todo", rel)

    def read(self, rel):
        with open(self.path(rel)) as handle:
            return handle.read()

    def write(self, rel, text):
        with open(self.path(rel), "w") as handle:
            handle.write(text)


async def device(admin, core, name, root, nas=None):
    status, made = await admin.post("/api/devices", {"name": name, "kind": "pc", "scopes": {"nas": ["files"]}})
    assert status == 200, made
    return Device(name, core.base, made["token"], root, nas)


def shelf_file(dev):
    with open(os.path.join(dev.state, "shelf.json")) as handle:
        return json.load(handle)


async def progress(admin, core, tmp):
    pc = await device(admin, core, "pc-p", os.path.join(tmp, "pc-p"))
    lap = await device(admin, core, "lap-p", os.path.join(tmp, "lap-p"))
    for dev in (pc, lap):
        os.makedirs(os.path.join(dev.home, "Videos"), exist_ok=True)
        os.makedirs(os.path.join(dev.mount, "Books"), exist_ok=True)
        with open(os.path.join(dev.home, "Videos", "film.mkv"), "wb") as handle:
            handle.write(b"v" * 500)
        with open(os.path.join(dev.mount, "Books", "a.pdf"), "wb") as handle:
            handle.write(b"p" * 300)
    film, book = os.path.join(pc.home, "Videos", "film.mkv"), os.path.join(pc.mount, "Books", "a.pdf")
    with open(os.path.join(pc.state, "video-progress.json"), "w") as handle:
        json.dump({film: {"pos": 61.5, "dur": 3000, "watched": False, "at": 1, "sub": 2}}, handle)
    with open(os.path.join(pc.state, "pdf-files.json"), "w") as handle:
        json.dump({book: {"view": {"page": 41, "zoom": 1.5, "fit": "page", "night": True}, "pages": 200, "at": 5}}, handle)
    await pc.round("progress")
    with open(os.path.join(lap.state, "pdf-files.json"), "w") as handle:
        json.dump({os.path.join(lap.mount, "Books", "a.pdf"): {"view": {"page": 0, "zoom": 2, "fit": "width", "night": False}, "pages": 200, "at": 0}}, handle)
    await lap.round("progress")
    with open(os.path.join(lap.state, "video-progress.json")) as handle:
        videos = json.load(handle)
    assert videos == {os.path.join(lap.home, "Videos", "film.mkv"): {"pos": 61.5, "dur": 3000, "watched": False, "at": 1}}, videos
    with open(os.path.join(lap.state, "pdf-files.json")) as handle:
        pdfs = json.load(handle)
    mine = pdfs[os.path.join(lap.mount, "Books", "a.pdf")]
    # the laptop's own book was met first here: pcore's page wins, its zoom stays
    assert mine["view"] == {"page": 41, "zoom": 2, "fit": "width", "night": False}, mine
    # a file that is not on the laptop: kept, written once it is there
    other = os.path.join(pc.home, "Videos", "other.mkv")
    with open(other, "wb") as handle:
        handle.write(b"o" * 10)
    with open(os.path.join(pc.state, "video-progress.json")) as handle:
        videos = json.load(handle)
    videos[other] = {"pos": 5, "dur": 10, "at": 9}
    del videos[film]
    with open(os.path.join(pc.state, "video-progress.json"), "w") as handle:
        json.dump(videos, handle)
    await pc.round("progress")
    await lap.round("progress")
    with open(os.path.join(lap.state, "video-progress.json")) as handle:
        videos = json.load(handle)
    assert list(videos) == [os.path.join(lap.home, "Videos", "film.mkv")], videos     # not deleted here
    with open(os.path.join(lap.home, "Videos", "other.mkv"), "wb") as handle:
        handle.write(b"o" * 10)
    await lap.round("progress")
    with open(os.path.join(lap.state, "video-progress.json")) as handle:
        videos = json.load(handle)
    assert videos[os.path.join(lap.home, "Videos", "other.mkv")]["pos"] == 5, videos

    # ── the fast reader's texts (reader.json `texts`): the text and where it stood, the settings stay each device's ──
    def reader(dev):
        with open(os.path.join(dev.state, "reader.json")) as handle:
            return json.load(handle)

    def set_reader(dev, data):
        with open(os.path.join(dev.state, "reader.json"), "w") as handle:
            json.dump(data, handle)

    text = "Why deep work matters. " + " ".join(f"word{n}" for n in range(300))
    set_reader(pc, {"wpm": 400, "size": "lg", "texts": [{"id": "r-abc", "title": "Why deep work matters", "text": text,
                                                         "index": 12, "count": 304, "wpm": 400, "at": 1000}]})
    set_reader(lap, {"wpm": 250, "size": "sm"})
    await pc.round("progress")
    await lap.round("progress")
    got = reader(lap)
    assert got["wpm"] == 250 and got["size"] == "sm", got
    assert got["texts"] == [{"id": "r-abc", "title": "Why deep work matters", "text": text, "index": 12, "count": 304, "wpm": 400, "at": 1000}], got
    # read on further on the laptop: the PC follows, its settings stay
    got["texts"][0].update(index=200, at=2000)
    set_reader(lap, got)
    await lap.round("progress")
    await pc.round("progress")
    mine = reader(pc)
    assert mine["wpm"] == 400 and mine["texts"][0]["index"] == 200 and mine["texts"][0]["text"] == text, mine
    # only the newest texts stay in the file, newest first
    many = [{"id": f"r-{n}", "title": f"T{n}", "text": f"text {n}", "index": 0, "count": 2, "wpm": 300, "at": 3000 + n}
            for n in range(adapters.Progress.READ_KEEP + 3)]
    set_reader(pc, dict(reader(pc), texts=many + reader(pc)["texts"]))
    await pc.round("progress")
    await lap.round("progress")
    ids = [t["id"] for t in reader(lap)["texts"]]
    assert len(ids) == adapters.Progress.READ_KEEP and ids[0] == f"r-{adapters.Progress.READ_KEEP + 2}" and "r-abc" not in ids, ids


async def shelves(admin, core, tmp):
    nas = FolderNas(os.path.join(tmp, "nas"))
    os.makedirs(nas.root)
    pc = await device(admin, core, "pc-s", os.path.join(tmp, "pc-s"), nas)
    lap = await device(admin, core, "lap-s", os.path.join(tmp, "lap-s"), nas)
    photo = os.path.join(pc.home, "photo.png")
    with open(photo, "wb") as handle:
        handle.write(b"png" * 100)
    os.makedirs(os.path.join(pc.home, "folder"))
    big = os.path.join(pc.home, "big.bin")
    with open(big, "wb") as handle:
        handle.truncate(adapters.Shelves.MAX_FILE + 1)
    data = {"shake": False, "openOnNew": True, "collectShots": False,
            "shelves": [{"id": "s1", "name": "Work", "output": "DP-4", "x": 593, "y": 445, "docked": False, "grid": True, "items": [
                {"id": "i1", "kind": "file", "path": photo, "name": "photo.png", "dir": False, "size": 300, "mime": "image/png"},
                {"id": "i2", "kind": "link", "url": "https://example.org", "name": "Example", "preview": "/stash/p.png"},
                {"id": "i3", "kind": "text", "text": "hello"},
                {"id": "i4", "kind": "file", "path": os.path.join(pc.home, "folder"), "name": "folder", "dir": True},
                {"id": "i5", "kind": "file", "path": big, "name": "big.bin", "dir": False}]}],
            "recent": [{"id": "s0", "name": "Old", "output": "DP-4", "x": 1, "y": 2, "docked": False, "grid": True,
                        "items": [{"id": "i0", "kind": "text", "text": "old"}]}]}
    with open(os.path.join(pc.state, "shelf.json"), "w") as handle:
        json.dump(data, handle)
    await pc.round("shelves")
    assert nas.uploads == 1, nas.uploads
    with open(os.path.join(lap.state, "shelf.json"), "w") as handle:
        json.dump({"shake": True, "shelves": [], "recent": []}, handle)
    await lap.round("shelves")
    got = shelf_file(lap)
    assert got["shake"] is True, got           # this device's own settings stay
    assert [s["id"] for s in got["shelves"]] == ["s1"] and [s["id"] for s in got["recent"]] == ["s0"], got
    work = got["shelves"][0]
    assert work["output"] == "" and work["name"] == "Work", work        # no place yet: the shell gives one
    assert [i["id"] for i in work["items"]] == ["i1", "i2", "i3"], work["items"]
    copy = work["items"][0]["path"]
    assert copy.startswith(os.path.join(lap.state, "shelf", "sync", "i1")) and open(copy, "rb").read() == b"png" * 100, copy
    assert "preview" not in work["items"][1]
    # the laptop places it, adds a thing and closes the old one for good
    work["output"], work["x"] = "eDP-1", 100
    work["items"].append({"id": "i6", "kind": "text", "text": "from the laptop"})
    got["recent"] = []
    with open(os.path.join(lap.state, "shelf.json"), "w") as handle:
        json.dump(got, handle)
    await lap.round("shelves")
    await pc.round("shelves")
    mine = shelf_file(pc)
    s1 = mine["shelves"][0]
    assert (s1["output"], s1["x"]) == ("DP-4", 593), s1                  # the PC's place stays
    assert [i["id"] for i in s1["items"]] == ["i1", "i2", "i3", "i6", "i4", "i5"], [i["id"] for i in s1["items"]]
    assert s1["items"][0]["path"] == photo and s1["items"][1]["preview"] == "/stash/p.png"
    assert mine["recent"] == [], mine["recent"]
    assert mine["shake"] is False
    # closed on the PC: closed on the laptop
    mine["recent"], mine["shelves"] = mine["shelves"], []
    with open(os.path.join(pc.state, "shelf.json"), "w") as handle:
        json.dump(mine, handle)
    await pc.round("shelves")
    await lap.round("shelves")
    got = shelf_file(lap)
    assert got["shelves"] == [] and [s["id"] for s in got["recent"]] == ["s1"] and got["recent"][0]["output"] == "eDP-1", got
    assert nas.uploads == 1


async def flow():
    core = await Core().start()
    core.add_user("lu", "lu password 1", "admin")
    admin = Client(core.base)
    tmp = tempfile.mkdtemp(prefix="pshell-sync-test-")
    try:
        await admin.login("lu", "lu password 1")
        pc = await device(admin, core, "pc", os.path.join(tmp, "pc"))
        lap = await device(admin, core, "laptop", os.path.join(tmp, "laptop"))

        # ── notes: the PC's go up, the laptop gets them ──
        pc.set_notes([{"id": "n1", "title": "Shop", "body": "milk\neggs\nbread\n", "pinned": True},
                      {"id": "n2", "title": "Ideas", "body": "", "pinned": False}])
        result = await pc.round("notes")
        assert result["online"] and result["local"] and result["sent"], result
        result = await lap.round("notes")
        assert result["wrote"], result
        assert lap.notes() == pc.notes(), (lap.notes(), pc.notes())
        assert (await pc.round("notes"))["sent"] is False      # nothing new

        # edits made apart in different lines, and a title changed on both: the later wins
        notes = pc.notes()
        notes[0]["body"] = "oat milk\neggs\nbread\n"
        notes[0]["title"] = "Shopping"
        pc.set_notes(notes)
        await pc.round("notes")
        notes = lap.notes()
        notes[0]["body"] = "milk\neggs\nbread\nbutter\n"
        notes[0]["title"] = "Groceries"
        lap.set_notes(notes)
        await lap.round("notes")
        await pc.round("notes")
        assert pc.notes() == lap.notes(), (pc.notes(), lap.notes())
        assert pc.notes()[0]["body"] == "oat milk\neggs\nbread\nbutter\n" and pc.notes()[0]["title"] == "Groceries", pc.notes()

        # deleted on the laptop: gone on the PC
        lap.set_notes([n for n in lap.notes() if n["id"] != "n2"])
        await lap.round("notes")
        await pc.round("notes")
        assert [n["id"] for n in pc.notes()] == ["n1"], pc.notes()

        # ── todo: Tasks.md and notes, a laptop joining with its own copy ──
        pc.write("Tasks.md", "## Inbox\n- [ ] one\n- [ ] two\n")
        pc.write("notes/Plan.md", "# Plan\n")
        await pc.round("todo")
        lap.write("Tasks.md", "## Inbox\n- [ ] laptop task\n")
        await lap.round("todo")
        assert lap.read("Tasks.md") == "## Inbox\n- [ ] one\n- [ ] two\n", lap.read("Tasks.md")
        assert lap.read("notes/Plan.md") == "# Plan\n"
        copies = [n for n in os.listdir(lap.path("")) if n.startswith("Tasks (conflict")]
        assert len(copies) == 1 and lap.read(copies[0]) == "## Inbox\n- [ ] laptop task\n", copies
        await pc.round("todo")
        assert [n for n in os.listdir(pc.path("")) if n.startswith("Tasks (conflict")] == copies

        # the same file edited on both, offline: both edits are there afterwards
        pc.write("Tasks.md", "## Inbox\n- [x] one\n- [ ] two\n")
        lap.write("Tasks.md", "## Inbox\n- [ ] one\n- [ ] two\n- [ ] three\n")
        lap.remote.bases, real = ["http://127.0.0.1:9"], lap.remote.bases
        lap.remote.base = None
        result = await lap.round("todo")
        assert result["online"] is False and lap.store.doc_ids("todo"), result
        await pc.round("todo")
        lap.remote.bases = real
        await lap.round("todo")
        await pc.round("todo")
        assert pc.read("Tasks.md") == lap.read("Tasks.md") == "## Inbox\n- [x] one\n- [ ] two\n- [ ] three\n", (pc.read("Tasks.md"), lap.read("Tasks.md"))

        # a note deleted on the PC goes to the trash on the laptop
        os.remove(pc.path("notes/Plan.md"))
        await pc.round("todo")
        await lap.round("todo")
        assert not os.path.exists(lap.path("notes/Plan.md")) and trashed[-1] == lap.path("notes/Plan.md"), trashed

        # ── compaction: many changes, a third device far behind ──
        engine_mod.COMPACT_AFTER = 5
        for i in range(8):
            pc.write("notes/Log.md", "".join(f"line {n}\n" for n in range(i + 1)))
            await pc.round("todo")
        rows = core.app["sync"].db.all("SELECT kind FROM sync_changes WHERE kind='snapshot'")
        assert rows, "no snapshot"
        late = await device(admin, core, "late", os.path.join(tmp, "late"))
        await late.round("todo")
        await lap.round("todo")
        expected = "".join(f"line {n}\n" for n in range(8))
        assert late.read("notes/Log.md") == lap.read("notes/Log.md") == expected, late.read("notes/Log.md")
        assert late.read("Tasks.md") == pc.read("Tasks.md")
        await late.round("notes")
        assert late.notes() == pc.notes()

        await shelves(admin, core, tmp)
        await rhymes(admin, core, tmp)
        await streams(admin, core, tmp)
        await games(admin, core, tmp)
        await progress(admin, core, tmp)
    finally:
        await admin.close()
        await core.stop()
        import shutil
        shutil.rmtree(tmp, ignore_errors=True)


async def streams(admin, core, tmp):
    pc = await device(admin, core, "pc-s", os.path.join(tmp, "pc-s"))
    folder = os.path.join(pc.state, "streams")
    os.makedirs(folder, exist_ok=True)
    asked, down = [], [False]

    def call(op, args):
        if down[0]:
            raise OSError("no daemon")
        asked.append((op, args))
        return {"done": list(args["records"])}

    adapter = adapters.Streams(folder, pc.store, call)
    engine = engine_mod.Engine(pc.store, adapter, pc.remote, hlc.Clock("pc-s"))

    def export(records):
        with open(adapter.path, "w") as handle:
            json.dump({"records": records}, handle)

    many = {f"w:v{n}": {"pos": n, "dur": 100, "watched": False, "at": 5} for n in range(700)}
    export({"se:s1": {"name": "Horror Minecraft"}, "live": {"items": [1]}, "w:v1": {"pos": 10, "dur": 100, "watched": False, "at": 10}, **{k: v for k, v in many.items() if k != "w:v1"}})
    await asyncio.to_thread(engine.round)
    status, page = await admin.get("/api/sync/streams?since=0&limit=500")
    assert status == 200 and page["more"], page
    phone = Remote([core.base], pc.remote.token)
    clock = hlc.Clock("phone")

    def put(rid, fields):
        stamp = clock.now()
        phone.push("streams", [{"id": rid, "fields": fields, "clocks": {k: stamp for k in fields}}], [])

    await asyncio.to_thread(put, "w:v1", {"pos": 50, "dur": 100, "watched": False, "at": 20})
    await asyncio.to_thread(put, "do:a", {"op": "mark", "args": {"video": "v2"}, "at": 21})
    await asyncio.to_thread(put, "tn:order", {"items": ["v3", "v2"]})
    await asyncio.to_thread(engine.round)
    assert asked and set(asked[-1][1]["records"]) == {"w:v1", "do:a"}, asked
    # the daemon has not written its next export yet: the old progress does not go out again
    await asyncio.to_thread(engine.round)
    view = engine.view()
    assert view["w:v1"]["fields"]["pos"] == 50 and "do:a" not in view and view["tn:order"]["fields"]["items"] == ["v3", "v2"], view.get("w:v1")
    assert len(asked) == 1, asked
    # gone from the export: gone; the phone's own stays
    export({"se:s1": {"name": "Horror Minecraft"}, "w:v1": {"pos": 50, "dur": 100, "watched": False, "at": 20}})
    await asyncio.to_thread(engine.round)
    view = engine.view()
    assert "live" not in view and "tn:order" in view and "w:v5" in view, sorted(view)[:5]
    # the daemon away: the decision waits, then runs once
    down[0] = True
    await asyncio.to_thread(put, "do:b", {"op": "dismiss", "args": {"key": "k"}})
    await asyncio.to_thread(engine.round)
    assert "do:b" in engine.view()
    down[0] = False
    await asyncio.to_thread(engine.round)
    await asyncio.to_thread(engine.round)
    assert [set(args["records"]) for _, args in asked[1:]] == [{"do:b"}], asked
    assert "do:b" not in engine.view()


async def games(admin, core, tmp):
    one = await device(admin, core, "pc-g1", os.path.join(tmp, "pc-g1"))
    two = await device(admin, core, "pc-g2", os.path.join(tmp, "pc-g2"))

    def engine_of(dev):
        adapter = adapters.for_collections(["games"], home=dev.home, state=dev.state, store=dev.store)[0]
        return adapter, engine_mod.Engine(dev.store, adapter, dev.remote, hlc.Clock(dev.name))

    (a1, e1), (a2, e2) = engine_of(one), engine_of(two)
    # nothing exported yet: nothing said, nothing deleted
    await asyncio.to_thread(e1.round)
    assert e1.view() == {}, e1.view()

    def export(adapter, host, records):
        os.makedirs(os.path.dirname(adapter.path), exist_ok=True)
        with open(adapter.path, "w") as handle:
            json.dump({"host": host, "records": records}, handle)

    export(a1, "iseeu", {"pc:iseeu": {"name": "iseeu", "kind": "pc", "count": 2},
                         "g:iseeu:steam:1": {"name": "Elden Ring", "playtime": 10, "sessions": [[1, 100, ""]]},
                         "g:iseeu:custom:ab": {"name": "Tiny Glade", "playtime": 3}})
    export(a2, "cogi", {"pc:cogi": {"name": "cogi", "kind": "laptop", "count": 1},
                        "g:cogi:steam:2": {"name": "Hades II", "playtime": 5}})
    for _ in range(2):
        await asyncio.to_thread(e1.round)
        await asyncio.to_thread(e2.round)
    view = e2.view()
    assert set(view) == {"pc:iseeu", "g:iseeu:steam:1", "g:iseeu:custom:ab", "pc:cogi", "g:cogi:steam:2"}, sorted(view)
    assert view["g:iseeu:steam:1"]["fields"]["sessions"] == [[1, 100, ""]]
    # a game gone from iseeu's export goes everywhere; cogi's own stay
    export(a1, "iseeu", {"pc:iseeu": {"name": "iseeu", "kind": "pc", "count": 1},
                         "g:iseeu:steam:1": {"name": "Elden Ring", "playtime": 12, "sessions": [[1, 100, ""]]}})
    for _ in range(2):
        await asyncio.to_thread(e1.round)
        await asyncio.to_thread(e2.round)
    for view in (e1.view(), e2.view()):
        assert "g:iseeu:custom:ab" not in view and "g:cogi:steam:2" in view, sorted(view)
        assert view["g:iseeu:steam:1"]["fields"]["playtime"] == 12
    # an export that says another host takes nothing of this one's away
    status, page = await admin.get("/api/sync/games?since=0&limit=500")
    assert status == 200 and {r["id"] for r in page["records"] if not r["fields"].get("_deleted")} >= {"pc:cogi", "pc:iseeu"}, page


class Lyrics:
    """A device's lyrics library and its engine for the collection `rhymes`."""

    def __init__(self, dev, nas, kept):
        self.dev = dev
        self.root = os.path.join(dev.root, "Lyrics")
        self.run = os.path.join(dev.root, "run")
        self.nas = [nas]
        self.adapter = adapters.Rhymes(self.root, dev.store, lambda: self.nas[0], adapters.FileMap(dev.store, "rhymes"), self.run,
                                       lambda date: kept.append((dev.name, date)))
        self.engine = engine_mod.Engine(dev.store, self.adapter, dev.remote, hlc.Clock(dev.name + "-r"))

    async def round(self):
        return await asyncio.to_thread(self.engine.round)

    async def settle(self, *others):
        """Rounds until nothing moves any more."""
        for _ in range(4):
            for lib in (self,) + others:
                await lib.round()

    def path(self, *parts):
        return os.path.join(self.root, *parts)

    def put(self, rel, data):
        os.makedirs(os.path.dirname(self.path(rel)), exist_ok=True)
        with open(self.path(rel), "wb" if isinstance(data, bytes) else "w") as handle:
            handle.write(data if isinstance(data, (bytes, str)) else json.dumps(data))

    def get(self, rel):
        with open(self.path(rel)) as handle:
            return json.load(handle) if rel.endswith(".json") else handle.read()


async def rhymes(admin, core, tmp):
    nas = FolderNas(os.path.join(tmp, "nas-r"))
    os.makedirs(nas.root)
    kept = []
    pc = Lyrics(await device(admin, core, "pc-r", os.path.join(tmp, "pc-r")), nas, kept)
    lap = Lyrics(await device(admin, core, "lap-r", os.path.join(tmp, "lap-r")), nas, kept)
    clip = {"file": "t1.wav", "name": "Take 1", "start": 1.0, "length": 2.0, "line": 1, "on": True, "gain": 0, "track": "v1"}
    pc.put("first-song/song.json", {"title": "First Song", "artist": "Lu", "created": 1, "modified": 2, "beat": "beat.mp3",
                                    "beatName": "Dark", "bpm": 90, "offset": 0.1, "bar": 4, "times": [None, 1.5, 3.0],
                                    "takes": [clip], "tracks": [{"id": "v1", "name": "Vocals"}], "device": "only here"})
    pc.put("first-song/lyrics.txt", "[Verse]\nfirst line\nsecond line")
    pc.put("first-song/beat.mp3", b"beat" * 50)
    pc.put("first-song/takes/t1.wav", b"take" * 30)
    pc.put("first-song/versions/2026-12-01_10-00-00.txt", "an older first line")
    pc.put("first-song/versions/2026-12-01_10-00-00.json", {"at": 100.0, "why": "kept"})
    pc.put("ideas.json", [{"id": "abc123", "text": "a loose line", "created": 5, "source": "pc"}])
    pc.put(".daily/config.json", {"categories": [{"name": "Bones", "query": "bones type beat"}], "words": ["ghost"]})
    pc.put(".daily/log.json", {"2026-12-08": {"category": "Bones", "word": "ghost", "credit": "prod. x"}})
    pc.put(".daily/2026-12-08/song.json", {"title": "Bones", "created": 3, "modified": 3, "beat": "", "times": [], "takes": [],
                                           "daily": {"date": "2026-12-08", "category": "Bones", "word": "ghost"}})
    pc.put(".daily/2026-12-08/lyrics.txt", "ghost in the day")
    pc.put("Lyrics.m3u", "#EXTM3U\n")
    await pc.round()
    assert nas.uploads == 2, nas.uploads

    # ── it all reaches the laptop ──
    await lap.round()
    assert lap.get("first-song/lyrics.txt") == "[Verse]\nfirst line\nsecond line"
    meta = lap.get("first-song/song.json")
    assert meta["times"] == [None, 1.5, 3.0] and meta["beat"] == "beat.mp3" and meta["bpm"] == 90 and meta["device"] == "only here", meta
    assert meta["takes"] == [clip], meta["takes"]
    assert lap.get("first-song/beat.mp3") == "beat" * 50 and lap.get("first-song/takes/t1.wav") == "take" * 30
    assert lap.get("first-song/versions/2026-12-01_10-00-00.txt") == "an older first line"
    assert lap.get("first-song/versions/2026-12-01_10-00-00.json") == {"at": 100.0, "why": "kept"}
    assert lap.get("ideas.json") == [{"id": "abc123", "text": "a loose line", "created": 5, "source": "pc"}]
    assert lap.get(".daily/config.json")["words"] == ["ghost"] and lap.get(".daily/log.json")["2026-12-08"]["credit"] == "prod. x"
    assert lap.get(".daily/2026-12-08/lyrics.txt") == "ghost in the day" and lap.get(".daily/2026-12-08/song.json")["daily"]["word"] == "ghost"
    told = json.load(open(os.path.join(lap.run, "rhymes-sync.json")))
    assert "first-song" in told["songs"] and ".daily/2026-12-08" in told["songs"] and told["ideas"] is True, told
    assert "first-song/beat.mp3" in lap.get("Lyrics.m3u") and "[00:01.50]first line" in lap.get("first-song/beat.lrc")
    # nothing changed: nothing goes, nothing is uploaded again
    for lib in (lap, pc, lap):
        assert (await lib.round())["sent"] is False
    assert nas.uploads == 2, nas.uploads

    # ── edits on both: lines put in at the top on the laptop, a line added on the PC ──
    lap.put("first-song/lyrics.txt", "[Intro]\nnew top\n[Verse]\nfirst line\nsecond line")
    meta = lap.get("first-song/song.json")
    lap.put("first-song/song.json", dict(meta, times=[None, None, None, 1.5, 3.0]))
    await lap.round()
    pc.put("first-song/lyrics.txt", "[Verse]\nfirst line\nsecond line\nthird line")
    meta = pc.get("first-song/song.json")
    pc.put("first-song/song.json", dict(meta, times=[None, 1.5, 3.0, 4.5], title="First Song!"))
    await pc.settle(lap)
    words = "[Intro]\nnew top\n[Verse]\nfirst line\nsecond line\nthird line"
    for lib in (pc, lap):
        assert lib.get("first-song/lyrics.txt") == words, (lib.dev.name, lib.get("first-song/lyrics.txt"))
        meta = lib.get("first-song/song.json")
        assert meta["times"] == [None, None, None, 1.5, 3.0, 4.5] and meta["title"] == "First Song!", (lib.dev.name, meta)
    assert (await pc.round())["sent"] is False and (await lap.round())["sent"] is False

    # ── a song made on the phone: fields and its words as an Automerge change ──
    phone = Remote([core.base], lap.dev.remote.token)
    clock = hlc.Clock("phone")
    nas.mkdirs("/Lyrics/.pshell/phone-song/takes")
    with open(nas.root + "/Lyrics/.pshell/phone-song/takes/p1.m4a", "wb") as handle:
        handle.write(b"p" * 40)

    def put(rid, fields, text=None):
        stamp = clock.now()
        changes = []
        if text is not None:
            fields = dict(fields, _text=True)
            doc = TextDoc(f"rhymes/{rid}", b"\x09" * 16)
            doc.set_text(text)
            changes = [{"id": rid, "data": base64.b64encode(blob).decode()} for blob in doc.changes_since([])]
        phone.push("rhymes", [{"id": rid, "fields": fields, "clocks": {k: stamp for k in fields}}], changes)

    await asyncio.to_thread(put, "s:phone-song", {"folder": "phone-song", "title": "Phone Song", "created": 9, "modified": 9,
                                                  "timed": [["from the phone", 2.0], ["second", None]],
                                                  "takes": [{"file": "p1.m4a", "name": "Phone take", "start": 2.0, "on": True,
                                                             "nas": "/Lyrics/.pshell/phone-song/takes/p1.m4a", "size": 40}]},
                            "from the phone\nsecond")
    for rid, folder in (("s:..", ".."), ("s:evil", "../evil"), ("s:.hidden", ".hidden"), ("s:a", "b"), ("d:2026-12-09", "2026-12-09"),
                        ("s:" + "x" * 78, "x" * 81)):
        await asyncio.to_thread(put, rid, {"folder": folder, "title": "bad"}, "bad")
    await pc.round()
    assert pc.get("phone-song/lyrics.txt") == "from the phone\nsecond"
    meta = pc.get("phone-song/song.json")
    assert meta["times"] == [2.0, None] and meta["title"] == "Phone Song" and meta["takes"][0]["file"] == "p1.m4a" and "nas" not in meta["takes"][0], meta
    assert pc.get("phone-song/takes/p1.m4a") == "p" * 40
    assert set(os.listdir(pc.root)) == {".daily", "first-song", "ideas.json", "Lyrics.m3u", "phone-song"}, os.listdir(pc.root)
    assert not os.path.exists(os.path.join(pc.dev.root, "evil")) and not os.path.exists(pc.path("b"))
    assert sorted(os.listdir(pc.path(".daily"))) == ["2026-12-08", "config.json", "log.json"], os.listdir(pc.path(".daily"))

    # ── a take recorded on the laptop while the NAS is away; fetched on the PC when it is back ──
    await lap.settle(pc)
    lap.nas[0] = None
    lap.put("first-song/takes/t2.wav", b"two" * 20)
    meta = lap.get("first-song/song.json")
    second = dict(clip, file="t2.wav", name="Take 2", start=5.0)
    lap.put("first-song/song.json", dict(meta, takes=meta["takes"] + [second]))
    await lap.round()
    await pc.round()
    assert pc.get("first-song/song.json")["takes"][-1]["file"] == "t2.wav" and not os.path.exists(pc.path("first-song/takes/t2.wav"))
    lap.nas[0] = nas
    await lap.round()
    await pc.round()
    assert pc.get("first-song/takes/t2.wav") == "two" * 20
    # the PC's new beat while the laptop cannot reach the NAS: kept to fetch, the words land anyway
    lap.nas[0] = None
    pc.put("first-song/beat.mp3", b"newbeat" * 10)
    pc.put("first-song/lyrics.txt", words + "\nfourth")
    await pc.round()
    await lap.round()
    assert lap.get("first-song/lyrics.txt") == words + "\nfourth" and lap.get("first-song/beat.mp3") == "beat" * 50
    assert (await lap.round())["sent"] is False and lap.adapter.meta("pending", {}), "the old beat went out"
    lap.nas[0] = nas
    assert (await lap.round())["sent"] is False
    assert lap.get("first-song/beat.mp3") == "newbeat" * 10 and not lap.adapter.meta("pending", {})

    # ── ideas, the daily config, a version kept on the laptop ──
    ideas = lap.get("ideas.json")
    lap.put("ideas.json", [{"id": "def456", "text": "from the laptop", "created": 7, "source": "laptop"}] + ideas)
    lap.put(".daily/config.json", dict(lap.get(".daily/config.json"), words=["ghost", "smoke"]))
    lap.put("first-song/versions/2026-12-02_11-00-00.txt", "kept on the laptop")
    lap.put("first-song/versions/2026-12-02_11-00-00.json", {"at": 200.0, "why": "kept"})
    await lap.round()
    await pc.round()
    assert [i["id"] for i in pc.get("ideas.json")] == ["def456", "abc123"], pc.get("ideas.json")
    assert pc.get(".daily/config.json")["words"] == ["ghost", "smoke"]
    assert pc.get("first-song/versions/2026-12-02_11-00-00.txt") == "kept on the laptop"
    # an idea and a version deleted on the PC: gone on the laptop
    pc.put("ideas.json", [i for i in pc.get("ideas.json") if i["id"] != "abc123"])
    os.remove(pc.path("first-song/versions/2026-12-01_10-00-00.txt"))
    os.remove(pc.path("first-song/versions/2026-12-01_10-00-00.json"))
    await pc.round()
    await lap.round()
    assert [i["id"] for i in lap.get("ideas.json")] == ["def456"], lap.get("ideas.json")
    assert sorted(os.listdir(lap.path("first-song/versions"))) == ["2026-12-02_11-00-00.json", "2026-12-02_11-00-00.txt"]

    # ── the phone wants the day kept: the PC starts it once ──
    await asyncio.to_thread(put, "d:2026-12-08", {"keep": 1234.0})
    await pc.round()
    await pc.round()
    assert [k for k in kept if k[0] == "pc-r"] == [("pc-r", "2026-12-08")], kept
    assert (await pc.round())["sent"] is False

    # ── a song deleted on the laptop goes to the trash on the PC ──
    shutil.rmtree(lap.path("phone-song"))
    await lap.round()
    await pc.round()
    assert not os.path.exists(pc.path("phone-song")) and trashed[-1] == pc.path("phone-song"), trashed[-3:]

    # ── a device joining with words of its own in a song of the same name: kept as a song ──
    late = Lyrics(await device(admin, core, "late-r", os.path.join(tmp, "late-r")), nas, kept)
    late.put("first-song/song.json", {"title": "Mine", "times": [], "takes": []})
    late.put("first-song/lyrics.txt", "the late device's words")
    await late.round()
    assert late.get("first-song/lyrics.txt") == words + "\nfourth"
    copy = f"first-song-{adapters.host()}"
    assert late.get(f"{copy}/lyrics.txt") == "the late device's words" and late.get(f"{copy}/song.json")["title"] == f"Mine ({adapters.host()})"
    await pc.round()
    assert pc.get(f"{copy}/lyrics.txt") == "the late device's words"
    await late.settle(pc, lap)
    for lib in (late, pc, lap):
        assert (await lib.round())["sent"] is False, lib.dev.name


async def main():
    texts()
    await flow()


if __name__ == "__main__":
    run(main)
