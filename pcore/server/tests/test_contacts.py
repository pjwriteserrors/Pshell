"""Contacts (contacts.py) from a faked Baikal (its sqlite for the account, a
small CardDAV server for the cards): the vCard fields, the list and one
contact with its gift ideas, a device of the member, the cache and `fresh`,
the `contacts` event, gift ideas linked to a contact following its name and
birthday, `missing` once it is gone, free text linked by name, no account."""
import datetime as dt
import hashlib
import json
import os
import sqlite3
import time
import urllib.parse

os.environ["TZ"] = "Europe/Berlin"

from aiohttp import web  # noqa: E402

from common import Client, Core, free_port, run  # noqa: E402
from pshell_core import contacts as mod  # noqa: E402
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


def card(uid, fn, bday="", extra=""):
    return ("BEGIN:VCARD\r\nVERSION:3.0\r\n" + (f"UID:{uid}\r\n" if uid else "") + f"FN:{fn}\r\nN:;{fn};;;\r\n"
            + (f"BDAY:{bday}\r\n" if bday else "") + extra + "END:VCARD\r\n")


def tag(text):
    return '"' + hashlib.sha1(text.encode()).hexdigest()[:10] + '"'


class FakeDav:
    """PROPFIND of the address book home, REPORT of each book, GET/PUT/DELETE
    of a card with etags (a hash of the text) and If-Match/If-None-Match"""

    def __init__(self):
        self.port = free_port()
        self.base = f"http://127.0.0.1:{self.port}/dav.php"
        self.books = {"default": {}, "work": {}}
        self.reports = 0
        self.puts = []
        self.runner = None

    async def handle(self, request):
        path = request.path
        if request.method == "PROPFIND" and path.startswith("/dav.php/addressbooks/"):
            user = path.split("/")[3]
            parts = [f'<d:response><d:href>/dav.php/addressbooks/{user}/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/>'
                     '</d:resourcetype></d:prop></d:propstat></d:response>']
            for name in (self.books if user == "lu" else {"default": {}}):
                parts.append(f'<d:response><d:href>/dav.php/addressbooks/{user}/{name}/</d:href><d:propstat><d:prop><d:resourcetype>'
                             '<d:collection/><card:addressbook/></d:resourcetype></d:prop></d:propstat></d:response>')
            return self.multi(parts)
        if request.method == "REPORT":
            self.reports += 1
            name = path.rstrip("/").rsplit("/", 1)[-1]
            parts = []
            for href, text in (self.books.get(name, {}) if "/lu/" in path else {}).items():
                data = text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\r", "&#13;")
                parts.append(f'<d:response><d:href>/dav.php/addressbooks/lu/{name}/{href}</d:href><d:propstat><d:prop>'
                             f'<d:getetag>{tag(text)}</d:getetag><card:address-data>{data}</card:address-data></d:prop></d:propstat></d:response>')
            return self.multi(parts)
        bits = path.split("/")
        if len(bits) == 6 and bits[3] == "lu" and request.method in ("GET", "PUT", "DELETE"):
            book, name = self.books.get(bits[4]), bits[5]
            if book is None:
                return web.Response(status=404)
            have = book.get(name)
            match, none = request.headers.get("If-Match"), request.headers.get("If-None-Match")
            if (match and (have is None or tag(have) != match)) or (none == "*" and have is not None):
                return web.Response(status=412)
            if request.method == "GET":
                return web.Response(status=404) if have is None else web.Response(text=have, headers={"ETag": tag(have)}, content_type="text/vcard")
            if request.method == "DELETE":
                if have is None:
                    return web.Response(status=404)
                del book[name]
                return web.Response(status=204)
            text = await request.text()
            self.puts.append(text)
            book[name] = text
            return web.Response(status=201 if have is None else 204, headers={"ETag": tag(text)})
        return web.Response(status=404)

    @staticmethod
    def multi(parts):
        return web.Response(status=207, content_type="application/xml",
                            text='<?xml version="1.0"?><d:multistatus xmlns:d="DAV:" xmlns:card="urn:ietf:params:xml:ns:carddav">'
                            + "".join(parts) + "</d:multistatus>")

    async def start(self):
        app = web.Application()
        app.router.add_route("*", "/{tail:.*}", self.handle)
        self.runner = web.AppRunner(app)
        await self.runner.setup()
        await web.TCPSite(self.runner, "127.0.0.1", self.port).start()


