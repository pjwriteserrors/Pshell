"""Who may see and do what (docs/core.md "Users, devices, sharing").

`AREAS` is the one list of what belongs to whom; `ROUTES` files every HTTP
route under one of its classes, and tests/test_access.py walks both:

- user: a member's own data. Only they see it (their devices count as them);
  it never reaches another member's events, lists or sync, the admin's
  neither. An admin reads it only through `GET /api/admin/users/<name>/<area>`
  (logged `admin_read`) and never writes it.
- household: the smart home (plugs excepted: admins only, switched
  deliberately), the weather and the food database (sync scope
  `household`) – every member.
- shared: only what its owner shared explicitly (calendars in Baikal,
  expense groups, device grants).
- device: PCs, laptops, phones belong to their owner (the `owner` column,
  else the user who added it, else the only admin). The owner may grant one
  device to another member: `view` (listed, its state) or `control` (also
  wake, lock, shut down, Moonlight pairing, the canvas). An admin manages
  every device (tokens, scopes, owner, grants) but steers only their own.
- admin: users and roles, passwords, server services, docker, settings, the
  security log, admin reads.
"""
import re
import time

from .auth import Refused, client_ip, need

USER, HOUSEHOLD, SHARED, DEVICE, ADMIN, PUBLIC = "user", "household", "shared", "device", "admin", "public"
CLASSES = (USER, HOUSEHOLD, SHARED, DEVICE, ADMIN, PUBLIC)

# What belongs to whom, as the household decided it (2026-12-10). `where`:
# a core route, `sync` (records/documents in /api/sync, scope user, keyed by
# member; for a household area scope household, sync.HOUSEHOLD_COLS), `baikal` (CalDAV/CardDAV, per user), `nas`, or `pc` (kept on the
# member's own PCs/phone, synced through /api/sync when it is).
AREAS = {
    "reminders": (USER, "/api/reminders"),
    "calendar": (USER, "baikal"),
    "contacts": (USER, "baikal"),
    "birthdays": (USER, "baikal"),
    "gift_ideas": (USER, "sync"),
    "todos": (USER, "sync"),
    "notes": (USER, "sync"),
    "reader": (USER, "/api/browse"),
    "progress": (USER, "sync"),
    "health": (USER, "sync"),
    "training": (USER, "sync"),
    "qtrack": (USER, "sync"),
    "teamwork": (USER, "sync"),
    "agents": (USER, "sync"),
    "expenses": (USER, "/api/expenses"),
    "subscriptions": (USER, "/api/expenses"),
    "customers": (USER, "sync"),
    "parcels": (USER, "sync"),
    "watches": (USER, "/api/watches"),
    "mail": (USER, "pc"),
    "messages": (USER, "pc"),
    "identities": (USER, "sync"),
    "vault": (USER, "/api/vault"),
    "chats": (USER, "sync"),
    "mind": (USER, "sync"),            # sealed on the phone (Mind app); not even the admin reads its records
    "skin": (USER, "sync"),            # Skin app: products, routine, days, own reminders, skin profile
    "words": (USER, "sync"),
    "rhymes": (USER, "sync"),
    "music": (USER, "sync"),
    "streams": (USER, "sync"),
    "games": (USER, "/api/games"),
    "shelves": (USER, "sync"),
    "file_tags": (USER, "sync"),
    "looks": (USER, "sync"),
    "settings": (USER, "sync"),
    "canvas_scenes": (USER, "/api/canvas/scenes"),
    "peers": (USER, "/api/peers"),
    "sessions": (USER, "/api/sessions"),
    "login_history": (USER, "/api/log"),
    "smarthome": (HOUSEHOLD, "/api/smarthome"),
    "ai_requests": (HOUSEHOLD, "sync"),   # sync `ai`: Skin's product ratings and Kitchen's recipe imports, answered by Claude Code in the AI worker on the Pi (aiwork.py) or on a member's PC (skinai.py, kitchenai.py, nothing else)
    "plugs": (ADMIN, "/api/smarthome/devices"),
    "weather": (HOUSEHOLD, "pc"),
    "food": (HOUSEHOLD, "sync"),
    "kitchen": (HOUSEHOLD, "sync"),       # Kitchen app: shop list, pantry, recipes, plan, receipts; /api/kitchen parses pages and asks for offers
    "apps": (HOUSEHOLD, "/api/apps"),
    "shared_calendars": (SHARED, "baikal"),
    "shared_expenses": (SHARED, "/api/expenses/groups"),
    "grants": (SHARED, "/api/devices/{id}/grants"),
    "devices": (DEVICE, "/api/devices"),
    "power": (DEVICE, "/api/power"),
    "canvas": (DEVICE, "/api/canvas"),
    "nas": (DEVICE, "nas"),
    "users": (ADMIN, "/api/users"),
    "services": (ADMIN, "/api/services"),
    "docker": (ADMIN, "/api/services"),
    "server_settings": (ADMIN, "/api/settings"),
    "security_log": (ADMIN, "/api/log"),
    "admin_reads": (ADMIN, "/api/admin"),
}

