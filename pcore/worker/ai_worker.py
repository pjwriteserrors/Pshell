#!/usr/bin/env python3
"""pshell-ai: Claude Code for the apps, on the Pi (docs/core.md "AI worker").

Answers what the apps ask Claude for, so nobody waits for a PC that is on:
Health's food estimates (foodai.py), Skin's product ratings (skinai.py),
Kitchen's recipe imports (kitchenai.py) and the mockups of netcore's Ideas
(ideaai.py), the same modules the PCs run. It
reaches the requests through core's /api/ai-worker (aiwork.py) with the
service key of `ai`; the PCs still take requests while it is away, and the
claim settles who answers one.

  ai_worker.py          run (the container's command)

Started as root only to read keys/ai.key, then runs as PSHELL_UID. Claude
Code signs in with the token of `claude setup-token` in /state/claude.token
(pcore/deploy.sh ai-token); without one nothing is taken. A Kitchen video
waits VIDEO_GRACE s for a PC (it has whisper for the sound, the Pi not).
GET 127.0.0.1:8098/api/health is core's probe.
"""
import json
import os
import socket
import sys
import threading
import time
import urllib.error
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

HERE = os.path.dirname(os.path.abspath(__file__))
for folder in (os.path.join(HERE, "sync"), os.path.join(HERE, "..", "..", "scripts", "sync")):
    if os.path.isfile(os.path.join(folder, "foodai.py")):
        sys.path.insert(0, folder)
        break

import foodai  # noqa: E402
import hlc  # noqa: E402
import ideaai  # noqa: E402
import kitchenai  # noqa: E402
import skinai  # noqa: E402

CORE = os.environ.get("CORE_URL", "http://127.0.0.1:8097")
KEY_FILE = os.environ.get("AI_KEY_FILE", "/keys/ai.key")
STATE = os.environ.get("AI_STATE", "/state")
TOKEN_FILE = os.path.join(STATE, "claude.token")
PORT = int(os.environ.get("AI_PORT", "8098"))
WAIT = 25              # the feed's long poll
AGAIN = 30             # every request looked at again (claims that went stale, videos past their grace)
VIDEO_GRACE = 120
UA = "pshell-ai/1"


def log(*parts):
    print(time.strftime("%Y-%m-%d %H:%M:%S"), *parts, flush=True)


class Offline(Exception):
    pass


class Core:
    """core's /api/ai-worker"""

    def __init__(self, base, key, timeout=15):
        self.base = base.rstrip("/")
        self.key = key
        self.timeout = timeout

    def call(self, method, path, body=None, timeout=None):
        data = json.dumps(body).encode() if body is not None else None
        request = urllib.request.Request(self.base + path, data=data, method=method, headers={
            "X-Service-Key": self.key, "User-Agent": UA, "X-Pshell": "1", "Content-Type": "application/json"})
        try:
            with urllib.request.urlopen(request, timeout=timeout or self.timeout) as response:
                return json.loads(response.read() or b"{}")
        except urllib.error.HTTPError as error:
            try:
                detail = json.loads(error.read() or b"{}")
            except ValueError:
                detail = {}
            raise RuntimeError(f"core {error.code}: {detail.get('error') or detail}")
        except (OSError, urllib.error.URLError) as error:
            raise Offline(str(error))

    def feed(self, since, wait=0):
        return self.call("GET", f"/api/ai-worker/feed?since={int(since)}&wait={wait}", timeout=wait + 15)

    def push(self, col, owner, records):
        return self.call("POST", "/api/ai-worker/push", {"col": col, "owner": owner, "records": records})


class Remote:
    """What FoodAi and its kin ask of pcore (push, pull), for one member's
    `training` or the household's `ai`."""

    def __init__(self, core, owner):
        self.core = core
        self.owner = owner

    def push(self, col, records, changes):
        return self.core.push(col, self.owner, records)

    def idea_html(self, rid, v):
        return self.core.call("GET", f"/api/ai-worker/ideas/{self.owner}/{rid}/v{int(v)}")

    def idea_store(self, rid, html, by):
        return self.core.call("POST", f"/api/ai-worker/ideas/{self.owner}/{rid}/mockups", {"html": html, "by": by}, timeout=60)

    def pull(self, col, since):
        page = self.core.feed(since)
        page["records"] = [r for r in page.get("records") or [] if r["col"] == col and r["owner"] == self.owner]
        return page


class Kitchen(kitchenai.KitchenAi):
    """A video waits a while for a PC: it has whisper for the sound."""

    def pending(self, records):
        now = self.now() * 1000
        found = []
        for rid in super().pending(records):
            fields, clocks = records[rid]
            data = fields.get("input") if isinstance(fields.get("input"), dict) else {}
            if fields.get("state") == "waiting" and (data.get("source") == "video" or kitchenai.video_host(str(data.get("url") or ""))):
                try:
                    asked = int(str(clocks.get("state") or "0")[:15])
                except ValueError:
                    asked = 0
                if now - asked < VIDEO_GRACE * 1000:
                    continue
            found.append(rid)
        return found


