#!/usr/bin/env python3
"""The Health app's exercise library from free-exercise-db (Unlicense,
github.com/yuhonas/free-exercise-db): every exercise without images, the
instructions as whole steps (one per line), and the form guide's pattern
of each from exercise-forms.tsv (id, pattern; checked by hand, see
dev.pshell.health.train.FormPattern). Run with -I, the download is
untrusted data.

    python3 -I exercises.py <exercises.json> <out.json>

The out file is mobile/apps/health/src/main/assets/exercises.json
(dev.pshell.health.train.Library reads it). The app's own exercises in it
(ids "PS_…") are kept.
"""
import json
import os
import re
import sys

FORMS = os.path.join(os.path.dirname(os.path.abspath(__file__)), "exercise-forms.tsv")
KEEP = {"category", "level", "equipment", "force", "mechanic"}


def clean(value, size=120):
	if not isinstance(value, str):
		return None
	value = re.sub(r"\s+", " ", value).strip()
	return value[:size] or None


def steps(value):
	"""The steps, one per line."""
	return "\n".join(s for s in (clean(x, 1000) for x in value) if s) if isinstance(value, list) else ""


def forms():
	out = {}
	with open(FORMS, encoding="utf-8") as f:
		for line in f:
			parts = line.strip().split("\t")
			if len(parts) == 2 and not line.startswith("#"):
				out[parts[0]] = parts[1]
	return out


def muscles(value):
	return [m for m in (clean(x, 40) for x in value or []) if m] if isinstance(value, list) else []


def main(src, dst):
	with open(src, encoding="utf-8") as f:
		data = json.load(f)
	form = forms()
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
		text = steps(item.get("instructions"))
		if text:
			row["how"] = text
		if ident in form:
			row["form"] = form[ident]
		out.append(row)
	# the app's own exercises (posture, stretching) stay
	if os.path.exists(dst):
		with open(dst, encoding="utf-8") as f:
			for row in json.load(f):
				if row.get("id", "").startswith("PS_") and row["id"] not in seen:
					if row["id"] in form:
						row["form"] = form[row["id"]]
					out.append(row)
	missing = [r["id"] for r in out if "form" not in r]
	if missing:
		print(f"no form for {len(missing)}: {', '.join(missing[:10])}", file=sys.stderr)
	out.sort(key=lambda r: (r["id"].startswith("PS_"), r["id"]))
	with open(dst, "w", encoding="utf-8") as f:
		json.dump(out, f, ensure_ascii=False, separators=(",", ":"))
		f.write("\n")
	print(f"{len(out)} exercises -> {dst}")


if __name__ == "__main__":
	main(sys.argv[1], sys.argv[2])
