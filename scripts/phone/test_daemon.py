#!/usr/bin/python3
"""The daemon against a scripted phone: pairing, who gets in, the bus.

  scripts/phone/test_daemon.py            every test
  scripts/phone/test_daemon.py -k pair    some

A daemon is started on a port of its own with empty state, so the running one
and its paired phones are not touched.
"""

import asyncio
import json
import os
import shutil
import socket
import ssl
import subprocess
import sys
import tempfile
import time
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "mobile" / "tools"))

import aiohttp  # noqa: E402
from fakephone import FakePhone  # noqa: E402


def free_port():
    with socket.socket() as probe:
        probe.bind(("127.0.0.1", 0))
        return probe.getsockname()[1]


class Local:
    """A client of the daemon's unix socket: the shell or a tool."""

    def __init__(self, path, role):
        self.path, self.role = path, role
        self.state = {}
        self.calls = asyncio.Queue()
        self.events = asyncio.Queue()
        self.want = []
        self.pending = {}
        self.changed = asyncio.Event()
        self.count = 0

    async def connect(self):
        self.reader, self.writer = await asyncio.open_unix_connection(self.path, limit=8 * 1024 * 1024)
        await self.send({"type": "hello", "role": self.role})
        self.task = asyncio.get_running_loop().create_task(self.read())
        return self

    async def read(self):
        while line := await self.reader.readline():
            data = json.loads(line)
            kind = data["type"]
            if kind == "state":
                self.state[data["topic"]] = data["data"]
            elif kind == "want":
                self.want = data["topics"]
            elif kind == "call":
                await self.calls.put(data)
            elif kind == "event":
                await self.events.put(data)
            elif kind == "result" and data["id"] in self.pending:
                self.pending.pop(data["id"]).set_result(data)
            self.changed.set()

    async def send(self, message):
        self.writer.write(json.dumps(message).encode() + b"\n")
        await self.writer.drain()

    async def call(self, topic, action, args=None, **extra):
        self.count += 1
        call_id = f"l{self.count}"
        self.pending[call_id] = asyncio.get_running_loop().create_future()
        future = self.pending[call_id]
        await self.send({"type": "call", "id": call_id, "topic": topic, "action": action, "args": args or {}, **extra})
        return await asyncio.wait_for(future, 10)

    async def until(self, condition, timeout=5):
        async def waiter():
            while not condition():
                self.changed.clear()
                await self.changed.wait()
        await asyncio.wait_for(waiter(), timeout)

    async def close(self):
        self.task.cancel()
        self.writer.close()


