#!/usr/bin/env python3
"""The vault on this device (docs/core.md "Vault"): secrets end to end
encrypted, pcore sees ciphertext only.

    vault.py status
    vault.py create                 the first device: makes the vault, prints the recovery key once
    vault.py join                   another device asks to be let in (prints the six words the other device shows)
    vault.py approve <device> | deny <device>
    vault.py recover                the recovery key on stdin: this device lets itself in
    vault.py rekey                  a new vault key (the daemon does it when a device was removed)
    vault.py list | get <id> | set <id> <field> (value on stdin) | delete <id>

- This device's X25519 key pair: its private half in the keyring
  (`secret-tool`, service pshell-sync, key device-x25519), else 0600 in
  ~/.local/state/pshell/sync/device.key.
- The vault key (32 bytes) comes sealed to this device (`SealedBox`); the
  recovery blob is it sealed to the recovery key pair, whose private half is
  the recovery key (base32, in groups of four).
- A field is `{v: 1, e: epoch, n, c}`: XChaCha20-Poly1305 with
  `"<id>|<field>|<epoch>"` as associated data, so a ciphertext cannot be
  moved to another secret or field.
"""
import base64
import json
import os
import subprocess
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

from nacl import bindings  # noqa: E402
from nacl.public import PrivateKey, PublicKey, SealedBox  # noqa: E402
from nacl.utils import random  # noqa: E402

import hlc  # noqa: E402


def b64(data):
    return base64.b64encode(data).decode()


def unb64(text):
    return base64.b64decode(text)


def recovery_text(key):
    raw = base64.b32encode(bytes(key)).decode().rstrip("=")
    return "-".join(raw[i:i + 4] for i in range(0, len(raw), 4))


def recovery_key(text):
    raw = "".join(ch for ch in text.upper() if ch.isalnum())
    raw += "=" * (-len(raw) % 8)
    data = base64.b32decode(raw)
    if len(data) != 32:
        raise ValueError("That is not a recovery key")
    return PrivateKey(data)


def words(public):
    """Six words for a device key (sha256 of the raw key, a word per byte of
    words.txt), shown on both devices so a yes is given to the right one."""
    import hashlib
    with open(os.path.join(HERE, "words.txt")) as handle:
        table = handle.read().split()
    raw = unb64(public) if isinstance(public, str) else bytes(public)
    return [table[b] for b in hashlib.sha256(raw).digest()[:6]]


def seal(public, key):
    """`key` sealed to `public` (a PublicKey or its base64)."""
    if isinstance(public, str):
        public = PublicKey(unb64(public))
    return b64(SealedBox(public).encrypt(key))


def encrypt(key, epoch, rid, field, value):
    nonce = random(24)
    data = json.dumps(value).encode()
    cipher = bindings.crypto_aead_xchacha20poly1305_ietf_encrypt(data, f"{rid}|{field}|{epoch}".encode(), nonce, key)
    return {"v": 1, "e": epoch, "n": b64(nonce), "c": b64(cipher)}


def decrypt(key, rid, field, envelope):
    data = bindings.crypto_aead_xchacha20poly1305_ietf_decrypt(
        unb64(envelope["c"]), f"{rid}|{field}|{envelope['e']}".encode(), unb64(envelope["n"]), key)
    return json.loads(data)


class KeyStore:
    """This device's private key: the keyring, or a file when there is none."""

    def __init__(self, path, keyring=True):
        self.path = path
        self.keyring = keyring

    def load(self):
        if self.keyring:
            found = subprocess.run(["secret-tool", "lookup", "service", "pshell-sync", "key", "device-x25519"],
                                   capture_output=True, text=True, timeout=10)
            if found.returncode == 0 and found.stdout.strip():
                return PrivateKey(unb64(found.stdout.strip()))
        try:
            with open(self.path) as handle:
                return PrivateKey(unb64(handle.read().strip()))
        except FileNotFoundError:
            return None

    def make(self):
        key = PrivateKey.generate()
        text = b64(bytes(key))
        if self.keyring:
            stored = subprocess.run(["secret-tool", "store", "--label", "Pshell vault device key", "service", "pshell-sync",
                                     "key", "device-x25519"], input=text, capture_output=True, text=True, timeout=10)
            if stored.returncode == 0:
                return key
        os.makedirs(os.path.dirname(self.path), exist_ok=True)
        fd = os.open(self.path, os.O_WRONLY | os.O_CREAT | os.O_TRUNC, 0o600)
        with os.fdopen(fd, "w") as handle:
            handle.write(text)
        return key

    def key(self):
        return self.load() or self.make()


