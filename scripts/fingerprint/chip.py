#!/usr/bin/python3 -I
"""The Synaptics fingerprint chip itself (06cb:00f0 and its Prometheus kin).

fprintd (libfprint's `synaptics` driver) enrolls, verifies and deletes; what it
does not reach is spoken here, straight over usbfs in the chip's own "bmkt"
protocol – the same frames libfprint sends:

  out ep 0x01: 0xA7 (ACE command) | FE seq id len payload…
               0xA8 (read the pending async message), 0x01 (firmware version)
  in  ep 0x81: status16le | FE seq id len payload…
  int ep 0x83: 7 bytes, bit 0x04 of byte 0 = a message is waiting

The device belongs to root and, while one of its clients has claimed it, to
fprintd: claiming interface 0 fails with EBUSY then and nothing is sent. A
session mirrors libfprint's open/close (FPS_INIT … POWER_DOWN_NOTIFY) and lasts
well under a second, so sudo or the lock screen find the reader free again.

  chip.py probe    everything the chip tells, with the raw frames (JSON, read only)
  chip.py info     what the page shows (JSON, read only)
  chip.py wipe     deletes every print on the chip (DEL_FULL_DB: this user's,
                   other users', other systems'), then `info`

fingerprint.py runs `info` and `wipe` through pkexec, so both ask for the
password; there is no password-free copy – a wipe should not be one call away
for any program of the user's.

Nothing here flashes firmware, disables pairing or runs the sensor self test.
"""

import errno
import fcntl
import json
import os
import struct
import sys
import time
from pathlib import Path


VENDOR = "06cb"
# libfprint's synaptics id table (1.94.100)
PRODUCTS = {"00bd", "00c2", "00c4", "00c6", "00df", "00f0", "00f9", "00fc", "0100", "0103", "0104", "0106",
            "0107", "0108", "0109", "010a", "010d", "010e", "0123", "0124", "0126", "0129", "015f", "0168",
            "0169", "016c", "0173", "0174", "019d", "019f", "01a0", "01a4"}

EP_OUT, EP_IN, EP_INT = 0x01, 0x81, 0x83
FW_GET_VERSION, FW_ACE, FW_ASYNC_READ = 0x01, 0xA7, 0xA8

# usbfs (linux/usbdevice_fs.h, 64-bit)
USBDEVFS_BULK = 0xC0185502
USBDEVFS_CLAIMINTERFACE = 0x8004550F
USBDEVFS_RELEASEINTERFACE = 0x80045510

# commands
FPS_INIT = 0x11
GET_FPS_MODE = 0x21
SET_SECURITY_LEVEL = 0x31
GET_SECURITY_LEVEL = 0x34
CANCEL_OP = 0x41
GET_TEMPLATE_RECORDS = 0x71
GET_NEXT_QUERY_RESPONSE = 0x72
GET_ENROLLED_FINGERS = 0x73
GET_DATABASE_CAPACITY = 0x74
DEL_USER_FP = 0x81
DEL_FULL_DB = 0x84
POWER_DOWN_NOTIFY = 0xA1
GET_VERSION = 0xB1
QUERY_PAIRING = 0xC5
SENSOR_STATUS = 0xD1

# responses
EVT_FINGER = 0x91
RSP_GENERAL_ERROR = 0xC1
RSP_TEMPLATE_RECORDS = 0x75
RSP_QUERY_COMPLETE = 0x76
RSP_QUERY_FAIL = 0x79
RSP_DELETE_PROGRESS = 0x87
FAILS = {0x02, 0x09, 0x12, 0x22, 0x32, 0x35, 0x43, 0x58, 0x63, 0x67, 0x79, 0x82, 0x85, 0x93, 0xA3, 0xB3,
         0xC3, 0xC6, 0xD3, 0xE5}
# answers that end a command (libfprint's `complete`, plus the reports it never parses)
FINAL = FAILS | {0x13, 0x23, 0x33, 0x36, 0x42, 0x59, 0x64, 0x68, 0x76, 0x77, 0x78, 0x83, 0x86, 0xA2, 0xB2,
                 0xC4, 0xC7, 0xD2}