class DaemonTest(unittest.IsolatedAsyncioTestCase):
    plugins = {"phone": True}

    async def asyncSetUp(self):
        self.tmp = Path(tempfile.mkdtemp(prefix="pshell-phone-test-"))
        self.closers = []
        self.daemons = []
        self.port, self.env, self.socket_path = await self.start_daemon(self.tmp, self.plugins)
        self.daemon = self.daemons[0]

    async def start_daemon(self, folder, plugins):
        """A daemon with state of its own below folder: (port, environment, socket)."""
        port = free_port()
        state = folder / "state" / "pshell"
        state.mkdir(parents=True)
        # no test daemon goes on Bluetooth next to the running one
        (state / "plugins.json").write_text(json.dumps({"watch": False, **plugins}))
        (folder / "cache" / "wal").mkdir(parents=True)
        (folder / "cache" / "wal" / "colors.json").write_text(json.dumps({
            "wallpaper": "", "special": {"background": "#101010", "foreground": "#eeeeee"},
            "colors": {f"color{i}": "#336699" for i in range(16)},
        }))
        (folder / "run").mkdir()
        env = dict(
            os.environ,
            XDG_STATE_HOME=str(folder / "state"), XDG_RUNTIME_DIR=str(folder / "run"),
            XDG_CACHE_HOME=str(folder / "cache"), XDG_CONFIG_HOME=str(folder / "config"),
            PSHELL_PHONE_PORT=str(port), PSHELL_PHONE_DOWNLOADS=str(folder / "downloads"), PYTHONUNBUFFERED="1",
            # no real mouse is read or grabbed, no pointer moved
            PSHELL_KVM_FAKE="1",
        )
        if (folder / "home").is_dir():
            env["HOME"] = str(folder / "home")
        if (folder / "bin").is_dir():
            env["PATH"] = f"{folder / 'bin'}:{env['PATH']}"
        daemon = subprocess.Popen([str(ROOT / "scripts" / "phone" / "pshell-phone")], env=env, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
        self.daemons.append(daemon)
        socket_path = folder / "run" / "pshell" / "phone.sock"
        deadline = time.time() + 10
        while time.time() < deadline:
            if socket_path.exists():
                try:
                    socket.create_connection(("127.0.0.1", port), timeout=0.2).close()
                    break
                except OSError:
                    pass
            if daemon.poll() is not None:
                self.fail(f"daemon died: {daemon.stdout.read()}")
            await asyncio.sleep(0.05)
        return port, env, socket_path

    async def asyncTearDown(self):
        for closer in self.closers:
            await closer()
        for daemon in self.daemons:
            daemon.terminate()
            try:
                daemon.wait(5)
            except subprocess.TimeoutExpired:
                daemon.kill()
            daemon.stdout.close()
        shutil.rmtree(self.tmp, ignore_errors=True)

    async def local(self, role="cli", path=None):
        client = await Local(str(path or self.socket_path), role).connect()
        self.closers.append(client.close)
        return client

    def phone(self, name="one"):
        phone = FakePhone(self.tmp / f"phone-{name}", name=name)
        self.closers.append(phone.close)
        return phone

    async def paired_phone(self, name="one"):
        cli = await self.local()
        uri = (await cli.call("pairing", "start"))["data"]["uri"]
        phone = self.phone(name)
        self.assertEqual(await phone.pair(uri, host="127.0.0.1"), 200)
        await phone.connect()
        return phone


class Pairing(DaemonTest):
    async def test_pair_and_connect(self):
        phone = await self.paired_phone()
        await phone.sub("link", "plugins", "theme")
        self.assertEqual((await phone.wait_state("link"))["version"], 1)
        self.assertTrue((await phone.wait_state("plugins"))["phone"])
        self.assertEqual((await phone.wait_state("theme"))["background"], "#101010")
        answer = await phone.call("link", "ping", {"echo": 7})
        self.assertEqual(answer["data"]["echo"], 7)

    async def test_a_feature_app_crash_is_logged_under_its_name(self):
        phone = await self.paired_phone()
        trace = "java.lang.NullPointerException\n\tat dev.pshell.remote.ui.PartsKt.BlobImage"
        self.assertTrue((await phone.call("link", "crash", {"trace": trace, "version": "1.0", "app": "remote"}))["ok"])
        log = (self.tmp / "state" / "pshell" / "phone" / "crashes.log").read_text()
        self.assertIn("· remote 1.0", log)
        self.assertIn("BlobImage", log)

    async def test_two_phones_whose_certificates_carry_the_same_name(self):
        # every Android phone used to call itself "CN=pshell phone"; the second
        # one paired could then never connect
        cli = await self.local()
        phones = []
        for folder in ("a", "b"):
            uri = (await cli.call("pairing", "start"))["data"]["uri"]
            phone = FakePhone(self.tmp / f"phone-{folder}", name="pshell phone")
            self.closers.append(phone.close)
            self.assertEqual(await phone.pair(uri, host="127.0.0.1"), 200)
            phones.append(phone)
        for phone in phones:
            await phone.connect()
            self.assertTrue((await phone.call("link", "ping"))["ok"])

    async def test_wrong_secret_is_refused(self):
        cli = await self.local()
        uri = (await cli.call("pairing", "start"))["data"]["uri"]
        self.assertEqual(await self.phone().pair(uri, host="127.0.0.1", secret="guess"), 403)

    async def test_secret_dies_after_wrong_guesses(self):
        cli = await self.local()
        uri = (await cli.call("pairing", "start"))["data"]["uri"]
        phone = self.phone()
        for _ in range(5):
            await phone.pair(uri, host="127.0.0.1", secret="guess")
        self.assertEqual(await phone.pair(uri, host="127.0.0.1"), 403)

    async def test_secret_works_once(self):
        cli = await self.local()
        uri = (await cli.call("pairing", "start"))["data"]["uri"]
        self.assertEqual(await self.phone("one").pair(uri, host="127.0.0.1"), 200)
        self.assertEqual(await self.phone("two").pair(uri, host="127.0.0.1"), 403)

    async def test_no_pairing_without_a_started_one(self):
        uri = f"pshell://pair?v=1&a=127.0.0.1&p={self.port}&f={self.fingerprint()}&s=anything"
        self.assertEqual(await self.phone().pair(uri, host="127.0.0.1"), 403)

    def certificate(self):
        return (self.tmp / "state" / "pshell" / "phone" / "cert.pem").read_text()

    def fingerprint(self):
        import hashlib
        return hashlib.sha256(ssl.PEM_cert_to_DER_cert(self.certificate())).hexdigest()

    async def test_phone_refuses_a_pc_with_another_certificate(self):
        cli = await self.local()
        uri = (await cli.call("pairing", "start"))["data"]["uri"]
        forged = uri.replace(f"f={self.fingerprint()}", "f=" + "0" * 64)
        with self.assertRaises(aiohttp.ClientError):
            await self.phone().pair(forged, host="127.0.0.1")
        # the secret was never sent, so it still works
        self.assertEqual(await self.phone("two").pair(uri, host="127.0.0.1"), 200)

    async def test_unpaired_certificate_cannot_connect(self):
        stranger = self.phone("stranger")
        (stranger.dir / "pc.json").write_text(json.dumps({"host": "127.0.0.1", "port": self.port, "fingerprint": self.fingerprint(), "cert": self.certificate()}))
        with self.assertRaises((aiohttp.ClientError, ssl.SSLError, ConnectionError, OSError)):
            await stranger.connect()

    async def test_no_certificate_cannot_connect(self):
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
        context.check_hostname = False
        context.verify_mode = ssl.CERT_NONE
        async with aiohttp.ClientSession() as session:
            with self.assertRaises(aiohttp.WSServerHandshakeError) as caught:
                await session.ws_connect(f"https://127.0.0.1:{self.port}/link", ssl=context)
            self.assertEqual(caught.exception.status, 403)
            async with session.get(f"https://127.0.0.1:{self.port}/blob/abc", ssl=context) as response:
                self.assertEqual(response.status, 403)

    async def test_phone_cannot_start_pairing_or_remove_devices(self):
        phone = await self.paired_phone()
        self.assertEqual((await phone.call("pairing", "start"))["error"]["code"], "local-only")
        self.assertEqual((await phone.call("devices", "remove", {"id": "x"}))["error"]["code"], "local-only")
        await phone.sub("pairing", "devices")
        await asyncio.sleep(0.2)
        self.assertNotIn("pairing", phone.state)
        self.assertNotIn("devices", phone.state)

    async def test_removed_device_is_out(self):
        phone = await self.paired_phone()
        cli = await self.local()
        await cli.send({"type": "sub", "topics": ["devices"]})
        await cli.until(lambda: any(d["connected"] for d in cli.state.get("devices", [])))
        device = cli.state["devices"][0]
        self.assertTrue((await cli.call("devices", "remove", {"id": device["id"]}))["ok"])
        await cli.until(lambda: cli.state["devices"] == [])
        with self.assertRaises((aiohttp.ClientError, ConnectionError, OSError)):
            again = FakePhone(phone.dir, name="one")
            self.closers.append(again.close)
            await again.connect()

    async def test_plugin_off_refuses_everything(self):
        phone = await self.paired_phone()
        (self.tmp / "state" / "pshell" / "plugins.json").write_text(json.dumps({"phone": False}))
        await asyncio.sleep(1.5)
        self.assertEqual((await phone.call("link", "ping"))["error"]["code"], "plugin-off")
        again = FakePhone(phone.dir, name="one")
        self.closers.append(again.close)
        with self.assertRaises((aiohttp.ClientError, ConnectionError, OSError)):
            await again.connect()


class Bus(DaemonTest):
    # agents and the mirror off: with them a linked phone also makes the shell publish
    # agents and notifications (features/agents.py, features/alarms.py)
    plugins = {"phone": True, "media": True, "agents": False, "phone-mirror": False}

    async def test_shell_topic_reaches_the_phone_only_when_wanted(self):
        shell = await self.local("shell")
        phone = await self.paired_phone()
        self.assertEqual(shell.want, [])
        await phone.sub("media")
        await shell.until(lambda: shell.want == ["media"])
        await shell.send({"type": "state", "topic": "media", "data": {"title": "Song"}})
        self.assertEqual((await phone.wait_state("media"))["title"], "Song")
        await phone.send({"type": "unsub", "topics": ["media"]})
        await shell.until(lambda: shell.want == [])

    async def test_call_is_routed_to_the_shell_and_back(self):
        shell = await self.local("shell")
        phone = await self.paired_phone()
        pending = asyncio.get_running_loop().create_task(phone.call("media", "seek", {"ratio": 0.5}))
        call = await asyncio.wait_for(shell.calls.get(), 5)
        self.assertEqual((call["topic"], call["action"], call["args"]), ("media", "seek", {"ratio": 0.5}))
        self.assertTrue(call["device"])
        await shell.send({"type": "result", "id": call["id"], "ok": True, "data": {"done": True}})
        self.assertEqual((await pending)["data"], {"done": True})

    async def test_call_without_shell_is_unreachable(self):
        phone = await self.paired_phone()
        self.assertEqual((await phone.call("media", "next"))["error"]["code"], "unreachable")

    async def test_unknown_topic_is_refused(self):
        phone = await self.paired_phone()
        self.assertEqual((await phone.call("nonsense", "x"))["error"]["code"], "unknown-topic")

    async def test_phone_cannot_publish_a_shell_topic(self):
        phone = await self.paired_phone()
        other = await self.paired_phone("two")
        await other.sub("media")
        await phone.send({"type": "state", "topic": "media", "data": {"title": "Forged"}})
        await asyncio.sleep(0.3)
        self.assertNotIn("media", other.state)

    async def test_blob_is_served_to_paired_phones(self):
        shell = await self.local("shell")
        phone = await self.paired_phone()
        cover = self.tmp / "cover.png"
        cover.write_bytes(b"picture")
        await phone.sub("media")
        await shell.send({"type": "state", "topic": "media", "data": {"art": {"$blob": str(cover)}}})
        url = (await phone.wait_state("media"))["art"]
        self.assertTrue(url.startswith("/blob/"))
        self.assertEqual(await phone.get(url), (200, b"picture"))
        self.assertEqual((await phone.get("/blob/0000"))[0], 404)


class Input(DaemonTest):
    plugins = {"phone": True, "phone-touchpad": True, "phone-keyboard": True}

    def devices(self):
        """How many phone touchpads exist (the running daemon may have one of its own)."""
        import evdev
        return sum(1 for path in evdev.list_devices() if evdev.InputDevice(path).name == "pshell phone touchpad")

    async def test_touchpad_exists_only_while_a_phone_uses_it(self):
        if not os.access("/dev/uinput", os.W_OK):
            self.skipTest("/dev/uinput is not writable")
        phone = await self.paired_phone()
        before = self.devices()
        answer = await phone.call("touchpad", "open")
        self.assertTrue(answer["ok"], answer)
        self.assertEqual(self.devices(), before + 1)
        import struct
        await phone.socket.send_bytes(bytes([1, 1]) + struct.pack(">B?HH", 0, True, 1000, 1000))
        await phone.socket.send_bytes(bytes([1, 1]) + struct.pack(">B?HH", 0, False, 0, 0))
        await phone.close()
        await asyncio.sleep(0.5)
        self.assertEqual(self.devices(), before)

    async def test_held_modifier_is_released_when_the_phone_goes(self):
        if not os.access("/dev/uinput", os.W_OK):
            self.skipTest("/dev/uinput is not writable")
        import evdev

        def keyboards():
            return [evdev.InputDevice(path) for path in evdev.list_devices() if evdev.InputDevice(path).name == "pshell phone keyboard"]

        before = len(keyboards())
        phone = await self.paired_phone()
        await phone.socket.send_bytes(bytes([3, 0, 1]))  # Super down
        await asyncio.sleep(0.4)
        mine = keyboards()
        self.assertEqual(len(mine), before + 1)
        self.assertTrue(any(evdev.ecodes.KEY_LEFTMETA in device.active_keys() for device in mine))
        await phone.close()
        await asyncio.sleep(0.5)
        self.assertEqual(len(keyboards()), before)

    def test_relative_frames_scroll_in_fine_steps_and_whole_notches(self):
        import struct
        from pshell_phone.features import input as pad

        events, left = pad.relative_events(struct.pack(">hhhh", 5, -3, 0, 0), [0, 0])
        self.assertEqual(events, [("REL_X", 5), ("REL_Y", -3)])
        self.assertEqual(left, [0, 0])
        events, left = pad.relative_events(struct.pack(">hhhh", 0, 0, 90, 0), left)
        self.assertNotIn("REL_WHEEL", [name for name, _ in events])
        events, left = pad.relative_events(struct.pack(">hhhh", 0, 0, 60, -30), left)
        self.assertIn(("REL_WHEEL", 1), events)
        self.assertEqual(left, [30, -30])
        if pad.HI_RES:
            self.assertIn(("REL_WHEEL_HI_RES", 60), events)
            self.assertIn(("REL_HWHEEL_HI_RES", -30), events)
        # turning back starts the count afresh
        events, left = pad.relative_events(struct.pack(">hhhh", 0, 0, -100, 0), left)
        self.assertEqual(left[0], -100)
        self.assertEqual(pad.relative_events(b"\x00\x01", [7, 7]), ([], [7, 7]))

    async def test_open_says_relative_and_moves_the_buttons_mouse(self):
        if not os.access("/dev/uinput", os.W_OK):
            self.skipTest("/dev/uinput is not writable")
        import struct
        import evdev

        phone = await self.paired_phone()
        # the live daemon may have one of the same name: only the one made now
        before = set(evdev.list_devices())
        answer = await phone.call("touchpad", "open")
        self.assertTrue(answer["data"]["relative"], answer)
        await asyncio.sleep(0.2)
        mice = [evdev.InputDevice(path) for path in set(evdev.list_devices()) - before if evdev.InputDevice(path).name == "pshell phone buttons"]
        mouse = mice[-1]
        mouse.grab()
        try:
            await phone.socket.send_bytes(bytes([4]) + struct.pack(">hhhh", 7, -2, 120, 0))
            await asyncio.sleep(0.3)
            seen = []
            while (event := mouse.read_one()) is not None:
                if event.type == evdev.ecodes.EV_REL:
                    seen.append((event.code, event.value))
            self.assertIn((evdev.ecodes.REL_X, 7), seen)
            self.assertIn((evdev.ecodes.REL_Y, -2), seen)
            self.assertIn((evdev.ecodes.REL_WHEEL, 1), seen)
        finally:
            mouse.ungrab()
            await phone.close()

    async def test_unknown_key_is_refused(self):
        phone = await self.paired_phone()
        self.assertEqual((await phone.call("keyboard", "key", {"key": "; rm -rf"}))["error"]["code"], "unknown-key")


class Sharing(DaemonTest):
    plugins = {"phone": True, "phone-files": True, "phone-commands": True, "phone-handoff": True}

    async def asyncSetUp(self):
        await super().asyncSetUp()
        (self.tmp / "config" / "pshell").mkdir(parents=True, exist_ok=True)

    async def test_upload_lands_in_downloads_under_a_free_name(self):
        phone = await self.paired_phone()
        pc = json.loads(phone.pc.read_text())
        results = []
        for _ in range(2):
            async with phone.session.put(f"https://{pc['host']}:{pc['port']}/upload/..%2Fnote.txt", data=b"hello", ssl=phone.context()) as response:
                self.assertEqual(response.status, 200)
                results.append((await response.json())["path"])
        self.assertNotEqual(results[0], results[1])
        for path in results:
            self.assertEqual(Path(path).read_bytes(), b"hello")
            self.assertNotIn("..", Path(path).name)
            Path(path).unlink()

    async def test_send_skips_a_phone_app_that_does_not_receive_files(self):
        # one phone, two apps on the link: the first knows no phone.files
        base = await self.paired_phone("base")
        older = await self.paired_phone("older")
        source = self.tmp / "send me.txt"
        source.write_text("x")
        cli = await self.local()
        sending = asyncio.get_running_loop().create_task(cli.call("files", "send", {"paths": [str(source)]}, timeout=15))
        # whichever is asked first does not know it, the other one takes it
        getters = {asyncio.ensure_future(phone.calls.get()): phone for phone in (base, older)}
        done, rest = await asyncio.wait(getters, timeout=5, return_when=asyncio.FIRST_COMPLETED)
        task = done.pop()
        first, first_call = getters[task], task.result()
        second = older if first is base else base
        for pending in rest:
            pending.cancel()
        for phone, answer in ((first, None), (second, {"accepted": True})):
            call = first_call if phone is first else await asyncio.wait_for(phone.calls.get(), 5)
            self.assertEqual((call["topic"], call["action"]), ("phone.files", "receive"))
            # names this PC: a phone linked to several fetches it here, not from the one in front
            self.assertRegex(call["args"]["url"], r"^https://[0-9a-f]{16}\.pc\.pshell/blob/[0-9a-f]+$")
            reply = {"type": "result", "id": call["id"], "ok": answer is not None}
            reply.update({"data": answer} if answer else {"error": {"code": "unknown-action", "message": ""}})
            await phone.send(reply)
        self.assertEqual((await sending)["data"], {"sent": 1})

    async def test_upload_by_ticket_lands_in_its_folder_once(self):
        phone = await self.paired_phone()
        pc = json.loads(phone.pc.read_text())
        cli = await self.local()
        folder = self.tmp / "imports" / "2026"
        ticket = (await cli.call("files", "ticket", {"folder": str(folder)}))["data"]["ticket"]
        paths = []
        for _ in range(2):
            async with phone.session.put(f"https://{pc['host']}:{pc['port']}/upload/IMG_1.jpg?ticket={ticket}", data=b"picture", ssl=phone.context()) as response:
                self.assertEqual(response.status, 200)
                paths.append((await response.json())["path"])
        # the same file twice is kept once
        self.assertEqual(paths[0], paths[1])
        self.assertEqual(Path(paths[0]).parent, folder)
        self.assertEqual(sorted(p.name for p in folder.iterdir()), ["IMG_1.jpg"])
        async with phone.session.put(f"https://{pc['host']}:{pc['port']}/upload/x.jpg?ticket=wrong", data=b"x", ssl=phone.context()) as response:
            self.assertEqual(response.status, 403)

    async def test_upload_needs_a_paired_phone(self):
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
        context.check_hostname = False
        context.verify_mode = ssl.CERT_NONE
        async with aiohttp.ClientSession() as session:
            async with session.put(f"https://127.0.0.1:{self.port}/upload/x.txt", data=b"x", ssl=context) as response:
                self.assertEqual(response.status, 403)

    async def test_command_runs_with_its_fields(self):
        commands = self.tmp / "config" / "pshell" / "commands.json"
        commands.write_text(json.dumps({"tiles": [{"id": "echo", "label": "Echo", "command": "printf '%s' \"$PSHELL_WORD\"", "output": True, "fields": [{"id": "WORD", "label": "Word"}]}]}))
        phone = await self.paired_phone()
        await phone.sub("commands")
        await phone.wait_state("commands", where=lambda data: any(t["id"] == "echo" for t in data["tiles"]))
        answer = await phone.call("commands", "run", {"id": "echo", "values": {"WORD": "it's; fine"}})
        self.assertEqual(answer["data"], {"code": 0, "output": "it's; fine"})
        self.assertEqual((await phone.call("commands", "run", {"id": "nope"}))["error"]["code"], "unknown-command")

    async def test_link_must_be_a_link(self):
        phone = await self.paired_phone()
        self.assertEqual((await phone.call("handoff", "open", {"url": "file:///etc/passwd"}))["error"]["code"], "bad-url")
        self.assertEqual((await phone.call("handoff", "open", {"url": "; rm -rf ~"}))["error"]["code"], "bad-url")


class FilesApp(DaemonTest):
    """What the Files app reaches: the shell's library, downloads and torrents."""

    plugins = {"phone": True, "filemanager": True, "phone-files": True, "downloads": True, "torrents": True}

    async def test_a_read_file_comes_as_a_blob(self):
        shell = await self.local("shell")
        phone = await self.paired_phone()
        picture = self.tmp / "alps-01.jpg"
        picture.write_bytes(b"jpeg bytes")
        pending = asyncio.get_running_loop().create_task(phone.call("library", "read", {"path": str(picture)}))
        call = await asyncio.wait_for(shell.calls.get(), 5)
        self.assertEqual((call["topic"], call["action"]), ("library", "read"))
        await shell.send({"type": "result", "id": call["id"], "ok": True, "data": {"url": {"$blob": str(picture)}, "name": picture.name, "size": 10, "mime": "image/jpeg"}})
        answer = await pending
        self.assertTrue(answer["data"]["url"].startswith("/blob/"), answer)
        self.assertEqual(await phone.get(answer["data"]["url"]), (200, b"jpeg bytes"))

    async def test_torrents_reach_the_phone(self):
        shell = await self.local("shell")
        phone = await self.paired_phone()
        await phone.sub("torrents")
        await shell.until(lambda: "torrents" in shell.want)
        await shell.send({"type": "state", "topic": "torrents", "data": {"connected": True, "down": 5, "up": 1, "torrents": []}})
        self.assertEqual((await phone.wait_state("torrents"))["down"], 5)
        pending = asyncio.get_running_loop().create_task(phone.call("torrents", "add", {"uri": "magnet:?xt=urn:btih:9f3c"}))
        call = await asyncio.wait_for(shell.calls.get(), 5)
        self.assertEqual((call["topic"], call["action"], call["args"]["uri"]), ("torrents", "add", "magnet:?xt=urn:btih:9f3c"))
        await shell.send({"type": "result", "id": call["id"], "ok": True, "data": {"hash": "9f3c", "name": "x"}})
        self.assertEqual((await pending)["data"]["hash"], "9f3c")

    async def test_an_upload_with_a_ticket_lands_in_its_folder(self):
        cli = await self.local()
        phone = await self.paired_phone()
        folder = self.tmp / "Pictures" / "Phone"
        ticket = (await cli.call("files", "ticket", {"folder": str(folder)}))["data"]["ticket"]
        async with phone.session.put(f"https://127.0.0.1:{self.port}/upload/IMG_1.jpg?ticket={ticket}", data=b"photo", ssl=phone.context()) as response:
            self.assertEqual(response.status, 200)
        self.assertEqual((folder / "IMG_1.jpg").read_bytes(), b"photo")


class TorrentsOff(DaemonTest):
    plugins = {"phone": True, "torrents": False}

    async def test_torrents_need_their_plugin(self):
        phone = await self.paired_phone()
        self.assertEqual((await phone.call("torrents", "pause", {"hash": "x"}))["error"]["code"], "plugin-off")


class Trust(DaemonTest):
    plugins = {"phone": True, "phone-fs": True, "phone-unlock": True, "lock-screen": True}

    async def test_files_stay_inside_the_shared_folder(self):
        phone = await self.paired_phone()
        listing = await phone.call("fs", "list", {"path": ""})
        self.assertTrue(listing["ok"], listing)
        for path in ("..", "../..", "/etc", "a/../../.."):
            answer = await phone.call("fs", "list", {"path": path})
            # "/etc" is read as "etc" below the root: gone, not outside
            self.assertIn(answer["error"]["code"], ("outside", "no-folder"), path)
        self.assertEqual((await phone.call("fs", "get", {"path": "../../etc/passwd"}))["error"]["code"], "outside")

    async def test_file_browsing_is_off_without_its_plugin(self):
        (self.tmp / "state" / "pshell" / "plugins.json").write_text(json.dumps({"phone": True, "phone-fs": False}))
        phone = await self.paired_phone()
        await asyncio.sleep(1.2)
        self.assertEqual((await phone.call("fs", "list", {"path": ""}))["error"]["code"], "plugin-off")

    async def test_unlock_needs_enrolment_and_the_right_signature(self):
        from cryptography.hazmat.primitives import hashes, serialization
        from cryptography.hazmat.primitives.asymmetric import ec
        import base64

        shell = await self.local("shell")
        phone = await self.paired_phone()
        self.assertEqual((await phone.call("unlock", "challenge"))["error"]["code"], "not-enrolled")

        key = ec.generate_private_key(ec.SECP256R1())
        public = base64.b64encode(key.public_key().public_bytes(serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo)).decode()

        async def shell_answers(accept):
            while True:
                call = await shell.calls.get()
                if call["action"] == "confirm":
                    await shell.send({"type": "result", "id": call["id"], "ok": True, "data": {"accepted": accept}})
                    return
                if call["action"] == "unlock":
                    self.assertNotIn("device", call)  # from the daemon, not relayed from a phone
                    await shell.send({"type": "result", "id": call["id"], "ok": True, "data": {}})
                    return call

        # refused on the PC: not enrolled
        refusing = asyncio.get_running_loop().create_task(shell_answers(False))
        self.assertEqual((await phone.call("unlock", "enroll", {"key": public}))["error"]["code"], "denied")
        await refusing
        accepting = asyncio.get_running_loop().create_task(shell_answers(True))
        self.assertTrue((await phone.call("unlock", "enroll", {"key": public}))["ok"])
        await accepting

        # a signature of somebody else's key does not unlock
        nonce = base64.b64decode((await phone.call("unlock", "challenge"))["data"]["nonce"])
        forged = ec.generate_private_key(ec.SECP256R1()).sign(nonce, ec.ECDSA(hashes.SHA256()))
        self.assertEqual((await phone.call("unlock", "answer", {"signature": base64.b64encode(forged).decode()}))["error"]["code"], "bad-signature")
        # and the challenge is spent: the right key needs a new one
        good = key.sign(nonce, ec.ECDSA(hashes.SHA256()))
        self.assertEqual((await phone.call("unlock", "answer", {"signature": base64.b64encode(good).decode()}))["error"]["code"], "no-challenge")

        nonce = base64.b64decode((await phone.call("unlock", "challenge"))["data"]["nonce"])
        unlocking = asyncio.get_running_loop().create_task(shell_answers(True))
        answer = await phone.call("unlock", "answer", {"signature": base64.b64encode(key.sign(nonce, ec.ECDSA(hashes.SHA256()))).decode()})
        self.assertEqual(answer["data"], {"unlocked": True})
        self.assertEqual((await unlocking)["action"], "unlock")

    async def test_unlock_status_and_forget(self):
        from cryptography.hazmat.primitives import serialization
        from cryptography.hazmat.primitives.asymmetric import ec
        import base64

        shell = await self.local("shell")
        phone = await self.paired_phone()
        self.assertEqual((await phone.call("unlock", "status"))["data"]["enrolled"], False)
        key = ec.generate_private_key(ec.SECP256R1())
        public = base64.b64encode(key.public_key().public_bytes(serialization.Encoding.DER, serialization.PublicFormat.SubjectPublicKeyInfo)).decode()

        async def accept():
            call = await asyncio.wait_for(shell.calls.get(), 5)
            await shell.send({"type": "result", "id": call["id"], "ok": True, "data": {"accepted": True}})

        accepting = asyncio.get_running_loop().create_task(accept())
        self.assertTrue((await phone.call("unlock", "enroll", {"key": public}))["ok"])
        await accepting
        # the phone sees that its own key is the one set up here
        status = (await phone.call("unlock", "status"))["data"]
        self.assertEqual((status["enrolled"], status["key"]), (True, public))
        # Remove on the phone: the PC forgets the key, and the key unlocks nothing any more
        self.assertTrue((await phone.call("unlock", "forget"))["ok"])
        self.assertEqual((await phone.call("unlock", "status"))["data"]["enrolled"], False)
        self.assertEqual((await phone.call("unlock", "challenge"))["error"]["code"], "not-enrolled")
        # forgetting twice is no error
        self.assertTrue((await phone.call("unlock", "forget"))["ok"])

    async def test_phone_cannot_tell_the_shell_to_unlock(self):
        shell = await self.local("shell")
        phone = await self.paired_phone()
        pending = asyncio.get_running_loop().create_task(phone.call("session", "unlock"))
        call = await asyncio.wait_for(shell.calls.get(), 5)
        # the shell sees who asked, and refuses a phone (core/phone/SessionTopic.qml)
        self.assertTrue(call["device"])
        await shell.send({"type": "result", "id": call["id"], "ok": False, "error": {"code": "failed", "message": "Not allowed"}})
        self.assertFalse((await pending)["ok"])


class MutedApps(DaemonTest):
    plugins = {"phone": True, "phone-notifications": True}

    async def test_the_phones_muted_apps_reach_the_shell_and_the_shell_changes_them(self):
        shell = await self.local("shell")
        await shell.send({"type": "sub", "topics": ["phone.apps"]})
        phone = await self.paired_phone()
        # the phone keeps the list (netcore phone/MutedApps.kt), the PC follows it (core/services/PhoneApps.qml)
        await phone.send({"type": "state", "topic": "phone.apps", "data": {"muted": ["com.whatsapp"], "names": {"com.whatsapp": "WhatsApp"}}})
        await shell.until(lambda: shell.state.get("phone.apps", {}).get("muted") == ["com.whatsapp"])
        pending = asyncio.get_running_loop().create_task(shell.call("phone.apps", "mute", {"package": "com.paypal", "on": True}))
        call = await asyncio.wait_for(phone.calls.get(), 5)
        self.assertEqual((call["topic"], call["action"], call["args"]), ("phone.apps", "mute", {"package": "com.paypal", "on": True}))
        await phone.send({"type": "result", "id": call["id"], "ok": True, "data": {"muted": ["com.paypal", "com.whatsapp"]}})
        self.assertTrue((await pending)["ok"])


class ClipboardHistory(DaemonTest):
    plugins = {"phone": True, "phone-clipboard": True, "clipboard": True}

    async def test_history_says_when(self):
        folder = self.tmp / "cache" / "pshell" / "clipboard"
        (folder / "items").mkdir(parents=True)
        (folder / "items" / "7.txt").write_text("git rebase -i origin/main")
        (folder / "index.json").write_text(json.dumps([
            {"id": 7, "file": "7.txt", "mime": "text/plain", "kind": "text", "preview": "git rebase -i origin/main", "time": 1765350000.5},
            {"id": 6, "file": "6.png", "mime": "image/png", "kind": "image", "preview": "", "time": 1765349000},
        ]))
        phone = await self.paired_phone()
        answer = await phone.call("clipboard", "history")
        self.assertTrue(answer["ok"], answer)
        entries = answer["data"]["entries"]
        self.assertEqual(entries[0], {"id": "7", "preview": "git rebase -i origin/main", "binary": False, "time": 1765350000.5})
        self.assertEqual((entries[1]["binary"], entries[1]["preview"]), (True, ""))
        self.assertEqual((await phone.call("clipboard", "entry", {"id": "7"}))["data"]["text"], "git rebase -i origin/main")


class OtherPCs(DaemonTest):
    """Two daemons, a PC and a laptop, paired with each other."""

    plugins = {"phone": True, "pc-link": True, "pc-fs": True}

    async def asyncSetUp(self):
        await super().asyncSetUp()
        self.laptop_dir = self.tmp / "laptop"
        (self.laptop_dir / "bin").mkdir(parents=True)
        (self.laptop_dir / "home").mkdir()
        # what the laptop's clipboard and browser are told lands in a file
        for tool in ("wl-copy", "xdg-open"):
            script = self.laptop_dir / "bin" / tool
            script.write_text(f"#!/bin/sh\n{{ echo \"$@\"; cat; }} >> {self.laptop_dir / tool}.log\n" if tool == "wl-copy" else f"#!/bin/sh\necho \"$@\" >> {self.laptop_dir / tool}.log\n")
            script.chmod(0o755)
        self.laptop_port, _env, self.laptop_socket = await self.start_daemon(self.laptop_dir, self.laptop_plugins())

    def laptop_plugins(self):
        return self.plugins

    async def pair(self):
        # as the shells: they hear the events
        pc = await self.local("shell")
        laptop = await self.local("shell", path=self.laptop_socket)
        for side in (pc, laptop):
            await side.send({"type": "sub", "topics": ["pcs"]})
        code = (await laptop.call("pairing", "start"))["data"]["code"]
        answer = await pc.call("pcs", "pair", {"code": code.lower().replace("-", " "), "address": f"127.0.0.1:{self.laptop_port}"}, timeout=20)
        self.assertTrue(answer["ok"], answer)
        linked = lambda side: lambda: any(d["connected"] for d in side.state.get("pcs", {}).get("devices", []))
        await pc.until(linked(pc), 10)
        await laptop.until(linked(laptop), 25)
        return pc, laptop

    async def test_pair_by_code_and_link_both_ways(self):
        pc, laptop = await self.pair()
        self.assertEqual(len(pc.state["pcs"]["devices"]), 1)
        self.assertTrue(laptop.state["pcs"]["devices"][0]["incoming"])
        # the phones' list knows nothing of them
        await pc.send({"type": "sub", "topics": ["devices"]})
        await pc.until(lambda: "devices" in pc.state)
        self.assertEqual(pc.state["devices"], [])

    async def test_wrong_code_is_refused_and_the_right_one_still_works(self):
        pc = await self.local()
        laptop = await self.local(path=self.laptop_socket)
        code = (await laptop.call("pairing", "start"))["data"]["code"]
        wrong = "22222-22222" if code != "22222-22222" else "33333-33333"
        answer = await pc.call("pcs", "pair", {"code": wrong, "address": f"127.0.0.1:{self.laptop_port}"}, timeout=20)
        self.assertEqual(answer["error"]["code"], "wrong-code")
        answer = await pc.call("pcs", "pair", {"code": code, "address": f"127.0.0.1:{self.laptop_port}"}, timeout=20)
        self.assertTrue(answer["ok"], answer)

    async def test_a_link_naming_another_certificate_is_refused(self):
        pc = await self.local()
        laptop = await self.local(path=self.laptop_socket)
        uri = (await laptop.call("pairing", "start"))["data"]["uri"]
        import re
        forged = re.sub(r"f=[0-9a-f]{64}", "f=" + "0" * 64, uri)
        forged = re.sub(r"a=[^&]*", "a=127.0.0.1", forged)
        answer = await pc.call("pcs", "pair", {"link": forged}, timeout=20)
        self.assertEqual(answer["error"]["code"], "forged")
        # the link as it is works
        answer = await pc.call("pcs", "pair", {"link": re.sub(r"a=[^&]*", "a=127.0.0.1", uri)}, timeout=20)
        self.assertTrue(answer["ok"], answer)

    async def wait_event(self, side, name, timeout=15):
        while True:
            event = await asyncio.wait_for(side.events.get(), timeout)
            if event["topic"] == "pcs" and event["name"] == name:
                return event["data"]

    async def test_files_and_folders_go_over(self):
        pc, laptop = await self.pair()
        laptop_id = pc.state["pcs"]["devices"][0]["id"]
        source = self.tmp / "source"
        (source / "Photos" / "2026").mkdir(parents=True)
        (source / "Photos" / "a.jpg").write_bytes(b"a" * 1000)
        (source / "Photos" / "2026" / "b.jpg").write_bytes(os.urandom(700_000))
        (source / "note.txt").write_text("hello")
        answer = await pc.call("pcs", "send", {"id": laptop_id[:12], "paths": [str(source / "Photos"), str(source / "note.txt")]})
        self.assertEqual(answer["data"]["count"], 3, answer)
        sent = await self.wait_event(pc, "sent")
        self.assertEqual(sent["files"], 3)
        received = await self.wait_event(laptop, "received")
        landed = self.laptop_dir / "downloads"
        self.assertEqual(sorted(Path(p).name for p in received["paths"]), ["Photos", "note.txt"])
        self.assertEqual((landed / "Photos" / "2026" / "b.jpg").read_bytes(), (source / "Photos" / "2026" / "b.jpg").read_bytes())
        self.assertEqual((landed / "note.txt").read_text(), "hello")
        # again: a folder of its own, nothing overwritten
        await pc.call("pcs", "send", {"id": laptop_id, "paths": [str(source / "Photos")]})
        await self.wait_event(laptop, "received")
        self.assertTrue((landed / "Photos (1)" / "a.jpg").is_file())
        self.assertEqual(list(landed.rglob("*.part")), [])

    async def test_the_phone_sees_transfers_and_sends(self):
        pc, laptop = await self.pair()
        phone = await self.paired_phone()
        await phone.sub("pcs")
        view = await phone.wait_state("pcs", where=lambda data: bool(data and data.get("devices")))
        self.assertTrue(view["name"])
        self.assertEqual(view["recent"], [])
        self.assertNotIn("cert", json.dumps(view))
        laptop_id = view["devices"][0]["id"]
        source = self.tmp / "phone-source"
        source.mkdir()
        (source / "scan.pdf").write_bytes(b"%PDF" * 100)
        answer = await phone.call("pcs", "send", {"id": laptop_id, "paths": [str(source / "scan.pdf")]})
        self.assertTrue(answer["ok"], answer)
        view = await phone.wait_state("pcs", where=lambda data: bool(data and data.get("recent")), timeout=15)
        entry = view["recent"][0]
        self.assertEqual((entry["direction"], entry["label"], entry["files"], entry["failed"]), ("out", "scan.pdf", 1, False))
        self.assertEqual(entry["id"], laptop_id)
        # kept over a restart
        kept = json.loads((self.tmp / "state" / "pshell" / "phone" / "pcs-recent.json").read_text())
        self.assertEqual(kept[0]["label"], "scan.pdf")
        # the laptop keeps it as come in, with where it landed
        await laptop.until(lambda: bool(laptop.state.get("pcs", {}).get("recent")), 10)
        landed = laptop.state["pcs"]["recent"][0]
        self.assertEqual((landed["direction"], landed["label"]), ("in", "scan.pdf"))
        self.assertTrue(landed["folder"])
        # pairing and the rest stay with the PC
        for action in ("pair", "remove", "text", "list", "fetch", "nas-token"):
            self.assertEqual((await phone.call("pcs", action, {"id": laptop_id}))["error"]["code"], "not-allowed", action)
        self.assertEqual((await phone.call("pcs", "cancel", {"transfer": "t999"}))["error"]["code"], "gone")

    async def test_links_and_text(self):
        pc, laptop = await self.pair()
        laptop_id = pc.state["pcs"]["devices"][0]["id"]
        self.assertTrue((await pc.call("pcs", "text", {"id": laptop_id, "text": "https://example.org/x"}))["data"]["opened"])
        self.assertTrue((await pc.call("pcs", "text", {"id": laptop_id, "text": "just some words"}))["data"]["copied"])
        copied = await self.wait_event(laptop, "copied")
        self.assertEqual(copied["text"], "just some words")
        await asyncio.sleep(0.3)
        self.assertIn("https://example.org/x", (self.laptop_dir / "xdg-open.log").read_text())
        self.assertIn("just some words", (self.laptop_dir / "wl-copy.log").read_text())

    async def test_shared_folder_of_the_other_pc(self):
        pc, laptop = await self.pair()
        laptop_id = pc.state["pcs"]["devices"][0]["id"]
        # it says it shares its files once its plugins came over the link
        await pc.until(lambda: pc.state["pcs"]["devices"][0]["files"])
        share = self.laptop_dir / "home"
        (share / "docs").mkdir(parents=True)
        (share / "docs" / "plan.md").write_text("plan")
        (share / "top.txt").write_text("top")
        # the laptop shares its home (the host profile's phone.files)
        listing = await pc.call("pcs", "list", {"id": laptop_id, "path": ""})
        self.assertTrue(listing["ok"], listing)
        self.assertEqual([e["name"] for e in listing["data"]["entries"]], ["docs", "top.txt"])
        target = self.tmp / "fetched"
        answer = await pc.call("pcs", "fetch", {"id": laptop_id, "paths": ["docs", "top.txt"], "folder": str(target)})
        self.assertTrue(answer["ok"], answer)
        fetched = await self.wait_event(pc, "fetched")
        self.assertEqual(fetched["files"], 2)
        self.assertEqual((target / "docs" / "plan.md").read_text(), "plan")
        self.assertEqual((target / "top.txt").read_text(), "top")
        # outside the shared folder: no
        answer = await pc.call("pcs", "list", {"id": laptop_id, "path": "/../../etc"})
        self.assertFalse(answer["ok"])

    async def test_removing_unpairs_both(self):
        pc, laptop = await self.pair()
        laptop_id = pc.state["pcs"]["devices"][0]["id"]
        self.assertTrue((await pc.call("pcs", "remove", {"id": laptop_id}))["ok"])
        await pc.until(lambda: pc.state["pcs"]["devices"] == [])
        await laptop.until(lambda: laptop.state["pcs"]["devices"] == [], 10)


class OtherPCsWithoutTheirFiles(OtherPCs):
    def laptop_plugins(self):
        return {"phone": True, "pc-link": True}

    async def test_shared_folder_of_the_other_pc(self):
        pc, laptop = await self.pair()
        laptop_id = pc.state["pcs"]["devices"][0]["id"]
        await asyncio.sleep(0.5)
        self.assertFalse(pc.state["pcs"]["devices"][0]["files"])
        answer = await pc.call("pcs", "list", {"id": laptop_id, "path": ""})
        self.assertEqual(answer["error"]["code"], "plugin-off")

    test_files_and_folders_go_over = None
    test_links_and_text = None
    test_removing_unpairs_both = None
    test_wrong_code_is_refused_and_the_right_one_still_works = None
    test_a_link_naming_another_certificate_is_refused = None
    test_pair_by_code_and_link_both_ways = None


class PluginsPerDevice(DaemonTest):
    """plugins list / set: the switches of this PC from the phone."""

    plugins = {"phone": True, "pc-link": False}

    def switches(self):
        return json.loads((self.tmp / "state" / "pshell" / "plugins.json").read_text())

    async def test_list_in_registry_order(self):
        phone = await self.paired_phone()
        data = (await phone.call("plugins", "list"))["data"]
        registry = json.loads((ROOT / "core" / "plugins.json").read_text())
        self.assertEqual([p["id"] for p in data["plugins"]], [p["id"] for p in registry])
        self.assertEqual(data["categories"][0], registry[0]["category"])
        self.assertTrue(data["host"])
        mouse = next(p for p in data["plugins"] if p["id"] == "pc-mouse")
        self.assertEqual((mouse["requires"], mouse["on"], mouse["missing"]), (["pc-link"], False, ["Other PCs"]))
        link = next(p for p in data["plugins"] if p["id"] == "pc-link")
        self.assertEqual((link["wanted"], link["switched"]), (False, True))
        self.assertEqual(next(p for p in data["plugins"] if p["id"] == "hook-sddm")["group"], "Theme hooks")

    async def test_set_writes_like_the_shell_and_pulls_requirements_in(self):
        phone = await self.paired_phone()
        data = (await phone.call("plugins", "set", {"id": "pc-mouse", "on": True}))["data"]
        self.assertTrue(next(p for p in data["plugins"] if p["id"] == "pc-mouse")["on"])
        # pc-link is on again; equal to its fallback, its switch is dropped
        self.assertNotIn("pc-link", self.switches())
        self.assertTrue((self.tmp / "state" / "pshell" / "plugins.json").read_text().startswith("{\n\t"))
        self.assertTrue((self.tmp / "state" / "pshell" / "plugins.json").read_text().endswith("}\n"))
        await phone.call("plugins", "set", {"id": "phone-terminal", "on": False})
        self.assertIs(self.switches()["phone-terminal"], False)
        await phone.call("plugins", "set", {"id": "phone-terminal", "on": True})
        self.assertNotIn("phone-terminal", self.switches())
        self.assertEqual((await phone.call("plugins", "set", {"id": "nonsense", "on": True}))["error"]["code"], "unknown-plugin")

    async def test_the_phone_cannot_switch_itself_off(self):
        phone = await self.paired_phone()
        self.assertEqual((await phone.call("plugins", "set", {"id": "phone", "on": False}))["error"]["code"], "not-here")
        self.assertIs(self.switches()["phone"], True)


class WhatAnotherPCMayDo(DaemonTest):
    """A paired PC is the other end of a transfer, not a remote control."""

    plugins = {"phone": True, "pc-link": True, "phone-fs": True, "phone-files": True, "phone-clipboard": True}

    async def paired_pc(self):
        # a fake PC: a phone that says it is one, with a proof of the code
        import hashlib
        import hmac
        cli = await self.local()
        code = (await cli.call("pairing", "start"))["data"]["code"]
        phone = self.phone("laptop")
        mine = hashlib.sha256(ssl.PEM_cert_to_DER_cert(phone.cert.read_text())).hexdigest()
        theirs = hashlib.sha256(ssl.PEM_cert_to_DER_cert((self.tmp / "state" / "pshell" / "phone" / "cert.pem").read_text())).hexdigest()
        normal = code.replace("-", "")
        proof = hmac.new(normal.encode(), f"pshell-pc|{theirs}|{mine}".encode(), hashlib.sha256).hexdigest()
        context = ssl.SSLContext(ssl.PROTOCOL_TLS_CLIENT)
        context.check_hostname = False
        context.verify_mode = ssl.CERT_NONE
        async with aiohttp.ClientSession() as session:
            body = {"kind": "pc", "cert": phone.cert.read_text(), "name": "laptop", "proof": proof, "port": 1}
            async with session.post(f"https://127.0.0.1:{self.port}/pair", json=body, ssl=context) as response:
                self.assertEqual(response.status, 200)
                answer = await response.json()
        back = hmac.new(normal.encode(), f"pshell-pc-back|{mine}|{theirs}".encode(), hashlib.sha256).hexdigest()
        self.assertEqual(answer["proof"], back)
        (phone.dir / "pc.json").write_text(json.dumps({"host": "127.0.0.1", "port": self.port, "fingerprint": theirs, "cert": answer["cert"]}))
        await phone.connect()
        return phone

    async def test_plugins_are_not_switched_from_another_pc(self):
        laptop = await self.paired_pc()
        for action in ("list", "set"):
            self.assertEqual((await laptop.call("plugins", action, {"id": "pc-fs", "on": True}))["error"]["code"], "not-allowed")

    async def test_only_its_own_topics(self):
        laptop = await self.paired_pc()
        self.assertTrue((await laptop.call("link", "ping"))["ok"])
        for topic, action in (("fs", "list"), ("clipboard", "set"), ("pairing", "start"), ("pcs", "send"), ("session", "lock"), ("commands", "run")):
            answer = await laptop.call(topic, action, {})
            self.assertFalse(answer["ok"], (topic, answer))
        await laptop.sub("theme", "devices", "clipboard", "plugins")
        await laptop.wait_state("plugins")
        await asyncio.sleep(0.2)
        for topic in ("theme", "devices", "clipboard"):
            self.assertNotIn(topic, laptop.state)

    async def test_not_the_phone_paths(self):
        laptop = await self.paired_pc()
        async with laptop.session.put(f"https://127.0.0.1:{self.port}/upload/x.txt", data=b"x", ssl=laptop.context()) as response:
            self.assertEqual(response.status, 403)
        self.assertEqual((await laptop.get("/stream/screen"))[0], 403)


class MouseAcross(OtherPCs):
    """The PC's mouse goes to the laptop over an edge and comes back."""

    plugins = {"phone": True, "pc-link": True, "pc-mouse": True}

    test_files_and_folders_go_over = None
    test_links_and_text = None
    test_removing_unpairs_both = None
    test_wrong_code_is_refused_and_the_right_one_still_works = None
    test_a_link_naming_another_certificate_is_refused = None
    test_pair_by_code_and_link_both_ways = None
    test_shared_folder_of_the_other_pc = None

    async def ready(self, keyboard=False):
        pc, laptop = await self.pair()
        self.cli_pc = await self.local()
        self.cli_laptop = await self.local(path=self.laptop_socket)
        laptop_id = pc.state["pcs"]["devices"][0]["id"]
        await pc.send({"type": "sub", "topics": ["kvm"]})
        await laptop.send({"type": "sub", "topics": ["kvm"]})
        answer = await pc.call("kvm", "set", {"edges": [{"output": "OUT-1", "side": "right", "pc": laptop_id}], "hold": 200, "keyboard": keyboard})
        self.assertTrue(answer["ok"], answer)
        await pc.until(lambda: pc.state.get("kvm", {}).get("strips"))
        return pc, laptop

    async def push(self, cli, dx, times=8, gap=0.05):
        for _ in range(times):
            await cli.call("kvm", "fake", {"device": "mouse", "frames": [[[2, 0, dx]]]})
            await asyncio.sleep(gap)

    async def log(self, cli):
        return (await cli.call("kvm", "log"))["data"]

    async def test_over_the_edge_and_back(self):
        pc, laptop = await self.ready()
        # on the strip, but not pushing long enough: nothing
        await pc.call("kvm", "edge", {"output": "OUT-1", "side": "right", "pos": 0.3, "inside": True})
        await self.push(self.cli_pc, 5, times=2)
        await asyncio.sleep(0.3)
        self.assertEqual(pc.state["kvm"]["mode"], "local")
        # pushing in the other direction: nothing either
        await self.push(self.cli_pc, -5)
        self.assertEqual(pc.state["kvm"]["mode"], "local")
        await self.push(self.cli_pc, 5)
        await pc.until(lambda: pc.state["kvm"]["mode"] == "away")
        await laptop.until(lambda: laptop.state["kvm"]["mode"] == "guest")
        log = await self.log(self.cli_laptop)
        # there, the pointer starts at the facing edge, at the same height
        self.assertEqual(log["warps"], [["OUT-1", "left", 0.3]])
        self.assertTrue((await self.log(self.cli_pc))["grabbed"]["mouse"])
        # what the mouse does arrives there
        await self.cli_pc.call("kvm", "fake", {"device": "mouse", "frames": [[[2, 0, 7], [2, 1, -2]], [[1, 272, 1]], [[1, 272, 0]]]})
        await asyncio.sleep(0.3)
        frames = list((await self.log(self.cli_laptop))["clones"].values())[0][0]
        self.assertIn([[2, 0, 7], [2, 1, -2]], frames)
        self.assertIn([[1, 272, 1]], frames)
        # its strip is the way back: pushing left there
        self.assertEqual(laptop.state["kvm"]["strips"][0]["side"], "left")
        await laptop.call("kvm", "edge", {"output": "OUT-1", "side": "left", "pos": 0.6, "inside": True})
        # the laptop's own time to hold (400 ms by default)
        await self.push(self.cli_pc, -5, times=14)
        await pc.until(lambda: pc.state["kvm"]["mode"] == "local")
        await laptop.until(lambda: laptop.state["kvm"]["mode"] == "local")
        log = await self.log(self.cli_pc)
        self.assertFalse(log["grabbed"]["mouse"])
        self.assertEqual(log["warps"], [["OUT-1", "right", 0.6]])

    async def test_a_held_button_does_not_go_over(self):
        pc, laptop = await self.ready()
        await pc.call("kvm", "edge", {"output": "OUT-1", "side": "right", "pos": 0.5, "inside": True})
        await self.cli_pc.call("kvm", "fake", {"device": "mouse", "frames": [[[1, 272, 1]]]})
        await self.push(self.cli_pc, 5)
        await asyncio.sleep(0.2)
        self.assertEqual(pc.state["kvm"]["mode"], "local")
        await self.cli_pc.call("kvm", "fake", {"device": "mouse", "frames": [[[1, 272, 0]]]})
        await self.push(self.cli_pc, 5)
        await pc.until(lambda: pc.state["kvm"]["mode"] == "away")

    async def test_keyboard_goes_along_and_ctrl_alt_esc_brings_it_back(self):
        pc, laptop = await self.ready(keyboard=True)
        await pc.call("kvm", "edge", {"output": "OUT-1", "side": "right", "pos": 0.5, "inside": True})
        await self.push(self.cli_pc, 5)
        await laptop.until(lambda: laptop.state["kvm"]["mode"] == "guest")
        self.assertTrue((await self.log(self.cli_pc))["grabbed"]["keyboard"])
        # a key, and its repeats stay here (the laptop repeats by itself)
        await self.cli_pc.call("kvm", "fake", {"device": "keyboard", "frames": [[[1, 30, 1]], [[1, 30, 2]], [[1, 30, 0]]]})
        await asyncio.sleep(0.3)
        frames = list((await self.log(self.cli_laptop))["clones"].values())[0][1]
        self.assertEqual(frames, [[[1, 30, 1]], [[1, 30, 0]]])
        await self.cli_pc.call("kvm", "fake", {"device": "keyboard", "frames": [[[1, 29, 1]], [[1, 56, 1]], [[1, 1, 1]]]})
        await pc.until(lambda: pc.state["kvm"]["mode"] == "local")
        # Ctrl and Alt went down there and are let go when it leaves
        await laptop.until(lambda: laptop.state["kvm"]["mode"] == "local")
        await asyncio.sleep(0.2)
        frames = list((await self.log(self.cli_laptop))["clones"].values())[0][1]
        self.assertEqual(frames[-1], [[1, 29, 0], [1, 56, 0]])
        self.assertNotIn([[1, 1, 1]], frames)
        await self.cli_pc.call("kvm", "fake", {"device": "keyboard", "frames": [[[1, 29, 0]], [[1, 56, 0]], [[1, 1, 0]]]})

    async def test_reports_of_the_strip_at_once_make_one_jump(self):
        # the shell reports the strip every 80 ms while the pointer moves: each
        # report started a watcher of its own, every one of them jumped, and the
        # keyboard grabbed by all but the last stayed grabbed after coming back
        pc, laptop = await self.ready(keyboard=True)
        await asyncio.gather(*[pc.call("kvm", "edge", {"output": "OUT-1", "side": "right", "pos": 0.1 * i, "inside": True}) for i in range(10)])
        while not pc.events.empty():
            pc.events.get_nowait()
        await self.push(self.cli_pc, 5, times=12)
        await laptop.until(lambda: laptop.state["kvm"]["mode"] == "guest")
        await asyncio.sleep(0.5)
        aways = []
        while not pc.events.empty():
            event = pc.events.get_nowait()
            if event["topic"] == "kvm" and event["name"] == "away":
                aways.append(event)
        self.assertEqual(len(aways), 1)
        self.assertEqual(len((await self.log(self.cli_laptop))["warps"]), 1)
        await laptop.call("kvm", "home")
        await pc.until(lambda: pc.state["kvm"]["mode"] == "local")
        await asyncio.sleep(0.2)
        self.assertEqual((await self.log(self.cli_pc))["grabbed"], {"mouse": False, "keyboard": False})

    async def test_a_keyboard_held_by_another_goes_over_once_let_go(self):
        # multicursor grabs the keyboards while a window with text has the focus
        pc, laptop = await self.ready(keyboard=True)
        await self.cli_pc.call("kvm", "fake", {"device": "keyboard", "taken": True})
        await pc.call("kvm", "edge", {"output": "OUT-1", "side": "right", "pos": 0.5, "inside": True})
        await self.push(self.cli_pc, 5)
        await laptop.until(lambda: laptop.state["kvm"]["mode"] == "guest")
        # still taken: typed here, so nothing of it goes over
        await self.cli_pc.call("kvm", "fake", {"device": "keyboard", "frames": [[[1, 30, 1]], [[1, 30, 0]]]})
        await asyncio.sleep(0.3)
        self.assertEqual(list((await self.log(self.cli_laptop))["clones"].values())[0][1], [])
        # it lets go (the shell told it the mouse is away): from then on it goes over
        await self.cli_pc.call("kvm", "fake", {"device": "keyboard", "taken": False})
        await asyncio.sleep(0.4)
        self.assertTrue((await self.log(self.cli_pc))["grabbed"]["keyboard"])
        await self.cli_pc.call("kvm", "fake", {"device": "keyboard", "frames": [[[1, 31, 1]], [[1, 31, 0]]]})
        await asyncio.sleep(0.3)
        self.assertEqual(list((await self.log(self.cli_laptop))["clones"].values())[0][1], [[[1, 31, 1]], [[1, 31, 0]]])
        await laptop.call("kvm", "home")
        await pc.until(lambda: pc.state["kvm"]["mode"] == "local")

    async def test_asked_to_come_home(self):
        pc, laptop = await self.ready()
        await pc.call("kvm", "edge", {"output": "OUT-1", "side": "right", "pos": 0.5, "inside": True})
        await self.push(self.cli_pc, 5)
        await laptop.until(lambda: laptop.state["kvm"]["mode"] == "guest")
        # the laptop sends it back (its IPC call)
        await laptop.call("kvm", "home")
        await pc.until(lambda: pc.state["kvm"]["mode"] == "local")


class Nas(DaemonTest):
    """features/nas.py against a fake NAS: tokens minted once per device, for a
    phone and for a paired laptop."""

    plugins = {"phone": True, "pc-link": True, "nas": True}

    async def asyncSetUp(self):
        from aiohttp import web
        self.minted = []

        async def hello(_request):
            return web.json_response({"server_id": "srv-1", "name": "netcore", "version": "test", "auth": False})

        async def devices(request):
            if request.headers.get("Authorization") != "Bearer admin-token":
                return web.json_response({"error": "no", "code": "auth"}, status=401)
            body = await request.json()
            self.minted.append(body)
            return web.json_response({"id": f"d{len(self.minted)}", "token": f"tok-{len(self.minted)}", "name": body["name"], "kind": body["kind"]})

        app = web.Application()
        app.router.add_get("/api/hello", hello)
        app.router.add_post("/api/devices", devices)
        self.runner = web.AppRunner(app)
        await self.runner.setup()
        nas_port = free_port()
        await web.TCPSite(self.runner, "127.0.0.1", nas_port).start()
        self.nas_url = f"http://127.0.0.1:{nas_port}"
        # minting over HTTP (no scripts/nas/nas.py), "open" through a fake quickshell
        saved = os.environ.get("PSHELL_NAS_PY")
        os.environ["PSHELL_NAS_PY"] = ""
        try:
            self.tmp = Path(tempfile.mkdtemp(prefix="pshell-phone-test-"))
            self.closers, self.daemons = [], []
            for folder in (self.tmp, self.tmp / "laptop"):
                (folder / "bin").mkdir(parents=True)
                (folder / "home").mkdir()
                tool = folder / "bin" / "quickshell"
                tool.write_text(f"#!/bin/sh\necho \"$@\" >> {folder / 'quickshell.log'}\n")
                tool.chmod(0o755)
            self.port, self.env, self.socket_path = await self.start_daemon(self.tmp, self.plugins)
            self.laptop_port, _env, self.laptop_socket = await self.start_daemon(self.tmp / "laptop", self.plugins)
        finally:
            if saved is None:
                os.environ.pop("PSHELL_NAS_PY", None)
            else:
                os.environ["PSHELL_NAS_PY"] = saved
        (self.tmp / "state" / "pshell" / "nas.json").write_text(json.dumps({
            "token": "admin-token", "server_id": "srv-1", "addresses": {"home": self.nas_url, "vpn": "http://127.0.0.1:1"},
        }))

    async def asyncTearDown(self):
        await super().asyncTearDown()
        await self.runner.cleanup()

    pair = OtherPCs.pair

    async def test_phone_gets_its_token_once(self):
        phone = await self.paired_phone("A55")
        # connecting alone mints nothing
        await asyncio.sleep(0.5)
        self.assertEqual(self.minted, [])
        data = (await phone.call("nas", "token"))["data"]
        self.assertEqual(data["token"], "tok-1")
        self.assertEqual(data["server_id"], "srv-1")
        self.assertEqual(data["addresses"]["home"], self.nas_url)
        self.assertEqual(data["device"], "d1")
        self.assertEqual(self.minted, [{"name": "A55", "kind": "phone", "caps": ["files"]}])
        # asked again (a reconnect): the same token, nothing minted
        self.assertEqual((await phone.call("nas", "token"))["data"]["token"], "tok-1")
        self.assertEqual(len(self.minted), 1)
        # the NAS refused it: a fresh one
        self.assertEqual((await phone.call("nas", "token", {"fresh": True}))["data"]["token"], "tok-2")
        cache = self.tmp / "state" / "pshell" / "phone" / "nas.json"
        self.assertEqual(cache.stat().st_mode & 0o777, 0o600)
        # back again: handed the token it has, still nothing new
        again = await self.paired_phone("A55")
        event = await asyncio.wait_for(again.events.get(), 10)
        self.assertEqual((event["topic"], event["name"]), ("nas", "token"))
        self.assertEqual(len(self.minted), 2)

    async def test_open_on_the_pc(self):
        phone = await self.paired_phone()
        self.assertTrue((await phone.call("nas", "open", {"path": "/Songs/a b.mp3"}))["ok"])
        self.assertIn("nas open /Songs/a b.mp3", (self.tmp / "quickshell.log").read_text())
        self.assertFalse((await phone.call("nas", "open", {"path": "../etc"}))["ok"])

    async def test_backup_now_needs_the_nas_client(self):
        phone = await self.paired_phone("A55")
        answer = await phone.call("nas", "backup")
        self.assertFalse(answer["ok"])
        self.assertEqual(answer["error"]["code"], "unavailable", answer)

    async def test_laptop_asks_the_pc(self):
        _pc, laptop = await self.pair()
        answer = await laptop.call("pcs", "nas-token", {}, timeout=30)
        self.assertTrue(answer["ok"], answer)
        self.assertEqual(answer["data"]["token"], "tok-1")
        self.assertEqual(self.minted[0]["kind"], "laptop")
        # a phone may not ask for the laptop's way
        phone = await self.paired_phone()
        self.assertFalse((await phone.call("pc", "nas-token"))["ok"])


class PeersViaCore(DaemonTest):
    """features/peers.py: a phone that pshell-core lists for the same member
    connects without a code; removed in core, it is out here too."""

    async def test_a_phone_known_to_core_connects_without_pairing(self):
        import hashlib
        sys.path.insert(0, str(ROOT / "pcore" / "server" / "tests"))
        from common import Client as CoreClient, Core
        core = await Core().start()
        self.closers.append(core.stop)
        core.add_user("lu", "lu password 1", "admin")
        admin = CoreClient(core.base)
        self.closers.append(admin.close)
        await admin.login("lu", "lu password 1")
        _, pc = await admin.post("/api/devices", {"name": "pc", "kind": "pc", "scopes": {"nas": ["files"]}})
        _, handy = await admin.post("/api/devices", {"name": "handy", "kind": "phone", "scopes": {"nas": ["files"]}})
        (self.tmp / "state" / "pshell" / "nas.json").write_text(json.dumps({
            "device": pc["device"]["id"], "token": pc["token"], "server_id": "x",
            "addresses": {"home": core.base}, "core_url": core.base}))

        phone = self.phone("handy")
        as_phone = CoreClient(core.base)
        self.closers.append(as_phone.close)
        as_phone.headers = {"Authorization": f"Bearer {handy['token']}", "X-Pshell": "1"}
        pem = phone.cert.read_text()
        mine = hashlib.sha256(ssl.PEM_cert_to_DER_cert(pem)).hexdigest()
        status, _ = await as_phone.call("PUT", "/api/peers/self", {"cert": mine, "pem": pem, "port": 1, "addresses": []})
        self.assertEqual(status, 200)
        # a stranger's certificate under the phone's fingerprint is not taken
        _, other = await admin.post("/api/devices", {"name": "liar", "kind": "phone", "scopes": {"nas": ["files"]}})
        liar = CoreClient(core.base)
        self.closers.append(liar.close)
        liar.headers = {"Authorization": f"Bearer {other['token']}", "X-Pshell": "1"}
        await liar.call("PUT", "/api/peers/self", {"cert": "ab" * 32, "pem": pem, "port": 1, "addresses": []})

        cli = await self.local()
        result = (await cli.call("peers", "sync"))["data"]
        self.assertEqual(result["added"], [mine])
        _, peers = await as_phone.get("/api/peers")
        me = next(p for p in peers["peers"] if p["kind"] == "pc")
        daemon_pem = (self.tmp / "state" / "pshell" / "phone" / "cert.pem").read_text()
        self.assertEqual(me["cert"], hashlib.sha256(ssl.PEM_cert_to_DER_cert(daemon_pem)).hexdigest())
        (phone.dir / "pc.json").write_text(json.dumps({"host": "127.0.0.1", "port": self.port, "fingerprint": me["cert"], "cert": me["pem"]}))
        await phone.connect()
        self.assertEqual((await phone.call("link", "ping", {"echo": 1}))["data"]["echo"], 1)
        await phone.close()
        devices = json.loads((self.tmp / "state" / "pshell" / "phone" / "devices.json").read_text())
        mine_here = lambda: next(d for d in (devices["devices"] if isinstance(devices, dict) else devices) if d["id"] == mine)
        self.assertEqual(mine_here()["name"], "handy")     # core's name, not the one in its hello

        # renamed in the portal: renamed here on the next round
        await admin.call("PATCH", f"/api/devices/{handy['device']['id']}", {"name": "Handy neu"})
        await cli.call("peers", "sync")
        devices = json.loads((self.tmp / "state" / "pshell" / "phone" / "devices.json").read_text())
        self.assertEqual(mine_here()["name"], "Handy neu")

        # removed in the portal: gone here as well
        self.assertEqual((await admin.call("DELETE", f"/api/devices/{handy['device']['id']}"))[0], 200)
        result = (await cli.call("peers", "sync"))["data"]
        self.assertEqual(result["removed"], [mine])
        again = self.phone("handy")
        with self.assertRaises((aiohttp.ClientError, ssl.SSLError, ConnectionError, OSError)):
            await again.connect()


class StreamsPc(DaemonTest):
    """features/streams_pc.py against a stand-in streams daemon on its socket:
    the phone's requests go through, the answer is found among its events."""

    plugins = {"phone": True, "streams": True}

    async def asyncSetUp(self):
        await super().asyncSetUp()
        self.asked = []
        self.recap = self.tmp / "recap.mp4"
        self.recap.write_bytes(b"\0" * 64)

        async def serve(reader, writer):
            while line := await reader.readline():
                message = json.loads(line)
                self.asked.append(message)
                # somebody else's news first, as the daemon tells everybody
                writer.write(b'{"event": "state", "state": {}}\n')
                op = message["op"]
                if op == "askSeries":
                    reply = {"ok": False, "error": "That needs a question"}
                elif op == "phoneRecap":
                    reply = {"ok": True, "data": {"file": str(self.recap), "seconds": 100, "lines": []}}
                else:
                    reply = {"ok": True, "data": {"op": op}}
                writer.write((json.dumps({"rid": message["rid"], **reply}) + "\n").encode())
                await writer.drain()

        path = self.tmp / "run" / "pshell" / "streams.sock"
        self.server = await asyncio.start_unix_server(serve, str(path))
        self.closers.append(self.close_server)

    async def close_server(self):
        self.server.close()

    async def test_forwards_to_the_streams_daemon(self):
        phone = await self.paired_phone()
        answer = await phone.call("streams-pc", "resolve", {"video": "abc"})
        self.assertTrue(answer["ok"], answer)
        self.assertEqual(answer["data"], {"op": "phoneStreams"})
        self.assertEqual((self.asked[-1]["video"], self.asked[-1]["quality"]), ("abc", 1080))
        await phone.call("streams-pc", "play", {"video": "abc", "at": 61.5})
        self.assertEqual((self.asked[-1]["op"], self.asked[-1]["at"]), ("play", 61.5))
        await phone.call("streams-pc", "play", {"source": "tw:x"})
        self.assertEqual((self.asked[-1]["op"], self.asked[-1]["source"]), ("playLive", "tw:x"))
        await phone.call("streams-pc", "who", {"series": "s1", "video": "abc", "at": 30})
        self.assertEqual(self.asked[-1]["op"], "whoNow")
        # the daemon's error reaches the phone
        answer = await phone.call("streams-pc", "ask", {"series": "s1", "video": "abc", "question": "Who?"})
        self.assertEqual(answer["error"]["code"], "streams", answer)
        # arguments are checked here
        answer = await phone.call("streams-pc", "who", {"video": "abc"})
        self.assertEqual(answer["error"]["code"], "bad-args", answer)

    async def test_recap_is_offered_as_a_blob(self):
        phone = await self.paired_phone()
        answer = await phone.call("streams-pc", "recap", {"video": "abc"})
        self.assertTrue(answer["data"]["file"].startswith("/blob/"), answer)
        self.assertEqual(answer["data"]["seconds"], 100)

    async def test_without_the_daemon(self):
        self.server.close()
        await self.server.wait_closed()
        (self.tmp / "run" / "pshell" / "streams.sock").unlink(missing_ok=True)
        phone = await self.paired_phone()
        answer = await phone.call("streams-pc", "highlights", {"video": "abc"})
        self.assertEqual(answer["error"]["code"], "unavailable", answer)


FAKE_RHYMES = """#!/usr/bin/env python3
import json, os, sys
args = sys.argv[1:]
with open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "asked.jsonl"), "a") as handle:
    handle.write(json.dumps(args) + "\\n")
if args[0] == "keep" and args[1] == "2000-01-01":
    print(json.dumps({"error": "The day is gone"}))
    sys.exit(1)
print(json.dumps({"align": {"times": [1.5, None]}, "bounce": {"name": "Song.flac", "path": "/l/song/Song.flac"},
                  "daily": {"id": ".daily/2026-12-09", "word": "ghost"}, "keep": {"date": args[-1], "id": "kept"}}[args[0]]))
"""


@unittest.skipUnless("rhymes-pc" in json.loads((ROOT / "mobile" / "protocol" / "protocol.json").read_text())["topics"],
                     "rhymes-pc is not in protocol.json yet")
class RhymesPc(DaemonTest):
    """features/rhymes_pc.py with a stand-in rhymes.py: a take that is still on
    its way is waited for, the CLI's answers and errors reach the phone."""

    plugins = {"phone": True, "rhymes": True}

    async def asyncSetUp(self):
        self.lib = Path(tempfile.mkdtemp(prefix="pshell-rhymes-pc-"))
        fake = self.lib / "bin" / "rhymes.py"
        fake.parent.mkdir()
        fake.write_text(FAKE_RHYMES)
        wanted = {"PSHELL_RHYMES_PY": str(fake), "PSHELL_LYRICS_DIR": str(self.lib / "Lyrics"), "PSHELL_RHYMES_WAIT": "3",
                  "XDG_DATA_HOME": str(self.lib / "data")}
        saved = {key: os.environ.get(key) for key in wanted}
        os.environ.update(wanted)
        try:
            await super().asyncSetUp()
        finally:
            for key, value in saved.items():
                if value is None:
                    os.environ.pop(key, None)
                else:
                    os.environ[key] = value

    async def asyncTearDown(self):
        await super().asyncTearDown()
        shutil.rmtree(self.lib, ignore_errors=True)

    def asked(self):
        path = self.lib / "bin" / "asked.jsonl"
        return [json.loads(line) for line in path.read_text().splitlines()] if path.exists() else []

    async def test_align_waits_for_the_take(self):
        phone = await self.paired_phone()
        answer = await phone.call("rhymes-pc", "status")
        self.assertEqual(answer["data"], {"whisper": False, "root": str(self.lib / "Lyrics")})
        song = self.lib / "Lyrics" / "song"
        waiting = asyncio.ensure_future(phone.call("rhymes-pc", "align", {"song": "song", "take": "t1.wav"}))
        await asyncio.sleep(1)
        self.assertFalse(waiting.done())
        (song / "takes").mkdir(parents=True)
        (song / "takes" / "t1.wav").write_bytes(b"take")
        (song / "song.json").write_text(json.dumps({"takes": [{"file": "t1.wav", "on": True}]}))
        answer = await waiting
        self.assertEqual(answer["data"], {"times": [1.5, None]}, answer)
        self.assertEqual(self.asked(), [["align", "song", "t1.wav"]])
        # one that never comes
        answer = await phone.call("rhymes-pc", "align", {"song": "song", "take": "t2.wav"})
        self.assertEqual(answer["error"]["code"], "not-here", answer)
        answer = await phone.call("rhymes-pc", "mixdown", {"song": "song"})
        self.assertEqual(answer["data"], {"name": "Song.flac", "path": "/l/song/Song.flac"}, answer)
        for bad in ("../etc", ".", "a/b", ""):
            answer = await phone.call("rhymes-pc", "align", {"song": bad, "take": "t1.wav"})
            self.assertEqual(answer["error"]["code"], "bad-args", (bad, answer))

    async def test_daily_and_keep(self):
        phone = await self.paired_phone()
        answer = await phone.call("rhymes-pc", "daily")
        self.assertEqual(answer["data"]["word"], "ghost", answer)
        answer = await phone.call("rhymes-pc", "keep", {"date": "2026-12-08"})
        self.assertEqual(answer["data"], {"date": "2026-12-08", "id": "kept"}, answer)
        answer = await phone.call("rhymes-pc", "keep", {"date": "2000-01-01"})
        self.assertEqual((answer["error"]["code"], answer["error"]["message"]), ("rhymes", "The day is gone"), answer)
        answer = await phone.call("rhymes-pc", "keep", {"date": "../x"})
        self.assertEqual(answer["error"]["code"], "bad-args", answer)
        self.assertEqual(self.asked(), [["daily"], ["keep", "2026-12-08"], ["keep", "2000-01-01"]])

    async def test_only_while_the_plugin_is_on(self):
        phone = await self.paired_phone()
        (self.tmp / "state" / "pshell" / "plugins.json").write_text(json.dumps({"watch": False, "phone": True, "rhymes": False}))
        await asyncio.sleep(1.5)
        answer = await phone.call("rhymes-pc", "status")
        self.assertEqual(answer["error"]["code"], "plugin-off", answer)


FAKE_GAMES = """#!/usr/bin/env python3
import json, os, sys
args = sys.argv[1:]
here = os.path.dirname(os.path.abspath(__file__))
with open(os.path.join(here, "asked.jsonl"), "a") as handle:
    handle.write(json.dumps(["games"] + args) + "\\n")
cover = os.path.join(here, "cover.jpg")
game = {"id": "steam:1", "kind": "steam", "appid": "1", "name": "It Takes Two", "dir": "/g/itt", "exe": "", "tool": "",
        "art": {"cover": cover}, "coop": ["online"]}
if args[0] == "list":
    folder = os.path.join(os.environ["XDG_STATE_HOME"], "pshell", "games")
    os.makedirs(folder, exist_ok=True)
    with open(os.path.join(folder, "phone.json"), "w") as handle:
        json.dump({"host": "testpc", "records": {"pc:testpc": {"name": "testpc"}, "g:testpc:steam:1": {"name": "It Takes Two"}}}, handle)
    print(json.dumps({"games": [game], "steam": True}))
elif args[0] == "launch":
    if args[1] == "steam:404":
        print(json.dumps({"error": "No such game"}))
        sys.exit(1)
    print(json.dumps({"via": "Steam", "id": args[1], "pads": 1}))
elif args[0] == "running":
    playing = os.path.exists(os.path.join(here, "playing"))
    print(json.dumps({"running": ["steam:1"] if playing else [], "since": {"steam:1": 1700000000} if playing else {}}))
elif args[0] == "stop":
    if os.path.exists(os.path.join(here, "playing")):
        os.remove(os.path.join(here, "playing"))
        print(json.dumps({"running": True, "since": 1700000000, "closed": 1, "ended": True, "terminated": 0, "killed": 0, "left": 0, "kept": True}))
    else:
        print(json.dumps({"running": False, "since": 0, "closed": 0, "ended": False, "terminated": 0, "killed": 0, "left": 0}))
else:
    print(json.dumps({"kept": args[1]}))
"""

FAKE_REMOTE = """#!/usr/bin/env python3
import json, os, sys
here = os.path.dirname(os.path.abspath(__file__))
with open(os.path.join(here, "asked.jsonl"), "a") as handle:
    handle.write(json.dumps(["remote"] + sys.argv[1:]) + "\\n")
print(json.dumps({"running": sys.argv[2] == "start"}))
"""

FAKE_PARTY = """#!/usr/bin/env python3
import json, os, sys, time
args = sys.argv[1:]
here = os.path.dirname(os.path.abspath(__file__))
def note(entry):
    with open(os.path.join(here, "asked.jsonl"), "a") as handle:
        handle.write(json.dumps(entry) + "\\n")
if args[0] == "watch":
    pads = [{"id": "aa:bb", "path": "/dev/input/event20", "name": "DualSense", "kind": "playstation"},
            {"id": "cc:dd", "path": "/dev/input/event21", "name": "Xbox Controller", "kind": "xbox"}]
    print(json.dumps({"pads": pads}), flush=True)
    time.sleep(0.3)
    print(json.dumps({"press": "cc:dd", "button": "a"}), flush=True)
    for line in sys.stdin:
        note(["party", "stdin", line.strip()])
    sys.exit(0)
note(["party"] + args[:1] + ([json.loads(args[1])] if len(args) > 1 else []))
if args[0] == "info":
    print(json.dumps({"exec": "itt.exe", "goldberg": True, "missing": [], "remembered": {"names": {"aa:bb": "Anna"}}}))
elif args[0] == "launch":
    print(json.dumps({"started": 4242}))
elif args[0] == "status":
    print(json.dumps({"party": None}))
else:
    print(json.dumps({"stopping": "x"}))
"""


class GamesPc(DaemonTest):
    """features/games.py with stand-ins for games.py and party.py: the export,
    a start (streamed to this phone), the PC's own cover as a blob, the
    party lobby (a controller joins by its A and by a tap, the plan)."""

    plugins = {"phone": True, "games": True}

    async def asyncSetUp(self):
        self.lib = Path(tempfile.mkdtemp(prefix="pshell-games-pc-"))
        (self.lib / "bin").mkdir()
        (self.lib / "bin" / "games.py").write_text(FAKE_GAMES)
        (self.lib / "bin" / "party.py").write_text(FAKE_PARTY)
        (self.lib / "bin" / "remote.py").write_text(FAKE_REMOTE)
        (self.lib / "bin" / "cover.jpg").write_bytes(b"jpeg")
        # Sunshine's port: one of the test's own
        self.sunshine = await asyncio.start_server(lambda _r, w: w.close(), "127.0.0.1", 0)
        wanted = {"PSHELL_GAMES_PY": str(self.lib / "bin" / "games.py"), "PSHELL_PARTY_PY": str(self.lib / "bin" / "party.py"),
                  "PSHELL_REMOTE_PY": str(self.lib / "bin" / "remote.py"),
                  "PSHELL_SUNSHINE_PORT": str(self.sunshine.sockets[0].getsockname()[1])}
        saved = {key: os.environ.get(key) for key in wanted}
        os.environ.update(wanted)
        try:
            await super().asyncSetUp()
        finally:
            for key, value in saved.items():
                if value is None:
                    os.environ.pop(key, None)
                else:
                    os.environ[key] = value

    async def asyncTearDown(self):
        await super().asyncTearDown()
        self.sunshine.close()
        shutil.rmtree(self.lib, ignore_errors=True)

    def asked(self, *kinds):
        path = self.lib / "bin" / "asked.jsonl"
        lines = [json.loads(line) for line in path.read_text().splitlines()] if path.exists() else []
        return [line for line in lines if line[1] not in ("running", "status")]

    async def test_library_launch_and_art(self):
        phone = await self.paired_phone()
        answer = await phone.call("games", "library")
        self.assertEqual(answer["data"]["host"], "testpc", answer)
        self.assertIn("g:testpc:steam:1", answer["data"]["records"])
        # a second time the export is fresh: no list
        await phone.call("games", "library")
        self.assertEqual([a for a in self.asked() if a[1] == "list"], [["games", "list"]])
        answer = await phone.call("games", "launch", {"id": "steam:1", "stream": True})
        self.assertEqual(answer["data"]["via"], "Steam", answer)
        self.assertIn(["games", "streamed", "steam:1", "one"], self.asked())
        answer = await phone.call("games", "launch", {"id": "steam:404"})
        self.assertEqual((answer["error"]["code"], answer["error"]["message"]), ("games", "No such game"), answer)
        answer = await phone.call("games", "launch", {"id": "../x y"})
        self.assertEqual(answer["error"]["code"], "bad-args", answer)
        answer = await phone.call("games", "art", {"id": "steam:1", "kind": "cover"})
        url = answer["data"]["url"]
        self.assertTrue(url.startswith("/blob/"), answer)
        status, body = await phone.get(url)
        self.assertEqual((status, body), (200, b"jpeg"))
        answer = await phone.call("games", "art", {"id": "steam:1", "kind": "logo"})
        self.assertEqual(answer["error"]["code"], "bad-args", answer)

    async def test_stop_the_game_and_sunshine(self):
        phone = await self.paired_phone()
        (self.lib / "bin" / "playing").write_text("")
        await phone.sub("games")
        answer = await phone.call("games", "running")
        self.assertEqual(answer["data"], {"running": ["steam:1"], "since": {"steam:1": 1700000000}, "sunshine": True}, answer)
        state = await phone.wait_state("games", where=lambda data: data and data["running"] == ["steam:1"])
        self.assertEqual((state["since"], state["sunshine"]), ({"steam:1": 1700000000}, True), state)
        answer = await phone.call("games", "stop", {"id": "steam:1"})
        self.assertEqual((answer["data"]["running"], answer["data"]["ended"], answer["data"]["kept"]), (True, True, True), answer)
        self.assertIn(["games", "stop", "steam:1"], self.asked())
        await phone.wait_state("games", where=lambda data: data and data["running"] == [] and data["since"] == {})
        # nothing runs any more: said so, nothing else done
        answer = await phone.call("games", "stop", {"id": "steam:1"})
        self.assertEqual((answer["data"]["running"], answer["data"]["closed"]), (False, 0), answer)
        answer = await phone.call("games", "stop", {"id": "../x y"})
        self.assertEqual(answer["error"]["code"], "bad-args", answer)
        # Sunshine: its port closes with the stop
        self.sunshine.close()
        await self.sunshine.wait_closed()
        answer = await phone.call("games", "sunshine", {"on": False})
        self.assertEqual(answer["data"], {"running": False}, answer)
        self.assertIn(["remote", "sunshine", "stop"], self.asked())
        await phone.wait_state("games", where=lambda data: data and data["sunshine"] is False)
        answer = await phone.call("games", "sunshine", {"on": "yes"})
        self.assertEqual(answer["error"]["code"], "bad-args", answer)

    async def test_party_lobby(self):
        phone = await self.paired_phone()
        await phone.sub("games")
        answer = await phone.call("games", "party", {"id": "steam:1"})
        self.assertEqual(answer["data"]["game"], {"id": "steam:1", "name": "It Takes Two"}, answer)
        # the Xbox pad pressed A at the PC; the DualSense joins by a tap, with the name it had
        state = await phone.wait_state("games", where=lambda data: data and data["lobby"] and len(data["lobby"]["players"]) == 1)
        self.assertEqual(state["lobby"]["players"][0]["name"], "Xbox Controller")
        answer = await phone.call("games", "party-join", {"pad": "aa:bb"})
        players = answer["data"]["players"]
        self.assertEqual([p["profile"] for p in players], ["Player 1", "Anna"])
        self.assertEqual(answer["data"]["layout"], "columns")
        answer = await phone.call("games", "party-layout")
        self.assertEqual(answer["data"]["layout"], "rows")
        answer = await phone.call("games", "party-start")
        self.assertEqual(answer["data"], {"started": 4242}, answer)
        plan = next(a[2] for a in self.asked() if a[:2] == ["party", "launch"])
        self.assertEqual([(p["pad"], p["profile"], p["rect"]) for p in plan["players"]],
                         [("/dev/input/event21", "Player 1", [0, 0, 1, 0.5]), ("/dev/input/event20", "Anna", [0, 0.5, 1, 0.5])])
        self.assertEqual((plan["exec"], plan["goldberg"], plan["game"]["dir"]), ("itt.exe", True, "/g/itt"))
        # started: the lobby is closed
        await phone.wait_state("games", where=lambda data: data and data["lobby"] is None)
        answer = await phone.call("games", "party-join", {"pad": "aa:bb"})
        self.assertEqual(answer["error"]["code"], "no-lobby", answer)

    async def test_only_while_the_plugin_is_on(self):
        phone = await self.paired_phone()
        (self.tmp / "state" / "pshell" / "plugins.json").write_text(json.dumps({"watch": False, "phone": True, "games": False}))
        await asyncio.sleep(1.5)
        answer = await phone.call("games", "library")
        self.assertEqual(answer["error"]["code"], "plugin-off", answer)



FAKE_CLAUDE = """#!/usr/bin/env python3
import json, os, sys
given = sys.stdin.read()
here = os.path.dirname(os.path.abspath(__file__))
with open(os.path.join(here, "claude-asked.jsonl"), "a") as handle:
    handle.write(json.dumps({"argv": sys.argv[1:], "stdin": json.loads(given), "cwd": os.getcwd()}) + "\\n")
def out(event):
    print(json.dumps(event), flush=True)
model = sys.argv[sys.argv.index("--model") + 1]
out({"type": "system", "subtype": "init", "model": "claude-" + model + "-5-5", "tools": []})
if "fail" in given:
    out({"type": "result", "subtype": "error_during_execution", "is_error": True, "result": "Out of usage"})
    sys.exit(1)
out({"type": "stream_event", "event": {"type": "content_block_delta", "index": 0, "delta": {"type": "thinking_delta", "thinking": "Hmm."}}})
for part in ("Hello", " from Claude"):
    out({"type": "stream_event", "event": {"type": "content_block_delta", "index": 1, "delta": {"type": "text_delta", "text": part}}})
out({"type": "assistant", "message": {"content": [{"type": "text", "text": "Hello from Claude"}]}})
out({"type": "result", "subtype": "success", "is_error": False, "result": "Hello from Claude"})
"""

FAKE_CODEX = """#!/usr/bin/env python3
import json, os, sys
given = sys.stdin.read()
here = os.path.dirname(os.path.abspath(__file__))
with open(os.path.join(here, "codex-asked.jsonl"), "a") as handle:
    handle.write(json.dumps({"argv": sys.argv[1:], "stdin": given, "cwd": os.getcwd()}) + "\\n")
def out(event):
    print(json.dumps(event), flush=True)
out({"type": "thread.started", "thread_id": "t"})
out({"type": "item.completed", "item": {"id": "item_0", "type": "reasoning", "text": "Thinking it over"}})
out({"type": "item.updated", "item": {"id": "item_1", "type": "agent_message", "text": "Hello"}})
out({"type": "item.completed", "item": {"id": "item_1", "type": "agent_message", "text": "Hello from Codex"}})
out({"type": "turn.completed", "usage": {}})
"""


class ChatPc(DaemonTest):
    """features/chat.py against a stand-in Ollama (tags, ps, show, chat, pull,
    delete) and stand-ins for the claude and codex CLIs: the models of all
    three, answers as events, stop, an install with its progress, removing,
    and the flags that keep the CLIs without tools."""

    plugins = {"phone": True, "chat": True}

    async def asyncSetUp(self):
        from aiohttp import web
        self.lib = Path(tempfile.mkdtemp(prefix="pshell-chat-pc-"))
        (self.lib / "bin").mkdir()
        for name, text in (("claude", FAKE_CLAUDE), ("codex", FAKE_CODEX)):
            (self.lib / "bin" / name).write_text(text)
            (self.lib / "bin" / name).chmod(0o755)
        codex_home = self.lib / "codex"
        codex_home.mkdir()
        (codex_home / "config.toml").write_text('model = "gpt-test"\n[profiles.x]\nmodel = "other"\n')
        (codex_home / "models_cache.json").write_text(json.dumps({"models": [
            {"slug": "gpt-test", "display_name": "GPT Test", "visibility": "list"},
            {"slug": "gpt-hidden", "display_name": "Hidden", "visibility": "hide"}]}))
        self.chats = []
        self.deleted = []
        self.slow = asyncio.Event()

        async def tags(_request):
            return web.json_response({"models": [
                {"name": "qwen2.5-coder:14b", "size": 9_000_000_000, "digest": "a", "details": {"parameter_size": "14.8B", "family": "qwen2"}},
                {"name": "llava:7b", "size": 4_700_000_000, "digest": "b", "details": {"parameter_size": "7B", "families": ["llama", "clip"]}}]})

        async def ps(_request):
            return web.json_response({"models": [{"name": "qwen2.5-coder:14b"}]})

        async def show(request):
            body = await request.json()
            caps = {"qwen2.5-coder:14b": ["completion", "thinking"], "llava:7b": ["completion", "vision"]}[body["model"]]
            return web.json_response({"capabilities": caps})

        async def chat(request):
            body = await request.json()
            self.chats.append(body)
            if body.get("think") and body["model"] == "llava:7b":
                return web.json_response({"error": "llava:7b does not support thinking"}, status=400)
            response = web.StreamResponse()
            await response.prepare(request)
            if body["messages"][-1]["content"] == "slow":
                await response.write(json.dumps({"message": {"content": "Wait"}, "done": False}).encode() + b"\n")
                await self.slow.wait()
                return response
            if body.get("think"):
                await response.write(json.dumps({"message": {"content": "", "thinking": "Let me see"}, "done": False}).encode() + b"\n")
            for part in ("Hi", " there"):
                await response.write(json.dumps({"message": {"content": part}, "done": False}).encode() + b"\n")
            await response.write(json.dumps({"message": {"content": ""}, "done": True}).encode() + b"\n")
            return response

        async def pull(request):
            body = await request.json()
            response = web.StreamResponse()
            await response.prepare(request)
            if body["model"] == "nope:1b":
                await response.write(b'{"error": "pull model manifest: file does not exist"}\n')
                return response
            await response.write(b'{"status": "pulling manifest"}\n')
            for done in (0, 500, 1000):
                await response.write(json.dumps({"status": "pulling x", "digest": "sha256:x", "total": 1000, "completed": done}).encode() + b"\n")
                await asyncio.sleep(0.6)
            await response.write(b'{"status": "success"}\n')
            return response

        async def delete(request):
            body = await request.json()
            self.deleted.append(body["model"])
            return web.json_response({}) if body["model"] == "llava:7b" else web.json_response({"error": "not found"}, status=404)

        app = web.Application()
        app.add_routes([web.get("/api/tags", tags), web.get("/api/ps", ps), web.post("/api/show", show), web.post("/api/chat", chat),
                        web.post("/api/pull", pull), web.delete("/api/delete", delete)])
        self.runner = web.AppRunner(app)
        await self.runner.setup()
        port = free_port()
        await web.TCPSite(self.runner, "127.0.0.1", port).start()
        wanted = {"OLLAMA_HOST": f"http://127.0.0.1:{port}", "PSHELL_CLAUDE": str(self.lib / "bin" / "claude"),
                  "PSHELL_CODEX": str(self.lib / "bin" / "codex"), "CODEX_HOME": str(codex_home)}
        saved = {key: os.environ.get(key) for key in wanted}
        os.environ.update(wanted)
        try:
            await super().asyncSetUp()
        finally:
            for key, value in saved.items():
                if value is None:
                    os.environ.pop(key, None)
                else:
                    os.environ[key] = value

    async def asyncTearDown(self):
        self.slow.set()
        await super().asyncTearDown()
        await self.runner.cleanup()
        shutil.rmtree(self.lib, ignore_errors=True)

    async def answer(self, phone, chat_id, timeout=10):
        """the events of one answer until its done: (thinking, text, done)"""
        thinking, text = "", ""
        while True:
            event = await asyncio.wait_for(phone.events.get(), timeout)
            if event["topic"] != "chat" or event["data"].get("id") != chat_id:
                continue
            if event["name"] == "thinking":
                thinking += event["data"]["text"]
            elif event["name"] == "delta":
                text += event["data"]["text"]
            elif event["name"] == "done":
                return thinking, text, event["data"]

    def asked(self, name):
        path = self.lib / "bin" / f"{name}-asked.jsonl"
        return [json.loads(line) for line in path.read_text().splitlines()] if path.exists() else []

    async def test_models_of_ollama_and_the_clis(self):
        phone = await self.paired_phone()
        answer = await phone.call("chat", "models")
        data = answer["data"]
        self.assertTrue(data["ollama"], answer)
        self.assertTrue(data["host"])
        qwen, llava = data["models"]
        self.assertEqual((qwen["name"], qwen["loaded"], qwen["thinking"], qwen["vision"]), ("qwen2.5-coder:14b", True, True, False))
        self.assertEqual((llava["loaded"], llava["vision"]), (False, True))
        self.assertEqual(data["disk"]["used"], 13_700_000_000)
        tools = {tool["provider"]: tool for tool in data["tools"]}
        self.assertEqual([m["id"] for m in tools["claude"]["models"]], ["opus", "sonnet", "haiku"])
        self.assertEqual(tools["claude"]["label"], "Claude Code")
        self.assertEqual([(m["id"], m["name"]) for m in tools["codex"]["models"]], [("", "Default model"), ("gpt-test", "GPT Test")])
        self.assertEqual(data["pulls"], [])

    async def test_ollama_answers_thinks_and_is_short(self):
        phone = await self.paired_phone()
        answer = await phone.call("chat", "send", {"id": "chat-1", "model": "qwen2.5-coder:14b", "think": True, "short": True,
                                                   "messages": [{"role": "user", "content": "Hello?", "images": ["aGk="]}]})
        self.assertTrue(answer["ok"], answer)
        thinking, text, done = await self.answer(phone, "chat-1")
        self.assertEqual((thinking, text, done), ("Let me see", "Hi there", {"id": "chat-1"}))
        sent = self.chats[-1]
        self.assertEqual(sent["messages"][0]["role"], "system")
        self.assertIn("Answer briefly", sent["messages"][0]["content"])
        self.assertEqual(sent["messages"][1]["images"], ["aGk="])
        self.assertTrue(sent["think"])
        # a model that cannot think is asked again without the switch
        await phone.call("chat", "send", {"id": "chat-2", "model": "llava:7b", "think": True, "messages": [{"role": "user", "content": "Hi"}]})
        _thinking, text, done = await self.answer(phone, "chat-2")
        self.assertEqual((text, done), ("Hi there", {"id": "chat-2"}))
        self.assertNotIn("think", self.chats[-1])
        # last used is kept
        models = (await phone.call("chat", "models"))["data"]["models"]
        self.assertGreater(models[0]["used"], 0)

    async def test_stop(self):
        phone = await self.paired_phone()
        await phone.call("chat", "send", {"id": "chat-3", "model": "qwen2.5-coder:14b", "messages": [{"role": "user", "content": "slow"}]})
        event = await asyncio.wait_for(phone.events.get(), 10)
        self.assertEqual(event["data"], {"id": "chat-3", "text": "Wait"})
        await phone.call("chat", "stop", {"id": "chat-3"})
        _thinking, _text, done = await self.answer(phone, "chat-3")
        self.assertEqual(done, {"id": "chat-3", "stopped": True})

    async def test_claude_streams_without_tools(self):
        phone = await self.paired_phone()
        messages = [{"role": "user", "content": "Name a colour"}, {"role": "assistant", "content": "Blue"},
                    {"role": "user", "content": "And another?", "images": ["iVBORw0KGgo="]}]
        await phone.call("chat", "send", {"id": "chat-4", "provider": "claude", "model": "sonnet", "short": True, "messages": messages})
        thinking, text, done = await self.answer(phone, "chat-4")
        self.assertEqual((thinking, text, done), ("Hmm.", "Hello from Claude", {"id": "chat-4"}))
        asked = self.asked("claude")[-1]
        argv = asked["argv"]
        self.assertEqual(argv[argv.index("--tools") + 1], "")
        self.assertEqual(argv[argv.index("--mcp-config") + 1], '{"mcpServers":{}}')
        self.assertEqual(argv[argv.index("--permission-mode") + 1], "dontAsk")
        for flag in ("-p", "--strict-mcp-config", "--safe-mode", "--no-session-persistence", "--disable-slash-commands"):
            self.assertIn(flag, argv)
        self.assertNotIn("--dangerously-skip-permissions", argv)
        self.assertIn("Answer briefly", argv[argv.index("--system-prompt") + 1])
        content = asked["stdin"]["message"]["content"]
        self.assertIn("<conversation>", content[0]["text"])
        self.assertTrue(content[0]["text"].endswith("And another?"))
        self.assertEqual(content[1]["source"]["media_type"], "image/png")
        # an empty folder of its own, gone afterwards
        self.assertIn("ai-run", asked["cwd"])
        self.assertFalse(os.path.exists(asked["cwd"]))
        # the alias' model is named after what the CLI said
        tools = {t["provider"]: t for t in (await phone.call("chat", "models"))["data"]["tools"]}
        self.assertIn({"id": "sonnet", "name": "Sonnet 5.5"}, tools["claude"]["models"])
        # an error of the CLI ends the answer with it
        await phone.call("chat", "send", {"id": "chat-5", "provider": "claude", "model": "opus", "messages": [{"role": "user", "content": "fail"}]})
        _thinking, _text, done = await self.answer(phone, "chat-5")
        self.assertEqual(done, {"id": "chat-5", "error": "Out of usage"})

    async def test_codex_read_only_without_its_shell(self):
        phone = await self.paired_phone()
        await phone.call("chat", "send", {"id": "chat-6", "provider": "codex", "model": "", "think": True,
                                          "messages": [{"role": "user", "content": "Hello?"}]})
        thinking, text, done = await self.answer(phone, "chat-6")
        self.assertEqual((thinking, text, done), ("Thinking it over", "Hello from Codex", {"id": "chat-6"}))
        argv = self.asked("codex")[-1]["argv"]
        self.assertEqual(argv[:2], ["exec", "--json"])
        self.assertEqual(argv[argv.index("--sandbox") + 1], "read-only")
        disabled = [argv[i + 1] for i, a in enumerate(argv) if a == "--disable"]
        for feature in ("shell_tool", "hooks", "plugins", "apps", "computer_use", "browser_use"):
            self.assertIn(feature, disabled)
        for flag in ("--ephemeral", "--ignore-user-config", "--ignore-rules", "--skip-git-repo-check"):
            self.assertIn(flag, argv)
        self.assertIn('approval_policy="never"', argv)
        self.assertIn('model_reasoning_effort="high"', argv)
        # the config's model, read here since the config itself is not loaded
        self.assertEqual(argv[argv.index("-m") + 1], "gpt-test")
        self.assertNotIn("--dangerously-bypass-approvals-and-sandbox", argv)

    async def test_pull_with_progress_and_remove(self):
        phone = await self.paired_phone()
        await phone.call("chat", "pull", {"model": "gemma2:9b"})
        models = (await phone.call("chat", "models"))["data"]
        self.assertEqual([p["model"] for p in models["pulls"]], ["gemma2:9b"])
        seen = []
        while True:
            event = await asyncio.wait_for(phone.events.get(), 10)
            if event["name"] == "pull":
                seen.append(event["data"])
            elif event["name"] == "pulled":
                self.assertEqual(event["data"], {"model": "gemma2:9b"})
                break
        self.assertTrue(any(s["total"] == 1000 and s["completed"] == 500 for s in seen), seen)
        self.assertTrue(any(s["speed"] > 0 for s in seen), seen)
        self.assertEqual((await phone.call("chat", "models"))["data"]["pulls"], [])
        await phone.call("chat", "pull", {"model": "nope:1b"})
        while True:
            event = await asyncio.wait_for(phone.events.get(), 10)
            if event["name"] == "pulled":
                self.assertIn("does not exist", event["data"]["error"])
                break
        answer = await phone.call("chat", "remove", {"model": "llava:7b"})
        self.assertTrue(answer["ok"], answer)
        answer = await phone.call("chat", "remove", {"model": "gone:1b"})
        self.assertEqual(answer["error"]["code"], "missing", answer)
        answer = await phone.call("chat", "remove", {"model": "../x y"})
        self.assertEqual(answer["error"]["code"], "bad-args", answer)

    async def test_bad_requests(self):
        phone = await self.paired_phone()
        answer = await phone.call("chat", "send", {"id": "chat-7", "provider": "gpt", "model": "x", "messages": [{"role": "user", "content": "x"}]})
        self.assertEqual(answer["error"]["code"], "bad-request", answer)
        answer = await phone.call("chat", "send", {"id": "chat-7", "model": "", "messages": [{"role": "user", "content": "x"}]})
        self.assertEqual(answer["error"]["code"], "bad-request", answer)


if __name__ == "__main__":
    unittest.main()
