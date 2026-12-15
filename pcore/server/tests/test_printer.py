"""The printer as core keeps it (printer.py) against a fake Kobra: the
handshake with its encrypted credentials, the MQTT session (plain TCP here),
the state everybody reads, the actions and who may send them, a print that
ends as a notice, the address set by hand. Never the real printer: common.py
switches the search off."""
import asyncio
import base64
import json
import struct

from aiohttp import web

from common import device_client, Client, Core, free_port, run, wait_for
from pshell_core import printer as printer_mod

TOKEN = "0123456789abcdefFEDCBA9876543210"
CREDS = {"deviceId": "dev123", "username": "user1", "password": "pw1"}
MODEL = "20025"
PROJECT = {"state": "printing", "progress": 40, "curr_layer": 26, "total_layers": 64, "remain_time": 120,
           "filename": "Hanger+(Tape)_PLA_0.2_43m37s.gcode", "pause": 0}


def packet(header, body):
    return bytes([header]) + printer_mod._varint(len(body)) + body


class FakePrinter:
    def __init__(self):
        self.http_port, self.mqtt_port = free_port(), free_port()
        self.project = dict(PROJECT)
        self.got = []                     # (topic, message) the printer was sent
        self.writers = []
        self.logins = []

    async def start(self):
        app = web.Application()
        app.router.add_get("/info", self.info)
        app.router.add_post("/ctrl", self.ctrl)
        app.router.add_get("/flv", self.flv)
        self.runner = web.AppRunner(app)
        await self.runner.setup()
        await web.TCPSite(self.runner, "127.0.0.1", self.http_port).start()
        self.broker = await asyncio.start_server(self.client, "127.0.0.1", self.mqtt_port)

    async def stop(self):
        for writer in self.writers:
            writer.close()
        self.broker.close()
        await self.runner.cleanup()

    async def info(self, request):
        return web.json_response({"deviceType": "fdm", "modelId": MODEL, "ctrlType": "lan", "token": TOKEN, "deviceName": "Kobra Test",
                                  "ctrlInfoUrl": f"http://127.0.0.1:{self.http_port}/ctrl", "rtspUrl": f"http://127.0.0.1:{self.http_port}/flv"})

    async def flv(self, request):
        if not self.sent("video", "startCapture"):
            return web.Response(status=404)
        response = web.StreamResponse(headers={"Content-Type": "video/x-flv"})
        await response.prepare(request)
        await response.write(b"FLV\x01")
        try:
            for _ in range(50):
                await response.write(b"frame")
                await asyncio.sleep(0.05)
        except ConnectionError:
            pass                          # core hung up: nobody watches any more
        return response

    async def ctrl(self, request):
        local = "LOCALTOKEN123456"
        info = printer_mod.cbc_encrypt(TOKEN[16:32].encode(), local.encode(), json.dumps(CREDS).encode())
        return web.json_response({"code": 200, "data": {"token": local, "info": base64.b64encode(info).decode()}})

    async def read(self, reader):
        header = (await reader.readexactly(1))[0]
        length, shift = 0, 0
        while True:
            byte = (await reader.readexactly(1))[0]
            length += (byte & 0x7F) << shift
            shift += 7
            if not byte & 0x80:
                break
        return header, await reader.readexactly(length)

    def report(self, writer, kind, action, data):
        topic = f"{printer_mod.PREFIX}/printer/public/{MODEL}/{CREDS['deviceId']}/{kind}/report"
        message = json.dumps({"type": kind, "action": action, "code": 200, "data": data}).encode()
        writer.write(packet(0x30, printer_mod._string(topic) + message))

    def info_data(self):
        return {"state": "busy" if self.project else "free", "project": self.project, "version": "2.7",
                "temp": {"curr_nozzle_temp": 210, "target_nozzle_temp": 210, "curr_hotbed_temp": 55, "target_hotbed_temp": 55},
                "print_speed_mode": 2}

    def broadcast(self, kind, action, data):
        for writer in self.writers:
            self.report(writer, kind, action, data)

    async def client(self, reader, writer):
        self.writers.append(writer)
        try:
            header, body = await self.read(reader)
            assert header == 0x10
            self.logins.append(body)
            writer.write(bytes([0x20, 2, 0, 0]))
            while True:
                header, body = await self.read(reader)
                kind = header & 0xF0
                if kind == 0x80:
                    writer.write(packet(0x90, body[:2] + b"\0"))
                elif kind == 0x30:
                    size = struct.unpack("!H", body[:2])[0]
                    topic, message = body[2:2 + size].decode(), json.loads(body[2 + size:])
                    self.got.append((topic, message))
                    what = topic.rsplit("/", 1)[-1]
                    if what == "info":
                        self.report(writer, "info", "report", self.info_data())
                    elif what == "multiColorBox" and message["action"] == "getInfo":
                        self.report(writer, "multiColorBox", "getInfo", {"multi_color_box": [{
                            "id": 0, "loaded_slot": 1, "temp": 24, "humidity": 31, "drying_status": {"status": 0},
                            "slots": [{"index": 0, "type": "PLA", "color": [255, 0, 0], "consumables_percent": 80},
                                      {"index": 1, "type": "PETG", "color": [0, 0, 255], "consumables_percent": 20}]}]})
                    elif what == "light" and message["action"] == "query":
                        self.report(writer, "light", "query", {"lights": [{"type": 2, "status": 0, "brightness": 0}]})
                await writer.drain()
        except (asyncio.IncompleteReadError, ConnectionError):
            pass

    def sent(self, kind, action):
        return [m for t, m in self.got if t.endswith("/" + kind) and m["action"] == action]


