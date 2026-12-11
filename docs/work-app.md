# Work (`mobile/apps/work`)

The feature app for work (`dev.pshell.work`, launcher name "Work"), native Jetpack Compose after
`docs/mockups/work-app.html` (all eight screens: Track, Start, Days, Day, Todos, Agents, Focus,
Widgets; English like the shell) and `docs/mockups/work-notes-reader.html` (notes, reader). Four
tabs: Track, Days, Todos, Agents; Start, Day, Focus, a note and the reader open over them. Plan: `docs/mobile-apps.md` › "9. Arbeit" and "Reihenfolge" step 9.

- Build: `cd mobile && timeout 900 ./build.sh :apps:work:assembleDebug --max-workers=2` →
  `mobile/apps/work/build/outputs/apk/debug/work-debug.apk`; tests
  `./build.sh :apps:work:testDebugUnitTest --max-workers=2`. Needs the netcore APK with ICore
  version 3 (`secret`) for Teamwork. Checklist: `docs/testing/work-app.md`.
- No sign-in of its own: the base app (`:lib:link` `CoreConnection`) says where core is, lends its
  device token, the palette, the PCs' links and – new – one vault secret. Signed like `:core`.

## How it fits together

```
qtrack-local ─ tracker.db ◀─▶ sync daemon (adapter Qtrack) ◀─▶ pcore sync `qtrack` ◀─▶ Work app (Records)
                                   │ focus.json ─▶ Notifs (do-not-disturb)
screentime.json ─▶ sync daemon (adapter ScreenTime) ─▶ pcore sync `screentime` ◀─ Work app (UsageStats)
~/todo/Tasks.md ◀─▶ sync daemon (TextFolder) ◀─▶ pcore sync `todo` (Automerge) ◀─▶ Work app (TodoText)
notes.json (Notes.qml) ◀─▶ sync daemon (NotesJson) ◀─▶ pcore sync `notes` (body Automerge) ◀─▶ Work app (Notes)
reader.json `texts` (Reader.qml) ◀─▶ sync daemon (Progress) ◀─▶ pcore sync `progress` ◀─▶ Work app (Reading)
shell topics over the PC link: agents (reply, question), breaks (water, eye break), timer (guess), todos add,
  reader read (text, id, title, index: "On the PC")
vault record `teamwork` ── netcore ICore.secret (only dev.pshell.work) ──▶ Teamwork API, straight from the phone
```

## Time tracking through sync (`qtrack`)

The PC's tracker stays qtrack-local and its `tracker.db`; nothing in the shell reads anything new.
`scripts/sync/qtrack_sync.py` turns the database into records of the user-scoped collection
`qtrack` and back, `adapters.Qtrack` runs it in the sync daemon (Sync.qml adds `qtrack` while the
plugin `qtrack` is on):

| Record | Fields |
| --- | --- |
| `s:<uid>` a session | `p`, `d` (project, description), `task`, `tproj`, `tname`, `tpname`, `turl`, `bill`, `created`, `updated`, `by` (the device it was started on), `run` {state, started, paused, stopped, segs `[[start, end\|null], …]`} |
| `d:<YYYY-MM-DD>` a day | `c_<h>` {p, d, at} a checked entry · `o_<h>` {p, d, s, e, at} a shifted one · `t_<h>` {p, d, task, rs, re, log, at} a range booked in Teamwork · `lock` {by, until} while a device sends the day |
| `f:<id>` a focus session | start (ms), minutes, end, uid, p, d, dnd, by |

`<h>` is the first 16 hex characters of sha1 over the normalised parts joined by `\x1f` (`p, d` for
`c_`/`o_`; `p, d, task, rs, re` for `t_`). A row that goes becomes a null field; a session that goes
is `_deleted`.

- **uid**: the adapter adds a `uid` column to `sessions` the first time it runs (qtrack-local
  itself changes no schema; it sets a random uid on new sessions once the column is there). Old
  sessions get `l<created_ts>`, so two PCs that merged the same history (`scripts/qtrack/merge.py`)
  name them alike and pcore holds each once.
- **The timer across devices**: start on the phone → a new `s:` record with `run.state = active` →
  the PC's daemon writes it into tracker.db (pcore's `sync` event, a round within a second) →
  QtrackTimer sees the file change and shows it; stopping on the PC changes `run` in tracker.db →
  the daemon sends it → the phone shows it stopped on its next pull (when it comes to the front, a
  widget update, every 15 minutes). `run` is one field, so a pause from one device and a stop from
  another never mix; the phone only sends the fields an action changed (a pause does not undo a
  rename made on the PC).
