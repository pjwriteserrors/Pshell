"""The vault (docs/core.md "Vault"): secrets end to end encrypted. Core keeps
them and hands them on but can read none of them.

- Each member has one vault key (32 random bytes, made on a device). Every
  device of theirs that may open the vault holds it wrapped for itself: the
  device keeps an X25519 key pair (Android Keystore, the PC's keyring) and
  core keeps the vault key sealed to its public key (`wrapped`). Core never
  sees the vault key, the device keys' private halves or the recovery key.
- A new device registers its public key and waits (`pending`); a device that
  holds the key seals it for the newcomer after the user said yes there
  (`approve`). The recovery blob is the vault key sealed to a recovery key
  pair: its public half (`recovery_pub`) stays here, so any device can seal a
  new vault key for it; its private half is printed when the vault is made,
  and with it a device lets itself in (`recover`) when no other one is left.
- The secrets are records of the sync collection `vault` (sync.py): every
  field an envelope `{"v": 1, "e": epoch, "n": nonce, "c": ciphertext}`
  (XChaCha20-Poly1305, base64), written here so a plain value is refused.
- A device removed in core drops out and the vault is marked `rekey`: the
  next device that opens it makes a new key (epoch + 1), encrypts every
  secret again and seals the key for each device left (`rekey`). Until then
  the removed device could still decrypt what it had already fetched –
  nothing new.

Core's own secrets that it must use itself (the 17TRACK key, plug passwords,
the Home Assistant token) are not in here; they cannot be end to end.
State: core.db `vault_devices`, meta `vault:<member>`; event `vault {what,
epoch, device}` to the owner.
"""
import base64
import re
import time

from .auth import Refused
from .services import body
from .sync import collection, ident, member, by_of

KEY = re.compile(r"^[A-Za-z0-9+/]{43}=$")          # 32 bytes, base64
SEALED = 512                                       # a sealed key or recovery blob, base64 characters
ENVELOPE = ("v", "e", "n", "c")

SCHEMA = """
CREATE TABLE IF NOT EXISTS vault_devices (owner TEXT, device TEXT, name TEXT, pubkey TEXT, wrapped TEXT DEFAULT '',
    epoch INTEGER DEFAULT 0, state TEXT, created REAL, approved_by TEXT DEFAULT '', PRIMARY KEY (owner, device));
CREATE INDEX IF NOT EXISTS vault_devices_device ON vault_devices(device);
"""


def b64(value, what, limit=SEALED):
    text = str(value or "")
    if not text or len(text) > limit:
        raise ValueError(f"{what} is missing or too long")
    try:
        base64.b64decode(text, validate=True)
    except (ValueError, TypeError):
        raise ValueError(f"{what} must be base64")
    return text


def pubkey(value):
    text = str(value or "")
    if not KEY.match(text):
        raise ValueError("pubkey is 32 bytes in base64")
    return text


def envelope(value, epoch):
    if not isinstance(value, dict) or set(value) != set(ENVELOPE) or value["v"] != 1:
        raise ValueError("A vault field is an envelope {v: 1, e, n, c}")
    if value["e"] != epoch:
        raise Refused(409, "The vault has another key now", "epoch", epoch=epoch)
    b64(value["n"], "n", 64)
    b64(value["c"], "c", 64 * 1024)


