# Rhymes (`mobile/apps/rhymes`)

The feature app for writing lyrics (`dev.pshell.rhymes`, launcher name "Rhymes"), native Jetpack
Compose after `docs/mockups/rhymes-app.html` (all eight screens; English like the shell). Plan:
`docs/mobile-apps.md` › "5. Rhymes" and "Reihenfolge" step 7. The desktop side: `docs/rhymes.md`.
No studio in the app.

- Build: `cd mobile && timeout 900 ./build.sh :apps:rhymes:assembleDebug --max-workers=2` →
  `mobile/apps/rhymes/build/outputs/apk/debug/rhymes-debug.apk`; tests
  `./build.sh :apps:rhymes:testDebugUnitTest --max-workers=2`. Checklist: `docs/testing/rhymes-app.md`.
- No sign-in of its own: the base app (`:lib:link` `CoreConnection`) says where core is, lends its
  device token and the palette, and links the PCs. Signed like `:core`.

## How it fits together

The library is the PC's folder `~/Music/Lyrics` (docs/rhymes.md › The library). The phone must work
while every PC is off, so the library is a sync collection on pcore and the sound files lie on the NAS:

```
~/Music/Lyrics (PC, laptop) ◀─▶ scripts/sync (adapter Rhymes) ◀─▶ pcore sync `rhymes` ◀─▶ app
        beat, takes, mixdown ◀─▶ NAS /Lyrics/.pshell/<folder>/…  ◀──────────────────────▶ app
rhymes.py align / bounce / daily (PC) ◀── phone daemon topic `rhymes-pc` ◀── app (PC linked)
```

## The collection `rhymes` (user scope)

Records (ids match `^[A-Za-z0-9_.:-]{1,80}$`):

| id | what | fields |
| --- | --- | --- |
| `s:<folder>` | a song (`<folder>` its folder name; a name that does not fit an id is `s:h-<sha1 of the name, 20 hex>`) | below; the words (`lyrics.txt`) are the record's Automerge text (`_text`) |
| `d:<YYYY-MM-DD>` | a daily beat's day (`.daily/<date>/`) | as a song, plus `daily` (the day: category, word, video, credit, …) |
| `v:<song id without s:/d:>:<name>` (`v:h-<sha1>` when that does not fit) | a version of the words (`versions/<name>.txt`) | `song` (the song's record id), `name`, `at`, `why`, `text` |
| `i:<id>` | an idea (`ideas.json`) | `text`, `created`, `source`, `pinned`, `used` |
| `log:<YYYY-MM-DD>` | a day of the daily log (`.daily/log.json`) | the log entry as it is (category, word, video, credit, creditRequired, limit, license, name, kept, gone, first, words, used) |
| `daily-config` | `.daily/config.json` | `categories`, `words` |

A song's (or day's) fields are its `song.json` with these differences:

- `folder`: the folder name (`.daily/<date>` for a day).
- `timed`: the line starts as `[[line text, time], …]`, one pair per line of the words, `time` a
  number, `null` or `{"ref": [...]}` (a repeated hook). `song.json` keeps `times` (one per line by
  index); since the words merge character by character the line numbers can move, so whoever writes
  `times` matches the pairs to the lines of the merged words by their text (difflib on the lines,
  then each matched line takes its time; unmatched lines get `null`).
- `beat`: `{"name": "beat.mp3", "nas": "/Lyrics/.pshell/<folder>/beat.mp3", "size": n}` or `null`
  (`song.json` keeps the name only).
- `mix`: the mixdown, `{"name": "<Title>.flac", "nas": …, "size": n}` or `null` (`song.json` `bounce`).
- `takes`: `song.json`'s list as it is (clips: file, name, start, length, line, on, gain, track, in,
  fadeIn, fadeOut, created), each with `nas` and `size` of its file (`takes/<file>`).
- the rest goes as it is (title, artist, created, modified, bpm, offset, bar, key, cue, loop, done,
  latency, tracks, beatName, source).
- `keep` (days only): a time; the phone asks the PC to keep the day (`Daily.keep`); each PC runs
  `rhymes.py keep <date>` once for it (with two PCs on, both may: the day is then kept twice).

Sound files (beat, takes, mixdown) lie on the NAS under `/Lyrics/.pshell/<folder>/<name>` (takes:
`/Lyrics/.pshell/<folder>/takes/<file>`), up to 200 MB each; `nas` is `""` until it is there. The
"Back up to the NAS" folder pair (`/Lyrics`) leaves `.pshell` out.

Versions: synced as records, so the phone can keep one and go back to one; each device still keeps
its own automatic ones (15 minutes apart while writing).

Files dropped elsewhere (a take deleted on the phone) stay on the PCs' disks; only the lists change.

## On the PC

- `scripts/sync/adapters.py` `Rhymes` (collection `rhymes`, on while the plugin `rhymes` is, `Sync.qml`):
  reads and writes the library, uploads and fetches the sound files, writes
  `$XDG_RUNTIME_DIR/pshell/rhymes-sync.json` `{at, songs, ideas, versions, daily}` after writing.
  `scripts/rhymes/timed.py` matches line starts to merged words (adapter and library).
- The Rhymes window (`core/services/Rhymes.qml`) watches that file: the song list again, the open song
  taken in where the cursor is; a save sends `base` and the helper merges (`library.merge3`).