# Every route by prefix (the longest that matches wins; "METHOD path" before a
# bare path). A route that matches none is a test failure.
ROUTES = {
    "/login": PUBLIC, "/logout": PUBLIC, "/{tail}": PUBLIC,     # the portal's files
    "/api/health": PUBLIC, "/api/verify": PUBLIC,
    "/api/ai-worker": PUBLIC,                 # the AI worker on the Pi: its service key, from the Pi only (aiwork.py)
    "POST /api/auth/login": PUBLIC, "GET /api/auth/next": PUBLIC,
    "/api/auth": USER, "/api/sessions": USER,
    "GET /api/log": USER,                     # own entries; an admin's: the security log
    "GET /api/users": HOUSEHOLD,              # names and roles, to share with
    "/api/users": ADMIN,
    "GET /api/settings": HOUSEHOLD, "/api/settings": ADMIN,
    "GET /api/services": HOUSEHOLD, "/api/services": ADMIN,
    "/api/health/now": HOUSEHOLD, "/api/health/history": HOUSEHOLD, "/api/guard": HOUSEHOLD,
    "/api/events": USER,
    "/api/admin": ADMIN,
    "/api/devices": DEVICE, "/api/devices/self": DEVICE, "/api/devices/{id}/grants": SHARED,
    "/api/devices/{id}/grants/{user}": SHARED,
    "/api/power": DEVICE, "/api/canvas": DEVICE, "/api/canvas/scenes": USER,
    "/api/peers": USER, "/api/sync": USER, "/api/vault": USER, "/api/presence": USER,
    "/api/reminders": USER, "/api/watches": USER, "/api/browse": USER,
    "/api/apps": HOUSEHOLD,                   # the app store: every member installs, an admin publishes
    "/api/games": USER, "/api/words": USER, "/api/streams": USER, "/api/contacts": USER,
    "/api/calendar": USER, "/api/calendar/share": SHARED, "/api/calendar/members": HOUSEHOLD,
    "/api/calendar/backups": ADMIN,
    "/api/expenses": USER, "/api/expenses/groups": SHARED,
    "/api/smarthome": HOUSEHOLD,
    "/api/kitchen": HOUSEHOLD,                # recipe pages, offers nearby
    "POST /api/smarthome/devices/{id}/power": ADMIN,      # plugs
    "PUT /api/smarthome/devices/{id}/schedule": ADMIN,    # plugs' auto-off
    "PUT /api/smarthome/printer": ADMIN,                  # the printer's address
}


def route_class(method, path):
    """The class of a route (a concrete path or the router's template)."""
    best, found = -1, None
    for key, cls in ROUTES.items():
        verb, _, prefix = key.rpartition(" ")
        if verb and verb != method:
            continue
        pattern = re.sub(r"\\\{[^}]*\\\}", "[^/]+", re.escape(prefix))
        if prefix == "/{tail}" and path != prefix:
            continue                       # the portal's catch-all files nothing else
        if re.fullmatch(pattern + "(/.*)?", path):
            score = len(prefix) * 2 + (1 if verb else 0)
            if score > best:
                best, found = score, cls
    return found


LEVELS = ("view", "control")
RANK = {"view": 1, "control": 2, "own": 3}


def device_owner(auth, row):
    """The member a device row belongs to, or ""."""
    if not row:
        return ""
    if row.get("owner") and auth.user(row["owner"]):
        return row["owner"]
    by = re.sub(r"\s+via\s+\S+$", "", str(row.get("by") or "")).strip()
    if by and auth.user(by):
        return by
    admins = [user["name"] for user in auth.users() if user["role"] == "admin"]
    return admins[0] if len(admins) == 1 else ""


