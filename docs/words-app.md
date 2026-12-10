# Words (`mobile/apps/words`)

The feature app for the dictionary and translation (`dev.pshell.words`, launcher name "Words"),
native Jetpack Compose after `docs/mockups/words-app.html` (all six screens: Dictionary, Entry,
Translate, Language picker, Text selection popup, Widgets; English like the shell). Three tabs:
Dictionary, Translate and Convert (after `docs/mockups/old-app-rest.html`, the old app's
converter). Plan: `docs/mobile-apps.md` › "15. Wörterbuch & Übersetzung" and
"Reihenfolge" step 9. On the PC: the launcher's `>d` (`core/services/Dictionary.qml`,
`scripts/dictionary.py`) and `>t` (`core/services/Translator.qml`).

- Build: `cd mobile && timeout 900 ./build.sh :apps:words:assembleDebug --max-workers=2` →
  `mobile/apps/words/build/outputs/apk/debug/words-debug.apk`; tests
  `./build.sh :apps:words:testDebugUnitTest --max-workers=2` (`EntryTest`: pcore's answers for a
  German and an English word and a miss, made by `words.py` from the recorded pages, word classes in
  English; `TranslatorTest`: Google's and MyMemory's answers, Google's dictionary part, the "auto"
  rule, an explicit target, the fallback, the URLs, language names; `HistoryTest`: the PC's ids,
  newest first and one per word, the limit, a translation typed on replacing the one before, merging
  with pcore offline and back, deletions from the PC, a change made here winning; `ConvertTest`:
  every answer of `convert-cases.json` – the PC's own `core/lib/Convert.js` run by node over 70
  queries, `node mobile/apps/words/tools/convert_cases.js > mobile/apps/words/src/test/resources/convert-cases.json`
  after a change there – the wait for rates, the spelled-out source, decimal marks, the rate
  tables). Checklist:
  `docs/testing/words-app.md`.
- No sign-in of its own: the base app (`:lib:link` `CoreConnection`) says where core is, lends its
  device token and the palette. Signed like `:core`.

## Where the work is done, and why

One implementation of the dictionary: the launcher's lookup moved from `scripts/dictionary.py` into
`pcore/server/pshell_core/words.py` (only the standard library). The script imports it from the repo
(`pcore/server` on its path) and keeps its cache and downloads; core serves the same code to the
phone as `GET /api/words/lookup`. So de.wiktionary's wikitext (meanings with labels, syllables, IPA,
the recording, examples, synonyms, origin, its pictures), dictionaryapi.dev and en.wiktionary,
Wikipedia's summary and lead picture, Commons and Openverse, and the "auto" rule are parsed in one
place; a port to Kotlin would have been a second copy of ~450 lines of regular expressions to keep in
step. Core is reachable at home and through the VPN, so the dictionary works away from home; answers
are kept on the phone a month (a miss a day), so words looked up once are there without core.

Translation needs nothing of ours: the phone asks Google's dict-chrome-ex endpoint and MyMemory
itself, with the launcher's rules (`data/Translator.kt` follows `Translator.qml`).

```
phone ── GET /api/words/lookup?word&lang ──▶ pcore words.py ──▶ Wiktionary, dictionaryapi.dev, Wikipedia, Commons, Openverse
PC launcher >d ── python3 scripts/dictionary.py ── import pshell_core.words (same code) ──▶ the same sources
phone, launcher >t ──▶ translate.googleapis.com (dict-chrome-ex), api.mymemory.translated.net
history: phone Records ◀── sync `words` (user scope) ──▶ scripts/sync adapter Words ◀──▶ dictionary.json, translations.json
```

## pcore: `GET /api/words/lookup?word=<1–80 chars>&lang=auto|de|en[&refresh=1]`

Any signed-in member or device. → `{"type": "entry", word, lang, langs, pos, gender, syllables,
ipa, audio, summary, description, senses: [{n, text, tags, sub}], example, synonyms, origin, url,
wiki, english, pictures: [{index, url, caption, credit, width, height}], cached}` or
`{"type": "none", cached}`. The pictures are the script's candidates in its order (the Wikipedia
picture, Wiktionary's own by meaning, Commons, Openverse; one Wikimedia file once, no SVG, two per
author), the odd shapes left out by the sizes the sources give, at most six – not fetched by core;
the phone loads them itself. Kept in `<state>/words/<key>.json` a month, a miss a day (swept once an
hour). 502 `upstream` when Wiktionary did not answer (nothing kept), 400 for a bad word or lang. One
lookup at a time (the sources are asked in parallel already). Tests:
`pcore/server/tests/test_words.py` (fixture `tests/words_fixtures.json`: every request the script
made for five words, recorded before the move, with the entries and candidates it found – the module
must find the same).

## The app

- **Dictionary** (screen 1): "Look up a word", the language chips Auto / German / English (kept),
  "Recent" – the history of the phone and the launcher together, newest first, the first meaning
  below the word. Enter: the entry. A long press takes a word out of the history (everywhere).