def vcards():
    c = mod.parse_vcard("BEGIN:VCARD\r\nVERSION:3.0\r\nUID:abc-1\r\nFN:Anna\r\n  Berg\r\nitem1.TEL;TYPE=\"cell,voice\":+49 151 2345\r\n"
                        "TEL;VALUE=uri:tel:+49301234\r\nEMAIL;TYPE=home:anna@x.de\r\nORG:Firma\\, GmbH;Dev\r\n"
                        "BDAY;X-APPLE-OMIT-YEAR=1604:1604-03-15\r\nEND:VCARD")
    assert c == {"uid": "abc-1", "name": "Anna Berg", "birthday": "--03-15", "phones": ["+49 151 2345", "+49301234"],
                 "emails": ["anna@x.de"], "org": "Firma, GmbH, Dev", "given": "", "family": "", "phone_types": ["mobile", ""],
                 "address": "", "note": ""}, c
    assert mod.birthday_of("19900315") == "1990-03-15"
    assert mod.birthday_of("--0315") == "--03-15"
    assert mod.birthday_of("1990-03-15T00:00:00Z") == "1990-03-15"
    assert mod.birthday_of("nonsense") == ""
    c = mod.parse_vcard("BEGIN:VCARD\nN:Berg;Tom;;;\nEND:VCARD", "/dav.php/addressbooks/lu/default/x%201.vcf")
    assert c["name"] == "Tom Berg" and c["uid"] == "x 1", c


