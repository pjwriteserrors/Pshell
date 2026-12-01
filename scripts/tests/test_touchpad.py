#!/usr/bin/python3
"""The touchpad daemon's pure parts, without a touchpad:

  python3 -m unittest scripts/tests/test_touchpad.py

The ELAN079F 04F3:3245's report descriptor (taken from the pad) parsed into
its touch report, PTP features and the ELAN command report; real touch
reports decoded (one finger, the click, a palm); feature reports built for
the surface switch and the latency mode; the gestures: 4- and 5-finger taps,
swipes and pinches, swipes in from an edge, corner taps – and what must not
fire (a click, a palm, a slow or wandering tap, niri's 3 fingers)."""

import sys
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "touchpad"))

import gestures  # noqa: E402
import ptp  # noqa: E402

ELAN_3245 = bytes.fromhex(
    "05010902a10185010901a10005091901290215002501750195028102950681030501093009311581257f750895028106750895058103c00600ff0901850e09c5150026ff0075089504b102c00600ff0901a101855c0901950b75088106850d09c5150026ff0075089504b102850c09c69648037508b102850b09c795827508b102c0050d0905a10185540509090115002501750195018102750195038103050d0954250f750495018102050d095615002564550c66011047ffff000027ffff0000751095018102050d0922a10209470942150025017501950281027501950281030951250f75049501810205010930150026c00d350046c02b550d651175109501810209312699074638184638188102c0050d0922a10209470942150025017501950281027501950281030951250f75049501810205010930150026c00d350046c02b550d651175109501810209312699074638184638188102c0050d0922a10209470942150025017501950281027501950281030951250f75049501810205010930150026c00d350046c02b550d651175109501810209312699074638184638188102c0050d0922a10209470942150025017501950281027501950281030951250f75049501810205010930150026c00d350046c02b550d651175109501810209312699074638184638188102c0050d0922a10209470942150025017501950281027501950281030951250f75049501810205010930150026c00d350046c02b550d651175109501810209312699074638184638188102c0050d85020955095975049502250fb102850709607501950115002501b102950fb1030600ff0600ff850609c5150026ff007508960001b102c0050d090ea10185030922a10009521500250a75109501b102c00922a100850509570958750195022501b102950eb103c0c0")


def report(contacts, count=None, button=False, scan=0x1234):
    """A touch report of the 04F3:3245: [(id, x, y, confidence)]."""
    out = bytearray([0x54, (1 if button else 0) | ((len(contacts) if count is None else count) << 4)])
    out += scan.to_bytes(2, "little")
    for n in range(5):
        if n < len(contacts):
            cid, x, y, conf = contacts[n]
            out.append((1 if conf else 0) | 2 | (cid << 4))
            out += x.to_bytes(2, "little") + y.to_bytes(2, "little")
        else:
            out += bytes(5)
    return bytes(out)


