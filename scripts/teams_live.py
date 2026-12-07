#!/usr/bin/env python3
"""Teams (teams-for-linux) taking the shell's look while it runs.

    teams_live.py launch [args]  starts Teams and stays beside it (the desktop entry)
    teams_live.py apply          the running Teams takes the current theme
    teams_live.py install        desktop entry "Teams for Linux" through launch
    teams_live.py remove         the entry goes, the system's applies again

teams-for-linux reads its theme (scripts/theme-hooks/teams.sh writes it to
<config>/themes/pshell/theme.css) only when a page loads. launch starts it with
--remote-debugging-pipe: Chromium's DevTools protocol over two inherited file
descriptors, which nothing else on the machine can reach (unlike a debugging
port). Beside it, launch listens on $XDG_RUNTIME_DIR/pshell-teams.sock (0600)
for one word, "apply", and then puts the theme file into every page and frame
of Teams as a <style>. Nothing else is accepted: no CSS from the caller, no
other commands. launch ends with Teams.

apply exits 3 when no Teams runs through launch (the theme then shows at the
next start, as before).
"""

from __future__ import annotations

import fcntl
import json
import os
import signal
import socket
import subprocess
import sys
import threading
from pathlib import Path

BINARY = os.environ.get("PSHELL_TEAMS_BINARY", "/opt/teams-for-linux/teams-for-linux")
CONFIG = Path(os.environ.get("XDG_CONFIG_HOME") or Path.home() / ".config") / "teams-for-linux"
THEME = CONFIG / "themes" / "pshell" / "theme.css"
RUNTIME = Path(os.environ.get("XDG_RUNTIME_DIR") or f"/run/user/{os.getuid()}")
SOCKET = Path(os.environ.get("PSHELL_TEAMS_SOCKET") or RUNTIME / "pshell-teams.sock")
APPS = Path(os.environ.get("XDG_DATA_HOME") or Path.home() / ".local" / "share") / "applications"
DESKTOP = APPS / "teams-for-linux.desktop"
STYLE_ID = "pshell-live-css"


class Pipe:
    """the DevTools protocol over --remote-debugging-pipe (JSON, NUL-separated)"""

    def __init__(self, write_fd: int, read_fd: int):
        self.out = os.fdopen(write_fd, "wb", buffering=0)
        self.inp = os.fdopen(read_fd, "rb", buffering=0)
        self.next_id = 0
        self.waiting: dict[int, tuple[threading.Event, list]] = {}
        self.lock = threading.Lock()
        self.closed = threading.Event()
        threading.Thread(target=self._read, daemon=True).start()

    def _read(self):
        buffer = b""
        while True:
            try:
                chunk = self.inp.read(65536)
            except OSError:
                chunk = b""
            if not chunk:
                break
            buffer += chunk
            while b"\0" in buffer:
                raw, buffer = buffer.split(b"\0", 1)
                try:
                    message = json.loads(raw)
                except ValueError:
                    continue
                slot = self.waiting.pop(message.get("id"), None) if "id" in message else None
                if slot:
                    slot[1].append(message)
                    slot[0].set()
        self.closed.set()
        for event, _ in list(self.waiting.values()):
            event.set()

    def call(self, method: str, params: dict | None = None, session: str | None = None, timeout: float = 10):
        with self.lock:
            self.next_id += 1
            ident = self.next_id
            slot = (threading.Event(), [])
            self.waiting[ident] = slot
            message = {"id": ident, "method": method, "params": params or {}}
            if session:
                message["sessionId"] = session
            try:
                self.out.write(json.dumps(message).encode() + b"\0")
            except OSError:
                self.waiting.pop(ident, None)
                return None
        slot[0].wait(timeout)
        self.waiting.pop(ident, None)
        return slot[1][0] if slot[1] else None


def inject(css: str) -> str:
    return f"""(() => {{
	let s = document.getElementById({json.dumps(STYLE_ID)});
	if (!s) {{ s = document.createElement("style"); s.id = {json.dumps(STYLE_ID)}; (document.head || document.documentElement).appendChild(s); }}
	s.textContent = {json.dumps(css)};
	return true;
}})()"""


def apply_theme(pipe: Pipe, sessions: dict[str, str]) -> int:
    """the theme file into every page and frame; returns how many took it"""
    try:
        css = THEME.read_text(encoding="utf-8")
    except OSError:
        return 0
    pipe.call("Target.setDiscoverTargets", {"discover": True})
    reply = pipe.call("Target.getTargets")
    infos = (reply or {}).get("result", {}).get("targetInfos", [])
    applied = 0
    alive = set()
    for info in infos:
        # Teams and the apps in its frames are web pages; teams-for-linux's own
        # windows (file://) keep their look
        if info.get("type") not in ("page", "iframe") or not info.get("url", "").startswith("https://"):
            continue
        target = info["targetId"]
        alive.add(target)
        session = sessions.get(target)
        if not session:
            attached = pipe.call("Target.attachToTarget", {"targetId": target, "flatten": True})
            session = (attached or {}).get("result", {}).get("sessionId")
            if not session:
                continue
            sessions[target] = session
        result = pipe.call("Runtime.evaluate", {"expression": inject(css), "returnByValue": True}, session=session)
        if result and result.get("result", {}).get("result", {}).get("value") is True:
            applied += 1
        elif result and "error" in result:
            sessions.pop(target, None)
    for gone in set(sessions) - alive:
        sessions.pop(gone, None)
    return applied