async def server():
    dav = FakeDav()
    await dav.start()
    dav.books["default"] = {
        "a.vcf": card("uid-anna", "Anna", "1990-12-01", "TEL:+49 151 1\r\nEMAIL:anna@x.de\r\n"),
        "b.vcf": card("uid-ben", "Ben", "--12-10"),
        "c.vcf": card("uid-cleo", "Cleo"),
        "d1.vcf": card("uid-dup1", "Dora"),
        "d2.vcf": card("uid-dup2", "dora"),
    }
    dav.books["work"] = {"a2.vcf": card("uid-anna", "Anna (work copy)"), "e.vcf": card("uid-eva", "Eva", "1985-01-02")}

    core = Core()
    baikal_db = core.tmp / "baikal.sqlite"
    conn = sqlite3.connect(baikal_db)
    conn.executescript(BAIKAL_SCHEMA)
    conn.commit()
    core.config.baikal_db = baikal_db
    core.config.baikal_config = core.tmp / "baikal.yaml"
    core.config.baikal_url = dav.base
    await core.start()
    core.add_user("lu", "lu password 1", "admin")
    core.add_user("anna", "anna password 1")
    # lu's account existed before core: no password kept yet
    conn.execute("INSERT INTO users(username, digesta1) VALUES ('lu', ?)", (digest("lu", "BaikalDAV", "lu dav pw"),))
    conn.commit()
    lu, anna = Client(core.base), Client(core.base)
    events = []
    core.app["hub"].listeners.append(lambda kind, data: events.append(kind))
    watches = core.app["watches"]
    try:
        await lu.login("lu", "lu password 1")
        await anna.login("anna", "anna password 1")

        # no password kept: 409 no_account
        status, data = await lu.get("/api/contacts")
        assert status == 409 and data["code"] == "no_account", data
        status, _ = await lu.post("/api/calendar/account", {"password": "lu dav pw"})
        assert status == 200

        # a free-text gift idea from before, and an ambiguous one
        old = watches.create("lu", {"kind": "product", "url": "http://shop.invalid/1", "for": {"name": "BEN", "birthday": "12-10"}})
        amb = watches.create("lu", {"kind": "product", "url": "http://shop.invalid/2", "for": {"name": "Dora"}})

        status, data = await lu.get("/api/contacts")
        assert status == 200, data
        listed = data["contacts"]
        assert [c["name"] for c in listed] == ["Anna", "Ben", "Cleo", "Dora", "dora", "Eva"], listed
        anna_c = listed[0]
        assert anna_c == {"uid": "uid-anna", "name": "Anna", "birthday": "1990-12-01", "phones": ["+49 151 1"],
                          "emails": ["anna@x.de"], "org": "", "gift_count": 0, "given": "Anna", "family": "",
                          "phone_types": [""], "address": "", "note": "",
                          "etag": tag(dav.books["default"]["a.vcf"])}, anna_c
        assert listed[1]["birthday"] == "--12-10" and listed[2]["birthday"] == "" and listed[1]["gift_count"] == 1
        # BEN is exactly one contact: linked, the rest kept; Dora is two: left alone
        assert old["for"] == {"contact": "uid-ben", "name": "Ben", "birthday": "12-10"}, old["for"]
        assert amb["for"] == {"name": "Dora", "birthday": ""}, amb["for"]

        # cached: no new REPORT within 10 minutes, fresh=1 reads again
        reports = dav.reports
        await lu.get("/api/contacts")
        assert dav.reports == reports
        await lu.get("/api/contacts?fresh=1")
        assert dav.reports == reports + 2

        # a gift idea for a contact: by UID alone
        status, wish = await lu.post("/api/watches", {"kind": "product", "url": "http://shop.invalid/3", "for": {"contact": "uid-anna"}})
        assert status == 200 and wish["for"] == {"contact": "uid-anna", "name": "Anna", "birthday": "12-01"}, wish
        status, _ = await lu.post("/api/watches", {"kind": "product", "url": "http://shop.invalid/4", "for": {"contact": "uid-nobody"}})
        assert status == 404
        # PATCH takes {contact} too
        status, other = await lu.post("/api/watches", {"kind": "product", "url": "http://shop.invalid/5"})
        status, other = await lu.call("PATCH", f"/api/watches/{other['id']}", {"for": {"contact": "uid-eva"}})
        assert status == 200 and other["for"] == {"contact": "uid-eva", "name": "Eva", "birthday": "01-02"}, other

        # one contact with its gift ideas
        status, one = await lu.get("/api/contacts/uid-anna")
        assert status == 200 and one["name"] == "Anna" and [g["id"] for g in one["gifts"]] == [wish["id"]], one
        status, _ = await lu.get("/api/contacts/uid-gone")
        assert status == 404

        # a device of lu reads lu's contacts
        status, made = await lu.post("/api/devices", {"name": "phone", "kind": "phone", "scopes": {"nas": ["files"]}})
        phone = Client(core.base)
        phone.headers = {"Authorization": f"Bearer {made['token']}"}
        status, data = await phone.get("/api/contacts")
        assert status == 200 and len(data["contacts"]) == 6, data
        await phone.close()

        # anna's contacts are hers (an empty book core made her)
        status, data = await anna.get("/api/contacts")
        assert status == 200 and data["contacts"] == [], data
        assert "uid-anna" not in json.dumps((await anna.get("/api/watches"))[1])

        # renamed and a new birthday in the address book: the gift ideas follow, an event says so
        events.clear()
        dav.books["default"]["a.vcf"] = card("uid-anna", "Anna Berg", "1990-12-02")
        status, data = await lu.get("/api/contacts?fresh=1")
        assert "contacts" in events and "watches" in events, events
        status, data = await lu.get("/api/watches")
        mine = next(w for w in data["watches"] if w["id"] == wish["id"])
        assert mine["for"] == {"contact": "uid-anna", "name": "Anna Berg", "birthday": "12-02"}, mine["for"]
        events.clear()
        await lu.get("/api/contacts?fresh=1")
        assert "contacts" not in events, events                     # nothing changed

        # gone: the last name and birthday stay, marked missing; back again: not missing
        del dav.books["default"]["a.vcf"]
        del dav.books["work"]["a2.vcf"]
        await lu.get("/api/contacts?fresh=1")
        row = watches.find(wish["id"], "lu")
        assert row["for"] == {"contact": "uid-anna", "name": "Anna Berg", "birthday": "12-02", "missing": True}, row["for"]

        # the gifts check still tells by the kept birthday, under the kept name
        now = dt.datetime(2026, 11, 20, 10).timestamp()
        watches.gifts(now)
        rems = core.app["reminders"]
        titles = {r["title"] for r in rems.of("lu", time.time()) if r.get("source") == "gifts"}
        assert titles == {"Gift ideas for Anna Berg"}, titles      # Ben's is 20 days off

        dav.books["default"]["a.vcf"] = card("uid-anna", "Anna", "1990-12-01")
        core.app["contacts"].cache["lu"]["at"] = 0                   # stale: the hourly check reads again
        await mod.gifts_check(core.app)
        assert watches.find(wish["id"], "lu")["for"] == {"contact": "uid-anna", "name": "Anna", "birthday": "12-01"}

        # the hourly check makes no Baikal account for a member without one
        core.add_user("cara", "cara password 1")
        watches.create("cara", {"kind": "product", "url": "http://shop.invalid/6", "for": {"name": "X", "birthday": "01-01"}})
        await mod.gifts_check(core.app)
        assert not conn.execute("SELECT 1 FROM users WHERE username='cara'").fetchone()

        # free text still works
        status, data = await lu.call("PATCH", f"/api/watches/{other['id']}", {"for": {"name": "Somebody", "birthday": "1970-05-05"}})
        assert status == 200 and data["for"] == {"name": "Somebody", "birthday": "05-05"}, data
        status, data = await lu.call("PATCH", f"/api/watches/{other['id']}", {"for": None})
        assert status == 200 and data["for"] is None
    finally:
        await lu.close()
        await anna.close()
        await core.stop()
        await dav.runner.cleanup()


