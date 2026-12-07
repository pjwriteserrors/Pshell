#!/usr/bin/env python3
"""Music and the screen on WLED strips, live (core/services/Wled.qml).

pshell-core decides which strip shows what (its presets "Music" and "Screen
colours", docs/core.md "LED strips"); drawing them is the shell's job, because
only the PC hears the music and sees the screen. The shell keeps this running
while a strip wants it and tells it on stdin, one JSON object per line:

    {"strips": [{"host", "leds", "mode": "music"|"screen"}], "colors": ["#rrggbb", …],
     "output": "", "fps": 30}
    {"bands": [0…1, …]}          the music's spectrum (Cava), as often as it comes

Each frame goes to the strip as WLED's realtime UDP (port 21324, DRGB, or
DNRGB in pieces past 490 LEDs) with a timeout of 2 s, so a strip falls back to
its own state by itself when this stops. The screen comes from the same
GPU-side cast as the OpenRGB live lighting (lighting_live.py): only a 160 px
wide picture reaches the CPU, and a still screen sends nothing.
"""
from __future__ import annotations

import json
import os
import socket
import sys
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

PORT = 21324
TIMEOUT = 2
DRGB_MAX = 490
DNRGB_MAX = 489
SMOOTH = 0.45


def log(message: str) -> None:
    print(f"wled live: {message}", file=sys.stderr, flush=True)


def hex_rgb(value: str) -> tuple[int, int, int]:
    value = str(value).lstrip("#")
    try:
        return tuple(int(value[i:i + 2], 16) for i in (0, 2, 4))
    except ValueError:
        return (79, 180, 255)


def packets(colours: list[tuple[int, int, int]]) -> list[bytes]:
    """WLED realtime: DRGB for a short strip, DNRGB pieces for a long one."""
    flat = bytes(max(0, min(255, int(v))) for c in colours for v in c)
    if len(colours) <= DRGB_MAX:
        return [bytes([2, TIMEOUT]) + flat]
    out = []
    for start in range(0, len(colours), DNRGB_MAX):
        out.append(bytes([4, TIMEOUT, start >> 8, start & 0xFF]) + flat[start * 3:(start + DNRGB_MAX) * 3])
    return out


def gradient(stops: list[tuple[int, int, int]], t: float) -> tuple[float, float, float]:
    if not stops:
        return (255, 255, 255)
    if len(stops) == 1:
        return stops[0]
    t = min(1.0, max(0.0, t)) * (len(stops) - 1)
    i = min(int(t), len(stops) - 2)
    f = t - i
    a, b = stops[i], stops[i + 1]
    return tuple(a[k] + (b[k] - a[k]) * f for k in range(3))


def music_frame(leds: int, bands: list[float], stops: list[tuple[int, int, int]]) -> list[tuple[int, int, int]]:
    """The spectrum from the middle out: bass in the centre, highs at the ends,
    each LED as bright as its band, coloured along the shell's colours."""
    out = []
    count = len(bands)
    if not count:
        return [(0, 0, 0)] * leds
    for i in range(leds):
        d = abs((i + 0.5) / leds - 0.5) * 2
        position = d * (count - 1)
        j = int(position)
        f = position - j
        level = bands[j] * (1 - f) + bands[min(j + 1, count - 1)] * f
        level = max(0.0, min(1.0, level)) ** 1.3
        colour = gradient(stops, d)
        out.append(tuple(v * level for v in colour))
    return out


