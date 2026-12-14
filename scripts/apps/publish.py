#!/usr/bin/env python3
"""Puts the phone apps this PC built into pcore's app store
(docs/mobile-apps.md › netcore › App Store), so netcore installs and updates
them. mobile/build.sh runs it after every build that made APKs.

    publish.py [--all] [--dry-run] [module ...]   e.g. apps/health core

Each module's newest debug APK (build/outputs/apk/debug, its
output-metadata.json for the package and versionCode) goes up once per
source (see `source`): a rebuild of the same code is not sent again. What
was sent is remembered in ~/.cache/pshell/apps-published.json. The name is the
app's `app_name`, the notes the last commits of the module, the cert the
signing certificate (pcore refuses a build signed with another key). The
old all-in-one app (dev.pshell.app) is not published. pcore and the device
token come from nas.json, as for the sync daemon.
"""
import glob
import hashlib
import json
import os
import re
import subprocess
import sys
import urllib.error
import urllib.parse
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.abspath(os.path.join(HERE, "..", ".."))
MOBILE = os.path.join(ROOT, "mobile")
sys.path.insert(0, os.path.join(HERE, "..", "nas"))
CACHE = os.path.expanduser("~/.cache/pshell/apps-published.json")
UA = "pshell-apps/1"
SKIP = {"dev.pshell.app"}


def modules():
    out = ["core"]
    apps = os.path.join(MOBILE, "apps")
    out += sorted(f"apps/{name}" for name in os.listdir(apps) if os.path.isfile(os.path.join(apps, name, "build.gradle.kts")))
    return out


def built(module):
    folder = os.path.join(MOBILE, module, "build", "outputs", "apk", "debug")
    try:
        with open(os.path.join(folder, "output-metadata.json")) as handle:
            meta = json.load(handle)
    except (OSError, ValueError):
        return None
    element = (meta.get("elements") or [{}])[0]
    apk = os.path.join(folder, element.get("outputFile", ""))
    if not os.path.isfile(apk) or meta.get("applicationId") in SKIP:
        return None
    return {"package": meta["applicationId"], "code": int(element["versionCode"]), "version": str(element.get("versionName") or ""), "apk": apk}


def label(module):
    try:
        with open(os.path.join(MOBILE, module, "src", "main", "res", "values", "strings.xml")) as handle:
            m = re.search(r'<string name="app_name">([^<]+)</string>', handle.read())
            return m.group(1).strip() if m else ""
    except OSError:
        return ""


def keytool():
    for home in (os.environ.get("JAVA_HOME"), os.path.expanduser("~/.local/jdk-21"), "/usr/lib/jvm/java-21-openjdk", "/usr/lib/jvm/java-17-openjdk", "/usr/lib/jvm/default"):
        if home and os.path.isfile(os.path.join(home, "bin", "keytool")):
            return os.path.join(home, "bin", "keytool")
    return "keytool"


def apksigner():
    sdk = os.environ.get("ANDROID_HOME") or os.path.expanduser("~/Android/Sdk")
    tools = sorted(glob.glob(os.path.join(sdk, "build-tools", "*", "apksigner")))
    return tools[-1] if tools else None


def cert(apk):
    """The signing certificate's SHA-256 (apksigner: the APKs are v2-signed only, keytool reads v1)."""
    tool = apksigner()
    if not tool:
        return ""
    java = os.path.dirname(keytool())
    env = dict(os.environ, PATH=java + os.pathsep + os.environ.get("PATH", "")) if os.path.isabs(java) else None
    try:
        out = subprocess.run([tool, "verify", "--print-certs", apk], capture_output=True, text=True, timeout=120, env=env).stdout
    except (OSError, subprocess.TimeoutExpired):
        return ""
    m = re.search(r"certificate SHA-256 digest:\s*([0-9a-f]+)", out)
    return m.group(1) if m else ""


def notes(module):
    try:
        out = subprocess.run(["git", "-C", ROOT, "log", "-n", "20", "--format=%ct%x09%s", "--", f"mobile/{module}"],
                             capture_output=True, text=True, timeout=30).stdout
    except (OSError, subprocess.TimeoutExpired):
        return []
    result = []
    for line in out.splitlines():
        at, _, text = line.partition("\t")
        if at.isdigit():
            result.append({"at": int(at), "text": text[:200]})
    return result


