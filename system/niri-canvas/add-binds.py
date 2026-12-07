#!/usr/bin/env python3
"""Runs before the niri-canvas fork starts (niri.service drop-in canvas.conf):
adds Mod+Z = toggle-canvas to keybinds.kdl once. Upstream niri rejects that
action, so it is only written when the fork is about to start. Leaves the
file alone when a canvas bind is already there or Mod+Z is taken."""
import os
import re

path = os.path.realpath(os.path.expanduser("~/.config/niri/keybinds.kdl"))
text = open(path).read()
if "toggle-canvas" in text or re.search(r"^\s*Mod\+Z[\s{]", text, re.M | re.I):
    raise SystemExit(0)
end = text.rindex("}")
text = text[:end] + '    Mod+Z hotkey-overlay-title="Canvas" { toggle-canvas; }\n' + text[end:]
temp = path + ".canvas-tmp"
with open(temp, "w") as out:
    out.write(text)
os.replace(temp, path)
