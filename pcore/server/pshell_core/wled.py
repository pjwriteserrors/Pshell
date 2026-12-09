"""WLED LED strips (docs/core.md "Smart home" → "LED strips"): found by the same
scan as the plugs (`GET /json/info`), added as nodes of their own on the canvas
(`wled: host`), so they hang on a plug like any device. Core keeps one
WebSocket to each strip (`/ws`, WLED pushes `{state, info}` on every change;
`/json/si` every 10 s while that is down) and passes the portal's changes on
to `/json/state` and `/json/cfg`.

Presets of the shell and of core ("sources"): a strip can follow things the
shell or core knows – the music, the screen, a game, the printer, the washing
machine … The user only picks them, as presets of the strip (`links` on its
node). Each source is a layer with a priority; the highest one that is active
is what the strip shows. The strip's own state is kept before the first layer
and comes back when the last one ends. `music` and `screen` are drawn by the
shell itself (UDP to the strip, scripts/wled/wled_live.py); core only says
which strips want them. The shell sends what it knows with
`POST /api/smarthome/signals`.

Changes made on the strip itself or by the phone over the LAN (WLED's own
WebSocket or JSON API) reach core through its `/ws` too: a new effect,
colour, palette or preset of the main segment that core did not send itself
(`OWN` s after its own send) counts as by hand, like `…/wled/state`. The
effects set are counted per strip (`fx_used` on the node, `used` in the page's
data).
"""
import asyncio
import colorsys
import datetime
import json
import secrets
import time

import aiohttp

from .auth import Refused, need
from .services import body

POLL = 10.0
TICK = 2.0
TIMEOUT = 4.0
RETRY = 15.0
OWN = 1.5                  # what the strip tells this long after core's own send is core's
USED = 12

# id, kind, where it comes from, name, icon, priority. kind: base (the strip's
# look while chosen, one at a time), show (over everything while it has
# something to show), act (does something once, at a time or on a signal)
SOURCES = [
    ("music", "base", "shell", "Music", "music_note", 10),
    ("screen", "base", "shell", "Screen colours", "television_ambient_light", 10),
    ("game", "base", "shell", "Games", "gamepad_variant", 10),
    ("wallpaper", "base", "shell", "Wallpaper colours", "palette_swatch_outline", 10),
    ("energy", "base", "core", "Power use", "lightning_bolt", 10),
    ("notify", "show", "shell", "Notifications", "bell_ring_outline", 90),
    ("calendar", "show", "shell", "Calendar", "calendar", 85),
    ("reminders", "show", "core", "Reminders", "bell_outline", 80),
    ("server", "show", "core", "Server", "server", 75),
    ("mic", "show", "shell", "Microphone muted", "microphone_off", 60),
    ("remote", "show", "core", "Remote PCs", "monitor", 55),
    ("printer", "show", "shell", "Printer", "printer_3d", 50),
    ("washer", "show", "core", "Washing machine", "washing_machine", 45),
    ("vacuum", "show", "core", "Vacuum", "robot_vacuum", 40),
    ("downloads", "show", "shell", "Downloads", "download", 30),
    ("sunrise", "act", "core", "Sunrise", "white_balance_sunny", 0),
    ("evening", "act", "core", "Evening", "weather_night", 0),
    ("pc", "act", "shell", "Off with the PC", "power", 0),
]
BY_ID = {s[0]: s for s in SOURCES}
DEFAULT_OPTS = {
    "sunrise": {"at": "07:00", "days": [0, 1, 2, 3, 4], "minutes": 20},
    "evening": {"at": "21:30", "bri": 30},
    "energy": {"max": 2000},
}
ON_DONE = {"printer": 120, "washer": 600, "downloads": 20}

COLOURS = {
    "printer": (255, 140, 20), "washer": (79, 180, 255), "vacuum": (56, 209, 209), "downloads": (155, 140, 255),
    "done": (60, 220, 110), "error": (255, 40, 40), "warn": (255, 120, 0), "reminders": (230, 180, 94),
    "notify": (79, 180, 255), "calendar": (155, 140, 255), "remote": (79, 180, 255), "mic": (255, 30, 30),
    "evening": (255, 147, 41),
}
SEG_KEYS = ("id", "start", "stop", "grp", "spc", "of", "on", "frz", "bri", "cct", "col", "fx", "sx", "ix", "pal",
            "c1", "c2", "c3", "sel", "rev", "mi", "o1", "o2", "o3", "si", "m12", "n")
STATE_SEG = {"id", "start", "stop", "grp", "spc", "of", "on", "frz", "bri", "cct", "col", "fx", "sx", "ix", "pal",
             "c1", "c2", "c3", "sel", "rev", "mi", "o1", "o2", "o3", "si", "m12", "n"}
STATE_TOP = {"on", "bri", "transition", "tt", "ps", "pl", "nl", "udpn", "mainseg", "lor", "seg", "psave", "pdel", "n", "ib", "sb", "rb", "ql"}


def clean_mac(value):
    raw = "".join(ch for ch in str(value or "").lower() if ch in "0123456789abcdef")
    return ":".join(raw[i:i + 2] for i in range(0, 12, 2)) if len(raw) == 12 else ""


def rgb(value):
    if isinstance(value, str) and value.startswith("#") and len(value) == 7:
        return tuple(int(value[i:i + 2], 16) for i in (1, 3, 5))
    if isinstance(value, (list, tuple)) and len(value) >= 3 and all(isinstance(v, (int, float)) for v in value[:3]):
        return tuple(max(0, min(255, int(v))) for v in value[:3])
    return None


def dim(colour, factor):
    return [round(v * factor) for v in colour]


