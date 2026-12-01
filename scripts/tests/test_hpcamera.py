#!/usr/bin/python3
"""The HP camera helper's pure parts, without a camera:

  python3 -m unittest scripts/tests/test_hpcamera.py

The extension units per function in a descriptor, the chip's name from the
flash window, Microsoft's face-authentication answer, the faces file, a
check against made-up faces, liveness, the IR stream telling lit from dark,
the virtual camera's devices in the root helper (in a temp dir, nothing
run) and v4l2loopback's control struct; the models (HP HD Camera, HP 5MP
Camera): which one is found, the Sunplus values that would hang the 5MP
camera never written, settings kept per model, the exposure spot in
fractions, and the closed shutter told by its stand-in frames."""

import json
import os
import stat
import sys
import tempfile
import threading
import unittest
import uuid
from pathlib import Path
from unittest import mock

SCRIPTS = Path(__file__).resolve().parents[1]
TEMP = tempfile.mkdtemp(prefix="hpcamera-test-")
os.environ["PSHELL_RUNTIME_DIR"] = os.path.join(TEMP, "run")
os.environ["XDG_CACHE_HOME"] = os.path.join(TEMP, "cache")
os.environ["XDG_STATE_HOME"] = os.path.join(TEMP, "state")
sys.path.insert(0, str(SCRIPTS / "webcam"))
sys.path.insert(0, str(SCRIPTS / "hpcamera"))

import numpy as np  # noqa: E402

import hpcamera  # noqa: E402
import ir  # noqa: E402
import stream  # noqa: E402
import system  # noqa: E402


def descriptor(*parts):
    return b"".join(parts)


def interface(number, cls, sub):
    return bytes([9, 4, number, 0, 1, cls, sub, 0, 0])


def xu(unit, guid):
    return bytes([24, 0x24, 0x06, unit]) + uuid.UUID(guid).bytes_le + bytes([0, 0, 0, 0])


def string(s):
    data = s.encode("utf-16-le")
    return bytes([len(data) + 2, 3]) + data


class Descriptors(unittest.TestCase):
    def test_units_per_function(self):
        data = descriptor(
            interface(0, 0x0E, 1), xu(3, hpcamera.SUNPLUS), xu(4, hpcamera.ISP),
            interface(1, 0x0E, 2),
            interface(2, 0x0E, 1), xu(7, hpcamera.MSXU), xu(4, hpcamera.ISP),
            interface(3, 0x0E, 2))
        folder = Path(tempfile.mkdtemp(dir=TEMP))
        (folder / "descriptors").write_bytes(data)
        units = hpcamera.units_by_interface(folder)
        self.assertEqual(units[0], {hpcamera.SUNPLUS: 3, hpcamera.ISP: 4})
        self.assertEqual(units[2], {hpcamera.MSXU: 7, hpcamera.ISP: 4})
        self.assertNotIn(1, units)

    def test_flash_strings(self):
        flash = b"\x02\x07\x0c" + bytes(40) + string("SunplusIT Inc") + string("SPCA2650 PC Camera") + string("01.00.00") + bytes(20)
        self.assertEqual(hpcamera.flash_strings(flash), {"maker": "SunplusIT Inc", "chip": "SPCA2650"})

    def test_flash_without_strings(self):
        self.assertEqual(hpcamera.flash_strings(bytes(1024)), {})

    def test_face_auth(self):
        # what this camera answers: one interface (3), alternating illumination only
        got = hpcamera.face_auth(bytes.fromhex("010302000000000000"), bytes.fromhex("010302000000000000"))
        self.assertEqual(got, [{"interface": 3, "modes": ["alternating illumination"], "mode": "alternating illumination"}])

    def test_face_auth_two_interfaces(self):
        got = hpcamera.face_auth(bytes([2, 3, 3, 11, 2]), bytes([2, 3, 1, 11, 2]))
        self.assertEqual(got[0]["modes"], ["general", "alternating illumination"])
        self.assertEqual(got[0]["mode"], "general")
        self.assertEqual(got[1]["interface"], 11)