def member(auth, who):
    """The member behind a caller (a device counts as its owner), or ""."""
    if who is None:
        return ""
    if who.kind == "user":
        return who.id
    return device_owner(auth, auth.device(who.id))


def admin_member(auth, who):
    """An admin, or a device of an admin."""
    if who is None:
        return False
    if who.admin:
        return True
    user = auth.user(member(auth, who)) if who.kind == "device" else None
    return bool(user and user["role"] == "admin")


def grant_of(db, device_id, user):
    return db.value("SELECT level FROM grants WHERE device_id=? AND user=?", device_id, user) if user else None


def level_for(auth, name, device_id, self_id=""):
    """own | control | view | None of member `name` on a device. Admin rights
    are not in here: an admin steers only what is theirs or granted."""
    row = auth.device(device_id)
    if not row:
        return None
    if device_id == self_id or (name and device_owner(auth, row) == name):
        return "own"
    return grant_of(auth.db, device_id, name)


def self_of(who):
    return who.id if who is not None and who.kind == "device" else ""


def level(auth, who, device_id):
    return level_for(auth, member(auth, who), device_id, self_of(who))


def visible_for(auth, name, self_id=""):
    """{device id: level} of what a member owns or was granted."""
    granted = {row["device_id"]: row["level"]
               for row in auth.db.all("SELECT device_id, level FROM grants WHERE user=?", name)} if name else {}
    out = {}
    for row in auth.db.all("SELECT * FROM devices"):
        if row["id"] == self_id or (name and device_owner(auth, row) == name):
            out[row["id"]] = "own"
        elif row["id"] in granted:
            out[row["id"]] = granted[row["id"]]
    return out


def visible(auth, who):
    return visible_for(auth, member(auth, who), self_of(who))


def need_device(request, device_id, want="control"):
    """The caller, when they may `want` (view | control | own) this device;
    404 when they may not see it at all, 403 when they may only look."""
    who = need(request, "read")
    got = level(request.app["auth"], who, device_id)
    if got is None:
        raise Refused(404, "No such device", "missing")
    if RANK[got] < RANK[want]:
        raise Refused(403, f"This needs {want} on that device", "forbidden")
    return who


def need_plugs(request):
    """Smart plugs stay with admins and their devices (switched deliberately)."""
    who = need(request, "home")
    if not admin_member(request.app["auth"], who):
        raise Refused(403, "Plugs are switched by an admin", "forbidden")
    return who


# ── grants ─────────────────────────────────────────────────────────────────
def grants(db, device_id):
    return db.all("SELECT user, level, by, created FROM grants WHERE device_id=? ORDER BY user", device_id)


def set_grant(auth, device_id, user, lvl, by):
    if lvl not in LEVELS:
        raise ValueError("level is view or control")
    if not isinstance(user, str) or not auth.user(user):
        raise Refused(400, "No such user", "invalid")
    if device_owner(auth, auth.device(device_id)) == user:
        raise Refused(400, "That user owns the device", "invalid")
    auth.db.run("INSERT OR REPLACE INTO grants(device_id, user, level, by, created) VALUES (?, ?, ?, ?, ?)",
                device_id, user, lvl, by, time.time())


def drop_grant(auth, device_id, user):
    return auth.db.run("DELETE FROM grants WHERE device_id=? AND user=?", device_id, user).rowcount


def need_owner(request, device_id):
    """Grants: the owner, signed in, or an admin (account management)."""
    who = need(request, "read")
    a = request.app["auth"]
    got = level(a, who, device_id)
    if not a.device(device_id) or got is None and not who.admin:
        raise Refused(404, "No such device", "missing")
    if not who.admin and (got != "own" or who.kind != "user"):
        raise Refused(403, "Only the owner, signed in, shares a device", "forbidden")
    return who


# ── admin reads: another member's data, read only, logged ─────────────────
def _reminders(app, user, query):
    return {"reminders": app["reminders"].listing(user, time.time()), "levels": app["reminders"].levels(user)}


def _watches(app, user, query):
    return {"watches": app["watches"].listing(user)}


def _games(app, user, query):
    return {"wishes": app["games"].wishes(user)}


