#!/usr/bin/env python3
"""The collections `mail` (adapters.MailShared) and `customers`
(adapters.Customers) against pcore in-process: two PCs with their own
mail-shared.json / customers.json and a phone that speaks pcore's API like the
Messages app. Run with the venv's python:

    ~/.local/share/pshell/sync-venv/bin/python scripts/sync/test_mail.py

- a snooze, a draft and a notify level of the PC go out with the phone's ids
  (`z:`/`d:`/`n:` + sha1 of the chat, the key, the account)
- the phone's come in: a draft written there becomes the panel's HTML, a
  snooze and a level land in the file; other keys of the file stay
- a draft's attached files stay on their PC
- a snooze woken on a PC is gone everywhere
- customers: made on the phone, renamed on a PC, people lower case, the
  panel's order kept
- a round without changes leaves the files alone
"""
import asyncio
import hashlib
import json
import os
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
sys.path.insert(0, os.path.join(HERE, "..", "..", "pcore", "server", "tests"))

import adapters  # noqa: E402
import engine as engine_mod  # noqa: E402
import hlc  # noqa: E402
from daemon import Remote  # noqa: E402

from common import Client, Core, run  # noqa: E402

CHAT = "outlook|AAQkADAwATM0MDAAMS1iNjk3LTk2ZGQtMDACLTAwCgAQAJ+/x="


def sha(prefix, key):
    return f"{prefix}:" + hashlib.sha1(key.encode()).hexdigest()[:20]


class Pc:
    def __init__(self, name, base, token, root):
        self.state = os.path.join(root, "state")
        os.makedirs(self.state, exist_ok=True)
        self.remote = Remote([base], token, timeout=10)
        self.store = engine_mod.Store(os.path.join(root, "sync.db"))
        self.engines = [engine_mod.Engine(self.store, adapter, self.remote, hlc.Clock(name))
                        for adapter in (adapters.MailShared(self.state), adapters.Customers(self.state))]

    async def round(self):
        for engine in self.engines:
            await asyncio.to_thread(engine.round)

    def file(self, name):
        with open(os.path.join(self.state, name), encoding="utf-8") as handle:
            return json.load(handle)

    def put(self, name, data):
        with open(os.path.join(self.state, name), "w", encoding="utf-8") as handle:
            json.dump(data, handle, indent="\t")


class Phone:
    def __init__(self, base, token):
        self.remote = Remote([base], token, timeout=10)
        self.clock = hlc.Clock("phone")

    def put(self, col, rid, fields):
        stamp = self.clock.now()
        return self.remote.call("POST", f"/api/sync/{col}", {"records": [{"id": rid, "fields": fields, "clocks": {k: stamp for k in fields}}]})

    def all(self, col):
        found, since = {}, 0
        while True:
            page = self.remote.call("GET", f"/api/sync/{col}?since={since}")
            for item in page["records"]:
                found[item["id"]] = item["fields"]
                for stamp in item["clocks"].values():
                    self.clock.observe(stamp)
            since = page["cursor"]
            if not page["more"]:
                return {rid: f for rid, f in found.items() if not f.get("_deleted")}


async def device(admin, name, kind="pc"):
    status, made = await admin.post("/api/devices", {"name": name, "kind": kind, "scopes": {"nas": ["files"]}})
    assert status == 200, made
    return made["token"]


def units():
    # the Messages app's ids (SyncTest.kt has the same)
    assert adapters.short_id("z", CHAT) == sha("z", CHAT)
    assert adapters.short_id("z", "demo|relaunch") == "z:13d3757425efef139f8b", adapters.short_id("z", "demo|relaunch")
    assert adapters.html_text("<p>Hallo Lisa,</p><p><br></p><p>passt &amp; gut</p>") == "Hallo Lisa,\n\npasst & gut"
    assert adapters.text_html("a < b\n\nc") == "<p>a &lt; b</p><p><br></p><p>c</p>"
    assert adapters.Customers.rid("1733-42") == "c:1733-42"


