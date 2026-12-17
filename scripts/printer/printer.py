#!/usr/bin/env python3
"""The 3D printer daemon between the shell and an Anycubic Kobra S1.

Started by core/services/Printer.qml; reads one JSON command per line on
stdin and writes one JSON event per line on stdout.

- Watches the inbox folder (where OrcaSlicer exports to): a G-code that
  lands there moves into a job folder of its own under `jobs`, is read for
  its filaments, turned into a 3D instance table (mesh.py) and layer
  pictures (gcode.py), and the shell hears `arrived` and opens the panel.
- Keeps the printer's LAN MQTT session (kobra.py): status, temperatures,
  the job's progress, the ACE's slots, the chamber light.
- Without an ACE (the printer answers with no box) the filament is the one on
  the printer's own holder (`extfilbox`), given as `direct` with the slots.
- Prints a job: upload over the printer's OctoPrint-style API, then start
  it over MQTT with the slots picked for each of the file's filaments.
- Keeps a history of the prints that ended (history.json), also of the
  last one that ended while it was not running, as the printer remembers it.
- A model (STL, 3MF, OBJ, STEP) in the inbox becomes a job that is sliced
  here with OrcaSlicer (slicer.py) – with the profile, plate, supports and
  infill the panel asks for, and the filament of the ACE slot each of the
  model's colours is printed from; a 3MF of several plates gives a G-code
  each. An STL can be laid on one of its faces first (placement.py). A
  sliced 3MF (.gcode.3mf) is taken as its plates' G-code. A slicer profile
  (.json, or an Orca or Bambu bundle) in the inbox is imported into Orca's.

Commands: config {address, inbox, jobs, cache, history} (first, once) ·
refresh · print {id, mapping: [{tool, slot}], settings (pauses: [layer], pauseCode)} ·
curve {id} · carry {id, layer, mapping,
zMode, zNow} · pause · resume ·
stop · light {on} · camera {on} · speed {mode} · dry {on, temp, minutes} ·
ace · recolor {id, mapping, colours} · forget {id} · rerender {id} · slice {id, settings} · plate {id, plate} ·
lay {id, face} · unlay {id} · profiles · import {path} · add {paths}
Events: ready · conn · status · progress · ace · light · jobs · arrived ·
render · upload · started · curve {id, layers, seconds} · answer · history · ended · profiles ·
imported · error
"""

import ctypes
import ctypes.util
import hashlib
import json
import os
import queue
import re
import shutil
import struct
import subprocess
import sys
import threading
import time

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import gcode  # noqa: E402
import kobra  # noqa: E402
import mesh  # noqa: E402
import placement  # noqa: E402
import resume  # noqa: E402
import slicer  # noqa: E402

IN_CLOSE_WRITE = 0x08
IN_MOVED_TO = 0x80
SUFFIXES = (".gcode",) + slicer.MODELS + slicer.PROFILES
# what a job is in while it runs; anything else (or none) means it ended
ACTIVE = {"preheating", "auto_leveling", "vibrating", "flow_calibrating", "printing", "pausing", "paused",
          "resuming", "resumed", "stopping", "updated", "downloading", "checking"}
ENDINGS = {"finished": "finished", "stoped": "stopped", "stopped": "stopped", "canceled": "stopped", "failed": "failed"}
# the "slot" of the printer's own spool holder, for a printer without an ACE
DIRECT = 100
# the preview of a job as this version draws it; older ones are drawn again
PREVIEW = 3

out_lock = threading.Lock()


def emit(event, **fields):
    fields["ev"] = event
    line = json.dumps(fields, separators=(",", ":"))
    with out_lock:
        sys.stdout.write(line + "\n")
        sys.stdout.flush()


def now_ms():
    return int(time.time() * 1000)


def remote_name(name):
    return re.sub(r"[^\w.+()-]+", "_", name)


def kind_of(name):
    lower = name.lower()
    if lower.endswith(".gcode.3mf"):
        return "sliced"
    if lower.endswith(".gcode"):
        return "gcode"
    if lower.endswith(slicer.MODELS):
        return "model"
    if lower.endswith(slicer.PROFILES):
        return "profile"
    return ""


def stem_of(name):
    return re.sub(r"\.(gcode\.3mf|gcode|stl|3mf|obj|step|stp)$", "", name, flags=re.I)


