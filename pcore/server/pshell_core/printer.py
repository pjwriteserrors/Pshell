"""The 3D printer (Anycubic Kobra S1 in LAN mode), kept by core.

Core holds one MQTT session with the printer all the time, so its state is
there for everyone (phone, portal, every PC) whether a PC runs or not. The PC
that slices and sends jobs (scripts/printer/printer.py) keeps a session of its
own; the printer's broker takes both, with the same credentials.

- The printer is found by itself: `:18910/info` on the Pi's /24 answers with
  `deviceType: fdm`, `ctrlType: lan`; found again when DHCP moves it.
  `PUT /api/smarthome/printer {address}` (admin) sets it by hand ("" finds it).
- The handshake (signed `POST /ctrl`, AES-CBC) and MQTT 3.1.1 over TLS on
  `:9883` are spoken here by hand, as scripts/printer/kobra.py does; the image
  has aiohttp only, so AES is the small one below.
- `GET /api/smarthome/printer` (read) → the state (also in `GET /api/smarthome`
  as `printer`); event `printer` with the same. Shaped like the PC's phone
  topic `printer` (core/phone/PrinterTopic.qml) without jobs and camera.
- `POST /api/smarthome/printer/<action>` (home): pause, resume, stop,
  light {on}, speed {mode}, dry {preset | on: false}, refresh.
- A print that ends leaves a notice (`print_done`, `print_failed`).

State: `<state>/printer.json` {address}.
"""
import asyncio
import base64
import hashlib
import ipaddress
import json
import os
import re
import secrets
import ssl
import string
import struct
import time
import uuid
from pathlib import Path

import aiohttp
from aiohttp import web

from . import filament as filament_mod
from .auth import Refused, need
from .services import body

PREFIX = "anycubic/anycubicCloud/v1"
INFO_PORT = 18910
MQTT_PORT = 9883
ACTIVE = {"preheating", "auto_leveling", "vibrating", "flow_calibrating", "printing", "pausing", "paused",
          "resuming", "resumed", "stopping", "updated", "downloading", "checking"}
ENDINGS = {"finished": "finished", "stoped": "stopped", "stopped": "stopped", "canceled": "stopped", "failed": "failed"}
WORDS = {"preheating": "Heating up", "auto_leveling": "Levelling the bed", "vibrating": "Measuring vibration",
         "flow_calibrating": "Calibrating flow", "printing": "Printing", "pausing": "Pausing", "paused": "Paused",
         "resuming": "Resuming", "resumed": "Printing", "stopping": "Stopping", "updated": "Printing"}
DRY_PRESETS = [{"label": "PLA", "temp": 45, "minutes": 240}, {"label": "PETG", "temp": 55, "minutes": 360},
               {"label": "TPU", "temp": 50, "minutes": 360}, {"label": "ABS", "temp": 60, "minutes": 360}]
SPEEDS = (1, 2, 3)
CAMERA_GRACE = 10          # s the camera stays on after the last viewer (a page hands over to full screen)
CAMERA_TRIES = 10
FIND_EVERY = 600           # s between searches while no printer is known or it is gone
LOST_AFTER = 5             # failed connects in a row before the printer is searched again


# ── AES-128/256 (only what the handshake needs; encrypt is for the tests) ──
def _sbox():
    box, inv = [0] * 256, [0] * 256
    p = q = 1
    while True:
        p = p ^ ((p << 1) & 0xFF) ^ (0x1B if p & 0x80 else 0)
        q ^= q << 1
        q ^= q << 2
        q ^= q << 4
        q &= 0xFF
        if q & 0x80:
            q ^= 0x09
        x = q ^ (q << 1 | q >> 7) ^ (q << 2 | q >> 6) ^ (q << 3 | q >> 5) ^ (q << 4 | q >> 4)
        x = (x ^ 0x63) & 0xFF
        box[p], inv[x] = x, p
        if p == 1:
            break
    box[0], inv[0x63] = 0x63, 0
    return box, inv


SBOX, INV = _sbox()


def _xt(a):
    return ((a << 1) ^ 0x1B) & 0xFF if a & 0x80 else a << 1


def _mul(a, b):
    out = 0
    while b:
        if b & 1:
            out ^= a
        a, b = _xt(a), b >> 1
    return out


