# NAS (`mobile/apps/nas`)

The feature app for pshell-nas (`dev.pshell.nas`, launcher name "NAS"), native Jetpack Compose after
`docs/mockups/nas-app.html` (all eight screens; English like the shell). Plan: `docs/mobile-apps.md` ›
"6. NAS". The viewers are a library of their own, `:lib:viewer` (`mobile/lib/viewer`), for the future
Files app too.

- Build: `mobile/build.sh :apps:nas:assembleDebug --max-workers=2` →
  `mobile/apps/nas/build/outputs/apk/debug/nas-debug.apk`; tests
  `mobile/build.sh :apps:nas:testDebugUnitTest :lib:viewer:testDebugUnitTest --max-workers=2` (sizes,
  days and counts, video titles, by-date folders and renaming, upload jobs and their resume state, the
  NAS's JSON (entries, duplicates, `du` with kinds, tasks, shares, kv backups, status), largest folders and
  the storage legend, "a year ago", months and albums, the progress ids as the shell makes them, HLC
  clocks; in the lib: subtitle files beside a video, times, PDF marks, read-aloud pieces). Checklist:
  `docs/testing/nas-app.md`.
- No sign-in of its own: the base app (`:lib:link` `CoreConnection`) says where core is, the account,
  the device token and the palette, and links the PCs. Signed with the same key as `:core` (the debug
  key), so the signature permission holds. Without netcore one button opens or installs it.
- **Where the NAS is** (`data/Nas.kt`, `Where`): beside core (the same host as core's answering
  address, port 8096), then the last one that answered, home `192.168.178.22:8096`, VPN `10.8.0.1:8096`
  (emulator `10.0.2.2:8096`); `GET /api/hello` decides, and only the server id seen first is trusted.
  Looked for again when core's address changes or a connection fails.
- **Token**: every request carries `Authorization: Bearer` with the base app's device token; the NAS asks
  core (`/api/verify`, service `nas`). A device without the `nas` scope (the base app's own device has
  `core: read` only) gets 401: then a linked PC is asked for a NAS token (`nas token {fresh}` through
  `CoreConnection.call`, as the old phone app did; the daemon mints one through the NAS/core) and it is
  kept encrypted (`Secrets`). A kept token the NAS refuses is renewed once per 10 minutes.
- Data (`data/Repo.kt`): the last answers as JSON in `files/cache/` (`recent`, `favorites`, `status`,
  `du`, `dupes`, `trash`, `shares`, `tasks`, `backups`, `yearago` + its cover picture, `ls-<hash>` per
  folder), so the app and the widgets start with them offline. Refreshed when the app comes to the front,
  on pull, while a screen is open (Activity every 3 s while a task runs, else 20 s) and every 30 min in the
  background (`RefreshWorker`).

## Screens
- **Files**: Recent (`/api/recent`; a video with progress shows "38 % watched"), the crumbs, the folder
  (`/api/ls?counts=1`: folders show "42 items"/"7 folders"), offline files marked green, shared ones with
  a link. A tap opens a folder or the viewer; a long press: Offline, Favourite, Share link (`POST
  /api/shares`, handed to the share sheet), Open with, On PC (`nas open {path}` on the preferred PC),
  Rename, Delete (to the NAS trash). Search (`/api/search`), the menu's New folder, Upload (system file
  picker → the background upload into this folder).
- **Share to NAS** (`ShareActivity`, ACTION_SEND/SEND_MULTIPLE for any type): the sheet over the app that
  shared – "Save 14 photos", their thumbnails, Last used, the NAS's favourite folders, Browse… (a folder
  picker), By date (`/YYYY/MM` by when each was taken), Rename ("Urlaub 01.jpg" …), Delete originals (only
  when all are MediaStore pictures/videos), New folder; "Save · 86 MB". Files the app cannot read later (a
  share's grant ends with the sheet) are copied into its storage first (MediaStore items with the media
  permission and documents with a persistable grant are not); the copy goes once uploaded.
- **Upload** (`work/Uploads.kt`): a WorkManager job (network required, foreground notification with
  progress), the jobs in `files/uploads.json`. The NAS's resumable upload (`POST /api/upload` resumes the
  same path and size, 4 MB chunks, a 409 goes on at the NAS's offset); pause/resume per job in Activity;
  missing folders are made. Finished with Delete originals: a notification opens Android's own delete
  question (`MediaStore.createDeleteRequest`). Finished jobs go after a day.
