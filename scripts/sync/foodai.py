"""Claude Code answers the Health app's food requests (docs/health-app.md
"Training"): records `aq:<id>` of the sync collection `training` with a
`photo` (base64 JPEG) and/or a `text`.

A request is taken when it waits (`state: waiting`) or its claim is older
than 10 minutes, and only on a PC with Claude Code (`ai_run.py models`):

1. claim it (`state: working`, `pc: <host>`, `claimed: <s>`) and look again
   after the merge: when another PC's claim won, leave it;
2. `ai_run.py complete` (Claude, the shared default's model when that is
   Claude, else sonnet; no tools) with the photo and the text, asking for
   JSON only;
3. write `result` and `state: done`, or `error` and `state: failed`; the
   photo goes (`photo: null`) either way, to save space.

The daemon (daemon.py) pokes it after each round of `training` with what the
round left in the store; the work runs in a thread of its own, one request
after the other, so rounds never wait for Claude.
"""
import json
import os
import re
import subprocess
import sys
import threading
import time

HERE = os.path.dirname(os.path.abspath(__file__))
AI_RUN = os.path.join(HERE, "..", "ai_run.py")
COL = "training"
STALE = 600            # a claim older than this is free again
ANSWER_TIMEOUT = 540   # Claude's time for one request (below STALE, so a claim does not go stale while it runs)
CHECK_AGAIN = 600      # Claude Code installed or not: asked again after this
BACKOFF = 600          # a request that could not be claimed or written is left alone this long
SETTLE = 2.0           # wait before looking whether the claim won

# the nutrient keys of docs/health-app.md with their units
NUTRIENTS = {"kcal": "kcal", "protein": "g", "carbs": "g", "sugar": "g", "fat": "g", "sat": "g", "fibre": "g",
             "salt": "g", "water": "ml", "vit_c": "mg", "vit_d": "µg", "b12": "µg", "calcium": "mg", "iron": "mg",
             "magnesium": "mg", "potassium": "mg", "zinc": "mg"}

PROMPT = """You estimate the food in a photo and/or a description for a nutrition log.
Answer with one JSON object and nothing else: no prose, no markdown, no code fences.

{
  "name": "<the dish, short, in the language of the description, else English>",
  "ingredients": [{"name": "<ingredient>", "grams": <number>, "nutrients": {<nutrients of this amount>}}],
  "nutrients": {<the totals of the whole dish as shown or described>},
  "portions": [{"name": "<e.g. Small bowl>", "factor": <number, 1 = the dish as shown>}]
}

Nutrient keys and units (numbers only, no units in the values): KEYS.
Give every key you can estimate sensibly and leave out the ones you cannot; never invent precision.
"portions" only when the food is served in portions of different sizes (bowls, plates, a pot): 2 to 4
presets around the amount shown. For something eaten whole (a sandwich, a bar, an apple, a drink) give [].
If there is no food, answer {"error": "<why>"}."""


def prompt():
    return PROMPT.replace("KEYS", ", ".join(f"{key} ({unit})" for key, unit in NUTRIENTS.items()))


class Failed(Exception):
    pass


# ── the answer ──────────────────────────────────────────────────────────────
def number(value, high=100000):
    if isinstance(value, bool):
        return None
    try:
        found = float(value)
    except (TypeError, ValueError):
        return None
    if found != found or found < 0 or found > high:
        return None
    return round(found, 2) if found % 1 else int(found)


def nutrients(value):
    if not isinstance(value, dict):
        return {}
    found = {}
    for key in NUTRIENTS:
        amount = number(value.get(key))
        if amount is not None:
            found[key] = amount
    return found


def parse(text):
    """Claude's text → the `result` of a request, or Failed."""
    text = str(text or "").strip()
    text = re.sub(r"^```(?:json)?\s*|\s*```$", "", text)
    start, end = text.find("{"), text.rfind("}")
    if start < 0 or end <= start:
        raise Failed("The answer was not JSON")
    try:
        data = json.loads(text[start:end + 1])
    except ValueError:
        raise Failed("The answer was not JSON")
    if not isinstance(data, dict):
        raise Failed("The answer was not JSON")
    if data.get("error") and not data.get("name"):
        raise Failed(str(data["error"])[:300])
    name = str(data.get("name") or "").strip()[:120]
    ingredients = []
    for item in data.get("ingredients") or []:
        if not isinstance(item, dict) or not str(item.get("name") or "").strip():
            continue
        entry = {"name": str(item["name"]).strip()[:120], "nutrients": nutrients(item.get("nutrients"))}
        grams = number(item.get("grams"))
        if grams is not None:
            entry["grams"] = grams
        ingredients.append(entry)
        if len(ingredients) >= 40:
            break
    total = nutrients(data.get("nutrients"))
    # a total missing that every ingredient has
    for key in NUTRIENTS:
        if key not in total and ingredients and all(key in i["nutrients"] for i in ingredients):
            total[key] = round(sum(i["nutrients"][key] for i in ingredients), 2)
    portions = []
    for item in data.get("portions") or []:
        if isinstance(item, dict) and str(item.get("name") or "").strip():
            factor = number(item.get("factor"), 20)
            if factor:
                portions.append({"name": str(item["name"]).strip()[:60], "factor": factor})
        if len(portions) >= 6:
            break
    if not name or not total:
        raise Failed("The answer had no dish or no nutrients")
    return {"name": name, "ingredients": ingredients, "nutrients": total, "portions": portions}


def waiting(records, now, skip=None):
    """The ids of requests to take, oldest first."""
    skip = skip or {}
    found = []
    for rid, (fields, _) in records.items():
        if not rid.startswith("aq:") or fields.get("_deleted") or skip.get(rid, 0) > now:
            continue
        state = fields.get("state")
        if state == "waiting" or state == "working" and (number(fields.get("claimed"), 1e12) or 0) < now - STALE:
            found.append(rid)
    return sorted(found)


