"""The member's contacts (docs/core.md "Contacts"): read as that member from
Baikal's address books (CardDAV, the DAV password core keeps; the phone fills
them with DAVx5), kept in memory for 10 minutes.

Each read hands the list to the watches, so gift ideas linked to a contact
(`for.contact`, the vCard UID) follow its name and birthday. Events:
`contacts {}` to the owner when the list changed.

Writing (`POST`, `PATCH`, `DELETE /api/contacts`): a new card is vCard 3.0 in
the member's default address book; an edit replaces only the fields sent and
keeps every other line of the card as it was (PHOTO, X-…, other TELs).
"""
import asyncio
import hashlib
import json
import re
import time
import urllib.parse
import uuid
from html import unescape

from .auth import Refused
from .caldav import Dav, elements, first
from .services import body

FRESH = 600
BOOKS = '<?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:resourcetype/></d:prop></d:propfind>'
CARDS = ('<?xml version="1.0" encoding="utf-8"?><card:addressbook-query xmlns:d="DAV:" xmlns:card="urn:ietf:params:xml:ns:carddav">'
         '<d:prop><d:getetag/><card:address-data/></d:prop></card:addressbook-query>')


# ── vCard ──
def unfold(text):
    return re.sub(r"\r?\n[ \t]", "", str(text)).replace("\r\n", "\n").split("\n")


def split(line):
    """→ (NAME without group, {param: value}, value); quoted params may hold ':' or ';'"""
    head, value, quoted = line, "", False
    for i, ch in enumerate(line):
        if ch == '"':
            quoted = not quoted
        elif ch == ":" and not quoted:
            head, value = line[:i], line[i + 1:]
            break
    parts = re.findall(r'(?:[^;"]|"[^"]*")+', head)
    name = (parts[0] if parts else "").split(".")[-1].upper()
    params = {}
    for part in parts[1:]:
        key, eq, val = part.partition("=")
        key, val = key.upper(), val.strip('"')
        if not eq:                                   # vCard 2.1: TEL;CELL:…
            key, val = "TYPE", key.lower()
        params[key] = f"{params[key]},{val}" if key in params else val
    return name, params, value


def group_of(line):
    head = re.match(r"[^;:]*", line).group(0)
    return head.rsplit(".", 1)[0] if "." in head else ""


KINDS = ("fax", "pager", "cell", "mobile", "work", "home", "main", "other")
KIND_NAME = {"cell": "mobile", "iphone": "mobile"}


def phone_type(params):
    """"mobile", "home", "work", "fax", "pager", "main", "other" or "" """
    types = {t.strip().lower() for t in str(params.get("TYPE", "")).split(",") if t.strip()}
    if "iphone" in types:
        types.add("cell")
    for kind in KINDS:
        if kind in types:
            return KIND_NAME.get(kind, kind)
    return ""


def address_of(value):
    parts = [text(p).strip().replace("\n", " ") for p in re.split(r"(?<!\\);", value)] + [""] * 7
    pobox, ext, street, city, region, code, country = parts[:7]
    town = " ".join(p for p in (code, city) if p)
    return ", ".join(p for p in (" ".join(p for p in (street, ext) if p), town, region, country, pobox) if p)


def text(value):
    return re.sub(r"\\(.)", lambda m: "\n" if m.group(1) in "nN" else m.group(1), value)


def birthday_of(value, params=None):
    """"YYYY-MM-DD", "--MM-DD" (no year) or "" """
    m = re.match(r"\s*(?:(\d{4})|--)-?(\d{2})-?(\d{2})", value or "")
    if not m:
        return ""
    year, month, day = m.groups()
    if not (1 <= int(month) <= 12 and 1 <= int(day) <= 31):
        return ""
    omit = (params or {}).get("X-APPLE-OMIT-YEAR")
    if not year or year in ("0000", "1604") or year == omit:
        return f"--{month}-{day}"
    return f"{year}-{month}-{day}"