class Jobs:
    """The job folders: <jobs>/<id>/{<file>, job.json}; pictures in <cache>/<id>."""

    def __init__(self, root, cache):
        self.root = root
        self.cache = cache
        self.lock = threading.Lock()
        self.items = {}
        self.renders = queue.Queue()
        os.makedirs(root, exist_ok=True)
        os.makedirs(cache, exist_ok=True)
        for name in os.listdir(root):
            job = self._load(name)
            if job:
                job.setdefault("remote", remote_name(job["name"]))
                job["slicing"] = False
                self.items[job["id"]] = job
                if job.get("file") and (job.get("previewVersion") != PREVIEW or not os.path.exists(os.path.join(job["preview"], "model.bin"))):
                    self.renders.put(job["id"])
        threading.Thread(target=self._renderer, daemon=True).start()

    def _load(self, name):
        try:
            with open(os.path.join(self.root, name, "job.json")) as source:
                job = json.load(source)
        except (OSError, ValueError):
            return None
        job["id"] = name
        job["dir"] = os.path.join(self.root, name)
        job["preview"] = self.preview_of(job)
        return job

    def preview_of(self, job):
        return os.path.join(self.cache, job["id"], str(job.get("previewKey", 0)))

    def save(self, job):
        kept = {k: v for k, v in job.items() if k not in ("dir", "preview", "slicing")}
        path = os.path.join(job["dir"], "job.json")
        with open(path + ".tmp", "w") as target:
            json.dump(kept, target, indent=1)
        os.replace(path + ".tmp", path)

    def publish(self):
        with self.lock:
            jobs = sorted(self.items.values(), key=lambda job: job.get("added", 0), reverse=True)
            emit("jobs", jobs=jobs)

    def by_remote(self, filename):
        with self.lock:
            matches = [job for job in self.items.values()
                       if filename and filename in (job.get("remote"), (job.get("carried") or {}).get("remote"))]
        return max(matches, key=lambda job: job.get("printed", 0)) if matches else None

    def take(self, path, defaults=None):
        """Moves a new file from the inbox into a job folder of its own: a G-code
        as it is, a sliced 3MF as its plates, a model to be sliced."""
        name = os.path.basename(path)
        kind = kind_of(name)
        stem = re.sub(r"[^\w.+()-]+", "_", stem_of(name))[:80]
        ident = time.strftime("%Y%m%d-%H%M%S-") + stem
        folder = os.path.join(self.root, ident)
        os.makedirs(folder, exist_ok=True)
        target = os.path.join(folder, name)
        shutil.move(path, target)
        job = {"id": ident, "name": name, "kind": "gcode", "file": target, "added": now_ms(), "status": "new", "meta": None,
               "frames": 0, "remote": remote_name(name), "dir": folder, "previewKey": 0}
        if kind == "sliced":
            plates = slicer.sliced_plates(target, os.path.join(folder, "plates"))
            job.update(kind="sliced", source=target, plates=len(plates), plate=1, file=plates[0] if plates else "",
                       remote=remote_name(f"{stem_of(name)}_p1.gcode"))
        elif kind == "model":
            job.update(kind="model", source=target, file="", plates=0, plate=1, status="unsliced",
                       format=os.path.splitext(name)[1].lower().lstrip("."),
                       filaments=slicer.model_filaments(target), slice=dict(defaults or {}), sliceError="")
        job["preview"] = self.preview_of(job)
        with self.lock:
            self.items[ident] = job
        self.save(job)
        if job["file"]:
            self.renders.put(ident)
        return job

    def plate_file(self, job, plate):
        return os.path.join(job["dir"], "plates", f"plate_{plate}.gcode")

    def update(self, ident, **fields):
        with self.lock:
            job = self.items.get(ident)
            if not job:
                return None
            job.update(fields)
        self.save(job)
        self.publish()
        return job

    def recolor(self, ident, mapping, colours):
        """Another slot of the same material: the part takes its colour, nothing is sliced."""
        job = self.items.get(ident)
        if not job or not job.get("shape"):
            return
        old = job["preview"]
        key = int(job.get("previewKey", 0)) + 1
        new = os.path.join(self.cache, ident, str(key))
        # a new folder with a new file: the panel sees the path change and
        # loads it; the old file is only removed (never rewritten) – the
        # panel still has it mapped
        shutil.copytree(old, new, ignore=shutil.ignore_patterns("model.bin"))
        mesh.recolor(os.path.join(old, "model.bin"), os.path.join(new, "model.bin"),
                     {int(tool): colour for tool, colour in colours.items()})
        meta = dict(job.get("meta") or {})
        meta["filaments"] = [dict(f, color=colours.get(str(f["tool"]), colours.get(f["tool"], f["color"]))) for f in meta.get("filaments", [])]
        fields = {"previewKey": key, "preview": new, "meta": meta, "mapping": mapping}
        if job.get("kind") == "model":
            fields["slice"] = dict(job.get("slice") or {}, mapping=mapping,
                                   filaments=[dict(f, color=colours.get(str(f["tool"]), f.get("color"))) for f in (job.get("slice") or {}).get("filaments", [])])
        self.update(ident, **fields)
        # the panel has moved on to the new folder by then
        threading.Timer(5, shutil.rmtree, args=(old,), kwargs={"ignore_errors": True}).start()

    def forget(self, ident):
        with self.lock:
            job = self.items.pop(ident, None)
        if not job:
            return
        # into the trash, not gone: a print may be wanted again
        if subprocess.run(["gio", "trash", job["dir"]], capture_output=True).returncode != 0:
            shutil.rmtree(job["dir"], ignore_errors=True)
        shutil.rmtree(job["preview"], ignore_errors=True)
        self.publish()

    def _renderer(self):
        while True:
            ident = self.renders.get()
            job = self.items.get(ident)
            if not job:
                continue
            try:
                model = gcode.read(job["file"])
                old = os.path.join(self.cache, ident)
                key = int(job.get("previewKey", 0)) + 1
                # a new folder each time: the panel sees the path change and loads it
                shutil.rmtree(old, ignore_errors=True)
                job["previewKey"] = key
                job["preview"] = self.preview_of(job)
                os.makedirs(job["preview"], exist_ok=True)
                self.update(ident, meta=model["meta"], frames=0, shape=None, rendering=True, previewKey=key, preview=job["preview"])
                shape = mesh.write(model, os.path.join(job["preview"], "model.bin"))
                # the part turns in the panel as soon as it is there
                self.update(ident, shape=shape)
                last = [0.0]

                def progress(done, total):
                    if time.monotonic() - last[0] > 0.25 or done == total:
                        last[0] = time.monotonic()
                        emit("render", id=ident, done=done, total=total)

                frames = gcode.render(model, job["preview"], progress)
                del model
                self.update(ident, frames=frames, marks=gcode.frame_layers(job["meta"]["layers"]),
                            previewVersion=PREVIEW, rendering=False)
            except Exception as error:  # a broken file must not stop the daemon
                self.update(ident, rendering=False)
                emit("error", what="render", id=ident, msg=str(error))