def clean_state(data, depth=0):
    """Only what WLED's /json/state knows, so the portal cannot write anything else through core."""
    if not isinstance(data, dict):
        raise ValueError("state is an object")
    out = {}
    for key, value in data.items():
        if key not in STATE_TOP:
            continue
        if key == "seg":
            segs = value if isinstance(value, list) else [value]
            out["seg"] = [{k: v for k, v in s.items() if k in STATE_SEG} for s in segs if isinstance(s, dict)][:32]
        elif key in ("nl", "udpn"):
            if isinstance(value, dict):
                out[key] = {k: v for k, v in value.items() if k in ("on", "dur", "mode", "tbri", "send", "recv", "sgrp", "rgrp")}
        elif isinstance(value, (bool, int, float, str)) or value is None:
            out[key] = value if not isinstance(value, str) else value[:40]
    return out


def snapshot_of(state):
    """The part of a strip's state that brings it back as it was."""
    if not state:
        return None
    return {"on": state.get("on", True), "bri": state.get("bri", 128), "transition": 7,
            "mainseg": state.get("mainseg", 0),
            "seg": [{k: s[k] for k in SEG_KEYS if k in s} for s in state.get("seg") or [] if isinstance(s, dict)]}


def hhmm(value):
    try:
        hour, minute = (int(x) for x in str(value).split(":", 1))
    except ValueError:
        raise ValueError("a time is HH:MM") from None
    if not (0 <= hour < 24 and 0 <= minute < 60):
        raise ValueError("a time is HH:MM")
    return f"{hour:02d}:{minute:02d}"