def parse_vcard(raw, href=""):
    card = {"uid": "", "name": "", "birthday": "", "phones": [], "emails": [], "org": "",
            "given": "", "family": "", "phone_types": [], "address": "", "note": ""}
    family = ""
    for line in unfold(raw):
        key, params, value = split(line)
        if key == "UID":
            card["uid"] = value.strip()
        elif key == "FN":
            card["name"] = text(value).strip()
        elif key == "N":
            parts = [text(p).strip() for p in re.split(r"(?<!\\);", value)]
            family = " ".join(p for p in (parts[1:2] + parts[:1]) if p)
            card["family"] = parts[0] if parts else ""
            card["given"] = " ".join(p for p in parts[1:3] if p)
        elif key == "TEL":
            phone = re.sub(r"^tel:", "", value.strip(), flags=re.I)
            if phone and phone not in card["phones"]:
                card["phones"].append(phone)
                card["phone_types"].append(phone_type(params))
        elif key == "ADR" and not card["address"]:
            card["address"] = address_of(value)
        elif key == "NOTE":
            card["note"] = text(value).strip()
        elif key == "EMAIL":
            mail = text(value).strip()
            if mail and mail not in card["emails"]:
                card["emails"].append(mail)
        elif key == "BDAY":
            card["birthday"] = birthday_of(value, params)
        elif key == "ORG":
            card["org"] = ", ".join(p for p in (text(x).strip() for x in re.split(r"(?<!\\);", value)) if p)
    card["name"] = card["name"] or family or card["org"]
    if not card["uid"]:
        card["uid"] = urllib.parse.unquote(href.rstrip("/").rsplit("/", 1)[-1]).removesuffix(".vcf")
    return card


def books(dav):
    home = f"{dav.url}/addressbooks/{urllib.parse.quote(dav.user)}/"
    listing = dav.call("PROPFIND", home, BOOKS, {"Depth": "1"})
    return [first(r, "href") for r in elements(listing, "response") if re.search(r"<(?:[\w-]+:)?addressbook\s*/>", r)]


def read(dav, where=None):
    """every card of every address book of the member, one per UID, by name;
    `where` gets {uid: (href, etag)}"""
    out = {}
    for book in books(dav):
        cards = dav.call("REPORT", dav.absolute(book), CARDS, {"Depth": "1"})
        for response in elements(cards, "response"):
            data = first(response, "address-data")
            data = re.sub(r"^<!\[CDATA\[|\]\]>$", "", data)
            if not data:
                continue
            href = first(response, "href")
            card = parse_vcard(unescape(data), href)
            if card["uid"] and card["name"] and card["uid"] not in out:
                out[card["uid"]] = card
                if where is not None:
                    where[card["uid"]] = (href, unescape(first(response, "getetag")))
    return sorted(out.values(), key=lambda c: (c["name"].casefold(), c["uid"]))


# ── writing a card ──
def esc(value):
    return str(value).replace("\\", "\\\\").replace("\r", "").replace("\n", "\\n").replace(",", "\\,").replace(";", "\\;")


def fold(line):
    """lines of at most 75 octets (RFC 6350 3.2), never inside a character"""
    out, cur, size = [], "", 0
    for ch in line:
        n = len(ch.encode())
        if size + n > (75 if not out else 74):
            out.append(cur)
            cur, size = "", 0
        cur += ch
        size += n
    out.append(cur)
    return "\r\n ".join(out)


def items_of(raw):
    """the card's properties: [{name, group, params, value, text}], text the lines as they were"""
    out = []
    for physical in re.split(r"\r?\n(?![ \t])", str(raw).strip()):
        line = re.sub(r"\r?\n[ \t]", "", physical)
        if not line.strip():
            continue
        name, params, value = split(line)
        out.append({"name": name, "group": group_of(line), "params": params, "value": value,
                    "text": physical.replace("\r\n", "\n").replace("\n", "\r\n")})
    return out


def birthday_in(value):
    """the API's birthday → ("YYYY-MM-DD" | "--MM-DD" | ""); 400 for anything else"""
    import datetime as dt
    value = str(value or "").strip()
    if not value:
        return ""
    m = re.fullmatch(r"(\d{4})-(\d{2})-(\d{2})|--(\d{2})-?(\d{2})", value)
    try:
        if m and m.group(1):
            day = dt.date(int(m.group(1)), int(m.group(2)), int(m.group(3)))
            if day.year >= 1800:
                return day.isoformat()
        elif m:
            dt.date(2000, int(m.group(4)), int(m.group(5)))
            return f"--{m.group(4)}-{m.group(5)}"
    except ValueError:
        pass
    raise Refused(400, "birthday is YYYY-MM-DD, --MM-DD or empty", "invalid")