RESULTS = {
    0: "ok", 101: "not initialised", 102: "busy", 103: "operation denied", 104: "out of memory",
    110: "corrupt message", 111: "invalid parameter", 112: "unrecognised message", 113: "timed out",
    114: "general error", 120: "could not set the security level", 121: "could not read the security level",
    201: "sensor reset", 202: "sensor malfunction", 203: "sensor tampered", 204: "sensor not initialised",
    205: "re-pairing limit reached", 213: "something lies on the sensor", 300: "corrupt template",
    301: "feature extraction failed", 302: "enroll failed", 303: "already enrolled", 304: "invalid image",
    404: "no match", 501: "database full", 502: "database empty", 503: "database not accessible",
    504: "no such record", 505: "parameters not accessible", 801: "spoof alert", 1001: "sensor not ready",
    1003: "response pending",
}

TARGETS = {0: "ROM", 1: "flash"}
PRODUCT_NAMES = {65: "Prometheus", 66: "Prometheus (bootloader)", 67: "Prometheus (MSBL)", 69: "Triton",
                 70: "Triton (bootloader)", 71: "Triton (MSBL)"}
REFUSED = 105  # the general error this firmware answers unknown commands with
SECURITY = {0x10: "low", 0x40: "medium", 0x60: "high"}
MODES = {0xFF: "uninit", 0x00: "idle", 0x10: "enroll", 0x20: "identify", 0x30: "verify", 0x40: "database",
         0x50: "self test", 0x60: "system"}
# libfprint's FpFinger, as written into the user id
FINGERS = {1: "left-thumb", 2: "left-index-finger", 3: "left-middle-finger", 4: "left-ring-finger",
           5: "left-little-finger", 6: "right-thumb", 7: "right-index-finger", 8: "right-middle-finger",
           9: "right-ring-finger", 10: "right-little-finger"}


class ChipError(Exception):
    def __init__(self, message, code=None):
        super().__init__(message)
        self.code = code


class InUse(ChipError):
    pass


def read(path, fallback=""):
    try:
        return Path(path).read_text().strip()
    except OSError:
        return fallback


def find():
    """sysfs dir of the first Synaptics reader, or None."""
    try:
        entries = sorted(os.scandir("/sys/bus/usb/devices"), key=lambda e: e.name)
    except OSError:
        return None
    for e in entries:
        if ":" in e.name:
            continue
        if read(f"{e.path}/idVendor") == VENDOR and read(f"{e.path}/idProduct") in PRODUCTS:
            return e.path
    return None


def result_text(code):
    return RESULTS.get(code, f"error {code}")


