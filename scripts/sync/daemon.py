#!/usr/bin/env python3
"""pshell-sync: the shell's data on pcore (docs/core.md "Sync", docs/mobile-apps.md).

    daemon.py run --col notes --col todo   keep them in sync (one instance; the shell starts it)
    daemon.py once --col notes             one round, then the state as JSON
    daemon.py stop | status
    daemon.py install                      the venv with automerge and pynacl (~/.local/share/pshell/sync-venv)

With `--col training` it also answers the Health app's food requests with
Claude Code when this PC has it (foodai.py, skinai.py, kitchenai.py, ideaai.py).

pcore and the device token come from nas.json (the NAS's pairing, as for
scripts/nas/core.py): the home address first, then the VPN. A round runs
when a watched file changed (1.5 s settled), when pcore says another device
changed a collection (`sync` event), and every minute anyway. The state for
the shell is `$XDG_RUNTIME_DIR/pshell/sync.json`; the log
`~/.cache/pshell/sync.log`.
"""
import argparse
import asyncio
import fcntl
import json
import os
import shutil
import signal
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
sys.path.insert(0, os.path.join(HERE, "..", "nas"))

HOME = os.path.expanduser("~")
STATE = os.path.join(os.environ.get("XDG_STATE_HOME") or os.path.join(HOME, ".local", "state"), "pshell")
DATA = os.path.join(os.environ.get("XDG_DATA_HOME") or os.path.join(HOME, ".local", "share"), "pshell")
CACHE = os.path.join(os.environ.get("XDG_CACHE_HOME") or os.path.join(HOME, ".cache"), "pshell")
RUNTIME = os.environ.get("PSHELL_RUNTIME_DIR") or os.path.join(os.environ.get("XDG_RUNTIME_DIR") or "/tmp", "pshell")
VENV = os.path.join(DATA, "sync-venv")
DB = os.path.join(STATE, "sync", "sync.db")
STATUS = os.path.join(RUNTIME, "sync.json")
LOCK = os.path.join(RUNTIME, "sync.lock")
AUTOMERGE = "automerge==1.0.0rc1"
NACL = "pynacl>=1.5"
UA = "pshell-sync/1"


def log(*parts):
    os.makedirs(CACHE, exist_ok=True)
    with open(os.path.join(CACHE, "sync.log"), "a") as handle:
        handle.write(time.strftime("%Y-%m-%d %H:%M:%S ") + " ".join(str(p) for p in parts) + "\n")


