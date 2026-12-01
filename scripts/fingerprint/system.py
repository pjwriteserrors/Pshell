#!/usr/bin/env python3
"""Root side of the fingerprint page, run through pkexec by fingerprint.py.

  system.py pam [--tries N] [--timeout S] sudo=on su=off sddm=on …
  system.py wake on|off

pam: puts `auth sufficient pam_fprintd.so` (with max-tries/timeout) at the top
of a service's auth lines, or takes it out. Only that one plain line is ever
touched: a file where pam_fprintd stands in another form (sddm's own stack)
is left alone. The first change of a day keeps `<file>.bak-pshell-<date>`.
polkit-1 lives in /usr/lib/pam.d: it is copied to /etc/pam.d to be changed,
and the copy goes again once it says the same as the vendor's.

sddm (the login screen) gets its own stack instead, from
system/install-fingerprint-auth.sh: an empty password is the finger only
(failures not counted by faillock), a typed password skips the sensor, and the
Pshell greeter keeps the sensor listening. Off takes those lines out again and
switches the greeter's fingerprint off; tries and waiting time do not apply.

wake: a udev rule so a touch on the reader wakes the PC from sleep, set at
once as well.
"""

import datetime
import os
import re
import shutil
import subprocess
import sys
from pathlib import Path

ETC = Path("/etc/pam.d")
VENDOR = Path("/usr/lib/pam.d")
SERVICES = {"sudo": ["sudo"], "polkit-1": ["polkit-1"], "swaylock": ["swaylock"], "su": ["su", "su-l"], "login": ["login"]}
SIMPLE = re.compile(r"^\s*auth\s+sufficient\s+pam_fprintd\.so(\s.*)?$")
ANY = re.compile(r"^\s*[^#].*pam_fprintd\.so")
RULE = Path("/etc/udev/rules.d/70-pshell-fingerprint.rules")
HWDB = [Path("/usr/lib/udev/hwdb.d/60-autosuspend-libfprint-2.hwdb"), Path("/etc/udev/hwdb.d/60-autosuspend-libfprint-2.hwdb")]
REPO = Path(os.path.realpath(__file__)).parents[2]
SDDM_PAM = ETC / "sddm"
SDDM_HELPER = "pam-empty-authtok"
SDDM_THEME = Path("/usr/share/sddm/themes/pshell/theme.conf")


def readers():
    """Every reader libfprint knows (its hwdb) – the ELAN as a fallback."""
    ids = set()
    for path in HWDB:
        try:
            ids |= {(m.group(1).lower(), m.group(2).lower())
                    for m in re.finditer(r"^usb:v([0-9A-Fa-f]{4})p([0-9A-Fa-f]{4})\*", path.read_text(), re.M)}
        except OSError:
            pass
    return ids or {("04f3", "0c5e")}


def fail(msg, code=1):
    print(msg, file=sys.stderr)
    sys.exit(code)


def write(path, text):
    tmp = path.with_name(f".{path.name}.pshell-tmp")
    tmp.write_text(text)
    os.chmod(tmp, 0o644)
    os.replace(tmp, path)


def backup(path):
    bak = path.with_name(f"{path.name}.bak-pshell-{datetime.date.today():%Y%m%d}")
    if path.exists() and not bak.exists():
        shutil.copy2(path, bak)


def set_service(name, on, tries, timeout):
    path = ETC / name
    vendor = VENDOR / name
    fresh = False
    if not path.exists():
        if not on:
            return
        if not vendor.exists():
            fail(f"{name}: no PAM file")
        shutil.copy2(vendor, path)
        fresh = True
    lines = path.read_text().splitlines()
    others = [ln for ln in lines if ANY.match(ln) and not SIMPLE.match(ln)]
    if others:
        fail(f"{name}: pam_fprintd is set up by hand there, left as it is", 3)
    kept = [ln for ln in lines if not SIMPLE.match(ln)]
    if on:
        opts = []
        if tries:
            opts.append(f"max-tries={int(tries)}")
        if timeout:
            opts.append(f"timeout={int(timeout)}")
        line = "auth       sufficient   pam_fprintd.so" + "".join(f" {o}" for o in opts)
        # first of the auth lines – after pam_rootok, so root is never asked for a finger
        at = next((i for i, ln in enumerate(kept) if re.match(r"^\s*-?auth\s", ln) and "pam_rootok" not in ln), len(kept))
        kept.insert(at, line)
    text = "\n".join(kept) + "\n"
    if text == path.read_text():
        return
    if name == "polkit-1" and vendor.exists() and text == vendor.read_text():
        path.unlink()
        return
    if not fresh:
        backup(path)
    write(path, text)


