#!/usr/bin/python3
"""The Bluetooth adapter's pure parts, without an adapter:

  python3 -m unittest scripts/tests/test_btadapter.py

The Realtek RTL8852CE's answers (taken from the chip on 2026-12-01: AOSP
capabilities, codecs v2, ISO buffers, antenna information) decoded through a
fake mgmt socket; AOSP quality reports and the LE power control events;
the LE event mask with the power bits; the WirePlumber drop-in for Auracast
written, read back and refused when a value is odd; the adapter found under
whatever hciN it came back as."""

import struct
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "btadapter"))

import core  # noqa: E402

# what the RTL8852CE answered (return parameters after the status)
RTL8852CE = {
    0x1001: bytes.fromhex("0c0d040c5d002572"),
    0x1003: bytes.fromhex("fffffffedbfd7b87"),
    0x1004: bytes.fromhex("01020b00000000000000"),
    0x2003: bytes.fromhex("bd7ffeff1e000000"),
    0x100B: bytes.fromhex("0400010203" + "00"),
    0x100D: bytes.fromhex("04000201020202030f00"),
    0x1005: bytes.fromhex("fd03ff08000c00"),
    0x2002: bytes.fromhex("fb0008"),
    0x2060: bytes.fromhex("fb0008fb0010"),
    0x203A: bytes.fromhex("a403"),
    0x204A: bytes.fromhex("07"),
    0x2023: bytes.fromhex("fb009042"),
    0x2058: bytes.fromhex("07040c14"),
    0xFC6D: bytes.fromhex("01"),
    0xFD53: bytes.fromhex("000000000000000000010000000000000000000100000000"),
}


class FakeMgmt:
    def __init__(self, answers):
        self.answers = answers
        self.sent = []

    def hci(self, opcode, params=b"", event=0x0E, timeout=2, index=0):
        self.sent.append(opcode)
        if opcode not in self.answers:
            raise core.MgmtError(opcode, 0x03)
        return self.answers[opcode]


class StaticReads(unittest.TestCase):
    def setUp(self):
        self.m = FakeMgmt(RTL8852CE)
        hw = "RTL lmp_subver=34898 hci_rev=12 hci_ver=12 hci_bus=1\n"
        with mock.patch.object(core, "debugfs_text", return_value=hw):
            self.r = core.static_reads(self.m, 1)

    def test_realtek_chip(self):
        self.assertEqual(self.r["version"]["manufacturer"], "Realtek")
        self.assertEqual(self.r["realtek"], {"rom": 2, "romSubversion": 0x8852, "romRevision": 12, "chip": "RTL8852C", "bus": "USB"})

    def test_no_intel_reads_on_realtek(self):
        self.assertNotIn("intel", self.r)
        for op in (0xFC05, 0xFCA6, 0xFC86):
            self.assertNotIn(op, self.m.sent)

    def test_never_codec_capabilities(self):
        # the RTL8852CE's firmware hangs on Read Local Supported Codec
        # Capabilities (the kernel then resets the USB device)
        self.assertNotIn(0x100E, self.m.sent)
        self.assertNotIn(0x100F, self.m.sent)

    def test_aosp(self):
        a = self.r["aosp"]
        self.assertEqual(a["version"], 0x0100)
        self.assertTrue(a["qualityReport"])
        self.assertFalse(a["energyInfo"])

    def test_le_audio_and_direction_finding(self):
        more = self.r["leMore"]
        self.assertEqual(more["iso"], {"aclLength": 251, "aclPackets": 8, "isoLength": 251, "isoPackets": 16})
        self.assertEqual(more["antenna"]["antennae"], 4)
        self.assertEqual(more["antenna"]["cteLength"], 160)
        self.assertEqual(more["maxAdvData"], 0x03A4)
        self.assertIn("Connected isochronous stream (central)", self.r["features"]["le"])
        self.assertIn("LE power control request", self.r["features"]["le"])

    def test_codecs_v2(self):
        transparent = next(c for c in self.r["codecsV2"] if c["codec"] == "Transparent")
        self.assertEqual(transparent["transports"], core.TRANSPORTS)