class Chip:
    """One session with the chip: open → … → close (always use `with`)."""

    def __init__(self, sysdir=None):
        self.sysdir = sysdir or find()
        if not self.sysdir:
            raise ChipError("no Synaptics reader")
        bus, dev = int(read(f"{self.sysdir}/busnum", "0")), int(read(f"{self.sysdir}/devnum", "0"))
        self.node = f"/dev/bus/usb/{bus:03d}/{dev:03d}"
        self.fd = -1
        self.seq = 0
        self.claimed = False
        self.inited = False
        self.log = []  # raw frames, for probe

    # ── usbfs ──────────────────────────────────────────────────────────────
    def __enter__(self):
        self.fd = os.open(self.node, os.O_RDWR | os.O_CLOEXEC)
        try:
            fcntl.ioctl(self.fd, USBDEVFS_CLAIMINTERFACE, struct.pack("I", 0))
        except OSError as e:
            os.close(self.fd)
            self.fd = -1
            if e.errno == errno.EBUSY:
                raise InUse("the reader is in use (fprintd)") from None
            raise
        self.claimed = True
        return self

    def __exit__(self, *exc):
        try:
            if self.inited:
                try:
                    self.ace(POWER_DOWN_NOTIFY)
                except (ChipError, OSError):
                    pass
        finally:
            if self.claimed:
                try:
                    fcntl.ioctl(self.fd, USBDEVFS_RELEASEINTERFACE, struct.pack("I", 0))
                except OSError:
                    pass
            if self.fd >= 0:
                os.close(self.fd)
            self.fd = -1

    def bulk(self, ep, data=None, length=0, timeout=1000):
        import ctypes
        if data is not None:
            buf = ctypes.create_string_buffer(bytes(data), len(data))
            length = len(data)
        else:
            buf = ctypes.create_string_buffer(length)
        req = bytearray(struct.pack("IIIxxxxQ", ep, length, timeout, ctypes.addressof(buf)))
        n = fcntl.ioctl(self.fd, USBDEVFS_BULK, req, True)
        return buf.raw[:n] if data is None else n

    # ── frames ─────────────────────────────────────────────────────────────
    def firmware(self):
        """The firmware's own version block (what libfprint reads on probe)."""
        for attempt in range(2):
            self.bulk(EP_OUT, bytes([FW_GET_VERSION]))
            r = self.bulk(EP_IN, length=40)
            self.log.append(("fw-version", r.hex()))
            if len(r) >= 2 and struct.unpack_from("<H", r)[0] == 0:
                break
        else:
            raise ChipError("firmware version query refused")
        if len(r) < 38:
            raise ChipError("firmware version too short")
        # fwupd's FuStructSynapticsPrometheusReplyGetVersion
        (bt, bn, vmaj, vmin, target, product, silicon, formal, platform, patch) = struct.unpack_from("<IIBBBBBBBB", r, 2)
        serial = r[18:24]
        sec0, sec1, patchsig, iface = struct.unpack_from("<BBIB", r, 24)
        otpsig, dtype = r[31:34], r[37]
        return {
            "built": time.strftime("%Y-%m-%d %H:%M", time.gmtime(bt)) if bt else "", "buildNum": bn,
            # fwupd shows it as 10.01.<build> (and treats 10.02 as 10.01)
            "version": f"{vmaj:02d}.{min(vmin, 1) if vmaj == 10 else vmin:02d}.{bn}",
            "target": TARGETS.get(target, str(target)), "product": PRODUCT_NAMES.get(product, str(product)),
            "bootloader": product in (66, 67, 70, 71), "siliconRev": silicon, "formalRelease": bool(formal),
            "platform": platform, "patch": patch, "serial": serial.hex(), "security": [sec0, sec1],
            "production": bool(sec1 & 0x20), "patchSignature": f"{patchsig:08x}", "interface": iface,
            "otpSignature": otpsig.hex(), "deviceType": dtype,
        }

    def iota(self, itype, all_=False, maxbytes=16384):
        """IOTA_FIND (fwupd reads the config version this way): (hdr, data)."""
        flags = 0x0002 | (0x0001 if all_ else 0)  # READMAX (+ ALLIOTAS)
        req = bytes([0x8E]) + struct.pack("<HHBBxxII", itype, flags, 0, 0, 0, 0)
        self.bulk(EP_OUT, req)
        r = self.bulk(EP_IN, length=maxbytes, timeout=5000)
        self.log.append(("iota", r[:512].hex()))
        if len(r) < 2:
            raise ChipError("iota: short answer")
        status = struct.unpack_from("<H", r)[0]
        if status:
            raise ChipError(f"iota: status {status}", code=status)
        full, nbytes, kind = struct.unpack_from("<IHH", r, 2)
        return {"fullSize": full, "bytes": nbytes, "type": kind}, r[10:]

    def config(self):
        hdr, data = self.iota(0x0009)
        if hdr["type"] != 0x0009 or len(data) < 10:
            raise ChipError("no config version")
        id1, id2, ver = struct.unpack_from("<IIH", data)
        return {"id1": id1, "id2": id2, "version": f"{ver:04d}"}

    def send(self, msg_id, payload=b"", seq=None):
        if seq is None:
            self.seq = max(1, (self.seq + 1) & 0xFF)
            seq = self.seq
        frame = bytes([FW_ACE, 0xFE, seq, msg_id, len(payload)]) + bytes(payload)
        self.bulk(EP_OUT, frame)
        return seq

    def receive(self, timeout=5000):
        r = self.bulk(EP_IN, length=266, timeout=timeout)
        self.log.append(("in", r.hex()))
        if len(r) < 6 or r[2] != 0xFE:
            raise ChipError(f"corrupt answer {r.hex()}")
        n = r[5]
        return {"seq": r[3], "id": r[4], "payload": r[6:6 + n]}

    def wait_async(self, timeout):
        """Wait on the interrupt pipe until a message is pending, then fetch it."""
        end = time.monotonic() + timeout / 1000
        while True:
            left = int((end - time.monotonic()) * 1000)
            if left <= 0:
                raise ChipError("the chip did not answer", code=113)
            try:
                irq = self.bulk(EP_INT, length=7, timeout=left)
            except OSError as e:
                if e.errno == errno.ETIMEDOUT:
                    raise ChipError("the chip did not answer", code=113) from None
                raise
            if irq and irq[0] & 0x04:
                self.bulk(EP_OUT, bytes([FW_ASYNC_READ]))
                return self.receive()

    def ace(self, msg_id, payload=b"", follow=None, timeout=5000):
        """One command; returns every answer up to the final one.

        `follow(answer)` may return (msg_id, payload) to continue with the same
        sequence number (the template list's "next please")."""
        seq = self.send(msg_id, payload)
        self.log.append(("out", f"{msg_id:02x} {bytes(payload).hex()}"))
        answers = []
        a = self.receive(timeout)
        while True:
            if a["id"] == RSP_GENERAL_ERROR and a["seq"] == 0:
                code = int.from_bytes(a["payload"][:2], "big") if len(a["payload"]) >= 2 else 0
                raise ChipError(f"general error {code}", code=code)
            if a["seq"] == 0 or a["id"] == EVT_FINGER or a["seq"] != seq:
                a = self.wait_async(timeout)
                continue
            answers.append(a)
            if a["id"] in FINAL:
                return answers
            nxt = follow(a) if follow else None
            if nxt:
                self.send(nxt[0], nxt[1], seq=seq)
                a = self.receive(timeout)
            else:
                a = self.wait_async(timeout)

    @staticmethod
    def check(a, ok):
        if a["id"] in FAILS:
            code = int.from_bytes(a["payload"][:2], "big") if len(a["payload"]) >= 2 else 0
            raise ChipError(result_text(code), code=code)
        if a["id"] not in ok:
            raise ChipError(f"unexpected answer 0x{a['id']:02x}")
        return a["payload"]

    # ── what the chip offers ───────────────────────────────────────────────
    def init(self):
        a = self.ace(FPS_INIT)[-1]
        if a["id"] == 0x12:
            code = int.from_bytes(a["payload"][:2], "big")
            if code != 103:  # already initialised
                raise ChipError(f"init: {result_text(code)}", code=code)
            self.inited = True
            return None
        p = self.check(a, {0x13})
        self.inited = True
        return bool(p[0]) if p else None

    def version(self):
        p = self.check(self.ace(GET_VERSION)[-1], {0xB2})
        return {"part": p[:10].rstrip(b"\0 ").decode("ascii", "replace"), "year": p[10], "week": p[11],
                "patch": p[12], "supplier": p[13:15].hex()}

    def mode(self):
        p = self.check(self.ace(GET_FPS_MODE)[-1], {0x23})
        return {"mode": MODES.get(p[0], f"0x{p[0]:02x}"), "level2": p[1], "command": p[2], "fingerPresent": bool(p[3])}

    def security(self):
        p = self.check(self.ace(GET_SECURITY_LEVEL)[-1], {0x36})
        return SECURITY.get(p[0], f"0x{p[0]:02x}"), p[0]

    def capacity(self):
        p = self.check(self.ace(GET_DATABASE_CAPACITY)[-1], {0x78})
        out = {"total": p[0], "free": p[1]}
        if len(p) >= 4:
            out.update(badSlots=p[2], corrupt=p[3])
        return out

    def templates(self):
        prints = []

        def more(a):
            if a["id"] != RSP_TEMPLATE_RECORDS:
                return None
            p, off = a["payload"], 2
            while off < len(p):
                n = p[off] - 2
                status, finger = p[off + 1], p[off + 2]
                uid = p[off + 3:off + 3 + n]
                off += 3 + n
                prints.append(describe(uid, finger, status))
            return (GET_NEXT_QUERY_RESPONSE, b"")

        last = self.ace(GET_TEMPLATE_RECORDS, follow=more)[-1]
        if last["id"] == RSP_QUERY_FAIL:
            code = int.from_bytes(last["payload"][:2], "big")
            if code != 502:  # empty
                raise ChipError(result_text(code), code=code)
        return prints

    def raw(self, msg_id, payload=b""):
        return [{"id": f"0x{a['id']:02x}", "payload": a["payload"].hex()} for a in self.ace(msg_id, payload)]

    def clear(self):
        a = self.ace(DEL_FULL_DB, timeout=30000)[-1]
        if a["id"] == 0x85:
            code = int.from_bytes(a["payload"][:2], "big")
            if code == 502:
                return
            raise ChipError(result_text(code), code=code)
        self.check(a, {0x86})


