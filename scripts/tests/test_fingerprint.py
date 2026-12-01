#!/usr/bin/python3
"""The fingerprint reader's pure parts, without a reader:

  python3 -m unittest scripts/tests/test_fingerprint.py

chip.py against frames recorded from the Synaptics 06cb:00f0 (firmware
10.01.3654703): the firmware block and the config iota read as fwupd reads
them, FPS_INIT's "already initialised", the queries this firmware refuses
(general error 105) listed as not offered, the template list of a firmware
that has one, a wipe with its progress over the interrupt pipe, a busy
interface. fingerprint.py: the family's quirks (the ELAN's finishing touch
only for the ELAN) and the chip's data shown only for the reader it was read
from – not while it is gone, not for another one."""

import errno
import json
import os
import struct
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

SCRIPTS = Path(__file__).resolve().parents[1]
TEMP = tempfile.mkdtemp(prefix="fingerprint-test-")
os.environ["XDG_STATE_HOME"] = os.path.join(TEMP, "state")
sys.path.insert(0, str(SCRIPTS / "fingerprint"))

import chip  # noqa: E402

# recorded on the real chip (chip.py probe, 2026-12-01)
FW_VERSION = bytes.fromhex("0000a70750622fc437000a01014101c10000a82ea298051d0fa1000000000100000000000003")
IOTA_CONFIG = bytes.fromhex("00001400000010000900310e0000000000000600000000000000")
REFUSED = bytes.fromhex("0000fe00c1020069")


def ace(seq, msg_id, payload=b""):
    return bytes([0, 0, 0xFE, seq, msg_id, len(payload)]) + payload


class FakeChip(chip.Chip):
    """Answers like the recorded chip; `script` maps a command id to its answers."""

    def __init__(self, script=None, irq=None):
        d = Path(tempfile.mkdtemp(dir=TEMP))
        for name, value in (("busnum", "1"), ("devnum", "5"), ("serial", "892ae28ad150")):
            (d / name).write_text(value + "\n")
        super().__init__(str(d))
        self.script = script or {}
        self.irq = list(irq or [])
        self.sent = []
        self.pending = []

    def __enter__(self):
        return self

    def __exit__(self, *exc):
        return False

    def bulk(self, ep, data=None, length=0, timeout=1000):
        if data is not None:
            data = bytes(data)
            self.sent.append(data)
            if data[0] == chip.FW_GET_VERSION:
                self.pending.append(FW_VERSION)
            elif data[0] == 0x8E:
                self.pending.append(IOTA_CONFIG)
            elif data[0] == chip.FW_ACE:
                seq, msg_id = data[2], data[3]
                for answer in self.script.get(msg_id, [REFUSED]):
                    self.pending.append(answer(seq) if callable(answer) else answer)
            elif data[0] == chip.FW_ASYNC_READ:
                pass
            return len(data)
        if ep == chip.EP_INT:
            if not self.irq:
                raise OSError(errno.ETIMEDOUT, "timeout")
            return self.irq.pop(0)
        return self.pending.pop(0)


INIT = {chip.FPS_INIT: [lambda s: ace(s, 0x12, b"\x00\x67")]}  # 103: already initialised