class Worker:
    def __init__(self, core, state=STATE, token_file=TOKEN_FILE, kinds=None):
        self.core = core
        self.state = state
        self.token_file = token_file
        self.clock = hlc.Clock("ai-" + (socket.gethostname().split(".")[0] or "pi"))
        self.records = {}              # (col, owner) → {id: (fields, clocks)}
        self.workers = {}              # (col, owner) → [FoodAi, …]
        self.kinds = kinds or {"training": [foodai.FoodAi], "ai": [skinai.SkinAi, Kitchen], "ideas": [ideaai.IdeaAi]}
        self.cursor = 0
        self.online = False
        self.error = ""
        self.last_round = 0
        self.later = set()

    # ── Claude Code's sign-in ──
    def token(self):
        try:
            with open(self.token_file) as handle:
                return handle.read().strip()
        except OSError:
            return ""

    def ready(self):
        token = self.token()
        if token:
            os.environ["CLAUDE_CODE_OAUTH_TOKEN"] = token
        else:
            os.environ.pop("CLAUDE_CODE_OAUTH_TOKEN", None)
        return bool(token)

    # ── the requests ──
    def take(self, page):
        """a feed page into the copy; → the (col, owner) it touched"""
        touched = set()
        for record in page.get("records") or []:
            for stamp in (record.get("clocks") or {}).values():
                self.clock.observe(stamp)
            key = (record["col"], record["owner"])
            store = self.records.setdefault(key, {})
            if (record.get("fields") or {}).get("_deleted"):
                store.pop(record["id"], None)
            else:
                store[record["id"]] = (record["fields"], record.get("clocks") or {})
            touched.add(key)
        self.cursor = page.get("cursor") or self.cursor
        return touched

    def handlers(self, key):
        if key not in self.workers:
            col, owner = key
            remote = Remote(self.core, owner)
            self.workers[key] = [kind(remote, self.clock, log=log, **({} if kind is foodai.FoodAi else {"state_dir": self.state}))
                                 for kind in self.kinds.get(col, [])]
        return self.workers[key]

    def poke(self, keys):
        if not self.ready():
            self.later |= set(keys)       # taken once a token is there
            return
        keys, self.later = set(keys) | self.later, set()
        for key in keys:
            for handler in self.handlers(key):
                handler.poke(dict(self.records.get(key, {})))

    def round(self, wait=WAIT):
        page = self.core.feed(self.cursor, wait)
        touched = self.take(page)
        while page.get("more"):
            page = self.core.feed(self.cursor)
            touched |= self.take(page)
        if time.monotonic() - self.last_round > AGAIN:
            touched |= set(self.records)
            self.last_round = time.monotonic()
        self.poke(touched)

    def run(self):
        while True:
            try:
                self.round()
                self.online, self.error = True, ""
            except Offline as error:
                self.online, self.error = False, str(error)
                time.sleep(5)
            except Exception as error:  # noqa: BLE001 – the worker goes on
                self.online, self.error = False, str(error)
                log("round:", repr(error))
                time.sleep(10)

    def health(self):
        busy = [h.name for hs in self.workers.values() for h in hs if h.thread and h.thread.is_alive()]
        return {"ok": True, "online": self.online, "signed_in": bool(self.token()), "busy": busy, "error": self.error}


def serve(worker, port=PORT):
    class Handler(BaseHTTPRequestHandler):
        def do_GET(self):
            if self.path.split("?")[0] != "/api/health":
                self.send_error(404)
                return
            data = json.dumps(worker.health()).encode()
            self.send_response(200)
            self.send_header("Content-Type", "application/json")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)

        def log_message(self, *args):
            pass

    server = ThreadingHTTPServer(("127.0.0.1", port), Handler)
    threading.Thread(target=server.serve_forever, daemon=True, name="health").start()
    return server


def drop_root():
    """the key is read; the rest runs as PSHELL_UID"""
    if os.getuid() != 0:
        return
    uid = int(os.environ.get("PSHELL_UID", "1000"))
    os.setgroups([])
    os.setgid(uid)
    os.setuid(uid)


def main():
    with open(KEY_FILE) as handle:
        key = handle.read().strip()
    drop_root()
    for folder in (STATE, os.environ.get("HOME") or "", os.environ.get("CLAUDE_CONFIG_DIR") or ""):
        if folder:
            os.makedirs(folder, mode=0o700, exist_ok=True)
    worker = Worker(Core(CORE, key))
    serve(worker)
    log("pshell-ai: started", "signed in" if worker.token() else "without a Claude token (pcore/deploy.sh ai-token)")
    worker.run()


if __name__ == "__main__":
    main()
