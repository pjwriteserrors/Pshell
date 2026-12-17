"""Smart home against a fake Tasmota plug on 127.0.0.1: scan, add (with and
without its web password), the poller's readings, rename, a plug gone
quiet, remove; switching, the schedule (off after, off at), the power alert
and its notice."""
import asyncio
import datetime
import json
import time

from aiohttp import web

from common import Client, Core, free_port, run, wait_for
from pshell_core import smarthome

STATUS = {
    "Status": {"Module": 0, "DeviceName": "Waschmaschine", "FriendlyName": ["Tasmota"], "Power": "1"},
    "StatusFWR": {"Version": "14.3.0(release-tasmota)", "Hardware": "ESP8266EX"},
    "StatusNET": {"Hostname": "tasmota-ABCDEF-1234", "IPAddress": "127.0.0.1", "Mac": "AA:BB:CC:DD:EE:FF"},
    "StatusSNS": {"Time": "2026-11-19T12:00:00", "ENERGY": {"TotalStartTime": "2026-01-01T00:00:00", "Total": 12.345,
                  "Yesterday": 0.8, "Today": 0.42, "Power": 1834, "ApparentPower": 1850, "ReactivePower": 120,
                  "Factor": 0.99, "Voltage": 231, "Current": 7.94}},
    "StatusSTS": {"Uptime": "0T01:02:03", "POWER": "ON", "Wifi": {"SSId": "home", "RSSI": 76, "Signal": -62}},
}


class FakePlug:
    def __init__(self):
        self.port = free_port()
        self.password = ""
        self.up = True
        self.calls = 0
        self.cal = {"VoltageCal": 220, "PowerCal": 12530, "CurrentCal": 3500}
        self.commands = []
        self.runner = None

    async def cm(self, request):
        self.calls += 1
        if not self.up:
            await asyncio.sleep(5)
        if self.password and request.query.get("password") != self.password:
            return web.json_response({"WARNING": "Need user=<username>&password=<password>"}, status=401)
        cmnd = request.query["cmnd"]
        self.commands.append(cmnd)
        energy = STATUS["StatusSNS"]["ENERGY"]
        key, _, arg = cmnd.partition(" ")
        if key in self.cal:
            if arg:
                self.cal[key] = int(arg)
            return web.json_response({key: self.cal[key]})
        if key in ("VoltageSet", "PowerSet", "CurrentSet"):
            field = {"VoltageSet": "Voltage", "PowerSet": "Power", "CurrentSet": "Current"}[key]
            energy[field] = float(arg) / (1000 if key == "CurrentSet" else 1)
            return web.json_response({key + "Cal": 1})
        if key == "Power":
            sts = STATUS["StatusSTS"]
            now = sts["POWER"] == "ON"
            sts["POWER"] = "ON" if (arg == "On" or (arg == "Toggle" and not now)) else "OFF"
            return web.json_response({"POWER": sts["POWER"]})
        assert cmnd == "Status 0", cmnd
        # like a real plug: slow, and the JSON in several chunks
        response = web.StreamResponse(headers={"Content-Type": "application/json"})
        response.enable_chunked_encoding()
        await response.prepare(request)
        text = json.dumps(STATUS).encode()
        for start in range(0, len(text), 700):
            await response.write(text[start:start + 700])
            await asyncio.sleep(0.05)
        await response.write_eof()
        return response

    async def start(self):
        app = web.Application()
        app.router.add_get("/cm", self.cm)
        self.runner = web.AppRunner(app)
        await self.runner.setup()
        await web.TCPSite(self.runner, "127.0.0.1", self.port).start()


