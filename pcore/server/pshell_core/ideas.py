"""Ideas' mockups (docs/core.md "Ideas"): the HTML pages Claude writes for an
idea of the sync collection `ideas` (records `i:<id>`, netcore's Ideas).

The ideas themselves are plain sync records; only the pages live here, one
file per version: `<state>/ideas/<owner>/<idea>/v<n>.html`. Whoever builds a
mockup (a PC's ideaai.py with its device token, or the AI worker on the Pi
with the service key of `ai`) stores it here and gets its version number;
the owner hears `idea {id, v, title}`.

A page is Claude's, so it is served sandboxed: an opaque origin (no cookies,
no API of core), nothing loaded from anywhere, inline styles and scripts
only.

  GET    /api/ideas/{id}/v{n}.html       the page (a member's browser or device)
  GET    /api/ideas/{id}/v{n}            → {html} (a builder revising it)
  POST   /api/ideas/{id}/mockups {html}  → {v}
  DELETE /api/ideas/{id}/mockups         every version (the idea was deleted)
  GET    /api/ai-worker/ideas/{owner}/{id}/v{n}            the worker's way to the same
  POST   /api/ai-worker/ideas/{owner}/{id}/mockups {html}
"""
import os
import re
import shutil

from aiohttp import web

from .auth import Refused
from .services import body

IDEA = re.compile(r"^i:[A-Za-z0-9_-]{1,60}$")
OWNER = re.compile(r"^[A-Za-z0-9][A-Za-z0-9_.-]{0,63}$")
MAX_HTML = 600 * 1024
MAX_VERSIONS = 50
SANDBOX = ("sandbox allow-scripts allow-forms allow-modals; default-src 'none'; "
           "style-src 'unsafe-inline'; script-src 'unsafe-inline'; img-src data: blob:; font-src data:; media-src data: blob:")


def idea_id(value):
    text = str(value or "")
    if not IDEA.match(text):
        raise ValueError("An idea is i:<id>")
    return text


def owner_name(value):
    text = str(value or "")
    if not OWNER.match(text):
        raise Refused(404, "No such member", "missing")
    return text


class Ideas:
    def __init__(self, state, hub, db=None):
        self.root = os.path.join(str(state), "ideas")
        self.hub = hub
        self.db = db

    def folder(self, owner, idea):
        return os.path.join(self.root, owner_name(owner), idea_id(idea).replace(":", "_"))

    def versions(self, owner, idea):
        try:
            names = os.listdir(self.folder(owner, idea))
        except OSError:
            return []
        return sorted(int(m.group(1)) for m in (re.match(r"^v(\d+)\.html$", n) for n in names) if m)

    def read(self, owner, idea, v):
        try:
            with open(os.path.join(self.folder(owner, idea), f"v{int(v)}.html"), encoding="utf-8") as handle:
                return handle.read()
        except (OSError, ValueError):
            raise Refused(404, "No such mockup", "missing")

    def title(self, owner, idea):
        if self.db is None:
            return ""
        import json
        row = self.db.value("SELECT fields FROM sync_records WHERE owner=? AND col='ideas' AND scope='user' AND id=? AND deleted=0", owner, idea)
        try:
            return str(json.loads(row or "{}").get("title") or "")[:200]
        except ValueError:
            return ""

    def store(self, owner, idea, html, by=""):
        html = str(html or "")
        if not html.strip():
            raise ValueError("html is empty")
        if len(html.encode("utf-8")) > MAX_HTML:
            raise ValueError("A mockup is larger than 600 KB")
        have = self.versions(owner, idea)
        if len(have) >= MAX_VERSIONS:
            raise Refused(409, "Too many versions of this idea", "full")
        v = (have[-1] if have else 0) + 1
        folder = self.folder(owner, idea)
        os.makedirs(folder, exist_ok=True)
        temp = os.path.join(folder, f".v{v}.tmp")
        with open(temp, "w", encoding="utf-8") as handle:
            handle.write(html)
        os.replace(temp, os.path.join(folder, f"v{v}.html"))
        self.hub.emit("idea", to={owner}, id=idea, v=v, title=self.title(owner, idea), by=str(by or "")[:40])
        return v

    def remove(self, owner, idea):
        shutil.rmtree(self.folder(owner, idea), ignore_errors=True)


# ── HTTP ───────────────────────────────────────────────────────────────────
def member(request):
    from .browse import member as of
    return of(request)


def version(request):
    try:
        return int(request.match_info["v"])
    except ValueError:
        raise ValueError("v is a number")


async def get_page(request):
    owner = member(request)
    html = request.app["ideas"].read(owner, idea_id(request.match_info["id"]), version(request))
    return web.Response(text=html, content_type="text/html", headers={
        "Content-Security-Policy": SANDBOX, "Cache-Control": "no-store", "X-Content-Type-Options": "nosniff",
        "Referrer-Policy": "no-referrer"})


async def get_html(request):
    owner = member(request)
    return {"html": request.app["ideas"].read(owner, idea_id(request.match_info["id"]), version(request))}


async def post_mockup(request):
    owner = member(request)
    data = await body(request)
    who = request["who"]
    by = who.name if who.kind == "device" else owner
    return {"v": request.app["ideas"].store(owner, idea_id(request.match_info["id"]), data.get("html"), data.get("by") or by)}


async def delete_mockups(request):
    owner = member(request)
    request.app["ideas"].remove(owner, idea_id(request.match_info["id"]))
    return {"ok": True}


def worker_owner(request):
    from .aiwork import check
    check(request)
    owner = owner_name(request.match_info["owner"])
    if owner not in {user["name"] for user in request.app["auth"].users()}:
        raise Refused(404, "No such member", "missing")
    return owner


async def worker_get(request):
    owner = worker_owner(request)
    return {"html": request.app["ideas"].read(owner, idea_id(request.match_info["id"]), version(request))}


async def worker_post(request):
    owner = worker_owner(request)
    data = await body(request)
    return {"v": request.app["ideas"].store(owner, idea_id(request.match_info["id"]), data.get("html"), data.get("by") or "pi")}


def routes(app):
    app["ideas"] = Ideas(app["config"].state, app["hub"], app["db"])
    app.router.add_get("/api/ideas/{id}/v{v:\\d+}.html", get_page)
    app.router.add_get("/api/ideas/{id}/v{v:\\d+}", get_html)
    app.router.add_post("/api/ideas/{id}/mockups", post_mockup)
    app.router.add_delete("/api/ideas/{id}/mockups", delete_mockups)
    app.router.add_get("/api/ai-worker/ideas/{owner}/{id}/v{v:\\d+}", worker_get)
    app.router.add_post("/api/ai-worker/ideas/{owner}/{id}/mockups", worker_post)