class History:
    """The prints that ended: [{key, name, job, ended, minutes, result, progress, layers, grams, filaments}]."""

    def __init__(self, path, jobs):
        self.path = path
        self.jobs = jobs
        try:
            with open(path) as source:
                self.items = json.load(source)
        except (OSError, ValueError):
            self.items = []

    def publish(self):
        emit("history", items=self.items[-500:])

    def record(self, project, result, live):
        name = project.get("filename") or "?"
        key = f"{name}|{project.get('total_layers')}|{project.get('print_time')}|{result}"
        if any(item.get("key") == key for item in self.items[-50:]):
            return
        job = self.jobs.by_remote(name)
        meta = (job or {}).get("meta") or {}
        share = 1.0 if result == "finished" else min(1.0, max(0.0, (project.get("progress") or 0) / 100))
        entry = {
            "key": key,
            "name": name,
            "job": job["id"] if job else "",
            "ended": now_ms() if live else 0,
            "minutes": project.get("print_time") or 0,
            "result": result,
            "progress": project.get("progress") or 0,
            "layers": project.get("total_layers") or 0,
            "grams": round((meta.get("grams") or 0) * share, 1),
            "filaments": [{"color": f.get("color"), "type": f.get("type"), "grams": round((f.get("grams") or 0) * share, 1)}
                          for f in meta.get("filaments", [])],
        }
        self.items.append(entry)
        os.makedirs(os.path.dirname(self.path), exist_ok=True)
        with open(self.path + ".tmp", "w") as target:
            json.dump(self.items, target, indent=1)
        os.replace(self.path + ".tmp", self.path)
        self.publish()
        if live:
            emit("ended", **entry)


