"""Devices: the PCs, laptops and phones with a token, and what each may do
in which service. A token is shown once, when it is made or rotated.

A service may also mint a device for its own scope (the NAS's `mint` for a
new PC): it sends its key and the credential of the person who asked
(`on_behalf`), core checks that person itself, and the new device gets
only that service's caps plus core `read`. A service alone cannot mint.
"""
from . import access, auth, verify
from .auth import Refused, need, need_confirmed
from .services import body


def device_event(app, action, row):
    # member: whose it is (for whom a revoked device's event is, access.device_views)
    app["hub"].emit("device", action=action, device=app["auth"].device_json(row),
                    member=access.device_owner(app["auth"], row))


async def list_devices(request):
    """Own devices and those granted, with `access` (own | control | view) and
    `member` (whose it is). An admin manages all of them: the others come
    with access "admin" (tokens, scopes, owner, grants; not steering).
    Own devices (and all, for an admin) carry their `grants`; a granted one
    does not show whom else it is shared with."""
    who = need(request, "read")
    a = request.app["auth"]
    seen = access.visible(a, who)
    rows = a.db.all("SELECT * FROM devices ORDER BY name COLLATE NOCASE")
    shared = {}
    for grant in a.db.all("SELECT device_id, user, level, by, created FROM grants ORDER BY user"):
        shared.setdefault(grant.pop("device_id"), []).append(grant)
    out = []
    for row in rows:
        level = seen.get(row["id"], "admin" if who.admin else None)
        if level is None:
            continue
        item = dict(a.device_json(row), access=level, member=access.device_owner(a, row))
        if level in ("own", "admin"):
            item["grants"] = shared.get(row["id"], [])
        out.append(item)
    return {"devices": out}


# ── grants: an owner shares one device with another member ──
async def list_grants(request):
    ident = request.match_info["id"]
    access.need_owner(request, ident)
    return {"grants": access.grants(request.app["db"], ident)}


async def add_grant(request):
    ident = request.match_info["id"]
    who = access.need_owner(request, ident)
    data = await body(request)
    a = request.app["auth"]
    user, level = data.get("user"), data.get("level", "view")
    access.set_grant(a, ident, user, level, who.label)
    request.app["log"].add("device_granted", who.label, auth.client_ip(request), {"id": ident, "user": user, "level": level})
    request.app["hub"].emit("grants", to={user, access.device_owner(a, a.device(ident))}, device=ident, user=user, level=level)
    return {"grants": access.grants(request.app["db"], ident)}


async def remove_grant(request):
    ident = request.match_info["id"]
    who = access.need_owner(request, ident)
    user = request.match_info.get("user") or request.query.get("user") or ""
    a = request.app["auth"]
    if not access.drop_grant(a, ident, user):
        raise Refused(404, "No such grant", "missing")
    request.app["log"].add("device_ungranted", who.label, auth.client_ip(request), {"id": ident, "user": user})
    request.app["hub"].emit("grants", to={user, access.device_owner(a, a.device(ident))}, device=ident, user=user, level=None)
    return {"grants": access.grants(request.app["db"], ident)}


async def on_behalf(request, data):
    """The service-key path of POST /api/devices."""
    services = request.app["services"]
    service = services.service_of_key(request.headers.get("X-Service-Key"))
    if not service:
        raise Refused(403, "Wrong service key", "service_key")
    caller = data.get("on_behalf")
    if not isinstance(caller, dict):
        raise Refused(403, "A service mints only on behalf of a signed-in caller (on_behalf)", "on_behalf")
    who, via = await verify.resolve(request.app, service, caller.get("cookie"), caller.get("bearer"),
                                    caller.get("basic"), str(caller.get("ip") or "")[:64])
    if who is None:
        raise Refused(403, f"on_behalf: {via}", "on_behalf")
    if "admin" not in verify.service_caps(services, service, who):
        raise Refused(403, f"Minting needs {service} admin", "forbidden")
    scopes = data.get("scopes") or {}
    if not isinstance(scopes, dict) or set(scopes) - {service, "core"}:
        raise Refused(403, f"A device minted by {service} has only {service} and core scopes", "scopes")
    if set(scopes.get("core", [])) - {"read"}:
        raise Refused(403, "A device minted by a service gets core read at most", "scopes")
    return who, f"{who.label} via {service}", str(caller.get("ip") or "")[:64]


