# Sync (the shell's side)

The shell's data lives on pshell-core (docs/core.md "Sync", plan in
docs/mobile-apps.md). `scripts/sync/daemon.py` keeps the files of this
device and pcore the same; the services keep reading and writing their files
as before and watch them.

| Collection | Files | Fields | Text (CRDT) | Plugin |
| --- | --- | --- | --- | --- |
| `notes` | `~/.local/state/pshell/notes.json` | title, pinned, order | the body | `notes` |
| `todo` | `~/todo/**/*.md` (Tasks.md, notes/) | path | the file | `todos` |
| `progress` | `video-progress.json`, `pdf-files.json`, `reader.json` (`texts`) | kind, name, size, where; pos, dur, watched / page, pages; at · `r-<md5>` {kind: read, title, index, count, wpm, at} | the reader's text | `video`, `pdf` or `fast-reader` |
| `shelves` | `~/.local/state/pshell/shelf.json` | per shelf: name, open, order; per thing: shelf, order, kind, name, text, url, size, …, `nas` | – | `shelves` |
| `streams` | `~/.local/state/pshell/streams/phone.json` (written by the streams daemon) | the PC's export (`ch:`, `se:`, `ep:`, `live`, `plan`, …), progress `w:<video>`, the phone's `do:<id>` and `tn:order` (docs/streams-app.md) | – | `streams` |
| `games` | `~/.local/state/pshell/games/phone.json` (written by games.py) | `pc:<host>`, `g:<host>:<game>`: the library, sessions and guides of each PC (docs/games-app.md) | – | `games` |
| `rhymes` | `~/Music/Lyrics` (song folders, `.daily/`, `ideas.json`) | per song/day: song.json with `timed`, `beat`/`mix`/`takes` as NAS refs; versions, ideas, the daily log and config as records (docs/rhymes-app.md) | `lyrics.txt` | `rhymes` |
| `qtrack` | qtrack's `tracker.db` (`~/.local/state/qtrack`) | `s:<uid>` sessions (with `run` in one field), `d:<day>` checks, shifts, Teamwork bookings and the send `lock`, the phone's `f:<id>` focus sessions (docs/work-app.md) | – | `qtrack` |
| `screentime` | `~/.local/state/pshell/screentime.json` | `st:<device>:<day>` {device, kind, day, seconds}, each device its own | – | `screentime` |
| `words` | `~/.local/state/pshell/dictionary.json` (`history`), `translations.json` | `d:<hash>` {kind, word, lang, gloss, at}, `t:<hash>` {kind, text, result, source, target, at}; the newest 100 of each (docs/words-app.md) | – | `dictionary` or `translate` |
| `music` | `~/Music/Playlists/*.m3u8` (`PSHELL_PLAYLISTS_DIR`), `song.json` | `p:<id>` {kind, name, songs: [NAS paths], updated}, `f:<hash>` {kind, title, artist, album, cover, at, where, path} (docs/music-app.md) | – | `music` or `song-detection` |
| `chats` | `~/.local/state/pshell/launcher-ai-state.json` (`chats`), `ai-default.json` | `c:<chat>` {kind, title, provider, model, pc, thinking, short, created, updated}, `m:<chat>:<message>` {kind, chat, seq, role, content, thinking, provider, model, at, attachments}, `default` {provider, model, pc, fbProvider, fbModel, fbPc, at}; an answer still coming and pictures stay local (docs/chat-app.md) | – | `chat` |
| `mail` | `~/.local/state/pshell/mail-shared.json` (Mail.qml) | `z:<hash>` {kind: snooze, chat, until}, `d:<hash>` {kind: draft, key, account, to, cc, bcc, subject, text, html, at}, `n:<hash>` {kind: notify, account, level}; hash = sha1 of chat/key/mailbox, 20 hex; attached files stay on their PC (docs/messages-app.md) | – | `messages` and `mail` |
| `customers` | `~/.local/state/pshell/customers.json` (Customers.qml) | `c:<id>` {id, name, account, people, declined} (docs/messages-app.md) | – | `messages` |
| `files` | `~/.local/state/pshell/files.json` (FileLibrary.qml) | `t:<id>` {kind: tag, id, name, color}, `c:<id>` {kind: collection, id, name, icon, paths}, `f:<hash>` {kind: favorite, path, order}, `g:<hash>` {kind: tagged, path, tags}; paths below the home as `~/…` (docs/files-app.md) | – | `filemanager` |
| `looks` | `scripts/look.py current` (wal colors.json, theme state, palette.json, combinations, niri config, dconf, git HEAD) | `look:<host>` {device, wallpaper, wallpaperName, theme, themeName, backend, palette, style, combination, motion, branch, icons, cursor, cursorSize, background, foreground, colors, at}; each PC its own, `at` moves only when the look changed | – | `studio-wallpaper` |
| `health` | `~/.local/state/pshell/breaks.json` (`days`, their `headaches`), the phone daemon's `phone/watch-health.json` (read; what comes in goes to it as `health add`) | `day:<device>:<date>` {device, kind, date, ml, glasses, screen, breaks, pressure?} (each device its own; the last 60 days of this PC), `h:<at ms>` {id, at, date, device, strength 0–5, where, taken, ml, screen, sinceMove, hPa, change3h}, `wd:<date>` / `wn:<date>` the watch's days and nights as the daemon keeps them – the newer `at` wins, impossible nights (≥ 24 h, in the future) never go anywhere (docs/health-app.md) | – | `breaks`, `headache-log`, `amazfit` or `watch` |
| `ideas` | `~/.local/state/pshell/sync/ideas.json` (a copy only) | `c:<id>` categories, `i:<id>` ideas with their mockup request (docs/core.md "Ideas"); this PC writes the mockups that wait when it has Claude Code (ideaai.py) | – | with `ai` (daemon.py adds it) |