def _expenses(app, user, query):
    return app["expenses"].overview(user, [row["name"] for row in app["auth"].users()])


def _browse(app, user, query):
    rows = app["db"].all("SELECT kind, id, page, data, updated FROM browse WHERE owner=? ORDER BY updated DESC LIMIT 500", user)
    return {"browse": rows}


PRIVATE_COLS = ("mind",)     # end-to-end encrypted and private beyond that: not in an admin read at all


def _sync(app, user, query):
    col = query.get("col")
    if not col:
        return {"collections": [c for c in app["sync"].collections(user) if c.get("col") not in PRIVATE_COLS]}
    from .sync import collection
    if col in PRIVATE_COLS:
        raise Refused(403, "Private to its member", "forbidden")
    return app["sync"].pull(user, collection(col), "user", query.get("since", 0))


def _vault(app, user, query):
    return {"vault": app["vault"].state(user)}       # public keys and states; the items stay sealed


def _sessions(app, user, query):
    return {"sessions": app["auth"].sessions(user)}


def _devices(app, user, query):
    a = app["auth"]
    return {"devices": [dict(a.device_json(row), access=lvl)
                        for row in a.db.all("SELECT * FROM devices ORDER BY name COLLATE NOCASE")
                        for lvl in [visible_for(a, user).get(row["id"])] if lvl]}


def _peers(app, user, query):
    return {"peers": app["peers"].list(user)}


def _canvas_scenes(app, user, query):
    return {"scenes": app["canvas"].scenes_of(user)}


def _log(app, user, query):
    return {"log": app["log"].list("", int(query.get("limit") or 100), user)}


ADMIN_READS = {"reminders": _reminders, "watches": _watches, "games": _games, "expenses": _expenses,
               "reader": _browse, "sync": _sync, "vault": _vault, "sessions": _sessions, "devices": _devices,
               "peers": _peers, "canvas_scenes": _canvas_scenes, "login_history": _log}


async def admin_read(request):
    """GET /api/admin/users/{name}/{area}[?col=&since=]: an admin (signed in) reads one member's area."""
    who = need(request, "admin")
    if who.kind != "user":
        raise Refused(403, "Sign in as an admin", "forbidden")
    name, area = request.match_info["name"], request.match_info["area"]
    if not request.app["auth"].user(name):
        raise Refused(404, "No such user", "missing")
    reader = ADMIN_READS.get(area)
    if reader is None:
        raise Refused(404, f"No admin view of {area}", "missing")
    request.app["log"].add("admin_read", who.label, client_ip(request),
                           {"user": name, "area": area, **({"col": request.query["col"]} if request.query.get("col") else {})})
    return {"user": name, "area": area, **reader(request.app, name, request.query)}


async def admin_areas(request):
    need(request, "admin")
    return {"reads": sorted(ADMIN_READS), "areas": {name: {"class": cls, "where": where} for name, (cls, where) in AREAS.items()}}


def routes(app):
    app.router.add_get("/api/admin/areas", admin_areas)
    app.router.add_get("/api/admin/users/{name}/{area}", admin_read)


# ── events ─────────────────────────────────────────────────────────────────
def device_views(app):
    """Hub.views: what each client gets of the events about devices and sign-ins.
    Device changes go to who may see the device and to admins (they manage
    devices); its live state (power, canvas) and the relays only to who
    owns it or was granted it."""
    auth = app["auth"]

    def sees(device_id, name):
        return level_for(auth, name, device_id) is not None

    def state(data, name, admin):
        return data if sees(data.get("device"), name) else None

    def device(data, name, admin):
        if admin or data.get("member") == name:
            return data
        return data if sees((data.get("device") or {}).get("id"), name) else None

    def relayed(data, name, admin):
        return data if name and device_owner(auth, auth.device(data.get("device"))) == name else None

    def power(data, name, admin):
        mine = visible_for(auth, name)
        return dict(data, devices=[dict(d, access=mine[d["id"]]) for d in data.get("devices") or [] if d.get("id") in mine])

    def own(data, name, admin):
        return data if data.get("who") == name else None

    def security(data, name, admin):
        return data if admin or data.get("name") == name else None

    return {"device": device, "power": power, "canvas": state, "canvas_history": state,
            "power_pair": relayed, "power_command": relayed, "canvas_command": relayed,
            "login": own, "login_failed": security, "locked": security}
