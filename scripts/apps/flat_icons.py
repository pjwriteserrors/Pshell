#!/usr/bin/env python3
"""Flat launcher icons (redesign 2026-12-14, docs/mockups/redesign/icons.html):
each app's ic_launcher_foreground.xml keeps its glyph, but gradients become
one colour and the colours become shades of the app's accent; the tile
(@color/tile) becomes a dark tone of the accent. The monochrome icon stays.
Run again after changing a glyph; it only rewrites colours."""
import os, re, sys

ROOT = os.path.join(os.path.dirname(os.path.abspath(__file__)), "../../mobile")
ACCENT = {  # kit.css "wall" values for the palette roles, fixed colours as in lib/ui Accent.kt
    "core": "#ff9971", "remote": "#86b1ff", "streams": "#ff7a7a", "calendar": "#7ec8ff", "music": "#ef99dc",
    "rhymes": "#f2b880", "nas": "#6cc4b8", "files": "#ffc671", "messages": "#8fa8ff", "work": "#c8d86a",
    "smarthome": "#ffd166", "expenses": "#46c9a6", "system": "#29dee6", "health": "#9be36b", "games": "#8b7bff",
    "words": "#a0b4c8", "chat": "#e8b98a", "mind": "#c4a7ff",
}

def rgb(c): c = c.lstrip("#")[-6:]; return [int(c[i:i + 2], 16) for i in (0, 2, 4)]
def hexc(v): return "#" + "".join(f"{max(0, min(255, round(x))):02X}" for x in v)
def mix(a, b, t): return hexc([x + (y - x) * t for x, y in zip(rgb(a), rgb(b))])

def flatten(xml, accent):
    # a gradient attribute becomes the plain colour of its start
    xml = re.sub(r'<aapt:attr name="android:(strokeColor|fillColor)">\s*<gradient[^>]*android:startColor="(#[0-9A-Fa-f]+)"[^>]*/>\s*</aapt:attr>',
                 lambda m: f'<!--flat:{m.group(1)}:{m.group(2)}-->', xml)
    xml = re.sub(r'(<path[^>]*?)(/?)>\s*<!--flat:(\w+):(#[0-9A-Fa-f]+)-->\s*</path>', lambda m: f'{m.group(1)} android:{m.group(3)}="{m.group(4)}" />', xml)
    seen = []
    for c in re.findall(r'android:(?:fill|stroke)Color="(#[0-9A-Fa-f]{6,8})"', xml):
        if c.upper()[-6:] not in seen: seen.append(c.upper()[-6:])
    shades = [accent, mix(accent, "#ffffff", .55), "#F6EEE8", mix(accent, "#ffffff", .3)]
    xml = re.sub(r'android:(fill|stroke)Color="(#[0-9A-Fa-f]{6,8})"',
                 lambda m: f'android:{m.group(1)}Color="{shades[seen.index(m.group(2).upper()[-6:]) % len(shades)]}"', xml)
    if 'aapt:attr' not in xml: xml = xml.replace(' xmlns:aapt="http://schemas.android.com/aapt"', '')
    return xml

for name, accent in ACCENT.items():
    module = "core" if name == "core" else f"apps/{name}"
    res = os.path.join(ROOT, module, "src/main/res")
    fg = os.path.join(res, "drawable/ic_launcher_foreground.xml")
    xml = open(fg).read()
    out = flatten(xml, accent)
    if "gradient" in out: sys.exit(f"{fg}: a gradient is left")
    open(fg, "w").write(out)
    tile = mix("#15110F", accent, .2)
    for f in os.listdir(os.path.join(res, "values")):
        p = os.path.join(res, "values", f)
        s = open(p).read()
        t = re.sub(r'(<color name="tile">)#[0-9A-Fa-f]+(</color>)', rf'\g<1>{tile}\g<2>', s)
        if t != s: open(p, "w").write(t)
    print(name, accent, "tile", tile)