class Vault:
    def __init__(self, db, hub, sync):
        self.db = db
        self.hub = hub
        self.sync = sync
        db.conn().executescript(SCHEMA)

    def meta(self, owner):
        return self.db.meta(f"vault:{owner}")

    def set_meta(self, owner, value):
        self.db.set_meta(f"vault:{owner}", value)

    def row(self, owner, device):
        return self.db.one("SELECT * FROM vault_devices WHERE owner=? AND device=?", owner, device)

    def need_active(self, owner, device):
        meta = self.meta(owner)
        row = self.row(owner, device)
        if not meta or not row or row["state"] != "active":
            raise Refused(403, "This device does not hold the vault key", "not_in_vault")
        return meta, row

    def emit(self, owner, what, **data):
        self.hub.emit("vault", to={owner}, what=what, **data)

    def state(self, owner, device=""):
        meta = self.meta(owner)
        rows = self.db.all("SELECT * FROM vault_devices WHERE owner=? ORDER BY created", owner)
        me = next((row for row in rows if row["device"] == device), None)
        return {"exists": bool(meta), "epoch": (meta or {}).get("epoch", 0), "rekey": bool((meta or {}).get("rekey")),
                "recovery": bool((meta or {}).get("recovery")), "recovery_pub": (meta or {}).get("recovery_pub", ""), "created": (meta or {}).get("created"),
                "me": {"state": me["state"], "epoch": me["epoch"], "wrapped": me["wrapped"] if me["state"] == "active" else ""} if me else None,
                "devices": [{"device": row["device"], "name": row["name"], "state": row["state"], "epoch": row["epoch"],
                             "pubkey": row["pubkey"], "created": row["created"], "approved_by": row["approved_by"]} for row in rows]}

    def register(self, owner, device, name, key):
        """A device offers its public key; it waits for another one's yes."""
        key = pubkey(key)
        row = self.row(owner, device)
        if row and row["state"] == "active" and row["pubkey"] == key:
            return self.state(owner, device)
        self.db.run("INSERT OR REPLACE INTO vault_devices(owner, device, name, pubkey, wrapped, epoch, state, created)"
                    " VALUES (?, ?, ?, ?, '', 0, 'pending', ?)", owner, device, name, key, time.time())
        self.emit(owner, "request", device=device, name=name)
        return self.state(owner, device)

    def create(self, owner, device, name, key, wrapped, recovery, recovery_pub):
        """The first device makes the vault (epoch 1)."""
        if self.meta(owner):
            raise Refused(409, "There is a vault already", "exists")
        key, wrapped, recovery, recovery_pub = pubkey(key), b64(wrapped, "wrapped"), b64(recovery, "recovery"), pubkey(recovery_pub)
        self.set_meta(owner, {"epoch": 1, "recovery": recovery, "recovery_pub": recovery_pub, "rekey": False, "created": time.time()})
        self.db.run("INSERT OR REPLACE INTO vault_devices(owner, device, name, pubkey, wrapped, epoch, state, created, approved_by)"
                    " VALUES (?, ?, ?, ?, ?, 1, 'active', ?, 'created')", owner, device, name, key, wrapped, time.time())
        self.emit(owner, "created", epoch=1, device=device)
        return self.state(owner, device)

    def approve(self, owner, by, device, wrapped, epoch):
        meta, _ = self.need_active(owner, by)
        if int(epoch) != meta["epoch"]:
            raise Refused(409, "The vault has another key now", "epoch", epoch=meta["epoch"])
        row = self.row(owner, ident(device))
        if not row or row["state"] != "pending":
            raise Refused(404, "No device waits for the vault", "missing")
        self.db.run("UPDATE vault_devices SET wrapped=?, epoch=?, state='active', approved_by=? WHERE owner=? AND device=?",
                    b64(wrapped, "wrapped"), meta["epoch"], by, owner, device)
        self.emit(owner, "approved", epoch=meta["epoch"], device=device)
        return self.state(owner, by)

    def deny(self, owner, by, device):
        self.need_active(owner, by)
        if not self.db.run("DELETE FROM vault_devices WHERE owner=? AND device=? AND state='pending'", owner, device).rowcount:
            raise Refused(404, "No device waits for the vault", "missing")
        self.emit(owner, "denied", device=device)
        return self.state(owner, by)

    def recover(self, owner, device, wrapped, epoch):
        """A registered device that opened the recovery blob seals the key
        for itself. Core cannot check it; a wrong one only locks itself out."""
        meta = self.meta(owner)
        row = self.row(owner, device)
        if not meta or not row:
            raise Refused(404, "Register this device first", "missing")
        if int(epoch) != meta["epoch"]:
            raise Refused(409, "The vault has another key now", "epoch", epoch=meta["epoch"])
        self.db.run("UPDATE vault_devices SET wrapped=?, epoch=?, state='active', approved_by='recovery' WHERE owner=? AND device=?",
                    b64(wrapped, "wrapped"), meta["epoch"], owner, device)
        self.emit(owner, "approved", epoch=meta["epoch"], device=device, recovery=True)
        return self.state(owner, device)

    def recovery(self, owner):
        meta = self.meta(owner)
        if not meta:
            raise Refused(404, "There is no vault", "missing")
        return {"recovery": meta["recovery"], "epoch": meta["epoch"]}

    def rekey(self, owner, by, epoch, keys, recovery, records):
        """A new vault key: sealed for every active device, every secret
        encrypted again – all at once, or nothing."""
        meta, _ = self.need_active(owner, by)
        epoch = int(epoch)
        if epoch != meta["epoch"] + 1:
            raise Refused(409, "The next epoch is " + str(meta["epoch"] + 1), "epoch", epoch=meta["epoch"])
        active = {row["device"] for row in self.db.all("SELECT device FROM vault_devices WHERE owner=? AND state='active'", owner)}
        if not isinstance(keys, dict) or set(keys) != active:
            raise ValueError("keys must name every device in the vault, no other")
        current = self.sync.live_ids(owner, "vault", "user")
        sent = {str(item.get("id")) for item in records if isinstance(item, dict)}
        if not current <= sent:
            raise ValueError("records must hold every secret, encrypted again")
        for item in records:
            for name, value in (item.get("fields") or {}).items():
                if name != "_deleted":
                    envelope(value, epoch)
        self.sync.push(owner, "vault", "user", records, (), by)
        for device, wrapped in keys.items():
            self.db.run("UPDATE vault_devices SET wrapped=?, epoch=? WHERE owner=? AND device=?",
                        b64(wrapped, "wrapped"), epoch, owner, device)
        self.set_meta(owner, {**meta, "epoch": epoch, "recovery": b64(recovery, "recovery"), "rekey": False})
        self.emit(owner, "rekeyed", epoch=epoch, device=by)
        return self.state(owner, by)

    def write(self, owner, by, records):
        meta, _ = self.need_active(owner, by)
        if meta.get("rekey"):
            raise Refused(409, "The vault waits for a new key", "rekey", epoch=meta["epoch"])
        for item in records:
            if not isinstance(item, dict):
                raise ValueError("A record is an object")
            for name, value in (item.get("fields") or {}).items():
                if name != "_deleted":
                    envelope(value, meta["epoch"])
        return self.sync.push(owner, "vault", "user", records, (), by)

    def device_removed(self, device):
        for row in self.db.all("SELECT owner, state FROM vault_devices WHERE device=?", device):
            self.db.run("DELETE FROM vault_devices WHERE owner=? AND device=?", row["owner"], device)
            meta = self.meta(row["owner"])
            if meta and row["state"] == "active":
                self.set_meta(row["owner"], {**meta, "rekey": True})
                self.emit(row["owner"], "rekey", epoch=meta["epoch"], device=device)


