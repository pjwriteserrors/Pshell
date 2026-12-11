# Messages (`mobile/apps/messages`)

The feature app for mail (`dev.pshell.messages`, launcher name "Messages"), native Jetpack Compose
after `docs/mockups/messages-app.html` (nine screens: Chats with mailbox chips, Chat with parcel
numbers, Mail assistant, Snooze, Mailboxes, Customers, Newsletters, Identities, Widgets; English like
the shell). Four tabs: Chats, Customers, Letters, Identities. Plan: `docs/mobile-apps.md` ›
"8. Nachrichten" and "Reihenfolge" step 9. WhatsApp is not part of it. On the PC: the Messages panel
(`core/services/Mail.qml`, `MailAssist.qml`, `Customers.qml`, `Newsletters.qml`,
`Identities.qml`), the mail daemon `scripts/messages/`.

- Build: `cd mobile && timeout 900 ./build.sh :apps:messages:assembleDebug --max-workers=2` →
  `mobile/apps/messages/build/outputs/apk/debug/messages-debug.apk`; tests
  `./build.sh :apps:messages:testDebugUnitTest --max-workers=2`. Checklist:
  `docs/testing/messages-app.md`.
- No sign-in of its own: the base app (`:lib:link` `CoreConnection`) says where core is, lends its
  device token, the palette, the links to the PCs and the vault (`secret("identities")`, netcore
  with ICore version 3 and `dev.pshell.messages` in `VaultRead.SECRETS`). Signed like `:core`.

## Where things are

The mailboxes are read by the PC's mail daemon (Outlook through Graph, Gmail and IMAP); the phone
holds no mail password. What the user decides about mail – snooze, drafts, notify levels,
customers – is shared through pcore, so every PC and the phone agree and the phone has it with no
PC on.

```
phone ── topic `messages` (snapshot: accounts, chats, archived, open chat, outbox) ──▶ PC MessagesTopic.qml ── Mail.qml ── daemon.py
      ── calls open/read/flag/archive/remove/send/assist/summarize/attachmentFile ──▶
      ◀── /blob/… (attachment) through the base app's link
      ── uploadTicket ──▶ MessagesTopic ── files.ticket (phone daemon); PUT /upload?ticket ──▶ ~/.cache/pshell/messages/outgoing/<id>/
phone ── lib:nas: big files → /Shared/Mail/<day>/, POST /api/shares ──▶ the link goes in the mail's text
phone Records ◀── sync `mail` (z: snooze, d: draft, n: notify level) ──▶ adapter MailShared ◀──▶ mail-shared.json ◀── Mail.qml (watches it)
phone Records ◀── sync `customers` ──▶ adapter Customers ◀──▶ customers.json ◀── Customers.qml (watches it), daemon.py (importance)
phone ── secret("identities") (netcore decrypts) ◀── vault record `identities` ◀── identities_vault.py ◀──▶ identities.json (Identities.qml)
phone ── topic `identities` (look, create; the newest code) ──▶ IdentitiesTopic.qml
phone ── topic `newsletters` (unsubscribe ids) ──▶ NewslettersTopic.qml ── newsletters.py
phone ── POST /api/watches {kind: parcel, number, carrier, title} ──▶ pcore ──▶ Calendar app › Parcels
```

### What syncs through pcore, and why

- **Snooze, drafts, notify levels** (collection `mail`): small, the user's decisions, needed on
  every device and on the phone without a PC; a snooze set on the phone must hide the chat on the
  PC and come back there (the PC marks it unread when it is due).
- **Customers** (`customers`): customers.json had no other home; the phone shows them, adds people
  from a chat and makes new ones.
- **Not the mail**: the mailboxes are the mail's home and every PC reads them; copying them to
  pcore would put a second, unencrypted mailbox on the Pi. The phone keeps the PC's last snapshot
  (`messages.json`: accounts, the newest 200 chats, the archive) and the mails of the last 40
  chats opened (`threads.json`), so with no PC on it shows what it last saw (a chip with the time).

## Shell side (topic `messages`, owner shell, plugins `messages`, `mail`)

`core/phone/MessagesTopic.qml`. Snapshot as before, plus