class Remote:
    """pcore over HTTP for the engine. Every failure to reach it is Offline;
    an answer pcore gave (4xx) is an error with its message."""

    def __init__(self, bases, token, timeout=15):
        self.bases = [b.rstrip("/") for b in bases if b]
        self.token = token
        self.timeout = timeout
        self.base = None
        self.scopes = {}      # col → its scope when not "user" (household)

    def scoped(self, col, path, body=None):
        scope = self.scopes.get(col)
        if not scope:
            return path, body
        if body is not None:
            return path, dict(body, scope=scope)
        return path + ("&" if "?" in path else "?") + "scope=" + scope, None

    def pick(self):
        from offline import Offline
        for base in ([self.base] if self.base else []) + [b for b in self.bases if b != self.base]:
            try:
                with urllib.request.urlopen(urllib.request.Request(base + "/api/health", headers={"User-Agent": UA}), timeout=3):
                    self.base = base
                    return base
            except (OSError, urllib.error.URLError):
                continue
        self.base = None
        raise Offline("pcore does not answer")

    def call(self, method, path, body=None):
        from offline import Offline
        base = self.base or self.pick()
        data = json.dumps(body).encode() if body is not None else None
        request = urllib.request.Request(base + path, data=data, method=method, headers={
            "Authorization": f"Bearer {self.token}", "User-Agent": UA, "X-Pshell": "1", "Content-Type": "application/json"})
        try:
            with urllib.request.urlopen(request, timeout=self.timeout) as response:
                return json.loads(response.read() or b"{}")
        except urllib.error.HTTPError as error:
            try:
                detail = json.loads(error.read() or b"{}")
            except ValueError:
                detail = {}
            if error.code == 404 and "/docs/" in path:
                return None
            if error.code >= 500 and error.code != 507:
                self.base = None
                raise Offline(f"pcore: {error.code}")
            raise RuntimeError(f"pcore {error.code}: {detail.get('error') or detail}")
        except (OSError, urllib.error.URLError) as error:
            self.base = None
            raise Offline(str(error))

    def pull(self, col, since):
        return self.call("GET", *self.scoped(col, f"/api/sync/{col}?since={int(since)}"))

    def push(self, col, records, changes):
        return self.call("POST", *self.scoped(col, f"/api/sync/{col}", {"records": records, "changes": changes}))

    def idea_html(self, rid, v):
        return self.call("GET", f"/api/ideas/{urllib.parse.quote(rid)}/v{int(v)}")

    def idea_store(self, rid, html, by):
        return self.call("POST", f"/api/ideas/{urllib.parse.quote(rid)}/mockups", {"html": html, "by": by})

    def document(self, col, did):
        return self.call("GET", *self.scoped(col, f"/api/sync/{col}/docs/{urllib.parse.quote(did)}"))

    def compact(self, col, did, snapshot, upto):
        return self.call("PUT", *self.scoped(col, f"/api/sync/{col}/docs/{urllib.parse.quote(did)}", {"snapshot": snapshot, "upto": upto}))


def remote_from_config():
    import config
    import core
    data = config.load()
    if not data.get("token"):
        return None, ""
    # addresses() is {home, vpn}: its addresses, not its keys
    bases = list(dict.fromkeys(core.url_for(address, data) for address in config.addresses(data).values()))
    return Remote(bases, data["token"]), str(data.get("device") or "")


def engines(names, remote):
    import adapters
    import hlc
    from engine import Engine, Store
    store = Store(DB)
    actor = store.actor()
    clock = hlc.Clock(actor.hex()[:12], store.meta("clock"))
    found = {}
    for adapter in adapters.for_collections(names, store=store):
        if getattr(adapter, "scope", "user") != "user":
            remote.scopes[adapter.col] = adapter.scope
        found[adapter.col] = Engine(store, adapter, remote, clock)
    return found


def write_status(status):
    os.makedirs(RUNTIME, exist_ok=True)
    tmp = STATUS + ".tmp"
    with open(tmp, "w") as handle:
        json.dump(status, handle)
    os.replace(tmp, STATUS)