class Slicing:
    """Slices model jobs, one at a time; a newer request for a job replaces
    one that still waits. Orca's presets are read again after an import."""

    def __init__(self, jobs, printing):
        self.jobs = jobs
        # the job the printer is on now (its G-code is not sliced anew)
        self.printing = printing
        self.cond = threading.Condition()
        self.pending = {}
        self._presets = None
        # the placed STL is written by lay() and read by a slice
        self.placing = threading.Lock()
        threading.Thread(target=self._run, daemon=True).start()
        threading.Thread(target=self._watch, daemon=True).start()

    def presets(self, fresh=False):
        if fresh or self._presets is None:
            self._presets = slicer.Presets()
        return self._presets

    def bed(self):
        machine = self.presets().flat(self.presets().machine_path())
        try:
            points = [tuple(float(v) for v in p.split("x")) for p in machine.get("printable_area", [])]
            return [max(p[0] for p in points), max(p[1] for p in points)]
        except (ValueError, TypeError):
            return [250.0, 250.0]

    def profiles(self, fresh=False):
        presets = self.presets(fresh)
        emit("profiles", available=bool(slicer.executable()), processes=presets.processes(), filaments=presets.filaments(),
             beds=slicer.BEDS[1:5], bed=presets.bed, process=presets.process, filament=presets.filament, machine=presets.machine_name)

    def _watch(self):
        """A preset saved in Orca (or imported) after a model was sliced: the list is
        read anew and every model sliced with it is sliced again – but not the one
        printing now (that one when the print is over)."""
        stamp = None
        busy = None
        check = True
        while True:
            now = slicer.user_stamp()
            if now != stamp:
                if stamp is not None:
                    self.profiles(fresh=True)
                stamp = now
                check = True
            if self.printing() != busy:
                busy = self.printing()
                check = True
            if check:
                check = not self.stale()
            time.sleep(3)

    def stale(self):
        """Slices again what is old; False while the printer's job is not known yet."""
        busy = self.printing()
        if busy is None:
            return False
        presets = self.presets()
        for job in list(self.jobs.items.values()):
            if job.get("kind") != "model" or job.get("slicing") or not job.get("file") or job["id"] in self.pending:
                continue
            # the one printing, and one just sent that the printer has not named yet
            if job["id"] == busy or job.get("status") == "uploading" or now_ms() - job.get("printed", 0) < 120000:
                continue
            settings = job.get("slice") or {}
            if not settings.get("process"):
                continue
            filaments = settings.get("filaments") or job.get("filaments") or []
            made = slicer.signature(presets, settings["process"], filaments, settings)
            if not made:
                continue
            if not job.get("profileSig"):
                # sliced before this was kept: old when a preset changed after the slice
                if self.newest() * 1000 <= job.get("sliced", 0):
                    self.jobs.update(job["id"], profileSig=made)
                    continue
            elif job["profileSig"] == made:
                continue
            self.request(job["id"], dict(settings))
        return True

    @staticmethod
    def newest():
        return max((mtime for _path, mtime in slicer.user_stamp()), default=0) / 1e9

    def request(self, ident, settings):
        with self.cond:
            self.pending[ident] = settings
            self.cond.notify()

    def _run(self):
        while True:
            with self.cond:
                while not self.pending:
                    self.cond.wait()
                ident, settings = next(iter(self.pending.items()))
                del self.pending[ident]
            try:
                self._slice(ident, settings)
            except Exception as error:  # a model Orca cannot take must not stop the daemon
                self.jobs.update(ident, slicing=False, sliceError=str(error))
                emit("error", what="slice", id=ident, msg=str(error))

    def placed(self, job, fresh=False):
        """The STL as it lies on the bed (placement.py), made on first use; its faces with it."""
        path = os.path.join(job["dir"], "placed.stl")
        if fresh or not os.path.exists(path):
            triangles = placement.place(placement.read_stl(job["source"]), self.bed())
            placement.write_stl(path, triangles)
            self.faces(job, triangles)
        return path

    def faces(self, job, triangles):
        found = placement.faces(triangles)
        target = os.path.join(job["dir"], "faces.json")
        summary = placement.write_faces(target, found)
        self.jobs.update(job["id"], faces=summary, facesFile=target, facesKey=now_ms())

    def lay(self, ident, index):
        job = self.jobs.items.get(ident)
        if not job or job.get("format") != "stl":
            return
        faces = job.get("faces") or []
        if not 0 <= index < len(faces):
            return
        with self.placing:
            path = self.placed(job)
            triangles, _rotation = placement.lay(placement.read_stl(path), faces[index]["normal"], self.bed())
            placement.write_stl(path, triangles)
            self.faces(job, triangles)
        settings = dict(job.get("slice") or {}, orient=False)
        self.request(ident, settings)

    def unlay(self, ident):
        job = self.jobs.items.get(ident)
        if not job or job.get("format") != "stl":
            return
        with self.placing:
            self.placed(job, fresh=True)
        self.request(ident, dict(job.get("slice") or {}, orient=False))

    def _slice(self, ident, settings):
        job = self.jobs.items.get(ident)
        if not job or job.get("kind") != "model":
            return
        self.jobs.update(ident, slicing=True, sliceError="", slice=settings)
        stl = job.get("format") == "stl"
        orient = bool(settings.get("orient"))
        filaments = settings.get("filaments") or job.get("filaments") or [{"tool": 0, "type": "PLA", "color": [220, 220, 220]}]
        started = time.monotonic()
        with self.placing:
            if stl and not orient:
                model = self.placed(job)
                arrange = False
            else:
                model = job["source"]
                # a 3MF keeps the plates it was made with
                arrange = job.get("format") != "3mf"
                if stl:
                    self.jobs.update(ident, faces=[])
            options = dict(settings, arrange=arrange, orient=orient and job.get("format") != "3mf")
            plates, error = slicer.slice_model(self.presets(), model, os.path.join(job["dir"], "plates"),
                                               settings.get("process") or "", filaments, options)
        if error:
            self.jobs.update(ident, slicing=False, sliceError=error, status="unsliced")
            emit("error", what="slice", id=ident, msg=error)
            return
        plate = min(max(1, int(job.get("plate") or 1)), len(plates))
        self.jobs.update(ident, slicing=False, plates=len(plates), plate=plate, file=plates[plate - 1], status="new",
                         remote=remote_name(f"{stem_of(job['name'])}_p{plate}.gcode"), sliced=now_ms(),
                         sliceSeconds=round(time.monotonic() - started, 1),
                         profileSig=slicer.signature(self.presets(), settings.get("process") or "", filaments, settings))
        self.jobs.renders.put(ident)


