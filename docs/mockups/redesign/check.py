#!/usr/bin/env python3
# usage: python3 check.py file.html ...  -> lists icon names missing from the symbols font
import re, json, sys
g = json.loads(open(__file__.replace("check.py", "icons.js")).read()[len("window.GLYPHS="):-2])
for f in sys.argv[1:]:
    names = set(re.findall(r'data-i="([^"]+)"', open(f).read()))
    miss = sorted(n for n in names if n not in g)
    print(f, "OK" if not miss else "MISSING: " + ", ".join(miss))
