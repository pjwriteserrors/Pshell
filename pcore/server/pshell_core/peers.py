"""Peers (docs/core.md "Peers"): the devices of one member trust each other
through core instead of a QR code each.

Every PC, laptop and phone keeps the self-signed certificate of its own
link (the phone daemon's TLS, the app's Keystore key) and tells core the
certificate (PEM, for the others' TLS to trust), its SHA-256 fingerprint
(the others check it matches), where it can be reached and on which port. A device
asks core for its member's others and pins those fingerprints, so a phone
signed in to core reaches every PC of its member without pairing, and a
device removed in core is out on all of them at once (it drops out of the
list; the event `peers` says so). Strangers' devices still pair by QR code.

Only devices with a token write (`PUT /api/peers/self`), each its own entry;
members and devices read their member's list. State: core.db `peers`.
"""
import ipaddress
import json
import re
import time

from .auth import Refused
from .services import body
from .sync import member

FINGERPRINT = re.compile(r"^[0-9a-f]{64}$")
MAX_ADDRESSES = 16

SCHEMA = """
CREATE TABLE IF NOT EXISTS peers (owner TEXT, device TEXT, name TEXT, kind TEXT, cert TEXT, addresses TEXT,
    port INTEGER, updated REAL, pem TEXT DEFAULT '', PRIMARY KEY (owner, device));
CREATE INDEX IF NOT EXISTS peers_device ON peers(device);
"""


def addresses_of(value):
    if not isinstance(value, list) or len(value) > MAX_ADDRESSES:
        raise ValueError(f"addresses is a list of at most {MAX_ADDRESSES}")
    found = []
    for item in value:
        try:
            address = ipaddress.ip_address(str(item))
        except ValueError:
            raise ValueError(f"Not an address: {str(item)[:60]!r}")
        if address.is_multicast or address.is_unspecified or address.is_loopback:
            raise ValueError(f"Not an address to be reached at: {address}")
        found.append(str(address))
    return found


class Peers:
    def __init__(self, db, hub, auth):
        self.db = db
        self.hub = hub
        self.auth = auth
        db.conn().executescript(SCHEMA)
        if "pem" not in [row[1] for row in db.conn().execute("PRAGMA table_info(peers)")]:
            db.conn().execute("ALTER TABLE peers ADD COLUMN pem TEXT DEFAULT ''")

    def put(self, owner, device, data):
        cert = str(data.get("cert") or "").lower().replace(":", "")
        if not FINGERPRINT.match(cert):
            raise ValueError("cert is the certificate's SHA-256 in hex")
        port = int(data.get("port") or 0)
        if not 0 < port < 65536:
            raise ValueError("port is 1–65535")
        addresses = addresses_of(data.get("addresses") or [])
        pem = str(data.get("pem") or "").strip()
        if pem and (len(pem) > 8192 or not pem.startswith("-----BEGIN CERTIFICATE-----")):
            raise ValueError("pem is one certificate in PEM")
        row = self.auth.device(device) or {}
        old = self.db.one("SELECT cert, addresses, port FROM peers WHERE owner=? AND device=?", owner, device)
        self.db.run("INSERT OR REPLACE INTO peers(owner, device, name, kind, cert, addresses, port, updated, pem) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    owner, device, row.get("name") or "", row.get("kind") or "other", cert, json.dumps(addresses), port, time.time(), pem)
        if not old or old["cert"] != cert or json.loads(old["addresses"]) != addresses or old["port"] != port:
            self.hub.emit("peers", to={owner}, device=device)
        return self.one(owner, device)

    def list(self, owner):
        rows = self.db.all("SELECT * FROM peers WHERE owner=? ORDER BY name", owner)
        return [self.json(row) for row in rows]

    def one(self, owner, device):
        row = self.db.one("SELECT * FROM peers WHERE owner=? AND device=?", owner, device)
        return self.json(row) if row else None

    def json(self, row):
        device = self.auth.device(row["device"]) or {}
        return {"device": row["device"], "name": device.get("name") or row["name"], "kind": row["kind"], "cert": row["cert"], "pem": row.get("pem") or "",
                "addresses": json.loads(row["addresses"]), "port": row["port"], "updated": row["updated"],
                "last_seen": device.get("last_seen") or None}

    def remove(self, owner, device):
        if self.db.run("DELETE FROM peers WHERE owner=? AND device=?", owner, device).rowcount:
            self.hub.emit("peers", to={owner}, device=device, removed=True)

    def device_removed(self, device):
        for row in self.db.all("SELECT owner FROM peers WHERE device=?", device):
            self.remove(row["owner"], device)


# ── HTTP ───────────────────────────────────────────────────────────────────
async def get_peers(request):
    return {"peers": request.app["peers"].list(member(request))}


async def put_self(request):
    owner = member(request)
    who = request["who"]
    if who.kind != "device":
        raise Refused(403, "Only a device has a link of its own", "forbidden")
    return request.app["peers"].put(owner, who.id, await body(request))


async def delete_self(request):
    owner = member(request)
    who = request["who"]
    if who.kind != "device":
        raise Refused(403, "Only a device has a link of its own", "forbidden")
    request.app["peers"].remove(owner, who.id)
    return {"ok": True}


def on_event(app):
    def listener(kind, data):
        if kind == "device" and data.get("action") == "revoked":
            device = (data.get("device") or {}).get("id")
            if device:
                app["peers"].device_removed(device)
                app["sync"].forget_device(device)
    return listener


def routes(app):
    app.router.add_get("/api/peers", get_peers)
    app.router.add_put("/api/peers/self", put_self)
    app.router.add_delete("/api/peers/self", delete_self)
