#!/usr/bin/env python3
"""The Health app's exercise library from free-exercise-db (Unlicense,
github.com/yuhonas/free-exercise-db): every exercise without images, the
instructions cut short. Run with -I, the download is untrusted data.

    python3 -I exercises.py <exercises.json> <out.json>

The out file is mobile/apps/health/src/main/assets/exercises.json
(dev.pshell.health.train.Library reads it).
"""
import json
import re
import sys

TEXT = 280
KEEP = {"category", "level", "equipment", "force", "mechanic"}


def clean(value, size=120):
	if not isinstance(value, str):
		return None
	value = re.sub(r"\s+", " ", value).strip()
	return value[:size] or None


def short(steps):
	"""The first steps up to about TEXT characters, whole sentences."""
	out = ""
	for step in steps if isinstance(steps, list) else []:
		step = clean(step, 1000)
		if not step:
			continue
		for sentence in re.split(r"(?<=[.!?])\s+", step):
			if len(out) + len(sentence) + 1 > TEXT:
				return out or sentence[:TEXT]
			out = (out + " " + sentence).strip()
	return out


def muscles(value):
	return [m for m in (clean(x, 40) for x in value or []) if m] if isinstance(value, list) else []


def main(src, dst):
	with open(src, encoding="utf-8") as f:
		data = json.load(f)
	out = []
	seen = set()
	for item in data:
		if not isinstance(item, dict):
			continue
		ident = clean(item.get("id"), 80)
		name = clean(item.get("name"))
		if not ident or not name or ident in seen or not re.fullmatch(r"[A-Za-z0-9_\-]+", ident):
			continue
		seen.add(ident)
		row = {"id": ident, "name": name}
		for key in sorted(KEEP):
			value = clean(item.get(key), 40)
			if value:
				row[key] = value
		row["primary"] = muscles(item.get("primaryMuscles"))
		row["secondary"] = muscles(item.get("secondaryMuscles"))
		text = short(item.get("instructions"))
		if text:
			row["how"] = text
		out.append(row)
	out.sort(key=lambda r: r["id"])
	with open(dst, "w", encoding="utf-8") as f:
		json.dump(out, f, ensure_ascii=False, separators=(",", ":"))
		f.write("\n")
	print(f"{len(out)} exercises -> {dst}")


if __name__ == "__main__":
	main(sys.argv[1], sys.argv[2])