class Daemon:
    def __init__(self, names, worker=False):
        self.names = names
        self.remote, self.device = remote_from_config()
        self.engines = engines(names, self.remote) if self.remote else {}
        self.loop = None
        # Claude Code answers the Health app's food requests (foodai.py), not in `once`
        self.foodai = None
        if worker and "training" in self.engines:
            import foodai
            self.foodai = foodai.FoodAi(self.remote, self.engines["training"].clock, log=log, written=self.food_written)
        # … and rates the Skin app's products of every member (skinai.py: that one kind only, no tools)
        self.skinai = None
        if worker and "ai" in self.engines:
            import skinai
            self.skinai = skinai.SkinAi(self.remote, self.engines["ai"].clock, log=log, written=self.ai_written)
        # … and turns Kitchen's links, videos and photos into recipes (kitchenai.py: that one kind only, no tools)
        self.kitchenai = None
        if worker and "ai" in self.engines:
            import kitchenai
            self.kitchenai = kitchenai.KitchenAi(self.remote, self.engines["ai"].clock, log=log, written=self.ai_written)
        # … and writes the mockups of the member's ideas (ideaai.py: only the request's fields, no tools)
        self.ideaai = None
        if worker and "ideas" in self.engines:
            import ideaai
            self.ideaai = ideaai.IdeaAi(self.remote, self.engines["ideas"].clock, log=log, written=self.ideas_written)
        # … and translates the household's food names into English and German (foodlang.py: only the field `i18n`)
        self.foodlang = None
        if worker and ("food" in self.engines or "kitchen" in self.engines):
            import foodlang
            self.foodlang = foodlang.FoodLang(self.remote, None, log=log, written=self.lang_written,
                                              fresh=lambda col: self.engines[col].store.records(col))
            self.foodlang.clocks = {col: self.engines[col].clock for col in foodlang.PREFIXES if col in self.engines}
        self.status = {"pid": os.getpid(), "collections": {}, "online": False, "error": "" if self.remote else "no token in nas.json",
                       "started": time.time()}
        # the saved identities ↔ the vault (identities_vault.py), not a collection of its own
        self.identities = "identities" in names and self.remote is not None
        self.bridge = None
        self.identities_stamp = None
        self.identities_retry = 0
        self.dirty = set()
        self.timers = {}
        self.stamps = {}
        self.running = False

    def publish(self):
        write_status(self.status)

    def round(self, col):
        engine = self.engines[col]
        try:
            result = engine.round()
            entry = {"last": time.time(), "online": result["online"], "error": "",
                     "outbox": len(engine.store.outbox(col))}
            if result["local"] or result["wrote"] or result["sent"]:
                log(col, json.dumps(result))
            if col == "training" and self.foodai and result["online"]:
                self.foodai.poke(engine.store.records(col))
            if col == "ai" and self.skinai and result["online"]:
                self.skinai.poke(engine.store.records(col))
            if col == "ai" and self.kitchenai and result["online"]:
                self.kitchenai.poke(engine.store.records(col))
            if col == "ideas" and self.ideaai and result["online"]:
                self.ideaai.poke(engine.store.records(col))
            if col in ("food", "kitchen") and self.foodlang and result["online"]:
                self.foodlang.poke(col, engine.store.records(col))
        except Exception as error:  # noqa: BLE001 – one collection must not stop the others
            log(col, "error:", repr(error))
            entry = {"last": time.time(), "online": False, "error": str(error)}
        self.status["collections"][col] = entry
        self.status["online"] = any(c.get("online") for c in self.status["collections"].values())
        return entry

    async def run_rounds(self, cols):
        if self.running:
            self.dirty |= set(cols)
            return
        self.running = True
        try:
            for col in cols:
                await asyncio.to_thread(self.round, col)
            self.publish()
        finally:
            self.running = False
        if self.dirty:
            again, self.dirty = self.dirty, set()
            await self.run_rounds(sorted(again))

    def food_written(self):
        """foodai.py wrote a request (from its thread): fetch it back soon."""
        if self.loop:
            self.loop.call_soon_threadsafe(self.soon, ["training"], 0.3)

    def ai_written(self):
        """skinai.py or kitchenai.py wrote a request (from its thread): fetch it back soon."""
        if self.loop:
            self.loop.call_soon_threadsafe(self.soon, ["ai"], 0.3)

    def ideas_written(self):
        """ideaai.py wrote an idea (from its thread): fetch it back soon."""
        if self.loop:
            self.loop.call_soon_threadsafe(self.soon, ["ideas"], 0.3)

    def lang_written(self, col):
        """foodlang.py wrote `i18n` (from its thread): fetch it back soon."""
        if self.loop:
            self.loop.call_soon_threadsafe(self.soon, [col], 0.3)

    def soon(self, cols, delay=1.5):
        """A round for each of `cols` once nothing changed for `delay` s."""
        loop = asyncio.get_running_loop()
        for col in cols:
            if col in self.timers:
                self.timers[col].cancel()
            self.timers[col] = loop.call_later(delay, lambda col=col: asyncio.ensure_future(self.flush(col)))

    async def flush(self, col):
        self.timers.pop(col, None)
        await self.run_rounds([col])

    def touched(self, col):
        """Whether the adapter's own files changed (a shared folder such as
        the state dir changes all the time)."""
        files = getattr(self.engines[col].adapter, "watch_files", None)
        if not files:
            return True
        stamp = []
        for path in files:
            try:
                st = os.stat(path)
                stamp.append((st.st_mtime_ns, st.st_size))
            except OSError:
                stamp.append(None)
        if self.stamps.get(col) == stamp:
            return False
        self.stamps[col] = stamp
        return True

    async def watch_files(self):
        import sync as nas_sync   # the NAS folder sync's inotify watcher
        watcher = nas_sync.Watcher()
        roots = {}
        for col, engine in self.engines.items():
            for path in engine.adapter.paths:
                if os.path.isdir(path):
                    watcher.add(path)
                    roots.setdefault(path, set()).add(col)
        loop = asyncio.get_running_loop()

        def ready():
            changed = watcher.read()
            cols = set()
            for root in changed:
                cols |= roots.get(root, set())
            for col in cols:
                if self.touched(col):
                    self.soon([col], getattr(self.engines[col].adapter, "settle", 1.5))
        loop.add_reader(watcher.fd, ready)
        await asyncio.Event().wait()

    async def listen(self):
        import aiohttp
        from offline import Offline
        delay = 5
        async with aiohttp.ClientSession() as session:
            while True:
                try:
                    base = self.remote.base or await asyncio.to_thread(self.remote.pick)
                    url = base.replace("http", "ws", 1) + "/api/events"
                    async with session.ws_connect(url, headers={"Authorization": f"Bearer {self.remote.token}", "User-Agent": UA},
                                                  heartbeat=30, timeout=15) as ws:
                        delay = 5
                        await self.run_rounds(list(self.engines))
                        async for message in ws:
                            if message.type != aiohttp.WSMsgType.TEXT:
                                break
                            data = json.loads(message.data)
                            if data.get("type") == "sync" and data.get("col") in self.engines and data.get("by") != self.device:
                                self.soon([data["col"]], 0.3)
                            elif data.get("type") == "vault" and data.get("what") == "rekey":
                                asyncio.ensure_future(asyncio.to_thread(self.maybe_rekey))
                except (Offline, aiohttp.ClientError, asyncio.TimeoutError, OSError) as error:
                    log("events:", repr(error))
                await asyncio.sleep(delay)
                delay = min(300, delay * 2)

    def maybe_rekey(self):
        """A device was removed from the vault: the first device in it that
        notices makes the new key (vault.py rekey)."""
        try:
            import vault
        except ImportError:
            return
        keys = vault.KeyStore(os.path.join(STATE, "sync", "device.key"))
        if keys.load() is None:
            return                      # this device never took part
        try:
            box = vault.Vault(self.remote, keys, node=(self.device or "vault").replace("_", "-")[:40])
            state = box.state()
            if state.get("rekey") and (state.get("me") or {}).get("state") == "active":
                result = box.rekey()
                log("vault: new key, epoch", result.get("epoch"))
        except Exception as error:  # noqa: BLE001 – another device may have been quicker
            log("vault:", repr(error))

    def identities_round(self, force=False):
        """identities.json ↔ the vault record `identities`, when it changed or once a minute."""
        if not self.identities:
            return
        path = os.path.join(STATE, "identities.json")
        try:
            stamp = os.stat(path).st_mtime_ns
        except OSError:
            stamp = None
        if not force and stamp == self.identities_stamp:
            return
        # not in the vault (yet), or it failed: asked again after a while, not every look
        if self.bridge is None and time.time() < self.identities_retry:
            return
        try:
            import identities_vault
            if self.bridge is None:
                self.bridge = identities_vault.from_daemon(self.remote, self.device, STATE)
            if self.bridge is None:
                self.identities_retry = time.time() + 600
                self.status["identities"] = {"last": time.time(), "error": "not in the vault"}
                return
            result = self.bridge.round()
            self.identities_stamp = stamp
            if result.get("pushed") or result.get("incoming"):
                log("identities", json.dumps(result))
            self.status["identities"] = {"last": time.time(), "error": ""}
        except Exception as error:  # noqa: BLE001 – the vault may be locked or pcore away
            self.bridge = None
            self.identities_retry = time.time() + 120
            self.status["identities"] = {"last": time.time(), "error": str(error)[:200]}
            log("identities:", repr(error))

    async def watch_identities(self):
        while self.identities:
            await asyncio.to_thread(self.identities_round)
            await asyncio.sleep(10)

    async def tick(self):
        while True:
            await asyncio.sleep(60)
            await self.run_rounds(list(self.engines))
            await asyncio.to_thread(self.maybe_rekey)
            await asyncio.to_thread(self.identities_round, True)

    async def main(self):
        self.loop = asyncio.get_running_loop()
        self.publish()
        if not self.engines and not self.identities:
            log("nothing to do:", self.status["error"] or "no collections")
            return
        await self.run_rounds(list(self.engines))
        await asyncio.gather(self.watch_files(), self.listen(), self.tick(), self.watch_identities())


