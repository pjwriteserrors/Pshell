"""Scenes of the smart home (docs/core.md "Scenes"): a named set of lights –
WLED strips, the lighting of a PC (OpenRGB, drawn by
its shell) – applied at once by hand, at a time (or at sunset) or while an
episode of a series or a game plays on a PC. Household-wide like the rest of
the smart home.

`<state>/scenes.json`: `{"scenes": [scene], "layers": {light key: [{scene,
snap, back}]}, "auto": [ids], "seen": {id: bool}}`. Every light has a stack of
the scenes on it (`layers`, oldest first) with what it was before each one
(`snap`, only for scenes with `back`): ending the top one puts its snapshot
back, ending one further down hands its snapshot to the one above it (that one
then goes back to what was there before both).

What the PCs play (`Activity`): the shell posts the series, the game and the
print it knows and its lighting mode (`POST /api/smarthome/activity`); parts
expire 150 s after the last post, the shell renews them every minute.

Sunset is computed here (NOAA's formula) for the place of Home Assistant's
`zone.home`, or the middle of Germany while that is not known.
"""
import asyncio
import datetime
import json
import math
import os
import secrets
import time
from pathlib import Path

from .auth import Refused, need
from .services import body
from . import wled as wled_mod

TICK = 20.0
TTL = 150.0
MAX_SCENES = 60
MAX_LIGHTS = 40
NAME = 40
KEYS = 50
FALLBACK = (51.16, 10.45)        # the middle of Germany
MODES = ("wallpaper", "live", "off")
PARTS = ("series", "game", "print")


# ── the sun ────────────────────────────────────────────────────────────────
def sunset_utc_minutes(day, lat, lon):
    """Minutes after 00:00 UTC of `day` when the sun sets (NOAA), None in polar day or night."""
    gamma = 2 * math.pi / 365 * (day.timetuple().tm_yday - 1)
    eqtime = 229.18 * (0.000075 + 0.001868 * math.cos(gamma) - 0.032077 * math.sin(gamma)
                       - 0.014615 * math.cos(2 * gamma) - 0.040849 * math.sin(2 * gamma))
    decl = (0.006918 - 0.399912 * math.cos(gamma) + 0.070257 * math.sin(gamma) - 0.006758 * math.cos(2 * gamma)
            + 0.000907 * math.sin(2 * gamma) - 0.002697 * math.cos(3 * gamma) + 0.00148 * math.sin(3 * gamma))
    phi = math.radians(lat)
    cos_ha = math.cos(math.radians(90.833)) / (math.cos(phi) * math.cos(decl)) - math.tan(phi) * math.tan(decl)
    if not -1 <= cos_ha <= 1:
        return None
    ha = math.degrees(math.acos(cos_ha))
    return 720 - 4 * (lon - ha) - eqtime


def sunset_local(day, lat, lon):
    """"HH:MM" in local time, or None."""
    minutes = sunset_utc_minutes(day, lat, lon)
    if minutes is None:
        return None
    at = datetime.datetime(day.year, day.month, day.day, tzinfo=datetime.timezone.utc) + datetime.timedelta(minutes=minutes)
    return at.astimezone().strftime("%H:%M")


# ── when a scene holds (pure) ─────────────────────────────────────────────
def clock(day, value):
    hour, minute = (int(x) for x in value.split(":"))
    return datetime.datetime.combine(day, datetime.time(hour, minute))


def in_window(when, spec, sunset_of):
    """Whether local time `when` is inside {from: "HH:MM" | "sunset", to, days}; a window that ends
    before it starts runs past midnight and belongs to the day it starts on. sunset_of(date) → "HH:MM"."""
    days = spec.get("days") or list(range(7))
    for start_day in (when.date(), when.date() - datetime.timedelta(days=1)):
        if start_day.weekday() not in days:
            continue
        begin = sunset_of(start_day) if spec["from"] == "sunset" else spec["from"]
        if not begin:
            continue
        start, end = clock(start_day, begin), clock(start_day, spec["to"])
        if end <= start:
            end += datetime.timedelta(days=1)
        if start <= when < end:
            return True
    return False


