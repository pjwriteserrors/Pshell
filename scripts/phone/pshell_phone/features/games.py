"""games: what the Games app on the phone asks of this PC (docs/games-app.md).
The library, the sessions and the guides reach the phone through the sync
(collection `games`, scripts/games.py export); these need the PC itself.

  state                     {running: [game ids], since: {id: seconds since epoch},
                             sunshine: Sunshine runs, party: the party that runs | null,
                             partydeck, lobby: the phone's party lobby | null}
                            (while somebody looks; running every 5 s)
  library {fresh?}          → {host, records}: this PC's export, `games.py list` first when it
                              is older than an hour (or `fresh`)
  art {id, kind}            → {url: /blob/…}: the PC's own picture (cover, hero, header)
  launch {id, stream?}      → {via, gamemode}: starts the game here (games.py launch); `stream`
                              notes it was for the phone (its session says "streamed to …")
  stop {id}                 → {running, since, closed, ended, terminated, killed, left, kept}:
                              ends the game (games.py stop: its windows closed, after 10 s what is
                              left of it terminated; its session kept, game mode ends with it)
  sunshine {on}             → {running}: Sunshine started or stopped (remote.py sunshine)
  party {id}                → opens the lobby for the game: controllers live (party.py watch),
                              what it needs (party.py info)
  party-join {pad} · party-leave {pad} · party-layout · party-rumble {pad} · party-close
  party-start               → {started}: party.py launch with the lobby's plan
  party-stop                → ends the party that runs

The lobby is the shell's (PartyLobby.qml) on one screen: a controller joins
with A (or a tap on its card) and leaves with B, Y turns the layout, Start
starts. Only while the plugin `games` is on.
"""

import asyncio
import json
import os
import re
import shutil
import time

from .. import config
from ..hub import Refused

GAME_ID = re.compile(r"^[A-Za-z0-9_.:-]{1,80}$")
PAD_ID = re.compile(r"^[^\s\0]{1,160}$")
KINDS = ("cover", "hero", "header")
PRESETS = {2: ["columns", "rows"], 3: ["main", "columns", "top"], 4: ["grid", "columns"]}


def games_script():
    return os.environ.get("PSHELL_GAMES_PY") or str(config.ROOT / "scripts" / "games.py")


def party_script():
    return os.environ.get("PSHELL_PARTY_PY") or str(config.ROOT / "scripts" / "party.py")


def remote_script():
    return os.environ.get("PSHELL_REMOTE_PY") or str(config.ROOT / "scripts" / "remote" / "remote.py")


def sunshine_port():
    try:
        return int(os.environ.get("PSHELL_SUNSHINE_PORT") or 47989)
    except ValueError:
        return 47989


async def listening(port, timeout=0.6):
    try:
        _reader, writer = await asyncio.wait_for(asyncio.open_connection("127.0.0.1", port), timeout)
    except (OSError, asyncio.TimeoutError):
        return False
    writer.close()
    try:
        await writer.wait_closed()
    except OSError:
        pass
    return True


def export_path():
    state = os.environ.get("XDG_STATE_HOME") or os.path.join(os.path.expanduser("~"), ".local", "state")
    return os.path.join(state, "pshell", "games", "phone.json")


async def run(script, args, timeout=60, label="Games"):
    """<script> <args> → its last JSON line; its error as Refused("games")."""
    process = await asyncio.create_subprocess_exec("python3", script, *args, stdin=asyncio.subprocess.DEVNULL,
                                                   stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.PIPE)
    try:
        out, err = await asyncio.wait_for(process.communicate(), timeout)
    except asyncio.TimeoutError:
        process.kill()
        await process.wait()
        raise Refused("timeout", f"{label} took too long") from None
    data = None
    for line in reversed(out.decode(errors="replace").strip().splitlines()):
        try:
            data = json.loads(line)
            break
        except ValueError:
            continue
    if process.returncode != 0 or not isinstance(data, dict) or "error" in data:
        problem = data.get("error") if isinstance(data, dict) else ""
        tail = err.decode(errors="replace").strip().splitlines()
        raise Refused("games", str(problem or (tail[-1] if tail else f"{label} failed"))[:300])
    return data


