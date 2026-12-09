"""What the phone's calendar app needs from core's calendar (calendar.py,
caldav.py, ics.py) against a faked Baikal (its sqlite, a small CalDAV
server): guests and organizer of an event, a calendar's events as series
(RRULE, EXDATE, changed repetitions) for Android's calendar storage, RRULE
and EXDATE written through, and the `calendar` / `contacts` events when
Baikal's sync tokens move – by core's own writes at once, by any other
client at the next look."""
import os
import sqlite3
import zoneinfo

os.environ["TZ"] = "Europe/Berlin"

from aiohttp import web  # noqa: E402

from common import Client, Core, free_port, run  # noqa: E402
from pshell_core import calendar as calmod, ics  # noqa: E402
from pshell_core.calendar import digest  # noqa: E402

BAIKAL_SCHEMA = """
CREATE TABLE users (id INTEGER PRIMARY KEY, username TEXT, digesta1 TEXT);
CREATE TABLE principals (id INTEGER PRIMARY KEY, uri TEXT, email TEXT, displayname TEXT);
CREATE TABLE calendars (id INTEGER PRIMARY KEY, synctoken INTEGER, components TEXT);
CREATE TABLE calendarinstances (id INTEGER PRIMARY KEY, calendarid INTEGER, principaluri TEXT, access INTEGER,
    displayname TEXT, uri TEXT, description TEXT, calendarorder INTEGER, calendarcolor TEXT, timezone TEXT,
    transparent INTEGER, share_href TEXT, share_displayname TEXT, share_invitestatus INTEGER);
CREATE TABLE addressbooks (id INTEGER PRIMARY KEY, principaluri TEXT, displayname TEXT, uri TEXT, description TEXT,
    synctoken INTEGER);
"""

ZONE = zoneinfo.ZoneInfo("Europe/Berlin")
NOW = ics.dt.datetime(2026, 12, 8, 9, 0, tzinfo=ics.dt.timezone.utc)

MEETING = """BEGIN:VCALENDAR\r
VERSION:2.0\r
BEGIN:VEVENT\r
UID:meet-1\r
DTSTART;TZID=Europe/Berlin:20261208T140000\r
DTEND;TZID=Europe/Berlin:20261208T153000\r
SUMMARY:Workshop Kunde Meyer\r
RRULE:FREQ=WEEKLY;BYDAY=TU;UNTIL=20270131T230000Z\r
EXDATE;TZID=Europe/Berlin:20261222T140000,20261229T140000\r
ORGANIZER;CN=Tom Meyer:mailto:tom@meyer.de\r
ATTENDEE;CN="Meyer, Tom";PARTSTAT=ACCEPTED;ROLE=CHAIR:mailto:tom@meyer.de\r
ATTENDEE;CN=Sara K;PARTSTAT=TENTATIVE:MAILTO:sara@x.de\r
ATTENDEE;RSVP=TRUE:mailto:jb@x.de\r
BEGIN:VALARM\r
ACTION:DISPLAY\r
TRIGGER:-PT30M\r
END:VALARM\r
END:VEVENT\r
BEGIN:VEVENT\r
UID:meet-1\r
RECURRENCE-ID;TZID=Europe/Berlin:20261215T140000\r
DTSTART;TZID=Europe/Berlin:20261215T160000\r
DTEND;TZID=Europe/Berlin:20261215T170000\r
SUMMARY:Workshop (later)\r
END:VEVENT\r
END:VCALENDAR\r
"""


