#!/usr/bin/env python3
"""The touchpad of its settings page (core/services/Touchpad.qml): a Windows
Precision Touchpad over hidraw (made on the ELAN079F 04F3:3245), beside
hid-multitouch and libinput, which keep doing the pointing.

    hardware   surface on / click only / off (PTP selective reporting),
               power-saving latency mode, ELAN recalibration, wake from
               sleep (the I²C device's power/wakeup)
    live       the contacts as the firmware sees them (palms marked), the
               click, the report rate – while the page watches
    gestures   4- and 5-finger taps, swipes and pinches, swipes in from the
               edges, corner taps (scripts/touchpad/gestures.py) → actions
               (the mouse's: keys, buttons, niri, commands, the shell's)

Nothing is grabbed: hidraw hands every report to whoever reads it.
hid-multitouch writes the PTP features again on resume, so after every
suspend (CLOCK_BOOTTIME runs ahead of CLOCK_MONOTONIC) and whenever the pad
comes anew the daemon writes what was picked here once more; on the way out
it puts the pad back as the kernel left it.

    scripts/touchpad/touchpad.py         the daemon: JSON lines on stdin and stdout
    scripts/touchpad/ptp.py              what the touchpads say (read only)

Commands: {op: "config", config}, {op: "set", values}, {op: "watch", on},
{op: "calibrate"}, {op: "refresh"}, {op: "test", action}, {op: "niri",
event}, {op: "state"}, {op: "quit"}.

Events: device, touch (live), fired, keep (a setting an action changed),
calibrated, action (a shell action for the page to run), focus, state,
error.
"""

import errno
import json
import os
import select
import signal
import sys
import threading
import time
from pathlib import Path

HERE = Path(__file__).resolve().parent
sys.path.insert(0, str(HERE.parent / "mouse"))
sys.path.insert(0, str(HERE.parent))
sys.path.insert(0, str(HERE))

import actions  # noqa: E402
import gestures  # noqa: E402
import ptp  # noqa: E402
from mouse import Loop, emit  # noqa: E402

DRY = os.environ.get("PSHELL_TOUCHPAD_DRY") == "1"
POLL = 2.0
LIVE_EVERY = 1 / 40  # s between live frames while nothing new comes or goes
SURFACES = ("on", "click", "off")


def log(text):
    print(f"touchpad: {text}", file=sys.stderr, flush=True)


def suspended_for():
    """How long the machine has slept since boot (s)."""
    return time.clock_gettime(time.CLOCK_BOOTTIME) - time.clock_gettime(time.CLOCK_MONOTONIC)


def start_guard():
    """A child in its own session that outlives the daemon: Quickshell ends
    its processes with SIGKILL, and a touchpad switched off must not stay
    off once nothing here can switch it on again. The daemon writes "1"
    while the pad is not as the kernel left it and "0" when it is; when the
    pipe closes on a "1" the guard puts the pad back."""
    if DRY:
        return None
    read_end, write_end = os.pipe()
    pid = os.fork()
    if pid:
        os.close(read_end)
        return write_end
    try:
        os.setsid()
        os.close(write_end)
        null = os.open(os.devnull, os.O_RDWR)
        for fd in (0, 1, 2):
            os.dup2(null, fd)
        os.closerange(3, read_end)
        os.closerange(read_end + 1, 1024)
        changed = b"0"
        while True:
            chunk = os.read(read_end, 64)
            if not chunk:
                break
            changed = chunk[-1:]
        if changed == b"1":
            for info in ptp.find():
                pad = ptp.Touchpad(info)
                try:
                    pad.open()
                    pad.set_switches(True, True)
                    pad.set_latency(False)
                except OSError:
                    pass
                finally:
                    pad.close()
    finally:
        os._exit(0)