def rects(count, layout):
    """[x, y, w, h] of each of count players, 0…1 of the screen's free area (PartyLobby.qml)."""
    if count <= 1:
        return [[0, 0, 1, 1]]
    if layout == "columns":
        return [[i / count, 0, 1 / count, 1] for i in range(count)]
    if layout == "rows":
        return [[0, i / count, 1, 1 / count] for i in range(count)]
    if count == 3 and layout == "main":
        return [[0, 0, 0.5, 1], [0.5, 0, 0.5, 0.5], [0.5, 0.5, 0.5, 0.5]]
    if count == 3 and layout == "top":
        return [[0, 0, 1, 0.5], [0, 0.5, 0.5, 0.5], [0.5, 0.5, 0.5, 0.5]]
    columns = _ceil_sqrt(count)
    rows = -(-count // columns)
    out = []
    for i in range(count):
        row = i // columns
        in_row = count - row * columns if row == rows - 1 else columns
        column = i - row * columns
        out.append([column / in_row, row / rows, 1 / in_row, 1 / rows])
    return out


def _ceil_sqrt(count):
    root = 1
    while root * root < count:
        root += 1
    return root


def presets(count):
    return PRESETS.get(count, ["grid"])


class Lobby:
    """The phone's party lobby: one game, the controllers that are on, who joined."""

    def __init__(self, game, info, output):
        self.game = game
        self.info = info or {}
        self.output = output
        self.pads = []
        self.players = []           # [{padId, profile}]
        remembered = self.info.get("remembered") or {}
        self.names = remembered.get("names") or {}
        self.layouts = dict(remembered.get("layouts") or {})
        self.lit = {}
        self.starting = False
        self.error = ""
        self.watcher = None
        self.seen = time.time()

    def layout(self):
        count = len(self.players)
        kept = self.layouts.get(f"{self.output}:{count}")
        options = presets(count)
        return kept if kept in options else options[0]

    def cycle(self):
        count = len(self.players)
        options = presets(count)
        if len(options) < 2:
            return
        self.layouts[f"{self.output}:{count}"] = options[(options.index(self.layout()) + 1) % len(options)]

    def join(self, pad_id):
        pad = next((pad for pad in self.pads if pad.get("id") == pad_id), None)
        if pad is None or any(player["padId"] == pad_id for player in self.players) or len(self.players) >= 8:
            return False
        name = str(self.names.get(pad_id) or f"Player {len(self.players) + 1}")
        while any(player["profile"] == name for player in self.players):
            name += "+"
        self.players.append({"padId": pad_id, "profile": name})
        return True

    def leave(self, pad_id):
        self.players = [player for player in self.players if player["padId"] != pad_id]

    def ready(self):
        known = {pad.get("id") for pad in self.pads}
        return (bool(self.players) and all(player["padId"] in known for player in self.players) and bool(self.info.get("exec"))
                and not self.info.get("missing") and not self.starting)

    def plan(self):
        paths = {pad.get("id"): pad.get("path") for pad in self.pads}
        layout = self.layout()
        places = rects(len(self.players), layout)
        layouts = {f"{self.output}:{len(self.players)}": layout} if len(self.players) > 1 else {}
        return {
            "game": self.game, "exec": self.info.get("exec", ""), "goldberg": bool(self.info.get("goldberg")), "layouts": layouts,
            "players": [{"pad": paths.get(player["padId"]), "padId": player["padId"], "profile": player["profile"],
                         "output": self.output, "rect": places[index]} for index, player in enumerate(self.players)],
        }

    def view(self):
        joined = {player["padId"]: index + 1 for index, player in enumerate(self.players)}
        return {
            "game": {"id": self.game.get("id"), "name": self.game.get("name")}, "output": self.output,
            "pads": [{"id": pad.get("id"), "name": pad.get("name") or "Controller", "kind": pad.get("kind") or "pad",
                      "battery": pad.get("battery"), "player": joined.get(pad.get("id"), 0)} for pad in self.pads],
            "players": [{"pad": player["padId"], "profile": player["profile"],
                         "name": next((pad.get("name") for pad in self.pads if pad.get("id") == player["padId"]), "") or "Controller",
                         "here": any(pad.get("id") == player["padId"] for pad in self.pads)} for player in self.players],
            "layout": self.layout(), "layouts": presets(len(self.players)), "rects": rects(len(self.players), self.layout()),
            "ready": self.ready(), "missing": list(self.info.get("missing") or []), "starting": self.starting, "error": self.error,
        }


def setup(hub, daemon):
    topic = "games"
    state = {"running": [], "since": {}, "sunshine": False, "party": None, "lobby": None, "library": None, "library_at": 0.0, "listing": None}

    def guard():
        if not hub.on("games"):
            raise Refused("plugin-off", topic)

    def watched():
        return any(topic in peer.subs for peer in hub.peers)

    async def publish():
        lobby = state["lobby"]
        await hub.publish(topic, {
            "running": state["running"], "since": state["since"], "sunshine": state["sunshine"], "party": state["party"], "partydeck": bool(shutil.which("partydeck")),
            "lobby": lobby.view() if lobby else None,
        })

    async def poll_running():
        try:
            answer = await run(games_script(), ["running"], 20)
            state["running"] = list(answer.get("running") or [])
            since = answer.get("since")
            state["since"] = {str(key): int(value) for key, value in since.items() if isinstance(value, (int, float))} \
                if isinstance(since, dict) else {}
        except Refused:
            pass
        state["sunshine"] = await listening(sunshine_port())

    async def poll_party():
        if not shutil.which("partydeck") and not os.environ.get("PSHELL_PARTY_PY"):
            state["party"] = None
            return
        try:
            state["party"] = (await run(party_script(), ["status"], 10, "PartyDeck")).get("party")
        except Refused:
            pass

    async def loop():
        tick = 0
        while True:
            if hub.on("games") and watched():
                if state["lobby"] is not None:
                    state["lobby"].seen = time.time()
                await poll_running()
                if tick % 2 == 0:
                    await poll_party()
                await publish()
                tick += 1
            elif state["lobby"] is not None and not watched():
                # nobody looks any more: the lobby closes after a while
                if time.time() - state["lobby"].seen > 120:
                    await close_lobby()
            await asyncio.sleep(5)

    daemon.background.append(loop)

    # ── the library ────────────────────────────────────────────────────────
    async def listed(fresh=False):
        """games.py list (it writes the export too), at most once at a time."""
        if state["listing"] is None:
            async def go():
                try:
                    state["library"] = await run(games_script(), ["list"], 180)
                    state["library_at"] = time.time()
                finally:
                    state["listing"] = None
            state["listing"] = hub.spawn(go())
        task = state["listing"]
        await asyncio.shield(task)
        return state["library"] or {}

    def read_export():
        try:
            with open(export_path(), encoding="utf-8") as handle:
                data = json.load(handle)
            return data if isinstance(data, dict) else None
        except (OSError, ValueError):
            return None

    @hub.action(topic, "library", kinds=("phone", "cli"))
    async def library(_peer, args):
        guard()
        try:
            age = time.time() - os.stat(export_path()).st_mtime
        except OSError:
            age = None
        if args.get("fresh") or age is None or age > 3600:
            await listed(True)
        return read_export() or {"host": config.hostname(), "records": {}}

    async def game_of(game_id):
        if not GAME_ID.match(game_id):
            raise Refused("bad-args", "id is missing")
        found = state["library"] if state["library"] and time.time() - state["library_at"] < 120 else await listed()
        game = next((game for game in found.get("games") or [] if game.get("id") == game_id), None)
        if game is None:
            raise Refused("not-found", "No such game on this PC")
        return game

    @hub.action(topic, "art", kinds=("phone", "cli"))
    async def art(_peer, args):
        guard()
        kind = str(args.get("kind") or "cover")
        if kind not in KINDS:
            raise Refused("bad-args", "kind is cover, hero or header")
        game = await game_of(str(args.get("id") or ""))
        path = (game.get("art") or {}).get(kind) or ""
        if not path or not os.path.isfile(path):
            return {"url": None}
        return hub.blobs.wrap({"url": {"$blob": path}})

    # ── playing ────────────────────────────────────────────────────────────
    @hub.action(topic, "launch", kinds=("phone", "cli"))
    async def launch(peer, args):
        guard()
        game_id = str(args.get("id") or "")
        if not GAME_ID.match(game_id):
            raise Refused("bad-args", "id is missing")
        if game_id in state["running"]:
            answer = {"via": "", "running": True}
        else:
            answer = await run(games_script(), ["launch", game_id], 60)
        if args.get("stream"):
            device = getattr(peer, "name", "") or "phone"
            try:
                await run(games_script(), ["streamed", game_id, device], 20)
            except Refused:
                pass
        await poll_running()
        await publish()
        return {"via": answer.get("via", ""), "gamemode": hub.on("game-mode"), "running": bool(answer.get("running"))}

    @hub.action(topic, "running", kinds=("phone", "cli"))
    async def running(_peer, _args):
        guard()
        await poll_running()
        await publish()
        return {"running": state["running"], "since": state["since"], "sunshine": state["sunshine"]}

    @hub.action(topic, "stop", kinds=("phone", "cli"))
    async def stop(_peer, args):
        guard()
        game_id = str(args.get("id") or "")
        if not GAME_ID.match(game_id):
            raise Refused("bad-args", "id is missing")
        answer = await run(games_script(), ["stop", game_id], 45)
        await poll_running()
        await publish()
        return {key: answer.get(key) for key in ("running", "since", "closed", "ended", "terminated", "killed", "left", "kept")}

    @hub.action(topic, "sunshine", kinds=("phone", "cli"))
    async def sunshine(_peer, args):
        guard()
        on = args.get("on")
        if not isinstance(on, bool):
            raise Refused("bad-args", "on is true or false")
        answer = await run(remote_script(), ["sunshine", "start" if on else "stop"], 45, "Sunshine")
        for _ in range(12):
            state["sunshine"] = await listening(sunshine_port())
            if state["sunshine"] == on:
                break
            await asyncio.sleep(0.25)
        await publish()
        return {"running": state["sunshine"] if not on else bool(answer.get("running"))}

    # ── the party ──────────────────────────────────────────────────────────
    async def focused_output():
        try:
            process = await asyncio.create_subprocess_exec("niri", "msg", "-j", "focused-output", stdout=asyncio.subprocess.PIPE,
                                                           stderr=asyncio.subprocess.DEVNULL)
            out, _ = await asyncio.wait_for(process.communicate(), 3)
            return str((json.loads(out or b"{}") or {}).get("name") or "")
        except (OSError, ValueError, asyncio.TimeoutError, AttributeError):
            return ""

    async def close_lobby():
        lobby = state["lobby"]
        state["lobby"] = None
        if lobby and lobby.watcher and lobby.watcher.returncode is None:
            try:
                lobby.watcher.stdin.close()
                lobby.watcher.terminate()
            except (OSError, ProcessLookupError):
                pass
        await publish()

    async def read_pads(lobby):
        process = lobby.watcher
        while line := await process.stdout.readline():
            try:
                data = json.loads(line)
            except ValueError:
                continue
            if state["lobby"] is not lobby:
                break
            if isinstance(data.get("pads"), list):
                lobby.pads = [pad for pad in data["pads"] if isinstance(pad, dict) and not pad.get("hidden")]
            elif data.get("press"):
                pad, button = str(data["press"]), str(data.get("button") or "")
                lobby.lit[pad] = time.time()
                joined = any(player["padId"] == pad for player in lobby.players)
                if button == "a" and not joined:
                    if lobby.join(pad):
                        rumble(lobby, pad)
                elif button == "b" and joined:
                    lobby.leave(pad)
                elif button == "y" and joined:
                    lobby.cycle()
                elif button == "start":
                    hub.spawn(start_party(lobby))
            await publish()

    def rumble(lobby, pad_id):
        watcher = lobby.watcher
        if watcher and watcher.returncode is None and watcher.stdin:
            try:
                watcher.stdin.write(f"rumble {pad_id}\n".encode())
            except (OSError, RuntimeError):
                pass

    async def start_party(lobby):
        if not lobby.ready():
            raise Refused("not-ready", "Nobody has joined" if not lobby.players else "The party cannot start yet")
        lobby.starting = True
        lobby.error = ""
        await publish()
        try:
            answer = await run(party_script(), ["launch", json.dumps(lobby.plan())], 120, "PartyDeck")
        except Refused as refused:
            lobby.error = refused.message
            lobby.starting = False
            await publish()
            raise
        lobby.starting = False
        if state["lobby"] is lobby:
            await close_lobby()
        await poll_party()
        await publish()
        return answer

    @hub.action(topic, "party", kinds=("phone", "cli"))
    async def party(_peer, args):
        guard()
        game = await game_of(str(args.get("id") or ""))
        plain = {key: game.get(key, "") for key in ("id", "name", "kind", "appid", "dir", "exe", "tool")}
        info = await run(party_script(), ["info", json.dumps(plain)], 60, "PartyDeck")
        if state["lobby"] is not None:
            await close_lobby()
        lobby = Lobby(plain, info, await focused_output())
        lobby.watcher = await asyncio.create_subprocess_exec("python3", "-u", party_script(), "watch", stdin=asyncio.subprocess.PIPE,
                                                             stdout=asyncio.subprocess.PIPE, stderr=asyncio.subprocess.DEVNULL)
        state["lobby"] = lobby
        hub.spawn(read_pads(lobby))
        await publish()
        return lobby.view()

    def lobby_now():
        lobby = state["lobby"]
        if lobby is None:
            raise Refused("no-lobby", "The lobby is closed")
        lobby.seen = time.time()
        return lobby

    def pad_arg(args):
        pad = str(args.get("pad") or "")
        if not PAD_ID.match(pad):
            raise Refused("bad-args", "pad is missing")
        return pad

    @hub.action(topic, "party-join", kinds=("phone", "cli"))
    async def party_join(_peer, args):
        guard()
        lobby = lobby_now()
        pad = pad_arg(args)
        if lobby.join(pad):
            rumble(lobby, pad)
        await publish()
        return lobby.view()

    @hub.action(topic, "party-leave", kinds=("phone", "cli"))
    async def party_leave(_peer, args):
        guard()
        lobby = lobby_now()
        lobby.leave(pad_arg(args))
        await publish()
        return lobby.view()

    @hub.action(topic, "party-layout", kinds=("phone", "cli"))
    async def party_layout(_peer, _args):
        guard()
        lobby = lobby_now()
        lobby.cycle()
        await publish()
        return lobby.view()

    @hub.action(topic, "party-rumble", kinds=("phone", "cli"))
    async def party_rumble(_peer, args):
        guard()
        lobby = lobby_now()
        rumble(lobby, pad_arg(args))
        return {}

    @hub.action(topic, "party-start", kinds=("phone", "cli"))
    async def party_start(_peer, _args):
        guard()
        answer = await start_party(lobby_now())
        return {"started": answer.get("started")}

    @hub.action(topic, "party-close", kinds=("phone", "cli"))
    async def party_close(_peer, _args):
        guard()
        await close_lobby()
        return {}

    @hub.action(topic, "party-stop", kinds=("phone", "cli"))
    async def party_stop(_peer, _args):
        guard()
        answer = await run(party_script(), ["stop"], 20, "PartyDeck")
        await poll_party()
        await publish()
        return answer