def watch(inbox, arrived):
    """Calls arrived(path) for every G-code that is complete in the inbox."""
    os.makedirs(inbox, exist_ok=True)
    libc = ctypes.CDLL(ctypes.util.find_library("c"), use_errno=True)
    fd = libc.inotify_init1(0)
    if fd < 0 or libc.inotify_add_watch(fd, inbox.encode(), IN_CLOSE_WRITE | IN_MOVED_TO) < 0:
        emit("error", what="watch", msg=f"cannot watch {inbox}")
        return
    # what lay there before the daemon came up
    for name in sorted(os.listdir(inbox)):
        if name.lower().endswith(SUFFIXES):
            arrived(os.path.join(inbox, name))
    header = struct.Struct("iIII")
    while True:
        data = os.read(fd, 65536)
        offset = 0
        while offset < len(data):
            _wd, _mask, _cookie, length = header.unpack_from(data, offset)
            name = data[offset + header.size:offset + header.size + length].rstrip(b"\0").decode(errors="replace")
            offset += header.size + length
            if name.lower().endswith(SUFFIXES) and not name.startswith("."):
                arrived(os.path.join(inbox, name))


class Printer:
    """The MQTT session, kept up; what the printer reports, passed on."""

    def __init__(self, address, history):
        self.address = address
        self.history = history
        self.link = None
        self.creds = None
        self.wake = threading.Event()
        self.busy = False
        self.ace = {}
        # the spool on the printer's own holder: {type, color, loaded}
        self.holder = {}
        self.ace_known = False
        # empty answers of the ACE while the holder has not answered yet
        self.bare = 0
        self.project = None
        self.seen_last = False
        self.started = time.monotonic()
        threading.Thread(target=self._keep, daemon=True).start()

    def printing(self):
        """The id of the job the printer is on now, when it is one of ours; None while
        that is not known yet (the printer has not answered, and may – 30 s)."""
        if not self.seen_last and time.monotonic() - self.started < 30:
            return None
        project = self.project
        job = self.history.jobs.by_remote(project.get("filename")) if project else None
        return job["id"] if job else ""

    def _keep(self):
        delay = 3
        while True:
            try:
                self.creds = kobra.handshake(self.address)
                self.link = kobra.Link(self.creds, self._report)
            except (kobra.HandshakeError, OSError) as error:
                emit("conn", online=False, error=str(error))
                self.wake.wait(delay)
                self.wake.clear()
                delay = min(60, delay * 2)
                continue
            delay = 3
            emit("conn", online=True, name=self.creds["name"], camera=self.creds["camera"])
            self.refresh()
            ticks = 0
            while not self.link.closed.wait(5 if self.busy else 15):
                ticks += 1
                try:
                    self.link.publish("info", "query")
                    # the ACE says nothing on its own while a print runs steadily
                    if ticks % 4 == 0:
                        self.link.publish("multiColorBox", "getInfo")
                        self.link.publish("extfilbox", "getInfo")
                        self.link.publish("light", "query")
                except OSError:
                    break
            emit("conn", online=False, error="connection lost")

    def refresh(self):
        if self.link and not self.link.closed.is_set():
            try:
                for kind, action in (("info", "query"), ("multiColorBox", "getInfo"), ("extfilbox", "getInfo"), ("light", "query")):
                    self.link.publish(kind, action)
            except OSError:
                pass
        else:
            self.wake.set()

    def send(self, kind, action, data, slicer=False):
        if not self.link or self.link.closed.is_set():
            raise OSError("printer offline")
        return self.link.publish(kind, action, data, slicer=slicer)

    def _ended(self, project, live):
        result = ENDINGS.get(str(project.get("state")), "finished" if (project.get("progress") or 0) >= 100 else "stopped")
        self.history.record(project, result, live)

    def _report(self, kind, message):
        data = message.get("data")
        if kind == "info" and isinstance(data, dict):
            self.busy = data.get("state") == "busy"
            project = data.get("project")
            active = project if project and str(project.get("state")) in ACTIVE else None
            if self.project and not active:
                ended = project or data.get("last_project") or {}
                self._ended(dict(self.project, **{k: v for k, v in ended.items() if v is not None}), True)
            elif not self.seen_last and data.get("last_project") and not active:
                # the last print, which ended while nobody listened
                self._ended(data["last_project"], False)
            self.seen_last = True
            self.project = active
            emit("status", state=data.get("state", ""), temps=data.get("temp") or {}, project=project,
                 last=data.get("last_project"), firmware=data.get("version", ""), speed=data.get("print_speed_mode"),
                 fan=data.get("fan_speed_pct"), auxFan=data.get("aux_fan_speed_pct"), boxFan=data.get("box_fan_level"))
        elif kind == "tempature" and isinstance(data, dict):
            emit("status", temps=data)
        elif kind == "print" and isinstance(data, dict) and "progress" in data:
            emit("progress", **{k: data.get(k) for k in ("progress", "curr_layer", "total_layers", "remain_time", "print_time", "filename", "state")})
        elif kind == "print" and message.get("action") in ("start", "pause", "resume", "stop", "update"):
            emit("answer", action=message.get("action"), code=message.get("code"), state=message.get("state"), msg=message.get("msg"))
            self.link.publish("info", "query")
        elif kind == "light" and isinstance(data, dict):
            light = (data.get("lights") or [data])[0]
            if "status" in light:
                emit("light", on=bool(light.get("status")), brightness=light.get("brightness", 0))
        elif kind == "video":
            emit("answer", action=f"video:{message.get('action')}", code=message.get("code"), state=message.get("state"), msg=message.get("msg"))
        elif kind == "multiColorBox" and isinstance(data, dict):
            if message.get("action") == "getInfo" and data.get("multi_color_box") == []:
                # taken off the printer: what it held is gone
                self.ace = {}
                self.ace_known = True
                self.bare += 1
            for box in data.get("multi_color_box") or []:
                self.ace_known = True
                known = self.ace.setdefault(box.get("id", 0), {"slots": {}})
                for key in ("loaded_slot", "temp", "drying_status", "status"):
                    if box.get(key) is not None:
                        known[key] = box[key]
                humidity = box.get("humidity") or (box.get("drying_status") or {}).get("humidity")
                if humidity:
                    known["humidity"] = humidity
                for slot in box.get("slots") or []:
                    known["slots"][slot.get("index", 0)] = slot
            self._slots()
        elif kind == "extfilbox" and isinstance(data, dict) and "type" in data:
            self.holder = data
            self._slots()

    def _slots(self):
        """What can be printed from: the ACE's slots, or without one the printer's holder."""
        if not self.ace_known:
            return
        if not self.ace and not self.holder and self.bare < 2:
            # the holder answers in a moment; a guessed material would slice for it
            return
        boxes = []
        for ident, box in sorted(self.ace.items()):
            slots = [{
                "box": ident, "index": index, "slot": ident * 4 + index,
                "type": slot.get("type", ""), "color": (slot.get("color") or [0, 0, 0])[:3],
                "percent": slot.get("consumables_percent", 0), "status": slot.get("status", 0),
                "sku": slot.get("sku", ""),
            } for index, slot in sorted(box["slots"].items())]
            boxes.append({"id": ident, "loaded": box.get("loaded_slot", -1), "humidity": box.get("humidity"),
                          "temp": box.get("temp"), "drying": box.get("drying_status"), "slots": slots})
        direct = None if boxes else {
            "box": -1, "index": 0, "slot": DIRECT, "direct": True, "type": self.holder.get("type") or "PLA",
            "color": (self.holder.get("color") or [200, 200, 200])[:3], "percent": 0, "status": 0, "sku": "",
            "loaded": self.holder.get("loaded", 1) != 0}
        emit("ace", boxes=boxes, direct=direct)