TEL_TYPE = {"mobile": "CELL", "cell": "CELL", "home": "HOME", "work": "WORK", "fax": "FAX", "pager": "PAGER"}


def fields_in(data, new):
    """the fields of a POST/PATCH body that are there, checked"""
    def string(key, limit):
        value = data.get(key)
        if value is None:
            value = ""
        if not isinstance(value, str):
            raise Refused(400, f"{key} is text", "invalid")
        return value.strip()[:limit]

    out = {}
    for key, limit in (("given", 200), ("family", 200), ("name", 400), ("org", 300), ("address", 600), ("note", 5000)):
        if key in data:
            out[key] = string(key, limit)
    if "birthday" in data:
        out["birthday"] = birthday_in(data["birthday"])
    for key in ("phones", "emails"):
        if key not in data:
            continue
        values = data[key] or []
        if not isinstance(values, list):
            raise Refused(400, f"{key} is a list", "invalid")
        got = []
        for v in values[:30]:
            if isinstance(v, dict):
                entry = (str(v.get("number") or v.get("email") or v.get("value") or "").strip(), str(v.get("type") or "").strip().lower())
            elif isinstance(v, str):
                entry = (v.strip(), "")
            else:
                raise Refused(400, f"{key} holds text or {{number, type}}", "invalid")
            if entry[0] and entry[0] not in [g[0] for g in got]:
                got.append((entry[0][:200], entry[1]))
        out[key] = got
    if new and not any(out.get(k) for k in ("given", "family", "name", "org")):
        raise Refused(400, "The contact needs a name", "invalid")
    return out