async def add_device(request):
    data = await body(request)
    who = request.get("who")
    if who is None and "X-Service-Key" in request.headers:
        who, by, ip = await on_behalf(request, data)
    else:
        who = need(request, "admin")
        by, ip = who.label, auth.client_ip(request)
    a = request.app["auth"]
    row, token = a.add_device(data.get("name"), data.get("kind", "pc"), data.get("scopes") or {}, by,
                              data.get("mac") or "")
    request.app["log"].add("device_added", who.label, ip, {"id": row["id"], "name": row["name"], "by": by})
    device_event(request.app, "added", row)
    return {"device": a.device_json(row), "token": token}


async def add_own_device(request):
    """POST /api/devices/self {name, kind[, adopt]}: a signed-in member (a confirmed
    session: the app has just been given the password) makes a device of their
    own – the base app on a phone – with core `read`. Its token is shown once.
    With `adopt` (the id of one of their devices of that kind) no new device is
    made: the app gets a token of its own for that one."""
    who = request.get("who")
    if who is None or who.kind != "user":
        raise Refused(403, "Sign in with your password", "forbidden")
    if not auth.is_confirmed(request, who):
        raise Refused(403, "Confirm with your password first", "confirm")
    data = await body(request)
    kind = data.get("kind", "phone")
    a = request.app["auth"]
    adopt = str(data.get("adopt") or "")
    if adopt:
        # the same phone is in core already (an older app holds its token): this app gets one of its own for it
        row = a.device(adopt)
        if not row or row.get("owner") != who.id or row["kind"] != kind:
            raise Refused(404, "No such device of yours", "missing")
        token = a.app_token(adopt, data.get("app") or "core")
        request.app["log"].add("device_token", who.label, auth.client_ip(request), {"id": row["id"], "name": row["name"], "by": "self"})
        return {"device": a.device_json(row), "token": token}
    row, token = a.add_device(data.get("name"), kind, {"core": ["read", "home"]}, who.label, "")
    a.db.run("UPDATE devices SET owner=? WHERE id=?", who.id, row["id"])
    row = a.device(row["id"])
    request.app["log"].add("device_added", who.label, auth.client_ip(request), {"id": row["id"], "name": row["name"], "by": "self"})
    device_event(request.app, "added", row)
    return {"device": a.device_json(row), "token": token}


async def patch_device(request):
    data = await body(request)
    who = request.get("who")
    # a device keeps its own name and mac (wake-on-LAN) up to date; scopes and kind stay an admin's
    own = who is not None and who.kind == "device" and who.id == request.match_info["id"]
    if not (own and set(data) <= {"name", "mac"}):
        who = need(request, "admin")
    a = request.app["auth"]
    row = a.update_device(request.match_info["id"], name=data.get("name"), scopes=data.get("scopes"),
                          mac=data.get("mac"), kind=data.get("kind"))
    if "owner" in data:
        owner = str(data["owner"] or "")
        if owner and not a.user(owner):
            raise Refused(400, "No such user", "invalid")
        a.db.run("UPDATE devices SET owner=? WHERE id=?", owner, row["id"])
        row = a.device(row["id"])
    request.app["log"].add("device_changed", who.label, auth.client_ip(request),
                           {"id": row["id"], "fields": sorted(key for key in data if key in ("name", "scopes", "mac", "kind", "owner"))})
    device_event(request.app, "changed", row)
    return {"device": a.device_json(row)}


async def remove_device(request):
    who = need(request, "admin")
    ident = request.match_info["id"]
    if who.kind == "device" and who.id == ident:
        need_confirmed(request)
    a = request.app["auth"]
    row = a.device(ident)
    if not row:
        raise Refused(404, "No such device", "missing")
    a.remove_device(ident)
    request.app["log"].add("device_revoked", who.label, auth.client_ip(request), {"id": ident, "name": row["name"]})
    device_event(request.app, "revoked", row)
    return {"ok": True}


async def rotate(request):
    who = need(request, "admin")
    a = request.app["auth"]
    ident = request.match_info["id"]
    token = a.rotate(ident)
    row = a.device(ident)
    request.app["log"].add("token_rotated", who.label, auth.client_ip(request), {"id": ident, "name": row["name"]})
    device_event(request.app, "rotated", row)
    return {"token": token, "device": a.device_json(row)}


def routes(app):
    app.router.add_post("/api/devices/self", add_own_device)
    app.router.add_get("/api/devices", list_devices)
    app.router.add_post("/api/devices", add_device)
    app.router.add_patch("/api/devices/{id}", patch_device)
    app.router.add_delete("/api/devices/{id}", remove_device)
    app.router.add_post("/api/devices/{id}/rotate", rotate)
    app.router.add_get("/api/devices/{id}/grants", list_grants)
    app.router.add_post("/api/devices/{id}/grants", add_grant)
    app.router.add_delete("/api/devices/{id}/grants", remove_grant)
    app.router.add_delete("/api/devices/{id}/grants/{user}", remove_grant)