# ── the worker ──────────────────────────────────────────────────────────────
class FoodAi:
    def __init__(self, remote, clock, ai_run=AI_RUN, python=sys.executable, log=print, written=lambda: None,
                 settle=SETTLE, now=time.time):
        self.remote = remote
        self.clock = clock
        self.ai_run = ai_run
        self.python = python
        self.log = log
        self.written = written
        self.settle = settle
        self.now = now
        self.host = ""
        self.have = None          # Claude Code here (None: not asked yet)
        self.asked = 0
        self.skip = {}            # id → not before
        self.lock = threading.Lock()
        self.thread = None
        self.again = None

    def ai(self, command, request=None, timeout=30):
        out = subprocess.run([self.python, self.ai_run, command], input=json.dumps(request) if request is not None else "",
                             capture_output=True, text=True, timeout=timeout)
        lines = [line for line in out.stdout.splitlines() if line.strip()]
        try:
            return json.loads(lines[-1]) if lines else {}
        except ValueError:
            return {}

    def claude(self):
        """Whether Claude Code is here (asked again after a while)."""
        if self.have is None or self.now() - self.asked > CHECK_AGAIN:
            try:
                found = self.ai("models")
            except (OSError, subprocess.SubprocessError):
                found = {}
            self.have, self.asked = bool(found.get("claude")), self.now()
            self.host = str(found.get("host") or self.host or os.uname().nodename.split(".")[0])
        return self.have

    def model(self):
        try:
            found = self.ai("default")
        except (OSError, subprocess.SubprocessError):
            found = {}
        return str(found.get("model") or "sonnet") if found.get("provider") == "claude" else "sonnet"

    # ── pcore ──
    def write(self, rid, fields):
        stamp = self.clock.now()
        return self.remote.push(COL, [{"id": rid, "fields": fields, "clocks": {name: stamp for name in fields}}], [])

    def claim(self, rid):
        """True when this PC holds the request after the merge."""
        claimed = int(self.now())
        mine = {"state": "working", "pc": self.host, "claimed": claimed}
        answer = self.write(rid, mine)
        record = next((r for r in answer.get("records") or [] if r["id"] == rid), None)
        if record is None or any(record["fields"].get(k) != v for k, v in mine.items()):
            return False
        # another PC may have claimed it at the same time with a later clock: look again
        if self.settle:
            time.sleep(self.settle)
        since = answer.get("cursor") or 0
        while True:
            page = self.remote.pull(COL, since)
            for item in page.get("records") or []:
                if item["id"] == rid and any(item["fields"].get(k) != v for k, v in mine.items()):
                    return False
            since = page.get("cursor") or since
            if not page.get("more"):
                return True

    def answer(self, fields):
        text, photo = str(fields.get("text") or "").strip(), str(fields.get("photo") or "")
        if not text and not photo:
            raise Failed("Neither a photo nor a text")
        said = text or "What is this food? Estimate it from the photo."
        if text and photo:
            said = f"The photo shows the food. The user adds: {text}"
        user = {"role": "user", "content": said}
        if photo:
            user["images"] = [photo]
        request = {"provider": "claude", "model": self.model(), "messages": [{"role": "system", "content": prompt()}, user]}
        try:
            out = self.ai("complete", request, timeout=ANSWER_TIMEOUT)
        except subprocess.TimeoutExpired:
            raise Failed("Claude took too long")
        except (OSError, subprocess.SubprocessError) as error:
            raise Failed(f"Claude could not run: {error}"[:300])
        if out.get("error") or "text" not in out:
            raise Failed(str(out.get("error") or "No answer from Claude")[:300])
        return parse(out["text"])

    def handle(self, rid, fields):
        try:
            if not self.claim(rid):
                self.skip[rid] = self.now() + STALE
                self.log("foodai:", rid, "taken by another PC")
                return False
        except Exception as error:  # noqa: BLE001 – pcore away: later
            self.skip[rid] = self.now() + BACKOFF
            self.log("foodai: claim", rid, repr(error))
            return False
        try:
            done = {"result": self.answer(fields), "state": "done", "error": "", "photo": None}
        except Failed as error:
            done = {"state": "failed", "error": str(error), "photo": None}
        try:
            self.write(rid, done)
            self.skip[rid] = float("inf")       # a round from before may still show it waiting
        except Exception as error:  # noqa: BLE001 – the claim goes stale and another round takes it
            self.skip[rid] = self.now() + BACKOFF
            self.log("foodai: write", rid, repr(error))
            return False
        self.log("foodai:", rid, done["state"], done.get("error", ""))
        return True

    def run_once(self, records):
        """Takes every request of `records` that waits; → how many were answered."""
        ids = waiting(records, self.now(), self.skip)
        if not ids or not self.claude():
            return 0
        count = 0
        for rid in ids:
            if self.handle(rid, records[rid][0]):
                count += 1
                self.written()
        return count

    # ── from the daemon ──
    def poke(self, records):
        """A round of `training` ended with these records: work in the
        background, unless nothing waits."""
        if not waiting(records, self.now(), self.skip):
            return
        with self.lock:
            if self.thread and self.thread.is_alive():
                self.again = records
                return
            self.thread = threading.Thread(target=self.loop, args=(records,), daemon=True, name="foodai")
            self.thread.start()

    def loop(self, records):
        while records is not None:
            try:
                self.run_once(records)
            except Exception as error:  # noqa: BLE001 – the daemon goes on
                self.log("foodai:", repr(error))
            with self.lock:
                records, self.again = self.again, None
                if records is not None and not waiting(records, self.now(), self.skip):
                    records = None