class Descriptor(unittest.TestCase):
    def setUp(self):
        self.layout = ptp.Layout(ELAN_3245)

    def test_touch_report(self):
        self.assertTrue(self.layout.is_touchpad)
        self.assertEqual(self.layout.touch_report, 0x54)
        self.assertEqual(len(self.layout.fingers), 5)
        self.assertEqual((self.layout.x.lmax, self.layout.y.lmax), (3520, 1945))
        self.assertAlmostEqual(self.layout.width_mm, 112.0)
        self.assertAlmostEqual(self.layout.height_mm, 62.0)
        self.assertEqual(self.layout.mouse_report, 1)

    def test_features(self):
        f = self.layout.feature
        self.assertEqual(f(ptp.DG_CONTACT_MAX).report, 2)
        self.assertEqual(f(ptp.DG_INPUT_MODE).report, 3)
        self.assertEqual(f(ptp.DG_LATENCY).report, 7)
        self.assertEqual(f(ptp.DG_SURFACE_SWITCH).report, 5)
        self.assertEqual(f(ptp.DG_BUTTON_SWITCH).report, 5)
        self.assertEqual(self.layout.size(7), 3)
        self.assertEqual(self.layout.size(5), 3)
        self.assertEqual(self.layout.size(6), 257)

    def test_elan_report(self):
        pad = ptp.Touchpad({"vendor": "04F3", "layout": self.layout, "hidraw": "/nonexistent"})
        self.assertEqual(pad.elan_report, 0x0D)
        other = ptp.Touchpad({"vendor": "06CB", "layout": self.layout, "hidraw": "/nonexistent"})
        self.assertIsNone(other.elan_report)

    def test_real_reports(self):
        # taken from the pad: one finger, then a click with it
        frame = self.layout.decode(bytes.fromhex("541030ac03c503d3030000000000000000000000000000000000000000"))
        self.assertEqual(frame["count"], 1)
        self.assertFalse(frame["button"])
        self.assertEqual(frame["contacts"], [{"id": 0, "x": 0x3C5, "y": 0x3D3, "palm": False}])
        click = self.layout.decode(bytes.fromhex("541160cd0305022e030000000000000000000000000000000000000000"))
        self.assertTrue(click["button"])

    def test_palm_and_lifted(self):
        frame = self.layout.decode(report([(0, 100, 200, False), (1, 900, 900, True)]))
        self.assertEqual([c["palm"] for c in frame["contacts"]], [True, False])
        lifted = bytearray(report([(0, 100, 200, True)]))
        lifted[4] &= ~2  # tip off
        self.assertEqual(self.layout.decode(bytes(lifted))["contacts"], [])

    def test_encode(self):
        self.assertEqual(self.layout.encode(5, {ptp.DG_SURFACE_SWITCH: 0, ptp.DG_BUTTON_SWITCH: 1}), bytes([5, 2, 0]))
        self.assertEqual(self.layout.encode(5, {ptp.DG_SURFACE_SWITCH: 1, ptp.DG_BUTTON_SWITCH: 1}), bytes([5, 3, 0]))
        self.assertEqual(self.layout.encode(7, {ptp.DG_LATENCY: 1}, bytes([7, 0, 0])), bytes([7, 1, 0]))
        self.assertEqual(self.layout.encode(7, {ptp.DG_LATENCY: 0}, bytes([7, 1, 0])), bytes([7, 0, 0]))

    def test_not_a_touchpad(self):
        mouse = bytes.fromhex("05010902a1010901a100050919012903150025019503750181029501750581010501093009311581257f750895028106c0c0")
        self.assertFalse(ptp.Layout(mouse).is_touchpad)