# ── HTTP ───────────────────────────────────────────────────────────────────
def device_of(request):
    who = request["who"]
    if who.kind != "device":
        raise Refused(403, "The vault opens on devices only", "forbidden")
    return who


async def get_vault(request):
    owner = member(request)
    who = request["who"]
    return request.app["vault"].state(owner, who.id if who.kind == "device" else "")


async def post_register(request):
    owner, who = member(request), device_of(request)
    return request.app["vault"].register(owner, who.id, who.name, (await body(request)).get("pubkey"))


async def post_create(request):
    owner, who = member(request), device_of(request)
    data = await body(request)
    return request.app["vault"].create(owner, who.id, who.name, data.get("pubkey"), data.get("wrapped"), data.get("recovery"),
                                       data.get("recovery_pub"))


async def post_approve(request):
    owner, who = member(request), device_of(request)
    data = await body(request)
    return request.app["vault"].approve(owner, who.id, data.get("device"), data.get("wrapped"), data.get("epoch", 0))


async def post_deny(request):
    owner, who = member(request), device_of(request)
    return request.app["vault"].deny(owner, who.id, str((await body(request)).get("device") or ""))


async def get_recovery(request):
    owner = member(request)
    device_of(request)
    return request.app["vault"].recovery(owner)


async def post_recover(request):
    owner, who = member(request), device_of(request)
    data = await body(request)
    return request.app["vault"].recover(owner, who.id, data.get("wrapped"), data.get("epoch", 0))


async def post_rekey(request):
    owner, who = member(request), device_of(request)
    data = await body(request)
    records = data.get("records") or []
    if not isinstance(records, list):
        raise ValueError("records is a list")
    return request.app["vault"].rekey(owner, who.id, data.get("epoch", 0), data.get("keys"), data.get("recovery"), records)


async def post_items(request):
    owner, who = member(request), device_of(request)
    records = (await body(request)).get("records") or []
    if not isinstance(records, list):
        raise ValueError("records is a list")
    return request.app["vault"].write(owner, who.id, records)


def on_event(app):
    def listener(kind, data):
        if kind == "device" and data.get("action") == "revoked":
            device = (data.get("device") or {}).get("id")
            if device:
                app["vault"].device_removed(device)
    return listener


def routes(app):
    collection("vault")
    app.router.add_get("/api/vault", get_vault)
    app.router.add_post("/api/vault/register", post_register)
    app.router.add_post("/api/vault/create", post_create)
    app.router.add_post("/api/vault/approve", post_approve)
    app.router.add_post("/api/vault/deny", post_deny)
    app.router.add_get("/api/vault/recovery", get_recovery)
    app.router.add_post("/api/vault/recover", post_recover)
    app.router.add_post("/api/vault/rekey", post_rekey)
    app.router.add_post("/api/vault/items", post_items)