class Vault:
    def __init__(self, remote, keys, node="vault"):
        self.remote = remote
        self.device = keys.key()
        self.public = b64(bytes(self.device.public_key))
        self.clock = hlc.Clock(node)
        self._key = None

    def state(self):
        return self.remote.call("GET", "/api/vault")

    def create(self):
        key = random(32)
        recovery = PrivateKey.generate()
        self.remote.call("POST", "/api/vault/create", {
            "pubkey": self.public, "wrapped": seal(self.public, key),
            "recovery": seal(recovery.public_key, key), "recovery_pub": b64(bytes(recovery.public_key))})
        self._key = None
        return recovery_text(recovery)

    def join(self):
        return self.remote.call("POST", "/api/vault/register", {"pubkey": self.public})

    def key(self):
        """(vault key, epoch); RuntimeError when this device is not let in."""
        state = self.state()
        me = state.get("me") or {}
        if me.get("state") != "active" or not me.get("wrapped"):
            raise RuntimeError("This device is not in the vault")
        if self._key is None or self._key[1] != state["epoch"]:
            self._key = (SealedBox(self.device).decrypt(unb64(me["wrapped"])), state["epoch"])
        return self._key

    def approve(self, device):
        key, epoch = self.key()
        pending = {d["device"]: d for d in self.state()["devices"] if d["state"] == "pending"}
        if device not in pending:
            raise RuntimeError("No such device waits")
        return self.remote.call("POST", "/api/vault/approve", {"device": device, "wrapped": seal(pending[device]["pubkey"], key), "epoch": epoch})

    def deny(self, device):
        return self.remote.call("POST", "/api/vault/deny", {"device": device})

    def recover(self, text):
        blob = self.remote.call("GET", "/api/vault/recovery")
        key = SealedBox(recovery_key(text)).decrypt(unb64(blob["recovery"]))
        state = self.state()
        if not state.get("me"):
            self.join()
        return self.remote.call("POST", "/api/vault/recover", {"wrapped": seal(self.public, key), "epoch": blob["epoch"]})

    # ── secrets ──
    def records(self):
        found, since = {}, 0
        while True:
            page = self.remote.call("GET", f"/api/sync/vault?since={since}")
            for item in page["records"]:
                found[item["id"]] = item
                for stamp in item["clocks"].values():
                    self.clock.observe(stamp)
            since = page["cursor"]
            if not page["more"]:
                return {rid: item for rid, item in found.items() if not item["fields"].get("_deleted")}

    def list(self):
        return sorted(self.records())

    def get(self, rid):
        key, _ = self.key()
        item = self.records().get(rid)
        if item is None:
            return None
        return {field: decrypt(key, rid, field, value) for field, value in item["fields"].items() if field != "_deleted"}

    def set(self, rid, values):
        key, epoch = self.key()
        self.records()       # the clock goes on from what is there
        stamp = self.clock.now()
        fields = {field: encrypt(key, epoch, rid, field, value) for field, value in values.items()}
        fields["_deleted"] = False
        return self.remote.call("POST", "/api/vault/items", {"records": [{"id": rid, "fields": fields, "clocks": {f: stamp for f in fields}}]})

    def delete(self, rid):
        self.key()
        self.records()
        return self.remote.call("POST", "/api/vault/items", {"records": [{"id": rid, "fields": {"_deleted": True},
                                                                           "clocks": {"_deleted": self.clock.now()}}]})

    def rekey(self):
        """A new vault key for the devices still in it, every secret again."""
        old, epoch = self.key()
        state = self.state()
        new = random(32)
        stamp = None
        records = []
        for rid, item in self.records().items():
            stamp = stamp or self.clock.now()
            fields = {field: encrypt(new, epoch + 1, rid, field, decrypt(old, rid, field, value))
                      for field, value in item["fields"].items() if field != "_deleted"}
            records.append({"id": rid, "fields": fields, "clocks": {f: stamp for f in fields}})
        keys = {d["device"]: seal(d["pubkey"], new) for d in state["devices"] if d["state"] == "active"}
        result = self.remote.call("POST", "/api/vault/rekey", {"epoch": epoch + 1, "keys": keys, "records": records,
                                                               "recovery": seal(state["recovery_pub"], new)})
        self._key = None
        return result


def from_config():
    import daemon
    remote, device = daemon.remote_from_config()
    if remote is None:
        raise SystemExit("The NAS is not set up (no token in nas.json)")
    keys = KeyStore(os.path.join(daemon.STATE, "sync", "device.key"))
    return Vault(remote, keys, node=(device or "vault").replace("_", "-")[:40])


def main():
    if len(sys.argv) < 2:
        print(__doc__)
        return 2
    command, args = sys.argv[1], sys.argv[2:]
    vault = from_config()
    if command == "status":
        print(json.dumps(vault.state(), indent=2))
    elif command == "create":
        print("Recovery key – write it down, it is shown only now:\n\n  " + vault.create() + "\n")
    elif command == "join":
        vault.join()
        print("Waiting for a yes. The other device shows: " + " ".join(words(vault.public)))
    elif command == "approve":
        pending = {d["device"]: d for d in vault.state()["devices"] if d["state"] == "pending"}
        if args[0] in pending:
            print("Words: " + " ".join(words(pending[args[0]]["pubkey"])))
        vault.approve(args[0])
    elif command == "deny":
        vault.deny(args[0])
    elif command == "recover":
        print(json.dumps(vault.recover(sys.stdin.read().strip())["me"]))
    elif command == "rekey":
        print(json.dumps({"epoch": vault.rekey()["epoch"]}))
    elif command == "list":
        print("\n".join(vault.list()))
    elif command == "get":
        print(json.dumps(vault.get(args[0])))
    elif command == "set":
        vault.set(args[0], {args[1]: sys.stdin.read().rstrip("\n")})
    elif command == "delete":
        vault.delete(args[0])
    else:
        print(__doc__)
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main())