def edit_vcard(raw, fields, now=None):
    """the card with the fields replaced; every other line stays as it was"""
    import datetime as dt
    items = items_of(raw)
    version = next((i["value"].strip() for i in items if i["name"] == "VERSION"), "3.0")
    four = version.startswith("4")

    def line(name, value, params="", group=""):
        return {"name": name, "group": group, "params": {}, "value": value, "text": None,
                "line": f"{group + '.' if group else ''}{name}{params}:{value}"}

    def drop(item):
        items.remove(item)
        if item["group"] and not any(i["group"] == item["group"] and i["name"] not in ("X-ABLABEL", "X-ABADR") for i in items):
            items[:] = [i for i in items if i["group"] != item["group"]]

    def put(item, index=None):
        if index is None:
            index = next((n for n, i in enumerate(items) if i["name"] == "END"), len(items))
        items.insert(index, item)

    def replace(name, value):
        """the first `name` line gets the new value (its params kept), others go; "" removes"""
        found = [i for i in items if i["name"] == name]
        for extra in found[1:]:
            drop(extra)
        if found and value:
            old = found[0]
            n = items.index(old)
            head = re.match(r"(?:[^:\"]|\"[^\"]*\")*", old["text"].replace("\r\n ", "").replace("\r\n\t", "")).group(0)
            items[n] = dict(line(name, value), line=f"{head}:{value}")
        elif found:
            drop(found[0])
        elif value:
            put(line(name, value))

    if any(k in fields for k in ("given", "family", "name")):
        n_line = next((i for i in items if i["name"] == "N"), None)
        parts = (re.split(r"(?<!\\);", n_line["value"]) if n_line else []) + [""] * 5
        given = fields.get("given")
        family = fields.get("family")
        if given is None and family is None:
            words = fields["name"].rsplit(" ", 1)
            given, family = (words[0], words[1]) if len(words) == 2 else (words[0], "")
        if given is not None:
            parts[1], parts[2] = esc(given), ""
        if family is not None:
            parts[0] = esc(family)
        replace("N", ";".join(parts[:5]))
        fn = fields.get("name") if "name" in fields and "given" not in fields and "family" not in fields else ""
        if not fn:
            g, f = text(parts[1]), text(parts[0])
            fn = " ".join(p for p in (g, text(parts[2]), f) if p) or fields.get("org") or ""
        if not fn:
            fn = text(next((i["value"] for i in items if i["name"] == "ORG"), "")).split(";")[0]
        replace("FN", esc(fn))

    if "birthday" in fields:
        for old in [i for i in items if i["name"] == "BDAY"]:
            drop(old)
        day = fields["birthday"]
        if day.startswith("--"):
            put(line("BDAY", "--" + day[2:].replace("-", "")) if four else line("BDAY", "1604-" + day[2:], ";X-APPLE-OMIT-YEAR=1604"))
        elif day:
            put(line("BDAY", day.replace("-", "") if four else day))

    for key, prop in (("phones", "TEL"), ("emails", "EMAIL")):
        if key not in fields:
            continue
        clean = (lambda v: re.sub(r"[^\d+]", "", re.sub(r"^tel:", "", v.strip(), flags=re.I))) if prop == "TEL" else (lambda v: text(v).strip().lower())
        wanted = fields[key]
        keys = [clean(v) for v, _ in wanted]
        have = {}
        for item in [i for i in items if i["name"] == prop]:
            k = clean(item["value"])
            if k in keys and k not in have:
                have[k] = item
            else:
                drop(item)
        for (value, kind), k in zip(wanted, keys):
            mapped = TEL_TYPE.get(kind, "") if prop == "TEL" else ""
            if four:
                mapped = mapped.lower()
            if k in have:
                item = have[k]
                if prop == "TEL" and kind and phone_type(item["params"]) != phone_type({"TYPE": mapped}):
                    value_param = ";VALUE=uri" if item["params"].get("VALUE", "").lower() == "uri" else ""
                    n = items.index(item)
                    items[n] = line("TEL", item["value"], value_param + (f";TYPE={mapped}" if mapped else ""), item["group"])
                continue
            kinds = f";TYPE={mapped}" if mapped else ""
            if prop == "EMAIL":
                put(line(prop, esc(value), kinds))
            else:
                put(line(prop, re.sub(r"[;\r\n]", " ", value), (";VALUE=text" if four else "") + kinds))

    if "org" in fields:
        replace("ORG", esc(fields["org"]))
    if "note" in fields:
        replace("NOTE", esc(fields["note"]))
    if "address" in fields:
        adrs = [i for i in items if i["name"] == "ADR"]
        value = fields["address"]
        if adrs and not value:
            drop(adrs[0])
        elif adrs:
            old = adrs[0]
            if address_of(old["value"]) != value:
                n = items.index(old)
                params = "".join(f";{k}={v}" for k, v in old["params"].items() if k == "TYPE")
                items[n] = line("ADR", ";;" + esc(value) + ";;;;", params, old["group"])
                if old["group"]:                     # Apple's formatted copy of the old one
                    items[:] = [i for i in items if not (i["group"] == old["group"] and i["name"] in ("LABEL", "X-ABADR"))]
        elif value:
            put(line("ADR", ";;" + esc(value) + ";;;;", ";TYPE=HOME" if not four else ";TYPE=home"))

    stamp = (now or dt.datetime.now(dt.timezone.utc)).strftime("%Y%m%dT%H%M%SZ")
    replace("REV", stamp)
    return "".join((i["text"] if i["text"] is not None else fold(i["line"])) + "\r\n" for i in items)


def new_vcard(fields, uid, now=None):
    skeleton = f"BEGIN:VCARD\r\nVERSION:3.0\r\nPRODID:-//pshell//core//EN\r\nUID:{uid}\r\nEND:VCARD\r\n"
    if not any(k in fields for k in ("given", "family", "name")):
        fields = dict(fields, name="")
    return edit_vcard(skeleton, fields, now)


