"""Windows Precision Touchpads (PTP) over hidraw, and the ELAN command
channel some of them have (docs/touchpad.md).

The report descriptor says where everything is, so nothing here is fixed to
one model: the touch report (fingers with tip, confidence, id, x, y; the
contact count, scan time, the click), the PTP feature reports (contact count
maximum and pad type, input mode, latency mode, surface and button switch,
the certificate blob) and, on an ELAN pad, the vendor feature that answers
register reads (fwupd's elantp plugin and Linux' elan_i2c know the
registers).

    python3 ptp.py          what the touchpads say (read only)
"""

import fcntl
import os
from pathlib import Path

HID_DEVICES = Path("/sys/bus/hid/devices")

# usages as page << 16 | id
GD_X, GD_Y = 0x00010030, 0x00010031
BUTTON_1 = 0x00090001
DG_TOUCHPAD = 0x000D0005
DG_FINGER = 0x000D0022
DG_TIP, DG_CONFIDENCE = 0x000D0042, 0x000D0047
DG_CONTACT_ID, DG_CONTACT_COUNT = 0x000D0051, 0x000D0054
DG_CONTACT_MAX, DG_PAD_TYPE = 0x000D0055, 0x000D0059
DG_SCAN_TIME = 0x000D0056
DG_WIDTH, DG_HEIGHT, DG_PRESSURE = 0x000D0048, 0x000D0049, 0x000D0030
DG_INPUT_MODE = 0x000D0052
DG_LATENCY = 0x000D0060
DG_SURFACE_SWITCH, DG_BUTTON_SWITCH = 0x000D0057, 0x000D0058
DG_DEVICE_CONFIG = 0x000D000E
VENDOR_BLOB = 0xFF0000C5  # the PTPHQA certificate (256 bytes)
VENDOR_C5 = 0xFF0000C5

PAD_TYPES = {0: "clickpad", 1: "pressurepad", 2: "buttons"}
INPUT_MODES = {0: "mouse", 3: "touchpad"}

ELAN = "04F3"
ELAN_READ = 0x0305  # [id, 05 03, reg] then GET: value at [3:5]
ELAN_CALIBRATE = 0x0316
ELAN_SET_MODE = 0x0300
ELAN_ENABLE_CALIBRATE = 0x02


def _ioc(direction, nr, size):
    return (direction << 30) | (size << 16) | (ord("H") << 8) | nr


def get_feature(fd, report_id, size):
    """size counts the report id byte."""
    buf = bytearray(size)
    buf[0] = report_id
    got = fcntl.ioctl(fd, _ioc(3, 0x07, size), buf, True)
    return bytes(buf[:got])


def set_feature(fd, data):
    fcntl.ioctl(fd, _ioc(3, 0x06, len(data)), bytearray(data))


# ── report descriptors ───────────────────────────────────────────────────
class Field:
    __slots__ = ("kind", "report", "offset", "size", "usage", "lmin", "lmax", "pmin", "pmax",
                 "unit", "exponent", "finger", "app", "const", "count")

    def value(self, data):
        """The field's value in a report (data without the report id byte)."""
        raw = int.from_bytes(data, "little") >> self.offset & ((1 << self.size) - 1)
        if self.lmin < 0 and raw >> (self.size - 1):
            raw -= 1 << self.size
        return raw

    def mm(self):
        """Its physical extent in millimetres (None when the descriptor gives none)."""
        if self.pmax <= self.pmin:
            return None
        span = (self.pmax - self.pmin) * 10.0 ** self.exponent
        system = self.unit & 0xF
        if system == 1:  # SI linear: centimetres
            return span * 10
        if system == 3:  # English linear: inches
            return span * 25.4
        return None


def _signed(value, size):
    bits = size * 8
    return value - (1 << bits) if size and value >> (bits - 1) else value