def printed_file(job):
    """The G-code the printer got last time (a model sliced again since keeps it)."""
    kept = os.path.join(job["dir"], "printed.gcode")
    return kept if os.path.exists(kept) else job["file"]


def job_curve(job):
    """The job's filament curve (gcode.curve), kept beside it until its G-code changes."""
    path = job["file"]
    cache = os.path.join(job["dir"], "curve.json")
    stamp = os.path.getmtime(path)
    try:
        with open(cache) as source:
            kept = json.load(source)
        if kept.get("file") == path and kept.get("stamp") == stamp:
            return kept["curve"]
    except (OSError, ValueError, KeyError):
        pass
    made = gcode.curve(path)
    with open(cache + ".part", "w") as out:
        json.dump({"file": path, "stamp": stamp, "curve": made}, out)
    os.replace(cache + ".part", cache)
    return made


def print_job(printer, jobs, job, mapping, settings, carry=None):
    """Uploads and starts a job; with `carry` ({file, remote, layer, …}) the
    G-code resume.py made to carry on a stopped print of it."""
    ident = job["id"]
    remote = carry["remote"] if carry else job.get("remote") or remote_name(job["name"])
    path = carry["file"] if carry else job["file"]
    try:
        # filament swaps / colour changes written into the G-code (filament pauseBy "gcode")
        pauses = [int(layer) for layer in settings.get("pauses") or [] if int(layer) > 1]
        if pauses and not carry:
            path = gcode.add_pauses(path, os.path.join(job["dir"], "paused.gcode"), pauses, str(settings.get("pauseCode") or "M600"))
        size = os.path.getsize(path)
        jobs.update(ident, status="uploading")
        emit("upload", id=ident, sent=0, size=size)
        md5 = hashlib.md5()
        with open(path, "rb") as source:
            while chunk := source.read(1 << 20):
                md5.update(chunk)
        if not carry:
            # kept for carrying on from a layer, should this print be stopped
            shutil.copyfile(path, os.path.join(job["dir"], ".printed.gcode"))
            os.replace(os.path.join(job["dir"], ".printed.gcode"), os.path.join(job["dir"], "printed.gcode"))
        kobra.upload(printer.address, path, remote)
        emit("upload", id=ident, sent=size, size=size)
        filaments = {f["tool"]: f for f in (job.get("meta") or {}).get("filaments", [])}
        slots = {}
        for box_id, box in printer.ace.items():
            for index, slot in box["slots"].items():
                slots[box_id * 4 + index] = slot
        direct = any(pick["slot"] == DIRECT for pick in mapping)
        if direct and len(filaments) > 1:
            raise ValueError(f"{len(filaments)} filaments need an ACE")
        boxes = []
        for pick in [] if direct else mapping:
            filament = filaments.get(pick["tool"], {})
            slot = slots.get(pick["slot"], {})
            boxes.append({
                "paint_index": pick["tool"],
                "ams_index": pick["slot"],
                "paint_color": list(filament.get("color", [255, 255, 255]))[:3] + [255],
                "ams_color": list(slot.get("color", [255, 255, 255]))[:3] + [255],
                "material_type": slot.get("type") or filament.get("type", "PLA"),
            })
        data = {
            "taskid": "-1",
            "filename": remote,
            "filepath": "/",
            "filetype": 1,
            "task_mode": 1,
            "project_type": 1,
            "filesize": size,
            "md5": md5.hexdigest(),
            # carrying on: no levelling or calibration – the part is on the bed
            "task_settings": {
                "auto_leveling": 0 if carry else int(bool(settings.get("leveling", True))),
                "vibration_compensation": 0 if carry else int(bool(settings.get("vibration", False))),
                "flow_calibration": 0 if carry else int(bool(settings.get("flow", False))),
            },
        }
        # always there: a start without it is refused (10115)
        data["ams_settings"] = {"use_ams": bool(boxes), "ams_box_mapping": boxes}
        # the printer indexes the file a moment after the upload
        time.sleep(1.5)
        printer.send("print", "start", data, slicer=True)
        if carry:
            jobs.update(ident, status="sent", printed=now_ms(), carried={k: v for k, v in carry.items() if k != "file"})
        else:
            jobs.update(ident, status="sent", remote=remote, printed=now_ms(), mapping=mapping, carried=None)
        emit("started", id=ident, remote=remote)
    except Exception as error:
        jobs.update(ident, status="failed")
        emit("error", what="print", id=ident, msg=str(error))