# ── the cache ──
class Contacts:
    def __init__(self, app):
        self.app = app
        self.cache = {}       # user → {"at", "list", "sig"}
        self.locks = {}

    def dav(self, user, make=True):
        """Dav as the member, or 409 no_account when core has no password for
        them; without `make` a member with no Baikal account gets none made"""
        baikal = self.app["baikal"]
        if not make:
            from contextlib import closing
            with closing(baikal.connect()) as conn:
                if not baikal.account(conn, user):
                    raise Refused(409, "No Baikal account", "no_account", user=user)
        password, _ = baikal.ensure(user)
        if password is None:
            raise Refused(409, "Core needs your Baikal password once", "no_account", user=user, need="password")
        return Dav(self.app["config"].baikal_url, user, password)

    async def of(self, user, fresh=False, make=True, wrote=False):
        """the member's contacts; `wrote`: core just wrote, `contacts` goes out in any case"""
        lock = self.locks.setdefault(user, asyncio.Lock())
        async with lock:
            kept = self.cache.get(user)
            if kept and not fresh and time.time() - kept["at"] < FRESH:
                return kept["list"]
            dav = await asyncio.to_thread(self.dav, user, make)
            where = {}
            found = await asyncio.to_thread(read, dav, where)
            sig = hashlib.sha256(json.dumps(found, sort_keys=True).encode()).hexdigest()
            self.cache[user] = {"at": time.time(), "list": found, "sig": sig, "where": where}
            if wrote or (kept and kept["sig"] != sig):
                self.app["hub"].emit("contacts", to={user})
        watches = self.app.get("watches")
        if watches is not None:
            watches.link(user, found)
        return found

    async def where(self, user, uid):
        """(href, etag) of a contact's card, read again once when unknown; 404 missing"""
        await self.of(user)
        found = (self.cache.get(user) or {}).get("where", {}).get(uid)
        if found is None:
            await self.of(user, fresh=True)
            found = (self.cache.get(user) or {}).get("where", {}).get(uid)
        if found is None:
            raise Refused(404, "No such contact", "missing")
        return found

    async def after(self, user, uid=None):
        """core wrote: read again (`contacts` to the member, the gift ideas follow); the contact"""
        found = await self.of(user, fresh=True, wrote=True)
        return next((c for c in found if c["uid"] == uid), None) if uid else None

    async def create(self, user, data):
        fields = fields_in(data, new=True)
        dav = await asyncio.to_thread(self.dav, user)

        def write():
            hrefs = books(dav)
            if not hrefs:
                raise Refused(409, "No address book in Baikal", "no_book")
            book = next((h for h in hrefs if h.rstrip("/").endswith("/default")), hrefs[0])
            uid = str(uuid.uuid4())
            href = book.rstrip("/") + f"/{uid}.vcf"
            _, etag = card_call(dav, "PUT", href, new_vcard(fields, uid), {"If-None-Match": "*"})
            return uid, href, etag

        uid, href, etag = await asyncio.to_thread(write)
        card = await self.after(user, uid)
        return card or {"uid": uid}

    async def change(self, user, uid, data):
        fields = fields_in(data, new=False)
        href, _ = await self.where(user, uid)
        dav = await asyncio.to_thread(self.dav, user)
        wanted = str(data.get("etag") or "")

        def write():
            raw, etag = card_call(dav, "GET", href)
            if wanted and etag and wanted != etag:
                raise Refused(409, "Changed elsewhere in the meantime", "changed")
            card_call(dav, "PUT", href, edit_vcard(raw, fields), {"If-Match": etag} if etag else {})

        try:
            await asyncio.to_thread(write)
        except Refused as refused:
            if refused.code == "changed":
                card = await self.after(user, uid)
                raise Refused(409, "Changed elsewhere in the meantime", "changed", contact=card) from None
            raise
        card = await self.after(user, uid)
        if card is None:
            raise Refused(404, "No such contact", "missing")
        return card

    async def remove(self, user, uid, etag=""):
        href, current = await self.where(user, uid)
        dav = await asyncio.to_thread(self.dav, user)
        try:
            await asyncio.to_thread(card_call, dav, "DELETE", href, "", {"If-Match": etag or current} if (etag or current) else {})
        except Refused as refused:
            if refused.code != "missing":
                if refused.code == "changed":
                    await self.after(user, uid)
                raise
        await self.after(user)

    def kept(self, user):
        return (self.cache.get(user) or {}).get("list")

    def forget(self, user):
        self.cache.pop(user, None)


def card_call(dav, method, href, text="", headers=None):
    """(body, etag) of a card; 412 is 409 `changed`, 404 `missing`"""
    try:
        return dav.request(method, dav.absolute(href), text, {"Content-Type": "text/vcard; charset=utf-8", **(headers or {})})
    except Refused as refused:
        if refused.code == "conflict":
            raise Refused(409, "Changed elsewhere in the meantime", "changed") from None
        if refused.code == "missing":
            raise Refused(404, "No such contact", "missing") from None
        raise


