#!/usr/bin/env python3
"""A printable sheet of spool labels (the Filament page's "Label"): one
label per spool with a QR code of `pshell:spool:<id>` – the phone's Smart
Home app scans exactly this – and its name, material, brand, colour.

    labels.py OUT.html '[{id, name, material, brand, colour, net}, …]'

Writes OUT.html (offline, no scripts, sized for 62 mm labels and A4 alike)
and opens it with xdg-open; the browser prints it. QR codes by qrencode.
"""
import html
import json
import re
import subprocess
import sys
from pathlib import Path

COLOUR = re.compile(r"^#[0-9a-fA-F]{6}$")


def qr(text):
    """The QR code as inline SVG, or "" without qrencode."""
    try:
        made = subprocess.run(["qrencode", "-t", "SVG", "-m", "1", "-l", "M", "-o", "-", text],
                              capture_output=True, check=True, timeout=10).stdout.decode()
    except (OSError, subprocess.SubprocessError):
        return ""
    start = made.find("<svg")
    return made[start:] if start >= 0 else ""


def label(spool):
    ident = str(spool.get("id") or "")
    colour = str(spool.get("colour") or "#808080")
    if not COLOUR.match(colour):
        colour = "#808080"
    name = html.escape(str(spool.get("name") or spool.get("material") or "Spool"))
    lines = " · ".join(html.escape(str(part)) for part in (spool.get("material"), spool.get("brand")) if part)
    net = spool.get("net")
    weight = f"{round(float(net))} g · " if isinstance(net, (int, float)) and net > 0 else ""
    return f"""<div class="label">
  <div class="qr">{qr("pshell:spool:" + ident)}</div>
  <div class="text">
    <div class="name"><span class="dot" style="background:{colour}"></span>{name}</div>
    <div class="sub">{lines}</div>
    <div class="sub">{weight}{colour.lower()}</div>
    <div class="id">{html.escape(ident)}</div>
  </div>
</div>"""


def main():
    out = Path(sys.argv[1]).expanduser()
    spools = [s for s in json.loads(sys.argv[2]) if isinstance(s, dict) and s.get("id")]
    if not spools:
        return 1
    page = f"""<!doctype html>
<html lang="en"><head><meta charset="utf-8"><title>Spool labels</title>
<style>
  @page {{ margin: 8mm; }}
  body {{ font-family: system-ui, sans-serif; margin: 0; color: #111; background: #fff; }}
  .sheet {{ display: flex; flex-wrap: wrap; gap: 4mm; padding: 4mm; }}
  .label {{ width: 62mm; height: 29mm; box-sizing: border-box; border: 0.3mm dashed #bbb; border-radius: 2mm;
            padding: 2mm; display: flex; gap: 2.5mm; align-items: center; break-inside: avoid; }}
  .qr svg {{ width: 24mm; height: 24mm; display: block; }}
  .text {{ min-width: 0; }}
  .name {{ font-weight: 700; font-size: 11pt; display: flex; align-items: center; gap: 1.5mm; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }}
  .dot {{ width: 3.5mm; height: 3.5mm; border-radius: 50%; border: 0.2mm solid #0004; flex: none; }}
  .sub {{ font-size: 8pt; color: #444; white-space: nowrap; overflow: hidden; text-overflow: ellipsis; }}
  .id {{ font-size: 6.5pt; color: #888; font-family: monospace; margin-top: 1mm; }}
</style></head>
<body><div class="sheet">
{"".join(label(s) for s in spools)}
</div></body></html>
"""
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(page)
    subprocess.Popen(["xdg-open", str(out)], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    return 0


if __name__ == "__main__":
    sys.exit(main())
