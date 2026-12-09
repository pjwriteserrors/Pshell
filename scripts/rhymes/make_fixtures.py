#!/usr/bin/env python3
"""Fixtures for the Kotlin port of the rhyme engine (mobile/apps/rhymes, engine/).

Runs this engine over a fixed set of inputs and writes what it answers to
mobile/apps/rhymes/src/test/resources/rhymes-fixtures.json; the JVM tests
compare the Kotlin engine with it. It reads the same sources as the app's
dictionary (mobile/apps/rhymes/dict.gradle.kts): copies of the CMU dictionary
and the usage list in a temporary XDG data dir, so no espeak guesses and no
guessed.json come in.

    scripts/rhymes/make_fixtures.py [--out FILE]
"""

from __future__ import annotations

import argparse
import json
import os
import shutil
import sys
import tempfile
import urllib.request
from pathlib import Path

HERE = Path(__file__).resolve().parent
OUT = HERE.parent.parent / "mobile" / "apps" / "rhymes" / "src" / "test" / "resources" / "rhymes-fixtures.json"
CMUDICT_URL = "https://raw.githubusercontent.com/cmusphinx/cmudict/master/cmudict.dict"
USAGE_URL = "https://raw.githubusercontent.com/hermitdave/FrequencyWords/master/content/2018/en/en_50k.txt"

RHYMES = [
    ["mix"], ["trucks"], ["more"], ["cold"], ["fire"], ["money"], ["love"], ["night"], ["street"],
    ["heart"], ["time"], ["flow"], ["pocket"], ["dreams"], ["orange"], ["the"], ["Mix"],
    ["the", "mix"], ["trucks", "no", "more"], ["cold", "bricks"], ["money", "talks"], ["late", "night"],
    ["on", "fire"], ["broken", "heart"], ["in", "the", "mix"],
]
LIMITED = [(["mix"], 10), (["trucks", "no", "more"], 12), (["cold"], 0)]
AROUND = [
    ["trucks", "no", "more"],
    ["cold", "bricks"],
    ["I", "got", "the", "money"],
    ["in", "the", "mix"],
    ["...", "night"],
    ["!!"],
]
OWN = [
    {"text": "Trucks no more on the boulevard", "song": "Night Drive"},
    {"text": "cold bricks in the winter, fixin' the tricks", "song": "Ice"},
    {"text": "I got the tricks in the mix", "song": "Ice"},
    {"text": "bold kicks, old flicks", "song": ""},
    {"text": "money talks when the city walks", "song": "Night Drive"},
]
LEARNED = [["the", "mix"], ["cold", "bricks"], ["mix"], ["tricks"], ["trucks", "no", "more"], ["walks"]]
VERSES = [
    """[Intro]
Yeah, uh 🔥 check it

[Verse 1]
I got the money in the mix tonight
Cold bricks on the street, I hold it tight
Trucks no more, I’m rolling through the night
Every day I'm grinding, every day I fight

[Hook]
Money money money on my mind
Money money money, never fall behind
Zorbleflax in the city, café lights
Money on my mind, yeah, money on my mind

[Verse 2]
Broken heart but I'm still in the game
Spoken art and they still know my name
🎤🎤 got the flame and I'm calling it the same
Open hearts, golden parts, it's a shame

[Hook]

[Hook 2]
Money on my mind
""",
    """[Verse]
The rain on my window, the pain in my head
Again and again what my mama said
Trains in the distance, the plains in the red
Remain in the kitchen till the bread is fed
""",
    """no heading here, a line of its own
fire higher, a liar on the wire
the buyer and the flyer, I'm on fire
qwxzt glorp, ’cause I’m goin' places
nothin' but the kids' toys and the boss's noise
""",
    """[Chorus 1]
Lately I've been thinking 'bout the way we were
\tSlowly I've been sinking where the waters stir
[Chorus 1]

[Bridge]

[Chorus]
Daily ~ I've been drinking, nothing's like it were
""",
]
PRONS = ["mix", "Mix", "goin'", "nothin'", "kids'", "boss's", "mix's", "’cause", "'cause", "trucks'", "zorbleflax", "", "café", "read", "1999", "fixin'"]
USAGE = ["you", "the", "mix", "Mix", "zorbleflax", "mr.", "trucks", "boulevard"]


def source(local: Path, url: str, tmp: Path) -> Path:
    if local.exists():
        return local
    out = tmp / ("download-" + local.name)
    request = urllib.request.Request(url, headers={"User-Agent": "Pshell-Rhymes/1.0"})
    with urllib.request.urlopen(request, timeout=60) as answer:
        out.write_bytes(answer.read())
    return out


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--out", type=Path, default=OUT)
    args = parser.parse_args()
    data = Path(os.environ.get("XDG_DATA_HOME") or Path.home() / ".local" / "share") / "pshell" / "rhymes"
    cache = Path(os.environ.get("XDG_CACHE_HOME") or Path.home() / ".cache") / "pshell"
    with tempfile.TemporaryDirectory(prefix="rhymes-fixtures-") as tmp:
        tmp = Path(tmp)
        # the same choice as dict.gradle.kts (and phonetics.load_usage)
        cmu = source(data / "cmudict.dict", CMUDICT_URL, tmp)
        usage = data / "en_50k.txt"
        if not usage.exists():
            usage = cache / "autocorrect" / "en.txt"
        usage = source(usage, USAGE_URL, tmp)
        (tmp / "data" / "pshell" / "rhymes").mkdir(parents=True)
        (tmp / "cache").mkdir()
        shutil.copy(cmu, tmp / "data" / "pshell" / "rhymes" / "cmudict.dict")
        shutil.copy(usage, tmp / "data" / "pshell" / "rhymes" / "en_50k.txt")
        os.environ["XDG_DATA_HOME"] = str(tmp / "data")
        os.environ["XDG_CACHE_HOME"] = str(tmp / "cache")
        sys.path.insert(0, str(HERE))
        import phonetics
        from engine import Engine

        ph = phonetics.Phonetics(fetch_missing=False)
        ph.load()
        assert ph.ready and not ph.guessed
        ph.guess = lambda words: None  # no espeak on the phone

        extras = sorted({w.lower() for line in OWN for w in phonetics.WORD.findall(line["text"])} | {"goin'", "zorbleflax", "mcgregor's"})
        engine = Engine(ph)
        engine.build(extras)
        out = {
            "extras": extras,
            "own": OWN,
            "prons": [{"word": w, "prons": [list(p) for p in ph.prons(w)]} for w in PRONS],
            "usage": [{"word": w, "rank": ph.usage(w)} for w in USAGE],
            "rhymes": [{"words": w, "limit": 48, "found": engine.rhymes(w)} for w in RHYMES]
                      + [{"words": w, "limit": n, "found": engine.rhymes(w, n)} for w, n in LIMITED],
            "around": [{"words": w, "result": engine.around(w)} for w in AROUND],
            "analyze": [{"text": t, "window": 4, "result": engine.analyze(t)} for t in VERSES]
                       + [{"text": VERSES[0], "window": 1, "result": engine.analyze(VERSES[0], 1)}],
        }
        engine.learn(OWN)
        out["learned"] = [{"words": w, "limit": 48, "found": engine.rhymes(w)} for w in LEARNED]
    args.out.parent.mkdir(parents=True, exist_ok=True)
    args.out.write_text(json.dumps(out, ensure_ascii=False, indent=1) + "\n", encoding="utf-8")
    print(f"{args.out}: {args.out.stat().st_size // 1024} KiB")


if __name__ == "__main__":
    main()