- `accounts[]`: `label`, `own` (the mailbox's addresses and aliases: the From choice), `notify`
  (the level, `Mail.levelOf`)
- `chats[]` and `archived[]` (chats whose mails lie only in the archive, newest 100): `folders`
  (inbox, sent, archive, other), `important`, `customer` (id), `from` (who wrote last), `until`
  (snoozed until, ms)
- `helping`: the chat the phone's assistant writes for

Calls, besides the old ones (open, close, read, flag, archive, remove, snooze, wake, send, …):

- `send {key, account, from, to, subject, text, reply, mode, files, nas}`: `from` an alias of the
  mailbox (IMAP only; Outlook sends as the mailbox); `files` paths the phone uploaded (only
  under `~/.cache/pshell/messages/outgoing/`), `nas` NAS paths attached from the PC's mount
  (`Nas.localPath`; fails while it is not mounted). Text may be empty when there are files;
  links in it become `<a>`.
- `uploadTicket` → `{ticket, folder}`: a folder of its own for one mail's files, by a ticket of
  the phone daemon's files feature (`PUT /upload/<name>?ticket=…`, 30 minutes, silent on the PC)
- `assist {chat, text, whole, speed, draft}` → `{text, model, default}` (whole mail) or
  `{greeting, thanks, closing, model, default}` (only greeting and closing); `summarize {chat,
  speed}` → `{text, model, default}`. The chat must be open. `speed: fast` takes the fastest
  installed Ollama model, `good` the AI default (`ai-default.json`, the AI Chat app's) – the label
  says which. Runs `scripts/messages/assist.py write|frame|summarize`.
- `attachmentFile {chat, message, attachment}` → `{file: "/blob/…", name}`; the app streams it
  through `CoreConnection.stream` into its cache and opens it.
- `notify {account, level}`: sets the level right away on the PC (the app writes the record; this is
  for the old app).

## Important, and the notify level

Each mailbox has a level, the same on the PC and the phone: **Important only** (default), **All**,
**Never**. "Important" is decided by `scripts/messages/importance.py` from what the daemon knows:
a mail that came in unread and is from someone of a customer, or sent with high importance, or
addressed To one of the mailbox's own addresses (not only Cc or a list) and neither automatic (out
of office, notifications) nor from a newsletter sender (`newsletters.py` found it with
List-Unsubscribe) nor in Outlook's "Other". The daemon marks each chat (`important`) and each
incoming mail; `Mail.qml` toasts only what the level lets through, and so does the app
(`Notify.due`, plus someone of a customer by the synced customers).

## The app

- **Chats**: chips All · n and one per mailbox (Work = Outlook, Private = Gmail, else where it is);
  a folder picked in Mailboxes shows as a chip. Customer chats show the customer and a tag, a
  snoozed one "Snoozed until …". Long press: snooze. FAB: a new mail.
- **Chat**: bubbles by day, attachments (open), tracking numbers (`Tracking.find`: UPS 1Z…, DHL
  00340… / JJD… / XX…DE, Hermes H…, and plain DHL 12/20, DPD 14, GLS 11/12, Hermes 14/16 digits only
  after "Sendungsnummer", "tracking number" …) → "Track in Calendar" (core's watches). Draft reply,
  Summarize, From (the mailbox's addresses), Reply; the text is kept as a draft on every device.
  ⋮: Mark unread, Flag, Wake, Archive, Delete, Customer.
- **Mail assistant**: what it should say, Whole mail / Only greeting and closing, Fast / Good, the
  model and "default"; Again, Use (into the reply).
- **Snooze**: Later today (18:00, after 17:00 three hours on), Tomorrow 09:00, Next week Monday
  09:00, Pick a day.
- **Mailboxes**: folders with unread (to the chat list), Notify level.
- **Customers**: people, last contact, unread; the picked one's people with their newest chat; +
  makes one, long press renames, unticks people, deletes.
- **Letters**: the newsletter senders; ticked ones are left only on the tap of "Leave n".
- **Identities**: from the vault; the picked one with Mail, Phone, Born (tap copies) and the newest
  code its mailbox or number received (from the PC, which reads the inboxes while the phone looks);
  + makes a new one on the PC.
- **Widgets**: Unread (count, per mailbox), Recent (newest three chats).
- **Notifications**: every 15 minutes (WorkManager) and while the link is up: chats with new mail the
  level lets through, Mark read.

## Attachments from the phone

After `docs/mockups/messages-attachments.html` (`ui/Attach.kt`, `data/Attach.kt`,
`data/Outbox.kt`).

- **The clip** opens a sheet: Photos (the photo picker), Camera (a photo into the app's
  `files/camera/`), Files (the document picker), NAS (browsed through `:lib:nas`, files tick)
  and the newest photos of the phone to tick (`READ_MEDIA_IMAGES`, asked once; without it the
  row is not there). Picker URIs are kept with a persistable read grant.
- **Chips** above From: thumb or icon, name, size (" · NAS" for one of the NAS), ×. `MailPlan`:
  a mail carries at most 18 MB of files (Gmail and Outlook take about 25 MB, the encoding adds
  a third); the smallest go in first, what does not fit is outlined amber and goes as a NAS
  link, with one line saying so. The mail daemon holds uploads from the phone to the same limit
  (`PHONE_LIMIT`).
- **Send** puts the mail into the app's outbox (`outbox.json`) and shows the bubble at once
  with its pictures, files ("NAS link" for the big ones), a bar and "Sending · x of y MB"
  (bytes the phone uploads). Then, in turn: big files to the NAS (`/Shared/Mail/<day>/<name>`,
  resumable, a download link for 30 days: the public one when the NAS has public shares, else
  the home one) and their links below the text; a big NAS file is only shared; the rest up to
  the PC (`uploadTicket`, `CoreConnection.upload`); then `send` with `files` and `nas`. What is
  done is kept per file, so another try goes on where the last one stopped (a different PC:
  the uploads again). Files that go in the mail are copied into the app on Send. Every answer
  of a chat goes this way now, with files or without; the new-mail screen still sends directly.
- **Offline**: no PC, a link timeout or the NAS not reachable → "Waiting for a PC"; it goes when
  a PC links (the app collects `core.pcs`) or from the 15-minute worker. Other failures say
  "Not sent · …"; a tap: Try again, Don't send. A sent bubble stays until the chat shows the mail
  (at most two minutes).
- **Drafts**: the text stays the draft on every device as before; the picked files of an unsent
  mail stay on this phone (prefs `picks`, per chat) – they are the phone's files, and pcore
  carries no files.
- On the PC the daemon deletes a mail's upload folder once it went, and folders older than a
  week when it starts.

## Identities in the vault

`scripts/sync/identities_vault.py`, run by the sync daemon (`--col identities`, plugin
`identities`): the saved identities go into the vault record `identities`, one field `i_<id>` each
(who, the mailbox's address and password, the number and where its SMS are read; not the mails, not
the sign-in token). The first round on a PC is the migration; identities.json stays the PC's working
copy. Changes from elsewhere come through `identities-in.json` ({seq, changes}), which
`Identities.qml` takes in and acknowledges (`vaultSeq`). The record is one vault record of at most
64 KB: about 50 identities.

## Tests

- JVM (`:apps:messages:testDebugUnitTest`): `AttachTest` (what goes in the mail and what as a
  link, the line, links in the text, chips, sizes and progress, free names, the outbox entry
  kept and restored, what waits and what fails), `ThreadsTest` (days, times, chats by mailbox/folder,
  folders, customer history, the snapshot), `TrackingTest` (DHL/DPD/Hermes/UPS/GLS, what is not a
  tracking number), `SnoozeTest`, `SyncTest` (ids like the adapters, records, notify levels, what
  tells, identities from the vault).
- Python: `scripts/messages/test_messages.py` (importance, chats with folders and the archive, the
  daemon's marks, aliases, the assistant's model choice, the phone's uploads: limit, cleared once sent, pruned after a
  week), `scripts/sync/test_mail.py` (`mail` and
  `customers` against pcore in-process), `scripts/sync/test_identities_vault.py` (migration, both
  ways, removal).

## Open

- Attachments in a new mail (the clip is in a chat's answer only).
- Folders other than inbox, sent, archive are one "Other" (the daemon syncs those roles).
- Search runs over what the phone has; the mailbox's own search is not asked.
- Outlook aliases as From.