def unit(v):
    v = np.asarray(v, np.float32)
    return v / np.linalg.norm(v)


class FacesFile(unittest.TestCase):
    def setUp(self):
        self.path = Path(tempfile.mkdtemp(dir=TEMP)) / "faces.json"
        self.faces = ir.Faces(self.path)

    def test_kept_private(self):
        self.faces.add("Me", [unit(np.ones(128))])
        self.assertEqual(stat.S_IMODE(self.path.stat().st_mode), 0o600)
        data = json.loads(self.path.read_text())
        self.assertEqual(len(data["faces"][0]["embeddings"][0]), 128)

    def test_best_and_remove(self):
        rng = np.random.default_rng(1)
        me = unit(rng.normal(size=128))
        other = unit(rng.normal(size=128))
        fid = self.faces.add("Me", [me])
        self.faces.add("Other", [other])
        score, who = self.faces.best(unit(me + 0.02 * rng.normal(size=128)))
        self.assertEqual(who, fid)
        self.assertGreater(score, 0.9)
        self.faces.remove(fid)
        self.assertEqual([f["name"] for f in ir.Faces(self.path).summary()], ["Other"])

    def test_broken_file(self):
        self.path.write_text("{nope")
        self.assertEqual(ir.Faces(self.path).items, [])


class Liveness(unittest.TestCase):
    def test_lit_face_counts(self):
        dark = np.full((360, 640), 10, np.uint8)
        lit = dark.copy()
        lit[100:200, 250:350] = 120   # the emitter lights the face, not the room
        light, ratio = ir.liveness(lit, dark, [250, 100, 100, 100])
        self.assertGreater(light, ir.LIVE_LIGHT)
        self.assertGreater(ratio, ir.LIVE_RATIO)

    def test_flat_light_does_not(self):
        dark = np.full((360, 640), 10, np.uint8)
        lit = np.full((360, 640), 60, np.uint8)  # everything as bright: no near face
        _, ratio = ir.liveness(lit, dark, [250, 100, 100, 100])
        self.assertLess(ratio, ir.LIVE_RATIO)


class FakeCap:
    """Lit and dark frames by turns, like the IR camera – with a sensor's noise, or (shutter)
    the flat stand-in the HP 5MP Camera sends while its shutter is closed."""

    def __init__(self, shutter=False):
        self.n = 0
        self.shutter = shutter
        self.rng = np.random.default_rng(1)

    def read(self):
        self.n += 1
        if self.shutter:
            return True, np.full((480, 640), 13 if self.n % 2 else 1, np.uint8)
        noise = self.rng.integers(0, 3, (360, 640), dtype=np.uint8)
        return True, np.full((360, 640), 40 if self.n % 2 else 2, np.uint8) + noise

    def release(self):
        pass