SAMSUNG = ("BEGIN:VCARD\r\nVERSION:3.0\r\nPRODID:-//Samsung//EN\r\nUID:uid-sam\r\nFN:Sam Uel\r\nN:Uel;Sam;J.;Dr.;\r\n"
           "item1.TEL;TYPE=CELL:+49 170 1\r\nitem1.X-ABLabel:Handy\r\nTEL;TYPE=WORK:+49 30 2\r\nTEL;TYPE=HOME:+49 30 3\r\n"
           "EMAIL:sam@x.de\r\nX-SAMSUNG-THING:keep me\r\nPHOTO;ENCODING=b;TYPE=JPEG:" + "QUJD" * 40 + "\r\n"
           "item2.ADR;TYPE=HOME:;;Lindenweg 4;Bremen;;28195;Germany\r\nitem2.X-ABADR:de\r\nNOTE:old\r\nEND:VCARD\r\n")


def edits():
    now = dt.datetime(2026, 12, 8, 12, tzinfo=dt.timezone.utc)
    assert mod.parse_vcard(SAMSUNG)["address"] == "Lindenweg 4, 28195 Bremen, Germany"
    assert mod.parse_vcard(SAMSUNG)["phone_types"] == ["mobile", "work", "home"]
    out = mod.edit_vcard(SAMSUNG, mod.fields_in({"given": "Samuel", "birthday": "--12-19",
                                                  "phones": [{"number": "+4917 01", "type": ""}, {"number": "+49 40 9", "type": "work"}]}, False), now)
    c = mod.parse_vcard(out)
    assert c["name"] == "Samuel Uel" and c["given"] == "Samuel" and c["family"] == "Uel", c
    assert c["birthday"] == "--12-19" and "BDAY;X-APPLE-OMIT-YEAR=1604:1604-12-19" in out, out
    # the kept number keeps its line and label, the others go, the new one comes
    assert c["phones"] == ["+49 170 1", "+49 40 9"] and c["phone_types"] == ["mobile", "work"], c
    assert "item1.X-ABLabel:Handy" in out and "+49 30" not in out, out
    for kept in ("X-SAMSUNG-THING:keep me", "PHOTO;ENCODING=b;TYPE=JPEG:", "N:Uel;Samuel;;Dr.;", "item2.ADR", "NOTE:old", "REV:20261208T120000Z"):
        assert kept in out, (kept, out)
    # address and note replaced or removed, Apple's formatted copy goes with the old address
    out = mod.edit_vcard(out, mod.fields_in({"address": "Hafenstraße 1, Kiel", "note": "", "org": "A; B"}, False), now)
    c = mod.parse_vcard(out)
    assert c["address"] == "Hafenstraße 1, Kiel" and c["note"] == "" and c["org"] == "A; B", c
    assert "X-ABADR" not in out and "item2.ADR;TYPE=HOME:" in out, out
    # vCard 4.0: the year-less birthday the 4.0 way
    four = mod.edit_vcard("BEGIN:VCARD\r\nVERSION:4.0\r\nUID:x\r\nFN:X\r\nEND:VCARD\r\n", {"birthday": "--02-29"}, now)
    assert "BDAY:--0229" in four and mod.parse_vcard(four)["birthday"] == "--02-29", four
    made = mod.new_vcard(mod.fields_in({"name": "Tom Meyer", "birthday": "1991-12-19", "phones": ["+49 170 555"],
                                        "emails": ["t@x.de"]}, True), "u-1", now)
    c = mod.parse_vcard(made)
    assert c["given"] == "Tom" and c["family"] == "Meyer" and c["name"] == "Tom Meyer" and c["birthday"] == "1991-12-19", c
    assert made.startswith("BEGIN:VCARD\r\nVERSION:3.0\r\n") and made.endswith("END:VCARD\r\n"), made
    long = mod.new_vcard({"name": "X", "note": "ä" * 200}, "u-2", now)
    assert all(len(line.encode()) <= 75 for line in long.split("\r\n")), long
    assert mod.parse_vcard(long)["note"] == "ä" * 200
    for bad in ({"birthday": "1990-02-30"}, {"birthday": "12/19"}, {"phones": "x"}, {"given": 3}):
        try:
            mod.fields_in(bad, False)
            raise AssertionError(bad)
        except mod.Refused as refused:
            assert refused.status == 400
    try:
        mod.fields_in({"note": "x"}, True)
        raise AssertionError("no name")
    except mod.Refused:
        pass