async def main():
    smarthome.private_host = lambda value: str(value)
    smarthome.POLL = 0.2
    smarthome.TIMEOUT = 1.5
    plug = FakePlug()
    await plug.start()
    core = Core()
    await core.start()
    home = core.app["smarthome"]
    home.port = plug.port
    core.add_user("lu", "lu password 1", "admin")
    core.add_user("ev", "ev password 1", "user")
    lu, ev = Client(core.base), Client(core.base)
    await lu.login("lu", "lu password 1")
    await ev.login("ev", "ev password 1")

    status, data = await ev.post("/api/smarthome/scan", {"subnet": "127.0.0.0/24"})
    assert status == 403, (status, data)
    status, data = await lu.post("/api/smarthome/scan", {"subnet": "127.0.0.0/24"})
    assert status == 200, data
    assert [f["host"] for f in data["found"]] == ["127.0.0.1"], data
    assert data["found"][0]["name"] == "Waschmaschine" and data["found"][0]["mac"] == "aa:bb:cc:dd:ee:ff"
    assert data["found"][0]["known"] is None
    status, data = await lu.post("/api/smarthome/scan", {"subnet": "8.8.8.0/24"})
    assert status == 400

    status, data = await lu.post("/api/smarthome/devices", {"host": "127.0.0.2"})
    assert status == 404, data
    status, data = await lu.post("/api/smarthome/devices", {"host": "127.0.0.1"})
    assert status == 200, data
    device = data["device"]
    assert device["name"] == "Waschmaschine" and device["online"] and device["on"] is True
    assert device["reading"]["power"] == 1834 and device["reading"]["today"] == 0.42
    assert device["info"]["firmware"].startswith("14.3") and device["info"]["signal"] == -62
    assert not device["locked"]
    status, data = await lu.post("/api/smarthome/devices", {"host": "127.0.0.1"})
    assert status == 409

    status, data = await ev.get("/api/smarthome")
    assert status == 200 and len(data["devices"]) == 1
    STATUS["StatusSNS"]["ENERGY"]["Power"] = 3
    await wait_for(lambda: home.live[device["id"]]["reading"]["power"] == 3, 3)

    status, data = await lu.post("/api/smarthome/scan", {"subnet": "127.0.0.0/24"})
    assert data["found"][0]["known"] == device["id"]

    # what the plug used: its own Today/Yesterday at first, then the growth of Total
    days = home.energy.plugs[device["id"]]["days"]
    today = datetime.date.today()
    assert days[today.isoformat()] == 0.42 and days[(today - datetime.timedelta(days=1)).isoformat()] == 0.8, days
    STATUS["StatusSNS"]["ENERGY"]["Total"] = 12.545
    await wait_for(lambda: abs(days[today.isoformat()] - 0.62) < 1e-6, 3)
    # the tariff is the household's: a member may change it (here: refused only for the value)
    status, data = await ev.call("PATCH", "/api/smarthome/provider", {"price": -2})
    assert status == 400, (status, data)
    status, data = await lu.call("PATCH", "/api/smarthome/provider", {"price": -1})
    assert status == 400
    status, data = await lu.call("PATCH", "/api/smarthome/provider", {"name": "Stadtwerke", "monthly": 50, "price": 30, "base": 12})
    assert status == 200, data
    view = data["provider"]
    assert view["name"] == "Stadtwerke" and view["monthly"] == 50 and view["today"] >= 0.62 and view["month"] >= 0.62
    assert view["cost"] is not None and view["forecast_cost"] > view["cost"] - 1e-9 and view["difference"] == round(50 - view["forecast_cost"], 2)
    assert len(view["days"]) == 30 and view["plugs"][0]["id"] == device["id"]
    status, data = await lu.call("PUT", "/api/smarthome/layout", {"positions": {"provider": [0, -300]}})
    status, data = await ev.get("/api/smarthome")
    assert data["provider"]["y"] == -300 and data["provider"]["name"] == "Stadtwerke"
    status, data = await lu.call("PATCH", "/api/smarthome/provider", {"price": ""})
    assert status == 200 and data["provider"]["cost"] is None and data["provider"]["price"] is None
    home.energy.save(force=True)
    assert json.loads((core.state / "energy.json").read_text())["plugs"][device["id"]]["total"] == 12.545

    # meter readings
    status, data = await ev.call("POST", "/api/smarthome/provider/readings", {"kwh": ""})
    assert status == 400, (status, data)
    ago = (today - datetime.timedelta(days=40)).isoformat()
    status, data = await lu.call("POST", "/api/smarthome/provider/readings", {"kwh": 1000, "day": ago})
    assert status == 200 and data["provider"]["meter"]["now"] >= 1000 and data["provider"]["meter"]["year"] is None, data
    status, data = await lu.call("POST", "/api/smarthome/provider/readings", {"kwh": 900})
    assert status == 409 and data["code"] == "below", data
    status, data = await lu.call("POST", "/api/smarthome/provider/readings", {"kwh": 50, "old": 1200})
    assert status == 200, data
    status, data = await lu.call("PATCH", "/api/smarthome/provider", {"price": 30, "year_from": "01-01"})
    view = data["provider"]
    m = view["meter"]
    assert [r["kwh"] for r in m["readings"]] == [50, 1000] and m["readings"][0]["used"] == 200 and m["readings"][0]["old"] == 1200
    assert view["year_from"] == "01-01" and m["year"]["from"].endswith("-01-01") and len(m["months"]) == 12
    assert m["rate"] > 0 and view["home"] is not None and view["forecast_cost"] is not None
    status, data = await lu.call("PATCH", "/api/smarthome/provider", {"from": "2020-01-01", "price": 40})
    assert data["provider"]["changes"] == [{"from": "2020-01-01", "price": 40}] and data["provider"]["price"] == 40
    status, data = await lu.call("PATCH", "/api/smarthome/provider", {"price": 41})
    assert data["provider"]["changes"] == [{"from": "2020-01-01", "price": 41}] and home.provider["price"] == 30
    status, data = await lu.call("PATCH", "/api/smarthome/provider", {"from": "2020-01-01", "price": ""})
    assert data["provider"]["changes"] == [] and data["provider"]["price"] == 30
    status, data = await lu.call("DELETE", f"/api/smarthome/provider/readings/{m['readings'][0]['id']}")
    assert status == 200 and len(data["provider"]["meter"]["readings"]) == 1
    left = data["provider"]["meter"]["readings"][0]["id"]
    status, data = await lu.call("DELETE", "/api/smarthome/provider/readings/rd_nope")
    assert status == 404
    # the one left is from last month: a notice asks once for this month's
    if datetime.datetime.now().hour >= 9 and today.day > 1:
        await wait_for(lambda: any(n["kind"] == "meter_due" for n in home.notices.items), 12)
        assert home.provider["asked"] == today.strftime("%Y-%m")
    status, data = await lu.call("DELETE", f"/api/smarthome/provider/readings/{left}")
    home.notices.items = [n for n in home.notices.items if n["kind"] != "meter_due"]

    status, data = await lu.call("PATCH", f"/api/smarthome/devices/{device['id']}", {"name": "Wäsche"})
    assert status == 200 and data["device"]["name"] == "Wäsche"

    # switching: at once, and the event says so
    seen = []
    core.app["hub"].listeners.append(lambda kind, d: seen.append((kind, d)))
    power = f"/api/smarthome/devices/{device['id']}/power"
    status, data = await ev.post(power, {"on": False})
    assert status == 403
    status, data = await lu.post(power, {"on": "maybe"})
    assert status == 400
    assert home.find(device["id"])["on_since"], "on since its first reading"
    status, data = await lu.post(power, {"on": False})
    assert status == 200 and data["device"]["on"] is False and data["device"]["on_since"] is None, data
    assert "Power Off" in plug.commands and STATUS["StatusSTS"]["POWER"] == "OFF"
    assert any(k == "smarthome" and d.get("devices") and d["devices"][0]["on"] is False for k, d in seen)
    status, data = await lu.post(power, {"on": "toggle"})
    assert status == 200 and data["device"]["on"] is True and data["device"]["on_since"], data

    # the schedule: off after a while
    path = f"/api/smarthome/devices/{device['id']}/schedule"
    status, data = await ev.call("PUT", path, {"off_after": 1})
    assert status == 403
    status, data = await lu.call("PUT", path, {"off_after": 0})
    assert status == 400
    status, data = await lu.call("PUT", path, {"off_at": "25:00"})
    assert status == 400
    status, data = await lu.call("PUT", path, {"off_after": 1, "off_at": "7:05"})
    assert status == 200 and data["device"]["schedule"] == {"off_after": 1, "off_at": "07:05", "alert_above": None}, data
    status, data = await lu.call("PUT", path, {"off_at": None})
    assert status == 200 and data["device"]["schedule"]["off_at"] is None and data["device"]["schedule"]["off_after"] == 1
    home.find(device["id"])["on_since"] = time.time() - 61
    await wait_for(lambda: STATUS["StatusSTS"]["POWER"] == "OFF", 3)
    await wait_for(lambda: home.live[device["id"]]["on"] is False, 3)
    status, data = await lu.call("PUT", path, {"off_after": None})
    await lu.post(power, {"on": True})

    # the alert: two readings above the limit make one notice, until it drops below again
    STATUS["StatusSNS"]["ENERGY"]["Power"] = 1900
    status, data = await lu.call("PUT", path, {"alert_above": 1500})
    assert status == 200 and data["device"]["schedule"]["alert_above"] == 1500
    await wait_for(lambda: home.notices.items, 3)
    await asyncio.sleep(0.6)
    status, data = await ev.get("/api/smarthome/notices")
    assert status == 200 and len(data["notices"]) == 1, data
    notice = data["notices"][0]
    assert notice["kind"] == "plug_alert" and notice["title"] == "Wäsche draws 1.9 kW" and notice["device"] == device["id"], notice
    assert any(k == "smarthome_notice" and d["notice"]["id"] == notice["id"] for k, d in seen)
    STATUS["StatusSNS"]["ENERGY"]["Power"] = 100
    await wait_for(lambda: not home.alerts[device["id"]]["told"], 3)
    STATUS["StatusSNS"]["ENERGY"]["Power"] = 2400
    await wait_for(lambda: len(home.notices.items) == 2, 3)
    status, data = await ev.get(f"/api/smarthome/notices?since={notice['at']}")
    assert [n["title"] for n in data["notices"]] == ["Wäsche draws 2.4 kW"], data
    assert json.loads((core.state / "smarthome-notices.json").read_text())["notices"][0]["id"] == notice["id"]
    await lu.call("PUT", path, {"alert_above": None})
    STATUS["StatusSNS"]["ENERGY"]["Power"] = 60
    saved = json.loads((core.state / "smarthome.json").read_text())["devices"][0]
    assert saved["schedule"] == {} and saved["on_since"]

    # calibration: voltage alone, then with a load; the plug's own values come back on reset
    path = f"/api/smarthome/devices/{device['id']}/calibrate"
    status, data = await ev.post(path, {"voltage": 230})
    assert status == 403
    status, data = await lu.post(path, {"voltage": 500})
    assert status == 400
    plug.cal["VoltageCal"] = 1950
    status, data = await lu.post(path, {"voltage": 230})
    assert status == 200 and data["device"]["reading"]["voltage"] == 230 and data["device"]["calibrated"], data
    assert plug.commands[-4:-1] == ["VoltageCal", "PowerCal", "CurrentCal"] or "VoltageSet 230" in plug.commands
    status, data = await lu.post(path, {"voltage": 231, "power": 60})
    assert status == 200, data
    assert "PowerSet 60" in plug.commands and "CurrentSet 260" in plug.commands, plug.commands[-6:]
    assert data["device"]["reading"]["power"] == 60
    STATUS["StatusSNS"]["ENERGY"]["Power"] = 0
    await wait_for(lambda: home.live[device["id"]]["reading"]["power"] == 0, 3)
    status, data = await lu.post(path, {"power": 60})
    assert status == 409 and data["code"] == "no_load"
    plug.cal.update(VoltageCal=1, PowerCal=1, CurrentCal=1)
    status, data = await lu.post(path, {"reset": True})
    assert status == 200 and not data["device"]["calibrated"]
    assert plug.cal == {"VoltageCal": 1950, "PowerCal": 12530, "CurrentCal": 3500}, plug.cal

    # a web password set on the plug: polls say so, the password fixes it
    plug.password = "geheim"
    await wait_for(lambda: home.live[device["id"]]["error"] == "password", 3)
    assert not home.live[device["id"]]["online"]
    status, data = await lu.call("PATCH", f"/api/smarthome/devices/{device['id']}", {"password": "geheim"})
    assert status == 200 and data["device"]["online"] and data["device"]["locked"]
    status, data = await ev.get("/api/smarthome")
    assert "password" not in data["devices"][0]
    assert (core.state / "smarthome.json").stat().st_mode & 0o077 == 0

    # adding a locked one without its password
    status, data = await lu.call("DELETE", f"/api/smarthome/devices/{device['id']}")
    assert status == 200
    status, data = await lu.post("/api/smarthome/devices", {"host": "127.0.0.1"})
    assert status == 403 and data["code"] == "password", data
    status, data = await lu.post("/api/smarthome/devices", {"host": "127.0.0.1", "password": "geheim", "name": "Plug"})
    assert status == 200 and data["device"]["name"] == "Plug"
    device = data["device"]

    # gone quiet: offline after a few misses
    plug.up = False
    await wait_for(lambda: not home.live[device["id"]]["online"], 15)
    assert home.live[device["id"]]["error"] == "unreachable"

    status, data = await lu.get("/api/log?kind=smarthome_changed")
    assert status == 200 and len(data["log"] if isinstance(data, dict) else data) >= 4, data

    await lu.close()
    await ev.close()