class Pairs(unittest.TestCase):
    def setUp(self):
        self.s = ir.IrStream(lambda *a, **k: None, os.path.join(TEMP, "run"), os.path.join(TEMP, "cache"),
                             os.path.join(TEMP, "faces.json"))
        self.s.cap = FakeCap()

    def test_lit_is_the_brighter(self):
        pairs = [p for p in (self.s.pair() for _ in range(9)) if p]  # the first frame has none before it
        self.assertEqual(len(pairs), 4)
        for lit, dark in pairs:
            self.assertGreater(lit.mean(), dark.mean())

    def test_verify_without_faces(self):
        self.assertEqual(self.s.verify(threading.Event(), 1)["result"], "nofaces")

    def test_verify_matches_twice(self):
        me = unit(np.arange(128) + 1.0)
        self.s.faces.items = [{"id": "a", "name": "Me", "embeddings": [me.tolist()]}]
        models = mock.Mock()
        models.find.return_value = (np.array([200, 100, 120, 140] + [0] * 10 + [0.95], np.float32), None)
        models.embed.return_value = me
        self.s.models = models
        with mock.patch.object(ir, "liveness", return_value=(30.0, 3.0)):
            got = self.s.verify(threading.Event(), 2)
        self.assertEqual(got["result"], "match")
        self.assertEqual(got["face"], "a")

    def test_verify_refuses_an_unlit_face(self):
        me = unit(np.arange(128) + 1.0)
        self.s.faces.items = [{"id": "a", "name": "Me", "embeddings": [me.tolist()]}]
        models = mock.Mock()
        models.find.return_value = (np.array([200, 100, 120, 140] + [0] * 10 + [0.95], np.float32), None)
        models.embed.return_value = me
        self.s.models = models
        with mock.patch.object(ir, "liveness", return_value=(2.0, 1.0)):
            got = self.s.verify(threading.Event(), 0.3)
        self.assertEqual(got["result"], "notlive")
        models.embed.assert_not_called()

    def test_cancel(self):
        cancel = threading.Event()
        cancel.set()
        with self.assertRaises(ir.Cancelled):
            list(self.s.pairs(cancel, 5))

    def test_shutter_closed(self):
        # the 5MP camera's closed shutter: flat lit 13 / dark 1 frames, no face looked for
        self.s.cap = FakeCap(shutter=True)
        self.s.faces.items = [{"id": "a", "name": "Me", "embeddings": [unit(np.ones(128)).tolist()]}]
        self.s.models = mock.Mock()
        got = self.s.verify(threading.Event(), 0.3)
        self.assertEqual(got["result"], "shutter")
        self.assertTrue(self.s.shutter)
        self.s.models.find.assert_not_called()

    def test_saturated_is_no_shutter(self):
        # just after the shutter opens: the exposure still up, a blown-out flat frame
        self.s.cap = mock.Mock()
        self.s.cap.read.side_effect = [(True, np.full((480, 640), v, np.uint8)) for v in (1, 255, 1, 255)]
        [self.s.pair() for _ in range(4)]
        self.assertFalse(self.s.shutter)

    def test_noise_is_no_shutter(self):
        [self.s.pair() for _ in range(4)]
        self.assertFalse(self.s.shutter)

    def test_face_keeps_its_camera(self):
        self.s.faces.path = Path(TEMP) / "faces-camera.json"
        self.s.configure(camera="HP 5MP Camera", size=(640, 480))
        fid = self.s.faces.add("Me", [unit(np.ones(128))], self.s.camera)
        self.assertEqual(next(f for f in self.s.faces.summary() if f["id"] == fid)["camera"], "HP 5MP Camera")
        self.assertEqual(self.s.size, (640, 480))


class FakeDevice:
    """A colour node: V4L2 controls, the Sunplus unit (3) and the region of interest."""

    writes = []
    xu_values = {2: b"\x01", 3: b"\x01", 4: b"\x08\x00"}
    roi_max = (0, 0, 2592, 1456)

    def __init__(self, node):
        self.node = node

    def close(self):
        pass

    def controls(self):
        return []

    def xu_len(self, unit_, sel):
        return len(self.xu_values[sel])

    def xu_get(self, unit_, sel, query=None):
        return self.xu_values[sel]

    def xu_set(self, unit_, sel, data):
        FakeDevice.writes.append(("xu", sel, bytes(data)))

    def get_rect(self, cid, which=0):
        return self.roi_max if which else (0, 0, 1284, 724)

    def set_rect(self, cid, rect):
        FakeDevice.writes.append(("rect", tuple(rect)))

    def set(self, cid, value):
        FakeDevice.writes.append(("set", cid, value))