def gifts_of(app, user, uid):
    watches = app.get("watches")
    if watches is None:
        return []
    return [watches.view(w) for w in watches.of(user)
            if w["kind"] == "product" and (w.get("for") or {}).get("contact") == uid]


async def resolve_for(request, user, data):
    """`for: {contact}` in a watch's body: name and birthday from the contact
    (an unknown UID with no name to fall back on is a 400)"""
    person = data.get("for") if isinstance(data, dict) else None
    if not isinstance(person, dict) or not str(person.get("contact") or "").strip():
        return data
    uid = str(person["contact"]).strip()
    contacts = request.app["contacts"]
    try:
        found = await contacts.of(user)
        card = next((c for c in found if c["uid"] == uid), None)
        if card is None:
            card = next((c for c in await contacts.of(user, fresh=True) if c["uid"] == uid), None)
    except Refused:
        if not str(person.get("name") or "").strip():
            raise
        card = None
    if card is not None:
        person = dict(person, contact=uid, name=card["name"], birthday=card["birthday"])
    elif not str(person.get("name") or "").strip():
        raise Refused(404, "No such contact", "missing")
    return dict(data, **{"for": person})


# ── HTTP ──
def member(request):
    from .calendar import member_of, signed_in
    return member_of(request, signed_in(request))


async def list_contacts(request):
    user = member(request)
    found = await request.app["contacts"].of(user, fresh=request.query.get("fresh") in ("1", "true"))
    counts = {}
    for w in request.app["watches"].of(user):
        uid = (w.get("for") or {}).get("contact") if w["kind"] == "product" else None
        if uid:
            counts[uid] = counts.get(uid, 0) + 1
    contacts = request.app["contacts"]
    return {"contacts": [dict(c, gift_count=counts.get(c["uid"], 0), etag=etag_of(contacts, user, c["uid"])) for c in found]}


async def get_contact(request):
    user = member(request)
    uid = request.match_info["uid"]
    contacts = request.app["contacts"]
    found = await contacts.of(user, fresh=request.query.get("fresh") in ("1", "true"))
    card = next((c for c in found if c["uid"] == uid), None)
    if card is None and request.query.get("fresh") not in ("1", "true"):
        card = next((c for c in await contacts.of(user, fresh=True) if c["uid"] == uid), None)
    if card is None:
        raise Refused(404, "No such contact", "missing")
    return dict(card, etag=etag_of(contacts, user, uid), gifts=gifts_of(request.app, user, uid))


def etag_of(contacts, user, uid):
    return ((contacts.cache.get(user) or {}).get("where", {}).get(uid) or ("", ""))[1]


async def create_contact(request):
    user = member(request)
    contacts = request.app["contacts"]
    card = await contacts.create(user, await body(request))
    return dict(card, etag=etag_of(contacts, user, card["uid"]), gifts=[])


async def change_contact(request):
    user = member(request)
    uid = request.match_info["uid"]
    contacts = request.app["contacts"]
    card = await contacts.change(user, uid, await body(request))
    return dict(card, etag=etag_of(contacts, user, uid), gifts=gifts_of(request.app, user, uid))


async def delete_contact(request):
    user = member(request)
    await request.app["contacts"].remove(user, request.match_info["uid"], request.query.get("etag", ""))
    return {"ok": True}


async def gifts_check(app):
    """before the hourly gifts check: the contacts of everyone with gift ideas
    (cached for 10 minutes), so the names and birthdays are current"""
    owners = {w["owner"] for w in app["watches"].items if w["kind"] == "product" and w.get("for")}
    for owner in owners:
        try:
            await app["contacts"].of(owner, make=False)
        except Exception as error:  # noqa: BLE001 – the kept name and birthday stay
            if not isinstance(error, Refused):
                print("contacts:", owner, repr(error), flush=True)


def routes(app):
    app.router.add_get("/api/contacts", list_contacts)
    app.router.add_get("/api/contacts/{uid:.+}", get_contact)
    app.router.add_post("/api/contacts", create_contact)
    app.router.add_patch("/api/contacts/{uid:.+}", change_contact)
    app.router.add_delete("/api/contacts/{uid:.+}", delete_contact)
