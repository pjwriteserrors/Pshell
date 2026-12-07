#!/usr/bin/env python3
"""Bitwarden for the Pshell (core/services/Bitwarden.qml, docs/bitwarden.md).

A daemon on $PSHELL_RUNTIME_DIR/vault.sock (0600), JSON lines. It speaks to
the vault only through rbw, and only to read: `rbw()` below takes a fixed
list of subcommands, nothing that adds, edits, removes or generates entries
can go through it. Shortcuts for sites ("defaults") and the settings live in
the shell's state (bitwarden.json), never in the vault.

The master password: rbw's pinentry is pinentry.py, which asks this daemon.
Typed once in the shell, it is kept in a kernel key in this daemon's own
session keyring (the shell starts it under `keyctl session -`): only this
process and its children possess it, nothing else of the user can read it,
it is never written to disk and goes with the daemon. Unlocking again needs
a finger on the reader (fprintd-verify, run here, not in the shell) before
the key is handed to rbw. Without a reader, or with the finger switched
off, the password is asked every time and not kept.

in (rid, op, …):  hello {role: "shell"}           events go to that client
                  status                            → state
                  unlock | lock | forget | cancel   forget: lock and drop the kept password
                  usePassword                       the finger is not at hand: ask the password
                  password {password}              the answer to an askPassword
                  setup {server, email}            rbw config (no vault access)
                  login | sync
                  items                             → [{id, name, user, folder, uris, totp, …}]
                  match {url}                      → {items, default, host}
                  secret {id, field}               → value (password, username, totp, notes, field:<name>)
                  entry {id}                       → the entry without its secrets
                  copy {id, field}                 wl-copy --sensitive, cleared again
                  type {id, field, delay}          wtype
                  settings {…}                     → settings
                  setDefault {host, id} | dropDefault {host}
                  fill {url, id}                   → {username, password} when the entry belongs to url
                  pin {desc, prompt, error}        pinentry.py: → {pin} | {cancel} | {fallback}
out (event):      state {state, server, email, kept, finger, error, busy, settings}
                  items {items}
                  verify {status}                  scanning | retry | match | nomatch | error | off
                  askPassword {why, error}         why: unlock | login
                  done {}                          the prompt is over
"""

import json
import os
import re
import shutil
import socket
import subprocess
import sys
import threading
import time
from pathlib import Path
from urllib.parse import urlsplit

HERE = Path(__file__).resolve().parent
RUNTIME = Path(os.environ.get("PSHELL_RUNTIME_DIR") or f"{os.environ.get('XDG_RUNTIME_DIR') or '/tmp'}/pshell")
SOCKET = RUNTIME / "vault.sock"
STATE = Path(os.environ.get("XDG_STATE_HOME") or Path.home() / ".local" / "state") / "pshell"
SETTINGS_FILE = STATE / "bitwarden.json"
PINENTRY = HERE / "pinentry.py"
IDLE = 600  # seconds without the shell before the daemon (and the kept password) goes
POLL = 8

DEFAULT_SETTINGS = {
    "finger": True,          # unlock with a finger once the password is known
    "lockMinutes": 15,       # rbw's lock_timeout
    "lockWithScreen": True,  # the shell locks the vault with the screen and on suspend
    "clearSeconds": 30,      # a copied secret leaves the clipboard again
    "autofill": True,        # the defaults are filled in when a page loads
    "defaults": {},          # host → entry id
}

# ── rbw, read only ──────────────────────────────────────────────────────────
READ = {"unlock", "unlocked", "lock", "sync", "login", "list", "get", "code", "stop-agent"}
CONFIG_KEYS = {"base_url", "email", "pinentry", "lock_timeout"}


class Refused(Exception):
    pass


