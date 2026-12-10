"""Canvas: the monitors of the PCs' shells (niri-canvas, docs/niri-canvas.md),
seen and steered from the phone, plus history and scenes (docs/core.md "Canvas").

A shell reports its monitors while they change (`PUT /api/canvas/self`, at most
about twice a second): for a canvas the camera, the windows as rectangles and
the islands; for a tiling monitor its workspaces with their windows. Core keeps
the last report per device in memory and sends it on as event `canvas`,
throttled to 2 Hz per device with the last one always going out.

History: the shell keeps its own snapshots and mirrors them here (`PUT
/api/canvas/self/history`), so the phone can show and restore yesterday's.
Scenes: named layouts of one member, shared by all their PCs.

Commands from the phone (`POST /api/canvas/{device}/command`) are relayed as
event `canvas_command` that only the named device's shell acts on.
"""
import asyncio
import json
import os
import secrets
import time

from . import access
from .auth import Refused, need
from .events import member
from .services import body

RATE = 0.5                 # seconds between `canvas` events of one device
FRESH = 120                # a report is live this long
HISTORY = 80               # snapshots kept per device
SCENES = 60                # scenes per member
WINDOWS = 200              # windows per monitor
OUTPUTS = 8
TEXT = 160                 # titles, names
ACTIONS = ("focus", "camera", "toggle", "workspace", "restore", "scene")


def text(value, limit=TEXT):
    return str(value or "")[:limit]


def num(value, low=-1e7, high=1e7):
    try:
        value = float(value)
    except (TypeError, ValueError):
        return 0.0
    if value != value:  # NaN
        return 0.0
    return max(low, min(high, value))


def pair(value, low=-1e7, high=1e7):
    value = value if isinstance(value, (list, tuple)) and len(value) >= 2 else (0, 0)
    return [num(value[0], low, high), num(value[1], low, high)]


def ident(value):
    try:
        return int(value)
    except (TypeError, ValueError):
        return 0


def clean_window(w):
    if not isinstance(w, dict):
        return None
    return {"id": ident(w.get("id")), "app_id": text(w.get("app_id"), 120), "title": text(w.get("title")),
            "pos": pair(w.get("pos")), "size": pair(w.get("size"), 0, 1e5), "pinned": bool(w.get("pinned")),
            "focused": bool(w.get("focused"))}


def clean_output(o):
    """One monitor as the shell describes it, kept to what the phone draws."""
    if not isinstance(o, dict) or not o.get("output"):
        return None
    out = {"output": text(o.get("output"), 64), "mode": "canvas" if o.get("mode") == "canvas" else "tiling",
           "view": pair(o.get("view"), 0, 1e5)}
    if out["mode"] == "canvas":
        out["zoom"] = num(o.get("zoom"), 0.05, 1)
        out["camera"] = pair(o.get("camera"))
        out["windows"] = [w for w in map(clean_window, (o.get("windows") or [])[:WINDOWS]) if w]
        out["islands"] = [{"name": text(i.get("name")) or None, "windows": [ident(x) for x in (i.get("windows") or [])[:WINDOWS]]}
                          for i in (o.get("islands") or [])[:WINDOWS] if isinstance(i, dict)]
    else:
        out["workspaces"] = [{"id": ident(ws.get("id")), "idx": ident(ws.get("idx")), "name": text(ws.get("name"), 64) or None,
                              "active": bool(ws.get("active")),
                              "windows": [w for w in map(clean_window, (ws.get("windows") or [])[:WINDOWS]) if w]}
                             for ws in (o.get("workspaces") or [])[:40] if isinstance(ws, dict)]
    return out


def clean_outputs(value):
    return [o for o in map(clean_output, (value or [])[:OUTPUTS] if isinstance(value, list) else []) if o]


def clean_snapshot(s, keep_id=True):
    if not isinstance(s, dict):
        return None
    snap = {"id": text(s.get("id"), 40) if keep_id and s.get("id") else secrets.token_hex(6),
            "at": num(s.get("at"), 0, 1e13), "outputs": clean_outputs(s.get("outputs"))}
    if not snap["outputs"]:
        return None
    return snap


def clean_bookmark(b):
    if not isinstance(b, dict) or not b.get("name") or not b.get("output"):
        return None
    return {"name": text(b.get("name"), 60), "output": text(b.get("output"), 64), "camera": pair(b.get("camera")),
            "zoom": num(b.get("zoom"), 0.05, 1)}


