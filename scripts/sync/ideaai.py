"""Claude Code writes the mockup of an idea (netcore's Ideas, docs/core.md
"Ideas"): records `i:<id>` of the member's sync collection `ideas`.

An idea asks for a mockup with `state: waiting` (and `note`, what should
change, for a new version). Whoever takes it (a PC with Claude Code, or the
AI worker on the Pi; FoodAi's claim settles who):

1. reads `title`, `text`, `link`, the category's name and, for a new version,
   the last version's page (pcore `/api/ideas/<id>/v<n>`);
2. `ai_run.py complete` (no tools) with the redesign kit's CSS as the design
   language, asking for one self-contained interactive HTML page;
3. stores the page on pcore (→ its version `v`, pcore tells the owner) and
   writes `state: done`, `mockups: [... {v, at, note, by}]`, `note: ""`;
   or `state: failed` and `error`.

Only these fields are written (aiwork.IDEA_FIELDS on the Pi). At most DAILY
mockups a day on one builder: Claude's quota is the owner's.
"""
import json
import os
import re
import time

import foodai
from foodai import Failed

COL = "ideas"
DAILY = 30
MAX_HTML = 600 * 1024
AFTER = 60             # an idea just answered is looked at again after this
HERE = os.path.dirname(os.path.abspath(__file__))
KIT_PATHS = (os.path.join(HERE, "kit.css"), os.path.join(HERE, "..", "..", "docs", "mockups", "redesign", "kit.css"))

PROMPT = """You design a mockup for an idea of the user's own software, a home-grown ecosystem called pshell:
- the desktop shell (Quickshell/QML on the niri Wayland compositor: a bar, panels, a launcher, overlays),
- pshell-core ("pcore"), the server on a Raspberry Pi that holds all data and syncs it, with a web UI,
- netcore, the Android base app, and feature apps (Remote, Streams, Calendar, Music, NAS, Files, Messages,
  Work, Smart Home, Expenses, System, Health, Games, Words, Chat, Mind, Skin, Kitchen).

The idea comes in the user message as JSON (title, details, category, link, and for a new version the
page of the last version and what should change). Write the mockup as ONE complete, self-contained HTML
page and answer with that page only: starting with <!doctype html>, no prose, no markdown fences.

Rules for the page:
- An interactive, clickable prototype of one screen, not a gallery: working buttons, tabs, sheets,
  toggles and lists with JavaScript state. For the phone: one phone frame of 372x806 px centered on the
  page; for the desktop shell: a desktop-sized screen with the bar and the panel in question.
- Use the design language of the kit CSS below (its variables, shapes, cards, chips, dock, sheets): copy
  what you need into one <style> in the page.
- Nothing is loaded from anywhere: no links to CSS, fonts, scripts or images (they are blocked). Icons as
  inline SVG or simple Unicode. System fonts.
- All UI text in English, short self-explaining labels; no help or explanation texts in the UI.
- Realistic: only data and actions that such a feature could really have; no lorem ipsum.
- The page runs sandboxed in an opaque origin: no localStorage, sessionStorage, cookies or fetch;
  keep state in JavaScript variables.
- Under 300 KB.
For a new version keep what the last version did well and change what the note asks for.
If the idea is too vague to show anything, still make the best simple screen you can."""

CONTROL = re.compile(r"[\x00-\x08\x0b\x0c\x0e-\x1f\x7f]")


def clean(value, limit):
    return CONTROL.sub(" ", str(value or "")).strip()[:limit]


def kit():
    for path in KIT_PATHS:
        try:
            with open(path, encoding="utf-8") as handle:
                return handle.read()[:40000]
        except OSError:
            continue
    return ""


def page(text):
    """Claude's answer → the HTML page, or Failed."""
    text = str(text or "").strip()
    fenced = re.search(r"```(?:html)?\s*\n(.*?)```", text, re.S | re.I)
    if fenced and "<html" in fenced.group(1).lower():
        text = fenced.group(1).strip()
    low = text.lower()
    start = low.find("<!doctype html")
    if start < 0:
        start = low.find("<html")
    end = low.rfind("</html>")
    if start < 0 or end < start:
        raise Failed("The answer was no HTML page")
    html = text[start:end + len("</html>")]
    if len(html.encode("utf-8")) > MAX_HTML:
        raise Failed("The page was too large")
    return html


def versions(fields):
    found = fields.get("mockups")
    return [v for v in found if isinstance(v, dict) and isinstance(v.get("v"), int)] if isinstance(found, list) else []