def _keys(key):
    n = len(key) // 4
    rounds = n + 6
    words = [list(key[4 * i:4 * i + 4]) for i in range(n)]
    rcon = 1
    for i in range(n, 4 * (rounds + 1)):
        t = list(words[i - 1])
        if i % n == 0:
            t = [SBOX[b] for b in t[1:] + t[:1]]
            t[0] ^= rcon
            rcon = _xt(rcon)
        elif n > 6 and i % n == 4:
            t = [SBOX[b] for b in t]
        words.append([a ^ b for a, b in zip(words[i - n], t)])
    return [sum(words[4 * r:4 * r + 4], []) for r in range(rounds + 1)]


def _block(state, keys, decrypt):
    s = [a ^ b for a, b in zip(state, keys[-1 if decrypt else 0])]
    rounds = len(keys) - 1
    for r in range(1, rounds + 1):
        if decrypt:
            s = [s[(i - 4 * (i % 4)) % 16] for i in range(16)]          # inverse shift rows
            s = [INV[b] for b in s]
            s = [a ^ b for a, b in zip(s, keys[rounds - r])]
            if r != rounds:
                s = sum(([_mul(c[0], 14) ^ _mul(c[1], 11) ^ _mul(c[2], 13) ^ _mul(c[3], 9),
                          _mul(c[0], 9) ^ _mul(c[1], 14) ^ _mul(c[2], 11) ^ _mul(c[3], 13),
                          _mul(c[0], 13) ^ _mul(c[1], 9) ^ _mul(c[2], 14) ^ _mul(c[3], 11),
                          _mul(c[0], 11) ^ _mul(c[1], 13) ^ _mul(c[2], 9) ^ _mul(c[3], 14)]
                         for c in (s[j:j + 4] for j in range(0, 16, 4))), [])
        else:
            s = [SBOX[b] for b in s]
            s = [s[(i + 4 * (i % 4)) % 16] for i in range(16)]          # shift rows
            if r != rounds:
                s = sum(([_xt(c[0]) ^ _xt(c[1]) ^ c[1] ^ c[2] ^ c[3],
                          c[0] ^ _xt(c[1]) ^ _xt(c[2]) ^ c[2] ^ c[3],
                          c[0] ^ c[1] ^ _xt(c[2]) ^ _xt(c[3]) ^ c[3],
                          _xt(c[0]) ^ c[0] ^ c[1] ^ c[2] ^ _xt(c[3])]
                         for c in (s[j:j + 4] for j in range(0, 16, 4))), [])
            s = [a ^ b for a, b in zip(s, keys[r])]
    return s


def cbc_decrypt(key, iv, data):
    """AES-CBC with PKCS#7 padding."""
    if len(data) % 16 or not data:
        raise ValueError("not whole blocks")
    keys, prev, out = _keys(key), list(iv), bytearray()
    for i in range(0, len(data), 16):
        block = list(data[i:i + 16])
        out += bytes(a ^ b for a, b in zip(_block(block, keys, True), prev))
        prev = block
    pad = out[-1]
    if not 1 <= pad <= 16 or out[-pad:] != bytes([pad]) * pad:
        raise ValueError("bad padding")
    return bytes(out[:-pad])


def cbc_encrypt(key, iv, data):
    pad = 16 - len(data) % 16
    data = data + bytes([pad]) * pad
    keys, prev, out = _keys(key), list(iv), bytearray()
    for i in range(0, len(data), 16):
        prev = _block([a ^ b for a, b in zip(data[i:i + 16], prev)], keys, False)
        out += bytes(prev)
    return bytes(out)


# ── MQTT by hand ──
def _varint(n):
    out = bytearray()
    while True:
        byte, n = n % 128, n // 128
        out.append(byte | (0x80 if n else 0))
        if not n:
            return bytes(out)


def _string(text):
    data = text.encode()
    return struct.pack("!H", len(data)) + data