- **One timer**: started on two devices while apart, both run after the merge. Every device (the
  adapter's `one_running`, the app's `Ops.oneRunning`) then keeps the one started last and ends the
  older one where the newer began (a paused one where it paused) – the same values everywhere.
- **Local changes win** a round: the adapter takes in what changed in tracker.db before it writes
  what came from pcore, and does not write over a session or row that changed since its last read.
- **Focus**: the phone's running `f:` record becomes `~/.local/state/pshell/focus.json`
  (`{until, start, project, description, dnd}` or `{}`); Notifs.qml turns do-not-disturb on until
  `until` ("Focus"). Works without the PC link.

## Sending a day to Teamwork without double bookings

Both senders – qtrack-local `sync-teamwork` on a PC (from the shell or the CLI) and the
app's Day screen – take the day's lock on pcore first (`qtrack_sync.SendLock`, `Repo.send`):

1. push `lock: null` with the clock `000000000000000-0000-probe` (changes nothing, answers with
   pcore's record of the day); a lock of another device that has not run out → refused
   ("<device> is sending this day to Teamwork right now");
2. push `lock {by, until: now + 180 s}`, wait 3 s, probe again: only when the lock is still its own
   it goes on (two that started at once: the later clock wins, the other backs off);
3. the probe's answer holds every `t_` field pcore has: they go into `teamwork_time_syncs` (PC) or
   the day's book (app) before anything is planned – what the other device booked is skipped,
   updated ranges are PATCHed with their timelog id;
4. after sending: the day's `t_` fields as booked here (gone ones null) and `lock: null` in one push.

qtrack-local does this only while this PC's sync daemon keeps `qtrack` (`$XDG_RUNTIME_DIR/pshell/
sync.json`); otherwise it sends alone as before. pcore away while syncing → refused (`--force`
sends anyway). The app needs pcore for sending.

## The port of qtrack-local (`data/Tracker.kt`, `data/Ops.kt`)

`day_entries`, the 15-minute rounding with its running balance (`balanced_tracking_minutes`,
`rounded_tracking_window`, `allocate_segment_tracking_minutes`), shifted times and their push
behind each other, the running entry clamped to now, the Teamwork flags, project groups and entry
numbers, `sync_ready_entries`, the create/update/skip plan of `sync_checked_teamwork_entries`,
`timelog_payload` and `tracked_days`, line by line. The zone is a fixed offset, as qtrack-local's
`LOCAL_TZ`. `Ops` has start, pause (also in the past), resume, stop, check/toggle, shift (steps of
15, start before end), description, ticket (the project label follows the ticket, bookings of the
old one go, the check and the shift move along), billable and delete (segments cut at the day's
edges), with qtrack-local's checks and messages ("already been synced …").

Tests against qtrack-local itself: `tools/qtrack_fixtures.py` runs 60 random days (several
sessions, some running or paused, from the day before, checks, shifts and bookings) and 300
rounding cases through qtrack-local's own code on a temp database (Teamwork faked) and writes
`src/test/resources/qtrack_parity.json`; `ParityTest` compares every entry (order, minutes,
ranges, flags), what is ready, the plan and the timelog payloads. After a change of qtrack's day
logic: `TZ=Europe/Berlin python3 mobile/apps/work/tools/qtrack_fixtures.py`.

## Teamwork from the phone

- **Access**: the vault record `teamwork` (fields `base_url`, `api_key` or `bearer`, `user_id`,
  `mention`), end to end encrypted. Put there once from a PC that is in the vault:
  `scripts/qtrack/qtrack-local vault-put` (reads qtrack.env). netcore opens the record for the app
  (`ICore.secret("teamwork")`, version 3; only the packages and ids in `VaultRead.SECRETS` may),
  the app keeps it in memory only.
- **Tickets**: `GET /projects/api/v3/tasks.json` with qtrack's fields; empty search = assigned to
  the user (`me.json` when `user_id` is not in the vault), otherwise `searchTerm`.
- **Timelogs**: `POST /projects/api/v3/projects/<project>/time.json`, `PATCH
  /projects/api/v3/time/<id>.json`, the payload of qtrack-local's `timelog_payload`.

## Screens

- **Track**: the running timer (ticket, name, description, ticking time, Pause/Resume, Stop, the
  device it was started on), today's tracked time, water (tap: a glass on the PC) and the eye break
  from the PC's `breaks`, today's entries (play: on with that entry; a running timer is paused
  first, as QtrackTimer.switchTo). The target starts a 25-minute focus session. FAB Start.
- **Start**: ticket search (Teamwork), "Looks like" (with an empty search the PC's TimerGuard guess
  from the `timer` topic's new `guess`, else today's last entry; while typing the recent session
  whose words fit best), description, "Without ticket" (the search text is the project).
- **Days**: the last weeks with rounded time, "n to send" / "n open" / "sent" and a bar against
  8 h; this week: tracked, screen time of all devices (`screentime` records of the PCs and this
  phone's UsageStats when allowed; tap to allow), focus sessions.
- **Day**: the rounded ranges on a bar, entries with check circles (tap), selection for the chips
  Description, Ticket (search), Shift time (start/end/both ±15) and Billable; hold to delete;
  "Send n to Teamwork · h" with the lock above.
- **Todos**: Tasks.md of the `todo` collection (Automerge, the PCs' text), groups as chips, the
  categories as headings, state icon (tap: done/open), tap the row: open → in progress → done,
  hold: title, description, state, priority, delete; "New todo" (`!`, `#group`). With a PC linked a
  new todo goes through its `todos add`, so the shell's model (`todo-ai`, Ollama) sorts it into a
  category; without one it lands uncategorised. Two more chips: Notes and Reading (below).
- **Agents**: per linked PC the `agents` topic: waiting with the agent's last question (the hook
  `scripts/agent_hook.py waiting`), quick replies Yes / No / Show diff, a reply field (typed into
  the terminal by the shell), working, done (kept an hour).