class Models(unittest.TestCase):
    def camera(self, model, config=None):
        c = hpcamera.Camera.__new__(hpcamera.Camera)
        c.cam = {"model": model, "rgb": "/dev/fake0", "ir": "", "units": {"rgb": {hpcamera.SUNPLUS: 3}, "ir": {}}}
        c.config = config or {}
        c.ids, c.xu_ranges, c.ctl_static = {}, {}, []
        FakeDevice.writes = []
        return c

    def test_found_by_model(self):
        def fake_find(vendor, product):
            return [{"sys": "/nonexistent", "port": "5-1"}] if (vendor, product) == ("04f2", "b7a8") else []
        with mock.patch.object(hpcamera.uvc, "find", side_effect=fake_find):
            cam = hpcamera.find()
        self.assertEqual(cam["model"], "04f2:b7a8")
        self.assertEqual(hpcamera.MODELS[cam["model"]]["name"], "HP 5MP Camera")

    def test_none_there(self):
        with mock.patch.object(hpcamera.uvc, "find", return_value=[]):
            self.assertIsNone(hpcamera.find())

    def test_unsafe_sunplus_never_written(self):
        c = self.camera("04f2:b7a8")
        d = FakeDevice("/dev/fake0")
        for bad in (0, 2, 4, 5, 6):
            with self.assertRaises(ValueError):
                c.write_xu(d, "sunplus2", bad)
        c.write_xu(d, "sunplus2", 3)
        self.assertEqual(FakeDevice.writes, [("xu", 2, b"\x03")])
        # the HD camera has no such limit
        self.camera("30c9:000f").write_xu(d, "sunplus2", 4)
        self.assertEqual(FakeDevice.writes, [("xu", 2, b"\x04")])

    def test_restore_skips_unsafe(self):
        c = self.camera("04f2:b7a8", {"perModel": {"04f2:b7a8": {"saved": {"xu": {"sunplus2": 4, "sunplus3": 2}}}}})
        with mock.patch.object(hpcamera.uvc, "Device", FakeDevice):
            c.restore()
        self.assertIn(("xu", 3, b"\x02"), FakeDevice.writes)
        self.assertNotIn(2, [w[1] for w in FakeDevice.writes if w[0] == "xu"])

    def test_settings_per_model(self):
        config = {"saved": {"v4l2": {"brightness": 37}},
                  "perModel": {"04f2:b7a8": {"saved": {"v4l2": {"brightness": -5}}, "photoSize": [2560, 1440]}}}
        self.assertEqual(self.camera("04f2:b7a8", config).saved(), {"v4l2": {"brightness": -5}})
        self.assertEqual(self.camera("04f2:b7a8", config).photo_size(), (2560, 1440))
        # the HD camera's values from before perModel stay the HD camera's
        self.assertEqual(self.camera("30c9:000f", {"saved": {"v4l2": {"brightness": 37}}}).saved(), {"v4l2": {"brightness": 37}})
        self.assertEqual(self.camera("04f2:b7a8", {"saved": {"v4l2": {"brightness": 37}}}).saved(), {})

    def test_photo_size_must_be_offered(self):
        c = self.camera("04f2:b7a8", {"perModel": {"04f2:b7a8": {"photoSize": [9999, 1]}}})
        self.assertEqual(c.photo_size(), (2560, 1920))

    def test_spot_in_fractions(self):
        # the rectangle's pixels follow the mode the camera streamed last: 16:9 here
        c = self.camera("04f2:b7a8")
        c.write_roi(FakeDevice("/dev/fake0"), "spot", [0.5, 0.25, 0.25, 0.5])
        self.assertEqual(FakeDevice.writes, [("rect", (1296, 364, 648, 728))])

    def test_whole_picture_spot(self):
        c = self.camera("04f2:b7a8")
        c.write_roi(FakeDevice("/dev/fake0"), "spot", None)
        self.assertEqual(FakeDevice.writes, [("rect", (0, 0, 2592, 1456))])


