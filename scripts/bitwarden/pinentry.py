#!/usr/bin/env python3
"""rbw's pinentry (docs/bitwarden.md): the master password comes from the
shell (vault.py: a finger, or typed in the shell's prompt). Without the
shell it hands the whole conversation to the system's pinentry, so rbw in a
terminal keeps working.

The Assuan protocol as far as rbw uses it: SETTITLE, SETDESC, SETPROMPT,
SETERROR, GETPIN, BYE."""

import json
import os
import shutil
import socket
import subprocess
import sys
from pathlib import Path

RUNTIME = Path(os.environ.get("PSHELL_RUNTIME_DIR") or f"{os.environ.get('XDG_RUNTIME_DIR') or '/tmp'}/pshell")
SOCKET = RUNTIME / "vault.sock"
CANCELLED = "ERR 83886179 Operation cancelled"


def decode(text):
    out, i = [], 0
    while i < len(text):
        if text[i] == "%" and i + 2 < len(text) + 1:
            try:
                out.append(chr(int(text[i + 1:i + 3], 16)))
                i += 3
                continue
            except ValueError:
                pass
        out.append(text[i])
        i += 1
    return "".join(out)


def encode(text):
    return text.replace("%", "%25").replace("\r", "%0D").replace("\n", "%0A")


def ask_shell(desc, prompt, error):
    try:
        with socket.socket(socket.AF_UNIX, socket.SOCK_STREAM) as sock:
            sock.connect(str(SOCKET))
            sock.sendall((json.dumps({"rid": 1, "op": "pin", "desc": desc, "prompt": prompt, "error": error}) + "\n").encode())
            buffer = b""
            while True:
                chunk = sock.recv(1 << 16)
                if not chunk:
                    return {"fallback": True}
                buffer += chunk
                while b"\n" in buffer:
                    line, buffer = buffer.split(b"\n", 1)
                    reply = json.loads(line)
                    if reply.get("rid") == 1:
                        return reply.get("data") or {"cancel": True} if reply.get("ok") else {"cancel": True}
    except (OSError, ValueError):
        return {"fallback": True}


def system_pinentry(said):
    """The system's pinentry, told what rbw said so far; its answer to GETPIN.
    The first one that starts (Arch's `pinentry` picks by the session)."""
    for name in ("pinentry", "pinentry-gnome3", "pinentry-qt", "pinentry-curses"):
        program = shutil.which(name)
        if not program:
            continue
        try:
            answer = converse(program, said)
        except (OSError, subprocess.SubprocessError):
            answer = None
        if answer:
            return answer
    return None


def converse(program, said):
    proc = subprocess.Popen([program], stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=subprocess.DEVNULL, text=True)
    try:
        if not proc.stdout.readline().startswith("OK"):
            return None
        answer = []
        for line in said + ["GETPIN"]:
            proc.stdin.write(line + "\n")
            proc.stdin.flush()
            answer = []
            while True:
                got = proc.stdout.readline()
                if not got:
                    return None
                got = got.rstrip("\n")
                answer.append(got)
                if got.startswith(("OK", "ERR")):
                    break
        proc.stdin.write("BYE\n")
        proc.stdin.flush()
        return answer
    finally:
        try:
            proc.wait(timeout=5)
        except subprocess.SubprocessError:
            proc.kill()


def main():
    out = sys.stdout
    out.write("OK Pleased to meet you\n")
    out.flush()
    said = []
    fields = {"desc": "", "prompt": "", "error": ""}
    for raw in sys.stdin:
        line = raw.rstrip("\n")
        command, _, rest = line.partition(" ")
        command = command.upper()
        if command in ("SETDESC", "SETPROMPT", "SETERROR", "SETTITLE"):
            fields[command[3:].lower()] = decode(rest)
            said.append(line)
            out.write("OK\n")
        elif command == "GETPIN":
            reply = ask_shell(fields["desc"], fields["prompt"], fields["error"])
            fields["error"] = ""
            if "pin" in reply:
                out.write(f"D {encode(str(reply['pin']))}\nOK\n")
            elif reply.get("fallback"):
                answer = system_pinentry(said)
                out.write("\n".join(answer) + "\n" if answer else CANCELLED + "\n")
            else:
                out.write(CANCELLED + "\n")
            said = [entry for entry in said if not entry.upper().startswith("SETERROR")]
        elif command == "BYE":
            out.write("OK closing connection\n")
            out.flush()
            return 0
        else:
            out.write("OK\n")
        out.flush()
    return 0


if __name__ == "__main__":
    sys.exit(main())