class ChipTest(unittest.TestCase):
    def test_firmware_as_fwupd_reads_it(self):
        fw = FakeChip().firmware()
        self.assertEqual(fw["version"], "10.01.3654703")
        self.assertEqual(fw["product"], "Prometheus")
        self.assertEqual(fw["target"], "flash")
        self.assertEqual(fw["serial"], "a82ea298051d")
        self.assertTrue(fw["production"])
        self.assertTrue(fw["formalRelease"])
        self.assertFalse(fw["bootloader"])
        self.assertEqual(fw["built"], "2022-04-08 10:00")
        self.assertEqual(fw["deviceType"], 3)

    def test_config_iota(self):
        c = FakeChip()
        self.assertEqual(c.config(), {"id1": 3633, "id2": 0, "version": "0006"})
        self.assertEqual(c.sent[-1], bytes([0x8E]) + struct.pack("<HHBBxxII", 9, 2, 0, 0, 0, 0))

    def test_info_lists_what_the_firmware_refuses(self):
        c = FakeChip(dict(INIT))
        out = chip.info(c)
        self.assertTrue(c.inited)
        self.assertEqual(out["unsupported"], ["version", "mode", "capacity", "prints", "security"])
        self.assertEqual(out["config"]["version"], "0006")
        self.assertEqual(out["usbSerial"], "892ae28ad150")
        self.assertNotIn("capacity", out)

    def test_frames_and_sequence_numbers(self):
        c = FakeChip(dict(INIT))
        c.init()
        c.script[chip.POWER_DOWN_NOTIFY] = [lambda s: ace(s, 0xA2)]
        c.ace(chip.POWER_DOWN_NOTIFY)
        self.assertEqual(c.sent[0], bytes([0xA7, 0xFE, 1, chip.FPS_INIT, 0]))
        self.assertEqual(c.sent[1], bytes([0xA7, 0xFE, 2, chip.POWER_DOWN_NOTIFY, 0]))

    def test_template_list_of_a_firmware_that_has_one(self):
        def record(uid, finger, status=1):
            return bytes([len(uid) + 2, status, finger]) + uid
        first = bytes([2, 1]) + record(b"FP1-20261130-7-1A2B3C4D-pj", 7)
        second = bytes([2, 2]) + record(b"WINHELLO-xyz", 2)
        c = FakeChip({
            chip.GET_TEMPLATE_RECORDS: [lambda s: ace(s, 0x75, first)],
            chip.GET_NEXT_QUERY_RESPONSE: [lambda s: ace(s, 0x75, second), lambda s: ace(s, 0x76)],
        })
        prints = c.templates()
        self.assertEqual([p["finger"] for p in prints], ["right-index-finger", "left-index-finger"])
        self.assertEqual(prints[0]["user"], "pj")
        self.assertEqual(prints[0]["date"], "2026-11-30")
        self.assertFalse(prints[1]["libfprint"])
        # the follow-up goes out with the same sequence number
        self.assertEqual(c.sent[1][2], c.sent[0][2])

    def test_empty_template_list(self):
        c = FakeChip({chip.GET_TEMPLATE_RECORDS: [lambda s: ace(s, 0x79, b"\x01\xf6")]})  # 502
        self.assertEqual(c.templates(), [])

    def test_wipe_waits_for_its_end(self):
        c = FakeChip({chip.DEL_FULL_DB: [lambda s: ace(s, 0x87, b"\x32"), lambda s: ace(s, 0x86)]},
                     irq=[bytes([4, 0, 0, 0, 0, 0, 0])])
        c.clear()
        self.assertEqual(c.sent[-1], bytes([chip.FW_ASYNC_READ]))

    def test_wipe_of_an_empty_chip(self):
        FakeChip({chip.DEL_FULL_DB: [lambda s: ace(s, 0x85, b"\x01\xf6")]}).clear()

    def test_wipe_failure_is_reported(self):
        with self.assertRaises(chip.ChipError) as e:
            FakeChip({chip.DEL_FULL_DB: [lambda s: ace(s, 0x85, b"\x01\xf7")]}).clear()
        self.assertEqual(e.exception.code, 503)

    def test_finger_events_are_skipped(self):
        c = FakeChip({chip.GET_DATABASE_CAPACITY: [
            bytes.fromhex("0000fe009101") + b"\x01",
            lambda s: ace(s, 0x78, bytes([10, 7, 0, 0]))]},
            irq=[bytes([4, 0, 0, 0, 0, 0, 0])])
        self.assertEqual(c.capacity(), {"total": 10, "free": 7, "badSlots": 0, "corrupt": 0})

    def test_busy_interface(self):
        d = Path(tempfile.mkdtemp(dir=TEMP))
        for name, value in (("busnum", "1"), ("devnum", "5")):
            (d / name).write_text(value)
        c = chip.Chip(str(d))
        with mock.patch("os.open", return_value=99), mock.patch("os.close"), \
                mock.patch("fcntl.ioctl", side_effect=OSError(errno.EBUSY, "busy")):
            with self.assertRaises(chip.InUse):
                c.__enter__()

    def test_no_reader(self):
        with mock.patch.object(chip, "find", return_value=None):
            with self.assertRaises(chip.ChipError):
                chip.Chip()

    def test_describe_odd_ids(self):
        self.assertEqual(chip.describe(b"FP1-20261130-a-00000000-nobody", 10, 0)["user"], "")
        self.assertEqual(chip.describe(b"FP1-20261130-a-00000000-nobody", 10, 0)["finger"], "right-little-finger")
        self.assertEqual(chip.describe(b"\xff\xfe", 3, 0)["finger"], "left-middle-finger")


try:
    import fingerprint
except ImportError:  # no dbus / gi here
    fingerprint = None


@unittest.skipIf(fingerprint is None, "dbus or gi missing")
class DaemonTest(unittest.TestCase):
    def reader(self, vid="06cb", name="Synaptics Sensors", port="1-4", serial="892ae28ad150"):
        r = fingerprint.Reader.__new__(fingerprint.Reader)
        r.usb = [{"id": f"{vid}:00f0", "port": port, "serial": serial}] if vid else []
        r.info = {"name": name, "stages": 9}
        r.action = "enroll"
        r.wanted_stop = False
        r.finger = "right-thumb"
        r.stage = 8
        r.needed_at = 0.0
        r.touched = True
        r.chip = {}
        r.chip_busy = ""
        r.dev = None
        return r

    def events(self, fn):
        out = []
        with mock.patch.object(fingerprint, "emit", side_effect=lambda e, **d: out.append((e, d))):
            fn()
        return out

    def test_driver(self):
        self.assertEqual(self.reader().driver, "synaptics")
        self.assertEqual(self.reader("04f3", "ELAN MOC Sensors").driver, "elan")
        self.assertEqual(self.reader("1c7a", "Goodix").driver, "")

    def test_finishing_touch_only_for_the_elan(self):
        for vid, name, want in (("04f3", "ELAN", "enroll-finish"), ("06cb", "Synaptics Sensors", "enroll-stage-passed")):
            r = self.reader(vid, name)
            ev = self.events(lambda: r.on_enroll("enroll-stage-passed", False))
            self.assertEqual(ev[0][1]["status"], want, vid)

    def test_chip_data_only_for_its_reader(self):
        r = self.reader()
        r.chip = {"ok": True, "port": "1-4", "usbSerial": "892ae28ad150", "firmware": {"version": "10.01.3654703"}}
        self.assertIsNotNone(self.events(r.emit_chip)[0][1]["data"])
        gone = self.reader(vid=None)
        gone.chip = r.chip
        self.assertIsNone(self.events(gone.emit_chip)[0][1]["data"])
        other = self.reader(serial="000000000000")
        other.chip = r.chip
        self.assertIsNone(self.events(other.emit_chip)[0][1]["data"])

    def test_chip_cache_round_trip(self):
        fingerprint.save_chip({"ok": True, "port": "1-4"})
        self.assertEqual(fingerprint.load_chip(), {"ok": True, "port": "1-4"})

    def test_chip_tool_refused_elsewhere(self):
        r = self.reader("04f3", "ELAN")
        r.action = None
        ev = self.events(lambda: r.chip_run("info"))
        self.assertEqual(ev[0][0], "error")
        self.assertEqual(r.chip_busy, "")


if __name__ == "__main__":
    unittest.main()