def source(module):
    """What the build was made from: a hash of the module's and the libs' git
    trees plus whatever is not committed there, the time of
    the last commit touching them, and whether something was not committed.
    Two builds of the same source are the same version, whatever their
    versionCode."""
    paths = [f"mobile/{module}", "mobile/lib"]
    def git(*args):
        try:
            return subprocess.run(["git", "-C", ROOT, *args], capture_output=True, text=True, timeout=60).stdout
        except (OSError, subprocess.TimeoutExpired):
            return ""
    digest = hashlib.sha256()
    for path in paths:
        digest.update((path + "=" + git("rev-parse", f"HEAD:{path}").strip() + "\n").encode())
    diff = git("diff", "HEAD", "--", *paths)
    digest.update(diff.encode())
    untracked = [f for f in git("ls-files", "--others", "--exclude-standard", "--", *paths).splitlines() if "/build/" not in f]
    for name in sorted(untracked):
        digest.update(name.encode())
        try:
            with open(os.path.join(ROOT, name), "rb") as handle:
                digest.update(hashlib.sha256(handle.read()).digest())
        except OSError:
            pass
    at = git("log", "-1", "--format=%ct", "--", *paths).strip()
    return digest.hexdigest()[:32], int(at) if at.isdigit() else 0, bool(diff.strip() or untracked)


def sha256(path):
    digest = hashlib.sha256()
    with open(path, "rb") as handle:
        for chunk in iter(lambda: handle.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def remote():
    import config
    import core
    data = config.load()
    if not data.get("token"):
        return [], ""
    bases = list(dict.fromkeys(core.url_for(address, data) for address in config.addresses(data).values()))
    return [b.rstrip("/") for b in bases if b], data["token"]


def pick(bases):
    for base in bases:
        try:
            with urllib.request.urlopen(urllib.request.Request(base + "/api/health", headers={"User-Agent": UA}), timeout=3):
                return base
        except (OSError, urllib.error.URLError):
            continue
    return None


def upload(base, token, info, module):
    query = urllib.parse.urlencode({
        "code": info["code"], "version": info["version"], "name": label(module) or info["package"].rsplit(".", 1)[-1],
        "cert": info["cert"], "sha256": info["sha256"], "notes": json.dumps(notes(module)),
        "source": info["source"], "source_at": info["source_at"], "dirty": "1" if info["dirty"] else "0",
    })
    size = os.path.getsize(info["apk"])
    with open(info["apk"], "rb") as body:
        request = urllib.request.Request(f"{base}/api/apps/{info['package']}?{query}", data=body, method="POST", headers={
            "Authorization": f"Bearer {token}", "User-Agent": UA, "X-Pshell": "1",
            "Content-Type": "application/octet-stream", "Content-Length": str(size)})
        with urllib.request.urlopen(request, timeout=600) as response:
            return json.loads(response.read() or b"{}")


def main(argv):
    everything = "--all" in argv
    dry = "--dry-run" in argv
    wanted = [a.strip("/") for a in argv if not a.startswith("--")] or modules()
    try:
        with open(CACHE) as handle:
            sent = json.load(handle)
    except (OSError, ValueError):
        sent = {}
    todo = []
    for module in wanted:
        info = built(module)
        if not info:
            continue
        info["sha256"] = sha256(info["apk"])
        info["source"], info["source_at"], info["dirty"] = source(module)
        # the same source again (only rebuilt) is no new version: not sent
        if not everything and sent.get(info["package"]) in (info["sha256"], info["source"]):
            continue
        info["cert"] = cert(info["apk"])
        todo.append((module, info))
    if not todo:
        return 0
    if dry:
        for module, info in todo:
            print(f"would publish {info['package']} build {info['code']} ({info['version']})")
        return 0
    bases, token = remote()
    base = pick(bases) if token else None
    if not base:
        print("apps: pcore not reached, nothing published", file=sys.stderr)
        return 0
    failed = 0
    for module, info in todo:
        try:
            answer = upload(base, token, info, module)
            sent[info["package"]] = info["source"]
            print(f"apps: {info['package']} build {info['code']} " + ("published" if answer.get("fresh") else "already there"))
        except urllib.error.HTTPError as error:
            failed += 1
            try:
                detail = json.loads(error.read() or b"{}").get("error", "")
            except ValueError:
                detail = ""
            print(f"apps: {info['package']}: {error.code} {detail}", file=sys.stderr)
        except (OSError, urllib.error.URLError) as error:
            failed += 1
            print(f"apps: {info['package']}: {error}", file=sys.stderr)
    os.makedirs(os.path.dirname(CACHE), exist_ok=True)
    with open(CACHE + ".tmp", "w") as handle:
        json.dump(sent, handle)
    os.replace(CACHE + ".tmp", CACHE)
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