def matches(rule, item):
    """rule: None (not asked) | "any" | [keys]; item: {key, live?, …} or None. The key "live" in a list
    stands for any live stream (`live: true`); "any" takes live streams too."""
    if rule is None or not item:
        return False
    return rule == "any" or item.get("key") in rule or ("live" in rule and bool(item.get("live")))


def wanted(scene, when, activity, sunset_of):
    """True/False: whether the scene's trigger holds now; None: no trigger (only by hand)."""
    rule = scene.get("when") or {}
    spec = rule.get("time")
    if rule.get("series") is None and rule.get("games") is None:
        return in_window(when, spec, sunset_of) if spec else None
    playing = matches(rule.get("series"), activity.get("series")) or matches(rule.get("games"), activity.get("game"))
    return playing and (spec is None or in_window(when, spec, sunset_of))


# ── layers (pure): who is on which light, and what comes back ─────────────
def push(layers, scene_id, back, now_states):
    """The scene goes on top of each of its lights; now_states: {key: state before}. Applied again, it
    keeps the snapshot of its first time."""
    for key, state in now_states.items():
        stack = layers.setdefault(key, [])
        old = next((e for e in stack if e["scene"] == scene_id), None)
        if old is not None:
            stack.remove(old)
        snap = old["snap"] if old is not None and old.get("snap") is not None else (state if back else None)
        stack.append({"scene": scene_id, "snap": snap, "back": bool(back)})
    return layers


def pop(layers, scene_id, back):
    """The scene leaves every light → {key: state to put back} (only where it was on top and goes back)."""
    restores = {}
    for key in list(layers):
        stack = layers[key]
        index = next((i for i, e in enumerate(stack) if e["scene"] == scene_id), None)
        if index is None:
            continue
        entry = stack.pop(index)
        if index == len(stack):
            if back and entry.get("snap") is not None:
                restores[key] = entry["snap"]
        elif back and entry.get("snap") is not None:
            above = stack[index]
            above["snap"] = entry["snap"]
        if not stack:
            del layers[key]
    return restores


def covered(layers, scene_id):
    """Whether the scene is on top of none of its lights any more."""
    return not any(stack and stack[-1]["scene"] == scene_id for stack in layers.values())


def active_ids(layers):
    return {e["scene"] for stack in layers.values() for e in stack}


def light_key(light):
    if light["kind"] == "wled":
        return f"wled:{light['node']}"
    return f"pc:{light['pc']}"


# ── checking what comes in ─────────────────────────────────────────────────
def byte(value, name, low=0, high=255):
    if isinstance(value, bool) or not isinstance(value, (int, float)) or value != int(value) or not low <= value <= high:
        raise ValueError(f"{name} is {low}–{high}")
    return int(value)


def colour(value):
    if not isinstance(value, (list, tuple)) or len(value) != 3:
        raise ValueError("a colour is [r, g, b]")
    return [byte(v, "a colour part") for v in value]


def keys_rule(value, name):
    if value is None or value == "any":
        return value
    if not isinstance(value, list) or not value or len(value) > KEYS or any(not isinstance(k, str) or not 0 < len(k) <= 120 for k in value):
        raise ValueError(f'{name} is null, "any" or a list of keys')
    return sorted(set(value))


def time_rule(value):
    if value is None:
        return None
    if not isinstance(value, dict):
        raise ValueError("time is {from, to, days}")
    begin = "sunset" if value.get("from") == "sunset" else wled_mod.hhmm(value.get("from"))
    end = wled_mod.hhmm(value.get("to"))
    days = value.get("days")
    if days in (None, []):
        days = list(range(7))
    if not isinstance(days, list) or any(isinstance(d, bool) or not isinstance(d, int) or not 0 <= d <= 6 for d in days):
        raise ValueError("days are 0 (Monday) … 6")
    if begin == end:
        raise ValueError("from and to are the same")
    return {"from": begin, "to": end, "days": sorted(set(days))}