def lock():
    os.makedirs(RUNTIME, exist_ok=True)
    handle = open(LOCK, "a+")
    try:
        fcntl.flock(handle, fcntl.LOCK_EX | fcntl.LOCK_NB)
    except BlockingIOError:
        return None
    handle.seek(0)
    handle.truncate()
    handle.write(str(os.getpid()))
    handle.flush()
    return handle


def stop():
    try:
        with open(LOCK) as handle:
            pid = int(handle.read().strip() or 0)
    except (OSError, ValueError):
        return False
    if pid:
        try:
            os.kill(pid, signal.SIGTERM)
            return True
        except ProcessLookupError:
            pass
    return False


def install():
    os.makedirs(DATA, exist_ok=True)
    if not os.path.exists(os.path.join(VENV, "bin", "python")):
        subprocess.run([sys.executable, "-m", "venv", "--system-site-packages", "--without-pip", VENV], check=True)
    if shutil.which("uv"):
        subprocess.run(["uv", "pip", "install", "--python", os.path.join(VENV, "bin", "python"), "--prerelease=allow", AUTOMERGE, NACL], check=True)
    else:
        subprocess.run([os.path.join(VENV, "bin", "python"), "-m", "ensurepip"], check=True)
        subprocess.run([os.path.join(VENV, "bin", "python"), "-m", "pip", "install", "--pre", AUTOMERGE, NACL], check=True)
    print(json.dumps({"ok": True, "python": os.path.join(VENV, "bin", "python")}))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("command", choices=["run", "once", "stop", "status", "install"])
    parser.add_argument("--col", action="append", default=[])
    args = parser.parse_args()
    if args.command == "install":
        return install()
    if args.command == "stop":
        print(json.dumps({"stopped": stop()}))
        return
    if args.command == "status":
        try:
            with open(STATUS) as handle:
                print(handle.read())
        except OSError:
            print("{}")
        return
    if args.command == "once":
        daemon = Daemon(args.col)
        for col in daemon.engines:
            daemon.round(col)
        print(json.dumps(daemon.status))
        return
    try:
        import automerge  # noqa: F401
        import nacl  # noqa: F401
    except ImportError:
        install()          # a venv from before something was added
    held = lock()
    if held is None:
        print(json.dumps({"running": True}))
        return
    signal.signal(signal.SIGTERM, lambda *_: os._exit(0))
    # the PC that answers the household's AI requests also writes the mockups of its member's ideas
    if "ai" in args.col and "ideas" not in args.col:
        args.col.append("ideas")
    log("start", args.col)
    asyncio.run(Daemon(args.col, worker=True).main())


if __name__ == "__main__":
    main()