- **Runs** while `nas` is on (its token in nas.json is the device's core
  token) and one of the plugins above: `core/services/Sync.qml` starts it,
  once a minute checks it is there; it outlives a reload. `qs ipc call sync
  status`, `sync restart`. State for the shell: `$XDG_RUNTIME_DIR/pshell/sync.json`;
  log `~/.cache/pshell/sync.log`; local copy `~/.local/state/pshell/sync/sync.db`.
- **Python**: a venv with `automerge==1.0.0rc1`, made once by `daemon.py
  install` (`~/.local/share/pshell/sync-venv`, with the system's packages for
  aiohttp). Two quirks of that release are worked around in `textdoc.py`.
- **A round** (`engine.py`): take in what changed on disk since the last
  round (compared with what was last on disk, so only edits made here go out:
  a changed field gets a new clock, a vanished id `_deleted`, changed text goes
  into its Automerge document); fetch from pcore and merge; write the files
  when the result differs; send. Rounds run 1.5 s after a watched file
  changed, at once when pcore's `sync` event names a collection another device
  changed, and every minute.
- **Offline**: the outbox and the documents wait in sync.db; nothing local is
  lost. A device that never reached pcore takes nothing in before it did.
- **Joining** with its own copy: when pcore already has a text, pcore's stays
  in the file and the local one is kept beside it – a note `<title> (<host>)`,
  a file `<name> (conflict <host> <date>).md`. Two devices never double a text:
  every document starts from the same first change (`textdoc.genesis`).
- **Deleted elsewhere**: a file goes to the trash (`gio trash`), a note out of
  notes.json.
- **Shelves**: which shelves there are, open or closed, and what lies on them
  are the same everywhere; where a shelf stands (output, x, y, docked, grid)
  and the shelf settings stay each device's. A shelf from elsewhere comes
  without a place and `Shelf.placeStrays` puts it on the focused screen.
  Files go through the NAS (`/Shelf/.pshell/<thing>/<name>`, up to 100 MB)
  and land in the stash on the others (`shelf/sync/<thing>/`); folders and
  bigger files stay on their device only. Link previews are made again on
  each device. Shelf.qml reloads shelf.json when it changed and it was not
  its own write.