class Gestures(unittest.TestCase):
    W, H = 112.0, 62.0

    def setUp(self):
        self.r = gestures.Recognizer(self.W, self.H)
        self.t = 0.0
        self.out = []

    def frame(self, points, button=False, palm=()):
        self.t += 0.008
        self.out += self.r.feed(self.t, [{"id": i, "x": x, "y": y, "palm": i in palm} for i, (x, y) in enumerate(points)], button)

    def hold(self, points, frames, **kw):
        for _ in range(frames):
            self.frame(points, **kw)

    def lift(self):
        self.frame([])

    def fingers(self, n, cx=56, cy=31, gap=12):
        return [(cx + (i - (n - 1) / 2) * gap, cy) for i in range(n)]

    def move(self, n, dx, dy, steps=20, grow=0.0):
        base = self.fingers(n)
        cx = sum(p[0] for p in base) / n
        for s in range(1, steps + 1):
            k = s / steps
            self.frame([(cx + (x - cx) * (1 + grow * k) + dx * k, y + dy * k) for x, y in base])

    def test_four_finger_tap(self):
        self.hold(self.fingers(4), 10)
        self.lift()
        self.assertEqual(self.out, [("fingers4", "tap")])

    def test_five_finger_tap(self):
        five = self.fingers(5)
        self.hold(five[:4], 2)
        self.hold(five, 10)
        self.lift()
        self.assertEqual(self.out, [("fingers5", "tap")])

    def test_slow_tap_is_not(self):
        self.hold(self.fingers(4), 80)
        self.lift()
        self.assertEqual(self.out, [])

    def test_click_is_not_a_tap(self):
        self.hold(self.fingers(4), 5)
        self.hold(self.fingers(4), 3, button=True)
        self.lift()
        self.assertEqual(self.out, [])

    def test_swipes(self):
        for n, dx, dy, want in ((4, -25, 0, "left"), (4, 25, 0, "right"), (5, 0, -25, "up"), (5, 0, 25, "down"), (4, 0, -25, "up")):
            with self.subTest(n=n, want=want):
                self.setUp()
                self.hold(self.fingers(n), 10)
                self.move(n, dx, dy)
                self.lift()
                self.assertEqual(self.out, [(f"fingers{n}", want)])

    def test_pinch(self):
        for grow, want in ((-0.6, "pinch-in"), (0.8, "pinch-out")):
            with self.subTest(want=want):
                self.setUp()
                self.hold(self.fingers(4, gap=18), 10)
                base = self.fingers(4, gap=18)
                for s in range(1, 21):
                    k = s / 20
                    self.frame([(56 + (x - 56) * (1 + grow * k), y) for x, y in base])
                self.lift()
                self.assertEqual(self.out, [("fingers4", want)])

    def test_three_fingers_are_niris(self):
        self.hold(self.fingers(3), 10)
        self.move(3, 30, 0)
        self.lift()
        self.hold(self.fingers(3), 10)
        self.lift()
        self.assertEqual(self.out, [])

    def test_palm_does_not_count(self):
        self.hold(self.fingers(4) + [(100, 55)], 10, palm=(4,))
        self.lift()
        self.assertEqual(self.out, [("fingers4", "tap")])

    def test_edge_swipes(self):
        for start, to, want in (((1, 31), (20, 31), "edge-left"), ((111, 31), (90, 31), "edge-right"),
                                ((56, 1), (56, 20), "edge-top"), ((56, 61), (56, 42), "edge-bottom")):
            with self.subTest(want=want):
                self.setUp()
                for s in range(21):
                    k = s / 20
                    self.frame([(start[0] + (to[0] - start[0]) * k, start[1] + (to[1] - start[1]) * k)])
                self.lift()
                self.assertEqual(self.out, [(want, "swipe")])

    def test_ordinary_pointing_is_nothing(self):
        for s in range(40):
            self.frame([(30 + s, 30 + s * 0.3)])
        self.lift()
        self.assertEqual(self.out, [])

    def test_corner_taps(self):
        for point, want in (((3, 3), "corner-tl"), ((109, 3), "corner-tr"), ((3, 59), "corner-bl"), ((109, 59), "corner-br")):
            with self.subTest(want=want):
                self.setUp()
                self.hold([point], 8)
                self.lift()
                self.assertEqual(self.out, [(want, "tap")])

    def test_middle_tap_is_libinputs(self):
        self.hold([(56, 31)], 8)
        self.lift()
        self.assertEqual(self.out, [])

    def test_once_per_touch(self):
        self.hold(self.fingers(4), 10)
        self.move(4, -60, 0, steps=40)
        self.lift()
        self.assertEqual(self.out, [("fingers4", "left")])

    def test_repeat_while_moving(self):
        self.r.repeat = {("fingers4", "right")}
        self.hold(self.fingers(4), 10)
        self.move(4, 50, 0, steps=50)
        self.lift()
        self.assertEqual(self.out, [("fingers4", "right")] * 3)

    def test_repeat_stays_one_way(self):
        self.r.repeat = {("fingers4", "right")}
        self.hold(self.fingers(4), 10)
        self.move(4, 20, 0, steps=20)
        base = [(x + 20, y) for x, y in self.fingers(4)]
        for s in range(1, 21):
            self.frame([(x, y + s) for x, y in base])
        self.lift()
        self.assertEqual(self.out, [("fingers4", "right")])


if __name__ == "__main__":
    unittest.main()
