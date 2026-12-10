# Files (PC) (`mobile/apps/files`)

The feature app for the PCs' files (`dev.pshell.files`, launcher name "Files", in the share sheet
"Files (PC)"), native Jetpack Compose after `docs/mockups/files-app.html` (nine screens: Files with
PC chooser, places, favorites, tags, collections and recent; Folder with thumbnails and multi-select;
File sheet; Downloads; Torrents with the "Add torrent" card; Shelves; Transfers; the download watcher;
widgets; English like the shell). Four tabs: Files, Downloads, Shelves, Transfers. Plan:
`docs/mobile-apps.md` › "7. Dateien (PC)" and "Reihenfolge" step 9. On the PC: the file manager
(`core/services/Files.qml`, `FileLibrary.qml`, `scripts/files/daemon.py`), downloads
(`Downloads.qml`), torrents (`Torrents.qml`, `scripts/torrents/daemon.py`), shelves (`Shelf.qml`) and
the PC↔PC link of the phone daemon (`scripts/phone/pshell_phone/features/pcs.py`).

- Build: `cd mobile && timeout 900 ./build.sh :apps:files:assembleDebug --max-workers=2` →
  `mobile/apps/files/build/outputs/apk/debug/files-debug.apk`; tests
  `./build.sh :apps:files:testDebugUnitTest --max-workers=2`. Checklist: `docs/testing/files-app.md`.
- No sign-in of its own: the base app (`:lib:link` `CoreConnection`) lends the links to the PCs, the
  palette and – new in ICore version 4 – uploads; it hands over files a PC sends to the phone
  (`Receive`). Needs the new netcore APK for uploads and for files the PC sends; browsing, viewing,
  "To phone", downloads, torrents, shelves and transfers work with ICore 2. Signed like `:core`.

## Where things are

Everything lives on the PCs; the app keeps only what it fetched and its own transfers.

```
phone ── topic `library` (home, places, favorites, recent, tags, collections) ──▶ LibraryTopic.qml ── Files.qml ── files daemon
      ── list / tagged / collection / search / thumb / read / info / rename / tag / collect / newTag /
         newCollection / favorite / open / reveal / upload (ticket) ──▶
      ◀── /blob/… (thumbnail, the file) through the base app's link (CoreConnection.blob / stream)
phone ── topic `downloads` (items with `source`; pause/resume/cancel/dismiss/open/reveal) ──▶ DownloadsTopic.qml ── Downloads.qml
phone ── topic `torrents` (pause/resume/remove/sequential/reveal/add) ──▶ TorrentsTopic.qml ── Torrents.qml ── torrents daemon
phone ── topic `shelves` (add/remove/close/reopen/clipboard/locate) ──▶ ShelvesTopic.qml ── Shelf.qml ◀── sync `shelves`
phone ── topic `pcs` (devices, transfers, recent; send/cancel) ──▶ phone daemon features/pcs.py ── the other PC
phone ── CoreConnection.upload (PUT /upload/<name>?ticket=…|shelf=…) ──▶ phone daemon files.py
PC ── files send ── phone.files receive ──▶ netcore ── broadcast dev.pshell.files.RECEIVE ──▶ FetchWorker
FileLibrary.qml ◀──▶ files.json ◀──▶ sync `files` (adapter FileLibraryShared) ◀──▶ the other PC
```

### What syncs through pcore, and why

- **Shelves** (`shelves`, already): one tray for every device; the app shows the PC's view of it.
- **Tags, favorites and collections** (new collection `files`, adapter `FileLibraryShared`,
  records `t:` tag, `c:` collection, `f:` favorite, `g:` a path's tags; paths below the home as
  `~/…`): both PCs see the same tags and collections. The view settings, what was opened lately and
  anything machine-specific stay in `files.json` only. The app reads them through the PC's
  `library` topic, not from pcore, so it needs a PC for them.
- **Not the files**: the PC is their home. "To phone" lands in the phone's `Download/<PC>`, the
  viewer's copies in the app's cache (at most 1 GB, the oldest go first), thumbnails on disk (200 MB).

## Shell and daemon side