def parse(descriptor):
    """Every Input and Feature field of a report descriptor, with the report
    it is in, its bit offset there (after the id byte), the finger collection
    it belongs to and the application collection's usage."""
    fields = []
    glob = {"page": 0, "lmin": 0, "lmax": 0, "pmin": 0, "pmax": 0, "unit": 0, "exp": 0, "size": 0, "count": 0, "id": 0}
    stack = []
    usages, umin = [], None
    collections = []  # (usage, kind)
    fingers = 0
    finger_of = []
    offsets = {}
    i = 0
    while i < len(descriptor):
        head = descriptor[i]
        if head == 0xFE:  # long item
            i += 3 + descriptor[i + 1]
            continue
        size = (0, 1, 2, 4)[head & 3]
        kind = (head >> 2) & 3
        tag = head >> 4
        raw = int.from_bytes(descriptor[i + 1:i + 1 + size], "little")
        i += 1 + size
        if kind == 1:  # global
            if tag == 0:
                glob["page"] = raw
            elif tag == 1:
                glob["lmin"] = _signed(raw, size)
            elif tag == 2:
                glob["lmax"] = _signed(raw, size) if glob["lmin"] < 0 else raw
            elif tag == 3:
                glob["pmin"] = _signed(raw, size)
            elif tag == 4:
                glob["pmax"] = _signed(raw, size) if glob["pmin"] < 0 else raw
            elif tag == 5:
                glob["exp"] = raw - 16 if raw > 7 else raw
            elif tag == 6:
                glob["unit"] = raw
            elif tag == 7:
                glob["size"] = raw
            elif tag == 8:
                glob["id"] = raw
            elif tag == 9:
                glob["count"] = raw
            elif tag == 10:
                stack.append(dict(glob))
            elif tag == 11 and stack:
                glob = stack.pop()
        elif kind == 2:  # local
            full = raw if size == 4 else (glob["page"] << 16 | raw)
            if tag == 0:
                usages.append(full)
            elif tag == 1:
                umin = full
            elif tag == 2 and umin is not None:
                usages.extend(range(umin, full + 1))
                umin = None
        elif kind == 0:  # main
            if tag == 10:  # collection
                usage = usages[0] if usages else 0
                collections.append(usage)
                if usage == DG_FINGER:
                    fingers += 1
                    finger_of.append(fingers)
                else:
                    finger_of.append(finger_of[-1] if finger_of else 0)
            elif tag == 12:  # end collection
                if collections:
                    collections.pop()
                    finger_of.pop()
            elif tag in (8, 11):  # input, feature
                what = "input" if tag == 8 else "feature"
                key = (what, glob["id"])
                at = offsets.get(key, 0)
                const = bool(raw & 1)
                variable = bool(raw & 2)
                app = collections[0] if collections else 0
                for n in range(glob["count"]):
                    if const:
                        usage = 0
                    elif variable:
                        usage = usages[n] if n < len(usages) else (usages[-1] if usages else 0)
                    else:
                        usage = usages[0] if usages else 0
                    f = Field()
                    f.kind, f.report, f.offset, f.size = what, glob["id"], at + n * glob["size"], glob["size"]
                    f.usage, f.lmin, f.lmax = usage, glob["lmin"], glob["lmax"]
                    f.pmin, f.pmax, f.unit, f.exponent = glob["pmin"], glob["pmax"], glob["unit"], glob["exp"]
                    f.finger = finger_of[-1] if finger_of and collections and DG_FINGER in collections else 0
                    f.app, f.const, f.count = app, const, glob["count"]
                    fields.append(f)
                offsets[key] = at + glob["count"] * glob["size"]
            usages, umin = [], None
    sizes = {key: (bits + 7) // 8 for key, bits in offsets.items()}
    return fields, sizes


class Layout:
    """Where a touchpad keeps what (from its report descriptor)."""

    def __init__(self, descriptor):
        self.fields, self.sizes = parse(descriptor)
        pad = [f for f in self.fields if f.app == DG_TOUCHPAD]
        self.touch_report = None
        self.fingers = {}  # finger index -> {usage: Field}
        self.top = {}  # usage -> Field (contact count, scan time, button)
        for f in pad:
            if f.kind == "input" and f.usage == DG_CONTACT_COUNT:
                self.touch_report = f.report
        for f in pad:
            if f.kind != "input" or f.report != self.touch_report or f.const:
                continue
            if f.finger:
                self.fingers.setdefault(f.finger, {})[f.usage] = f
            else:
                self.top.setdefault(f.usage, f)
        self.features = {}
        for f in self.fields:
            if f.kind == "feature" and not f.const and f.usage:
                self.features.setdefault(f.usage, f)
        first = next(iter(self.fingers.values()), {})
        self.x, self.y = first.get(GD_X), first.get(GD_Y)
        self.width_mm = self.x.mm() if self.x else None
        self.height_mm = self.y.mm() if self.y else None
        self.mouse_report = next((f.report for f in self.fields if f.kind == "input" and f.usage == GD_X and f.app == 0x00010002), None)

    @property
    def is_touchpad(self):
        return self.touch_report is not None and bool(self.fingers) and self.x is not None

    def feature(self, usage):
        return self.features.get(usage)

    def size(self, report_id, kind="feature"):
        return self.sizes.get((kind, report_id), 0) + 1

    def decode(self, data):
        """A touch report (with its id byte) as a frame: contacts in the
        report, the contact count (0 on the second report of a hybrid
        frame), the scan time and the click."""
        body = data[1:]
        contacts = []
        for _, fields in sorted(self.fingers.items()):
            tip = fields.get(DG_TIP)
            if tip is None or not tip.value(body):
                continue
            conf = fields.get(DG_CONFIDENCE)
            cid = fields.get(DG_CONTACT_ID)
            contact = {
                "id": cid.value(body) if cid else len(contacts),
                "x": fields[GD_X].value(body),
                "y": fields[GD_Y].value(body),
                "palm": bool(conf) and not conf.value(body),
            }
            for usage, name in ((DG_WIDTH, "w"), (DG_HEIGHT, "h"), (DG_PRESSURE, "p")):
                if usage in fields:
                    contact[name] = fields[usage].value(body)
            contacts.append(contact)
        count = self.top[DG_CONTACT_COUNT].value(body) if DG_CONTACT_COUNT in self.top else len(contacts)
        scan = self.top[DG_SCAN_TIME].value(body) if DG_SCAN_TIME in self.top else None
        button = bool(self.top[BUTTON_1].value(body)) if BUTTON_1 in self.top else False
        return {"contacts": contacts, "count": count, "scan": scan, "button": button}

    def encode(self, report_id, values, base=None):
        """A feature report with these usages set (the rest from base or 0)."""
        size = self.size(report_id)
        number = int.from_bytes(bytes(base[1:size]) if base else bytes(size - 1), "little")
        for usage, value in values.items():
            f = self.features.get(usage)
            if not f or f.report != report_id:
                continue
            mask = ((1 << f.size) - 1) << f.offset
            number = (number & ~mask) | ((int(value) << f.offset) & mask)
        return bytes([report_id]) + number.to_bytes(size - 1, "little")


# ── finding them ─────────────────────────────────────────────────────────
def read_text(path, fallback=""):
    try:
        return Path(path).read_text().strip()
    except OSError:
        return fallback


def find():
    """The touchpads there are: [{hid, vendor, product, name, bus, hidraw, layout, sys}]."""
    out = []
    try:
        entries = sorted(HID_DEVICES.iterdir())
    except OSError:
        return out
    for entry in entries:
        try:
            descriptor = (entry / "report_descriptor").read_bytes()
        except OSError:
            continue
        if b"\x09\x05" not in descriptor:  # cheap: no Usage(Touch Pad) anywhere
            continue
        layout = Layout(descriptor)
        if not layout.is_touchpad:
            continue
        try:
            nodes = sorted((entry / "hidraw").iterdir())
        except OSError:
            continue
        if not nodes:
            continue
        bus, vendor, product = entry.name.split(".")[0].split(":")
        if vendor[-4:].upper() == "046D" and product[-4:].upper().startswith("C5"):
            continue  # a Logitech receiver declares a touchpad for what may pair with it
        uevent = dict(line.split("=", 1) for line in read_text(entry / "uevent").splitlines() if "=" in line)
        real = entry.resolve()
        i2c = next((p for p in real.parents if p.name.startswith("i2c-") and ":" in p.name), None)
        out.append({
            "hid": entry.name,
            "id": f"{vendor[-4:].lower()}:{product[-4:].lower()}",
            "vendor": vendor[-4:].upper(),
            "product": product[-4:].upper(),
            "bus": {"0018": "i2c", "0003": "usb", "0005": "bluetooth"}.get(bus, bus),
            "name": uevent.get("HID_NAME", entry.name),
            "hidraw": f"/dev/{nodes[0].name}",
            "sys": str(real),
            "i2c": str(i2c) if i2c else "",
            "driver": Path(os.readlink(entry / "driver")).name if (entry / "driver").exists() else "",
            "layout": layout,
        })
    return out


# ── one touchpad ─────────────────────────────────────────────────────────
class Touchpad:
    def __init__(self, info):
        self.info = info
        self.layout = info["layout"]
        self.fd = None
        self.elan_report = None
        if info["vendor"] == ELAN:
            c5 = [f for f in self.layout.fields if f.kind == "feature" and f.usage == VENDOR_C5
                  and self.layout.size(f.report) == 5 and f.app == 0xFF000001]
            self.elan_report = c5[0].report if c5 else None

    def open(self):
        self.fd = os.open(self.info["hidraw"], os.O_RDWR | os.O_NONBLOCK)

    def close(self):
        if self.fd is not None:
            try:
                os.close(self.fd)
            except OSError:
                pass
            self.fd = None

    # PTP features
    def _get(self, usage):
        f = self.layout.feature(usage)
        if not f:
            return None
        data = get_feature(self.fd, f.report, self.layout.size(f.report))
        return f.value(data[1:])

    def caps(self):
        out = {}
        for usage, key in ((DG_CONTACT_MAX, "contacts"), (DG_PAD_TYPE, "padType"), (DG_INPUT_MODE, "inputMode"), (DG_LATENCY, "latency")):
            try:
                value = self._get(usage)
            except OSError:
                value = None
            if value is not None:
                out[key] = value
        if "padType" in out:
            out["padTypeName"] = PAD_TYPES.get(out["padType"], str(out["padType"]))
        if "inputMode" in out:
            out["inputModeName"] = INPUT_MODES.get(out["inputMode"], str(out["inputMode"]))
        out["certified"] = any(f.kind == "feature" and f.usage == VENDOR_BLOB and self.layout.size(f.report) == 257
                               for f in self.layout.fields)
        out["switches"] = {
            "surface": self.layout.feature(DG_SURFACE_SWITCH) is not None,
            "button": self.layout.feature(DG_BUTTON_SWITCH) is not None,
        }
        out["latencyMode"] = self.layout.feature(DG_LATENCY) is not None
        out["width"] = round(self.layout.width_mm, 1) if self.layout.width_mm else None
        out["height"] = round(self.layout.height_mm, 1) if self.layout.height_mm else None
        out["maxX"], out["maxY"] = self.layout.x.lmax, self.layout.y.lmax
        out["fingers"] = len(self.layout.fingers)
        out["hasButton"] = BUTTON_1 in self.layout.top
        out["mouseCollection"] = self.layout.mouse_report is not None
        return out

    def latency(self):
        return self._get(DG_LATENCY)

    def set_latency(self, high):
        f = self.layout.feature(DG_LATENCY)
        if not f:
            return False
        try:
            base = get_feature(self.fd, f.report, self.layout.size(f.report))
        except OSError:
            base = None
        set_feature(self.fd, self.layout.encode(f.report, {DG_LATENCY: 1 if high else 0}, base))
        return True

    def set_switches(self, surface, button):
        """Selective reporting. The report cannot be read back (the ELAN
        answers EINVAL), so both are always written together."""
        f = self.layout.feature(DG_SURFACE_SWITCH) or self.layout.feature(DG_BUTTON_SWITCH)
        if not f:
            return False
        set_feature(self.fd, self.layout.encode(f.report, {DG_SURFACE_SWITCH: int(surface), DG_BUTTON_SWITCH: int(button)}))
        return True

    # ELAN registers
    def elan_read(self, register):
        rid = self.elan_report
        set_feature(self.fd, bytes([rid, ELAN_READ & 0xFF, ELAN_READ >> 8, register & 0xFF, register >> 8]))
        data = get_feature(self.fd, rid, 5)
        return int.from_bytes(data[3:5], "little")

    def elan_write(self, register, value):
        rid = self.elan_report
        set_feature(self.fd, bytes([rid, register & 0xFF, register >> 8, value & 0xFF, value >> 8]))

    def elan(self):
        """What the ELAN firmware says about itself – reads only, the same
        fwupd and elan_i2c do when they meet one."""
        if self.elan_report is None:
            return None
        r = {}
        for reg in (0x0100, 0x0101, 0x0102, 0x0103, 0x0104, 0x0105, 0x0106, 0x0107, 0x0108, 0x010A, 0x0110, 0x030F, 0x0310, 0x0315):
            r[reg] = self.elan_read(reg)

        def lo(v):
            return v & 0xFF

        def hi(v):
            return v >> 8
        pattern = 0 if r[0x0100] == 0xFFFF else hi(r[0x0100])
        sm = r[0x0104]
        if pattern >= 1:
            ic = hi(r[0x0103])  # elan_i2c reads it big endian: the second byte
            iap = hi(r[0x0110])
        else:
            ic = lo(r[0x0110])
            iap = r[0x0110]
        return {
            "pattern": pattern,
            "module": f"0x{r[0x0101]:04x}",
            "firmware": r[0x0102],
            "icType": f"0x{ic:02x}",
            "smVersion": hi(sm) if pattern >= 1 else lo(sm),
            "clickpad": bool(lo(sm) & 0x10),
            "force": bool(lo(sm) & 0x01),
            "eeprom": bool(lo(sm) & 0x02),
            "iapVersion": iap,
            "tracesX": lo(r[0x0105]),
            "tracesY": hi(r[0x0105]),
            "maxX": r[0x0106],
            "maxY": r[0x0107],
            # elan_i2c: units per mm = (value * 10 + 790) * 10 / 254
            "resX": round((lo(r[0x0108]) * 10 + 790) / 25.4, 1),
            "resY": round((hi(r[0x0108]) * 10 + 790) / 25.4, 1),
            "pressureAdjusted": not bool((lo(r[0x010A]) >> 4) & 1),
            "firmwareChecksum": f"0x{r[0x030F]:04x}",
            "iapChecksum": f"0x{r[0x0315]:04x}",
            "mainMode": bool(r[0x0310] & (1 << 9)),
        }

    def calibrate(self, sleep):
        """elan_i2c's sequence: calibrate mode on, 0x0316 ← 1, wait for it to
        read 0 (every 250 ms, 5 s at most), the mode as it was."""
        if self.elan_report is None:
            raise OSError("not an ELAN touchpad")
        mode = self.elan_read(ELAN_SET_MODE)
        done = False
        try:
            self.elan_write(ELAN_SET_MODE, mode | ELAN_ENABLE_CALIBRATE)
            self.elan_write(ELAN_CALIBRATE, 1)
            for _ in range(20):
                sleep(0.25)
                if self.elan_read(ELAN_CALIBRATE) & 0xFF == 0:
                    done = True
                    break
        finally:
            self.elan_write(ELAN_SET_MODE, mode)
        return done


def main():
    import json
    pads = find()
    if not pads:
        print("no touchpad")
        return
    for info in pads:
        pad = Touchpad(info)
        out = {k: v for k, v in info.items() if k != "layout"}
        try:
            pad.open()
            out["caps"] = pad.caps()
            out["elan"] = pad.elan()
        except OSError as error:
            out["error"] = str(error)
        finally:
            pad.close()
        print(json.dumps(out, indent=1))


if __name__ == "__main__":
    main()
