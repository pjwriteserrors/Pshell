# Files (PC) app – test list

Before: shell reloaded on cogi and iseeu (`quickshell ipc -c shell call shell reload`), phone
daemon restarted on both, new netcore and Files APKs on the phone, notifications allowed.

## Files

- [ ] PC chips show cogi and iseeu with a dot while linked; Phone chip.
- [ ] Places: Home, Downloads, Documents, Pictures (as the PC names them) open the folder.
- [ ] Favorites, tags (right colours, counts), collections, recent show what the PC's file manager has.
- [ ] Search finds by name below the home; the result opens like a folder.
- [ ] iseeu off: its chip shows when it was last seen, nothing else breaks.

## Folder

- [ ] Crumb: PC › Home › … ; tapping a part goes there.
- [ ] Pictures, videos and PDFs get thumbnails; others show their kind's icon.
- [ ] Sort cycles name / newest / largest; list/grid toggle is kept.
- [ ] Long press selects, tap adds more; selection bar: To phone, Shelf, Send to, Tag, ⋮.
- [ ] Back clears the selection first.

## File sheet

- [ ] Preview with pixel size for a picture, length for a video.
- [ ] View: picture, video, PDF open in the viewer after the progress bar; a .zip opens in another app.
- [ ] To phone: lands in `Download/<PC>`, notification, Transfers › Recent.
- [ ] Open on PC opens it there; Show opens the folder with it selected.
- [ ] Shelf: on the open shelf (several open: choice).
- [ ] Send to › iseeu: the file arrives in iseeu's Downloads; Transfers shows it under Now, then Recent once.
- [ ] Share hands it to another app.
- [ ] Rename; a taken name says so; tags follow the file.
- [ ] + Tag (also a new tag), + Collection (also a new one) show on the PC's file manager.

## Downloads

- [ ] Browser · n: a download in Firefox shows live with speed and time left; pause, resume, cancel.
- [ ] Finished: To phone, Open on PC; tap: Show, remove from the list.
- [ ] Torrents · n: seeds, ↓/↑, Sequential, Seeding with ratio; ⋮ actions work.
- [ ] + with a magnet adds it on the PC (no sheet pops up there).
- [ ] A magnet link in the browser → Files → card "Add torrent on cogi" → Add.
- [ ] Phone: a file sent from the PC shows while it comes, then opens.

## Watcher

- [ ] App open while the PC downloads → ongoing notification with progress, "+1 more" with two.
- [ ] Pause and Cancel in the notification work with the app closed.
- [ ] Finished: notification with Open on PC, Show, To phone.
- [ ] The ongoing notification goes ~30 s after nothing runs.

## Shelves

- [ ] Open shelves with pictures, files, texts, links; "+n" on the others expands.
- [ ] To phone fetches the shelf's files; ⋮ Add from phone, PC clipboard, Show on PC, Close.
- [ ] Closed: Reopen; history icon lists all closed.
- [ ] Item: link opens on the phone, text copies, long press takes it off.

## Transfers

- [ ] Device cards: cogi, iseeu (online / last seen), NAS opens the NAS app.
- [ ] Send: phone files to a PC's Downloads or its shelf, progress under Now, cancel works.
- [ ] Recent: PC↔PC once, phone's own; tap shows it on the PC or opens it on the phone.

## Share target

- [ ] Share a photo → Files (PC) → cogi · Pictures: lands in ~/Pictures (by ticket).
- [ ] Share several files → Shelf: on the shelf.
- [ ] Share a link → Open on cogi; a text → Shelf.
- [ ] Share a magnet text → app opens on Torrents with the card.

## From the PC

- [ ] Shelf › item › "to phone" on the PC (or `phonectl call files send`): netcore takes it, the Files
      app fetches it into `Download/cogi` with a notification.
- [ ] Without the Files app installed the old app (if there) still receives it.

## Widgets

- [ ] Shelf: first open shelf, + picks files for it.
- [ ] Downloads: speed, first download, percent · time left, bar; live while the watcher runs.
- [ ] Transfers: newest three.
- [ ] Wallpaper colours follow the PC.

## Sync (`files`)

- [ ] A tag made on cogi shows on iseeu's file manager (and in the app on iseeu).
- [ ] View settings and recent files stay per PC.
