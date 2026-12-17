#!/usr/bin/env python3
"""Every tr()/trn() text of a module has its German entry: check-lang.py apps/mind [more modules].
The German tables are the `mapOf("…" to "…")` entries in the module's German.kt and lib/ui's LangShared.kt."""
import re, sys, pathlib

root = pathlib.Path(__file__).resolve().parent
STR = r'"((?:[^"\\]|\\.)*)"'
def table(path):
    text = path.read_text() if path.exists() else ""
    return dict(re.findall(STR + r'\s+to\s+' + STR, text))

shared = table(root / "lib/ui/src/main/kotlin/dev/pshell/lib/ui/LangShared.kt")
bad = 0
for module in sys.argv[1:] or ["."]:
    base = root / module
    files = [p for p in base.rglob("*.kt") if "/build/" not in str(p) and "/test/" not in str(p)]
    german = {}
    for p in files:
        if p.name in ("German.kt", "LangShared.kt"):
            german.update(table(p))
    keys = set()
    for p in files:
        if p.name in ("German.kt", "LangShared.kt"):
            continue
        s = p.read_text()
        for m in re.finditer(r'\btr\(\s*' + STR, s):
            keys.add((m.group(1), p.name))
        for m in re.finditer(r'\btrn\([^,]+,\s*' + STR + r'\s*,\s*' + STR, s):
            keys.add((m.group(1), p.name)); keys.add((m.group(2), p.name))
    missing = sorted({k for k, f in keys if k not in german and k not in shared})
    templ = sorted({k for k, f in keys if "$" in k.replace("\\$", "")})
    unused = sorted(set(german) - {k for k, f in keys})
    print(f"{module}: {len({k for k, f in keys})} texts, {len(german)} German, {len(missing)} missing, {len(templ)} with $templates, {len(unused)} unused")
    for k in missing: print("  missing:", k)
    for k in templ: print("  template (use %s/%d):", k)
    bad += len(missing) + len(templ)
sys.exit(1 if bad else 0)