def offline():
    # guests in the unrolled list and in the series
    events = ics.expanded(MEETING, ZONE)
    first = events[0]
    assert first["attendees"] == [
        {"name": "Meyer, Tom", "email": "tom@meyer.de", "status": "accepted"},
        {"name": "Sara K", "email": "sara@x.de", "status": "tentative"},
        {"name": "", "email": "jb@x.de", "status": "needs-action"},
    ], first["attendees"]
    assert first["organizer"] == {"name": "Tom Meyer", "email": "tom@meyer.de"}
    assert events[1]["attendees"] == [] and events[1]["organizer"] is None
    series = ics.describe(MEETING, ZONE)
    assert len(series["attendees"]) == 3 and series["organizer"]["email"] == "tom@meyer.de"
    assert series["repeat"] == "custom" and series["title"] == "Workshop Kunde Meyer"

    # the object as a phone's calendar keeps it
    obj = ics.objects(MEETING, ZONE)
    assert obj["rrule"] == "FREQ=WEEKLY;BYDAY=TU;UNTIL=20270131T230000Z", obj
    assert obj["exdates"] == ["2026-12-22T14:00", "2026-12-29T14:00"], obj["exdates"]
    assert obj["start"] == "2026-12-08T14:00" and obj["end"] == "2026-12-08T15:30" and obj["reminder"] == 30
    assert [o["recurrence"] for o in obj["overrides"]] == ["2026-12-15T14:00"]
    assert obj["overrides"][0]["start"] == "2026-12-15T16:00" and obj["overrides"][0]["title"] == "Workshop (later)"
    day = ics.objects("BEGIN:VCALENDAR\r\nBEGIN:VEVENT\r\nUID:d\r\nDTSTART;VALUE=DATE:20261224\r\nDTEND;VALUE=DATE:20261227\r\n"
                      "SUMMARY:Weihnachten\r\nRRULE:FREQ=YEARLY\r\nEXDATE;VALUE=DATE:20271224\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n", ZONE)
    assert day["allDay"] and day["start"] == "2026-12-24" and day["end"] == "2026-12-27" and day["exdates"] == ["2027-12-24"], day
    assert ics.objects("BEGIN:VCALENDAR\r\nBEGIN:VTODO\r\nUID:t\r\nEND:VTODO\r\nEND:VCALENDAR\r\n", ZONE) is None

    # RRULE and EXDATE through, a new one and an edit; attendees stay
    uid, text = ics.build({"title": "Yoga", "allDay": False, "start": "2026-12-09T18:00", "end": "2026-12-09T19:00",
                           "rrule": "FREQ=WEEKLY;INTERVAL=2;BYDAY=WE", "exdates": ["2026-12-23T18:00"]}, ZONE, NOW)
    assert "RRULE:FREQ=WEEKLY;INTERVAL=2;BYDAY=WE\r\n" in text and "EXDATE;TZID=Europe/Berlin:20261223T180000" in text, text
    assert ics.describe(text, ZONE)["repeat"] == "custom"
    edited = ics.edit(MEETING, {"title": "Workshop", "allDay": False, "start": "2026-12-08T14:00", "end": "2026-12-08T15:00",
                                "rrule": "FREQ=WEEKLY;COUNT=4", "exdates": []}, ZONE, NOW)
    obj = ics.objects(edited, ZONE)
    assert obj["rrule"] == "FREQ=WEEKLY;COUNT=4" and obj["exdates"] == [] and len(obj["attendees"]) == 3, obj
    assert len(obj["overrides"]) == 1                           # the changed repetition stays
    kept = ics.edit(MEETING, {"title": "Workshop", "allDay": False, "start": "2026-12-08T14:00", "end": "2026-12-08T15:00"}, ZONE, NOW)
    assert ics.objects(kept, ZONE)["rrule"].startswith("FREQ=WEEKLY;BYDAY=TU") and len(ics.objects(kept, ZONE)["exdates"]) == 2
    gone = ics.edit(MEETING, {"title": "W", "allDay": False, "start": "2026-12-08T14:00", "end": "2026-12-08T15:00", "rrule": ""}, ZONE, NOW)
    assert "RRULE" not in gone.split("BEGIN:VEVENT", 2)[1]
    _, text = ics.build({"title": "Frei", "allDay": True, "start": "2026-12-24", "end": "2026-12-25", "rrule": "FREQ=YEARLY",
                         "exdates": ["2027-12-24T00:00"]}, ZONE, NOW)
    assert "EXDATE;VALUE=DATE:20271224" in text, text
    for bad in ("FREQ=WEEKLY\r\nATTENDEE:mailto:x", "BYDAY=MO", "FREQ=SOMETIMES"):
        try:
            ics.build({"title": "x", "allDay": True, "start": "2026-12-24", "end": "2026-12-25", "rrule": bad}, ZONE, NOW)
            raise AssertionError(f"took {bad!r}")
        except ics.Failed:
            pass


