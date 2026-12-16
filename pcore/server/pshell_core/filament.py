"""Filament: the spools at home and what each print takes of them (docs/core.md
"Filament"). Kept by core beside the printer (printer.py), so the shell, the
phone and the portal see one stock.

- A spool: material ("PLA Matte"), colour (#rrggbb) and its name, brand,
  net weight, what is left, the empty spool's weight (tare, remembered per
  brand), price, the Orca filament profile, opened / dried days. `loaded`
  is the spool in the printer (one, no ACE).
- `POST …/forecast {layers, seconds, segments, buffer?}`: the job's filament
  curve (grams printed up to the end of each layer, and seconds) against the
  spools picked for it → where each spool ends, the swaps, what is short, the
  cost. `segments` [{spool, from}] are the spool at the start (from 1) and
  colour changes by height; a spool that runs out gets a swap at the last
  layer it covers (minus the buffer) onto the next spool given for it
  (`then`) or the best match from the stock.
- `POST …/plan` (the PC, as it starts a print): the same, kept while it
  prints. Core follows the layer: a notice `spool_swap_soon` some minutes
  before a swap, then (pauseBy "core") the printer is paused once the layer
  after the spool's last one begins, notice `spool_swap`; `POST …/load {id,
  resume?}` says which spool is in now (and resumes). With pauseBy "gcode"
  the PC wrote the pause into the G-code and core only waits for it.
- A print that ends takes off what was printed (a stopped one up to the
  layer it reached), logs it on the spools and in `prints` (cost of filament
  and of the power the printer's plug counted), and a spool under `low`
  grams gives a notice `filament_low` (once).

State: `<state>/filament.json`. Event `filament` with the view.
"""
import json
import os
import re
import secrets
import time
from pathlib import Path

from .auth import Refused, need
from .services import body

COLOUR = re.compile(r"^#[0-9a-fA-F]{6}$")
DAY = re.compile(r"^\d{4}-\d{2}-\d{2}$")
MAX_SPOOLS = 300
MAX_LOG = 40
MAX_PRINTS = 400
MAX_LAYERS = 20000
MAX_JOBS = 300
DEFAULTS = {"low": 100, "buffer": 15, "warn": 10, "pauseBy": "core", "kwh": 0.32, "plug": "", "dryDays": 30}
# how long a material keeps well once opened (days), for the "dry first" hint
KEEPS = {"PLA": 60, "PETG": 30, "TPU": 14, "ABS": 30, "ASA": 30, "PA": 7, "PC": 14}
BASES = ("PETG", "PLA", "TPU", "ABS", "ASA", "PA", "PC", "PVA", "HIPS")


def now_ms():
    return int(time.time() * 1000)


def base_of(material):
    upper = str(material or "").upper()
    for base in BASES:
        if upper.startswith(base):
            return base
    return upper.split(" ")[0] if upper else "PLA"


def num(value, field, low=0.0, high=1e9):
    try:
        out = float(value)
    except (TypeError, ValueError):
        raise ValueError(f"{field} is a number") from None
    if out != out or out < low or out > high:
        raise ValueError(f"{field} out of range")
    return out


def text(value, field, size=60):
    out = str(value or "").strip()
    if len(out) > size:
        raise ValueError(f"{field} too long")
    return out


def day(value, field):
    if value in (None, ""):
        return None
    if not isinstance(value, str) or not DAY.match(value):
        raise ValueError(f"{field} is YYYY-MM-DD")
    return value


def rgb(colour):
    c = colour.lstrip("#")
    return tuple(int(c[i:i + 2], 16) for i in (0, 2, 4))


def distance(a, b):
    """How far apart two colours look (redmean, 0 … ~765)."""
    (r1, g1, b1), (r2, g2, b2) = rgb(a), rgb(b)
    mean = (r1 + r2) / 2
    dr, dg, db = r1 - r2, g1 - g2, b1 - b2
    return ((2 + mean / 256) * dr * dr + 4 * dg * dg + (2 + (255 - mean) / 256) * db * db) ** .5


