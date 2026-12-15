"""Filament (filament.py) against the fake Kobra of test_printer: spools,
weighing, the forecast with a swap and a colour change, a print followed
layer by layer (the warning, the pause at the swap, the next spool, resume),
what the end takes off, the low notice, rights. Never the real printer."""
import json

from common import device_client, Client, Core, run, wait_for
from test_printer import PROJECT, FakePrinter

FILE = PROJECT["filename"]
LAYERS = [round(5.0 * (n + 1), 2) for n in range(100)]      # 5 g a layer, 500 g
SECONDS = [60 * (n + 1) for n in range(100)]                # a minute a layer


async def main():
    fake = FakePrinter()
    fake.project = dict(PROJECT, curr_layer=1, total_layers=100, remain_time=100, progress=1)
    await fake.start()
    core = Core()
    (core.state / "printer.json").write_text(json.dumps({"address": "127.0.0.1"}))
    await core.start()
    printer = core.app["smarthome"].printer
    printer.info_port, printer.mqtt_port, printer.tls = fake.http_port, fake.mqtt_port, False
    events = []
    core.app["hub"].listeners.append(lambda kind, data: events.append(kind))
    printer.wake.set()
    core.add_user("lu", "lu password 1", "admin")
    lu = Client(core.base)
    await lu.login("lu", "lu password 1")
    await wait_for(lambda: printer.online and printer.project, 10)
    base = "/api/smarthome/filament"

    # spools: the brand's empty spool is remembered, weighing takes it off
    status, data = await lu.post(base + "/spools", {"material": "PLA Matte", "colour": "#2B2B33", "name": "Galaxy Black",
                                                    "brand": "Sunlu", "net": 1000, "tare": 240, "price": 19.99})
    assert status == 200 and len(data["made"]) == 1, data
    black = data["made"][0]
    status, data = await lu.post(base + "/spools", {"material": "PLA Matte", "colour": "#2b2b33", "name": "Galaxy Black",
                                                    "brand": "Sunlu", "price": 19.99, "count": 2})
    assert status == 200 and len(data["made"]) == 2, data
    black2, black3 = data["made"]
    status, data = await lu.post(base + "/spools", {"material": "PLA", "colour": "#e9e2d0", "name": "Bone White",
                                                    "brand": "Elegoo", "left": 86, "tare": 182})
    white = data["made"][0]
    status, data = await lu.post(base + "/spools", {"colour": "red"})
    assert status == 400, data
    status, data = await lu.post(base + f"/spools/{black}/weigh", {"gross": 652})
    assert status == 200, data
    spool = next(s for s in data["spools"] if s["id"] == black)
    assert spool["left"] == 412 and spool["percent"] == .412 and spool["opened"] and spool["base"] == "PLA", spool
    assert spool["value"] == round(.412 * 19.99, 2) and spool["log"][-1]["kind"] == "weigh", spool
    assert next(s for s in data["spools"] if s["id"] == black2)["tare"] == 240       # the brand's
    status, data = await lu.call("PATCH", base + f"/spools/{black3}", {"left": 0})
    assert status == 200 and next(s for s in data["spools"] if s["id"] == black3)["empty"], data
    white_view = next(s for s in data["spools"] if s["id"] == white)
    assert white_view["low"] and not white_view["empty"], white_view
    assert data["stock"]["count"] == 3 and data["stock"]["grams"] == 412 + 1000 + 86, data["stock"]
    status, data = await lu.post(base + "/load", {"id": black})
    assert data["loaded"] == black, data
    status, data = await lu.call("PUT", base + "/jobs", {"jobs": [{"name": "Clips", "grams": 38, "material": "PLA"},
                                                                    {"name": "Big", "grams": 900}]})
    status, data = await lu.get(base)
    assert next(s for s in data["spools"] if s["id"] == black)["fits"] == ["Clips"], data

    # the forecast: 412 g − 15 g buffer cover 79 layers, then the full one of the same colour
    status, fc = await lu.post(base + "/forecast", {"layers": LAYERS, "seconds": SECONDS})
    assert status == 200, fc
    assert [(s["spool"], s["from"], s["to"], s["kind"]) for s in fc["segments"]] == [(black, 1, 79, "start"), (black2, 80, 100, "swap")], fc
    assert fc["swaps"] == [{"layer": 80, "seconds": 79 * 60, "spool": black2}] and fc["short"] == 0, fc
    assert fc["cost"] == round(500 * 19.99 / 1000, 2), fc
    # a colour change by height; white is too short for its part, nothing else white
    status, fc = await lu.post(base + "/forecast", {"layers": LAYERS, "seconds": SECONDS,
                                                    "segments": [{"spool": white, "from": 1}, {"spool": black2, "from": 51}]})
    assert [(s["spool"], s["from"], s["to"]) for s in fc["segments"]] == [(white, 1, 14), ("", 15, 50), (black2, 51, 100)], fc
    assert fc["short"] == 180 and [s["layer"] for s in fc["swaps"]] == [15, 51] and fc["swaps"][1]["change"], fc
    status, fc = await lu.post(base + "/forecast", {"layers": [3, 2]})
    assert status == 400, fc

    # the print: warned some minutes before, paused at the swap, the next spool, resumed
    status, plan = await lu.post(base + "/plan", {"file": FILE, "name": "Desk Organizer", "layers": LAYERS, "seconds": SECONDS})
    assert status == 200 and plan["swaps"][0]["layer"] == 80, plan
    fake.broadcast("print", "report", {"progress": 60, "curr_layer": 60, "total_layers": 100, "remain_time": 40, "filename": FILE})
    await wait_for(lambda: printer.filament.plan["layer"] == 60)
    status, data = await lu.get("/api/smarthome/notices?since=0")
    assert not [n for n in data["notices"] if n["kind"].startswith("spool_swap")], data
    fake.broadcast("print", "report", {"progress": 75, "curr_layer": 75, "total_layers": 100, "remain_time": 25, "filename": FILE})
    await wait_for(lambda: printer.filament.plan["warned"])
    status, data = await lu.get("/api/smarthome/notices?since=0")
    soon = [n for n in data["notices"] if n["kind"] == "spool_swap_soon"]
    assert soon and soon[0]["title"] == "Spool swap in 4 min" and "layer 80" in soon[0]["text"], data
    status, data = await lu.get(base)
    assert data["plan"]["swaps"][0]["secondsAhead"] == 240, data["plan"]
    assert next(s for s in data["spools"] if s["id"] == black)["left"] == 412 - 375, data   # live
    assert not fake.sent("print", "pause")
    fake.broadcast("print", "report", {"progress": 80, "curr_layer": 80, "total_layers": 100, "remain_time": 20, "filename": FILE})
    await wait_for(lambda: fake.sent("print", "pause"))
    await wait_for(lambda: printer.filament.plan["waiting"])
    assert printer.filament.plan["waiting"]["spool"] == black2
    status, data = await lu.get("/api/smarthome/notices?since=0")
    assert [n for n in data["notices"] if n["kind"] == "spool_swap" and n["title"] == "Printer paused · load Galaxy Black"], data
    fake.broadcast("print", "report", {"progress": 80, "curr_layer": 80, "total_layers": 100, "remain_time": 20, "filename": FILE})
    status, data = await lu.post(base + "/load", {"id": black2, "resume": True})
    assert status == 200 and data["loaded"] == black2 and not data["plan"]["waiting"], data
    await wait_for(lambda: fake.sent("print", "resume"))
    assert len(fake.sent("print", "pause")) == 1

    # it ends: what was printed comes off each spool, the print is logged, black runs low
    fake.project = None
    fake.broadcast("info", "report", dict(fake.info_data(), last_project=dict(PROJECT, state="finished", progress=100)))
    await wait_for(lambda: printer.filament.plan is None)
    status, data = await lu.get(base)
    left = {s["id"]: s["left"] for s in data["spools"]}
    assert left[black] == 17 and left[black2] == 895, left
    last = data["prints"][-1]
    assert last["name"] == "Desk Organizer" and last["result"] == "finished" and last["grams"] == 500, last
    assert {s["spool"]: s["grams"] for s in last["spools"]} == {black: 395, black2: 105}, last
    status, data = await lu.get("/api/smarthome/notices?since=0")
    assert [n for n in data["notices"] if n["kind"] == "filament_low" and n["title"] == "Galaxy Black PLA Matte · 17 g left"], data
    assert "filament_low" in events and "filament" in events

    # a read-only device reads, does not change
    reader = await device_client(core, lu)
    status, data = await reader.get(base)
    assert status == 200 and len(data["spools"]) == 4, data
    status, data = await reader.post(base + "/spools", {"name": "x"})
    assert status == 403, data
    status, data = await lu.call("DELETE", base + f"/spools/{black3}")
    assert status == 200 and len(data["spools"]) == 3, data
    saved = json.loads((core.state / "filament.json").read_text())
    assert len(saved["spools"]) == 3 and saved["brands"] == {"Sunlu": 240, "Elegoo": 182}, saved["brands"]

    await core.stop()
    await fake.stop()


run(main)