def pam(args):
    tries = timeout = None
    todo = []
    it = iter(args)
    for a in it:
        if a == "--tries":
            tries = int(next(it))
        elif a == "--timeout":
            timeout = int(next(it))
        elif "=" in a:
            sid, state = a.split("=", 1)
            if (sid not in SERVICES and sid != "sddm") or state not in ("on", "off"):
                fail(f"unknown: {a}")
            todo.append((sid, state == "on"))
        else:
            fail(f"unknown: {a}")
    if tries is not None and not 1 <= tries <= 20:
        fail("tries: 1–20")
    if timeout is not None and not 5 <= timeout <= 300:
        fail("timeout: 5–300 s")
    for sid, on in todo:
        if sid == "sddm":
            set_sddm(on)
            continue
        for name in SERVICES[sid]:
            set_service(name, on, tries, timeout)


def set_sddm(on):
    if on:
        script = REPO / "system" / "install-fingerprint-auth.sh"
        r = subprocess.run(["bash", str(script)], capture_output=True, text=True)
        if r.returncode != 0:
            fail((r.stderr.strip().splitlines() or ["install-fingerprint-auth.sh failed"])[-1])
        return
    if not SDDM_PAM.exists():
        return
    text = SDDM_PAM.read_text()
    lines = text.splitlines()
    kept = [ln for ln in lines if SDDM_HELPER not in ln and not ANY.match(ln)
            and not ln.startswith("# empty password: fingerprint only")
            and not ln.startswith("# by faillock); typed password: skip the sensor")]
    if not any(re.match(r"^\s*auth\s+include\s+system-login", ln) for ln in kept):
        fail("sddm: no `auth include system-login` left – not touched", 3)
    new = "\n".join(kept) + "\n"
    if new != text:
        backup(SDDM_PAM)
        write(SDDM_PAM, new)
    if SDDM_THEME.exists():
        conf = [ln for ln in SDDM_THEME.read_text().splitlines() if not re.match(r"^fingerprint(Loop)?=", ln)]
        write(SDDM_THEME, "\n".join(conf + ["fingerprint=false", "fingerprintLoop=false"]) + "\n")


def wake(state):
    if state not in ("on", "off"):
        fail("wake on|off")
    on = state == "on"
    known = readers()
    present = []
    for dev in Path("/sys/bus/usb/devices").iterdir():
        try:
            ids = ((dev / "idVendor").read_text().strip(), (dev / "idProduct").read_text().strip())
        except OSError:
            continue
        if ids in known:
            present.append((dev, ids))
    if on and not present:
        fail("no fingerprint reader")
    if on:
        RULE.write_text("# Pshell fingerprint page: a touch on the reader wakes the PC.\n" + "".join(
            f'ACTION=="add", SUBSYSTEM=="usb", ATTR{{idVendor}}=="{v}", ATTR{{idProduct}}=="{p}", ATTR{{power/wakeup}}="enabled"\n'
            for v, p in sorted({ids for _, ids in present})))
        os.chmod(RULE, 0o644)
    elif RULE.exists():
        RULE.unlink()
    for dev, _ in present:
        if (dev / "power/wakeup").exists():
            (dev / "power/wakeup").write_text("enabled" if on else "disabled")


def main():
    if os.geteuid() != 0:
        fail("must run as root")
    if sys.argv[1:2] == ["pam"]:
        pam(sys.argv[2:])
    elif sys.argv[1:2] == ["wake"] and len(sys.argv) == 3:
        wake(sys.argv[2])
    else:
        fail(__doc__)


if __name__ == "__main__":
    main()
