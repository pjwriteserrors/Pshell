"""The dictionary on core (words.py, also scripts/dictionary.py): the
wikitext of de.wiktionary, dictionaryapi.dev and the pictures' order replayed
from recorded answers (words_fixtures.json, recorded with the script before
it moved here: the same entries and candidates come out), and
`GET /api/words/lookup`: signed in only, kept, misses, errors."""
import io
import json
import time
import urllib.error
from pathlib import Path

from common import Client, Core, run  # noqa: E402
from pshell_core import words as mod  # noqa: E402

FIXTURES = json.loads((Path(__file__).resolve().parent / "words_fixtures.json").read_text())
asked = []


def replay(requests):
    def get(url, timeout=8, raw=False):
        asked.append(url)
        known = requests.get(url)
        if known is None or "error" in known:
            code = (known or {}).get("error", 0)
            if code:
                raise urllib.error.HTTPError(url, code, "Not Found", None, io.BytesIO())
            raise urllib.error.URLError("offline")
        return known["json"]
    return get


def everything():
    found = {}
    for case in FIXTURES.values():
        found.update(case["requests"])
    return found


def units():
    # templates and labels
    assert mod.clean("{{K|ugs.|übertr.}} [[Sehnsucht]] nach ''fernen'' Ländern<ref>x</ref>") == "⟨umgangssprachlich, übertragen⟩ Sehnsucht nach fernen Ländern"
    assert mod.labelled("⟨gehoben⟩ Sehnsucht nach fernen Ländern") == ("Sehnsucht nach fernen Ländern", ["gehoben"])
    assert mod.shorten("a" * 50 + "; " + "b" * 200, 100) == "a" * 50 + " …"
    assert mod.variants("fernweh") == ["fernweh", "Fernweh"]
    page = """== Fernweh ({{Sprache|Deutsch}}) ==
=== {{Wortart|Substantiv|Deutsch}}, {{n}} ===
{{Worttrennung}}
:Fern·weh, {{Pl.}} ''kein Plural''
{{Aussprache}}
:{{IPA}} {{Lautschrift|ˈfɛʁnˌveː}}
:{{Hörbeispiele}} {{Audio|De-Fernweh.ogg}}
{{Bedeutungen}}
:[1] {{K|geh.}} Sehnsucht nach fernen [[Land|Ländern]]
::[1a] mehr davon
{{Herkunft}}
:nach dem Muster von [[Heimweh]] gebildet
{{Synonyme}}
:[1] [[Reiselust]], [[Wanderlust]]
{{Beispiele}}
:[1] Jeden Herbst packt ihn das Fernweh.
"""
    entry = mod.german_entry("Fernweh", page)
    assert entry["pos"] == "Substantiv" and entry["gender"] == "neutrum" and entry["syllables"] == "Fern·weh", entry
    assert entry["ipa"] == "[ˈfɛʁnˌveː]" and entry["audio"] == "De-Fernweh.ogg", entry
    assert entry["senses"][0] == {"n": "1", "text": "Sehnsucht nach fernen Ländern", "tags": ["gehoben"], "sub": False}, entry["senses"]
    assert entry["senses"][1]["sub"] and entry["synonyms"] == ["Reiselust", "Wanderlust"], entry
    assert entry["example"] == "Jeden Herbst packt ihn das Fernweh." and entry["origin"].startswith("nach dem Muster"), entry
    assert mod.german_entry("Fernweh", "== x ({{Sprache|Englisch}}) ==\n") is None
    assert mod.odd_shape(100, 400) and mod.odd_shape(1000, 200) and not mod.odd_shape(500, 333) and not mod.odd_shape(0, 0)

    # parity with what the script found before it moved here
    import concurrent.futures
    for word, case in FIXTURES.items():
        mod.get = replay(case["requests"])
        mod.TROUBLE.clear()
        entry = mod.lookup(case["word"], case["lang"])
        assert entry == case["entry"], (word, entry, case["entry"])
        if entry:
            with concurrent.futures.ThreadPoolExecutor(4) as pool:
                found = [item for batch in mod.candidates(entry, pool) for item in batch]
            assert found == case["candidates"], (word, found)


async def main():
    units()
    mod.get = replay(everything())
    core = await Core().start()
    core.add_user("lu", "lu password 1", "admin")
    lu, stranger = Client(core.base), Client(core.base)
    try:
        assert (await stranger.get("/api/words/lookup?word=Fernweh"))[0] == 401
        await lu.login("lu", "lu password 1")
        status, data = await lu.get("/api/words/lookup?word=Fernweh")
        assert status == 200 and data["type"] == "entry" and data["lang"] == "de" and not data["cached"], data
        assert data["senses"][0]["text"] and data["audio"].startswith("https://upload.wikimedia.org/"), data
        assert "image" not in data and 0 < len(data["pictures"]) <= mod.IMAGES, data["pictures"]
        assert [p["index"] for p in data["pictures"]] == list(range(len(data["pictures"])))
        assert all(not mod.odd_shape(p["width"], p["height"]) for p in data["pictures"])
        expected = [c["url"] for c in FIXTURES["Fernweh"]["candidates"] if not mod.odd_shape(c.get("width") or 0, c.get("height") or 0)][:mod.IMAGES]
        assert [p["url"] for p in data["pictures"]] == expected
        # kept: nobody is asked again
        before = len(asked)
        status, again = await lu.get("/api/words/lookup?word=Fernweh")
        assert status == 200 and again["cached"] and len(asked) == before and again["senses"] == data["senses"]
        status, data = await lu.get("/api/words/lookup?word=serendipity&lang=auto")
        assert status == 200 and data["lang"] == "en" and data["ipa"], data
        status, data = await lu.get("/api/words/lookup?word=Kladde&lang=de")
        assert status == 200 and data["gender"] == "feminin", data
        # nothing found: kept a day
        status, data = await lu.get("/api/words/lookup?word=xqzwv")
        assert status == 200 and data["type"] == "none", data
        before = len(asked)
        assert (await lu.get("/api/words/lookup?word=xqzwv"))[1]["cached"] and len(asked) == before
        path = core.app["words"].folder / (mod.Words.key("xqzwv", "auto") + ".json")
        old = time.time() - 2 * 86400
        import os
        os.utime(path, (old, old))
        assert not (await lu.get("/api/words/lookup?word=xqzwv"))[1]["cached"]
        # bad asks
        assert (await lu.get("/api/words/lookup?word=Fernweh&lang=fr"))[0] == 400
        assert (await lu.get("/api/words/lookup?word=%20"))[0] == 400
        assert (await lu.get("/api/words/lookup?word=" + "a" * 81))[0] == 400
        # Wiktionary away: an error, not a miss, and nothing kept
        mod.get = replay({})
        status, data = await lu.get("/api/words/lookup?word=Hund")
        assert status == 502 and data["code"] == "upstream" and "did not answer" in data["error"], data
        assert not (core.app["words"].folder / (mod.Words.key("Hund", "auto") + ".json")).exists()
        # refresh asks again
        mod.get = replay(everything())
        status, data = await lu.get("/api/words/lookup?word=Fernweh&refresh=1")
        assert status == 200 and not data["cached"]
    finally:
        await lu.close()
        await stranger.close()
        await core.stop()


if __name__ == "__main__":
    run(main)