async def flow():
    units()
    core = await Core().start()
    core.add_user("lu", "lu password 1", "admin")
    admin = Client(core.base)
    tmp = tempfile.mkdtemp(prefix="pshell-mail-test-")
    try:
        await admin.login("lu", "lu password 1")
        pc = Pc("pc", core.base, await device(admin, "pc"), os.path.join(tmp, "pc"))
        lap = Pc("laptop", core.base, await device(admin, "laptop"), os.path.join(tmp, "laptop"))
        phone = Phone(core.base, await device(admin, "phone", "phone"))

        # ── the PC's snooze, draft and level go out ──
        pc.put("mail-shared.json", {
            "drafts": {CHAT: {"html": "<p>Hallo Lisa,</p><p>Donnerstag passt.</p>", "files": ["/home/lu/offer.pdf"]}},
            "snoozed": {CHAT: 1765000000000}, "notify": {"outlook": "all"}, "other": 1})
        pc.put("customers.json", [{"id": "c1", "name": "Maschinenringe", "account": "outlook", "people": ["Lisa@MR.example", "marcus@mr.example"]}])
        await pc.round()
        mail = await asyncio.to_thread(phone.all, "mail")
        assert mail[sha("z", CHAT)] == {"kind": "snooze", "chat": CHAT, "until": 1765000000000}, mail
        draft = mail[sha("d", CHAT)]
        assert draft["text"] == "Hallo Lisa,\nDonnerstag passt." and draft["key"] == CHAT and "files" not in draft, draft
        assert mail[sha("n", "outlook")] == {"kind": "notify", "account": "outlook", "level": "all"}, mail
        customers = await asyncio.to_thread(phone.all, "customers")
        assert customers["c:c1"]["people"] == ["lisa@mr.example", "marcus@mr.example"], customers

        # ── the phone's come in ──
        await asyncio.to_thread(phone.put, "mail", sha("d", "new"), {"kind": "draft", "key": "new", "account": "gmail-1", "to": ["anna@example.org"],
                                                                     "subject": "Flat", "text": "Hi Anna,\nthe contract < is attached", "html": "", "at": 5})
        await asyncio.to_thread(phone.put, "mail", sha("z", "gmail-1|x"), {"kind": "snooze", "chat": "gmail-1|x", "until": 1765100000000})
        await asyncio.to_thread(phone.put, "mail", sha("n", "outlook"), {"level": "never"})
        await asyncio.to_thread(phone.put, "customers", "c:p1", {"id": "p1", "name": "Bezahlbare Blumen", "account": "outlook", "people": ["shop@bb.example"], "declined": []})
        await pc.round()
        await lap.round()
        for dev in (pc, lap):
            shared = dev.file("mail-shared.json")
            assert shared["drafts"]["new"]["html"] == "<p>Hi Anna,</p><p>the contract &lt; is attached</p>", shared
            assert shared["drafts"]["new"]["to"] == ["anna@example.org"] and shared["drafts"]["new"]["subject"] == "Flat"
            assert shared["snoozed"] == {CHAT: 1765000000000, "gmail-1|x": 1765100000000}, shared
            assert shared["notify"] == {"outlook": "never"}, shared
            assert sorted(c["name"] for c in dev.file("customers.json")) == ["Bezahlbare Blumen", "Maschinenringe"]
        # the panel's order stays, a new one comes last
        assert [c["name"] for c in pc.file("customers.json")] == ["Maschinenringe", "Bezahlbare Blumen"]
        assert pc.file("mail-shared.json")["other"] == 1
        # the files stay where they were attached
        assert pc.file("mail-shared.json")["drafts"][CHAT]["files"] == ["/home/lu/offer.pdf"]
        assert lap.file("mail-shared.json")["drafts"][CHAT]["files"] == []
        assert pc.file("mail-shared.json")["drafts"][CHAT]["html"] == "<p>Hallo Lisa,</p><p>Donnerstag passt.</p>"

        # ── woken on the laptop: gone everywhere; renamed on the PC ──
        shared = lap.file("mail-shared.json")
        del shared["snoozed"][CHAT]
        lap.put("mail-shared.json", shared)
        listed = pc.file("customers.json")
        listed[0]["name"] = "Maschinenring"
        pc.put("customers.json", listed)
        await lap.round()
        await pc.round()
        await lap.round()
        assert CHAT not in pc.file("mail-shared.json")["snoozed"]
        assert sha("z", CHAT) not in await asyncio.to_thread(phone.all, "mail")
        assert "Maschinenring" in [c["name"] for c in lap.file("customers.json")]

        # ── a quiet round leaves the files alone ──
        await lap.round()
        paths = [os.path.join(lap.state, name) for name in ("mail-shared.json", "customers.json")]
        before = [os.stat(path).st_mtime_ns for path in paths]
        await lap.round()
        await lap.round()
        assert [os.stat(path).st_mtime_ns for path in paths] == before
    finally:
        await admin.close()
        await core.stop()


if __name__ == "__main__":
    run(flow)