class Activity:
    """What the PCs play and how their lighting is, from the shells' posts."""

    def __init__(self):
        self.pcs = {}              # who → {part: {…, at, until}, lighting: {mode, at}}
        self.prints = {}           # who → (state, title) last told

    def take(self, who, data, now=None):
        """→ the print that just ended ({state, title}) or None."""
        now = now or time.time()
        pc = self.pcs.setdefault(who, {})
        ended = None
        for part in PARTS:
            if part not in data:
                continue
            value = data[part]
            if value is None:
                pc.pop(part, None)
                continue
            if not isinstance(value, dict):
                raise ValueError(f"{part} is an object or null")
            if part == "print":
                state = value.get("state")
                if state not in ("printing", "done", "failed", None):
                    raise ValueError("print.state is printing, done, failed or null")
                clean = {"state": state, "title": str(value.get("title") or "")[:200]}
                if state is None:
                    pc.pop(part, None)
                    continue
                if state in ("done", "failed") and self.prints.get(who) != (state, clean["title"]):
                    ended = clean
                self.prints[who] = (state, clean["title"])
            else:
                key = str(value.get("key") or "").strip()
                if not key or len(key) > 120:
                    raise ValueError(f"{part}.key is a key")
                clean = {"key": key, "name": str(value.get("name") or "")[:200]}
                if part == "series":
                    clean["title"] = str(value.get("title") or "")[:200]
                    clean["live"] = bool(value.get("live"))
            pc[part] = clean | {"at": now, "until": now + TTL}
        if "lighting" in data:
            value = data["lighting"]
            if value is None:
                pc.pop("lighting", None)
            else:
                mode = (value or {}).get("mode") if isinstance(value, dict) else None
                if mode not in MODES:
                    raise ValueError("lighting.mode is wallpaper, live or off")
                pc["lighting"] = {"mode": mode, "at": now}
        return ended

    def current(self, now=None, only=None):
        """{series, game, print: the newest of any PC (with `pc`) or null, lighting: {pc: mode}};
        with `only` (a set of keys) just those PCs' (what plays is the member's own)."""
        now = now or time.time()
        out = {part: None for part in PARTS}
        for who, pc in self.pcs.items():
            if only is not None and who not in only:
                continue
            for part in PARTS:
                item = pc.get(part)
                if item and item["until"] < now:
                    pc.pop(part)
                    continue
                if item and (out[part] is None or item["at"] > out[part]["at"]):
                    out[part] = {k: v for k, v in item.items() if k != "until"} | {"pc": who}
        out["lighting"] = {who: pc["lighting"]["mode"] for who, pc in self.pcs.items() if pc.get("lighting")}
        return out