def waiting(records, now, skip=None):
    skip = skip or {}
    found = []
    for rid, (fields, _) in records.items():
        if not rid.startswith("i:") or fields.get("_deleted") or skip.get(rid, 0) > now:
            continue
        state = fields.get("state")
        if state == "waiting" or state == "working" and (foodai.number(fields.get("claimed"), 1e12) or 0) < now - foodai.STALE:
            found.append(rid)
    return sorted(found)


class IdeaAi(foodai.FoodAi):
    col = COL
    name = "ideaai"

    def __init__(self, *args, state_dir=None, daily=DAILY, categories=None, **kwargs):
        super().__init__(*args, **kwargs)
        self.daily = daily
        self.count_file = os.path.join(state_dir or os.path.expanduser("~/.local/state/pshell/sync"), "ideaai-count.json")
        self.categories = categories or {}     # c:<id> → name, from the records of the round

    def pending(self, records):
        self.categories = {rid: clean(fields.get("name"), 60) for rid, (fields, _) in records.items()
                           if rid.startswith("c:") and not fields.get("_deleted")}
        return waiting(records, self.now(), self.skip)

    def used_today(self):
        day = time.strftime("%Y-%m-%d", time.localtime(self.now()))
        try:
            with open(self.count_file) as handle:
                saved = json.load(handle)
        except (OSError, ValueError):
            saved = {}
        return day, int(saved.get(day) or 0)

    def count(self):
        day, n = self.used_today()
        os.makedirs(os.path.dirname(self.count_file), exist_ok=True)
        with open(self.count_file, "w") as handle:
            json.dump({day: n + 1}, handle)

    def request(self, rid, fields):
        data = {"title": clean(fields.get("title"), 200), "details": clean(fields.get("text"), 4000),
                "category": self.categories.get("c:" + str(fields.get("cat") or ""), ""), "link": clean(fields.get("link"), 500)}
        if not data["title"]:
            raise Failed("The idea has no title")
        have = versions(fields)
        if have:
            last = max(v["v"] for v in have)
            try:
                data["last_version"] = str((self.remote.idea_html(rid, last) or {}).get("html") or "")[:MAX_HTML]
            except Exception:  # noqa: BLE001 – without it, a fresh page
                data["last_version"] = ""
            data["change"] = clean(fields.get("note"), 2000)
        return {k: v for k, v in data.items() if v}

    def answer(self, rid, fields):
        data = self.request(rid, fields)
        if self.used_today()[1] >= self.daily:
            raise Failed("Daily limit reached, try tomorrow")
        self.count()
        system = PROMPT + "\n\nThe kit CSS:\n<<<\n" + kit() + "\n>>>"
        request = {"provider": "claude", "model": self.model(), "messages": [
            {"role": "system", "content": system},
            {"role": "user", "content": json.dumps(data, ensure_ascii=False)},
        ]}
        try:
            out = self.ai("complete", request, timeout=foodai.ANSWER_TIMEOUT)
        except foodai.subprocess.TimeoutExpired:
            raise Failed("Claude took too long")
        except (OSError, foodai.subprocess.SubprocessError) as error:
            raise Failed(f"Claude could not run: {error}"[:300])
        if out.get("error") or "text" not in out:
            raise Failed(str(out.get("error") or "No answer from Claude")[:300])
        return page(out["text"])

    def handle(self, rid, fields):
        try:
            if not self.claim(rid):
                self.skip[rid] = self.now() + foodai.STALE
                return False
        except Exception as error:  # noqa: BLE001 – pcore away: later
            self.skip[rid] = self.now() + foodai.BACKOFF
            self.log("ideaai: claim", rid, repr(error))
            return False
        try:
            html = self.answer(rid, fields)
            try:
                v = int((self.remote.idea_store(rid, html, self.host) or {}).get("v") or 0)
            except Exception as error:  # noqa: BLE001
                raise Failed(f"Could not store the mockup: {error}"[:300])
            if v < 1:
                raise Failed("Could not store the mockup")
            entry = {"v": v, "at": int(self.now() * 1000), "note": clean(fields.get("note"), 300), "by": self.host}
            done = {"state": "done", "error": "", "note": "", "mockups": versions(fields) + [entry]}
        except Failed as error:
            done = {"state": "failed", "error": str(error)}
        try:
            self.write(rid, done)
            # the same idea may ask again (a new version): left alone only until the round has it back
            self.skip[rid] = self.now() + AFTER
        except Exception as error:  # noqa: BLE001
            self.skip[rid] = self.now() + foodai.BACKOFF
            self.log("ideaai: write", rid, repr(error))
            return False
        self.log("ideaai:", rid, done["state"], done.get("error", ""))
        return True