def describe(uid, finger, status):
    """A template record; libfprint's ids read FP1-YYYYMMDD-F-RRRRRRRR-user."""
    text = uid.split(b"\0")[0].decode("utf-8", "replace")
    out = {"uid": uid.hex(), "id": text, "slotFinger": finger, "status": status,
           "finger": FINGERS.get(finger, ""), "user": "", "date": "", "libfprint": False}
    if text.startswith("FP1-") and len(text) >= 24 and text[12] == "-" and text[14] == "-" and text[23] == "-":
        d = text[4:12]
        out.update(libfprint=True, date=f"{d[:4]}-{d[4:6]}-{d[6:]}" if d.isdigit() else "",
                   user="" if text[24:] in ("", "nobody") else text[24:])
        try:
            out["finger"] = FINGERS.get(int(text[13], 16), out["finger"])
        except ValueError:
            pass
    return out


def info(chip, raw=False):
    """What the chip tells; a query this firmware refuses (general error 105,
    so far everything libfprint does not send itself) lands in `unsupported`."""
    out = {"node": chip.node, "unsupported": []}
    out["firmware"] = chip.firmware()
    out["usbSerial"] = read(f"{chip.sysdir}/serial")

    def ask(key, fn):
        try:
            out[key] = fn()
        except ChipError as e:
            if e.code == REFUSED:
                out["unsupported"].append(key)
            else:
                out[key] = {"error": str(e), "code": e.code}

    ask("config", chip.config)
    out["fingerOnSensor"] = chip.init()
    for key, fn in (("version", chip.version), ("mode", chip.mode), ("capacity", chip.capacity),
                    ("prints", chip.templates), ("security", chip.security)):
        ask(key, fn)
    if isinstance(out.get("security"), tuple):
        out["security"], out["securityValue"] = out["security"]
    if raw:
        for key, cmd in (("sensorStatus", SENSOR_STATUS), ("pairing", QUERY_PAIRING),
                         ("enrolledFingers", GET_ENROLLED_FINGERS)):
            ask(key, lambda cmd=cmd: chip.raw(cmd))
    return out