def screen_frame(leds: int, frame: bytes, width: int, height: int) -> list[tuple[int, int, int]]:
    """Ambilight: the strip runs up the left edge, along the top and down the
    right; each LED takes the mean of the screen's border beside it."""
    import numpy as np
    image = np.frombuffer(frame, dtype=np.uint8).reshape(height, width, 4)[:, :, :3].astype(np.float32)
    depth = max(2, width // 12)
    left = image[:, :depth].mean(axis=1)[::-1]          # bottom → top
    top = image[:depth, :].mean(axis=0)                 # left → right
    right = image[:, -depth:].mean(axis=1)              # top → bottom
    path = np.concatenate([left, top, right])
    edges = np.linspace(0, len(path), leds + 1).astype(int)
    out = []
    for i in range(leds):
        part = path[edges[i]:max(edges[i] + 1, edges[i + 1])]
        out.append(tuple(part.mean(axis=0)))
    return out


class Live:
    def __init__(self):
        self.sock = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
        self.strips: list[dict] = []
        self.stops = [(79, 180, 255), (155, 140, 255), (56, 209, 209)]
        self.output = ""
        self.fps = 30
        self.last: dict[str, list] = {}
        self.cast = None
        self.loop = None
        self.bus = None

    def send(self, strip: dict, colours: list) -> None:
        old = self.last.get(strip["host"])
        if old and len(old) == len(colours):
            colours = [tuple(o[k] + (c[k] - o[k]) * (1 - SMOOTH) for k in range(3)) for o, c in zip(old, colours)]
        self.last[strip["host"]] = colours
        for packet in packets(colours):
            try:
                self.sock.sendto(packet, (strip["host"], PORT))
            except OSError as error:
                log(f"{strip['host']}: {error}")

    def configure(self, data: dict) -> None:
        self.strips = [s for s in data.get("strips") or [] if s.get("host") and s.get("mode") in ("music", "screen")]
        if data.get("colors"):
            self.stops = [hex_rgb(c) for c in data["colors"]][:6] or self.stops
        self.output = str(data.get("output") or "")
        self.fps = max(5, min(60, int(data.get("fps") or 30)))
        wants_screen = any(s["mode"] == "screen" for s in self.strips)
        if wants_screen and self.cast is None:
            self.start_cast()
        elif not wants_screen and self.cast is not None:
            self.cast.stop()
            self.cast = None

    def bands(self, values: list) -> None:
        bands = [float(v) for v in values if isinstance(v, (int, float))]
        for strip in self.strips:
            if strip["mode"] == "music":
                self.send(strip, music_frame(int(strip.get("leds") or 30), bands, self.stops))

    def frame(self, frame: bytes, width: int, height: int):
        for strip in self.strips:
            if strip["mode"] == "screen":
                self.send(strip, screen_frame(int(strip.get("leds") or 30), frame, width, height))
        return False

    def start_cast(self) -> None:
        try:
            from lighting_live import Cast, pick_output
        except Exception as error:  # noqa: BLE001 – music still works without the cast
            log(f"no screen cast: {error!r}")
            return
        output = pick_output(self.output)
        if not output:
            log("no output to mirror")
            return
        try:
            self.cast = Cast(self.bus, output, self.fps, self.frame)
        except Exception as error:  # noqa: BLE001
            log(f"cast failed: {error!r}")
            self.cast = None

    def line(self, text: str) -> None:
        try:
            data = json.loads(text)
        except ValueError:
            return
        if not isinstance(data, dict):
            return
        if "strips" in data:
            self.configure(data)
        if "bands" in data:
            self.bands(data["bands"])

    def run(self) -> int:
        import dbus
        import dbus.mainloop.glib
        import gi
        gi.require_version("Gst", "1.0")
        from gi.repository import GLib, Gst
        dbus.mainloop.glib.DBusGMainLoop(set_as_default=True)
        Gst.init(None)
        self.bus = dbus.SessionBus()
        self.loop = GLib.MainLoop()
        buffer = b""

        def readable(fd, condition):
            nonlocal buffer
            if condition & (GLib.IO_HUP | GLib.IO_ERR):
                self.loop.quit()
                return False
            chunk = os.read(fd, 65536)
            if not chunk:
                self.loop.quit()
                return False
            buffer += chunk
            *lines, buffer = buffer.split(b"\n")
            for raw in lines[-200:]:
                self.line(raw.decode(errors="replace"))
            return True

        GLib.io_add_watch(sys.stdin.fileno(), GLib.PRIORITY_DEFAULT, GLib.IO_IN | GLib.IO_HUP | GLib.IO_ERR, readable)
        try:
            self.loop.run()
        except KeyboardInterrupt:
            pass
        if self.cast is not None:
            self.cast.stop()
        return 0


if __name__ == "__main__":
    sys.exit(Live().run())