class Strips:
    def __init__(self, home):
        self.home = home
        self.hub = home.hub
        self.port = 80             # tests put a fake strip elsewhere
        self.live = {}             # node id → {online, state, info, effects, palettes, seen, error}
        self.tasks = {}            # node id → the link task
        self.signals = {}          # source → {active data, at, until}
        self.snapshots = {}        # node id → the strip's own state while a layer shows
        self.shown = {}            # node id → the key of the layer it shows
        self.held = {}             # node id → layer keys the user overrode by hand
        self.done_acts = {}        # (node id, source) → the day it ran
        self.washers = {}          # node id → {busy, top}
        self.reminders = {}        # reminder id → when it came
        self.pc_off = set()        # strips the PC turned off
        self.sent_at = {}          # node id → when core last sent the strip a state
        self.app = None
        self.wake = asyncio.Event()

    # ── the nodes ──
    def nodes(self):
        return [n for n in self.home.nodes if n.get("wled")]

    def url(self, host, path):
        return f"http://{host}" + ("" if self.port == 80 else f":{self.port}") + path

    async def get(self, host, path, timeout=TIMEOUT):
        try:
            async with self.home.client().get(self.url(host, path), timeout=aiohttp.ClientTimeout(total=timeout),
                                              allow_redirects=False) as response:
                if response.status != 200:
                    return None
                data = json.loads(await response.read())
                return data
        except (aiohttp.ClientError, OSError, asyncio.TimeoutError, ValueError):
            return None

    async def post(self, host, path, data, timeout=TIMEOUT):
        try:
            async with self.home.client().post(self.url(host, path), json=data, timeout=aiohttp.ClientTimeout(total=timeout),
                                               allow_redirects=False) as response:
                raw = await response.read()
                if response.status != 200:
                    return None
                try:
                    return json.loads(raw)
                except ValueError:
                    return {}
        except (aiohttp.ClientError, OSError, asyncio.TimeoutError):
            return None

    async def identify(self, host, timeout=TIMEOUT):
        """A WLED at host? → {name, mac, leds, ver, arch} or None."""
        info = await self.get(host, "/json/info", timeout)
        if not isinstance(info, dict) or "ver" not in info or not isinstance(info.get("leds"), dict):
            return None
        return {"name": str(info.get("name") or "")[:80], "mac": clean_mac(info.get("mac")),
                "leds": info["leds"].get("count"), "ver": str(info.get("ver")), "arch": info.get("arch")}

    def view(self, node, full=False):
        """What the canvas and the sidebar need of a strip (node.view)."""
        live = self.live.get(node["id"], {})
        state = live.get("state") or {}
        info = live.get("info") or {}
        segs = state.get("seg") or []
        main = next((s for s in segs if s.get("id") == state.get("mainseg", 0)), segs[0] if segs else {})
        effects = live.get("effects") or []
        fx = main.get("fx")
        links = self.links(node)
        top = self.shown.get(node["id"])
        out = {"known": True, "name": node["name"], "icon": "led_strip_variant", "ui": "wled", "entities": 0,
               "available": bool(live.get("online")), "head": None,
               "online": bool(live.get("online")), "on": state.get("on"), "bri": state.get("bri"),
               "fx": effects[fx] if isinstance(fx, int) and 0 <= fx < len(effects) else None, "fx_id": fx,
               "col": (main.get("col") or [])[:3], "pal": main.get("pal"), "sx": main.get("sx"),
               "leds": (info.get("leds") or {}).get("count") or node.get("leds"), "ps": state.get("ps"),
               "live": bool((info.get("live") if isinstance(info, dict) else False)),
               "layer": top.split(":", 1)[0] if top else None, "base": links["base"],
               "busy": bool(top and not top.startswith(("music", "screen")))}
        if full:
            out["list"] = []
        return out

    def links(self, node):
        links = node.get("links") if isinstance(node.get("links"), dict) else {}
        return {"base": links.get("base") if links.get("base") in BY_ID else None,
                "on": [s for s in links.get("on") or [] if s in BY_ID],
                "opts": {k: DEFAULT_OPTS.get(k, {}) | (v if isinstance(v, dict) else {}) for k, v in
                         ({**{k: {} for k in DEFAULT_OPTS}, **(links.get("opts") or {})}).items() if k in BY_ID}}

    # ── one link per strip ──
    def sync_tasks(self):
        ids = {n["id"] for n in self.nodes()}
        for node_id in list(self.tasks):
            if node_id not in ids:
                self.tasks.pop(node_id).cancel()
                self.live.pop(node_id, None)
        for node in self.nodes():
            if node["id"] not in self.tasks:
                self.tasks[node["id"]] = asyncio.ensure_future(self.link(node["id"]))

    def node(self, node_id):
        return next((n for n in self.nodes() if n["id"] == node_id), None)

    def took(self, node_id, data, own=False):
        """{state, info} from the strip (WebSocket or /json/si); `own`: the answer to core's send."""
        live = self.live.setdefault(node_id, {})
        if isinstance(data.get("state"), dict):
            before = live.get("state")
            live["state"] = data["state"]
            if before and not own and time.time() - self.sent_at.get(node_id, 0) > OWN:
                self.by_hand(node_id, before, data["state"])
        if isinstance(data.get("info"), dict):
            live["info"] = data["info"]
            node = self.node(node_id)
            mac = clean_mac(data["info"].get("mac"))
            if node and mac and node.get("mac") != mac:
                node["mac"] = mac
                self.home.save()
        live.update(online=True, seen=time.time(), error=None)
        self.hub.emit("wled", node=node_id, state=live.get("state"), info=self.info_view(live.get("info")))

    def info_view(self, info):
        info = info or {}
        leds = info.get("leds") or {}
        wifi = info.get("wifi") or {}
        return {"ver": info.get("ver"), "arch": info.get("arch"), "name": info.get("name"), "ip": info.get("ip"),
                "mac": clean_mac(info.get("mac")), "count": leds.get("count"), "pwr": leds.get("pwr"),
                "maxpwr": leds.get("maxpwr"), "fps": leds.get("fps"), "rgbw": leds.get("rgbw"), "cct": leds.get("cct"),
                "rssi": wifi.get("rssi"), "signal": wifi.get("signal"), "uptime": info.get("uptime"),
                "live": info.get("live"), "lm": info.get("lm")}

    async def lists(self, node_id, host):
        live = self.live.setdefault(node_id, {})
        if not live.get("effects"):
            effects = await self.get(host, "/json/eff")
            if isinstance(effects, list):
                live["effects"] = [str(e) for e in effects]
        if not live.get("palettes"):
            palettes = await self.get(host, "/json/pal")
            if isinstance(palettes, list):
                live["palettes"] = [str(p) for p in palettes]

    async def link(self, node_id):
        while True:
            node = self.node(node_id)
            if node is None:
                return
            host = node["wled"]
            got = await self.get(host, "/json/si")
            if isinstance(got, dict) and "state" in got:
                self.took(node_id, got)
                await self.lists(node_id, host)
                self.wake.set()
                try:
                    async with self.home.client().ws_connect(self.url(host, "/ws").replace("http", "ws", 1),
                                                             heartbeat=30) as ws:
                        async for message in ws:
                            if message.type == aiohttp.WSMsgType.TEXT:
                                try:
                                    data = json.loads(message.data)
                                except ValueError:
                                    continue
                                if isinstance(data, dict) and ("state" in data or "info" in data):
                                    self.took(node_id, data)
                            elif message.type in (aiohttp.WSMsgType.ERROR, aiohttp.WSMsgType.CLOSE):
                                break
                except (aiohttp.ClientError, OSError, asyncio.TimeoutError):
                    pass
                # no WebSocket (older WLED, a proxy): read it every 10 s until it comes back
                for _ in range(int(RETRY // POLL) or 1):
                    await asyncio.sleep(POLL)
                    got = await self.get(host, "/json/si")
                    if not isinstance(got, dict) or "state" not in got:
                        break
                    self.took(node_id, got)
                continue
            live = self.live.setdefault(node_id, {})
            if live.get("online"):
                live.update(online=False, error="unreachable")
                self.home.changed()
            await asyncio.sleep(RETRY)

    async def send(self, node, state):
        self.sent_at[node["id"]] = time.time()
        got = await self.post(node["wled"], "/json/state", {**state, "v": True})
        self.sent_at[node["id"]] = time.time()
        if got is None:
            raise Refused(502, "The strip did not answer", "unreachable")
        if isinstance(got, dict) and "on" in got:
            self.took(node["id"], {"state": got}, own=True)
        return got

    # ── by hand ──
    @staticmethod
    def main_seg(state):
        segs = [s for s in (state or {}).get("seg") or [] if isinstance(s, dict)]
        return next((s for s in segs if s.get("id", 0) == (state or {}).get("mainseg", 0)), segs[0] if segs else {})

    def by_hand(self, node_id, before, after):
        """A state core did not send: a new look of the main segment is the user's (on the strip, the phone)."""
        old, new = self.main_seg(before), self.main_seg(after)
        fx_changed = old.get("fx") != new.get("fx")
        preset = after.get("ps") not in (None, -1, 0) and after.get("ps") != before.get("ps")
        if not (fx_changed or old.get("col") != new.get("col") or old.get("pal") != new.get("pal") or preset):
            return
        node = self.node(node_id)
        if node is None:
            return
        if fx_changed and isinstance(new.get("fx"), int):
            self.count(node, new["fx"])
        self.hand_change(node, look=True)

    def hand_change(self, node, look):
        """What set_state does for a change by hand: the shown layer is held, a look of its own ends the base."""
        self.took_over(node["id"])
        links = node.get("links") or {}
        if look and links.get("base"):
            links["base"] = None
            node["links"] = links
            self.home.save()
            self.home.changed()

    def count(self, node, fx):
        used = node.get("fx_used") if isinstance(node.get("fx_used"), dict) else {}
        used[str(fx)] = int(used.get(str(fx)) or 0) + 1
        node["fx_used"] = used
        self.home.save_soon()

    @staticmethod
    def used(node):
        used = node.get("fx_used") if isinstance(node.get("fx_used"), dict) else {}
        items = [(int(k), int(v)) for k, v in used.items() if str(k).lstrip("-").isdigit() and isinstance(v, (int, float))]
        return [{"fx": fx, "n": n} for fx, n in sorted(items, key=lambda i: (-i[1], i[0]))[:USED]]

    # ── sources ──
    def signal(self, source, data):
        now = time.time()
        if not data.get("active", True):
            self.signals.pop(source, None)
        else:
            ttl = data.get("ttl")
            self.signals[source] = {k: v for k, v in data.items() if k in ("state", "progress", "color", "colors", "name", "app")} | {
                "at": now, "until": now + float(ttl) if isinstance(ttl, (int, float)) and 0 < ttl <= 86400 else None}
        if source == "pc":
            asyncio.ensure_future(self.pc(data))
        self.wake.set()

    def active(self, source, now):
        sig = self.signals.get(source)
        if sig and sig.get("until") and sig["until"] < now:
            self.signals.pop(source, None)
            return None
        return sig

    def on_event(self, kind, data):
        """core's own events (Hub listener): reminders due and done."""
        if kind == "reminder" and not data.get("escalated"):
            rem = data.get("reminder") or {}
            if rem.get("id") is not None:
                self.reminders[str(rem["id"])] = time.time()
                self.wake.set()
        elif kind == "reminder_ack":
            if self.reminders.pop(str(data.get("id")), None) is not None:
                self.wake.set()
        elif kind in ("service", "pressure", "power"):
            self.wake.set()

    def core_signals(self, now):
        """What core knows itself, as signals of the same shape as the shell's."""
        out = {}
        # reminders: until they are done, at most 30 minutes
        self.reminders = {k: t for k, t in self.reminders.items() if now - t < 1800}
        if self.reminders:
            out["reminders"] = {"state": "alert"}
        app = self.app or {}
        services = app.get("services") if hasattr(app, "get") else None
        guard = app.get("guard") if hasattr(app, "get") else None
        try:
            down = [s for s in services.status.values() if s.get("state") == "down"] if services else []
        except AttributeError:
            down = []
        if down or (guard is not None and getattr(guard, "level", "ok") not in ("ok", "")):
            out["server"] = {"state": "error"}
        power = app.get("power") if hasattr(app, "get") else None
        try:
            if power and any(e.get("waking") for e in power.all()):
                out["remote"] = {"state": "busy"}
        except Exception:  # noqa: BLE001 – a lamp must not stop on the power list
            pass
        hass = self.home.hass
        for node in self.home.nodes:
            device = node.get("device")
            if not device or device not in getattr(hass, "devices", {}):
                continue
            ui = hass.ui_of(device)
            if ui == "vacuum":
                entity = next((e for e in hass.by_device.get(device, ()) if e.startswith("vacuum.")), None)
                state = (hass.states.get(entity) or {}).get("state")
                if state in ("cleaning", "returning"):
                    out["vacuum"] = {"state": "busy"}
                elif state == "error":
                    out["vacuum"] = {"state": "error"}
            elif ui == "washer":
                entities = hass.by_device.get(device, ())
                mode = next((e for e in entities if e.startswith("sensor.") and e.endswith("_mode")), None)
                remain = next((e for e in entities if e.startswith("sensor.") and e.endswith("_remaining_time")), None)
                busy = (hass.states.get(mode) or {}).get("state") in ("2", "3")
                track = self.washers.setdefault(node["id"], {"busy": False, "top": 0, "done": 0})
                try:
                    left = float((hass.states.get(remain) or {}).get("state"))
                except (TypeError, ValueError):
                    left = None
                if busy:
                    if not track["busy"]:
                        track["top"] = 0
                    if left is not None:
                        track["top"] = max(track["top"], left)
                    progress = 1 - left / track["top"] if left is not None and track["top"] else 0
                    out["washer"] = {"state": "progress", "progress": round(progress * 100)}
                elif track["busy"]:
                    track["done"] = now
                if not busy and track["done"] and now - track["done"] < ON_DONE["washer"]:
                    out["washer"] = {"state": "done"}
                track["busy"] = busy
        # power use of all plugs against the maximum chosen per strip
        use = sum((l.get("reading") or {}).get("power") or 0 for l in self.home.live.values() if l.get("online"))
        out["energy"] = {"state": "level", "watts": use}
        return out

    def fx(self, node_id, *names, default=0):
        effects = self.live.get(node_id, {}).get("effects") or []
        lower = [e.lower() for e in effects]
        for name in names:
            if name.lower() in lower:
                return lower.index(name.lower())
        return default

    def pal(self, node_id, *names, default=0):
        palettes = [p.lower() for p in self.live.get(node_id, {}).get("palettes") or []]
        for name in names:
            if name.lower() in palettes:
                return palettes.index(name.lower())
        return default

    def look(self, node, source, sig, opts):
        """A source's signal → the WLED state it shows on this strip (None: nothing to show)."""
        node_id = node["id"]
        live = self.live.get(node_id, {})
        state = live.get("state") or {}
        leds = ((live.get("info") or {}).get("leds") or {}).get("count") or node.get("leds") or 30
        kind = sig.get("state")
        given = rgb(sig.get("color"))

        def whole(fx, colours, sx=128, ix=128, pal=0):
            others = [{"id": s["id"], "stop": 0} for s in state.get("seg") or [] if s.get("id", 0) != 0]
            return {"on": True, "seg": [{"id": 0, "start": 0, "stop": leds, "on": True, "bri": 255, "fx": fx, "sx": sx,
                                         "ix": ix, "pal": pal, "col": [list(c) for c in colours], "frz": False}] + others}

        if source in ("music", "screen"):
            return {"realtime": True}
        if source == "game":
            colour = given or (79, 180, 255)
            return whole(self.fx(node_id, "Breathe"), [colour, dim(colour, 0.25), (0, 0, 0)], sx=40)
        if source == "wallpaper":
            colours = [rgb(c) for c in sig.get("colors") or []]
            colours = [c for c in colours if c][:3] or [(79, 180, 255), (155, 140, 255), (56, 209, 209)]
            while len(colours) < 3:
                colours.append(colours[-1])
            return whole(self.fx(node_id, "Palette", "Colorwaves", "Flow"), colours, sx=30, ix=128,
                         pal=self.pal(node_id, "Color Gradient", "Colors 1&2"))
        if source == "energy":
            top = float(opts.get("max") or 2000)
            share = max(0.0, min(1.0, float(sig.get("watts") or 0) / top))
            hue = (1 - share) * 0.33
            colour = tuple(round(v * 255) for v in colorsys.hsv_to_rgb(hue, 1, 1))
            return whole(self.fx(node_id, "Percent"), [colour, (0, 0, 0), (0, 0, 0)], ix=max(1, round(share * 100)))
        if kind == "progress":
            colour = given or COLOURS.get(source, (79, 180, 255))
            pct = max(0, min(100, round(float(sig.get("progress") or 0))))
            return whole(self.fx(node_id, "Percent"), [colour, dim(colour, 0.06), (0, 0, 0)], ix=pct, sx=200)
        if kind == "done":
            return whole(self.fx(node_id, "Breathe"), [COLOURS["done"], (0, 0, 0), (0, 0, 0)], sx=160)
        if kind == "error":
            return whole(self.fx(node_id, "Breathe"), [COLOURS["error"], (0, 0, 0), (0, 0, 0)], sx=200)
        if kind == "busy":
            colour = given or COLOURS.get(source, (79, 180, 255))
            return whole(self.fx(node_id, "Scanner", "Larson Scanner", "Running"), [colour, (0, 0, 0), (0, 0, 0)], sx=150, ix=60)
        if kind in ("flash", "alert"):
            colour = given or COLOURS.get(source, (79, 180, 255))
            return whole(self.fx(node_id, "Breathe"), [colour, (0, 0, 0), (0, 0, 0)], sx=230 if kind == "flash" else 120)
        if kind == "on" and source == "mic":
            return whole(0, [COLOURS["mic"], (0, 0, 0), (0, 0, 0)])
        return None

    def layer_of(self, node, signals):
        """→ (key, priority, state) of the layer this strip shows now, or None for its own state."""
        links = self.links(node)
        chosen = ([links["base"]] if links["base"] else []) + [s for s in links["on"] if BY_ID[s][1] == "show"]
        best = None
        for source in chosen:
            sig = signals.get(source)
            if not sig:
                continue
            state = self.look(node, source, sig, links["opts"].get(source, {}))
            if state is None:
                continue
            key = f"{source}:{json.dumps(state, sort_keys=True)}"
            if node["id"] in self.held and source in self.held[node["id"]]:
                continue
            priority = BY_ID[source][5]
            if best is None or priority > best[1]:
                best = (key, priority, state)
        return best

    async def apply(self, now):
        signals = {k: v for k, v in self.core_signals(now).items()}
        for source in list(self.signals):
            sig = self.active(source, now)
            if sig:
                signals[source] = sig
        changed = False
        for node in self.nodes():
            node_id = node["id"]
            live = self.live.get(node_id, {})
            if not live.get("online"):
                continue
            # a source the user took over by hand comes back when it has nothing to show
            held = self.held.get(node_id)
            if held:
                held &= {s for s in held if signals.get(s)}
                if not held:
                    self.held.pop(node_id, None)
            best = self.layer_of(node, signals)
            key = best[0] if best else None
            if key == self.shown.get(node_id):
                continue
            try:
                if best is None:
                    snapshot = self.snapshots.pop(node_id, None)
                    if snapshot:
                        await self.send(node, snapshot)
                elif best[2].get("realtime"):
                    snapshot = self.snapshots.pop(node_id, None)
                    if snapshot:
                        await self.send(node, snapshot)
                else:
                    if node_id not in self.snapshots:
                        self.snapshots[node_id] = snapshot_of(live.get("state"))
                    state = dict(best[2])
                    own = self.snapshots[node_id] or {}
                    state["bri"] = own.get("bri") if own.get("on") and own.get("bri") else 128
                    await self.send(node, state)
            except Refused:
                continue
            if key is None:
                self.shown.pop(node_id, None)
            else:
                self.shown[node_id] = key
            changed = True
        if changed:
            self.home.changed()

    async def acts(self, now):
        """Sunrise and evening: once a day at their time."""
        when = datetime.datetime.fromtimestamp(now)
        minute = when.strftime("%H:%M")
        day = when.date().isoformat()
        for node in self.nodes():
            links = self.links(node)
            for source in ("sunrise", "evening"):
                if source not in links["on"]:
                    continue
                opts = links["opts"].get(source, {})
                at = opts.get("at") or DEFAULT_OPTS[source]["at"]
                if source == "sunrise":
                    # it starts so that it is full at `at`
                    minutes = int(opts.get("minutes") or 20)
                    start = (datetime.datetime.combine(when.date(), datetime.time(*map(int, at.split(":")))) -
                             datetime.timedelta(minutes=minutes))
                    if start.weekday() not in (opts.get("days") or DEFAULT_OPTS["sunrise"]["days"]):
                        continue
                    if start.strftime("%H:%M") != minute or self.done_acts.get((node["id"], source)) == day:
                        continue
                    self.done_acts[(node["id"], source)] = day
                    state = {"on": True, "bri": 1, "seg": [{"id": 0, "fx": 0, "col": [[255, 160, 60], [0, 0, 0], [0, 0, 0]]}],
                             "nl": {"on": True, "dur": minutes, "mode": 3, "tbri": 255}}
                else:
                    if at != minute or self.done_acts.get((node["id"], source)) == day:
                        continue
                    self.done_acts[(node["id"], source)] = day
                    live = (self.live.get(node["id"]) or {}).get("state") or {}
                    if not live.get("on"):
                        continue
                    bri = max(1, min(255, round(int(opts.get("bri") or 30) * 2.55)))
                    state = {"bri": bri, "transition": 600, "seg": [{"id": 0, "fx": 0, "col": [list(COLOURS["evening"]), [0, 0, 0], [0, 0, 0]]}]}
                try:
                    await self.send(node, state)
                except Refused:
                    pass

    async def pc(self, data):
        """The PC went to sleep or off (state off) or came back (on): strips that follow it."""
        state = data.get("state")
        for node in self.nodes():
            if "pc" not in self.links(node)["on"]:
                continue
            live = (self.live.get(node["id"]) or {}).get("state") or {}
            try:
                if state == "off" and live.get("on"):
                    self.pc_off.add(node["id"])
                    await self.send(node, {"on": False})
                elif state == "on" and node["id"] in self.pc_off:
                    self.pc_off.discard(node["id"])
                    await self.send(node, {"on": True})
            except Refused:
                pass

    async def run(self):
        last_act = 0
        while True:
            try:
                self.sync_tasks()
                now = time.time()
                await self.apply(now)
                if now - last_act >= 20:
                    last_act = now
                    await self.acts(now)
            except Exception as error:  # noqa: BLE001 – the loop must go on
                print("wled:", repr(error), flush=True)
            try:
                await asyncio.wait_for(self.wake.wait(), TICK)
            except asyncio.TimeoutError:
                pass
            self.wake.clear()

    def took_over(self, node_id):
        """The user changed the strip by hand: what shows now stays until its source changes."""
        key = self.shown.pop(node_id, None)
        self.snapshots.pop(node_id, None)
        if key:
            self.held.setdefault(node_id, set()).add(key.split(":", 1)[0])

    def catalog(self):
        return [{"id": s[0], "kind": s[1], "from": s[2], "name": s[3], "icon": s[4]} for s in SOURCES]

    def shell_view(self):
        """For the shell: every strip, where it is and which sources of the shell it follows."""
        out = []
        for node in self.nodes():
            links = self.links(node)
            wanted = set(([links["base"]] if links["base"] else []) + links["on"])
            out.append({"id": node["id"], "name": node["name"], "host": node["wled"], "view": self.view(node),
                        "sources": sorted(wanted), "socket": node.get("socket")})
        return out

    async def close(self):
        for task in self.tasks.values():
            task.cancel()


# ── routes ──
def strip_of(request):
    home = request.app["smarthome"]
    node = home.find_node(request.match_info["id"])
    if not node.get("wled"):
        raise Refused(404, "This is no LED strip", "missing")
    return home, node


async def get_strip(request):
    need(request, "read")
    home, node = strip_of(request)
    strips = home.wled
    live = strips.live.get(node["id"], {})
    presets = await strips.get(node["wled"], "/presets.json") if live.get("online") else None
    return {"node": home.node_view(node), "state": live.get("state"), "info": strips.info_view(live.get("info")),
            "online": bool(live.get("online")), "effects": live.get("effects") or [], "palettes": live.get("palettes") or [],
            "presets": presets if isinstance(presets, dict) else {}, "links": strips.links(node), "sources": strips.catalog(),
            "layer": strips.shown.get(node["id"], "").split(":", 1)[0] or None, "used": strips.used(node)}


async def set_state(request):
    need(request, "home")
    home, node = strip_of(request)
    data = clean_state(await body(request))
    if not data:
        raise ValueError("nothing to change")
    strips = home.wled
    # a look of its own chosen by hand ends the base preset of the shell
    look = data.get("ps") not in (None, -1) or any(k in s for s in data.get("seg") or [] for k in ("fx", "col", "pal"))
    strips.hand_change(node, look)
    segs = data.get("seg") or []
    main = (strips.live.get(node["id"], {}).get("state") or {}).get("mainseg", 0)
    fx = next((s["fx"] for s in sorted(segs, key=lambda s: s.get("id", 0) != main) if isinstance(s.get("fx"), int)), None)
    if fx is not None:
        strips.count(node, fx)
    got = await strips.send(node, data)
    home.changed()
    return {"state": got}


async def identify(request):
    """A short white blink so the strip shows itself; its state comes back after."""
    need(request, "home")
    home, node = strip_of(request)
    strips = home.wled
    live = strips.live.get(node["id"], {})
    before = snapshot_of(live.get("state"))
    leds = ((live.get("info") or {}).get("leds") or {}).get("count") or 30
    await strips.send(node, {"on": True, "bri": 255, "seg": [{"id": 0, "start": 0, "stop": leds, "fx": strips.fx(node["id"], "Blink", default=1),
                                                                "sx": 220, "col": [[255, 255, 255], [0, 0, 0], [0, 0, 0]]}]})

    async def back():
        await asyncio.sleep(3)
        if before:
            try:
                await strips.send(node, before)
            except Refused:
                pass
    asyncio.ensure_future(back())
    return {"ok": True}


async def identify_host(request):
    """The same for a strip the scan found but nobody added yet: {host}."""
    need(request, "admin")
    from .smarthome import private_host
    home = request.app["smarthome"]
    data = await body(request)
    host = private_host(data.get("host"))
    strips = home.wled
    if not await strips.identify(host):
        raise Refused(404, "No WLED answers at this address", "not_found")
    before = await strips.get(host, "/json/state")
    await strips.post(host, "/json/state", {"on": True, "bri": 255, "seg": [{"id": 0, "fx": 1, "sx": 220, "col": [[255, 255, 255], [0, 0, 0], [0, 0, 0]]}]})

    async def back():
        await asyncio.sleep(3)
        if isinstance(before, dict):
            await strips.post(host, "/json/state", snapshot_of(before))
    asyncio.ensure_future(back())
    return {"ok": True}


async def add_strip(request):
    """{host, name?, at?, socket?}"""
    who = need(request, "admin")
    from . import auth
    from .smarthome import own_name, place, private_host, socket_of
    home = request.app["smarthome"]
    data = await body(request)
    host = private_host(data.get("host"))
    found = await home.wled.identify(host)
    if not found:
        raise Refused(404, "No WLED answers at this address", "not_found")
    if any(n.get("wled") == host or (found["mac"] and n.get("mac") == found["mac"]) for n in home.wled.nodes()):
        raise Refused(409, "This strip is already added", "exists")
    x, y = place(data.get("at") or [0, 0])
    node = {"id": "hn_" + secrets.token_hex(5), "device": None, "wled": host, "mac": found["mac"],
            "name": own_name(data.get("name") or found["name"] or host), "leds": found["leds"],
            "socket": socket_of(home, data.get("socket")), "x": x, "y": y, "added": time.time(), "links": {}}
    home.nodes.append(node)
    home.save()
    home.wled.sync_tasks()
    home.changed()
    request.app["log"].add("smarthome_changed", who.label, auth.client_ip(request), {"added strip": node["name"], "host": host})
    return {"node": home.node_view(node)}


async def set_links(request):
    """{base?: source|null, on?: [source], opts?: {source: {…}}} – the presets of the shell and core this strip follows."""
    need(request, "home")
    home, node = strip_of(request)
    data = await body(request)
    links = dict(node.get("links") or {})
    if "base" in data:
        base = data["base"]
        if base is not None and (base not in BY_ID or BY_ID[base][1] != "base"):
            raise ValueError("base is a source of kind base")
        links["base"] = base
    if "on" in data:
        on = data["on"]
        if not isinstance(on, list) or any(s not in BY_ID or BY_ID[s][1] == "base" for s in on):
            raise ValueError("on is a list of sources of kind show or act")
        links["on"] = sorted(set(on))
    if "opts" in data:
        opts = dict(links.get("opts") or {})
        for source, value in (data["opts"] or {}).items():
            if source not in DEFAULT_OPTS or not isinstance(value, dict):
                raise ValueError(f"{source} has no options")
            clean = {}
            if "at" in value:
                clean["at"] = hhmm(value["at"])
            if "days" in value:
                days = value["days"]
                if not isinstance(days, list) or any(not isinstance(d, int) or not 0 <= d <= 6 for d in days):
                    raise ValueError("days are 0 (Monday) … 6")
                clean["days"] = sorted(set(days))
            for key, low, high in (("minutes", 1, 120), ("bri", 1, 100), ("max", 50, 10000)):
                if key in value:
                    number = int(value[key])
                    if not low <= number <= high:
                        raise ValueError(f"{key} is {low}–{high}")
                    clean[key] = number
            opts[source] = {**opts.get(source, {}), **clean}
        links["opts"] = opts
    node["links"] = links
    home.wled.held.pop(node["id"], None)
    home.save()
    home.wled.wake.set()
    home.changed()
    return {"links": home.wled.links(node)}


async def presets(request):
    """{save: {id?, name}} keeps the strip's look as a WLED preset, {delete: id} drops one."""
    need(request, "home")
    home, node = strip_of(request)
    data = await body(request)
    strips = home.wled
    if "save" in data:
        save = data["save"] or {}
        name = str(save.get("name") or "").strip()[:32]
        if not name:
            raise ValueError("name is empty")
        slot = save.get("id")
        if slot is None:
            have = await strips.get(node["wled"], "/presets.json") or {}
            used = {int(k) for k in have if str(k).isdigit()}
            slot = next(i for i in range(1, 251) if i not in used)
        if not isinstance(slot, int) or not 1 <= slot <= 250:
            raise ValueError("id is 1–250")
        await strips.send(node, {"psave": slot, "n": name, "ib": True, "sb": True})
    elif "delete" in data:
        slot = data["delete"]
        if not isinstance(slot, int) or not 1 <= slot <= 250:
            raise ValueError("id is 1–250")
        await strips.send(node, {"pdel": slot})
    else:
        raise ValueError("save or delete")
    await asyncio.sleep(0.4)          # WLED writes presets.json after answering
    got = await strips.get(node["wled"], "/presets.json")
    return {"presets": got if isinstance(got, dict) else {}}


CFG = {
    # portal key → path in WLED's cfg.json
    "count": ("hw", "led", "total"), "maxpwr": ("hw", "led", "maxpwr"), "ledma": ("hw", "led", "ledma"),
    "type": ("hw", "led", "ins", 0, "type"), "order": ("hw", "led", "ins", 0, "order"),
    "pin": ("hw", "led", "ins", 0, "pin", 0), "rev": ("hw", "led", "ins", 0, "rev"),
    "boot_ps": ("def", "ps"), "boot_on": ("def", "on"), "boot_bri": ("def", "bri"),
    "transition": ("light", "tr", "dur"), "gamma": ("light", "gc", "col"),
    "name": ("id", "name"), "send": ("if", "sync", "send", "en"), "recv": ("if", "sync", "recv", "bri"),
}


def dig(data, path):
    for step in path:
        try:
            data = data[step]
        except (KeyError, IndexError, TypeError):
            return None
    return data


async def get_config(request):
    need(request, "read")
    home, node = strip_of(request)
    cfg = await home.wled.get(node["wled"], "/json/cfg")
    if not isinstance(cfg, dict):
        raise Refused(502, "The strip did not answer", "unreachable")
    return {"config": {key: dig(cfg, path) for key, path in CFG.items()}}


async def set_config(request):
    """A few of WLED's settings (CFG); LED wiring changes make the strip restart itself."""
    who = need(request, "admin")
    from . import auth
    home, node = strip_of(request)
    data = await body(request)
    strips = home.wled
    cfg = await strips.get(node["wled"], "/json/cfg")
    if not isinstance(cfg, dict):
        raise Refused(502, "The strip did not answer", "unreachable")
    limits = {"count": (1, 8192), "maxpwr": (0, 65000), "ledma": (0, 255), "type": (0, 255), "order": (0, 5),
              "pin": (0, 48), "boot_ps": (0, 250), "boot_bri": (0, 255), "transition": (0, 655)}
    out = {}
    for key, value in data.items():
        if key not in CFG:
            raise ValueError(f"{key} is not a setting here")
        if key in limits:
            low, high = limits[key]
            value = int(value)
            if not low <= value <= high:
                raise ValueError(f"{key} is {low}–{high}")
        elif key == "name":
            value = str(value or "").strip()[:32]
            if not value:
                raise ValueError("name is empty")
        else:
            value = bool(value)
        out[key] = value
    # WLED takes the whole bus entry back; change it in the copy it gave
    for key, value in out.items():
        path = CFG[key]
        target = cfg
        for step in path[:-1]:
            target = target[step]
        target[path[-1]] = value
    if "count" in out:
        bus = dig(cfg, ("hw", "led", "ins", 0))
        if isinstance(bus, dict):
            bus["len"] = out["count"]
    piece = {k: cfg[k] for k in {CFG[key][0] for key in out}}
    got = await strips.post(node["wled"], "/json/cfg", piece, timeout=8)
    if got is None:
        raise Refused(502, "The strip did not take the settings", "strip")
    if "name" in out:
        node["name"] = out["name"]
        home.save()
        home.changed()
    request.app["log"].add("smarthome_changed", who.label, auth.client_ip(request), {"strip": node["name"], "settings": sorted(out)})
    return {"ok": True, "restarts": any(k in out for k in ("count", "type", "order", "pin", "rev"))}


async def live_leds(request):
    """What the LEDs show right now (WLED's /json/live, at most 256 of them): {leds: ["rrggbb", …]}."""
    need(request, "read")
    home, node = strip_of(request)
    got = await home.wled.get(node["wled"], "/json/live", timeout=2.0)
    leds = got.get("leds") if isinstance(got, dict) else None
    if not isinstance(leds, list):
        raise Refused(502, "The strip did not answer", "unreachable")
    return {"leds": [str(v)[-6:] for v in leds[:256]]}


async def restart(request):
    need(request, "admin")
    home, node = strip_of(request)
    await home.wled.post(node["wled"], "/json/state", {"rb": True})
    return {"ok": True}


async def signals(request):
    """The shell's sources: {source, active?, state?, progress?, color?, colors?, ttl?}."""
    need(request, "read")
    home = request.app["smarthome"]
    data = await body(request)
    source = data.get("source")
    if source not in BY_ID or BY_ID[source][2] != "shell":
        raise ValueError("source is one the shell sends")
    if data.get("state") not in (None, "progress", "done", "error", "busy", "flash", "alert", "on", "off", "level"):
        raise ValueError("state is progress, done, error, busy, flash, alert, on, off or level")
    if "progress" in data and not isinstance(data["progress"], (int, float)):
        raise ValueError("progress is 0–100")
    if data.get("color") is not None and rgb(data["color"]) is None:
        raise ValueError("color is #rrggbb")
    home.wled.signal(source, data)
    return {"ok": True}


async def shell_strips(request):
    need(request, "read")
    home = request.app["smarthome"]
    return {"strips": home.wled.shell_view(), "sources": home.wled.catalog()}


def routes(app):
    app.router.add_post("/api/smarthome/wled", add_strip)
    app.router.add_post("/api/smarthome/wled/identify", identify_host)
    app.router.add_get("/api/smarthome/wled/shell", shell_strips)
    app.router.add_post("/api/smarthome/signals", signals)
    app.router.add_get("/api/smarthome/nodes/{id}/wled", get_strip)
    app.router.add_post("/api/smarthome/nodes/{id}/wled/state", set_state)
    app.router.add_post("/api/smarthome/nodes/{id}/wled/identify", identify)
    app.router.add_put("/api/smarthome/nodes/{id}/wled/links", set_links)
    app.router.add_post("/api/smarthome/nodes/{id}/wled/presets", presets)
    app.router.add_get("/api/smarthome/nodes/{id}/wled/config", get_config)
    app.router.add_patch("/api/smarthome/nodes/{id}/wled/config", set_config)
    app.router.add_post("/api/smarthome/nodes/{id}/wled/restart", restart)
    app.router.add_get("/api/smarthome/nodes/{id}/wled/live", live_leds)
