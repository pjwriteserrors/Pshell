"""The app store (docs/mobile-apps.md › netcore › App Store): the phone apps'
APKs, uploaded by a PC after every build, installed and updated by netcore.

Kept under `<state>/apks/<package>/<code>.apk` with `<code>.json` beside it
({package, name, code, version, size, sha256, cert, at, by, notes, source,
source_at, dirty}: `source` names what it was built from, so a phone can
tell a rebuild from a new version); the last
KEEP builds of each app stay. `cert` is the SHA-256 of the signing
certificate the PC read: a build signed with another key could not update
what is installed, so it is refused (409) until the old ones are removed.

- GET  /api/apps                      every app's newest build (and how many are kept)
- GET  /api/apps/{package}/apk[?code] the APK (the newest, or that build)
- POST /api/apps/{package}?code=&name=&version=&cert=&sha256=   the APK as the body (an admin or an admin's device)
- DELETE /api/apps/{package}          all builds of an app (admin)

The event `apps {package, code}` goes to every member after an upload, so a
phone can update at once.
"""
import hashlib
import json
import os
import re
import shutil
import time
from pathlib import Path

from aiohttp import web

from .auth import Refused, client_ip, need

KEEP = 3
MAX_SIZE = 200 * 1024 * 1024
PACKAGE = re.compile(r"^dev\.pshell(\.[a-z][a-z0-9_]*)+$")


class AppStore:
    def __init__(self, state, hub):
        self.dir = Path(state) / "apks"
        self.dir.mkdir(parents=True, exist_ok=True)
        self.hub = hub

    def builds(self, package):
        folder = self.dir / package
        out = []
        for meta in folder.glob("*.json") if folder.is_dir() else ():
            try:
                data = json.loads(meta.read_text())
            except (OSError, ValueError):
                continue
            if (folder / f"{data.get('code')}.apk").is_file():
                out.append(data)
        return sorted(out, key=lambda d: d["code"], reverse=True)

    def list(self):
        apps = []
        for folder in sorted(self.dir.iterdir()) if self.dir.is_dir() else ():
            builds = self.builds(folder.name) if folder.is_dir() else []
            if builds:
                apps.append({**builds[0], "builds": len(builds)})
        return apps

    def total(self):
        return sum(f.stat().st_size for f in self.dir.rglob("*.apk"))

    def path(self, package, code=None):
        builds = self.builds(package)
        if code is not None:
            builds = [b for b in builds if b["code"] == code]
        if not builds:
            return None, None
        return self.dir / package / f"{builds[0]['code']}.apk", builds[0]

    def add(self, package, meta, temp):
        """Keeps the upload in `temp` as `meta['code']`; drops the oldest past KEEP."""
        folder = self.dir / package
        folder.mkdir(parents=True, exist_ok=True)
        old = self.builds(package)
        if old and meta.get("cert") and old[0].get("cert") and old[0]["cert"] != meta["cert"]:
            raise Refused(409, "Signed with another key than the builds before", "conflict")
        if any(b["code"] >= meta["code"] for b in old):
            same = next((b for b in old if b["code"] == meta["code"]), None)
            if same and same.get("sha256") == meta["sha256"]:
                os.unlink(temp)
                # the same file again: what the PC knows about it now (source, notes) is kept
                kept = {**same, **{k: meta[k] for k in ("source", "source_at", "dirty", "notes", "cert", "name") if meta.get(k)}}
                if kept != same:
                    (folder / f"{same['code']}.json").write_text(json.dumps(kept))
                return kept, False
            if old[0]["code"] >= meta["code"]:
                raise Refused(409, f"Build {meta['code']} is not newer than {old[0]['code']}", "conflict")
        shutil.move(temp, folder / f"{meta['code']}.apk")
        (folder / f"{meta['code']}.json").write_text(json.dumps(meta))
        for gone in self.builds(package)[KEEP:]:
            for suffix in (".apk", ".json"):
                try:
                    (folder / f"{gone['code']}{suffix}").unlink()
                except FileNotFoundError:
                    pass
        self.hub.emit("apps", package=package, code=meta["code"], name=meta.get("name", ""))
        return meta, True

    def remove(self, package):
        shutil.rmtree(self.dir / package, ignore_errors=True)
        self.hub.emit("apps", package=package, code=0, name="")


def _package(request):
    package = request.match_info["package"]
    if not PACKAGE.match(package):
        raise Refused(400, "Not a pshell app", "invalid")
    return package


def _admin(request):
    from .access import admin_member
    who = need(request)
    if not admin_member(request.app["auth"], who):
        raise Refused(403, "Apps are published by an admin", "forbidden")
    return who


async def get_apps(request):
    need(request)
    store = request.app["appstore"]
    return web.json_response({"apps": store.list(), "size": store.total(), "keep": KEEP})


async def get_apk(request):
    need(request)
    package = _package(request)
    code = request.query.get("code")
    path, meta = request.app["appstore"].path(package, int(code) if code and code.isdigit() else None)
    if path is None:
        raise Refused(404, "No such build", "missing")
    return web.FileResponse(path, headers={
        "Content-Type": "application/vnd.android.package-archive",
        "X-Apk-Code": str(meta["code"]), "X-Apk-Sha256": meta.get("sha256", ""),
    })


async def post_apk(request):
    who = _admin(request)
    package = _package(request)
    query = request.query
    try:
        code = int(query.get("code", ""))
    except ValueError:
        raise Refused(400, "code is the versionCode", "invalid")
    try:
        notes = json.loads(query.get("notes") or "[]")
    except ValueError:
        notes = []
    store = request.app["appstore"]
    temp = store.dir / f".upload-{package}-{code}-{os.getpid()}"
    digest = hashlib.sha256()
    size = 0
    try:
        with open(temp, "wb") as out:
            async for chunk in request.content.iter_chunked(1 << 16):
                size += len(chunk)
                if size > MAX_SIZE:
                    raise Refused(413, "Too big", "invalid")
                digest.update(chunk)
                out.write(chunk)
        sha = digest.hexdigest()
        if query.get("sha256") and query["sha256"] != sha:
            raise Refused(400, "The upload did not arrive whole", "invalid")
        if size < 1024:
            raise Refused(400, "Not an APK", "invalid")
        meta = {
            "package": package, "name": str(query.get("name") or package.rsplit(".", 1)[-1])[:40],
            "code": code, "version": str(query.get("version") or code)[:40], "size": size, "sha256": sha,
            "cert": str(query.get("cert") or "")[:100], "at": time.time(), "by": who.label,
            "source": str(query.get("source") or "")[:64], "source_at": int(query.get("source_at") or 0) if str(query.get("source_at") or "0").isdigit() else 0,
            "dirty": query.get("dirty") == "1",
            "notes": [{"at": float(n.get("at", 0)), "text": str(n.get("text", ""))[:200]} for n in notes if isinstance(n, dict)][:30],
        }
        meta, fresh = store.add(package, meta, temp)
    finally:
        if temp.exists():
            temp.unlink()
    request.app["log"].add("app_published" if fresh else "app_same", who.label, client_ip(request), {"package": package, "code": code})
    return web.json_response({"ok": True, "fresh": fresh, "app": meta})


async def delete_app(request):
    _admin(request)
    request.app["appstore"].remove(_package(request))
    return web.json_response({"ok": True})


def routes(app):
    app.router.add_get("/api/apps", get_apps)
    app.router.add_get("/api/apps/{package}/apk", get_apk)
    app.router.add_post("/api/apps/{package}", post_apk)
    app.router.add_delete("/api/apps/{package}", delete_app)