class Scenes:
    def __init__(self, state, hub, home):
        self.path = Path(state) / "scenes.json"
        self.hub = hub
        self.home = home           # SmartHome
        self.auth = None           # Auth: which PCs there are
        self.scenes = []
        self.layers = {}
        self.auto = set()          # scenes their trigger started
        self.seen = {}             # id → what the trigger said last time
        self.activity = Activity()
        self.wake = asyncio.Event()
        self.lock = asyncio.Lock()
        self.place = None          # (lat, lon) of Home Assistant's home zone
        self.load()

    # ── keeping ──
    def load(self):
        try:
            data = json.loads(self.path.read_text())
            self.scenes = [s for s in data.get("scenes", []) if isinstance(s, dict) and s.get("id")]
            for scene in self.scenes:  # lamps of Home Assistant are no part of scenes any more
                scene["lights"] = [l for l in scene.get("lights") or [] if isinstance(l, dict) and l.get("kind") != "ha"]
            self.layers = {k: v for k, v in (data.get("layers") or {}).items() if isinstance(v, list) and not k.startswith("ha:")}
            self.auto = set(data.get("auto") or [])
            self.seen = {k: bool(v) for k, v in (data.get("seen") or {}).items()}
        except FileNotFoundError:
            pass
        except (OSError, ValueError, AttributeError):
            print("scenes.json is broken; no scenes until it is fixed", flush=True)

    def save(self):
        self.path.parent.mkdir(parents=True, exist_ok=True)
        temp = self.path.with_suffix(".tmp")
        temp.write_text(json.dumps({"scenes": self.scenes, "layers": self.layers, "auto": sorted(self.auto),
                                    "seen": self.seen}, indent=1))
        os.replace(temp, self.path)

    def find(self, scene_id):
        scene = next((s for s in self.scenes if s["id"] == scene_id), None)
        if scene is None:
            raise Refused(404, "No such scene", "missing")
        return scene

    def active(self):
        ids = active_ids(self.layers)
        return [s["id"] for s in self.scenes if s["id"] in ids]

    def changed(self):
        self.hub.emit("scenes", scenes=self.scenes, active=self.active())

    # ── the sun ──
    def where(self):
        zone = (self.home.hass.states.get("zone.home") or {}).get("attributes") or {}
        lat, lon = zone.get("latitude"), zone.get("longitude")
        if isinstance(lat, (int, float)) and isinstance(lon, (int, float)):
            self.place = (float(lat), float(lon))
        return self.place or FALLBACK

    def sunset_of(self, day):
        return sunset_local(day, *self.where())

    # ── checking a scene ──
    def clean_light(self, value):
        if not isinstance(value, dict):
            raise ValueError("a light is an object")
        kind = value.get("kind")
        on = value.get("on", True)
        if not isinstance(on, bool):
            raise ValueError("on is true or false")
        if kind == "wled":
            node = str(value.get("node") or "")
            if not any(n["id"] == node for n in self.home.wled.nodes()):
                raise Refused(404, "No such LED strip", "missing")
            out = {"kind": "wled", "node": node, "on": on}
            if value.get("bri") is not None:
                out["bri"] = byte(value["bri"], "bri", 1)
            if value.get("col") is not None:
                if not isinstance(value["col"], list) or not 1 <= len(value["col"]) <= 3:
                    raise ValueError("col is up to three colours")
                out["col"] = [colour(c) for c in value["col"]]
            for key in ("fx", "sx", "ix", "pal"):
                if value.get(key) is not None:
                    out[key] = byte(value[key], key)
            if value.get("ps") is not None:
                out["ps"] = byte(value["ps"], "ps", -1, 250)
            follow = value.get("follow")
            if follow is not None:
                if follow not in wled_mod.BY_ID or wled_mod.BY_ID[follow][1] != "base":
                    raise ValueError("follow is a source of kind base")
            out["follow"] = follow
            return out
        if kind == "pc":
            pc = str(value.get("pc") or "")
            device = self.auth.device(pc) if self.auth else None
            if not device or device.get("kind") not in ("pc", "laptop"):
                raise Refused(404, "No such PC", "missing")
            mode = value.get("mode")
            if mode not in MODES:
                raise ValueError("mode is wallpaper, live or off")
            return {"kind": "pc", "pc": pc, "mode": mode}
        raise ValueError("kind is wled or pc")

    def clean(self, data, old=None):
        if not isinstance(data, dict):
            raise ValueError("a scene is an object")
        scene = dict(old or {})
        if "name" in data or old is None:
            name = str(data.get("name") or "").strip()
            if not name:
                raise ValueError("name is empty")
            if len(name) > NAME:
                raise ValueError(f"name is at most {NAME} characters")
            scene["name"] = name
        if "icon" in data or old is None:
            icon = str(data.get("icon") or "palette").strip()
            if not icon.replace("_", "").isalnum() or len(icon) > 40:
                raise ValueError("icon is a name like weather_night")
            scene["icon"] = icon
        if "lights" in data or old is None:
            lights = data.get("lights") or []
            if not isinstance(lights, list) or len(lights) > MAX_LIGHTS:
                raise ValueError(f"lights is a list of at most {MAX_LIGHTS}")
            lights = [self.clean_light(l) for l in lights]
            if len({light_key(l) for l in lights}) != len(lights):
                raise ValueError("a light is in the scene twice")
            scene["lights"] = lights
        if "when" in data or old is None:
            rule = data.get("when") or {}
            if not isinstance(rule, dict):
                raise ValueError("when is {time, series, games}")
            scene["when"] = {"time": time_rule(rule.get("time")), "series": keys_rule(rule.get("series"), "series"),
                             "games": keys_rule(rule.get("games"), "games")}
        if "back" in data or old is None:
            scene["back"] = bool(data.get("back", False))
        return scene

    # ── lights now ──
    def capture(self):
        """Every strip and PC lighting as it is now, as scene lights."""
        out = []
        strips = self.home.wled
        for node in strips.nodes():
            live = strips.live.get(node["id"]) or {}
            state = live.get("state")
            if not live.get("online") or not state:
                continue
            main = strips.main_seg(state)
            light = {"kind": "wled", "node": node["id"], "on": bool(state.get("on")), "bri": state.get("bri"),
                     "col": [list(c)[:3] for c in (main.get("col") or [])[:3] if isinstance(c, (list, tuple)) and len(c) >= 3],
                     "follow": strips.links(node)["base"]}
            light.update({k: main[k] for k in ("fx", "sx", "ix", "pal") if isinstance(main.get(k), int)})
            out.append(light)
        for pc, mode in self.activity.current()["lighting"].items():
            out.append({"kind": "pc", "pc": pc, "mode": mode})
        return out

    def snapshot(self, light):
        """What a light is now, to come back to."""
        if light["kind"] == "wled":
            node = self.home.wled.node(light["node"])
            state = (self.home.wled.live.get(light["node"]) or {}).get("state")
            return {"state": wled_mod.snapshot_of(state), "base": self.home.wled.links(node)["base"] if node else None}
        return {"mode": self.activity.current()["lighting"].get(light["pc"])}

    # ── setting lights ──
    async def set_wled(self, light):
        strips = self.home.wled
        node = strips.node(light["node"])
        if node is None:
            return
        links = dict(node.get("links") or {})
        follow = light.get("follow")
        state = {"on": light["on"]}
        if follow:
            links["base"] = follow
            node["links"] = links
            strips.held.pop(node["id"], None)
            self.home.save()
            strips.wake.set()
        else:
            look = any(k in light for k in ("fx", "col", "pal", "ps"))
            strips.hand_change(node, look)
        if light["on"]:
            if "bri" in light:
                state["bri"] = light["bri"]
            if not follow:
                if light.get("ps") not in (None, -1):
                    state["ps"] = light["ps"]
                else:
                    seg = {"id": 0}
                    if "col" in light:
                        seg["col"] = light["col"]
                    seg.update({k: light[k] for k in ("fx", "sx", "ix", "pal") if k in light})
                    if len(seg) > 1:
                        state["seg"] = [seg]
        await strips.send(node, state)

    async def back_wled(self, node_id, snap):
        strips = self.home.wled
        node = strips.node(node_id)
        if node is None or not snap:
            return
        strips.took_over(node_id)
        strips.held.pop(node_id, None)
        if snap.get("state"):
            await strips.send(node, snap["state"])
        links = dict(node.get("links") or {})
        if links.get("base") != snap.get("base"):
            links["base"] = snap.get("base")
            node["links"] = links
            self.home.save()
        strips.wake.set()

    def set_pc(self, pc, mode):
        if mode not in MODES:
            return
        self.activity.pcs.setdefault(pc, {})["lighting"] = {"mode": mode, "at": time.time()}
        self.hub.emit("lighting", pc=pc, mode=mode)

    async def set_light(self, light):
        try:
            if light["kind"] == "wled":
                await self.set_wled(light)
            else:
                self.set_pc(light["pc"], light["mode"])
        except (Refused, ConnectionError, RuntimeError, asyncio.TimeoutError, OSError) as error:
            print("scenes:", light_key(light), repr(error), flush=True)

    async def put_back(self, key, snap):
        kind, _, ident = key.partition(":")
        try:
            if kind == "wled":
                await self.back_wled(ident, snap)
            elif kind == "pc" and snap and snap.get("mode"):
                self.set_pc(ident, snap["mode"])
        except (Refused, ConnectionError, RuntimeError, asyncio.TimeoutError, OSError) as error:
            print("scenes: back", key, repr(error), flush=True)

    # ── on and off ──
    async def apply(self, scene, auto=False):
        async with self.lock:
            lights = scene.get("lights") or []
            before = {light_key(l): (self.snapshot(l) if scene.get("back") else None) for l in lights}
            push(self.layers, scene["id"], scene.get("back"), before)
            if auto:
                self.auto.add(scene["id"])
            else:
                self.auto.discard(scene["id"])
            # scenes by hand that nothing shows any more are over
            for other in active_ids(self.layers) - {scene["id"]}:
                if other not in self.auto and covered(self.layers, other):
                    old = next((s for s in self.scenes if s["id"] == other), {})
                    pop(self.layers, other, old.get("back", True))
            for light in lights:
                await self.set_light(light)
            self.save()
        self.changed()

    async def end(self, scene_id, back=None):
        async with self.lock:
            scene = next((s for s in self.scenes if s["id"] == scene_id), None)
            back = (scene or {}).get("back", True) if back is None else back
            restores = pop(self.layers, scene_id, back)
            self.auto.discard(scene_id)
            for key, snap in restores.items():
                await self.put_back(key, snap)
            self.save()
        self.changed()

    async def tick(self, now=None):
        """The triggers: a scene starts when its trigger begins to hold and ends (if its trigger started it) when it stops."""
        now = now or time.time()
        when = datetime.datetime.fromtimestamp(now)
        playing = self.activity.current(now)
        dirty = False
        for scene in list(self.scenes):
            holds = wanted(scene, when, playing, self.sunset_of)
            before = self.seen.get(scene["id"])
            if holds is None:
                if before is not None:
                    self.seen.pop(scene["id"], None)
                    dirty = True
                continue
            if before == holds:
                continue
            self.seen[scene["id"]] = holds
            dirty = True
            if holds:
                await self.apply(scene, auto=True)
            elif scene["id"] in self.auto and scene["id"] in active_ids(self.layers):
                await self.end(scene["id"])
        if dirty:
            self.save()

    async def run(self):
        while True:
            try:
                await self.tick()
            except Exception as error:  # noqa: BLE001 – the loop must go on
                print("scenes:", repr(error), flush=True)
            try:
                await asyncio.wait_for(self.wake.wait(), TICK)
            except asyncio.TimeoutError:
                pass
            self.wake.clear()

    def took_activity(self, who, data):
        ended = self.activity.take(who, data)
        printer = getattr(self.home, "printer", None)
        if ended and not (printer and printer.online):         # core's own session tells it itself
            done = ended["state"] == "done"
            self.home.notices.add("print_done" if done else "print_failed", "Print done" if done else "Print failed", ended["title"])
        self.wake.set()