def rbw(*args, stdin=None, timeout=60):
    """rbw with a subcommand that only reads. Anything else is refused here,
    before rbw is started."""
    if not args:
        raise Refused("rbw without a command")
    command = args[0]
    if command == "config":
        if args[1:2] == ("show",) and len(args) == 2:
            pass
        elif args[1:2] == ("set",) and len(args) == 4 and args[2] in CONFIG_KEYS:
            pass
        else:
            raise Refused(f"rbw config {' '.join(args[1:3])}")
    elif command not in READ:
        raise Refused(f"rbw {command}")
    if any(flag in ("-c", "--clipboard") for flag in args):
        raise Refused("rbw's own clipboard")
    return subprocess.run(["rbw", *args], input=stdin, capture_output=True, text=True, timeout=timeout)


# ── the kept password ───────────────────────────────────────────────────────
class Keeper:
    """The master password in a kernel key of this process's session keyring
    (possessor only), or in memory when keyctl is not there."""

    def __init__(self):
        self.key = None
        self.memory = None
        self.keyctl = shutil.which("keyctl")

    @property
    def kept(self):
        return self.key is not None or self.memory is not None

    def keep(self, password):
        self.drop()
        if self.keyctl:
            made = subprocess.run([self.keyctl, "padd", "user", "pshell-vault", "@s"], input=password.encode(), capture_output=True)
            key = made.stdout.decode().strip()
            if made.returncode == 0 and key.isdigit():
                subprocess.run([self.keyctl, "setperm", key, "0x3f000000"], capture_output=True)
                self.key = key
                return
        self.memory = password

    def read(self):
        if self.key is not None:
            got = subprocess.run([self.keyctl, "pipe", self.key], capture_output=True)
            if got.returncode == 0:
                return got.stdout.decode()
            self.key = None
            return None
        return self.memory

    def drop(self):
        if self.key is not None:
            subprocess.run([self.keyctl, "revoke", self.key], capture_output=True)
            subprocess.run([self.keyctl, "unlink", self.key, "@s"], capture_output=True)
        self.key = None
        self.memory = None


# ── matching addresses as Bitwarden does ───────────────────────────────────
# a few public suffixes of two labels; the rest takes the last two labels
TWO_LABEL = {
    "co.uk", "org.uk", "ac.uk", "gov.uk", "me.uk", "ltd.uk", "plc.uk", "co.at", "or.at", "ac.at", "gv.at",
    "com.au", "net.au", "org.au", "edu.au", "co.nz", "org.nz", "co.jp", "ne.jp", "or.jp", "co.za",
    "com.br", "com.cn", "com.tr", "com.mx", "com.ar", "co.in", "co.kr", "com.sg", "com.hk", "com.tw",
    "github.io", "gitlab.io", "netlify.app", "vercel.app", "herokuapp.com", "pages.dev", "web.app",
    "firebaseapp.com", "azurewebsites.net", "cloudfront.net", "blogspot.com", "myshopify.com",
}
MATCH_NAMES = {0: "domain", 1: "host", 2: "startswith", 3: "exact", 4: "regex", 5: "never"}


def match_kind(value):
    if value is None:
        return "domain"
    if isinstance(value, int):
        return MATCH_NAMES.get(value, "domain")
    text = str(value).lower().replace("_", "").replace(" ", "")
    for name in ("domain", "host", "startswith", "exact", "regex", "never"):
        if text.startswith(name[:5]):
            return name
    return "domain"


def parse(url):
    text = str(url or "").strip()
    if text and "://" not in text:
        text = "https://" + text
    try:
        parts = urlsplit(text)
        host = (parts.hostname or "").lower()
        port = parts.port
    except ValueError:
        return None
    if not host:
        return None
    return {"scheme": parts.scheme.lower(), "host": host, "port": port, "url": text}


def base_domain(host):
    if re.fullmatch(r"[\d.]+|\[?[0-9a-f:]+\]?", host) or "." not in host:
        return host
    if host.endswith(".localhost"):
        return "localhost"
    labels = host.split(".")
    if len(labels) >= 3 and ".".join(labels[-2:]) in TWO_LABEL:
        return ".".join(labels[-3:])
    return ".".join(labels[-2:])