- **Agent transcript** (tap on an agent; mockup `docs/mockups/old-app-rest.html`): project · name,
  PC and state, Copy (the last answer), Show on the PC (`agents` `focus`, brings the window to the
  front), then the conversation: your messages, the agent's tool steps as one muted line each with
  an icon (a run of reads or of edits as one: "Read A.kt, B.kt", "Edited A.kt (+48 −2)"), its
  answers with `inline code` and fenced blocks; the reply field at the bottom goes the Agents card's
  way (`agents` `reply`). Read from the agent's session on the PC by the phone daemon
  (`transcript` `turns`, `scripts/phone/pshell_phone/features/transcripts.py`: the session named
  like the window, else the newest; Claude Code's `~/.claude/projects/*/*.jsonl` and Codex's
  sessions; the last 2 MB, at most 40 turns, texts cut at 4000 characters; no thinking, no tool
  output, no reminders or slash commands, no subagents). Once known the file is asked for by name.
  Read again every 6 s while open (30 s once the agent is done) and after a reply.
- **Focus**: the ring, the task, do-not-disturb on the PC (focus.json) and the phone (priority only,
  needs notification-policy access; only what the app switched on is switched off), the break
  length; End focus. An alarm ends the phone's quiet and says the break is due.

## Notes

The shell's sticky notes (Notes.qml, notes.json; `pinned` = on the PC's desktop), the same records
as the PCs: collection `notes`, fields `title`, `pinned`, `order`, the body as Automerge text (as
`adapters.NotesJson`). Chip "Notes · n": a two-column grid (pinned first, then the PC's order; a
note with a long body spans both), search by title and body, FAB "Note". The note page edits title
and body in place, saved 0.6 s after the last key and when the page goes; a new note gets an id
like the shell's (`<ms>-<n>`), lands at the end and pinned (as `Notes.upsert`). Pin, read in the
reader (title and body into "Read fast"), delete (asked). "synced HH:MM" is the last time nothing
was waiting for pcore; while the chip or a note is open the app pulls every 20 s. Offline edits
wait in the outbox and merge later (the text by Automerge, fields by their clocks). The PC's
`notes` link topic (old app) stays but is not used.

## Reader

- **Rules** (`data/Reading.kt`, ported from Reader.qml, `ReadingTest`): words split at white space,
  a lone dash stays with the word before, soft hyphens go; the pivot letter (quotes and brackets do
  not count; 1/2/3/4/5 by length); a word stays 60000/wpm ms × 2.2 after . ! ? …, × 1.5 after , ; :
  – —, + 0.06 a letter over 9 (at most 0.6). A text's id is `r-` + the first 20 hex of md5 over its
  words joined by spaces (Qt.md5 on the PC), its title the first line cut at a word (60).
- **Where texts are kept**: Reader.qml keeps the last 20 texts with where they stood in reader.json
  `texts` ({id, title, text, index, count, wpm, at}; written when a text starts, pauses, ends). The
  sync adapter `Progress` makes them records `r-…` of `progress` (`kind: read`, title, index, count,
  wpm, at; the text as Automerge text); written back it keeps the newest 20 and the settings of
  that device. The phone writes the same records (`Repo.keepReading`: now and then while reading,
  sent on pause and leaving) and keeps the newest 30 on pcore. Sync.qml runs `progress` also with
  only `fast-reader` on.