class Canvas:
    def __init__(self, state, hub, auth=None):
        self.path = state / "canvas.json"
        self.hub = hub
        self.auth = auth
        self.live = {}          # device id → {at, host, outputs, bookmarks}
        self.sent = {}          # device id → time of the last `canvas` event
        self.pending = {}       # device id → scheduled trailing event
        self.history = {}       # device id → [snapshot]
        self.scenes = {}        # member → [scene]
        self.load()

    def load(self):
        try:
            data = json.loads(self.path.read_text())
        except (OSError, ValueError):
            return
        self.history = {k: v for k, v in (data.get("history") or {}).items() if isinstance(v, list)}
        self.scenes = {k: v for k, v in (data.get("scenes") or {}).items() if isinstance(v, list)}

    def save(self):
        temp = self.path.with_suffix(".tmp")
        with open(temp, "w") as out:
            json.dump({"history": self.history, "scenes": self.scenes}, out, separators=(",", ":"))
        os.replace(temp, self.path)

    # ── live ──────────────────────────────────────────────────────────────
    def entry(self, ident_, now=None):
        now = now or time.time()
        live = self.live.get(ident_) or {}
        row = self.auth.device(ident_) if self.auth else None
        return {"id": ident_, "name": (row or {}).get("name") or live.get("host") or ident_,
                "host": live.get("host", ""), "at": live.get("at"), "online": bool(live) and now - live["at"] < FRESH,
                "outputs": live.get("outputs", []), "bookmarks": live.get("bookmarks", []),
                "history": [{"id": s["id"], "at": s["at"], "windows": sum(len(o.get("windows") or []) for o in s["outputs"])}
                            for s in self.history.get(ident_, [])]}

    def devices(self):
        now = time.time()
        return [self.entry(i, now) for i in sorted(set(self.live) | set(self.history))]

    def report(self, ident_, data):
        self.live[ident_] = {"at": time.time(), "host": text(data.get("host"), 64), "outputs": clean_outputs(data.get("outputs")),
                             "bookmarks": [b for b in map(clean_bookmark, (data.get("bookmarks") or [])[:100]) if b]}
        self.publish(ident_)

    def publish(self, ident_):
        """`canvas` for one device, at most every RATE seconds; the last report always goes out."""
        now = time.monotonic()
        wait = self.sent.get(ident_, 0) + RATE - now
        if wait > 0:
            if ident_ not in self.pending:
                self.pending[ident_] = asyncio.get_event_loop().call_later(wait, self.flush, ident_)
            return
        self.flush(ident_)

    def flush(self, ident_):
        self.pending.pop(ident_, None)
        self.sent[ident_] = time.monotonic()
        live = self.live.get(ident_) or {}
        self.hub.emit("canvas", device=ident_, outputs=live.get("outputs", []), bookmarks=live.get("bookmarks", []))

    def gone(self, ident_):
        self.live.pop(ident_, None)
        self.hub.emit("canvas", device=ident_, outputs=[], bookmarks=[])

    # ── history (the shell's, mirrored) ──────────────────────────────────
    def set_history(self, ident_, entries):
        snaps = [s for s in map(clean_snapshot, (entries or [])[-HISTORY:] if isinstance(entries, list) else []) if s]
        snaps.sort(key=lambda s: s["at"])
        self.history[ident_] = snaps
        self.save()
        self.hub.emit("canvas_history", device=ident_, count=len(snaps))
        return len(snaps)

    def snapshot(self, ident_, snap_id):
        return next((s for s in self.history.get(ident_, []) if s["id"] == snap_id), None)

    # ── scenes (per member) ──────────────────────────────────────────────
    def scenes_of(self, who):
        return self.scenes.get(who, [])

    def save_scene(self, who, data, scene_id=None):
        name = text(data.get("name"), 60).strip()
        if not name:
            raise Refused(400, "A scene needs a name", "invalid")
        scenes = list(self.scenes_of(who))
        old = next((s for s in scenes if s["id"] == scene_id), None) if scene_id else None
        if scene_id and not old:
            raise Refused(404, "No such scene", "missing")
        outputs = clean_outputs(data.get("outputs")) if "outputs" in data else (old or {}).get("outputs", [])
        if not any(o["mode"] == "canvas" for o in outputs):
            raise Refused(400, "A scene needs a canvas", "invalid")
        scene = {"id": scene_id or secrets.token_hex(6), "name": name, "updated": time.time(),
                 "created": (old or {}).get("created", time.time()), "outputs": outputs,
                 "from": text(data.get("from"), 64) or (old or {}).get("from", "")}
        if old:
            scenes[scenes.index(old)] = scene
        else:
            if len(scenes) >= SCENES:
                raise Refused(409, "Too many scenes", "full")
            scenes.append(scene)
        self.scenes[who] = scenes
        self.save()
        self.hub.emit("canvas_scenes", to={who}, scenes=scenes)
        return scene

    def delete_scene(self, who, scene_id):
        scenes = [s for s in self.scenes_of(who) if s["id"] != scene_id]
        if len(scenes) == len(self.scenes_of(who)):
            raise Refused(404, "No such scene", "missing")
        self.scenes[who] = scenes
        self.save()
        self.hub.emit("canvas_scenes", to={who}, scenes=scenes)


