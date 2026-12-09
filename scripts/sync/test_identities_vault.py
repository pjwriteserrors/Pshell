#!/usr/bin/env python3
"""identities_vault.Bridge with a vault that is a dict (the crypto is
test_vault.py's): two PCs, temp dirs only.

    python3 scripts/sync/test_identities_vault.py

- the migration moves the saved identities into the vault once, a draft and
  the inboxes and tokens stay on the PC
- what one PC saves comes to the other through identities-in.json and is not
  sent back once Identities.qml took it in
- a change waits until the hand-over before was taken in
- removed (or no longer saved) on one PC: removed on the other
- a quiet round writes nothing
"""
import json
import os
import shutil
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import identities_vault as bridge_mod  # noqa: E402


class Vault:
    def __init__(self):
        self.records = {}
        self.writes = 0

    def get(self, rid):
        return dict(self.records.get(rid, {})) or None

    def set(self, rid, fields):
        self.writes += 1
        self.records.setdefault(rid, {}).update(json.loads(json.dumps(fields)))


def person(ident, first, saved=True, mail="a@mail.tm"):
    return {"id": ident, "title": "Forum", "saved": saved, "created": 1000 + len(ident), "first": first, "last": "Meier",
            "password": "pw", "birthday": "1982-03-14", "city": "Leipzig",
            "mail": {"address": mail, "password": "secret", "token": "tok", "gone": False, "messages": [{"id": "m1", "subject": "Code"}]},
            "phone": {"number": "+447700900123", "provider": "sms-online", "url": "https://sms", "country": "gb", "gone": False,
                      "messages": [{"id": "s1", "text": "482913"}]}}


class Pc:
    """identities.json as Identities.qml keeps it, and its taking in of identities-in.json."""

    def __init__(self, root, vault):
        self.state = os.path.join(root, "state")
        os.makedirs(self.state)
        self.bridge = bridge_mod.Bridge(vault, self.state)

    def data(self):
        try:
            with open(os.path.join(self.state, "identities.json")) as handle:
                return json.load(handle)
        except FileNotFoundError:
            return {"identities": []}

    def write(self, data):
        with open(os.path.join(self.state, "identities.json"), "w") as handle:
            json.dump(data, handle)

    def take_in(self):
        """What Identities.takeIn does."""
        try:
            with open(os.path.join(self.state, "identities-in.json")) as handle:
                inbound = json.load(handle)
        except FileNotFoundError:
            return
        data = self.data()
        if inbound["seq"] <= data.get("vaultSeq", 0):
            return
        mine = {entry["id"]: entry for entry in data["identities"]}
        for change in inbound["changes"]:
            if change.get("removed"):
                mine.pop(change["id"], None)
                continue
            before = mine.get(change["id"], {})
            after = dict(before, **change)
            if change.get("mail"):
                kept = before.get("mail") if (before.get("mail") or {}).get("address") == change["mail"]["address"] else {}
                after["mail"] = {"token": "", "messages": [], **(kept or {}), **change["mail"]}
            if change.get("phone"):
                kept = before.get("phone") if (before.get("phone") or {}).get("number") == change["phone"]["number"] else {}
                after["phone"] = {"messages": [], **(kept or {}), **change["phone"]}
            mine[change["id"]] = after
        data["identities"] = sorted(mine.values(), key=lambda entry: -entry.get("created", 0))
        data["vaultSeq"] = inbound["seq"]
        self.write(data)

    def ids(self):
        return sorted(entry["id"] for entry in self.data()["identities"])


class Bridge(unittest.TestCase):
    def setUp(self):
        self.root = tempfile.mkdtemp(prefix="pshell-identities-test-")
        self.addCleanup(shutil.rmtree, self.root)
        self.vault = Vault()
        self.pc = Pc(os.path.join(self.root, "pc"), self.vault)
        self.lap = Pc(os.path.join(self.root, "lap"), self.vault)

    def fields(self):
        return self.vault.records.get("identities", {})

    def test_migration_moves_the_saved_ones_once(self):
        self.pc.write({"windowed": False, "identities": [person("jm", "Jonas"), person("draft", "Anna", saved=False)]})
        result = self.pc.bridge.round()
        self.assertTrue(result["migrated"])
        self.assertEqual(sorted(self.fields()), ["i_jm"])
        stored = self.fields()["i_jm"]
        self.assertEqual(stored["mail"], {"address": "a@mail.tm", "password": "secret", "gone": False})
        self.assertNotIn("messages", stored["phone"])
        self.assertEqual(stored["first"], "Jonas")
        # identities.json is left as it was: the PC works on
        self.assertEqual(self.pc.data()["identities"][0]["mail"]["token"], "tok")
        writes = self.vault.writes
        self.assertFalse(self.pc.bridge.round()["migrated"])
        self.assertEqual(self.vault.writes, writes)

    def test_saved_elsewhere_comes_and_is_not_sent_back(self):
        self.pc.write({"identities": [person("jm", "Jonas")]})
        self.pc.bridge.round()
        self.lap.write({"identities": []})
        self.assertEqual(self.lap.bridge.round()["incoming"], 1)
        self.lap.take_in()
        self.assertEqual(self.lap.ids(), ["jm"])
        self.assertEqual(self.lap.data()["identities"][0]["mail"]["messages"], [])
        writes = self.vault.writes
        result = self.lap.bridge.round()
        self.assertEqual((result["pushed"], result["incoming"]), (0, 0))
        self.assertEqual(self.vault.writes, writes)

        # renamed on the laptop: the PC takes it, its inbox stays
        data = self.lap.data()
        data["identities"][0]["title"] = "Shop trial"
        self.lap.write(data)
        self.assertEqual(self.lap.bridge.round()["pushed"], 1)
        self.assertEqual(self.pc.bridge.round()["incoming"], 1)
        self.pc.take_in()
        mine = self.pc.data()["identities"][0]
        self.assertEqual(mine["title"], "Shop trial")
        self.assertEqual(mine["mail"]["messages"], [{"id": "m1", "subject": "Code"}])
        self.assertEqual(mine["mail"]["token"], "tok")

    def test_waits_for_the_hand_over(self):
        self.pc.write({"identities": [person("jm", "Jonas")]})
        self.pc.bridge.round()
        self.lap.write({"identities": []})
        self.lap.bridge.round()
        # not taken in yet: the file is not compared
        self.assertTrue(self.lap.bridge.round().get("waiting"))
        self.lap.take_in()
        self.assertFalse(self.lap.bridge.round().get("waiting"))

    def test_removed_or_unsaved_goes_everywhere(self):
        self.pc.write({"identities": [person("jm", "Jonas"), person("al", "Anna", mail="b@mail.tm")]})
        self.pc.bridge.round()
        self.lap.write({"identities": []})
        self.lap.bridge.round()
        self.lap.take_in()
        self.assertEqual(self.lap.ids(), ["al", "jm"])
        data = self.pc.data()
        data["identities"] = [entry for entry in data["identities"] if entry["id"] != "al"]
        data["identities"][0]["saved"] = False
        self.pc.write(data)
        self.assertEqual(self.pc.bridge.round()["pushed"], 2)
        self.assertEqual(self.fields()["i_al"], {"id": "al", "removed": True})
        self.lap.bridge.round()
        self.lap.take_in()
        self.assertEqual(self.lap.ids(), [])


if __name__ == "__main__":
    unittest.main()