- **Entry** (screen 2): the word with the speak button (Wiktionary's recording, else the phone's
  text to speech), "noun · neuter · Fern·weh · [IPA]" (word classes and genders in English, the
  rest as the source has it), three pictures (2 : 1 : 1), Wikipedia's sentence, the meanings with
  their labels and the example, Synonyms (a tap looks it up), Origin, the sources (a tap opens
  Wiktionary). The language chip switches to the word's other language when it has both; the
  translate button takes the word to Translate. No entry: "No entry" and Translate; core away:
  "Server not reachable" (an older answer is shown instead when there is one), "Install netcore",
  "Sign in with netcore".
- **Translate** (screens 3, 4): from and to (Auto and the launcher's twelve languages); the text,
  translated 450 ms after typing stops; "Detected: English" when from is Auto; microphone (the
  system's speech input, in the "from" language), clear; the translation with its provider
  (Google, MyMemory), speak (text to speech in the target language), copy; swap (the translation
  becomes the text, the languages change places). "auto" as on the PC: German to English,
  everything else to German. A translation that stays 2.5 s goes into the history; one typed on
  within the minute replaces the one before.
- **Text selection** (screen 5): *Look up* and *Translate* in the menu over marked text in any app
  (`PROCESS_TEXT`, activity aliases `.LookUp` and `.Translate` of the translucent `PopupActivity`).
  The popup sits at the bottom over the other app: for a word "Dictionary · English", the word,
  "noun · IPA", the first meaning and a line in the other language ("DE: Fernweh, Wanderlust,
  Wandertrieb" from Google's dictionary part: English and others to German, German to English); for
  more than three words (or no entry) the translation with the text below it. Speak; open in the
  app (the entry, or Translate with the text). Both go into the history. Text shared to Words
  (`SEND text/plain`) opens Translate with it.
- **Convert** (old-app-rest mockup): the launcher's `>conv` on the phone. `data/Convert.kt` is
  `core/lib/Convert.js` rule for rule (units, temperatures, number bases, clock times, money; no
  `(?U)`-style flags, a JavaScript `\s` class instead), so both answer alike; units and bases need
  nothing. The big line is the first row in the phone's decimal mark with €/$/£/¥… for the code,
  the source spelled out above it ("100 US dollars", "72 °F", "Decimal 255"); below it up to
  three more rows with copy (the PC's plain number, as the launcher copies it); a tap on the big
  line copies it too. Money: "Rate of today 14:00" (when the table came) or "Rate of 8 Dec".
  Rates: the table the PC keeps (`Converter.qml`, fawazahmed0/currency-api, daily) through the
  link (`convert` `rates` → `{date, rates: {code: per euro}}`), asked of the first linked PC when
  money is typed and the kept one is not of today and older than an hour (the PC's rule); kept in
  the prefs `words-app` › `rates` (`{date, at, rates}`), so money converts offline at the last
  rates. A shell from before `rates` answers `unknown-action`; then "1 eur" through `convert`
  gives the listed currencies. Without any table: "Asking for rates" / "No rates yet". "Try":
  the mockup's five examples. What is typed stays while the app runs (`Nav.convert`).
- **Widgets** (screen 6, Glance, 4×1): "Look up a word" and "Translate" with the last direction
  ("EN → DE"); a tap opens the app at that field with the keyboard up.

## History: the sync collection `words`

User scope, records only (no text documents), the same on every device:

| id | fields |
| --- | --- |
| `d:<sha1(word.strip().lower())[:16]>` | `kind: "d"`, `word`, `lang`, `gloss` (the first meaning, ≤ 160), `at` (ms) |
| `t:<sha1(text.strip().lower() + "\n" + target)[:16]>` | `kind: "t"`, `text`, `result` (≤ 500 each), `source`, `target`, `at` |

The newest 100 of each kind are kept; what a device drops (past the limit, or taken out) is
deleted everywhere. The phone (`data/Records.kt`, the Work app's Records without documents) sends a
change 0.4 s after it and fetches at every start; it works offline and sends later.

On the PC (`scripts/sync/adapters.py` `Words`, docs/sync.md): `Dictionary.qml` keeps its history in
`dictionary.json` (`history: [{word, lang, gloss, at}]`, `recent` – the eight words the launcher's
`>d` shows as chips when nothing is typed – follows it), `Translator.qml` in `translations.json`
(`history: [{text, result, source, target, at}]`, a translation that stayed 2.5 s). Both watch their
files, so the phone's lookups appear in `>d`'s chips. `Sync.qml` adds `words` while the plugin
`dictionary` or `translate` is on. `>t` shows no list yet: its empty state is only an icon, and a
list there is new UI (open item).

## Not here

- The old app `dev.pshell.app` keeps its *Translate (AI)* selection entry (the PC's AI) and the
  Translate tile; nothing was removed there, as with the earlier apps.
- Offline dictionary (without core and without a looked-up word), pictures in full size, the
  history in the web portal.