# ── routes ─────────────────────────────────────────────────────────────────
def view(request):
    scenes = request.app["scenes"]
    sunset = scenes.sunset_of(datetime.date.today())
    return {"scenes": scenes.scenes, "active": scenes.active(), "sunset": sunset}


async def list_scenes(request):
    need(request, "read")
    return view(request)


def armed(scenes, scene):
    """A new or changed scene waits for its trigger to begin; it does not start because it holds already."""
    holds = wanted(scene, datetime.datetime.now(), scenes.activity.current(), scenes.sunset_of)
    if holds is None:
        scenes.seen.pop(scene["id"], None)
    else:
        scenes.seen[scene["id"]] = holds


async def add_scene(request):
    need(request, "home")
    scenes = request.app["scenes"]
    if len(scenes.scenes) >= MAX_SCENES:
        raise Refused(409, f"At most {MAX_SCENES} scenes", "full")
    scene = scenes.clean(await body(request))
    now = round(time.time(), 3)
    scene = {"id": "sc_" + secrets.token_hex(5)} | scene | {"created": now, "changed": now}
    scenes.scenes.append(scene)
    armed(scenes, scene)
    scenes.save()
    scenes.changed()
    return {"scene": scene}


async def change_scene(request):
    need(request, "home")
    scenes = request.app["scenes"]
    old = scenes.find(request.match_info["id"])
    scene = scenes.clean(await body(request), old)
    scene["changed"] = round(time.time(), 3)
    scenes.scenes[scenes.scenes.index(old)] = scene
    if scene.get("when") != old.get("when"):
        armed(scenes, scene)
    scenes.save()
    scenes.changed()
    return {"scene": scene}