- **Progress**: a video or PDF is known by kind, name and size; where it lies
  goes along as a NAS path (`nas:/…`, under the NAS mount), a path below home
  (`~/…`) or as it is, and is looked for there on the other device with the
  same size. What is not there yet is kept and written once it is. Zoom, fit,
  night and subtitles stay each device's. Nothing is deleted elsewhere; a
  round for a local change waits 30 s (a player saves often).
  The fast reader's texts (reader.json `texts`, Reader.qml) go along with
  where they stood; written back, the newest 20 and that device's settings
  stay. The Work app reads and writes the same records (docs/work-app.md).
- **Streams**: the records the daemon exports are the PC's and go when they
  leave the export; progress (`w:`) goes the other way when its `at` is newer
  than the export's, decisions (`do:`) run once through the daemon's
  `phoneApply` and are then deleted; what else the phone writes stays. Without
  the daemon they wait (nothing is taken as seen). A round waits 5 s.
- **Games**: each PC's export names its host; its records (`pc:<host>`, `g:<host>:…`) are its own and go
  when they leave the export, the other PCs' are left as they are. Nothing comes back from the phone.
- **Many records**: the outbox goes to pcore in parts of ≤ 200 records and
  about 400 KB (pcore takes 500 and a body of 1 MB).
- **Compaction**: after 200 changes of a document that all went out, the
  whole document replaces them on pcore.