def schedule_math():
    """off_after and off_at, as pure decisions."""
    at = datetime.datetime(2026, 12, 9, 22, 30).timestamp()
    assert smarthome.off_due({"off_after": 30}, True, at - 1801, at) == "after"
    assert smarthome.off_due({"off_after": 30}, True, at - 1700, at) is None
    assert smarthome.off_due({"off_after": 30}, False, at - 9000, at) is None
    # off at 22:00: on since 21:00 → off; switched on at 22:10 → stays on; once a day
    plan = {"off_at": "22:00"}
    assert smarthome.off_due(plan, True, at - 5400, at) == "at"
    assert smarthome.off_due(plan, True, at - 1200, at) is None
    assert smarthome.off_due(plan, True, at - 5400, at, "2026-12-09") is None
    assert smarthome.off_due(plan, True, at - 5400, at - 3600) is None      # 21:30: not yet
    assert smarthome.watts(1834) == "1.8 kW" and smarthome.watts(640.4) == "640 W"


def energy_math():
    """The bookkeeping and the month's cost at fixed times."""
    import tempfile
    from pathlib import Path
    noon = lambda d: datetime.datetime(2026, 11, d, 12).timestamp()
    energy = smarthome.Energy(Path(tempfile.mkdtemp()) / "energy.json")
    energy.note("a", {"total": 100.0, "today": 1.0, "yesterday": 2.0}, noon(10))
    assert energy.plugs["a"]["days"] == {"2026-11-10": 1.0, "2026-11-09": 2.0}
    energy.note("a", {"total": 101.5}, noon(10))
    energy.note("a", {"total": 101.4}, noon(11))           # lost a little while unplugged
    energy.note("a", {"total": 103.4}, noon(11))
    energy.note("a", {"total": 0.25}, noon(12))            # counter reset
    assert energy.plugs["a"]["days"] == {"2026-11-09": 2.0, "2026-11-10": 2.5, "2026-11-11": 2.0, "2026-11-12": 0.25}

    class Hub:
        def emit(self, *a, **k): pass
    home = smarthome.SmartHome(tempfile.mkdtemp(), Hub())
    home.devices = [{"id": "a", "host": "x", "name": "A"}]
    home.energy = energy
    home.provider = {"monthly": 40, "price": 30, "base": 15}
    view = home.provider_view(noon(12))
    # known since Nov 1? no: since Nov 9 (its first day with numbers) → but only days of this month count
    assert view["month"] == 6.75 and view["since"] == "2026-11-09", view
    covered = 3.5                                          # Nov 9 00:00 → Nov 12 12:00
    assert view["forecast"] == round(6.75 / covered * 30, 2)
    assert view["forecast_cost"] == round(6.75 / covered * 30 * 0.30 + 15, 2)
    assert view["cost"] == round(6.75 * 0.30 + 15 * (11.5 / 30), 2)
    assert view["difference"] == round(40 - view["forecast_cost"], 2)
    assert view["today"] == 0.25 and view["yesterday"] == 2.0