def curve_of(data):
    layers = data.get("layers")
    seconds = data.get("seconds") or []
    if not isinstance(layers, list) or not layers or len(layers) > MAX_LAYERS:
        raise ValueError("layers: grams up to each layer")
    grams = [num(v, "layers") for v in layers]
    if any(b < a - 1e-6 for a, b in zip(grams, grams[1:])):
        raise ValueError("layers only grow")
    if seconds and len(seconds) != len(grams):
        raise ValueError("seconds: one per layer")
    secs = [num(v, "seconds") for v in seconds] if seconds else [0.0] * len(grams)
    return grams, secs


class Filament:
    def __init__(self, printer):
        self.printer = printer
        self.home = printer.home
        self.hub = printer.hub
        self.path = Path(self.home.path).parent / "filament.json"
        self.spools, self.brands, self.loaded = [], {}, ""
        self.settings, self.jobs, self.plan, self.prints = dict(DEFAULTS), [], None, []
        self.load()

    # ── state ──
    def load(self):
        try:
            data = json.loads(self.path.read_text())
        except FileNotFoundError:
            return
        except (OSError, ValueError):
            print("filament.json is broken; starting again", flush=True)
            return
        self.spools = [s for s in data.get("spools", []) if isinstance(s, dict) and s.get("id")]
        self.brands = {str(k): float(v) for k, v in (data.get("brands") or {}).items() if isinstance(v, (int, float))}
        self.loaded = str(data.get("loaded") or "")
        self.settings = dict(DEFAULTS, **{k: v for k, v in (data.get("settings") or {}).items() if k in DEFAULTS})
        self.jobs = [j for j in data.get("jobs", []) if isinstance(j, dict)]
        self.plan = data.get("plan") if isinstance(data.get("plan"), dict) else None
        self.prints = [p for p in data.get("prints", []) if isinstance(p, dict)][-MAX_PRINTS:]

    def save(self):
        self.path.parent.mkdir(parents=True, exist_ok=True)
        temp = self.path.with_suffix(".tmp")
        temp.write_text(json.dumps({"spools": self.spools, "brands": self.brands, "loaded": self.loaded,
                                    "settings": self.settings, "jobs": self.jobs, "plan": self.plan, "prints": self.prints}))
        os.replace(temp, self.path)

    def changed(self):
        self.save()
        self.hub.emit("filament", **self.view())

    def spool(self, ident):
        found = next((s for s in self.spools if s["id"] == ident), None)
        if found is None:
            raise KeyError("spool")
        return found

    # ── what everybody sees ──
    def spool_view(self, s):
        net = s.get("net") or 1000
        left = max(0.0, s.get("left", 0) - (self.using(s["id"]) if self.plan else 0))
        keeps = KEEPS.get(base_of(s.get("material")), self.settings["dryDays"])
        since = s.get("dried") or s.get("opened")
        opened_days = None
        if since:
            try:
                opened_days = int((time.time() - time.mktime(time.strptime(since, "%Y-%m-%d"))) // 86400)
            except ValueError:
                opened_days = None
        buffer = self.settings["buffer"]
        return dict(s, base=base_of(s.get("material")), left=round(left, 1), percent=round(min(1.0, left / net), 3),
                    value=round(left / net * (s.get("price") or 0), 2), loaded=s["id"] == self.loaded,
                    low=0 < left < self.settings["low"], empty=left <= 0.5,
                    dry=bool(opened_days is not None and opened_days > keeps and left > 0.5),
                    fits=[j["name"] for j in self.jobs if 0 < j.get("grams", 0) <= left - buffer
                          and (not j.get("material") or base_of(j["material"]) == base_of(s.get("material")))][:20])

    def view(self):
        spools = [self.spool_view(s) for s in self.spools]
        full = [s for s in spools if not s["empty"]]
        return {"spools": spools, "loaded": self.loaded, "brands": self.brands, "settings": self.settings,
                "stock": {"grams": round(sum(s["left"] for s in full)), "value": round(sum(s["value"] for s in full), 2),
                          "count": len(full)},
                "plan": self.plan_view(), "prints": self.prints[-60:]}

    # ── spools ──
    def fields(self, data, spool):
        if "material" in data:
            spool["material"] = text(data["material"], "material", 40) or "PLA"
        if "colour" in data:
            colour = str(data["colour"] or "")
            if not COLOUR.match(colour):
                raise ValueError("colour is #rrggbb")
            spool["colour"] = colour.lower()
        for key, size in (("name", 60), ("brand", 40), ("profile", 120), ("note", 300)):
            if key in data:
                spool[key] = text(data[key], key, size)
        for key, high in (("net", 20000), ("left", 20000), ("tare", 3000), ("price", 10000)):
            if key in data:
                spool[key] = round(num(data[key], key, 0, high), 2)
        for key in ("opened", "dried"):
            if key in data:
                spool[key] = day(data[key], key)
        if spool.get("brand") and "tare" in data:
            self.brands[spool["brand"]] = spool["tare"]

    def add(self, data):
        count = int(num(data.get("count", 1), "count", 1, 50))
        if len(self.spools) + count > MAX_SPOOLS:
            raise ValueError("too many spools")
        made = []
        for _ in range(count):
            spool = {"id": "sp_" + secrets.token_hex(5), "material": "PLA", "colour": "#808080", "name": "", "brand": "",
                     "net": 1000.0, "tare": None, "price": 0.0, "profile": "", "opened": None, "dried": None, "note": "",
                     "created": now_ms(), "weighed": None, "log": []}
            self.fields(data, spool)
            if "left" not in data:
                spool["left"] = spool["net"]
            if spool["tare"] is None:
                spool["tare"] = self.brands.get(spool["brand"])
            self.spools.append(spool)
            made.append(spool["id"])
        self.changed()
        return made

    def edit(self, ident, data):
        spool = self.spool(ident)
        before = spool.get("left")
        self.fields(data, spool)
        if "left" in data and before != spool["left"]:
            self.log(spool, "edit", spool["left"] - (before or 0))
            spool["weighed"] = now_ms()
        self.changed()

    def remove(self, ident):
        self.spool(ident)
        self.spools = [s for s in self.spools if s["id"] != ident]
        if self.loaded == ident:
            self.loaded = ""
        self.changed()

    def weigh(self, ident, data):
        spool = self.spool(ident)
        if "tare" in data:
            spool["tare"] = round(num(data["tare"], "tare", 0, 3000), 1)
            if spool.get("brand"):
                self.brands[spool["brand"]] = spool["tare"]
        tare = spool.get("tare")
        if tare is None:
            tare = self.brands.get(spool.get("brand"))
        if tare is None:
            raise ValueError("the empty spool's weight is not known")
        gross = num(data.get("gross"), "gross", 0, 25000)
        left = round(max(0.0, gross - tare), 1)
        self.log(spool, "weigh", left - spool.get("left", 0))
        spool["left"], spool["weighed"] = left, now_ms()
        if spool.get("opened") is None and left < spool.get("net", 1000) - 1:
            spool["opened"] = time.strftime("%Y-%m-%d")
        self.changed()

    def log(self, spool, kind, grams, name=""):
        entry = {"at": now_ms(), "kind": kind, "grams": round(grams, 1)}
        if name:
            entry["name"] = name
        spool["log"] = (spool.get("log") or [])[-(MAX_LOG - 1):] + [entry]

    def put_in(self, ident):
        spool = self.spool(ident) if ident else None
        self.loaded = ident or ""
        if spool is not None and spool.get("opened") is None:
            spool["opened"] = time.strftime("%Y-%m-%d")

    def set_settings(self, data):
        for key in ("low", "buffer", "warn", "kwh", "dryDays"):
            if key in data:
                self.settings[key] = num(data[key], key, 0, 10000)
        if "pauseBy" in data:
            if data["pauseBy"] not in ("core", "gcode"):
                raise ValueError("pauseBy is core or gcode")
            self.settings["pauseBy"] = data["pauseBy"]
        if "plug" in data:
            self.settings["plug"] = text(data["plug"], "plug", 80)
        self.changed()

    def set_jobs(self, jobs):
        if not isinstance(jobs, list) or len(jobs) > MAX_JOBS:
            raise ValueError("jobs: a list")
        self.jobs = [{"name": text(j.get("name"), "name", 120), "grams": round(num(j.get("grams", 0), "grams"), 1),
                      "material": text(j.get("material"), "material", 40)} for j in jobs if isinstance(j, dict)]
        self.changed()

    # ── forecast ──
    def best_next(self, spool, taken, need):
        """The stock's spool to go on with: same material, nearest colour, the
        smallest that is enough (rests first), else the fullest."""
        same = [s for s in self.spools if s["id"] not in taken and s.get("left", 0) > self.settings["buffer"]
                and base_of(s.get("material")) == base_of(spool.get("material"))
                and distance(s.get("colour", "#808080"), spool.get("colour", "#808080")) < 60]
        if not same:
            return None
        enough = sorted((s for s in same if s["left"] - self.settings["buffer"] >= need), key=lambda s: s["left"])
        return (enough or sorted(same, key=lambda s: -s["left"]))[0]

    def forecast(self, data):
        grams, secs = curve_of(data)
        total = len(grams)
        buffer = num(data.get("buffer", self.settings["buffer"]), "buffer", 0, 500)
        asked = data.get("segments") or [{"spool": self.loaded, "from": 1}]
        if not isinstance(asked, list):
            raise ValueError("segments: a list")
        changes = sorted(({"spool": str(s.get("spool") or ""), "from": int(num(s.get("from", 1), "from", 1, total)),
                           "then": [str(t) for t in (s.get("then") or []) if t]}
                          for s in asked if isinstance(s, dict)), key=lambda s: s["from"])
        if not changes or changes[0]["from"] != 1:
            raise ValueError("a spool from layer 1")
        left = {s["id"]: s.get("left", 0) for s in self.spools}
        at = lambda layer: grams[layer - 1] if layer >= 1 else 0.0     # noqa: E731 – grams up to the end of a layer
        out, swaps, short = [], [], 0.0
        for index, change in enumerate(changes):
            end = changes[index + 1]["from"] - 1 if index + 1 < len(changes) else total
            start, ident, queue, taken = change["from"], change["spool"], list(change["then"]), set()
            kind = "start" if index == 0 else "change"
            while start <= end:
                spool = next((s for s in self.spools if s["id"] == ident), None)
                if spool is None:
                    short += at(end) - at(start - 1)
                    out.append({"spool": ident, "from": start, "to": end, "grams": round(at(end) - at(start - 1), 1),
                                "kind": kind, "missing": True})
                    break
                taken.add(ident)
                room = max(0.0, left.get(ident, 0) - buffer)
                stop = start - 1
                while stop < end and at(stop + 1) - at(start - 1) <= room:
                    stop += 1
                if stop >= end:
                    used = at(end) - at(start - 1)
                    left[ident] = left.get(ident, 0) - used
                    out.append({"spool": ident, "from": start, "to": end, "grams": round(used, 1), "kind": kind})
                    break
                used = at(stop) - at(start - 1)
                left[ident] = left.get(ident, 0) - used
                if stop >= start:
                    out.append({"spool": ident, "from": start, "to": stop, "grams": round(used, 1), "kind": kind})
                need = at(end) - at(stop)
                nxt = None
                while queue and nxt is None:
                    nxt = next((s for s in self.spools if s["id"] == queue.pop(0) and s["id"] not in taken), None)
                if nxt is None:
                    nxt = self.best_next(spool, taken | {o["spool"] for o in out}, need)
                if nxt is None:
                    short += need
                    out.append({"spool": "", "from": stop + 1, "to": end, "grams": round(need, 1), "kind": "swap", "missing": True})
                    swaps.append({"layer": stop + 1, "seconds": secs[stop - 1] if stop >= 1 else 0, "spool": ""})
                    break
                swaps.append({"layer": stop + 1, "seconds": secs[stop - 1] if stop >= 1 else 0, "spool": nxt["id"]})
                start, ident, kind = stop + 1, nxt["id"], "swap"
        for index, change in enumerate(changes[1:]):
            swaps.append({"layer": change["from"], "seconds": secs[change["from"] - 2], "spool": change["spool"], "change": True})
        swaps.sort(key=lambda s: s["layer"])
        price = {s["id"]: (s.get("price") or 0) / (s.get("net") or 1000) for s in self.spools}
        cost = sum(o["grams"] * price.get(o["spool"], 0) for o in out)
        return {"segments": out, "swaps": swaps, "short": round(short, 1), "grams": round(grams[-1], 1),
                "seconds": secs[-1], "layers": total, "cost": round(cost, 2)}

    # ── the print being followed ──
    def start_plan(self, data):
        grams, secs = curve_of(data)
        result = self.forecast(data)
        segments = [{"spool": o["spool"], "from": o["from"], "to": o["to"]} for o in result["segments"]]
        self.plan = {"file": text(data.get("file"), "file", 300), "name": text(data.get("name"), "name", 120),
                     "layers": [round(g, 2) for g in grams], "seconds": [round(s) for s in secs], "segments": segments,
                     "swaps": result["swaps"], "started": now_ms(), "layer": 0, "warned": [], "paused": [],
                     "waiting": None, "energy": self.energy(), "pauseBy": self.settings["pauseBy"]}
        if segments and segments[0]["spool"]:
            self.put_in(segments[0]["spool"])
        self.changed()
        return self.plan_view()

    def using(self, ident):
        """Grams the running print took of a spool so far."""
        plan = self.plan
        if not plan:
            return 0.0
        layer = plan.get("layer", 0)
        grams = plan["layers"]
        at = lambda n: grams[min(n, len(grams)) - 1] if n >= 1 else 0.0     # noqa: E731
        return sum(max(0.0, at(min(layer, s["to"])) - at(s["from"] - 1))
                   for s in plan["segments"] if s["spool"] == ident and layer >= s["from"])

    def plan_view(self):
        plan = self.plan
        if not plan:
            return None
        scale = self.scale()
        layer = plan.get("layer", 0)
        secs = plan["seconds"]
        swaps = []
        for swap in plan["swaps"]:
            ahead = None
            if layer < swap["layer"] and secs and secs[-1]:
                done = secs[layer - 1] if layer >= 1 else 0
                ahead = round(max(0, (swap["seconds"] - done) * scale))
            waiting = (plan.get("waiting") or {}).get("layer") == swap["layer"]
            swaps.append(dict(swap, secondsAhead=ahead, at=now_ms() + ahead * 1000 if ahead is not None else None,
                              done=layer >= swap["layer"] and not waiting))
        return {"file": plan["file"], "name": plan["name"], "layer": layer, "layers": len(plan["layers"]),
                "grams": plan["layers"][-1], "segments": plan["segments"], "swaps": swaps, "waiting": plan.get("waiting"),
                "started": plan["started"], "pauseBy": plan.get("pauseBy", "core")}

    def scale(self):
        """Real time per planned second, from what the printer says is left."""
        plan, project = self.plan, self.printer.project or {}
        secs, layer = plan["seconds"], plan.get("layer", 0)
        left_plan = secs[-1] - (secs[layer - 1] if layer >= 1 else 0)
        left_real = float(project.get("remain_time") or 0) * 60
        if left_plan > 60 and left_real > 0:
            return max(.3, min(3.0, left_real / left_plan))
        return 1.0

    def matches(self, project):
        plan = self.plan
        if not plan or not project:
            return False
        name = os.path.basename(str(project.get("filename") or ""))
        return not plan["file"] or not name or os.path.basename(plan["file"]) == name

    def spool_name(self, ident):
        s = next((s for s in self.spools if s["id"] == ident), None)
        return (s.get("name") or s.get("material") or "Spool") if s else "a spool"

    async def progress(self, project):
        """The printer's layer moved: warn, pause for a swap."""
        if not self.matches(project):
            return
        plan = self.plan
        layer = int(float(project.get("curr_layer") or 0))
        plan["layer"] = max(plan.get("layer", 0), layer)
        view = self.plan_view()
        for swap in view["swaps"]:
            key = swap["layer"]
            ahead = swap["secondsAhead"]
            if ahead is not None and ahead <= self.settings["warn"] * 60 and key not in plan["warned"] and layer < key:
                plan["warned"].append(key)
                minutes = max(1, round(ahead / 60))
                what = "Colour change" if swap.get("change") else "Spool swap"
                self.home.notices.add("spool_swap_soon", f"{what} in {minutes} min",
                                      f"{plan['name']} · layer {key} · {self.spool_name(swap['spool'])}")
            if layer >= key and key not in plan["paused"] and plan.get("pauseBy", "core") == "core":
                plan["paused"].append(key)
                plan["waiting"] = {"layer": key, "spool": swap["spool"], "since": now_ms()}
                try:
                    await self.printer.act("pause", {})
                except Exception as error:  # noqa: BLE001 – the notice still goes out
                    print("filament pause:", repr(error), flush=True)
                self.notice_waiting(swap)
            elif layer >= key and key not in plan["paused"]:
                plan["paused"].append(key)
        self.changed()

    def paused(self, project):
        """The printer paused by itself (a pause in the G-code) at a swap."""
        plan = self.plan
        if not self.matches(project) or plan.get("waiting") or plan.get("pauseBy") != "gcode":
            return
        layer = int(float(project.get("curr_layer") or 0))
        swap = next((s for s in plan["swaps"] if abs(s["layer"] - layer) <= 1 and s["layer"] not in plan.get("swapped", [])), None)
        if swap is None:
            return
        plan["waiting"] = {"layer": swap["layer"], "spool": swap["spool"], "since": now_ms()}
        self.notice_waiting(swap)
        self.changed()

    def notice_waiting(self, swap):
        plan = self.plan
        grams = plan["layers"]
        rest = grams[-1] - (grams[swap["layer"] - 2] if swap["layer"] >= 2 else 0)
        self.home.notices.add("spool_swap", f"Printer paused · load {self.spool_name(swap['spool'])}",
                              f"{plan['name']} · layer {swap['layer']} · {round(rest)} g to go")

    async def load_spool(self, ident, resume=False):
        self.spool(ident)
        self.put_in(ident)
        plan = self.plan
        if plan and plan.get("waiting"):
            layer = plan["waiting"]["layer"]
            for seg in plan["segments"]:
                if seg["from"] == layer:
                    seg["spool"] = ident
            for swap in plan["swaps"]:
                if swap["layer"] == layer:
                    swap["spool"] = ident
            plan.setdefault("swapped", []).append(layer)
            plan["waiting"] = None
        self.changed()
        if resume:
            await self.printer.act("resume", {})

    async def swap_now(self, ident=""):
        """Pause now and go on with another spool from the next layer."""
        plan = self.plan
        if not plan:
            raise ValueError("no plan")
        layer = max(1, plan.get("layer", 0))
        nxt = layer + 1
        if nxt > len(plan["layers"]):
            raise ValueError("last layer")
        current = next((s for s in plan["segments"] if s["from"] <= layer <= s["to"]), None)
        ident = ident or next((s["spool"] for s in plan["swaps"] if s["layer"] > layer), "") or (current or {}).get("spool", "")
        segments = []
        for seg in plan["segments"]:
            if seg["to"] < nxt:
                segments.append(seg)
            elif seg["from"] < nxt:
                segments.append(dict(seg, to=layer))
        rest = [s for s in plan["segments"] if s["from"] > nxt]
        segments.append({"spool": ident, "from": nxt, "to": rest[0]["from"] - 1 if rest else len(plan["layers"])})
        plan["segments"] = segments + rest
        plan["swaps"] = [s for s in plan["swaps"] if s["layer"] <= layer or s.get("change")] + \
                        [{"layer": nxt, "seconds": plan["seconds"][layer - 1], "spool": ident}]
        plan["swaps"].sort(key=lambda s: s["layer"])
        plan["paused"].append(nxt)
        plan["warned"].append(nxt)          # paused right now: no "swap in 1 min" after it
        plan["waiting"] = {"layer": nxt, "spool": ident, "since": now_ms()}
        await self.printer.act("pause", {})
        self.notice_waiting(plan["swaps"][-1] if plan["swaps"][-1]["layer"] == nxt else {"layer": nxt, "spool": ident})
        self.changed()

    def energy(self):
        plug = self.settings.get("plug")
        if not plug:
            return None
        reading = (self.home.live.get(plug) or {}).get("reading") or {}
        total = reading.get("total")
        return float(total) if total else None

    def ended(self, project, result):
        """Takes off what was printed and logs the print."""
        plan = self.plan
        if not plan or not self.matches(project):
            self.plan = None if plan and not self.matches(project) else plan
            return
        grams = plan["layers"]
        reached = len(grams) if result == "finished" else max(plan.get("layer", 0), int(float(project.get("curr_layer") or 0)))
        at = lambda n: grams[min(n, len(grams)) - 1] if n >= 1 else 0.0     # noqa: E731
        used, cost = {}, 0.0
        for seg in plan["segments"]:
            if reached < seg["from"] or not seg["spool"]:
                continue
            took = at(min(reached, seg["to"])) - at(seg["from"] - 1)
            used[seg["spool"]] = used.get(seg["spool"], 0) + took
        low_before = {s["id"] for s in self.spools if s.get("left", 0) < self.settings["low"]}
        for ident, took in used.items():
            spool = next((s for s in self.spools if s["id"] == ident), None)
            if spool is None:
                continue
            spool["left"] = round(max(0.0, spool.get("left", 0) - took), 1)
            cost += took * (spool.get("price") or 0) / (spool.get("net") or 1000)
            self.log(spool, "print", -took, plan["name"] + ("" if result == "finished" else f" · {result}"))
        kwh = None
        start, end = plan.get("energy"), self.energy()
        if start is not None and end is not None and end >= start:
            kwh = round(end - start, 3)
        self.prints = (self.prints + [{
            "name": plan["name"], "ended": now_ms(), "started": plan["started"], "result": result,
            "grams": round(sum(used.values()), 1),
            "spools": [{"spool": k, "grams": round(v, 1), "colour": (next((s for s in self.spools if s["id"] == k), {}) or {}).get("colour")}
                       for k, v in used.items()],
            "cost": round(cost, 2), "kwh": kwh, "power": round(kwh * self.settings["kwh"], 2) if kwh is not None else None,
        }])[-MAX_PRINTS:]
        self.plan = None
        for spool in self.spools:
            if spool["id"] in used and spool["id"] not in low_before and 0 < spool["left"] < self.settings["low"]:
                label = " ".join(x for x in (spool.get("name"), spool.get("material")) if x)
                self.home.notices.add("filament_low", f"{label or 'Filament'} · {round(spool['left'])} g left", spool.get("brand") or "")
                self.hub.emit("filament_low", spool=self.spool_view(spool))
        self.changed()


# ── routes ──
def filament(request):
    return request.app["smarthome"].printer.filament


def answer(fn):
    async def handler(request):
        try:
            return await fn(request)
        except KeyError as error:
            raise Refused(404, f"no such {error.args[0] if error.args else 'thing'}", "missing") from error
        except ValueError as error:
            raise Refused(400, str(error), "bad") from error
        except ConnectionError as error:
            raise Refused(409, str(error) or "printer offline", "offline") from error
    return handler


@answer
async def get_all(request):
    need(request, "read")
    return filament(request).view()


@answer
async def add_spool(request):
    need(request, "home")
    made = filament(request).add(await body(request))
    return dict(filament(request).view(), made=made)


@answer
async def edit_spool(request):
    need(request, "home")
    data = await body(request)
    fil = filament(request)
    fil.edit(request.match_info["id"], data)
    return fil.view()


@answer
async def delete_spool(request):
    need(request, "home")
    filament(request).remove(request.match_info["id"])
    return filament(request).view()


@answer
async def weigh(request):
    need(request, "home")
    filament(request).weigh(request.match_info["id"], await body(request))
    return filament(request).view()


@answer
async def load(request):
    need(request, "home")
    data = await body(request)
    fil = filament(request)
    ident = str(data.get("id") or "")
    if ident:
        await fil.load_spool(ident, bool(data.get("resume")))
    else:
        fil.put_in("")
        fil.changed()
    return fil.view()


@answer
async def settings(request):
    need(request, "home")
    filament(request).set_settings(await body(request))
    return filament(request).view()


@answer
async def jobs(request):
    need(request, "home")
    data = await body(request)
    filament(request).set_jobs(data.get("jobs"))
    return {"ok": True}


@answer
async def forecast(request):
    need(request, "read")
    return filament(request).forecast(await body(request))


@answer
async def plan(request):
    need(request, "home")
    return filament(request).start_plan(await body(request))


@answer
async def drop_plan(request):
    need(request, "home")
    fil = filament(request)
    fil.plan = None
    fil.changed()
    return fil.view()


@answer
async def swap(request):
    need(request, "home")
    data = await body(request)
    await filament(request).swap_now(str(data.get("spool") or ""))
    return filament(request).view()


def routes(app):
    base = "/api/smarthome/filament"
    app.router.add_get(base, get_all)
    app.router.add_post(base + "/spools", add_spool)
    app.router.add_patch(base + "/spools/{id}", edit_spool)
    app.router.add_delete(base + "/spools/{id}", delete_spool)
    app.router.add_post(base + "/spools/{id}/weigh", weigh)
    app.router.add_post(base + "/load", load)
    app.router.add_patch(base + "/settings", settings)
    app.router.add_put(base + "/jobs", jobs)
    app.router.add_post(base + "/forecast", forecast)
    app.router.add_post(base + "/plan", plan)
    app.router.add_delete(base + "/plan", drop_plan)
    app.router.add_post(base + "/swap", swap)

