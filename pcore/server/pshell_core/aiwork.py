"""The AI worker's way to the requests (docs/core.md "AI worker").

The container pshell-ai on this Pi (pcore/worker/) answers with Claude Code
what the apps ask Claude for, so nobody waits for a PC that is on:
Health's food estimates (`aq:` records of every member's `training`),
Skin's product ratings and Kitchen's recipe imports (the household's `ai`),
the mockups of netcore's Ideas (`i:` records of every member's `ideas`, ideaai.py).
The PCs with Claude Code still take them when the worker is away; who wins
a request is settled by the claim (scripts/sync/foodai.py).

Narrow on purpose, because it reaches into every member's `training`:

- only with the service key of `ai` (keys/ai.key) and only from the Pi itself;
- reads only `aq:` records of `training` (scope user) and the household's `ai`;
- writes in `training` only the request's own fields (FOOD_FIELDS) of an
  `aq:` record that exists, in `ideas` only IDEA_FIELDS of an `i:` record
  that exists; in `ai` only records `sk:`, `kq:`, `kp:`, `ki:`.

  GET  /api/ai-worker/feed?since=<cursor>&wait=<s>
       → {records: [{col, owner, id, seq, fields, clocks}], cursor, more};
         waits up to `wait` s (≤ 25) for something new; owner "" is the household
  POST /api/ai-worker/push {col, owner, records: [{id, fields, clocks}]}
       → {cursor, records: [the merged record of each id]}
"""
import asyncio
import ipaddress
import json
import time

from .auth import Refused, client_ip
from .services import body
from .sync import HOUSEHOLD, MAX_BATCH, PAGE_BYTES, ident

SERVICE = "ai"
BY = "ai-worker"
FOOD_FIELDS = ("state", "pc", "claimed", "result", "error", "photo")
AI_PREFIXES = ("sk:", "kq:", "kp:", "ki:")
IDEA_FIELDS = ("state", "pc", "claimed", "error", "note", "mockups")
WAIT = 25
PAGE = 200


class AiWork:
    def __init__(self, db, sync):
        self.db = db
        self.sync = sync
        self.loop = None
        self.event = asyncio.Event()

    def listener(self, kind, data):
        """a sync event of `training` or `ai` wakes a waiting feed"""
        if kind == "sync" and data.get("col") in ("training", "ai", "ideas") and self.loop:
            self.loop.call_soon_threadsafe(self.event.set)

    def feed(self, since, limit=PAGE):
        since = max(0, int(since))
        rows = self.db.all("SELECT owner, col, id, seq, fields, clocks, size FROM sync_records WHERE seq>? AND ("
                           "(col='training' AND scope='user' AND substr(id, 1, 3)='aq:')"
                           " OR (col='ideas' AND scope='user' AND substr(id, 1, 2)='i:')"
                           " OR (col='ai' AND scope='household' AND owner=?)) ORDER BY seq LIMIT ?",
                           since, HOUSEHOLD, limit + 1)
        more = len(rows) > limit
        rows = rows[:limit]
        records, total, last = [], 0, since
        for row in rows:
            total += row["size"] or 0
            if total > PAGE_BYTES and records:
                more = True
                break
            records.append({"col": row["col"], "owner": "" if row["owner"] == HOUSEHOLD else row["owner"], "id": row["id"],
                            "seq": row["seq"], "fields": json.loads(row["fields"]), "clocks": json.loads(row["clocks"])})
            last = row["seq"]
        return {"records": records, "cursor": last if more else max(last, self.sync.cursor()), "more": more}

    def push(self, users, col, owner, records):
        if col not in ("training", "ai", "ideas"):
            raise ValueError("col is training, ai or ideas")
        if not isinstance(records, list) or not records or len(records) > MAX_BATCH:
            raise ValueError("records is a list of 1–500")
        for item in records:
            if not isinstance(item, dict) or not isinstance(item.get("fields"), dict):
                raise ValueError("A record is an object with fields")
            rid = ident(item.get("id"))
            if col in ("training", "ideas"):
                prefix, allowed = ("aq:", FOOD_FIELDS) if col == "training" else ("i:", IDEA_FIELDS)
                if not rid.startswith(prefix):
                    raise Refused(403, f"Only {prefix} records of {col}", "forbidden")
                wrong = [name for name in item["fields"] if name not in allowed]
                if wrong:
                    raise Refused(403, f"Not a request's field: {wrong[0][:40]}", "forbidden")
                if not self.db.value(f"SELECT 1 FROM sync_records WHERE owner=? AND col='{col}' AND scope='user' AND id=? AND deleted=0",
                                     owner, rid):
                    raise Refused(404, "No such request", "missing")
            elif not rid.startswith(AI_PREFIXES):
                raise Refused(403, "Only sk:, kq:, kp: and ki: records of ai", "forbidden")
        if col in ("training", "ideas"):
            if not isinstance(owner, str) or owner not in users:
                raise Refused(404, "No such member", "missing")
            return self.sync.push(owner, col, "user", records, (), BY)
        return self.sync.push(HOUSEHOLD, "ai", "household", records, (), BY)


def check(request):
    try:
        local = ipaddress.ip_address(client_ip(request)).is_loopback
    except ValueError:
        local = False
    if not local or not request.app["services"].check_key(SERVICE, request.headers.get("X-Service-Key")):
        raise Refused(403, "Wrong or missing service key", "service_key")


async def get_feed(request):
    check(request)
    work = request.app["aiwork"]
    work.loop = asyncio.get_running_loop()
    try:
        since = int(request.query.get("since") or 0)
        wait = min(max(float(request.query.get("wait") or 0), 0), WAIT)
    except ValueError:
        raise ValueError("since is a cursor, wait seconds")
    end = time.monotonic() + wait
    while True:
        work.event.clear()
        out = work.feed(since)
        left = end - time.monotonic()
        if out["records"] or left <= 0:
            return out
        try:
            await asyncio.wait_for(work.event.wait(), left)
        except asyncio.TimeoutError:
            pass


async def post_push(request):
    check(request)
    data = await body(request)
    users = {user["name"] for user in request.app["auth"].users()}
    return request.app["aiwork"].push(users, str(data.get("col") or ""), data.get("owner"), data.get("records"))


def routes(app):
    app["aiwork"] = AiWork(app["db"], app["sync"])
    app["hub"].listeners.append(app["aiwork"].listener)
    app.router.add_get("/api/ai-worker/feed", get_feed)
    app.router.add_post("/api/ai-worker/push", post_push)