Tests (with the venv's python, `~/.local/share/pshell/sync-venv/bin/python`):
`scripts/sync/test_sync.py` (two and three devices against pcore in-process,
every collection), `scripts/sync/test_daemon.py` (the daemon as a process in a
home of its own: watcher, pcore's event, stop).

## Vault

`scripts/sync/vault.py` (docs/core.md "Vault"): `create` on the first device
prints the recovery key once; `join` on another asks, `approve <device>` /
`deny` on one in the vault answers; `recover` (the key on stdin) lets a device
in alone; `list`, `get <id>`, `set <id> <field>` (value on stdin), `delete`.
The device's X25519 key is in the keyring (secret-tool, service pshell-sync),
else 0600 in `sync/device.key`. A field is XChaCha20-Poly1305 with
`"<id>|<field>|<epoch>"` as associated data. When a device was removed, the
daemon of the first device in the vault that notices (pcore's `vault` event,
or the minute's tick) makes the new key and encrypts everything again. Tests:
`scripts/sync/test_vault.py`.

Asking on the PC whether a new device may in (instead of `approve` by hand)
comes with the base app's UI, mockup first.

- **Identities** (`--col identities`, plugin `identities`; not a collection):
  `identities_vault.py` puts the saved identities of identities.json into the
  vault record `identities`, a field `i_<id>` each; the first round on a PC
  moves what it has (an identity the vault holds already stays as the vault
  has it). What changed elsewhere goes to `identities-in.json` ({seq,
  changes}) for Identities.qml, which acknowledges it (`vaultSeq` in
  identities.json); until then the PC's file is not compared. Checked when
  identities.json changes and every minute; a PC not in the vault is asked
  again every 10 minutes. The Messages app reads the record through netcore
  (`secret("identities")`). Tests: `scripts/sync/test_identities_vault.py`.

- **Rhymes**: the library (`~/Music/Lyrics`) on every device and the phone;
  sound files through the NAS (`/Lyrics/.pshell/<folder>/…`, up to 200 MB),
  fetched on the others into the song's folder (a failed download is tried
  again next round). Line starts go as `[line, time]` pairs and are matched
  again to the merged words. After writing, the adapter says which songs it
  changed in `$XDG_RUNTIME_DIR/pshell/rhymes-sync.json`; the Rhymes window
  takes them in (a save merges what came meanwhile: `base`). A day's `keep`
  from the phone runs `rhymes.py keep` once per PC.

- **qtrack**: `scripts/sync/qtrack_sync.py` (docs/work-app.md). The adapter adds a `uid` column to
  `sessions` (old ones `l<created_ts>`, the same on PCs that merged their history), writes what came
  from elsewhere into tracker.db unless that session or row changed here since its last read, keeps
  one timer running (the one started last) and writes the phone's running focus session to
  `focus.json`. Sending a day to Teamwork takes the day's `lock` on pcore first and reads the day's
  bookings from it (qtrack-local `sync-teamwork` while the daemon keeps `qtrack`, and the Work app),
  so no range is booked twice. Tests: `scripts/sync/test_qtrack.py`.
- **Screen time**: this PC's last two weeks, in steps of five minutes; the other devices' records
  are left alone. The Work app adds the phone's.
- **Words**: the history of the launcher's `>d` and `>t` and of the Words app. The adapter writes
  the files only when they differ (both services watch them); `recent` in dictionary.json follows the
  history. What a service drops from its file (past its 100) is deleted everywhere. Tests:
  `scripts/sync/test_words.py`.
- **Health**: Breaks.qml's days (water, glasses, screen, breaks, air pressure) and the headache log
  with the Health app (docs/health-app.md). A headache from the phone (strength, where, what was
  taken) is written into breaks.json under its day; Breaks.qml watches the file and reloads unless
  a change of its own waits to be saved – a headache it wrote over is put back next round, never
  deleted everywhere (`deletes = False`; only the app's `_deleted` removes one). The watch's days
  and nights: whichever device fetched them, the record with the newer `at` wins; newer ones from
  pcore go to the phone daemon (`health add`, over its socket), so `>watch` sees what the phone
  fetched. Tests: `scripts/sync/test_health.py`.
- **Chats**: the launcher's AI chats (`AiChat.qml`, which now watches its file and takes in what
  came, except the chat answering here) and the AI Chat app's (docs/chat-app.md), one record per
  chat and per message; claude/… and codex/… models become provider and model. A message is cut
  until its record fits pcore's 64 KB; an answer still streaming is not sent, a chat changed here
  after the round began is left alone. The record `default` becomes `ai-default.json`, which
  `AiActions.qml`, `todos/classify.py` and `messages/assist.py` follow. Tests:
  `scripts/sync/test_chats.py`.

- **Mail**: Mail.qml keeps snoozed chats, drafts and the notify levels in
  mail-shared.json (the account it shows and the outbox stay in
  mail-kept.json, which held all of it before and is taken over once) and
  takes the file in when it changes. A draft written on the phone comes as
  text and is written as the panel's HTML; one written on the PC goes as its
  HTML and its text. Customers: customers.json keeps the panel's order, a new
  one goes last; addresses are lower case. Tests: `scripts/sync/test_mail.py`.

- **Files**: only the file manager's tags, favourites and collections go
  through sync; views, searches, notes, what was opened and the chooser
  stay on the PC. Paths below the home are written `~/…` and come back
  below the other PC's home. FileLibrary.qml takes the file in when it
  changes. Tests: `scripts/sync/test_files.py`.

- **Music**: playlists are `.m3u8` files of songs below the NAS mount, so the
  desktop player opens them as they are; `#PSHELL:<id>` in the file keeps the
  id, a playlist made on the PC without one is `p:<hash of its file name>`.
  Lines outside the mount stay in the file, on that PC only. A file deleted
  goes to the trash elsewhere; renamed on the phone, the file is renamed. The
  PC's recognized song (song.json) goes out once per song as `f:<hash>` (the
  phone's id: sha1 of `title\nartist`, lower case); found songs are never
  deleted by a PC, only by the phone (its history). lyrics.json holds only
  whether the media panel's lyrics are folded out and stays each device's;
  music-session.json is not synced yet (plan: `progress`). Tests:
  `scripts/sync/test_music.py`.