- Phone daemon topic `rhymes-pc` (`scripts/phone/pshell_phone/features/rhymes_pc.py`, plugin `rhymes`):
  `status` → `{whisper, root}`; `align {song, take}` → `{times}` (waits up to 90 s for the take to come
  from the NAS, then `rhymes.py align`); `mixdown {song}` → `{name, path}` (`rhymes.py bounce`);
  `daily` (draws today); `keep {date}`. `song` is the helper's id: the folder or `.daily/<date>`.
  The heavy work stays on the PC (faster-whisper, ffmpeg); the NAS task queue is not used for it, since
  the library and the speech model are on the PC.

## The app

- **Data**: `data/Records.kt` keeps the collection in `files/sync/` (records, outbox, cursor) and the
  words as Automerge documents (`data/TextDoc.kt`: the same genesis as `textdoc.py`, code-point splices,
  changes since the heads last sent). Typing goes in 0.3 s after a key with the text it started from, so
  words that came meanwhile are merged (`Merge.three`) instead of overwritten; line starts move with their
  lines (`Timed.carry`, `Timed.align`). Pull when the app comes to the front, every 20 s while it is
  open, every 30 min (WorkManager); send 1.5 s after the last change.
- **Sound**: beats, takes and mixdowns are fetched from the NAS into `files/sound/<folder>/` (the NAS
  as the NAS app reaches it: the device token, else a NAS token from a PC). A day's beat is streamed
  through core (`/api/streams/play?video=`). The wave is decoded on the phone (`audio/Peaks.kt`, cached).
  Where a beat comes from is `BeatWay.of` (the copy here, the NAS, the day's video); a beat whose `nas`
  is still `""` says "Beat not on the NAS yet" on the Beat screen and in the editor's bar instead of
  showing the beat loaded before. (Until 2026-12-09 the PCs' `adapters.nas_client` asked for
  `client.Client`, which scripts/nas/client.py does not have – it is `client.Nas` –, so no sound file of
  Rhymes or Shelves ever reached the NAS and every beat stayed `nas: ""`; a PC uploads them at its sync
  daemon's next round after the fix.)
- **Rhymes**: `engine/` is `scripts/rhymes/engine.py` and `phonetics.py` in Kotlin (tests against fixtures
  made by the Python engine, `scripts/rhymes/make_fixtures.py`). The dictionary `assets/rhymes/dict.bin`
  is made at build time (`dict.gradle.kts`) from the PC's `cmudict.dict` and usage list (else downloaded);
  attributions in `assets/rhymes/NOTICE.txt` (CMUdict BSD-style, FrequencyWords CC BY-SA 4.0, WordNet).
  No espeak on the phone: words the dictionary lacks have no sound. The thesaurus (19 MB) is fetched once
  from LibreOffice's repository, like on the PC, when "Words" is opened ("Get the thesaurus").
- **Takes**: 44.1 kHz mono WAV, one bar counted in from the cursor's line, the start in the beat as
  `rhymes.py` reckons it (`TakeMath.start`: when the beat began after the recording, minus the latency,
  set in the Takes menu, default 120 ms, kept with the song). Monitor plays the microphone into the
  headphones. Uploaded to the NAS, then listed with its `nas`; waiting uploads are tried again on start.

## Screens

1. **Songs**: today's beat (to Daily), the songs (beat, BPM, takes or mixdown, day; hold: delete),
   search over titles and words, the two newest ideas, "+ Song".
2. **Sheet**: one text over all lines; left the line's start (tap: Beat from that line, hold: clear),
   right the scheme letter in its rhyme's colour (a ring: the same word ends another line) and the
   syllables; rhyming words underlined; headings in capitals with "2×" when a section comes back. Over the
   keyboard the rhyme bar (M multi, P perfect, N near, Y yours) for the words before the cursor: tap puts
   it in, hold opens all of them. Over it, for a song with a beat (or a day), the beat bar as on the
   desktop (`BeatStrip`): play/pause (the beat is loaded at the first play), the time, where it is (tap:
   there; the loop shaded), bar.beat from the tempo, the loop (the song's, else the section of the
   cursor's line). It keeps playing while typing. Not in the approved mockup (screen 2 has no player):
   kept to one slim row. Top: undo, Beat, menu (Rap along, Takes, Keep a version, Versions,
   Rename, Delete); tap the title to rename.
3. **Rhymes & words**: the words, their sounds and syllables; Multi, Perfect, Near, Yours; Words:
   synonyms (rhyming with the line above first) and words used again and again.
4. **Beat**: wave with bars and line marks (tap: cue, hold and drag: loop), BPM by tapping (hold: start
   again), metronome, loop of the section, speed with the pitch kept, transport, "Line starts now".
5. **Takes**: count-in, level, record/stop, the takes (tap: on/off, hold: delete); with a PC: "Time lines
   from take" (the newest take that is on) and "Mixdown".
6. **Rap along**: the line whose time has come, filling with the accent; tap to play/pause.
7. **Daily**: today (or the last day drawn), its word (✓ when used), maker, terms, Beat / Write / Keep,
   the week, the log; "Draw today" with a PC when none drew yet.
8. **Widgets**: Today (word, category, play), the last song (its last two lines, opens the sheet),
   Quick idea (type, or the microphone for speech). Text shared to "Idea" lands in the ideas.

## Open

- The wave and the tempo/key from the PC instead of the phone (tap tempo only on the phone).
- Versions: restore without a diff view.
- A designated PC for `keep` (two PCs on may keep a day twice).
- espeak guesses (`guessed.json`) are not synced to the phone.