def socket_alive() -> bool:
    try:
        with socket.socket(socket.AF_UNIX, socket.SOCK_STREAM) as client:
            client.settimeout(2)
            client.connect(str(SOCKET))
            client.sendall(b"ping\n")
            return client.recv(16).startswith(b"pong")
    except OSError:
        return False


def launch(args: list[str]) -> int:
    if socket_alive():
        # Teams runs through launch already: it hands the arguments (a link) on
        os.execv(BINARY, [BINARY, *args])

    to_teams_r, to_teams_w = os.pipe()
    from_teams_r, from_teams_w = os.pipe()

    def child_fds():
        # Chromium reads on 3 and writes on 4. The pipes may sit on 3 and 4
        # already (and are close-on-exec), so they move above first
        reading = fcntl.fcntl(to_teams_r, fcntl.F_DUPFD_CLOEXEC, 10)
        writing = fcntl.fcntl(from_teams_w, fcntl.F_DUPFD_CLOEXEC, 10)
        for fd in (to_teams_r, to_teams_w, from_teams_r, from_teams_w):
            try:
                os.close(fd)
            except OSError:
                pass
        os.dup2(reading, 3, inheritable=True)
        os.dup2(writing, 4, inheritable=True)

    teams = subprocess.Popen(
        [BINARY, "--remote-debugging-pipe", *args],
        preexec_fn=child_fds,
        close_fds=False,
        start_new_session=True,
    )
    os.close(to_teams_r)
    os.close(from_teams_w)
    pipe = Pipe(to_teams_w, from_teams_r)
    sessions: dict[str, str] = {}

    SOCKET.unlink(missing_ok=True)
    server = socket.socket(socket.AF_UNIX, socket.SOCK_STREAM)
    old_umask = os.umask(0o177)
    try:
        server.bind(str(SOCKET))
    finally:
        os.umask(old_umask)
    os.chmod(SOCKET, 0o600)
    bound = SOCKET.stat().st_ino
    server.listen(4)

    def serve():
        while True:
            try:
                connection, _ = server.accept()
            except OSError:
                return
            with connection:
                try:
                    connection.settimeout(5)
                    word = connection.recv(16).strip()
                    if word == b"ping":
                        connection.sendall(b"pong\n")
                    elif word == b"apply":
                        connection.sendall(f"{apply_theme(pipe, sessions)}\n".encode())
                except OSError:
                    pass

    threading.Thread(target=serve, daemon=True).start()

    def stop(*_):
        teams.terminate()

    signal.signal(signal.SIGTERM, stop)
    signal.signal(signal.SIGINT, stop)
    try:
        code = teams.wait()
    finally:
        # only our own socket: a newer launch may have taken the name meanwhile
        try:
            if SOCKET.stat().st_ino == bound:
                SOCKET.unlink()
        except OSError:
            pass
        server.close()
    return code


def apply() -> int:
    try:
        with socket.socket(socket.AF_UNIX, socket.SOCK_STREAM) as client:
            client.settimeout(30)
            client.connect(str(SOCKET))
            client.sendall(b"apply\n")
            reply = client.recv(32).decode().strip()
    except OSError:
        print("no Teams started through teams_live.py")
        return 3
    print(f"applied in {reply} page(s)")
    return 0


def entry() -> str:
    system = Path("/usr/share/applications/teams-for-linux.desktop")
    try:
        lines = system.read_text(encoding="utf-8").splitlines()
    except OSError:
        lines = ["[Desktop Entry]", "Name=Teams for Linux", "Type=Application", "Icon=teams-for-linux",
                 "StartupWMClass=teams-for-linux", "Terminal=false",
                 "MimeType=x-scheme-handler/msteams;x-scheme-handler/web+msteams;", "Categories=Chat;Network;Office;"]
    exec_line = f"Exec=python3 {Path(__file__).resolve()} launch %U"
    lines = [exec_line if line.startswith("Exec=") else line for line in lines]
    if exec_line not in lines:
        lines.insert(1, exec_line)
    return "\n".join(lines) + "\n"


def install() -> int:
    APPS.mkdir(parents=True, exist_ok=True)
    text = entry()
    try:
        if DESKTOP.read_text(encoding="utf-8") == text:
            return 0
    except OSError:
        pass
    DESKTOP.write_text(text, encoding="utf-8")
    subprocess.run(["update-desktop-database", str(APPS)], capture_output=True)
    return 0


def remove() -> int:
    try:
        if "teams_live.py" in DESKTOP.read_text(encoding="utf-8"):
            DESKTOP.unlink()
            subprocess.run(["update-desktop-database", str(APPS)], capture_output=True)
    except OSError:
        pass
    return 0


def main() -> int:
    command = sys.argv[1] if len(sys.argv) > 1 else ""
    if command == "launch":
        return launch(sys.argv[2:])
    if command == "apply":
        return apply()
    if command == "install":
        return install()
    if command == "remove":
        return remove()
    print(__doc__.strip())
    return 2


if __name__ == "__main__":
    sys.exit(main())