def probe():
    with Chip() as chip:
        try:
            data = info(chip, raw=True)
        finally:
            log = chip.log
    with Chip() as chip:
        try:
            hdr, blob = chip.iota(0, all_=True, maxbytes=65600)
            data["iotas"] = dict(hdr, data=blob[:512].hex())
        except (ChipError, OSError) as e:
            data["iotas"] = {"error": str(e)}
    data["frames"] = log
    print(json.dumps(data, indent=2))


def run(what):
    try:
        with Chip() as chip:
            if what == "wipe":
                chip.firmware()
                chip.init()
                chip.clear()
            out = info(chip)
            out["ok"] = True
    except InUse as e:
        out = {"ok": False, "busy": True, "error": str(e)}
    except (ChipError, OSError) as e:
        out = {"ok": False, "error": str(e)}
    out["at"] = int(time.time())
    print(json.dumps(out))
    return 0 if out["ok"] else 1


def main():
    args = sys.argv[1:]
    if args[:1] == ["probe"]:
        return probe()
    if args[:1] in (["info"], ["wipe"]) and len(args) == 1:
        if os.geteuid() != 0:
            raise SystemExit("needs root")
        return run(args[0])
    raise SystemExit(__doc__)


if __name__ == "__main__":
    sys.exit(main())