async def writes():
    dav = FakeDav()
    await dav.start()
    dav.books["default"] = {"s.vcf": SAMSUNG}
    core = Core()
    conn = sqlite3.connect(core.tmp / "baikal.sqlite")
    conn.executescript(BAIKAL_SCHEMA)
    conn.commit()
    core.config.baikal_db = core.tmp / "baikal.sqlite"
    core.config.baikal_config = core.tmp / "baikal.yaml"
    core.config.baikal_url = dav.base
    await core.start()
    core.add_user("lu", "lu password 1", "admin")
    conn.execute("INSERT INTO users(username, digesta1) VALUES ('lu', ?)", (digest("lu", "BaikalDAV", "lu dav pw"),))
    conn.commit()
    lu = Client(core.base)
    events = []
    core.app["hub"].listeners.append(lambda kind, data: events.append(kind))
    try:
        await lu.login("lu", "lu password 1")
        await lu.post("/api/calendar/account", {"password": "lu dav pw"})
        status, data = await lu.get("/api/contacts")
        assert status == 200 and [c["name"] for c in data["contacts"]] == ["Sam Uel"], data

        # create: a 3.0 card in the default book, the year-less birthday as DAVx5 reads it
        events.clear()
        status, made = await lu.post("/api/contacts", {"given": "Tom", "family": "Meyer", "birthday": "--12-19",
                                                      "phones": [{"number": "+49 170 555 0182", "type": "mobile"}], "org": "Meyer GmbH"})
        assert status == 200 and made["name"] == "Tom Meyer" and made["birthday"] == "--12-19" and made["phone_types"] == ["mobile"], made
        assert "contacts" in events, events
        assert f"{made['uid']}.vcf" in dav.books["default"], dav.books
        assert "BDAY;X-APPLE-OMIT-YEAR=1604:1604-12-19" in dav.books["default"][f"{made['uid']}.vcf"]
        status, _ = await lu.post("/api/contacts", {"note": "nameless"})
        assert status == 400
        status, listed = await lu.get("/api/contacts")
        assert [c["name"] for c in listed["contacts"]] == ["Sam Uel", "Tom Meyer"], listed

        # a gift idea follows the rename
        status, wish = await lu.post("/api/watches", {"kind": "product", "url": "http://shop.invalid/1", "for": {"contact": made["uid"]}})
        assert wish["for"]["name"] == "Tom Meyer", wish

        # edit: only what is sent, the rest of the card stays
        status, one = await lu.get("/api/contacts/uid-sam")
        assert status == 200 and one["etag"], one
        events.clear()
        status, sam = await lu.call("PATCH", "/api/contacts/uid-sam", {"family": "Uelzen", "birthday": "1980-02-29", "etag": one["etag"]})
        assert status == 200 and sam["etag"] and sam["etag"] != one["etag"] and sam["name"] == "Sam J. Uelzen" and sam["birthday"] == "1980-02-29", sam
        assert sam["phones"] == ["+49 170 1", "+49 30 2", "+49 30 3"] and sam["address"] == "Lindenweg 4, 28195 Bremen, Germany", sam
        stored = dav.books["default"]["s.vcf"]
        for kept in ("X-SAMSUNG-THING:keep me", "PHOTO;ENCODING=b;TYPE=JPEG:" + "QUJD" * 4, "item1.X-ABLabel:Handy", "NOTE:old"):
            assert kept in stored, (kept, stored)
        assert "contacts" in events
        status, tom = await lu.call("PATCH", f"/api/contacts/{made['uid']}", {"given": "Thomas"})
        assert status == 200 and tom["name"] == "Thomas Meyer" and tom["birthday"] == "--12-19", tom
        assert core.app["watches"].find(wish["id"], "lu")["for"]["name"] == "Thomas Meyer"

        # the year-less birthday round trip
        status, tom = await lu.call("PATCH", f"/api/contacts/{made['uid']}", {"birthday": "--02-29"})
        assert tom["birthday"] == "--02-29", tom
        status, tom = await lu.call("PATCH", f"/api/contacts/{made['uid']}", {"birthday": ""})
        assert tom["birthday"] == "" and "BDAY" not in dav.books["default"][f"{made['uid']}.vcf"], tom

        # conflict: an old etag, and a change in Baikal between read and write
        status, data = await lu.call("PATCH", "/api/contacts/uid-sam", {"note": "mine", "etag": one["etag"]})
        assert status == 409 and data["code"] == "changed", data
        assert "NOTE:old" in dav.books["default"]["s.vcf"]
        status, data = await lu.call("PATCH", "/api/contacts/uid-sam", {"note": "mine", "etag": sam["etag"]})
        assert status == 200 and data["note"] == "mine", data
        status, data = await lu.call("PATCH", "/api/contacts/uid-nobody", {"note": "x"})
        assert status == 404

        # delete with If-Match
        status, one = await lu.get(f"/api/contacts/{made['uid']}")
        dav.books["default"][f"{made['uid']}.vcf"] += ""
        status, data = await lu.call("DELETE", f"/api/contacts/{made['uid']}?etag=%22stale%22")
        assert status == 409 and data["code"] == "changed", data
        events.clear()
        status, data = await lu.call("DELETE", f"/api/contacts/{made['uid']}?etag=" + urllib.parse.quote(one["etag"]))
        assert status == 200 and f"{made['uid']}.vcf" not in dav.books["default"], data
        assert "contacts" in events
        assert core.app["watches"].find(wish["id"], "lu")["for"].get("missing") is True
        status, listed = await lu.get("/api/contacts")
        assert [c["name"] for c in listed["contacts"]] == ["Sam J. Uelzen"], listed
    finally:
        await lu.close()
        await core.stop()
        await dav.runner.cleanup()


async def main():
    vcards()
    edits()
    await server()
    await writes()


run(main)