def merge_config(data):
    device = data.get("device") if isinstance(data.get("device"), dict) else {}
    rules = [r for r in (data.get("rules") or []) if isinstance(r, dict)]
    options = data.get("options") if isinstance(data.get("options"), dict) else {}
    return {"device": device, "rules": rules, "options": options, "loaded": True}


class Daemon:
    def __init__(self):
        self.loop = Loop()
        self.config = {"device": {}, "rules": [], "options": {}, "loaded": False}
        self.pad = None  # ptp.Touchpad
        self.state = {}  # what was written: surface, latency, wakeup
        self.wrote = False  # anything the kernel would not have
        self.info = {}
        self.access = True
        self.watching = False
        self.slept = suspended_for()
        self.reader = None
        self.reader_stop = threading.Event()
        self.recognizer = None
        self.output = None
        self.windows = {}
        self.focused = None
        self.app = ""
        self.lock = threading.Lock()  # the fd: reader thread and loop
        self.guard = start_guard()

    # ── setup ───────────────────────────────────────────────────────────
    def start(self):
        threading.Thread(target=self.read_stdin, daemon=True).start()
        self.loop.post(self.poll)
        self.loop.run()

    def stop(self):
        self.went(restore=True)
        if self.output:
            self.output.close()
        self.loop.running = False

    def wanted(self, key, fallback):
        return (self.config.get("device") or {}).get(key, fallback)

    def poll(self):
        pads = ptp.find()
        pick = next((p for p in pads if p["bus"] == "i2c"), pads[0] if pads else None)
        current = self.pad.info["hid"] if self.pad else None
        if (pick["hid"] if pick else None) != current or (pick and not self.access):
            self.went(restore=False)
            if pick:
                self.came(pick)
            else:
                self.publish()
        slept = suspended_for()
        if self.pad and slept - self.slept > 1.0:
            log(f"woke up after {slept - self.slept:.0f} s: writing the settings again")
            # hid-multitouch writes its own modes in its resume; come after it
            self.loop.schedule(1.5, lambda: self.apply("resume"))
        self.slept = slept
        if self.pad and self.config["loaded"] and self.wanted("latency", "normal") == "low":
            try:
                with self.lock:
                    have = self.pad.latency()
            except OSError:
                have = None
            if have == 0:
                log("the latency mode was put back by someone: writing the settings again")
                self.apply("drift")
        self.loop.schedule(POLL, self.poll)

    def came(self, info):
        pad = ptp.Touchpad(info)
        try:
            pad.open()
        except OSError as error:
            self.access = error.errno not in (errno.EACCES, errno.EPERM)
            self.pad = None
            self.info = {k: v for k, v in info.items() if k != "layout"}
            self.info["caps"] = {}
            self.info["elan"] = None
            log(f"cannot open {info['hidraw']}: {error}")
            self.publish()
            return
        self.access = True
        self.pad = pad
        self.info = {k: v for k, v in info.items() if k != "layout"}
        try:
            self.info["caps"] = pad.caps()
            self.info["elan"] = pad.elan()
        except OSError as error:
            log(f"reading it: {error}")
            self.info.setdefault("caps", {})
            self.info.setdefault("elan", None)
        caps = self.info["caps"]
        self.recognizer = gestures.Recognizer(caps.get("width") or 100.0, caps.get("height") or 60.0)
        self.tune()
        log(f"{info['name']} on {info['hidraw']}")
        self.state = {}
        if self.config["loaded"]:
            self.apply("came")
        self.start_reader()
        self.publish()

    def went(self, restore):
        self.stop_reader()
        if self.pad:
            if restore and self.wrote and not DRY:
                try:
                    with self.lock:
                        self.pad.set_switches(True, True)
                        self.pad.set_latency(False)
                    log("put back as the kernel had it")
                    self.tell_guard(False)
                except OSError:
                    pass
            self.pad.close()
        self.pad = None
        self.wrote = False

    def tell_guard(self, changed):
        if self.guard is None:
            return
        try:
            os.write(self.guard, b"1" if changed else b"0")
        except OSError:
            self.guard = None

    def publish(self):
        online = self.pad is not None or (self.info and not self.access)
        emit("device", online=bool(online), access=self.access, **({k: v for k, v in self.info.items()} if online else {}),
             state=self.current(), wakeup=self.wakeup_state())

    def current(self):
        return {
            "surface": self.state.get("surface", "on"),
            "latency": self.state.get("latency", "normal"),
        }

    # ── settings ────────────────────────────────────────────────────────
    def apply(self, why):
        if not self.pad or not self.config["loaded"]:
            return
        surface = self.wanted("surface", "on")
        if surface not in SURFACES:
            surface = "on"
        latency = "low" if self.wanted("latency", "normal") == "low" else "normal"
        if DRY:
            log(f"DRY {why}: surface {surface}, latency {latency}")
        else:
            try:
                with self.lock:
                    if self.info["caps"].get("switches", {}).get("surface"):
                        self.pad.set_switches(surface == "on", surface != "off")
                    if self.info["caps"].get("latencyMode"):
                        self.pad.set_latency(latency == "low")
            except OSError as error:
                emit("error", message=f"The touchpad did not take it: {error}")
                return
        self.wrote = surface != "on" or latency != "normal" or self.wrote
        self.tell_guard(surface != "on" or latency != "normal")
        self.state.update(surface=surface, latency=latency)
        wake = self.wanted("wakeup", None)
        if wake is not None:
            self.set_wakeup(bool(wake))
        if why in ("set", "action"):
            self.publish()

    def wakeup_path(self):
        i2c = self.info.get("i2c") or ""
        return Path(i2c) / "power" / "wakeup" if i2c else None

    def wakeup_state(self):
        path = self.wakeup_path()
        if not path or not path.exists():
            return None
        value = ptp.read_text(path)
        return {"on": value == "enabled", "writable": os.access(path, os.W_OK)}

    def set_wakeup(self, on):
        path = self.wakeup_path()
        if not path or not path.exists():
            return
        want = "enabled" if on else "disabled"
        if ptp.read_text(path) == want:
            return
        if DRY:
            log(f"DRY wakeup {want}")
            return
        try:
            path.write_text(want)
        except OSError:
            emit("error", message="Waking from the touchpad can only be changed after `scripts/setup.py rules`")

    def calibrate(self):
        if not self.pad or self.pad.elan_report is None:
            emit("calibrated", ok=False, message="Only ELAN touchpads can be recalibrated")
            return
        if DRY:
            log("DRY calibrate")
            emit("calibrated", ok=True, ms=0)
            return
        began = time.monotonic()
        try:
            with self.lock:
                ok = self.pad.calibrate(time.sleep)
        except OSError as error:
            emit("calibrated", ok=False, message=str(error))
            return
        emit("calibrated", ok=ok, ms=round((time.monotonic() - began) * 1000))

    # ── reading ─────────────────────────────────────────────────────────
    def start_reader(self):
        self.reader_stop.clear()
        self.reader = threading.Thread(target=self.read_reports, args=(self.pad,), daemon=True)
        self.reader.start()

    def stop_reader(self):
        if self.reader:
            self.reader_stop.set()
            self.reader.join(timeout=1)
            self.reader = None

    def gestures_on(self):
        return self.config["options"].get("gestures", True) is not False and any(
            r.get("on", True) and r.get("action") for r in self.config["rules"])

    def read_reports(self, pad):
        try:
            self._read_reports(pad)
        except Exception:
            import traceback
            traceback.print_exc(file=sys.stderr)

    def _read_reports(self, pad):
        layout = pad.layout
        sx = (pad.info["layout"].width_mm or 100.0) / max(1, layout.x.lmax)
        sy = (pad.info["layout"].height_mm or 60.0) / max(1, layout.y.lmax)
        pending, expected = [], 0
        last_sent = 0.0
        last_ids = None
        last_button = False
        frames, rate_at, rate = 0, time.monotonic(), 0
        while not self.reader_stop.is_set():
            watching = self.watching
            listening = watching or self.gestures_on()
            if not listening:
                self.reader_stop.wait(0.5)
                continue
            try:
                ready, _, _ = select.select([pad.fd], [], [], 0.5)
            except (OSError, ValueError) as error:
                log(f"stopped reading: {error}")
                return
            if not ready:
                continue
            try:
                data = os.read(pad.fd, 256)
            except BlockingIOError:
                continue
            except OSError as error:
                log(f"stopped reading: {error}")
                self.loop.post(self.poll)
                return
            if not data or data[0] != layout.touch_report:
                continue
            frame = layout.decode(data)
            if frame["count"]:
                pending, expected = frame["contacts"], frame["count"]
            else:
                pending = pending + frame["contacts"]
            if len(pending) < expected and frame["count"] == 0:
                continue
            now = time.monotonic()
            frames += 1
            if now - rate_at >= 1.0:
                rate, frames, rate_at = round(frames / (now - rate_at)), 0, now
            contacts = [dict(c, x=c["x"] * sx, y=c["y"] * sy) for c in pending]
            if self.recognizer and self.gestures_on():
                for control, trigger in self.recognizer.feed(now, contacts, frame["button"]):
                    self.loop.post(lambda c=control, t=trigger: self.gesture(c, t))
            if watching:
                ids = tuple(sorted((c["id"], c["palm"]) for c in pending))
                if ids != last_ids or frame["button"] != last_button or now - last_sent >= LIVE_EVERY:
                    emit("touch", contacts=[{"id": c["id"], "x": round(c["x"] / layout.x.lmax, 4),
                                             "y": round(c["y"] / layout.y.lmax, 4), "palm": c["palm"]} for c in pending],
                         button=frame["button"], rate=rate)
                    last_sent, last_ids, last_button = now, ids, frame["button"]
            if not pending:
                expected = 0

    # ── gestures and what they do ───────────────────────────────────────
    def tune(self):
        if not self.recognizer:
            return
        self.recognizer.swipe = max(6.0, min(40.0, float(self.config["options"].get("swipeMm", gestures.SWIPE))))
        self.recognizer.repeat = {(r.get("control"), r.get("trigger")) for r in self.config["rules"] if r.get("repeat")}

    def rule_for(self, control, trigger):
        rules = [r for r in self.config["rules"]
                 if r.get("control") == control and r.get("trigger") == trigger and r.get("on", True) and r.get("action")]
        return next((r for r in rules if r.get("app") and r.get("app") == self.app), None) or \
            next((r for r in rules if not r.get("app")), None)

    def gesture(self, control, trigger):
        rule = self.rule_for(control, trigger)
        if self.watching:
            emit("fired", control=control, trigger=trigger, rule=rule.get("id", "") if rule else "")
        if rule:
            self.run(rule["action"])

    def run(self, action):
        kind = action.get("kind")
        if DRY and kind not in ("shell",):
            log(f"DRY run {json.dumps(action)}")
            emit("dry", action=action)
            return
        if kind in ("keys", "button", "scroll") and self.output is None:
            self.output = actions.Output("Pshell touchpad")
        out = self.output
        try:
            if kind == "keys":
                out.tap(out.codes(action))
            elif kind == "button":
                out.click(action.get("button", "middle"))
            elif kind == "scroll":
                out.scroll(action.get("dir", "down"), float(action.get("amount", 1)))
            elif kind == "niri":
                actions.run_niri(action.get("action", ""), action.get("args") or [])
            elif kind == "command":
                actions.run_command(str(action.get("command", "")))
            elif kind == "shell":
                emit("action", id=action.get("id", ""), value=action.get("value"))
            elif kind == "touchpad":
                self.own(action.get("op", ""))
        except (ValueError, AttributeError) as error:
            emit("error", message=str(error))

    def own(self, op):
        """The touchpad's own actions (also for the mouse's and keyboard's rules)."""
        surface = self.wanted("surface", "on")
        values = {}
        if op == "toggle":
            values["surface"] = "on" if surface != "on" else "off"
        elif op in ("on", "off", "click"):
            values["surface"] = op
        elif op == "click-toggle":
            values["surface"] = "on" if surface == "click" else "click"
        elif op == "power-toggle":
            values["latency"] = "normal" if self.wanted("latency", "normal") == "low" else "low"
        elif op == "calibrate":
            self.calibrate()
            return
        if not values:
            return
        self.config["device"] = dict(self.config.get("device") or {}, **values)
        emit("keep", values=values)
        self.apply("action")

    # ── the focused window (niri, handed over by the shell) ─────────────
    def on_niri(self, event):
        if "WindowsChanged" in event:
            self.windows = {w["id"]: w.get("app_id") or "" for w in event["WindowsChanged"]["windows"]}
            for w in event["WindowsChanged"]["windows"]:
                if w.get("is_focused"):
                    self.focused = w["id"]
        elif "WindowOpenedOrChanged" in event:
            w = event["WindowOpenedOrChanged"]["window"]
            self.windows[w["id"]] = w.get("app_id") or ""
            if w.get("is_focused"):
                self.focused = w["id"]
        elif "WindowClosed" in event:
            self.windows.pop(event["WindowClosed"]["id"], None)
        elif "WindowFocusChanged" in event:
            self.focused = event["WindowFocusChanged"]["id"]
        else:
            return
        app = self.windows.get(self.focused, "") if self.focused is not None else ""
        if app != self.app:
            self.app = app
            if self.watching:
                emit("focus", app=app)

    # ── commands ────────────────────────────────────────────────────────
    def read_stdin(self):
        for line in sys.stdin:
            line = line.strip()
            if not line:
                continue
            try:
                command = json.loads(line)
            except ValueError:
                continue
            self.loop.post(lambda command=command: self.command(command))
        self.loop.post(self.stop)

    def command(self, command):
        op = command.get("op")
        if op == "niri":
            self.on_niri(command.get("event") or {})
        elif op == "config":
            first = not self.config["loaded"]
            old = (self.config.get("device") or {}).copy()
            self.config = merge_config(command.get("config") or {})
            self.tune()
            if first or old != self.config["device"]:
                self.apply("set" if not first else "came")
                if first:
                    self.publish()
        elif op == "set":
            self.config["device"] = dict(self.config.get("device") or {}, **(command.get("values") or {}))
            self.apply("set")
        elif op == "watch":
            self.watching = bool(command.get("on"))
            if self.watching:
                emit("focus", app=self.app)
                self.publish()
        elif op == "calibrate":
            self.calibrate()
        elif op == "refresh":
            self.went(restore=False)
            self.poll_once()
        elif op == "test":
            self.run(command.get("action") or {})
        elif op == "state":
            emit("state", config=self.config, written=self.state, device=self.current(), app=self.app,
                 hidraw=self.info.get("hidraw"), gestures=self.gestures_on(), watching=self.watching, dry=DRY)
        elif op == "quit":
            self.stop()

    def poll_once(self):
        pads = ptp.find()
        pick = next((p for p in pads if p["bus"] == "i2c"), pads[0] if pads else None)
        if pick:
            self.came(pick)
        else:
            self.publish()


def dump():
    ptp.main()


def main():
    if len(sys.argv) > 1 and sys.argv[1] == "dump":
        dump()
        return
    daemon = Daemon()
    # put the pad back on the way out, also when killed politely
    signal.signal(signal.SIGTERM, lambda *_: daemon.loop.post(daemon.stop))
    signal.signal(signal.SIGHUP, lambda *_: daemon.loop.post(daemon.stop))
    try:
        daemon.start()
    except KeyboardInterrupt:
        daemon.stop()


if __name__ == "__main__":
    main()
