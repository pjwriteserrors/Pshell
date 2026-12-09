"""The saved identities in the vault (docs/messages-app.md "Identities").

Identities.qml keeps its made-up people in identities.json, with what their
mailboxes and numbers received. The saved ones – who they are, the mailbox's
address and password, the number and where its SMS are read – go into the
vault record `identities`, one field per identity (`i_<id>`), end to end
encrypted, so the Messages app reads them with the base app's
`secret("identities")` and every PC has them.

- The first round on a PC moves every saved identity into the vault (the
  migration, once per PC; an identity the vault already holds is left as the
  vault has it). identities.json stays the PC's working copy: the shell keeps
  working as before.
- Afterwards a round compares identities.json with what it last saw: what
  changed here goes into the vault, what changed in the vault goes to
  Identities.qml through identities-in.json ({seq, changes}), which it takes
  in and acknowledges in identities.json (`vaultSeq`). The mails and SMS stay
  on the PC; a mailbox's sign-in token is not shared either.
- Removed (or no longer saved) here: the field becomes `{id, removed: true}`
  and the identity leaves the other PCs.

Run by the sync daemon (collection name `identities`, plugin `identities`)
once a minute and when identities.json changed. Tests: test_identities_vault.py.
"""
import hashlib
import json
import os
import re

RECORD = "identities"
FIELDS = ("title", "saved", "created", "first", "last", "gender", "username", "password", "birthday", "street", "postcode",
          "city", "state", "country", "picture")


def field(ident):
    return "i_" + re.sub(r"[^A-Za-z0-9_.-]", "_", str(ident))[:60]


def core(identity):
    """What of an identity goes into the vault, every key always there."""
    out = {"id": str(identity.get("id") or "")}
    for key in FIELDS:
        value = identity.get(key)
        if key == "saved":
            out[key] = value is True
        elif key == "created":
            out[key] = int(value) if isinstance(value, (int, float)) and not isinstance(value, bool) else 0
        else:
            out[key] = "" if value is None else str(value)
    mail = identity.get("mail") if isinstance(identity.get("mail"), dict) else None
    out["mail"] = None if mail is None else {"address": str(mail.get("address") or ""), "password": str(mail.get("password") or ""),
                                             "gone": mail.get("gone") is True}
    phone = identity.get("phone") if isinstance(identity.get("phone"), dict) else None
    out["phone"] = None if phone is None else {key: str(phone.get(key) or "") for key in ("number", "provider", "url", "country")}
    if out["phone"] is not None:
        out["phone"]["gone"] = phone.get("gone") is True
    return out


def digest(value):
    return hashlib.sha1(json.dumps(value, sort_keys=True, ensure_ascii=False).encode()).hexdigest()


def load(path, default):
    try:
        with open(path, encoding="utf-8") as handle:
            return json.load(handle)
    except FileNotFoundError:
        return default
    except (OSError, ValueError):
        return None


def save(path, data, mode=0o600):
    os.makedirs(os.path.dirname(path), exist_ok=True)
    tmp = path + ".tmp"
    fd = os.open(tmp, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, mode)
    with os.fdopen(fd, "w", encoding="utf-8") as handle:
        json.dump(data, handle, indent="\t", ensure_ascii=False)
        handle.write("\n")
    os.replace(tmp, path)


class Bridge:
    """identities.json ↔ the vault. `vault` has get(rid) and set(rid, fields)
    (vault.Vault), `state`: the shell's state dir."""

    def __init__(self, vault, state):
        self.vault = vault
        self.file = os.path.join(state, "identities.json")
        self.inbound = os.path.join(state, "identities-in.json")
        self.meta = os.path.join(state, "sync", "identities-vault.json")

    def round(self):
        """→ {"pushed": n, "incoming": n, "migrated": bool}; nothing when identities.json is half written."""
        data = load(self.file, {})
        meta = load(self.meta, {}) or {}
        if data is None or not isinstance(data, dict):
            return {"pushed": 0, "incoming": 0, "migrated": False}
        # what Identities.qml took in already; before that the file is not compared
        if int(data.get("vaultSeq") or 0) < int(meta.get("seq") or 0):
            return {"pushed": 0, "incoming": 0, "migrated": False, "waiting": True}
        mine = {str(entry["id"]): core(entry) for entry in data.get("identities") or []
                if isinstance(entry, dict) and entry.get("id") and entry.get("saved") is True}
        remote = {}
        for value in (self.vault.get(RECORD) or {}).values():
            if isinstance(value, dict) and value.get("id"):
                remote[str(value["id"])] = value
        seen = dict(meta.get("seen") or {})
        push, incoming = {}, []
        migrated = not meta.get("migrated")
        if migrated:
            # once: what this PC holds goes in, unless the vault has it already
            for ident, value in mine.items():
                if ident not in remote:
                    push[ident] = value
                elif not remote[ident].get("removed") and digest(remote[ident]) != digest(value):
                    incoming.append(remote[ident])
            for ident, value in remote.items():
                if ident not in mine and not value.get("removed"):
                    incoming.append(value)
        else:
            for ident, value in mine.items():
                if digest(value) != seen.get(ident):
                    push[ident] = value
            for ident in seen:
                if ident not in mine and not (remote.get(ident) or {}).get("removed"):
                    push[ident] = {"id": ident, "removed": True}
            for ident, value in remote.items():
                if ident in push:
                    continue
                if value.get("removed"):
                    if ident in mine:
                        incoming.append({"id": ident, "removed": True})
                elif digest(value) != seen.get(ident) and digest(value) != digest(mine.get(ident)):
                    incoming.append(value)
        if push:
            self.vault.set(RECORD, {field(ident): value for ident, value in push.items()})
        final = {ident: digest(value) for ident, value in mine.items()}
        for ident, value in push.items():
            if value.get("removed"):
                final.pop(ident, None)
        seq = int(meta.get("seq") or 0)
        if incoming:
            for value in incoming:
                if value.get("removed"):
                    final.pop(value["id"], None)
                else:
                    final[value["id"]] = digest(value)
            seq += 1
            save(self.inbound, {"seq": seq, "changes": incoming})
        save(self.meta, {"migrated": True, "seq": seq, "seen": final})
        return {"pushed": len(push), "incoming": len(incoming), "migrated": migrated}


def from_daemon(remote, device, state):
    """The bridge for the sync daemon, or None while this PC is not in the vault."""
    import vault
    keys = vault.KeyStore(os.path.join(state, "sync", "device.key"))
    if keys.load() is None:
        return None
    box = vault.Vault(remote, keys, node=(device or "vault").replace("_", "-")[:40])
    me = (box.state().get("me") or {})
    if me.get("state") != "active":
        return None
    return Bridge(box, state)