class FakeCalDav:
    """PUT, GET, DELETE of events and REPORT of a calendar; every write moves
    the calendar's sync token in Baikal's sqlite, as Sabre does"""

    def __init__(self, db):
        self.db = db
        self.port = free_port()
        self.base = f"http://127.0.0.1:{self.port}/dav.php"
        self.items = {}          # path → (text, etag)
        self.runner = None
        self.calendars = {"/dav.php/calendars/lu/default/": 1, "/dav.php/calendars/anna/shared-lu/": 1, "/dav.php/calendars/anna/default/": 2}

    def bump(self, path):
        folder = path.rsplit("/", 1)[0] + "/"
        conn = sqlite3.connect(self.db)
        conn.execute("UPDATE calendars SET synctoken = synctoken + 1 WHERE id=?", (self.calendars[folder],))
        conn.commit()
        conn.close()

    async def handle(self, request):
        path = request.path
        if request.method == "PUT":
            if request.headers.get("If-None-Match") == "*" and path in self.items:
                return web.Response(status=412)
            etag = f'"{len(self.items) + 1}-{abs(hash(path)) % 1000}"'
            self.items[path] = ((await request.read()).decode(), etag)
            self.bump(path)
            return web.Response(status=201, headers={"ETag": etag})
        if request.method == "GET":
            if path not in self.items:
                return web.Response(status=404)
            text, etag = self.items[path]
            return web.Response(text=text, headers={"ETag": etag}, content_type="text/calendar")
        if request.method == "DELETE":
            if self.items.pop(path, None) is None:
                return web.Response(status=404)
            self.bump(path)
            return web.Response(status=204)
        if request.method == "REPORT":
            parts = []
            for href, (text, etag) in self.items.items():
                if href.startswith(path):
                    data = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\r", "&#13;")
                    parts.append(f'<d:response><d:href>{href}</d:href><d:propstat><d:prop><d:getetag>{etag.replace(chr(34), "&quot;")}</d:getetag>'
                                 f'<c:calendar-data>{data}</c:calendar-data></d:prop></d:propstat></d:response>')
            return web.Response(status=207, content_type="application/xml",
                                text='<?xml version="1.0"?><d:multistatus xmlns:d="DAV:" xmlns:c="urn:ietf:params:xml:ns:caldav">'
                                + "".join(parts) + "</d:multistatus>")
        return web.Response(status=404)

    async def start(self):
        app = web.Application()
        app.router.add_route("*", "/{tail:.*}", self.handle)
        self.runner = web.AppRunner(app)
        await self.runner.setup()
        await web.TCPSite(self.runner, "127.0.0.1", self.port).start()