# ── routes ─────────────────────────────────────────────────────────────────
def canvas_of(request):
    return request.app["canvas"]


def need_device(request):
    who = need(request, "read")
    if who.kind != "device":
        raise Refused(403, "Only a device reports itself", "forbidden")
    return who


def need_member(request):
    need(request, "read")
    who = member(request)
    if not who:
        raise Refused(403, "This device belongs to no member (set its owner in the portal)", "no_member")
    return who


async def list_canvas(request):
    who = need(request, "read")
    seen = access.visible(request.app["auth"], who)
    return {"devices": [dict(d, access=seen[d["id"]]) for d in canvas_of(request).devices() if d["id"] in seen],
            "scenes": canvas_of(request).scenes_of(member(request))}


async def report(request):
    who = need_device(request)
    data = await body(request)
    canvas = canvas_of(request)
    if data.get("session") is False:
        canvas.gone(who.id)
    else:
        canvas.report(who.id, data)
    return {"ok": True}


async def put_history(request):
    who = need_device(request)
    data = await body(request)
    return {"count": canvas_of(request).set_history(who.id, data.get("entries"))}


async def get_snapshot(request):
    access.need_device(request, request.match_info["id"], "view")
    snap = canvas_of(request).snapshot(request.match_info["id"], request.match_info["snap"])
    if not snap:
        raise Refused(404, "No such snapshot", "missing")
    return {"snapshot": snap}


async def command(request):
    who = access.need_device(request, request.match_info["id"], "control")
    data = await body(request)
    action = str(data.get("action") or "")
    if action not in ACTIONS:
        raise Refused(400, "Unknown action", "invalid")
    row = request.app["auth"].device(request.match_info["id"])
    if not row:
        raise Refused(404, "No such PC", "missing")
    args = {"action": action}
    if action in ("focus", "workspace"):
        args["target"] = ident(data.get("target"))
    if action in ("camera", "toggle"):
        args["output"] = text(data.get("output"), 64)
    if action == "camera":
        args["x"], args["y"] = num(data.get("x")), num(data.get("y"))
        if data.get("zoom") is not None:
            args["zoom"] = num(data.get("zoom"), 0.05, 1)
    if action == "restore":
        snap = canvas_of(request).snapshot(row["id"], text(data.get("snapshot"), 40))
        if not snap:
            raise Refused(404, "No such snapshot", "missing")
        args["snapshot"] = snap["id"]
    if action == "scene":
        scene = next((s for s in canvas_of(request).scenes_of(member(request)) if s["id"] == data.get("scene")), None)
        if not scene:
            raise Refused(404, "No such scene", "missing")
        args["scene"] = scene
    request.app["hub"].emit("canvas_command", device=row["id"], by=who.label, nonce=secrets.token_hex(6), **args)
    return {"ok": True}


async def create_scene(request):
    who = need_member(request)
    return {"scene": canvas_of(request).save_scene(who, await body(request))}


async def update_scene(request):
    who = need_member(request)
    return {"scene": canvas_of(request).save_scene(who, await body(request), request.match_info["scene"])}


async def delete_scene(request):
    who = need_member(request)
    canvas_of(request).delete_scene(who, request.match_info["scene"])
    return {"ok": True}


def routes(app):
    app.router.add_get("/api/canvas", list_canvas)
    app.router.add_put("/api/canvas/self", report)
    app.router.add_put("/api/canvas/self/history", put_history)
    app.router.add_post("/api/canvas/scenes", create_scene)
    app.router.add_put("/api/canvas/scenes/{scene}", update_scene)
    app.router.add_delete("/api/canvas/scenes/{scene}", delete_scene)
    app.router.add_get("/api/canvas/{id}/history/{snap}", get_snapshot)
    app.router.add_post("/api/canvas/{id}/command", command)