async def delete_scene(request):
    need(request, "home")
    scenes = request.app["scenes"]
    scene = scenes.find(request.match_info["id"])
    if scene["id"] in active_ids(scenes.layers):
        await scenes.end(scene["id"])
    scenes.scenes.remove(scene)
    scenes.seen.pop(scene["id"], None)
    scenes.save()
    scenes.changed()
    return {"ok": True}


async def order(request):
    need(request, "home")
    scenes = request.app["scenes"]
    ids = (await body(request)).get("ids")
    if not isinstance(ids, list) or any(not isinstance(i, str) for i in ids):
        raise ValueError("ids is a list of scene ids")
    place = {scene_id: i for i, scene_id in enumerate(ids)}
    scenes.scenes.sort(key=lambda s: place.get(s["id"], len(place)))
    scenes.save()
    scenes.changed()
    return {"ok": True}


async def apply(request):
    """{} applies the scene, {off: true} ends it (and goes back when it has back)."""
    need(request, "home")
    scenes = request.app["scenes"]
    scene = scenes.find(request.match_info["id"])
    data = await body(request)
    if data.get("off"):
        await scenes.end(scene["id"])
    else:
        await scenes.apply(scene)
    return {"ok": True}


async def capture(request):
    need(request, "read")
    return {"lights": request.app["scenes"].capture()}


