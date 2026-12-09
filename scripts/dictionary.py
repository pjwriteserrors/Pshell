#!/usr/bin/env python3
"""Looks a word up for the launcher's dictionary (>d).

  dictionary.py WORD [--lang auto|de|en] [--refresh]

The meaning comes from Wiktionary: German words from de.wiktionary (its
wikitext: meanings, syllables, IPA, a spoken recording, examples, synonyms,
origin, the pictures it shows), English ones from dictionaryapi.dev with
en.wiktionary as fallback. Wikipedia adds a sentence or two about the thing
and its lead picture; Wikimedia Commons and Openverse (searched with the
English name of the article) add more pictures. "auto" takes German when
de.wiktionary has a German entry, English otherwise. Pictures are fetched
in parallel into ~/.cache/pshell/dictionary and announced as they arrive;
answers are kept there for a month, misses for a day.

Prints JSON lines:
  {"type": "entry", "word", "lang", "langs": [...], "pos", "gender",
   "syllables", "ipa", "audio", "summary", "senses": [{"n", "text", "tags"}],
   "example", "synonyms": [...], "origin", "url"}
  {"type": "image", "index", "path", "width", "height", "caption", "credit"}
  {"type": "none"}            nothing found
  {"type": "error", "error"}
  {"type": "done"}

The sources and their parsing are pcore/server/pshell_core/words.py, which
core serves the phone with as well (`GET /api/words/lookup`); this script
adds the cache and the downloads for the launcher.
"""

from __future__ import annotations

import argparse
import concurrent.futures
import hashlib
import json
import os
import re
import sys
import time
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent / "pcore" / "server"))
from pshell_core import words  # noqa: E402 – one implementation with core
from pshell_core.words import IMAGES, KEEP_DAYS, MISS_HOURS, get, lookup  # noqa: E402

CACHE = Path(os.environ.get("XDG_CACHE_HOME") or Path.home() / ".cache") / "pshell" / "dictionary"


def say(**message):
	print(json.dumps(message, ensure_ascii=False), flush=True)


def fetch_picture(folder, index, candidate):
	name = hashlib.sha1(candidate["url"].encode()).hexdigest()[:16]
	known = next((p for p in folder.glob(name + ".*") if p.suffix != ".part"), None)
	if known:
		path = known
	else:
		data = get(candidate["url"], timeout=10, raw=True)
		if len(data) < 2048:
			raise ValueError("too small")
		# named by what it is, so the picture viewer takes it
		kind = {b"\x89PNG": "png", b"GIF8": "gif", b"RIFF": "webp"}.get(data[:4], "jpg")
		path = folder / f"{name}.{kind}"
		# whole or not at all: a lookup stopped by the next word leaves no half picture
		part = path.with_suffix(".part")
		part.write_bytes(data)
		part.replace(path)
	width, height = candidate.get("width") or 0, candidate.get("height") or 0
	try:
		from PIL import Image
		with Image.open(path) as image:
			width, height = image.size
	except Exception:  # noqa: BLE001 – a size from the source then
		pass
	if words.odd_shape(width, height):
		raise ValueError("odd shape")
	return {"type": "image", "index": index, "path": str(path), "width": width, "height": height,
		"caption": candidate.get("caption", ""), "credit": candidate.get("credit", "")}


def pictures(entry, folder):
	"""fetches the pictures, says them in order as soon as those before are settled"""
	searches = concurrent.futures.ThreadPoolExecutor(4)
	downloads = concurrent.futures.ThreadPoolExecutor(6)
	jobs, images = [], []
	said = 0

	def flush(wait):
		nonlocal said
		while said < len(jobs) and len(images) < IMAGES and (wait or jobs[said].done()):
			try:
				image = jobs[said].result()
				image["index"] = len(images)
				images.append(image)
				say(**image)
			except Exception:  # noqa: BLE001 – a picture that does not come is left out
				pass
			said += 1

	for batch in words.candidates(entry, searches):
		for item in batch:
			jobs.append(downloads.submit(fetch_picture, folder, len(jobs), item))
		flush(False)
	flush(True)
	searches.shutdown(wait=False, cancel_futures=True)
	downloads.shutdown(wait=False, cancel_futures=True)
	return images


def main():
	parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
	parser.add_argument("word")
	parser.add_argument("--lang", default="auto", choices=["auto", "de", "en"])
	parser.add_argument("--refresh", action="store_true")
	args = parser.parse_args()
	word = re.sub(r"\s+", " ", args.word).strip()
	if not word:
		say(type="none")
		return

	key = hashlib.sha1(f"{args.lang}\n{word}".encode()).hexdigest()[:20]
	folder = CACHE / key
	saved = folder / "entry.json"
	if saved.exists() and not args.refresh:
		try:
			cached = json.loads(saved.read_text())
			age = time.time() - saved.stat().st_mtime
			if cached.get("type") == "none" and age < MISS_HOURS * 3600:
				say(type="none")
				say(type="done")
				return
			if cached.get("type") == "entry" and age < KEEP_DAYS * 86400:
				say(**cached["entry"])
				for image in cached.get("images", []):
					if Path(image["path"]).exists():
						say(**image)
				say(type="done")
				return
		except (OSError, ValueError, KeyError):
			pass

	folder.mkdir(parents=True, exist_ok=True)
	try:
		entry = lookup(word, args.lang)
	except Exception as error:  # noqa: BLE001 – the launcher shows it
		say(type="error", error=str(error))
		return
	if not entry and words.TROUBLE:
		say(type="error", error="Wiktionary did not answer (" + words.TROUBLE[0] + ")")
		return
	if not entry:
		saved.write_text(json.dumps({"type": "none"}))
		say(type="none")
		say(type="done")
		return
	shown = words.shown(entry)
	say(**shown)

	images = pictures(entry, folder)
	saved.write_text(json.dumps({"type": "entry", "entry": shown, "images": images}, ensure_ascii=False))
	say(type="done")


if __name__ == "__main__":
	sys.exit(main())