def uri_matches(uri, kind, page):
    """Does a stored URI belong to the page (both as from parse())?"""
    if kind == "never":
        return False
    if kind == "regex":
        try:
            return re.search(uri, page["url"]) is not None
        except re.error:
            return False
    if kind == "exact":
        return uri.rstrip("/") == page["url"].rstrip("/")
    if kind == "startswith":
        return page["url"].startswith(uri)
    stored = parse(uri)
    if not stored:
        return False
    if kind == "host":
        return stored["host"] == page["host"] and stored["port"] == page["port"]
    return base_domain(stored["host"]) == base_domain(page["host"])


def entry_matches(item, page):
    for each in item.get("uris") or []:
        if uri_matches(each.get("uri", ""), each.get("match", "domain"), page):
            # http only where the entry itself says http
            stored = parse(each.get("uri", ""))
            if page["scheme"] == "http" and stored and stored["scheme"] != "http" and each.get("match") != "regex":
                continue
            return True
    return False


def default_key(page):
    """Defaults belong to a host (and its port, if any)."""
    return f"{page['host']}:{page['port']}" if page["port"] else page["host"]


def prompt_cancelled(prompt):
    return bool(prompt and prompt.get("cancelled"))


# ── the daemon ──────────────────────────────────────────────────────────────
class Daemon:
    def __init__(self):
        self.lock = threading.RLock()
        self.clients = {}           # socket → {"role", "wlock"}
        self.left_at = time.time()
        self.stop = False
        self.keeper = Keeper()
        self.settings = self.load_settings()
        self.config = {}
        self.state = "absent"       # absent | setup | loggedout | locked | unlocked
        self.error = ""
        self.busy = ""              # "" | unlock | login | sync
        self.items = []
        self.items_at = 0
        self.reading = 0            # our own reads in flight
        self.wanted = 0.0           # when the user last asked to unlock or log in
        self.prompt = None          # {"why", "event", "answer"} while the shell asks
        self.verifier = None
        self.skip_finger = False
        self.finger_ready = None    # cached: fingers enrolled
        self.clip_value = None
        self.clip_timer = None

    # ── settings ────────────────────────────────────────────────────────
    def load_settings(self):
        settings = json.loads(json.dumps(DEFAULT_SETTINGS))
        try:
            kept = json.loads(SETTINGS_FILE.read_text())
            if isinstance(kept, dict):
                for key in DEFAULT_SETTINGS:
                    if key in kept and type(kept[key]) is type(DEFAULT_SETTINGS[key]):
                        settings[key] = kept[key]
        except (OSError, ValueError):
            pass
        return settings

    def save_settings(self):
        STATE.mkdir(parents=True, exist_ok=True)
        temp = SETTINGS_FILE.with_suffix(".tmp")
        temp.write_text(json.dumps(self.settings, indent="\t"))
        os.replace(temp, SETTINGS_FILE)

    # ── talking ─────────────────────────────────────────────────────────
    def send(self, client, message):
        entry = self.clients.get(client)
        if entry is None:
            return
        data = (json.dumps(message) + "\n").encode()
        try:
            with entry["wlock"]:
                client.sendall(data)
        except OSError:
            pass

    def emit(self, event, **data):
        message = {"event": event, **data}
        for client, entry in list(self.clients.items()):
            if entry["role"] == "shell":
                self.send(client, message)

    def shells(self):
        return sum(1 for entry in self.clients.values() if entry["role"] == "shell")

    def snapshot(self):
        settings = dict(self.settings)
        return {
            "state": self.state,
            "server": self.config.get("base_url") or "",
            "email": self.config.get("email") or "",
            "ours": self.config.get("pinentry") == str(PINENTRY),
            "kept": self.keeper.kept,
            "finger": self.finger_available(),
            "error": self.error,
            "busy": self.busy,
            "settings": settings,
        }

    def tell_state(self):
        self.emit("state", **self.snapshot())

    # ── rbw's state ─────────────────────────────────────────────────────
    def read_config(self):
        if not shutil.which("rbw"):
            self.config = {}
            return False
        try:
            shown = rbw("config", "show", timeout=10)
            self.config = json.loads(shown.stdout) if shown.returncode == 0 else {}
        except (OSError, ValueError, subprocess.SubprocessError):
            self.config = {}
        return True

    def refresh(self, tell=True):
        before = (self.state, self.error, self.busy, self.keeper.kept)
        if not self.read_config():
            state = "absent"
        elif not self.config.get("email"):
            state = "setup"
        else:
            try:
                unlocked = rbw("unlocked", timeout=10)
                if unlocked.returncode == 0:
                    state = "unlocked"
                elif self.logged_in():
                    state = "locked"
                else:
                    state = "loggedout"
            except (OSError, subprocess.SubprocessError):
                state = "locked"
        changed = state != self.state
        self.state = state
        if state != "unlocked" and self.items:
            self.items = []
            self.emit("items", items=[])
        if changed and state == "unlocked":
            threading.Thread(target=self.load_items, daemon=True).start()
        if tell and (changed or before != (self.state, self.error, self.busy, self.keeper.kept)):
            self.tell_state()

    def logged_in(self):
        """rbw keeps the encrypted database in its cache dir once logged in
        (rbw, or rbw-<RBW_PROFILE>): <server, url-encoded>:<email>.json."""
        profile = os.environ.get("RBW_PROFILE") or ""
        cache = Path(os.environ.get("XDG_CACHE_HOME") or Path.home() / ".cache") / (f"rbw-{profile}" if profile else "rbw")
        email = self.config.get("email") or ""
        try:
            return any(path.name.endswith(f":{email}.json") for path in cache.iterdir())
        except OSError:
            return False

    def poll(self):
        while not self.stop:
            time.sleep(POLL)
            if self.busy or self.prompt:
                continue
            with self.lock:
                self.refresh()

    # ── the entries, without their secrets ─────────────────────────────
    def read(self, *args, timeout=30):
        """A read of the vault that must never start a password prompt."""
        if rbw("unlocked", timeout=10).returncode != 0:
            return None
        self.reading += 1
        try:
            return rbw(*args, timeout=timeout)
        finally:
            self.reading -= 1

    def load_items(self):
        listed = self.read("list", "--raw")
        if not listed or listed.returncode != 0:
            return
        try:
            raw = json.loads(listed.stdout)
        except ValueError:
            return
        items = []
        for entry in raw:
            if not isinstance(entry, dict) or entry.get("type") not in ("Login", None):
                continue
            items.append({
                "id": entry.get("id"),
                "name": entry.get("name") or "",
                "user": entry.get("user") or "",
                "folder": entry.get("folder") or "",
                "uris": [{"uri": uri, "match": "domain"} for uri in entry.get("uris") or []],
                "totp": False,
                "notes": False,
                "fields": [],
            })
        items.sort(key=lambda item: item["name"].lower())
        self.items = items
        self.items_at = time.time()
        self.emit("items", items=items)
        # the match types and what else an entry holds (not the values)
        detailed = []
        for item in items:
            got = self.read("get", "--raw", item["id"])
            if not got or got.returncode != 0:
                detailed.append(item)
                continue
            try:
                full = json.loads(got.stdout)
            except ValueError:
                detailed.append(item)
                continue
            data = full.get("data") or {}
            detailed.append(dict(item, **{
                "uris": [{"uri": each.get("uri") or "", "match": match_kind(each.get("match_type"))} for each in data.get("uris") or []],
                "totp": bool(data.get("totp")),
                "notes": bool(full.get("notes")),
                "fields": [str(field.get("name") or "") for field in full.get("fields") or [] if field.get("name")],
            }))
        if self.state == "unlocked":
            self.items = detailed
            self.emit("items", items=detailed)

    def full(self, item_id):
        got = self.read("get", "--raw", str(item_id))
        if not got or got.returncode != 0:
            return None
        try:
            return json.loads(got.stdout)
        except ValueError:
            return None

    def secret(self, item_id, field):
        if field == "totp":
            got = self.read("code", str(item_id))
            return got.stdout.strip() if got and got.returncode == 0 else None
        entry = self.full(item_id)
        if not entry:
            return None
        data = entry.get("data") or {}
        if field == "password":
            return data.get("password")
        if field == "username":
            return data.get("username")
        if field == "notes":
            return entry.get("notes")
        if field.startswith("field:"):
            name = field[6:]
            for each in entry.get("fields") or []:
                if each.get("name") == name:
                    return each.get("value")
        return None

    def matches(self, url):
        page = parse(url)
        if not page:
            return {"items": [], "default": "", "host": ""}
        key = default_key(page)
        found = [item for item in self.items if entry_matches(item, page)]
        default = self.settings["defaults"].get(key, "")
        if default and not any(item["id"] == default for item in found):
            default = ""
        found.sort(key=lambda item: (item["id"] != default, item["name"].lower()))
        return {"items": [{"id": i["id"], "name": i["name"], "user": i["user"], "totp": i["totp"]} for i in found], "default": default, "host": key}

    # ── unlocking ───────────────────────────────────────────────────────
    def finger_available(self):
        if not self.settings["finger"] or not shutil.which("fprintd-verify"):
            return False
        if self.finger_ready is None:
            try:
                listed = subprocess.run(["fprintd-list", os.environ.get("USER") or os.getlogin()], capture_output=True, text=True, timeout=10)
                self.finger_ready = listed.returncode == 0 and " - #" in listed.stdout
            except (OSError, subprocess.SubprocessError):
                self.finger_ready = False
        return self.finger_ready

    def verify(self):
        """fprintd-verify, up to three tries. True on a match."""
        for attempt in range(3):
            if self.skip_finger:
                return False
            self.emit("verify", status="scanning" if attempt == 0 else "retry")
            try:
                proc = subprocess.Popen(["fprintd-verify", "-f", "any"], stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
            except OSError:
                self.emit("verify", status="error")
                return False
            self.verifier = proc
            result = ""
            for line in proc.stdout:
                found = re.search(r"Verify result: (\S+)", line)
                if found:
                    result = found.group(1)
                    if "(done)" in line or result in ("verify-match", "verify-no-match"):
                        break
            try:
                proc.terminate()
                proc.wait(timeout=5)
            except (OSError, subprocess.SubprocessError):
                pass
            self.verifier = None
            if self.prompt and self.prompt.get("cancelled"):
                return False
            if self.skip_finger:
                return False
            if result == "verify-match":
                self.emit("verify", status="match")
                return True
            if result != "verify-no-match":
                self.emit("verify", status="error")
                return False
            self.emit("verify", status="nomatch")
            for _ in range(6):
                if self.skip_finger or prompt_cancelled(self.prompt):
                    return False
                time.sleep(0.1)
        return False

    def unlock(self):
        with self.lock:
            if self.busy:
                return
            self.wanted = time.time()
            self.busy = "unlock"
            self.error = ""
        self.tell_state()
        try:
            done = rbw("unlock", timeout=600)
            if done.returncode != 0:
                self.error = self.says(done, "Unlocking failed")
                # what was kept did not open it (a cancelled prompt keeps it)
                if self.error == "Wrong password":
                    self.keeper.drop()
        except subprocess.TimeoutExpired:
            self.error = "Unlocking took too long"
        finally:
            with self.lock:
                self.busy = ""
                self.refresh(tell=False)
            self.tell_state()
            self.emit("done")

    @staticmethod
    def says(done, fallback):
        """rbw's complaint, short; nothing for a cancelled prompt."""
        text = (done.stderr or done.stdout or "").strip()
        low = text.lower()
        if "cancel" in low:
            return ""
        if "incorrect" in low or "invalid" in low and "password" in low:
            return "Wrong password"
        if "connect" in low or "dns" in low or "network" in low or "timed out" in low:
            return "Server not reachable"
        line = text.splitlines()[-1] if text else fallback
        return re.sub(r"^rbw \w+: ", "", line)[:160]

    def login(self):
        with self.lock:
            if self.busy:
                return
            self.wanted = time.time()
            self.busy = "login"
            self.error = ""
        self.tell_state()
        try:
            done = rbw("login", timeout=600)
            if done.returncode != 0:
                self.error = self.says(done, "Login failed")
                if self.error == "Wrong password":
                    self.keeper.drop()
        except subprocess.TimeoutExpired:
            self.error = "Login took too long"
        finally:
            with self.lock:
                self.busy = ""
                self.refresh(tell=False)
            self.tell_state()
            self.emit("done")

    def pin(self, desc, error):
        """What pinentry.py hands rbw: the kept password after a finger, or
        what the user types in the shell. {"pin"} | {"cancel"} | {"fallback"}."""
        why = "login" if desc.lower().startswith("log in") or "login" in desc.lower() else "unlock"
        if error:
            # rbw asks again: the password it got was wrong
            self.keeper.drop()
            self.tell_state()
        if self.reading > 0 and time.time() - self.wanted > 60:
            # one of our own reads ran into a lock that came in between
            return {"cancel": True}
        if self.shells() == 0:
            return {"fallback": True}
        if time.time() - self.wanted > 60:
            # rbw was started elsewhere (a terminal): the shell asks all the same
            self.wanted = time.time()
        prompt = {"why": why, "event": threading.Event(), "answer": None, "cancelled": False}
        self.prompt = prompt
        self.skip_finger = False
        try:
            if why == "unlock" and not error and self.keeper.kept and self.finger_available():
                if self.verify():
                    password = self.keeper.read()
                    if password is not None:
                        return {"pin": password}
                if prompt["cancelled"]:
                    return {"cancel": True}
            self.emit("askPassword", why=why, error="Wrong password" if error else "")
            if not prompt["event"].wait(600) or prompt["cancelled"] or prompt["answer"] is None:
                return {"cancel": True}
            password = prompt["answer"]
            if self.settings["finger"] and self.finger_available():
                self.keeper.keep(password)
            return {"pin": password}
        finally:
            self.prompt = None
            self.tell_state()

    def answer(self, password):
        prompt = self.prompt
        if prompt and prompt["answer"] is None:
            prompt["answer"] = str(password)
            prompt["event"].set()

    def cancel(self):
        prompt = self.prompt
        if prompt:
            prompt["cancelled"] = True
            prompt["event"].set()
        verifier = self.verifier
        if verifier:
            try:
                verifier.terminate()
            except OSError:
                pass

    def lock_vault(self, forget=False):
        if forget:
            self.keeper.drop()
        self.cancel()
        try:
            rbw("lock", timeout=10)
        except (OSError, subprocess.SubprocessError):
            pass
        with self.lock:
            self.refresh(tell=False)
        self.tell_state()

    # ── setup ───────────────────────────────────────────────────────────
    def setup(self, server, email):
        server = str(server or "").strip().rstrip("/")
        email = str(email or "").strip()
        if server and not parse(server):
            raise ValueError("That is not an address")
        if not re.fullmatch(r"[^@\s]+@[^@\s]+", email):
            raise ValueError("That is not an e-mail address")
        for key, value in (("base_url", server), ("email", email), ("pinentry", str(PINENTRY)), ("lock_timeout", str(self.settings["lockMinutes"] * 60))):
            if not value:
                continue
            done = rbw("config", "set", key, value, timeout=10)
            if done.returncode != 0:
                raise ValueError((done.stderr or "rbw config failed").strip())
        # a changed lock timeout or server reaches a running agent only anew
        rbw("stop-agent", timeout=10)
        with self.lock:
            self.refresh(tell=False)
        self.tell_state()

    def sync(self):
        with self.lock:
            if self.busy or self.state != "unlocked":
                return
            self.busy = "sync"
        self.tell_state()
        try:
            done = self.read("sync", timeout=120)
            self.error = "" if done and done.returncode == 0 else (self.says(done, "Sync failed") if done else "")
        finally:
            self.busy = ""
            self.tell_state()
        threading.Thread(target=self.load_items, daemon=True).start()

    def apply_settings(self, changes):
        for key, value in (changes or {}).items():
            if key in ("defaults",) or key not in DEFAULT_SETTINGS:
                continue
            if type(value) is not type(DEFAULT_SETTINGS[key]):
                if isinstance(DEFAULT_SETTINGS[key], int) and isinstance(value, float):
                    value = int(value)
                else:
                    continue
            self.settings[key] = value
        self.settings["lockMinutes"] = max(1, min(24 * 60, self.settings["lockMinutes"]))
        self.settings["clearSeconds"] = max(0, min(600, self.settings["clearSeconds"]))
        self.save_settings()
        if "finger" in (changes or {}) and not self.settings["finger"]:
            self.keeper.drop()
        if "lockMinutes" in (changes or {}) and self.config.get("email"):
            rbw("config", "set", "lock_timeout", str(self.settings["lockMinutes"] * 60), timeout=10)
            # rbw-agent reads the timeout when it starts; unlocked, it keeps the old one until then
            if self.state != "unlocked":
                rbw("stop-agent", timeout=10)
        self.tell_state()

    # ── the clipboard and typing ───────────────────────────────────────
    def copy(self, value):
        subprocess.run(["wl-copy", "--sensitive"], input=value.encode(), timeout=10)
        self.clip_value = value
        if self.clip_timer:
            self.clip_timer.cancel()
        seconds = self.settings["clearSeconds"]
        if seconds > 0:
            self.clip_timer = threading.Timer(seconds, self.clear_clipboard)
            self.clip_timer.daemon = True
            self.clip_timer.start()

    def clear_clipboard(self):
        value, self.clip_value = self.clip_value, None
        if value is None:
            return
        try:
            now = subprocess.run(["wl-paste", "--no-newline"], capture_output=True, timeout=5).stdout.decode(errors="replace")
        except (OSError, subprocess.SubprocessError):
            return
        if now == value:
            subprocess.run(["wl-copy", "--clear"], timeout=5)

    def type_text(self, value, delay):
        time.sleep(max(0.0, min(3.0, float(delay or 0))))
        subprocess.run(["wtype", "-"], input=value.encode(), timeout=60)

    # ── requests ────────────────────────────────────────────────────────
    def handle(self, client, message):
        op = message.get("op")
        if op == "hello":
            self.clients[client]["role"] = str(message.get("role") or "")
            with self.lock:
                self.refresh(tell=False)
            return self.snapshot()
        if op == "status":
            with self.lock:
                self.refresh(tell=False)
            return self.snapshot()
        if op == "pin":
            return self.pin(str(message.get("desc") or ""), str(message.get("error") or ""))
        if op == "unlock":
            with self.lock:
                self.refresh(tell=False)
            if self.state == "locked":
                threading.Thread(target=self.unlock, daemon=True).start()
            elif self.state == "loggedout":
                threading.Thread(target=self.login, daemon=True).start()
            return self.state
        if op == "login":
            threading.Thread(target=self.login, daemon=True).start()
            return True
        if op == "password":
            self.answer(message.get("password") or "")
            return True
        if op == "cancel":
            self.cancel()
            return True
        if op == "usePassword":
            self.skip_finger = True
            verifier = self.verifier
            if verifier:
                verifier.terminate()
            return True
        if op == "lock":
            self.lock_vault(False)
            return True
        if op == "forget":
            self.lock_vault(True)
            return True
        if op == "setup":
            self.setup(message.get("server"), message.get("email"))
            return self.snapshot()
        if op == "sync":
            threading.Thread(target=self.sync, daemon=True).start()
            return True
        if op == "items":
            return self.items
        if op == "match":
            return self.matches(message.get("url"))
        if op == "entry":
            entry = self.full(message.get("id"))
            if not entry:
                return None
            data = entry.get("data") or {}
            return {
                "id": entry.get("id"), "name": entry.get("name"), "folder": entry.get("folder"),
                "username": data.get("username") or "",
                "password": bool(data.get("password")),
                "totp": bool(data.get("totp")),
                "uris": [each.get("uri") for each in data.get("uris") or []],
                "notes": entry.get("notes") or "",
                "fields": [{"name": f.get("name") or "", "hidden": str(f.get("type", "")).lower() in ("hidden", "1")} for f in entry.get("fields") or []],
            }
        if op == "secret":
            return self.secret(message.get("id"), str(message.get("field") or "password"))
        if op == "copy":
            value = self.secret(message.get("id"), str(message.get("field") or "password"))
            if value is None:
                raise ValueError("Nothing to copy")
            self.copy(value)
            return True
        if op == "type":
            value = self.secret(message.get("id"), str(message.get("field") or "password"))
            if value is None:
                raise ValueError("Nothing to type")
            threading.Thread(target=self.type_text, args=(value, message.get("delay", 0.4)), daemon=True).start()
            return True
        if op == "fill":
            page = parse(message.get("url"))
            item = next((each for each in self.items if each["id"] == message.get("id")), None)
            if not page or not item or not entry_matches(item, page):
                raise ValueError("That entry is not for this page")
            entry = self.full(item["id"])
            if not entry:
                raise ValueError("The vault is locked")
            data = entry.get("data") or {}
            return {"username": data.get("username") or "", "password": data.get("password") or ""}
        if op == "settings":
            self.apply_settings(message.get("settings"))
            return self.settings
        if op == "setDefault":
            page = parse(message.get("host"))
            if not page:
                raise ValueError("No page")
            self.settings["defaults"][default_key(page)] = str(message.get("id"))
            self.save_settings()
            self.tell_state()
            return True
        if op == "dropDefault":
            host = str(message.get("host") or "")
            self.settings["defaults"].pop(host, None)
            self.save_settings()
            self.tell_state()
            return True
        raise ValueError(f"unknown op {op}")

    def serve_client(self, client):
        self.clients[client] = {"role": "", "wlock": threading.Lock()}
        buffer = b""
        try:
            while True:
                chunk = client.recv(1 << 16)
                if not chunk:
                    break
                buffer += chunk
                while b"\n" in buffer:
                    line, buffer = buffer.split(b"\n", 1)
                    if line.strip():
                        threading.Thread(target=self.request, args=(client, line), daemon=True).start()
        except OSError:
            pass
        finally:
            was_shell = self.clients.get(client, {}).get("role") == "shell"
            self.clients.pop(client, None)
            if was_shell and self.shells() == 0:
                self.left_at = time.time()
                self.cancel()
            try:
                client.close()
            except OSError:
                pass

    def request(self, client, line):
        try:
            message = json.loads(line)
        except ValueError:
            return
        reply = {"rid": message.get("rid")}
        try:
            reply.update(ok=True, data=self.handle(client, message))
        except Refused as refused:
            print("refused:", refused, file=sys.stderr, flush=True)
            reply.update(ok=False, error="Pshell only reads the vault")
        except Exception as error:  # noqa: BLE001
            reply.update(ok=False, error=str(error) or "That went wrong")
        self.send(client, reply)

    def run(self, path):
        probe = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        try:
            probe.connect(str(path))
            probe.close()
            return 0  # one is there
        except OSError:
            probe.close()
        try:
            os.unlink(path)
        except OSError:
            pass
        os.makedirs(path.parent, exist_ok=True)
        old = os.umask(0o177)
        server = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
        server.bind(str(path))
        os.umask(old)
        os.chmod(path, 0o600)
        server.listen(16)
        server.settimeout(1)
        with self.lock:
            self.refresh(tell=False)
        threading.Thread(target=self.poll, daemon=True).start()
        while not self.stop:
            try:
                client, _ = server.accept()
                threading.Thread(target=self.serve_client, args=(client,), daemon=True).start()
            except TimeoutError:
                pass
            if self.shells() == 0 and not self.prompt and time.time() - self.left_at > IDLE:
                break
        server.close()
        self.keeper.drop()
        try:
            os.unlink(path)
        except OSError:
            pass
        return 0


def main():
    args = sys.argv[1:]
    path = Path(args[1]) if args[:1] == ["--socket"] and len(args) > 1 else SOCKET
    return Daemon().run(path)


if __name__ == "__main__":
    sys.exit(main())