def meter_math():
    """The mockup's year: monthly readings from Mar 1, no plugs; then plugs that fill the gap after the last one."""
    from pshell_core import meter

    def at(y, m, d, h=12):
        return datetime.datetime(y, m, d, h).timestamp()
    values = [(3, 11820), (4, 12106), (5, 12354), (6, 12575), (7, 12779), (8, 12977), (9, 13180), (10, 13409), (11, 13670), (12, 13968)]
    provider = {"price": 31, "base": 12.5, "monthly": 85, "year_from": "03-01",
                "readings": [{"id": f"r{m}", "at": at(2026, m, 1), "kwh": k} for m, k in values]}

    def none(day):
        return 0.0
    none.first = None
    now = at(2026, 12, 14, 12)
    home = meter.Meter(provider, none, now)
    view = home.view()
    rate = (13968 - 13670) / 30
    assert view["readings"][0]["used"] == 298 and view["readings"][0]["per_day"] == round(rate, 2)
    assert abs(view["now"] - (13968 + rate * 13)) < 0.2, view["now"]
    year = view["year"]
    assert year["from"] == "2026-03-01" and year["to"] == "2027-03-01"
    # Dec 1 → Mar 1: the recent rate (no year before to shape it)
    expect = (13968 - 11820) + rate * 90
    assert abs(year["kwh"] - expect) < 1, (year["kwh"], expect)
    assert abs(year["cost"] - (expect * 0.31 + 12.5 * 12)) < 0.5, year
    assert year["payments"] == 1020 and year["paid"] == 850 and year["back"] == round(year["cost"] - 1020, 2)
    assert [m["part"] for m in view["months"]] == ["past"] * 9 + ["now", "future", "future"]
    assert view["months"][0]["kwh"] == 286 and view["months"][9]["month"] == "2026-12"
    month = home.month()
    assert abs(month["forecast"] - rate * 31) < 0.5 and abs(month["kwh"] - rate * 13.5) < 0.5
    # a new price from Jan 1 makes the year dearer
    dearer = meter.Meter(provider | {"changes": [{"from": "2027-01-01", "price": 41}]}, none, now).view()["year"]
    assert abs(dearer["cost"] - year["cost"] - rate * 59 * 0.10) < 0.5

    # plugs: 4 kWh a day since Nov 1; the rest of the home is the meter's 9.93/day minus that
    def plugs(day):
        return 4.0 if day >= "2026-11-01" else 0.0
    plugs.first = "2026-11-01"
    with_plugs = meter.Meter(provider | {"readings": provider["readings"][-2:]}, plugs, now)
    assert abs(with_plugs.rest - (rate - 4)) < 0.01
    # since Dec 1 noon: half of Dec 1, Dec 2–13, today's count so far (the fake: 4) + the rest for 13 days
    assert abs(with_plugs.view()["now"] - (13968 + 2 + 48 + 4 + (rate - 4) * 13)) < 0.3

    # a year back shapes what is ahead: last winter twice the summer
    year_ago = [{"id": "a", "at": at(2025, 11, 1), "kwh": 0}, {"id": "b", "at": at(2025, 12, 1), "kwh": 300},
                {"id": "c", "at": at(2026, 3, 1), "kwh": 1200}, {"id": "d", "at": at(2026, 11, 1), "kwh": 2400},
                {"id": "e", "at": at(2026, 12, 1), "kwh": 2700}]
    shaped = meter.Meter({"readings": year_ago}, none, at(2026, 12, 1, 12))
    assert abs(shaped.ahead(at(2027, 1, 1, 12)) - 300) < 15

    # reminders and adding
    assert meter.due(provider, at(2027, 1, 2, 10)) and not meter.due(provider, at(2027, 1, 2, 8))
    assert not meter.due(provider | {"asked": "2027-01"}, at(2027, 1, 2, 10)) and not meter.due(provider, at(2026, 12, 20))
    try:
        meter.add_reading(provider, 13000, at(2026, 12, 14))
        raise AssertionError("lower accepted")
    except LookupError as error:
        assert error.args[0]["kwh"] == 13968
    readings = meter.add_reading(provider, 14000, at(2026, 12, 1, 18))     # same day: replaced
    assert len(readings) == 10 and readings[-1]["kwh"] == 14000


if __name__ == "__main__":
    schedule_math()
    energy_math()
    meter_math()
    run(main)
