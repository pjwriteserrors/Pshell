# Calendar & Weather (`mobile/apps/calendar`)

The feature app for the calendar, reminders, parcels and watches, gift ideas and the
weather (`dev.pshell.calendar`, launcher name "Calendar"), native Jetpack Compose after
`docs/mockups/calendar-app.html` (all eight screens; English like the shell) and
`docs/mockups/calendar-people.html` (People). Plan:
`docs/mobile-apps.md` › "3. Kalender & Wetter".

- Build: `mobile/build.sh :apps:calendar:assembleDebug --max-workers=2` →
  `mobile/apps/calendar/build/outputs/apk/debug/calendar-debug.apk`; tests
  `mobile/build.sh :apps:calendar:testDebugUnitTest --max-workers=2` (month grid with bar rows and
  "+n", birthdays and their next day, gift groups, parsing of core's, the PC's and the weather
  services' answers, parcel stages, tracking numbers in shared text and links, texts, the phone
  calendar's mapping in `PhoneEventsTest`; the Expenses calendar (payments, notice days and term
  ends from core's answers, this week, the range asked) in `ExpensesTest`; People in `PeopleTest`: next birthday and age with and
  without a year incl. 29 Feb, initials and colour, A–Z with umlauts, form → request, the contacts
  storage's rows both ways, duplicates and DAVx5).
  Checklist: `docs/testing/calendar-app.md`.
- No sign-in of its own: everything goes through the base app (`:lib:link` `CoreConnection`):
  where core is, the account, the device token (`api`, calls go out as the base app's device),
  the palette (kept for the widgets) and the PC links. Without netcore one button opens or
  installs it; signed out, one button opens it. Signed with the same key as `:core` (the debug
  key, like it), so the signature permission holds. The base app lists it on its Home by
  itself (launcher apps whose package starts `dev.pshell.`).
- Data (`data/Repo.kt`): the last answers as JSON files in `files/cache/` (`events-YYYY-MM`,
  `calendars`, `reminders`, `active`, `watches`, `contacts`, `microsoft`, `weather`, `radar`,
  `places`, `expenses-due`, `expenses`), read at start, so the app and the widgets work offline. Refreshed at start, on pull,
  by core's event socket while in front (`/api/events` with the device token: `reminders`,
  `reminder*`, `watches`, `contacts`, `calendar`, `expenses`), again when it comes to front after more than a
  minute (the fallback when an event was missed), and every 30 min in the background
  (`RefreshWorker`, WorkManager). `calendar {calendar}` comes whenever a Baikal calendar of the
  member changed, whoever wrote (core, DAVx5, the shell); a burst is taken once after 1.5 s and
  reloads the loaded months from last month to three ahead, then syncs the phone calendar.

## Sources
- **Baikal** (`/api/calendar/events?from=&to=`, one request per month grid, six weeks):
  the main calendar (`…/default/`, else the first own one) in the primary colour, others in
  their own; `{need: "password"}` shows a password card (`POST /api/calendar/account`).
  Create/edit/delete with `POST|DELETE /api/calendar/event` (an existing one: its series from
  `GET /api/calendar/event?href=`, `etag` kept); the default calendar is the last one used.
- **Microsoft 365**: only the PC has it. While the app is in front it follows the `calendar`
  topic of a linked PC (a `pc` before a laptop) through `CoreConnection.topic` and keeps the
  events (`microsoft.json`). Work colour (blue), join links from `join` or the text.
- **Birthdays**: contacts with a birthday (`GET /api/contacts`) and the people of gift ideas that
  are not in the address book (by contact uid, else by name), all day in pink; 29 Feb is 1 Mar in
  other years (like core). A birthday shows "N gift ideas" on Today and lists them on its page.
- **Parcels**: the expected day of an undelivered parcel as an all-day entry (amber).
- **Reminders**: open time reminders at their `next` (green line); Today lists the fired, today's
  and the trigger ones (tap: Done, 1 h, Tomorrow, At PC = `snooze {pc: true}`).
- **Expenses** (`data/Expenses.kt`, the Expenses app's days, see `docs/expenses-app.md`): an own
  calendar "Expenses" in cyan, switched in ☰ Calendars (`src:Expense`). Payments from
  `GET /api/expenses/due?from=&to=` (from the first of the month two months back, 270 days; core takes
  at most 400) as all-day "Netflix · 13.99 €" (your part), the last day to give notice ("Last day to
  cancel Internet") and the end of every running term ("Internet renews" / "… ends") from
  `GET /api/expenses` (paused and ended entries and those you carry nothing of left out; a notice day
  already past is not shown). Cached (`expenses-due`, `expenses`), refreshed with the rest and by
  core's `expenses` event. A tap opens the entry in Expenses (`dev.pshell.expenses/.MainActivity`,
  extras `group`, `item`; "Expenses is not installed" otherwise). No reminders here: the Expenses app
  tells (due within the entry's reminder, notice two weeks ahead), so nothing comes twice.
- Meeting links: the same pattern as the shell's `Meetings.qml`; Join opens the link on the phone,
  "On PC" calls the PC's `calendar open {url}` (`xdg-open`); a Baikal event without a link opens
  core's calendar page on the PC.
- A line on Today (`.quickadd`) goes through `POST /api/reminders/parse` (German and English):
  an event (1 h, 10 min reminder; all day when no time; simple repeats) in the default calendar,
  `… @ place` as its place; a sentence with a trigger ("when I'm home") or one beginning with
  "remind me"/"erinnere mich" becomes a reminder (its time, repeat and `!`/`?` level); then the
  parsed line and the level row (quiet, normal, important, fullscreen) show under it. A reminder's
  sheet changes its level too (`PATCH /api/reminders/{id} {level}`).

## Screens
- **Today**: the day as head, the quick-add line, weather (now, high/low, when the rain comes,
  every second hour), the day's entries (running one highlighted; Join; place; "leave 13:35" and
  the weather there when the place is found), Arriving (parcels out, at a pickup point or due by
  tomorrow), Debited this week (the Expenses calendar's payments of today and the six days after:
  name, "Tomorrow · Apartment", your part; a tap opens Expenses; today's payments are left out of
  the day's entries above), Reminders.
- **Calendar**: Day, Week, Month, Agenda. Month swipes between months (pager), the entries as bars
  like the Samsung calendar (`MonthGrid`: weeks from Monday; earlier, then longer, all day before
  timed; first free row; three rows, the rest as "+n" under the day; all day and multi-day filled,
  timed as a line with a dot), a tap lists the day below. The menu shows/hides calendars and the
  sources (kept). Search (magnifier) looks through the loaded months. + opens the editor (title,
  calendar, all day, start/end with the system pickers, place, notes, repeat, reminder).
- **Event**: the calendar, title and time; map, place, drive time and leave time, weather then
  ("Dry until 17:00"), guests (core's `attendees`: "3 guests" with their initials in overlapping
  circles; a tap lists name, e-mail, organizer and answer – Yes/No/Maybe/Invited), notes,
  reminder, gift ideas on a birthday; Route (navigation app), Join, On PC; Edit/Delete for own
  Baikal events.
- **Tracking** (core's watches): Parcels (with a tracking number from the clipboard offered,
  carrier from `/api/watches/detect`; Delivered; prices that fell), Prices (target, price, change),
  Pages, Gifts (grouped by person, next birthday first). The barcode button scans any 1D/2D code
  (zxing, as the base app's QR scanner); text shared to the app ("Track parcel": a mail, a
  carrier's link) opens the parcel form with the number found (`Parcels.numberIn`: the link's
  query, fragment or path, else the best word or digit groups). Add: parcel (number, name), price
  (link, target), page (link, CSS selector, name), gift idea.
- **Gift ideas**: link, name, for whom, target price. "For" opens the address book with search;
  a name that is not in it can be used with a birthday (MM-DD). Saved as a product watch with
  `for: {contact: uid}` (core fills in name and birthday); a core that does not know contacts yet
  (400) gets `{name, birthday}` instead.
- **People** (5th tab, between Calendar and Tracking; `ui/PeopleScreen.kt`, `data/People.kt`):
  search (name, company, mail, digits of a number); Birthdays, the next eight (cake badge and
  "Today · 34" on the day); the contacts A–Z (letters folded: Ä under A, the rest under #) with
  their next birthday and the number of gift ideas; Add. Offline the list is the cached one;
  writing needs core (the snackbar says "Server not reachable").
- **Contact**: initials on a colour that stays the contact's (from the uid), company, Call /
  Message / Mail (`tel:`, `sms:`, `mailto:`), the birthday card (date, "Turns N" with a year,
  Today / Tomorrow / N days), Gift ideas (core's product watches for the contact, price when
  watched; "+ Gift idea" opens the gift form with the contact set), numbers with their type,
  mails, address (opens the maps app), note, Together (loaded events up to 120 days ahead where a
  mail of the contact is a guest or organizer, or the title names them). Pencil: edit; ⋮ Delete.
  A birthday entry's page has a Contact button.
- **New/edit contact**: first and last name, birthday (sheet with day, month and year wheels,
  "Year unknown", "Next: Saturday, in 11 days", Remove/Done), phone, email, company; Address,
  Note, more phones and mails by the chips; Delete when editing. Saved with `POST /api/contacts`
  or `PATCH` with only the changed fields and the etag (core keeps the rest of the card; a 409
  `changed` reloads the list). The cached list, Today's and the calendar's birthdays follow at
  once (and through `contacts` on other devices).
- **Parcel**: carrier and number, name, state; at a pickup point the place on a map with the
  distance from here; the carrier's steps (oldest first, the last one current, the next to come);
  Route, Picked up/Received (`PATCH {paused: true, state: "delivered"}`: core stops looking; a
  paused parcel counts as done), Rename, Check now, Carrier page, Remove.
- **Weather**: Open-Meteo for the place (no key, like the shell's `Weather.qml`), the DWD's
  warnings through Bright Sky (`api.brightsky.dev/alerts`), RainViewer's newest radar frame over
  the map (zoom 7) with "Rain in N h", the week with rain chance and low/high bars. The place: a
  city (Open-Meteo geocoding), the phone's own (location permission, asked only here), or – until
  one is set – the city of the PC's `weather` topic.
- Maps: CARTO basemaps (`dark_all`/`light_all` after the palette, OpenStreetMap data), places by
  Photon (kept in `places.json`), drive time by OSRM from the phone's last known place (only with
  the location permission).

## Alarms (`alarm/`, from the old app's `reminders/`)
Own reminders of core ring on the phone by themselves, on time and offline
(mockup `docs/mockups/reminder-alarm.html`):
- `Alarms` keeps its own copy of the list (prefs `alarms`; at first the `reminders` cache),
  updated by every `Repo.refreshReminders` (start, pull, events, quick-add, level, the 30-min
  worker) through `Alarms.listed(list, active)`. `Schedule` (pure, `AlarmsTest`) counts the next
  occurrence like core (repeat, days, until, all day at 9, wall clock over DST) or takes the
  snooze; one exact alarm per reminder (`setExactAndAllowWhileIdle`, fullscreen `setAlarmClock`),
  set again on boot, update, time and time zone change and the exact-alarm permission. Missed
  alarms (phone off) show up to 6 h late.
- Levels: quiet nothing; normal a notification (channel "Reminders"); important heads-up with
  sound (ongoing), after `escalate_min` fullscreen; fullscreen the "Reminder alarms" channel
  (alarm sound, insistent, bypasses DnD) with a full-screen intent → `AlarmActivity` over the lock
  screen: badge, title, "Today 09:00", note, 5 min / 1 h / Tomorrow / At PC, Done; the next
  waiting fullscreen one follows. Notifications: Done, 5 min, 1 h; place ones say "when home".
- Woken by netcore: core's reminder events reach netcore's presence socket, netcore sends them
  as `dev.pshell.action.REMINDERS` (`ReminderWake`, permission `dev.pshell.permission.CORE`); a
  fired one shows at once, any other refreshes the list and the alarms – the app need not run.
- Done/Snooze (also from Today's sheet) act here at once and go to core through an outbox
  (`ack {occurrence}`, `snooze {until}` or `{pc: true}`), sent at once, else by WorkManager when
  there is a network, and before every refresh. `Dedupe` shows one notification per
  `id@occurrence` (the phone's alarm, core's `reminder` event, `/active`); `/active` and the
  events `reminder_ack`/`reminder_snooze` take away what was done elsewhere (while something
  shows: `/active` every 4 min, `ShowingWork`).
- Place triggers as the old app: home = a default route through a gateway in core's home subnet
  (`Addresses.HOME`, not over the VPN). A change fires the armed `arrive_home`/`leave_home`
  reminders here and `POST /api/reminders/trigger`. Heard by a network callback while the process
  lives, a `PendingIntent` network callback otherwise, and the 30-min worker.
- Permissions: notifications (asked once at the first start), `USE_EXACT_ALARM`, full-screen
  intent (Android 14+: Settings › Apps › Calendar › full screen notifications, if not granted).
- Not twice: the shell does not mirror its toasts of core's reminders to the phone
  (`Notifs.pushInternal {phone: false}`), and the PC skips the Calendar app's reminder
  notifications that netcore mirrors to it (`Incoming.qml`, tag `reminder`).

## Phone calendar (`sync/`)
Baikal in Android's calendar storage, so the Samsung calendar and other apps show it and can
write to it. Off by default; "Show in phone calendar" in the calendars menu (☰) asks for
READ/WRITE_CALENDAR and then adds an account `Baikal` of type `dev.pshell.calendar`
(`Authenticator`: a stub without password, the calls go out with the base app's device token
through `CoreConnection`) with a `SyncAdapter` for `com.android.calendar` (uploads on, every hour,
at once after core's `calendar` event while in front and with every `RefreshWorker` run).
- One Android calendar per Baikal calendar shown in the app (`_SYNC_ID` = its href, colour, name,
  read-only for a calendar shared read-only). Hiding one in ☰ removes it from the phone.
- DAVx5: a Baikal calendar that DAVx5 already keeps on the phone (a calendar of account type
  `bitfire.at.davdroid` whose `NAME`, the collection URL, ends with the href) is left out, with
  "Already there through DAVx5: …" when the switch is turned on.
- Down: `GET /api/calendar/objects?calendar=&since=` (a year back) gives the events as series;
  a series becomes one row with `RRULE` (as Baikal has it), `EXDATE`, `DURATION`; changed
  repetitions become exception rows (`ORIGINAL_SYNC_ID`, `ORIGINAL_INSTANCE_TIME`); reminder and
  guests as Reminders/Attendees rows. Only objects whose etag (`SYNC_DATA1`) moved are written;
  rows core no longer has go. Times are core's wall clock in core's zone (`zone`); all-day
  events are UTC midnights with `EVENT_TIMEZONE` UTC, as CalendarContract wants.
- Up (dirty rows, before the download): new → `POST /api/calendar/event {calendar, …}` (the href
  back into `_SYNC_ID`), changed → `{href, etag, …}` with `rrule` and `exdates` passed through,
  deleted → `DELETE`. A repetition deleted on the phone becomes an EXDATE of its series; a single
  repetition changed on the phone is set back (core keeps series only). Several reminders: the
  earliest. A conflict (409), gone (404) or refused (400/403): core's version wins.
- Off: the account is removed, and with it its calendars on the phone.
- The mapping (`PhoneEvents`) works on plain maps and is unit-tested on the JVM; `Sync` makes
  ContentValues of them.

## Without DAVx5 (contacts in the phone, `sync/ContactsSync.kt`)
The app takes over what DAVx5 did for Baikal, so DAVx5 can go.
- ☰ "Sync contacts to phone" (off by default; asks for READ/WRITE_CONTACTS then): the same
  account `Baikal` gets a second sync adapter for `com.android.contacts`
  (`syncadapter_contacts.xml`, `contacts.xml` with the kinds the phone's contacts apps may edit:
  name, photo, phones, mails, address, company, note, birthday). The account is removed only when
  both switches are off; turning one off removes only its calendars or contacts.
- One raw contact per contact of core: `SOURCE_ID` the vCard UID, `SYNC1` the card's etag. Down:
  only contacts whose etag moved are written (name, phones with type, mails, company, address as
  one line, note, birthday `--MM-DD` without a year); a contact gone in Baikal goes. Up first:
  new → `POST`, changed → `PATCH` with only the fields that differ from core's contact (so core
  keeps PHOTO, X-… and the rest), deleted → `DELETE` with the etag. 409 `changed`/404/400: core's
  card wins. A photo set on the phone stays on the phone.
- When: on every phone change (sync automatically: the contacts storage asks for an upload), on
  core's `contacts` event while the app is in front, after the app's own writes, every hour.
- DAVx5: when DAVx5's address-book accounts hold one of core's contacts (`SOURCE_ID`/`SYNC1`/`SYNC2`
  = the UID or `<uid>.vcf`), the app keeps none of its own ("Already there through DAVx5:
  Contacts" when switched on). Like the calendars (DAVx5's are looked for on every sync, never
  kept), everything comes on the next sync once DAVx5 is gone; uninstalling DAVx5
  (`PACKAGE_FULLY_REMOVED` of `at.bitfire.davdroid`, `PackageGone`) starts both syncs at once.
- ☰ "Move phone contacts to Baikal": the contacts of the phone's own address books (no account,
  Samsung's phone and SIM, AOSP's local) not in Baikal yet (same name and a common number, or
  neither has one) after a confirmation with the count, one `POST` each; the originals stay.
- The mapping (`ContactRows`) is unit-tested on the JVM.

## Widgets (Glance, from the cache, drawn again on every change)
- **Calendar** (4×5, resizable up to the whole screen): month with the entries as bars and "+n",
  the rows fitted to the height; ‹ › page the months (per widget), the title opens the month, a day
  opens the app on that day, + a new event on today (or the month's first).
- **Today** (4×2): the day's entries with a stripe, time and place or meeting kind.
- **Weather** (2×1: now, high/low; taller: every third hour).
- **Parcels** (2×1 to 2×2: the ones to come with their four-part stage bar; "Today" when one arrives).
- **Next reminder** (2×1) and **Next meeting** (2×1, "in 18 min", join button).
- **Quick reminder** (4×1, resizable; mockup `docs/mockups/calendar-quick-reminder.html`): a
  "Remind me…" line with a mic; from 4×2 the next two open reminders under it (fired first, then
  by time, then the place ones; the dot amber for important and fullscreen), from the `reminders`
  cache. A tap opens only `quick/QuickActivity` over the home screen (own task, not in recents,
  translucent with its own scrim, keyboard up; the app stays closed); the mic opens the system's
  speech recognition (`RecognizerIntent`, the phone's language, German/English switch on
  Android 13+) and writes into the same sheet. The line goes through `POST /api/reminders/parse`
  350 ms after the last key and always becomes a reminder (not an event as on Today); the preview
  shows title and time. Without a time: In 1 h, Tonight (20:00, tomorrow's after 20:00),
  Tomorrow 9:00, Pick… (the system's time picker, today or tomorrow). The level row as on Today
  (`!`/`?` in the line preselect it). Add (`Repo.quickReminder`) posts `POST /api/reminders`,
  refreshes the list (alarms, widgets); then only a bar "Tomorrow 9:00 · title  Undo" stays at the
  bottom for 3.5 s, the home screen usable around it (Undo: `DELETE /api/reminders/{id}`).
  Offline the preview says "Sent when online" (the quick picks stay) and the line waits in the
  alarms' outbox (`QUICK`, Undo takes it out again); when core is back it is parsed there
  (`Repo.sendQuick`), a picked time wins, a line without a time after all comes an hour after it
  was written. Unit-tested in `QuickTest` (picks, title and marks, the listed ones).

## Open
- Phone calendar: a single repetition changed in the Samsung calendar (core's editor keeps
  series only, so it is set back), guests added on the phone (not sent), a per-calendar choice
  next to DAVx5 (today: DAVx5's ones are always left out).
- Contacts: the photo both ways (core does not hand out PHOTO yet), several addresses, mail
  types, groups.
- Places screen, inviting guests, notes to a meeting, the radar as an animation,
  opening hours of a pickup point (not in the carriers' data).
- Microsoft 365 straight from pcore (today only through a linked PC; offline the last list).
- core: `state: "delivered"` in `PATCH /api/watches/<id>` for parcels.
- Mails with tracking numbers as suggestions.
- The web part of the plan (portal split).