def who_of(request):
    who = request["who"]
    return who.id if who.kind == "device" else f"user:{who.name}"


async def post_activity(request):
    """{series?: {key, name, title?} | null, game?: {key, name} | null, print?: {state, title}, lighting?: {mode}}"""
    need(request, "read")
    scenes = request.app["scenes"]
    data = await body(request)
    scenes.took_activity(who_of(request), data)
    return {"ok": True}


async def get_activity(request):
    """What the caller's own PCs (and own posts) play; the lighting modes of all (household)."""
    who = need(request, "read")
    from . import access
    a = request.app["auth"]
    name = access.member(a, who)
    only = set(access.visible_for(a, name, access.self_of(who))) | ({f"user:{name}"} if name else set())
    scenes = request.app["scenes"].activity
    return dict(scenes.current(only=only), lighting=scenes.current()["lighting"])


def routes(app):
    app.router.add_get("/api/smarthome/scenes", list_scenes)
    app.router.add_post("/api/smarthome/scenes", add_scene)
    app.router.add_get("/api/smarthome/scenes/capture", capture)
    app.router.add_put("/api/smarthome/scenes/order", order)
    app.router.add_put("/api/smarthome/scenes/{id}", change_scene)
    app.router.add_delete("/api/smarthome/scenes/{id}", delete_scene)
    app.router.add_post("/api/smarthome/scenes/{id}/apply", apply)
    app.router.add_post("/api/smarthome/activity", post_activity)
    app.router.add_get("/api/smarthome/activity", get_activity)