class Shutter(unittest.TestCase):
    """The colour side: identical frames in a row are the shutter's stand-in."""

    def stream(self):
        st = stream.Stream.__new__(stream.Stream)
        st.shutter_check, st.shutter, st.same = True, None, 0
        st.events = []
        st.emit = lambda event, **k: st.events.append(k.get("shutter"))
        st.status = lambda: {"shutter": st.shutter}
        return st

    def test_still_frames(self):
        st = self.stream()
        frame = np.full((1080, 1920, 3), 7, np.uint8)
        for _ in range(stream.SHUTTER_FRAMES + 1):
            st.watch_shutter(frame, frame.copy())
        self.assertTrue(st.shutter)
        live = frame.copy()
        live[0, 0, 0] = 8
        st.watch_shutter(frame, live)
        self.assertFalse(st.shutter)
        self.assertEqual(st.events, [False, True, False])  # unknown → open (the first frame), closed, open

    def test_a_few_alike_are_not(self):
        st = self.stream()
        frame = np.zeros((10, 10, 3), np.uint8)
        for _ in range(stream.SHUTTER_FRAMES - 2):
            st.watch_shutter(frame, frame.copy())
        self.assertFalse(st.shutter)

    def test_off_for_other_cameras(self):
        st = self.stream()
        st.shutter_check = False
        frame = np.zeros((10, 10, 3), np.uint8)
        for _ in range(stream.SHUTTER_FRAMES * 2):
            st.watch_shutter(frame, frame.copy())
        self.assertIsNone(st.shutter)


class Loopback(unittest.TestCase):
    def setUp(self):
        self.dir = Path(tempfile.mkdtemp(dir=TEMP))
        self.added, self.removed = [], []
        self.patches = [
            mock.patch.object(system, "MODPROBE", self.dir / "pshell-webcam.conf"),
            mock.patch.object(system, "LOAD", self.dir / "load.conf"),
            mock.patch.object(system, "loaded", return_value=True),
            mock.patch.object(system, "add_device", side_effect=self.added.append),
            mock.patch.object(system, "remove_device", side_effect=self.removed.append),
            mock.patch("subprocess.run", return_value=mock.Mock(returncode=0, stderr="")),
        ]
        for p in self.patches:
            p.start()

    def tearDown(self):
        for p in self.patches:
            p.stop()

    def text(self):
        return (self.dir / "pshell-webcam.conf").read_text()

    def test_both_cameras(self):
        system.loopback("on", "c310")
        system.loopback("on", "hp")
        self.assertIn('devices=2 video_nr=42,43 card_label="Webcam C310 (Pshell)","HP HD Camera (Pshell)" exclusive_caps=1,1', self.text())
        self.assertEqual(self.added, ["c310", "hp"])
        self.assertEqual(system.cameras_on(), ["c310", "hp"])
        system.loopback("off", "c310")
        self.assertIn('devices=1 video_nr=43 card_label="HP HD Camera (Pshell)"', self.text())
        self.assertEqual(self.removed, ["c310"])

    def test_the_5mp_camera_beside_the_others(self):
        system.loopback("on", "hp")
        system.loopback("on", "hp5")
        self.assertIn('devices=2 video_nr=43,44 card_label="HP HD Camera (Pshell)","HP 5MP Camera (Pshell)" exclusive_caps=1,1', self.text())
        self.assertEqual(system.cameras_on(), ["hp", "hp5"])
        self.assertEqual(self.added, ["hp", "hp5"])
        # the model's slot is the one hpcamera.py tells the page
        self.assertEqual(system.CAMERAS[hpcamera.MODELS["04f2:b7a8"]["slot"]][1], hpcamera.MODELS["04f2:b7a8"]["label"])

    def test_the_last_one_unloads(self):
        system.loopback("on", "hp")
        system.loopback("off", "hp")
        self.assertFalse((self.dir / "pshell-webcam.conf").exists())
        self.assertFalse((self.dir / "load.conf").exists())

    def test_old_line_is_the_c310(self):
        (self.dir / "pshell-webcam.conf").write_text(
            system.HEAD + 'options v4l2loopback devices=1 video_nr=42 card_label="Webcam C310 (Pshell)" exclusive_caps=1\n')
        self.assertEqual(system.cameras_on(), ["c310"])

    def test_control_struct(self):
        # struct v4l2_loopback_config: 2 ints, 32 chars, 4 u32, 4 ints
        self.assertEqual(system.LOOP_CONFIG.size, 72)
        self.assertEqual(system.CTL_ADD, 0x40487E01)
        self.assertEqual(system.CTL_REMOVE, 0x40047E02)


if __name__ == "__main__":
    unittest.main()