async def server():
    core = Core()
    db = core.tmp / "baikal.sqlite"
    conn = sqlite3.connect(db)
    conn.executescript(BAIKAL_SCHEMA)
    conn.execute("INSERT INTO users(username, digesta1) VALUES ('lu', ?)", (digest("lu", "BaikalDAV", "lu dav pw"),))
    conn.execute("INSERT INTO principals(uri, email, displayname) VALUES ('principals/lu', 'lu@x.de', 'lu')")
    conn.execute("INSERT INTO calendars(id, synctoken, components) VALUES (1, 1, 'VEVENT'), (2, 1, 'VEVENT')")
    conn.execute("INSERT INTO calendarinstances(calendarid, principaluri, access, displayname, uri) VALUES "
                 "(1, 'principals/lu', 1, 'Main', 'default'), (1, 'principals/anna', 3, 'Main of lu', 'shared-lu'), "
                 "(2, 'principals/anna', 1, 'Anna', 'default')")
    conn.execute("INSERT INTO addressbooks(principaluri, displayname, uri, synctoken) VALUES ('principals/lu', 'Contacts', 'default', 1)")
    conn.commit()
    dav = FakeCalDav(db)
    await dav.start()
    core.config.baikal_db = db
    core.config.baikal_config = core.tmp / "baikal.yaml"
    core.config.baikal_url = dav.base
    await core.start()
    core.add_user("lu", "lu password 1", "admin")
    core.add_user("anna", "anna password 1")
    hub = core.app["hub"]
    sent = []
    emit = hub.emit

    def spy(kind, to=None, **data):
        sent.append((kind, frozenset(to or ()), data))
        return emit(kind, to=to, **data)
    hub.emit = spy
    lu = Client(core.base)
    try:
        await lu.login("lu", "lu password 1")
        status, _ = await lu.post("/api/calendar/account", {"password": "lu dav pw"})
        assert status == 200
        await calmod.announce(core.app)           # the first look (also made at start) only takes note
        sent.clear()

        # core writes: the owner and the sharee hear it at once, each with their own href
        status, made = await lu.post("/api/calendar/event", {"calendar": "/dav.php/calendars/lu/default/", "title": "Yoga", "allDay": False,
                                                              "start": "2026-12-09T18:00", "end": "2026-12-09T19:00",
                                                              "rrule": "FREQ=WEEKLY;BYDAY=WE", "exdates": ["2026-12-16T18:00"], "reminder": 10})
        assert status == 200, made
        cal = [(to, data["calendar"]) for kind, to, data in sent if kind == "calendar"]
        assert sorted(cal, key=lambda c: c[1]) == [(frozenset({"anna"}), "/dav.php/calendars/anna/shared-lu/"), (frozenset({"lu"}), "/dav.php/calendars/lu/default/")], sent
        sent.clear()
        await calmod.announce(core.app)
        assert not sent, sent                                       # told once

        # the calendar as series, for the phone's calendar storage
        dav.items["/dav.php/calendars/lu/default/meet.ics"] = (MEETING, '"m1"')
        status, data = await lu.get("/api/calendar/objects?calendar=/dav.php/calendars/lu/default/")
        assert status == 200 and data["zone"] == "Europe/Berlin", data
        by = {o["uid"].split("@")[0] if "@" in o["uid"] else o["uid"]: o for o in data["objects"]}
        yoga = next(o for o in data["objects"] if o["title"] == "Yoga")
        assert yoga["href"] == made["href"] and yoga["rrule"] == "FREQ=WEEKLY;BYDAY=WE" and yoga["exdates"] == ["2026-12-16T18:00"], yoga
        assert yoga["reminder"] == 10 and yoga["etag"].startswith('"'), yoga
        assert by["meet-1"]["etag"] == '"m1"' and len(by["meet-1"]["overrides"]) == 1 and len(by["meet-1"]["attendees"]) == 3
        status, _ = await lu.get("/api/calendar/objects?calendar=/dav.php/calendars/anna/default/")
        assert status == 403                                        # not in lu's home
        status, data = await lu.get(f"/api/calendar/event?href={made['href']}")
        assert data["event"]["attendees"] == [] and data["event"]["organizer"] is None and data["event"]["repeat"] == "custom", data

        # an edit through, then deleted
        sent.clear()
        status, _ = await lu.post("/api/calendar/event", {"href": made["href"], "etag": data["etag"], "title": "Yoga", "allDay": False,
                                                          "start": "2026-12-09T18:30", "end": "2026-12-09T19:30", "rrule": "", "exdates": []})
        assert status == 200
        vevent = dav.items[made["href"]][0].split("BEGIN:VEVENT", 1)[1]
        assert "RRULE" not in vevent and "EXDATE" not in vevent, vevent
        assert sum(1 for kind, _, _ in sent if kind == "calendar") == 2
        sent.clear()
        status, _ = await lu.call("DELETE", f"/api/calendar/event?href={made['href']}")
        assert status == 200 and any(kind == "calendar" for kind, _, _ in sent)

        # another client (DAVx5) writes to Baikal: the next look tells only those who have that calendar
        sent.clear()
        conn.execute("UPDATE calendars SET synctoken = synctoken + 1 WHERE id=2")
        conn.commit()
        await calmod.announce(core.app)
        assert [(kind, to, data) for kind, to, data in sent] == [("calendar", frozenset({"anna"}), {"calendar": "/dav.php/calendars/anna/default/"})], sent

        # a new calendar and one gone are changes too
        sent.clear()
        conn.execute("INSERT INTO calendars(id, synctoken, components) VALUES (3, 1, 'VEVENT')")
        conn.execute("INSERT INTO calendarinstances(calendarid, principaluri, access, displayname, uri) VALUES (3, 'principals/lu', 1, 'Work', 'work')")
        conn.commit()
        await calmod.announce(core.app)
        assert [d["calendar"] for k, _, d in sent if k == "calendar"] == ["/dav.php/calendars/lu/work/"], sent
        sent.clear()
        conn.execute("DELETE FROM calendarinstances WHERE calendarid=3")
        conn.commit()
        await calmod.announce(core.app)
        assert [d["calendar"] for k, _, d in sent if k == "calendar"] == ["/dav.php/calendars/lu/work/"], sent

        # an address book changed: `contacts` to its member (nothing cached: at once)
        sent.clear()
        conn.execute("UPDATE addressbooks SET synctoken = synctoken + 1 WHERE principaluri='principals/lu'")
        conn.commit()
        await calmod.announce(core.app)
        assert [(k, to) for k, to, _ in sent] == [("contacts", frozenset({"lu"}))], sent
        sent.clear()
        await calmod.announce(core.app)
        assert not sent
    finally:
        conn.close()
        await lu.close()
        await core.stop()
        await dav.runner.cleanup()


async def main():
    offline()
    await server()


run(main)