def main():
    emit("ready")
    first = sys.stdin.readline()
    if not first:
        return
    config = json.loads(first)
    home = os.path.expanduser("~")
    inbox = os.path.expanduser(config.get("inbox") or f"{home}/Prints/inbox")
    jobs = Jobs(os.path.expanduser(config.get("jobs") or f"{home}/Prints/jobs"), os.path.expanduser(config["cache"]))
    history = History(os.path.expanduser(config.get("history") or f"{home}/.local/state/pshell/printer-history.json"), jobs)
    jobs.publish()
    history.publish()
    printer = Printer(config["address"], history)
    slicing = Slicing(jobs, printer.printing)

    def arrived(path):
        # Orca writes in one go, but a copy may still be growing: wait for a still size
        size = -1
        for _ in range(40):
            try:
                now = os.path.getsize(path)
            except OSError:
                return
            if now == size and now > 0:
                break
            size = now
            time.sleep(0.25)
        if kind_of(os.path.basename(path)) == "profile":
            try:
                imported = slicing.presets().import_file(path)
                os.remove(path)
            except (OSError, ValueError) as error:
                emit("error", what="import", msg=str(error))
                return
            emit("imported", names=[name for _kind, name in imported], kinds=[kind for kind, _name in imported])
            slicing.profiles(fresh=True)
            return
        try:
            job = jobs.take(path)
        except (OSError, ValueError) as error:
            emit("error", what="inbox", msg=str(error))
            return
        jobs.publish()
        emit("arrived", id=job["id"])
        printer.refresh()

    threading.Thread(target=watch, args=(inbox, arrived), daemon=True).start()

    for line in sys.stdin:
        try:
            command = json.loads(line)
        except ValueError:
            continue
        op = command.get("op")
        try:
            if op == "refresh":
                printer.refresh()
            elif op == "print":
                job = jobs.items.get(command.get("id"))
                if job:
                    threading.Thread(target=print_job, args=(printer, jobs, job, command.get("mapping") or [], command.get("settings") or {}), daemon=True).start()
            elif op == "curve":
                job = jobs.items.get(command.get("id"))
                if job:
                    def curve(job=job):
                        try:
                            emit("curve", id=job["id"], **job_curve(job))
                        except (OSError, ValueError) as error:
                            emit("error", what="curve", id=job["id"], msg=str(error))
                    threading.Thread(target=curve, daemon=True).start()
            elif op == "carry":
                job = jobs.items.get(command.get("id"))
                if job:
                    layer = int(command.get("layer") or 0)
                    target = os.path.join(job["dir"], f"from-{layer}.gcode")
                    made = resume.make(printed_file(job), target, layer, command.get("zMode") or "homed", float(command.get("zNow") or 0),
                                       direct=any(pick["slot"] == DIRECT for pick in command.get("mapping") or []))
                    carry = dict(made, file=target, remote=remote_name(f"{stem_of(job['name'])}_from{layer}.gcode"))
                    threading.Thread(target=print_job, args=(printer, jobs, job, command.get("mapping") or [], {}, carry), daemon=True).start()
            elif op in ("pause", "resume", "stop"):
                printer.send("print", op, {"taskid": "-1"}, slicer=True)
            elif op == "recolor":
                jobs.recolor(command.get("id"), command.get("mapping") or [], command.get("colours") or {})
            elif op == "ace":
                # what the ACE holds now: asked, not changed
                printer.send("multiColorBox", "getInfo", None)
                printer.send("extfilbox", "getInfo", None)
            elif op == "speed":
                printer.send("print", "update", {"taskid": "-1", "settings": {"print_speed_mode": int(command.get("mode", 2))}})
            elif op == "light":
                on = bool(command.get("on"))
                printer.send("light", "control", {"type": 2, "status": int(on), "brightness": 100 if on else 0})
                emit("light", on=on, brightness=100 if on else 0)
            elif op == "camera":
                printer.send("video", "startCapture" if command.get("on") else "stopCapture", None)
            elif op == "dry":
                status = {"status": 1, "target_temp": int(command.get("temp", 45)), "duration": int(command.get("minutes", 240))} if command.get("on") else {"status": 0}
                printer.send("multiColorBox", "setDry", {"multi_color_box": [{"id": int(command.get("box", 0)), "drying_status": status}]})
                printer.send("multiColorBox", "getInfo", None)
            elif op == "forget":
                jobs.forget(command.get("id"))
            elif op == "rerender":
                if command.get("id") in jobs.items:
                    jobs.renders.put(command["id"])
            elif op == "slice":
                if command.get("id") in jobs.items:
                    slicing.request(command["id"], command.get("settings") or {})
            elif op == "plate":
                job = jobs.items.get(command.get("id"))
                plate = int(command.get("plate") or 1)
                if job and 1 <= plate <= int(job.get("plates") or 0):
                    jobs.update(job["id"], plate=plate, file=jobs.plate_file(job, plate),
                                remote=remote_name(f"{stem_of(job['name'])}_p{plate}.gcode"))
                    jobs.renders.put(job["id"])
            elif op == "lay":
                threading.Thread(target=slicing.lay, args=(command.get("id"), int(command.get("face", -1))), daemon=True).start()
            elif op == "unlay":
                threading.Thread(target=slicing.unlay, args=(command.get("id"),), daemon=True).start()
            elif op == "profiles":
                threading.Thread(target=slicing.profiles, args=(True,), daemon=True).start()
            elif op == "add":
                # files dropped on the panel: into the inbox under a hidden name, then
                # moved in whole – the watcher takes them as if exported there
                for path in command.get("paths") or []:
                    path = os.path.expanduser(path)
                    if not os.path.isfile(path) or os.path.dirname(os.path.abspath(path)) == os.path.abspath(inbox):
                        continue
                    name = os.path.basename(path)
                    part = os.path.join(inbox, f".{name}.part")
                    shutil.copyfile(path, part)
                    os.replace(part, os.path.join(inbox, name))
            elif op == "import":
                imported = slicing.presets().import_file(os.path.expanduser(command.get("path", "")))
                emit("imported", names=[name for _kind, name in imported], kinds=[kind for kind, _name in imported])
                slicing.profiles(fresh=True)
        except Exception as error:  # one bad command must not stop the daemon
            emit("error", what=op, msg=str(error))


if __name__ == "__main__":
    main()