- `library` (owner shell, plugins `filemanager`, `phone-files`): snapshot gains `places`
  (Home, and Downloads/Documents/Pictures as the PC names them, when they exist), `collections` on
  every entry. New calls: `thumb {path, size}` → `{url}` (the files daemon's thumbnail as a blob,
  "" for none or after 8 s), `read {path}` → `{url, name, size, mime}`, `info {path}` →
  `{width?, height?, duration?, pages?}`, `rename {path, name}` → `{path}` (fails `exists`; tags
  follow), `collect {path, id}`, `newTag {name, color?}`, `newCollection {name}`, `upload {folder}`
  → `{ticket}` (the daemon's `files ticket` for that folder).
- `downloads`: items gain `source` (the browser's name, `torrent`, `boost`); Browser is every
  source but `torrent`.
- `torrents` (new, owner shell, plugin `torrents`): `{connected, down, up, destination,
  torrents[{hash, name, phase, progress, done, size (-1 before metadata), down, up, seeds, peers,
  eta, ratio, sequential, destination, added, finished, error}]}`; `add {uri}` adds a magnet or
  torrent link straight away with the default folder (no sheet on the PC) → `{hash, name, exists?}`.
- `pcs` (phone daemon): no longer local – phones see `devices`, `transfers` (with `label`) and the
  new `recent` (last 20, kept across restarts: other PC, direction, label, count, size, at,
  failed, stopped, `paths` on the receiving end); `send` and `cancel` also for phones. A transfer
  is told by both ends; the app shows it once (same ends and label within 90 s, the receiving end's
  line, which knows where it landed).

## The app

- **Files**: PC chips (with a dot while linked) and Phone; places, favorites, tags (colour of the
  shell's role), collections, recent. Search (by name below the home). Phone: what came from the
  PCs, Send files.
- **Folder**: crumb from the PC and Home, folders as a list, files as a grid of thumbnails (or a
  list), sort (name, newest, largest), long press selects: To phone, Shelf, Send to (Phone, the
  other PCs through `pcs send`, a shelf), Tag, ⋮ (Collection, Open on PC, Show on PC, Rename).
  Tags, collections and search results use the same screen.
- **File sheet**: preview with size (pixels or length), View, To phone, Open on PC, Show, Shelf,
  Send to, Share (a cached copy to another app), Rename; the file's tags and collections, + Tag,
  + Collection. Folders are the favorites (as in the file manager), so a file has no star.
- **Viewer**: the file into the cache with a progress bar, then `:lib:viewer` (pictures, video and
  audio, PDF); anything else opens in another app.
- **Downloads**: chips Browser · n, Torrents · n, Phone; the speed and how many run; pause,
  resume, cancel; Finished with To phone and Open on PC (tap: Show, remove from the list). Torrents
  with seeds, ↓/↑, Sequential, Seeding with ratio; ⋮ Pause/Resume, Sequential, Show, Remove (with
  files). + adds a magnet or torrent link; a magnet opened or shared shows the card "Add torrent on
  <PC>". Phone: what comes to the phone, then opens there.
- **Shelves**: every open shelf with its items (pictures as thumbnails, files, texts, links),
  To phone for its files, ⋮ Add from phone, PC clipboard, Show on PC, Close; Add; Closed with
  Reopen (history icon: all closed ones).
- **Transfers**: the PCs (online or when last seen; tap shows its files) and the NAS (opens the NAS
  app); Now (PC↔PC from `pcs`, the phone's uploads and fetches, cancel); Recent (both, newest
  first; tap shows it on the PC or opens it on the phone); Send: files of the phone to a PC's
  downloads or its shelf.
- **Share target**: files → a PC's Downloads, a shelf, a place or a favorite folder (by a ticket);
  a magnet or `.torrent` link → the Downloads tab with the card; a link → Open on the PC or a shelf;
  a text → a shelf.
- **Download watcher**: a foreground service while a linked PC downloads (started by the app
  while it is in front, and by the 15-minute check when Android allows it): the first running
  download, speed, time left, "+n more", Pause, Cancel; a finished one: Open on PC, Show, To phone.
  Stops 30 s after nothing runs.
- **Widgets**: Shelf (the first open shelf, + adds files from the phone), Downloads (speed, the first
  download with percent and time left; live while the watcher runs, else every 15 minutes),
  Transfers (newest three).

## Tests

- JVM (`:apps:files:testDebugUnitTest`): `FormatTest` (sizes, part of a whole, times, ETAs, torrent
  links), `ModelTest` (library with and without places, entries, downloads/torrents, shelves and ids,
  the widget's summary), `TransfersTest` (which PC, one transfer told by both PCs, running transfers,
  the phone's list). `:lib:link` `WireTest` (query, `Receive.blobOf`), netcore `ProtocolTest`
  (`phone.files receive`, the answer, the upload URL).
- Python: `scripts/phone/test_daemon.py` (`FilesApp`, `TorrentsOff`,
  `OtherPCs.test_the_phone_sees_transfers_and_sends`), `scripts/sync/test_files.py` (the `files`
  collection both ways).

## Open

- The phone's own downloads (Android's) in the Downloads tab: only what the PCs sent shows there.
- Tags and collections without a PC (they are on pcore now, the app does not read them there).
- The NAS card has no live state; uploading to the NAS stays in the NAS app.
- Video is fetched whole before it plays (no streaming over the link).
- A rename that fails before its job starts is answered only by the timeout.