def name_of(file):
    """"Hanger+(Tape)_PLA_0.2_43m37s.gcode" → "Hanger (Tape)" (as Printer.qml's nameOf)."""
    name = re.sub(r"\.(gcode\.3mf|gcode|stl|3mf|obj|step|stp)$", "", str(file or ""), flags=re.I)
    name = re.sub(r"_p\d+$", "", name)
    name = re.sub(r"_(PLA|PETG|ABS|ASA|TPU|PA|PC)[^_]*_[\d.]+_(\d+[dhms])+$", "", name, flags=re.I)
    return re.sub(r"\s+", " ", re.sub(r"[+_]", " ", name)).strip()


def number(value, default=0.0):
    try:
        return float(value)
    except (TypeError, ValueError):
        return default


class Printer:
    def __init__(self, home):
        self.home = home
        self.hub = home.hub
        self.path = Path(home.path).parent / "printer.json"
        self.address = ""
        self.info_port, self.mqtt_port, self.tls = INFO_PORT, MQTT_PORT, True      # tests use a fake
        self.session = None
        self.creds = None
        self.writer = None
        self.online = False
        self.error = ""
        self.name = "Printer"
        self.firmware = ""
        self.state = ""
        self.temps = {}
        self.project = None
        self.last = None
        self.speed = 2
        self.fan = 0
        self.light = False
        self.camera_url = ""
        self.boxes = {}
        self.busy = False
        self.seen_last = False
        self.wake = asyncio.Event()
        self.dirty = None
        self.viewers = 0           # camera streams open now
        self.camera_off = None     # the stopCapture waiting after the last viewer
        self.load()
        self.filament = filament_mod.Filament(self)

    # ── settings ──
    def load(self):
        try:
            self.address = str(json.loads(self.path.read_text()).get("address") or "")
        except (OSError, ValueError, AttributeError):
            self.address = ""

    def save(self):
        self.path.parent.mkdir(parents=True, exist_ok=True)
        temp = self.path.with_suffix(".tmp")
        temp.write_text(json.dumps({"address": self.address}))
        os.replace(temp, self.path)

    def set_address(self, address):
        address = str(address or "").strip()
        if address:
            ip = ipaddress.ip_address(address)
            if ip.version != 4 or not ip.is_private:
                raise ValueError("address is one of the home network")
        self.address = address
        self.save()
        self.drop("address changed")
        self.wake.set()
        self.changed()

    # ── what everybody sees ──
    @property
    def printing(self):
        return self.project is not None and str(self.project.get("state")) not in ENDINGS

    def slots(self):
        out = []
        for ident, box in sorted(self.boxes.items()):
            for index, slot in sorted(box["slots"].items()):
                out.append({"slot": ident * 4 + index, "index": index, "type": slot.get("type", ""),
                            "color": (slot.get("color") or [0, 0, 0])[:3], "percent": slot.get("consumables_percent", 0),
                            "sku": slot.get("sku", "")})
        return out

    def view(self):
        project = self.project or {}
        printing = self.printing
        paused = printing and (number(project.get("pause")) == 1 or project.get("state") == "paused")
        ace = self.boxes.get(min(self.boxes)) if self.boxes else None
        drying = (ace or {}).get("drying_status") or {}
        if not self.address:
            status = "Not set up"
        elif not self.online:
            status = "Offline"
        elif printing:
            status = WORDS.get(str(project.get("state")), "Printing")
        else:
            status = "Busy" if self.state == "busy" else "Ready"
        return {
            "configured": bool(self.address), "address": self.address, "online": self.online, "error": self.error,
            "name": self.name, "firmware": self.firmware, "status": status, "printing": printing, "paused": paused,
            "progress": number(project.get("progress")) / 100 if printing else 0,
            "layer": int(number(project.get("curr_layer"))) if printing else 0,
            "layers": int(number(project.get("total_layers"))) if printing else 0,
            "secondsLeft": number(project.get("remain_time")) * 60 if printing else 0,
            "printingTitle": name_of(project.get("filename")) if printing else "",
            "printingFile": str(project.get("filename") or "") if printing else "",
            "nozzle": number(self.temps.get("curr_nozzle_temp")), "nozzleTarget": number(self.temps.get("target_nozzle_temp")),
            "bed": number(self.temps.get("curr_hotbed_temp")), "bedTarget": number(self.temps.get("target_hotbed_temp")),
            "speed": self.speed, "fan": self.fan, "light": self.light, "cameraUrl": self.camera_url, "camera": self.viewers > 0,
            "ace": {"loaded": int(number(ace.get("loaded_slot"), -1)), "humidity": number(ace.get("humidity")),
                    "temp": number(ace.get("temp")), "drying": number(drying.get("status")) == 1,
                    "dryTarget": number(drying.get("target_temp")), "dryLeft": number(drying.get("remain_time")),
                    "dryDuration": number(drying.get("duration"))} if ace else None,
            "slots": self.slots(), "dryPresets": DRY_PRESETS,
        }

    def changed(self):
        """Event `printer`, at most one a second (temperatures come often)."""
        if self.dirty is not None:
            return
        try:
            loop = asyncio.get_running_loop()
        except RuntimeError:
            return

        def fire():
            self.dirty = None
            self.hub.emit("printer", **self.view())
        self.dirty = loop.call_later(1.0, fire)

    # ── finding and the handshake ──
    def client(self):
        if self.session is None or self.session.closed:
            self.session = aiohttp.ClientSession(connector=aiohttp.TCPConnector(limit=64, force_close=True))
        return self.session

    async def probe(self, host, timeout=2.0):
        try:
            async with self.client().get(f"http://{host}:{self.info_port}/info", timeout=aiohttp.ClientTimeout(total=timeout)) as reply:
                info = await reply.json(content_type=None)
        except (aiohttp.ClientError, asyncio.TimeoutError, OSError, ValueError):
            return None
        return info if isinstance(info, dict) and info.get("deviceType") == "fdm" and info.get("token") else None

    async def find(self):
        """The printer's address on the Pi's /24, or "" (never in the tests)."""
        from .smarthome import own_subnet
        if os.environ.get("PCORE_PRINTER_FIND") == "0":
            return ""
        try:
            network, own = own_subnet()
        except OSError:
            return ""
        gate = asyncio.Semaphore(48)

        async def one(host):
            async with gate:
                return host, await self.probe(host)
        for host, info in await asyncio.gather(*(one(str(a)) for a in network.hosts() if str(a) != own)):
            if info:
                return host
        return ""

    async def handshake(self):
        info = await self.probe(self.address, timeout=6)
        if not info:
            raise ConnectionError("no answer")
        if info.get("ctrlType") != "lan":
            raise ConnectionError("LAN mode is off")
        token = str(info["token"])
        ts = str(int(time.time() * 1000))
        nonce = "".join(secrets.choice(string.ascii_letters + string.digits) for _ in range(6))
        did = "".join(secrets.choice(string.ascii_uppercase + string.digits) for _ in range(32))
        sign = hashlib.md5((hashlib.md5(token[:16].encode()).hexdigest() + ts + nonce).encode()).hexdigest()
        url = info.get("ctrlInfoUrl") or f"http://{self.address}:{self.info_port}/ctrl"
        try:
            async with self.client().post(url, params={"ts": ts, "nonce": nonce, "sign": sign, "did": did}, data=b"",
                                          timeout=aiohttp.ClientTimeout(total=6)) as reply:
                answer = await reply.json(content_type=None)
        except (aiohttp.ClientError, asyncio.TimeoutError, OSError, ValueError) as error:
            raise ConnectionError(f"ctrl: {error!r}") from error
        if answer.get("code") != 200:
            raise ConnectionError(f"ctrl: {answer.get('message')}")
        local = answer["data"]["token"].encode()[:16].ljust(16, b"\0")
        creds = json.loads(cbc_decrypt(token[16:32].encode(), local, base64.b64decode(answer["data"]["info"])))
        return {"model": str(info.get("modelId", "")), "device": creds["deviceId"], "username": creds["username"],
                "password": creds["password"], "name": info.get("deviceName") or info.get("modelName") or "Printer",
                "camera": info.get("rtspUrl", "")}

    # ── the session ──
    async def send(self, header, payload):
        if self.writer is None:
            raise ConnectionError("printer offline")
        self.writer.write(bytes([header]) + _varint(len(payload)) + payload)
        await self.writer.drain()

    async def publish(self, kind, action, data=None, slicer=False):
        creds = self.creds or {}
        side = "slicer" if slicer else "web"
        topic = f"{PREFIX}/{side}/printer/{creds.get('model')}/{creds.get('device')}/{kind}"
        message = {"type": kind, "action": action, "timestamp": int(time.time() * 1000), "msgid": str(uuid.uuid4()), "data": data}
        await self.send(0x30, _string(topic) + json.dumps(message).encode())

    async def packet(self, reader):
        header = (await reader.readexactly(1))[0]
        length, shift = 0, 0
        while True:
            byte = (await reader.readexactly(1))[0]
            length += (byte & 0x7F) << shift
            shift += 7
            if not byte & 0x80:
                break
        return header, await reader.readexactly(length)

    async def session_once(self):
        self.creds = await self.handshake()
        context = None
        if self.tls:
            context = ssl.create_default_context()
            context.check_hostname = False
            context.verify_mode = ssl.CERT_NONE
        reader, self.writer = await asyncio.wait_for(asyncio.open_connection(self.address, self.mqtt_port, ssl=context), 8)
        try:
            connect = _string("MQTT") + bytes([4, 0xC2]) + struct.pack("!H", 60)
            connect += _string("pcore-" + secrets.token_hex(6)) + _string(self.creds["username"]) + _string(self.creds["password"])
            await self.send(0x10, connect)
            header, payload = await asyncio.wait_for(self.packet(reader), 8)
            if header & 0xF0 != 0x20 or len(payload) < 2 or payload[1] != 0:
                raise ConnectionError(f"mqtt refused ({payload[1] if len(payload) > 1 else '?'})")
            topic = f"{PREFIX}/printer/public/{self.creds['model']}/{self.creds['device']}/#"
            await self.send(0x82, struct.pack("!H", 1) + _string(topic) + b"\0")
            self.online, self.error, self.name, self.camera_url = True, "", self.creds["name"], self.creds["camera"]
            self.seen_last = False
            self.changed()
            await self.refresh()
            poller = asyncio.ensure_future(self.poll())
            try:
                while True:
                    header, data = await asyncio.wait_for(self.packet(reader), 90)
                    if header & 0xF0 != 0x30:
                        continue
                    qos = (header >> 1) & 3
                    size = struct.unpack("!H", data[:2])[0]
                    topic = data[2:2 + size].decode(errors="replace")
                    rest = data[2 + size:]
                    if qos:
                        await self.send(0x40, rest[:2])
                        rest = rest[2:]
                    parts = topic.split("/")
                    try:
                        message = json.loads(rest)
                    except ValueError:
                        continue
                    if isinstance(message, dict):
                        self.report(parts[-2] if parts[-1] == "report" else parts[-1], message)
            finally:
                poller.cancel()
        finally:
            self.drop()

    def drop(self, error=None):
        writer, self.writer = self.writer, None
        if writer is not None:
            try:
                writer.write(b"\xe0\x00")
                writer.close()
            except (OSError, RuntimeError):
                pass
        if self.online:
            self.online = False
            self.changed()
        if error:
            self.error = error

    async def poll(self):
        ticks = 0
        while True:
            await asyncio.sleep(5 if self.busy or self.printing else 15)
            ticks += 1
            await self.publish("info", "query")
            if ticks % 4 == 0:
                await self.publish("multiColorBox", "getInfo")
                await self.publish("light", "query")
            if ticks % 2 == 0:
                await self.send(0xC0, b"")

    async def refresh(self):
        if self.writer is None:
            self.wake.set()
            return
        for kind, action in (("info", "query"), ("multiColorBox", "getInfo"), ("light", "query")):
            await self.publish(kind, action)

    async def run(self):
        delay, misses, searched = 3, 0, 0.0
        while True:
            try:
                if not self.address or (misses >= LOST_AFTER and time.time() - searched > FIND_EVERY):
                    searched = time.time()
                    found = await self.find()
                    if found and found != self.address:
                        self.address = found
                        self.save()
                        self.changed()
                    if found:
                        misses = 0
                if self.address:
                    await self.session_once()
                    delay, misses = 3, 0
                    continue
            except asyncio.CancelledError:
                raise
            except (ConnectionError, OSError, asyncio.TimeoutError, asyncio.IncompleteReadError, KeyError, ValueError) as error:
                misses += 1
                self.error = str(error) or type(error).__name__
                self.changed()
            except Exception as error:  # noqa: BLE001 – the loop must go on
                misses += 1
                print("printer:", repr(error), flush=True)
            self.wake.clear()
            try:
                await asyncio.wait_for(self.wake.wait(), delay if self.address else FIND_EVERY)
            except asyncio.TimeoutError:
                pass
            delay = min(60, delay * 2)

    # ── reports ──
    def ended(self, project):
        result = ENDINGS.get(str(project.get("state")), "finished" if number(project.get("progress")) >= 100 else "stopped")
        name = name_of(project.get("filename")) or "Print"
        if result == "finished":
            self.home.notices.add("print_done", "Print finished", name)
        else:
            self.home.notices.add("print_failed", "Print failed" if result == "failed" else "Print stopped",
                                  f"{name} · at {int(number(project.get('progress')))} %")
        self.hub.emit("printer_ended", result=result, name=name)
        try:
            self.filament.ended(project, result)
        except Exception as error:  # noqa: BLE001 – the print ended all the same
            print("filament:", repr(error), flush=True)

    def report(self, kind, message):
        data = message.get("data")
        if kind == "info" and isinstance(data, dict):
            self.busy = data.get("state") == "busy"
            project = data.get("project")
            active = project if isinstance(project, dict) and str(project.get("state")) in ACTIVE else None
            if self.project and not active and self.seen_last:
                ended = project or data.get("last_project") or {}
                self.ended(dict(self.project, **{k: v for k, v in ended.items() if v is not None}))
            self.seen_last = True
            self.project = active
            if active:
                self.follow(active)
            self.state = str(data.get("state") or "")
            self.temps = dict(self.temps, **(data.get("temp") or {}))
            self.last = data.get("last_project") or self.last
            self.firmware = str(data.get("version") or self.firmware)
            if data.get("print_speed_mode"):
                self.speed = int(number(data["print_speed_mode"], 2))
            if data.get("fan_speed_pct") is not None:
                self.fan = int(number(data["fan_speed_pct"]))
        elif kind == "tempature" and isinstance(data, dict):
            self.temps = dict(self.temps, **data)
        elif kind == "print" and isinstance(data, dict) and "progress" in data:
            if self.project is not None:
                self.project = dict(self.project, **{k: data[k] for k in ("progress", "curr_layer", "total_layers", "remain_time",
                                                                        "print_time", "filename") if data.get(k) is not None})
                self.follow(self.project)
        elif kind == "print" and message.get("action") in ("start", "pause", "resume", "stop", "update"):
            asyncio.ensure_future(self.quietly(self.publish("info", "query")))
            return
        elif kind == "light" and isinstance(data, dict):
            light = (data.get("lights") or [data])[0]
            if "status" in light:
                self.light = bool(light.get("status"))
        elif kind == "multiColorBox" and isinstance(data, dict):
            for box in data.get("multi_color_box") or []:
                known = self.boxes.setdefault(box.get("id", 0), {"slots": {}})
                for key in ("loaded_slot", "temp", "drying_status", "status"):
                    if box.get(key) is not None:
                        known[key] = box[key]
                humidity = box.get("humidity") or (box.get("drying_status") or {}).get("humidity")
                if humidity:
                    known["humidity"] = humidity
                for slot in box.get("slots") or []:
                    known["slots"][slot.get("index", 0)] = slot
        else:
            return
        self.changed()

    def follow(self, project):
        """The filament plan follows the layer; a pause the G-code made is a swap."""
        if self.filament.plan is None:
            return
        if number(project.get("pause")) == 1 or project.get("state") == "paused":
            self.filament.paused(project)
        else:
            asyncio.ensure_future(self.quietly(self.filament.progress(project)))

    @staticmethod
    async def quietly(job):
        try:
            await job
        except (ConnectionError, OSError):
            pass

    # ── the camera: on while somebody watches through core ──
    async def watch(self):
        self.viewers += 1
        if self.camera_off is not None:
            self.camera_off.cancel()
            self.camera_off = None
        elif self.viewers == 1:
            await self.publish("video", "startCapture")
        self.changed()

    def unwatch(self):
        self.viewers = max(0, self.viewers - 1)
        if self.viewers == 0 and self.camera_off is None:
            async def later():
                await asyncio.sleep(CAMERA_GRACE)
                self.camera_off = None
                if self.viewers == 0 and self.writer is not None:
                    await self.quietly(self.publish("video", "stopCapture"))
                self.changed()
            self.camera_off = asyncio.ensure_future(later())

    async def stream(self, request):
        """The printer's FLV through core: there at home and through the VPN alike."""
        if self.writer is None or not self.camera_url:
            raise Refused(409, "printer offline", "offline")
        await self.watch()
        try:
            upstream = None
            # the printer needs a moment before its stream answers
            for _ in range(CAMERA_TRIES):
                try:
                    upstream = await self.client().get(self.camera_url, timeout=aiohttp.ClientTimeout(total=None, sock_connect=4, sock_read=20))
                    if upstream.status == 200:
                        break
                    upstream.release()
                except (aiohttp.ClientError, asyncio.TimeoutError, OSError):
                    pass
                upstream = None
                await asyncio.sleep(1)
            if upstream is None:
                raise Refused(504, "the camera does not answer", "offline")
            response = web.StreamResponse(headers={"Content-Type": upstream.headers.get("Content-Type", "video/x-flv")})
            try:
                await response.prepare(request)
                async for chunk in upstream.content.iter_any():
                    await response.write(chunk)
            except (aiohttp.ClientError, asyncio.TimeoutError, ConnectionError, OSError):
                pass
            finally:
                upstream.release()
            return response
        finally:
            self.unwatch()

    # ── actions ──
    async def act(self, action, data):
        if action == "refresh":
            await self.refresh()
            return
        if self.writer is None:
            raise ConnectionError("printer offline")
        if action in ("pause", "resume", "stop"):
            if not self.printing:
                raise ValueError("Nothing prints")
            await self.publish("print", action, {"taskid": "-1"}, slicer=True)
        elif action == "light":
            on = bool(data.get("on"))
            await self.publish("light", "control", {"type": 2, "status": int(on), "brightness": 100 if on else 0})
            self.light = on
        elif action == "speed":
            mode = int(number(data.get("mode"), 0))
            if mode not in SPEEDS:
                raise ValueError("No such speed")
            await self.publish("print", "update", {"taskid": "-1", "settings": {"print_speed_mode": mode}})
            self.speed = mode
        elif action == "dry":
            if data.get("on") is False:
                status = {"status": 0}
            else:
                preset = next((p for p in DRY_PRESETS if p["label"] == str(data.get("preset"))), None)
                if preset is None:
                    raise ValueError("No such preset")
                status = {"status": 1, "target_temp": preset["temp"], "duration": preset["minutes"]}
            await self.publish("multiColorBox", "setDry", {"multi_color_box": [{"id": min(self.boxes) if self.boxes else 0, "drying_status": status}]})
            await self.publish("multiColorBox", "getInfo")
        else:
            raise KeyError("action")
        self.changed()

    async def close(self):
        if self.camera_off is not None:
            self.camera_off.cancel()
        self.drop()
        if self.dirty is not None:
            self.dirty.cancel()
        if self.session:
            await self.session.close()


# ── routes ──
async def get_printer(request):
    need(request, "read")
    return request.app["smarthome"].printer.view()


async def put_printer(request):
    need(request, "admin")
    data = await body(request)
    printer = request.app["smarthome"].printer
    printer.set_address(data.get("address"))
    return printer.view()


async def act(request):
    need(request, "home")
    printer = request.app["smarthome"].printer
    try:
        await printer.act(request.match_info["action"], await body(request))
    except ConnectionError as error:
        raise Refused(409, str(error) or "printer offline", "offline") from error
    return printer.view()


async def camera(request):
    need(request, "read")
    return await request.app["smarthome"].printer.stream(request)


def routes(app):
    filament_mod.routes(app)
    app.router.add_get("/api/smarthome/printer", get_printer)
    app.router.add_get("/api/smarthome/printer/camera", camera)
    app.router.add_put("/api/smarthome/printer", put_printer)
    app.router.add_post("/api/smarthome/printer/{action}", act)