- **Reading chip**: "Continue" (started texts, newest first: minutes left at its wpm, bar, play);
  "Paste a text" (the clipboard). Share (text/plain) and the text-selection menu ("Read", alias
  `.Read`) open the "Read fast" sheet: words and minutes, preview, 250/300/400/500 wpm (kept),
  On the PC / Read here. A text read before goes on where it stood.
- **Reader screen**: the word on a fixed spot with its pivot letter red on the centre, the words
  before and after faint, guide marks, 3-2-1 before it runs, bar and "412 of 1 240", back 10
  words, play/pause, on the PC; tap the wpm to step through the speeds. The screen stays on while
  it runs.
- **On the PC**: link topic `reader`, action `read` {text, id, title, index}: the PC's reader opens
  on that word and keeps the text under the same id (`index` missing: where it stood, else the
  start). From the reader screen it goes on where the phone was.

## Notifications and widgets

- Waiting agents: a notification with the question, Reply (RemoteInput), Yes and No, sent with the
  link's `agents reply`. Pushed within seconds, also with Work closed: while a phone is linked the
  phone daemon follows the shell's `agents` and `notifications` topics itself
  (`scripts/phone/pshell_phone/features/agents.py`, hub `pinned` + `state` hook) and emits
  `agents.waiting` {window, agent, topic, question, waitingSince, host} / `agents.resolved`
  {window} to each phone. The base app hears them on its link (held by `LinkService`) and hands
  them to Work as an explicit broadcast `dev.pshell.work.AGENT` guarded by
  `dev.pshell.permission.CORE` (`lib/link` `AgentPush`, `core` `AgentsToWork`); Work's
  `AgentReceiver` posts (alerting once per notification) or cancels it and updates the list and
  widgets. Who is told follows the PC's notifications to the phone (Phone › notifications mode):
  "away" (default) only while nobody sits at the PC (locked or idle a minute) – one that started
  waiting while the user sat here is told when the user leaves –, "always", "off"; with the
  `phone-mirror` plugin off always. A told one stays until it no longer waits (answered on the PC
  or the phone, back at work, window gone); a phone that was offline hears what changed when it
  links again. The Android channel "agents" is Work's own switch. The 15-minute check
  (WorkManager) and the one when the app goes to the background stay as fallback.
- Widgets (Glance): Timer 4×1 (ticket, name, ticking time through a RemoteViews Chronometer,
  stop/resume without opening the app), Todos 2×2 (the open ones by priority), Agents 2×2
  (waiting, working), Water 1×1, Eye break 1×1 (last known numbers of the PC).

## Tests

- JVM (`:apps:work:testDebugUnitTest`): `ParityTest` (see above), `TodoTest` (parse, board and 20
  edits against the shell's own Todos.qml functions run by node: `tools/todo_fixtures.js` →
  `todo_parity.json`), `OpsTest` (the timer through a day, two timers from two devices, the day's
  edits), `SyncTest` (fields merged by their own clocks, an offline edit losing to a later one, the
  lock's answer, Teamwork's tickets and access), `ReadingTest` (the reader's rules against values
  of Reader.qml, the notes' grid), `TranscriptTest` (the turns from the PC, tool icons, times,
  inline code and fenced blocks).
- JVM: `PushedTest` (a pushed waiting agent and resolved window, the list following them).
- Python: `scripts/phone/test_agents.py` (the push: pinned topics while a phone is linked, waiting
  then resolved, nothing at the PC until the user leaves, modes always/off, a phone that comes
  back, watches and other phones, plugin off).
- Python: `scripts/phone/test_transcripts.py` (the turns of a Claude Code session and a Codex
  one, merging of reads/edits, the bounds, finding the window's session, refusing other files).
- Python (`~/.local/share/pshell/sync-venv/bin/python scripts/sync/test_qtrack.py`): two PCs and a
  phone against pcore in-process – legacy uids, the phone's timer on the PC and stopped there, two
  timers, checks/shifts/bookings both ways, deletes, the send lock (refused, then nothing twice),
  qtrack-local's own locked send, focus.json, screen time. `scripts/sync/test_sync.py` › progress:
  the reader's texts between two devices (settings stay, position follows, newest 20).

## Not yet

- A todo added without a PC gets no AI category.
- Breaks' other actions stay in the old app.
- Notes are edited as plain Markdown text (the PC renders it).
