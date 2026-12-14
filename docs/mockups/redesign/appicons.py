#!/usr/bin/env python3
# Converts the apps' launcher vectors (res/drawable/ic_launcher_{foreground,monochrome}.xml) into appicons.js for the mockups.
import json, os, re, xml.etree.ElementTree as ET
A = "{http://schemas.android.com/apk/res/android}"
root = os.path.abspath(os.path.join(os.path.dirname(__file__), "../../../mobile"))
apps = {"netcore": "core"} | {n: f"apps/{n}" for n in sorted(os.listdir(os.path.join(root, "apps")))}

def color(c):
    c = c.strip()
    if len(c) == 9: return "#" + c[3:], int(c[1:3], 16) / 255
    return c, 1.0

def convert(path, gid):
    tree = ET.parse(path).getroot()
    vb = f'0 0 {tree.get(A+"viewportWidth")} {tree.get(A+"viewportHeight")}'
    defs, body, n = [], [], 0
    def walk(node, out):
        nonlocal n
        for el in node:
            tag = el.tag
            if tag == "group":
                tr = []
                if el.get(A+"translateX") or el.get(A+"translateY"): tr.append(f'translate({el.get(A+"translateX","0")} {el.get(A+"translateY","0")})')
                if el.get(A+"scaleX") or el.get(A+"scaleY"): tr.append(f'scale({el.get(A+"scaleX","1")} {el.get(A+"scaleY","1")})')
                inner = []; walk(el, inner); out.append(f'<g transform="{" ".join(tr)}">' + "".join(inner) + "</g>"); continue
            if tag != "path": continue
            at = {"d": el.get(A+"pathData")}
            fill, stroke = el.get(A+"fillColor"), el.get(A+"strokeColor")
            for attr in el.findall("{http://schemas.android.com/aapt}attr"):
                g = attr.find("gradient"); n += 1; gname = f"{gid}{n}"
                stops = f'<stop offset="0" stop-color="{color(g.get(A+"startColor"))[0]}"/><stop offset="1" stop-color="{color(g.get(A+"endColor"))[0]}"/>'
                defs.append(f'<linearGradient id="{gname}" gradientUnits="userSpaceOnUse" x1="{g.get(A+"startX")}" y1="{g.get(A+"startY")}" x2="{g.get(A+"endX")}" y2="{g.get(A+"endY")}">{stops}</linearGradient>')
                if attr.get("name") == "android:strokeColor": stroke = f"url(#{gname})"
                else: fill = f"url(#{gname})"
            if fill and not fill.startswith("url"): fill, a = color(fill); at["fill-opacity"] = a if a < 1 else None
            at["fill"] = fill or "none"
            if el.get(A+"fillAlpha"): at["fill-opacity"] = el.get(A+"fillAlpha")
            if stroke:
                if not stroke.startswith("url"): stroke = color(stroke)[0]
                at.update({"stroke": stroke, "stroke-width": el.get(A+"strokeWidth", "1"), "stroke-linecap": el.get(A+"strokeLineCap"), "stroke-linejoin": el.get(A+"strokeLineJoin")})
            if el.get(A+"fillType") == "evenOdd": at["fill-rule"] = "evenodd"
            out.append("<path " + " ".join(f'{k}="{v}"' for k, v in at.items() if v is not None) + "/>")
    walk(tree, body)
    return vb, "<defs>" + "".join(defs) + "</defs>" + "".join(body)

out = {}
for name, d in apps.items():
    res = os.path.join(root, d, "src/main/res")
    fg = convert(os.path.join(res, "drawable/ic_launcher_foreground.xml"), f"g{name}")
    mono = convert(os.path.join(res, "drawable/ic_launcher_monochrome.xml"), f"m{name}")
    values = "".join(open(os.path.join(res, "values", f)).read() for f in os.listdir(os.path.join(res, "values")) if f.endswith(".xml"))
    tile = re.search(r'name="tile">([^<]+)<', values)
    out[name] = {"vb": fg[0], "fg": fg[1], "mono": mono[1], "tile": tile.group(1) if tile else "#1b1714"}
open(os.path.join(os.path.dirname(__file__), "appicons.js"), "w").write("window.APPICONS=" + json.dumps(out) + ";\n")
print(len(out), "icons")