class QualityReports(unittest.TestCase):
    def link_quality(self, handle=0x0003):
        body = struct.pack("<BBHBbbbBBHIIIIIIIII", 0x01, 0x19, handle, 0, 4, -52, 31, 3, 2, 3200,
                           123456, 7, 2, 1, 9999, 0, 0, 0, 0)
        return body

    def test_decoded(self):
        body = self.link_quality()
        r = core.quality_report(bytes([0]) + struct.pack("<H", len(body)) + body)
        self.assertEqual(r["kind"], "monitor")
        self.assertEqual(r["packet"], "2-DH5")
        self.assertEqual((r["handle"], r["rssi"], r["snr"], r["retransmissions"], r["noRx"]), (3, -52, 31, 7, 2))

    def test_with_vendor_sub_code(self):
        body = b"\x58" + self.link_quality(0x0040)
        r = core.quality_report(bytes([0]) + struct.pack("<H", len(body)) + body)
        self.assertEqual(r["handle"], 0x40)

    def test_other_spec_raw(self):
        r = core.quality_report(bytes([1, 2, 0, 0xAA, 0xBB]))
        self.assertEqual(r, {"spec": 1, "raw": "aabb"})


class PowerControl(unittest.TestCase):
    def test_path_loss(self):
        self.assertEqual(core.le_meta(0x20, bytes([0x41, 0x00, 63, 2])),
                         {"kind": "path-loss", "handle": 0x41, "pathLoss": 63, "zone": "high"})

    def test_remote_power_read(self):
        e = core.le_meta(0x21, struct.pack("<BHBBbBb", 0, 0x41, 2, 2, -6, 0x02, 127))
        self.assertEqual((e["who"], e["read"], e["level"], e["atMax"], e["delta"], e["phy"]), ("remote", True, -6, True, None, "2M"))

    def test_mask_bits(self):
        kernel = int.from_bytes(bytes.fromhex("5ffe8a3f02000000"), "little")
        self.assertFalse(kernel & core.LE_POWER_BITS)
        with_bits = kernel | core.LE_POWER_BITS
        self.assertEqual(with_bits & ~core.LE_POWER_BITS, kernel)


class FindDev(unittest.TestCase):
    def test_lowest_hci(self):
        with tempfile.TemporaryDirectory() as d:
            for n in ("hci1", "hci3", "rfkill0"):
                (Path(d) / n).mkdir()
            real = Path
            with mock.patch.object(core, "Path", side_effect=lambda p, *a: real(d) if p == "/sys/class/bluetooth" else real(p, *a)):
                self.assertEqual(core.find_dev(), "hci1")
        self.assertEqual(core.dev_index("hci1"), 1)


class Auracast(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        sys.modules.setdefault("dbus", mock.MagicMock())
        for name in ("dbus.mainloop", "dbus.mainloop.glib", "dbus.service", "gi", "gi.repository"):
            sys.modules.setdefault(name, mock.MagicMock())
        import btadapter
        self.b = btadapter
        self.drop = Path(self.tmp.name) / "60-pshell-le-audio.conf"
        self.patch = mock.patch.object(btadapter, "WP_DROPIN", self.drop)
        self.patch.start()

    def tearDown(self):
        self.patch.stop()
        self.tmp.cleanup()

    def test_roundtrip(self):
        self.b.write_wp({"source": True, "sink": False, "preset": "24_2_1", "channels": 1, "sync": 3, "code": "abc", "encrypted": True})
        text = self.drop.read_text()
        self.assertIn("bap_bcast_source", text)
        self.assertNotIn("bap_bcast_sink", text)
        c = self.b.parse_wp(text)
        self.assertEqual((c["preset"], c["channels"], c["sync"], c["code"], c["encrypted"]), ("24_2_1", 1, 3, "abc", True))

    def test_refused(self):
        for bad in ({"source": True, "code": 'a"b'}, {"source": True, "code": "x" * 17}, {"source": True, "preset": "48_9_1"}):
            with self.assertRaises(ValueError):
                self.b.write_wp(bad)

    def test_off_removes(self):
        self.b.write_wp({"sink": True})
        self.b.write_wp({"source": False, "sink": False})
        self.assertFalse(self.drop.exists())


if __name__ == "__main__":
    unittest.main()