async def main():
    fake = FakePrinter()
    await fake.start()
    core = Core()
    (core.state / "printer.json").write_text(json.dumps({"address": "127.0.0.1"}))
    await core.start()
    printer = core.app["smarthome"].printer
    printer.info_port, printer.mqtt_port, printer.tls = fake.http_port, fake.mqtt_port, False
    events = []
    core.app["hub"].listeners.append(lambda kind, data: events.append(data) if kind == "printer" else None)
    printer.wake.set()
    core.add_user("lu", "lu password 1", "admin")
    core.add_user("ev", "ev password 1", "user")
    lu, ev = Client(core.base), Client(core.base)
    await lu.login("lu", "lu password 1")
    await ev.login("ev", "ev password 1")

    # online, the print as the PC's topic shows it, the ACE
    await wait_for(lambda: printer.online and printer.boxes, 10)
    status, view = await ev.get("/api/smarthome/printer")
    assert status == 200, view
    assert view["configured"] and view["online"] and view["name"] == "Kobra Test" and view["status"] == "Printing", view
    assert view["printing"] and not view["paused"] and view["progress"] == 0.4 and view["layer"] == 26 and view["layers"] == 64, view
    assert view["secondsLeft"] == 7200 and view["printingTitle"] == "Hanger (Tape)" and view["nozzle"] == 210 and view["bed"] == 55, view
    assert view["ace"]["loaded"] == 1 and view["ace"]["humidity"] == 31 and not view["ace"]["drying"], view
    assert [(s["slot"], s["type"], s["color"]) for s in view["slots"]] == [(0, "PLA", [255, 0, 0]), (1, "PETG", [0, 0, 255])], view
    assert fake.logins and b"user1" in fake.logins[0] and b"pw1" in fake.logins[0]
    status, data = await ev.get("/api/smarthome")
    assert data["printer"]["online"] and data["printer"]["layer"] == 26, data.get("printer")
    await wait_for(lambda: events and events[-1]["online"], 3)

    # actions: a member steers, a read-only device does not
    status, data = await ev.post("/api/smarthome/printer/light", {"on": True})
    assert status == 200 and data["light"] is True, data
    await wait_for(lambda: fake.sent("light", "control"))
    assert fake.sent("light", "control")[0]["data"]["status"] == 1
    status, data = await ev.post("/api/smarthome/printer/pause", {})
    assert status == 200, data
    await wait_for(lambda: fake.sent("print", "pause"))
    assert any("/slicer/printer/" in t for t, m in fake.got if m["action"] == "pause")
    status, data = await ev.post("/api/smarthome/printer/speed", {"mode": 7})
    assert status == 400, data
    status, data = await ev.post("/api/smarthome/printer/dry", {"preset": "PETG"})
    assert status == 200, data
    await wait_for(lambda: fake.sent("multiColorBox", "setDry"))
    assert fake.sent("multiColorBox", "setDry")[0]["data"]["multi_color_box"][0]["drying_status"] == {"status": 1, "target_temp": 55, "duration": 360}
    reader = await device_client(core, lu)
    status, data = await reader.post("/api/smarthome/printer/stop", {})
    assert status == 403, data
    assert not fake.sent("print", "stop")
    status, data = await reader.get("/api/smarthome/printer")
    assert status == 200 and data["online"], data

    # the camera through core: on for the first viewer, off a while after the last
    printer_mod.CAMERA_GRACE = 0.3
    status, data = await reader.get("/api/smarthome/printer")
    assert data["cameraUrl"].endswith("/flv") and data["camera"] is False, data

    async def watch(client):
        async with client.session.get(core.base + "/api/smarthome/printer/camera", headers=client.headers) as reply:
            assert reply.status == 200, await reply.text()
            assert reply.headers["Content-Type"] == "video/x-flv"
            return await reply.content.readexactly(4 + 5 * 10)
    first, second = await asyncio.gather(watch(reader), watch(ev))
    assert first.startswith(b"FLV\x01") and second.startswith(b"FLV\x01")
    assert len(fake.sent("video", "startCapture")) == 1
    await wait_for(lambda: fake.sent("video", "stopCapture"), 5)
    assert printer.viewers == 0 and len(fake.sent("video", "stopCapture")) == 1

    # the print ends: a notice for everyone
    fake.project = None
    fake.broadcast("info", "report", dict(fake.info_data(), last_project=dict(PROJECT, state="finished", progress=100)))
    await wait_for(lambda: not printer.printing)
    status, data = await ev.get("/api/smarthome/notices?since=0")
    done = [n for n in data["notices"] if n["kind"] == "print_done"]
    assert done and done[0]["title"] == "Print finished" and done[0]["text"] == "Hanger (Tape)", data
    status, data = await ev.post("/api/smarthome/printer/stop", {})
    assert status == 400 and not fake.sent("print", "stop"), data
    status, view = await ev.get("/api/smarthome/printer")
    assert view["status"] == "Ready" and not view["printing"] and view["progress"] == 0, view

    # the address: only an admin, only the home network; "" forgets it
    status, data = await ev.call("PUT", "/api/smarthome/printer", {"address": "192.168.178.9"})
    assert status == 403, data
    status, data = await lu.call("PUT", "/api/smarthome/printer", {"address": "8.8.8.8"})
    assert status == 400, data
    status, data = await lu.call("PUT", "/api/smarthome/printer", {"address": ""})
    assert status == 200 and not data["configured"] and data["status"] == "Not set up" and not data["online"], data
    assert json.loads((core.state / "printer.json").read_text()) == {"address": ""}
    status, data = await ev.post("/api/smarthome/printer/light", {"on": False})
    assert status == 409, data

    await core.stop()
    await fake.stop()


if __name__ == "__main__":
    run(main)