- **Photos**: search (a person's or place's name → their photos, else meaning search `semantic=1` over
  pictures), All · People · Places · Albums (the folders with pictures, dated subfolders folded in, the
  camera's own left out) · Videos; "A year ago" (the day a year back with pictures, or the nearest within
  three days, its place and count); the months (`/api/photos`, 400 at a time) with "all saved" / "N to
  save" from camera backup, else the count.
- **Viewers** (`:lib:viewer`):
  - Video (and audio): Media3 ExoPlayer through the NAS client (token, Range), `.srt`/`.vtt` beside the
    file (`Film.srt`, `Film.de.srt`, `Film.German.vtt`), Subtitles on/off, Skip intro and the intro on the
    seek bar when markers are known (none are on the NAS yet: hidden), Picture (PiP), On PC, Offline;
    landscape and PiP show only the picture. Progress goes to pcore's sync collection `progress` (the
    shell's record: id `v-sha1(kind|name|size)`, `where: nas:/…`, pos/dur in seconds, watched at 93 %) every
    10 s, on pause and when left, and it starts where any device left it. On PC: the pause sends the
    progress, then `nas open {path}` on the PC (its player resumes from the synced progress).
  - Pictures: swipe through the folder's pictures (or the timeline's), pinch/double-tap zoom; Open with,
    On PC.
  - PDF: `PdfRenderer`, pages one under the other; search, Read (TTS from the page on) where the system's
    PDF module has text (extension level 13: Android 15, or 11+ updated); marks (a marker pen, kept per
    file in `files/marks/`); "Page 3 / 9" synced like the shell (`progress`, kind pdf); Ask and Summary
    through the NAS's `describe` task (Ollama on the PC worker; shown only while a worker is connected,
    the worker's name beside the answer); Sign: the drawn signature goes to `/.pshell/signatures/<id>.png`
    and the NAS's `pdf` task `sign` puts it on the page, the signed copy lands beside the file.
  - Anything else: fetched (or the offline copy) and handed to another app.
- **Activity**: Uploads (the jobs with pause/resume; a long press removes one) and Camera backup (a tap:
  On, Wi-Fi only, While charging – to `/Phone photos/YYYY/MM/` like the old app, which is why nothing is
  sent twice); the NAS's tasks (`/api/tasks` without the automatic ones: running with progress, waiting for
  the PC, done, failed; × cancels a waiting one); Backups from the NAS's kv `backup/<host>` (green when ok
  and newer than two days) with Now for a linked PC (`nas backup` on it) and this phone's photos.
- **Storage**: used of total (`/api/status`), the bar and legend by kind (`/api/du?kinds=1`: Videos,
  Photos, Music, Other), Duplicates (`/api/dupes`: groups, a copy to the trash), Shared links (active and
  upload links; a tap shares the link again, × ends it), Offline on this phone, Trash (restore, Empty), the
  largest folders (a top folder or its child that holds ≥ 70 % of it).

## Widgets (Glance, from the cache)
- **A year ago** (2×2): the cover picture (the thumbnail kept as a file) and the place; opens those pictures.
- **Upload** (2×1): "9 of 14 photos" and the bar while uploading, else the last job.
- **Storage** (2×1): percent used and free.
- **Recent files** (4×2, resizable): the newest files, a video's progress; a row opens the file.

## Server changes made for it (nas/server, tests in nas/server/tests)
- `GET /api/ls?counts=1`: folders carry `items` and `folders` (what they hold directly).
- `GET /api/du?kinds=1`: `kinds: {image|video|audio|…: {size, count}}` from the index.
- `pdf` task, op `sign`: `image_path` (a NAS path) is fetched as the signature.

## Open
- Phone daemon: `nas backup` (start `nas.py call backupnow` on that PC) – the app's Now calls it, until
  then it answers `unknown-action`.
- Backups in the storage bar (restic repositories are outside the indexed tree); per-device backup
  details (sets, game saves, folder sync pairs).
- Intro markers on the NAS (the shell finds intros on the PC only); subtitles by Whisper from the phone
  (a `transcribe` task type does not exist on the NAS).
- Picture ratings, simple edits, Upscale/Describe for pictures, tasks started from the phone (types of
  `/api/tasks/types`); places on a map; naming people.
- Upload links (`kind: upload`) made from the app; share expiry and password.
- The NAS's event socket (`/api/events`) for live lists instead of polling; versions/snapshots; Wake PC.
- PDF marks on the NAS or in sync, so the PC sees them; text selection.
- Music from the NAS (in the old app, planned for the Music app).
- The web part of the plan (portal split).
