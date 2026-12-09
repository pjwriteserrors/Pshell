# Expenses (`mobile/apps/expenses`)

The feature app for monthly costs (`dev.pshell.expenses`, launcher name "Expenses"), native Jetpack
Compose after `docs/mockups/expenses-app.html` (all seven screens: Overview, Group, Entry, Due,
Members & split, New entry from a mail, Widgets; English like the shell). Two tabs: Overview and
Due. Plan: `docs/mobile-apps.md` › "11. Ausgaben" and "Reihenfolge" step 9. The server side:
`docs/core.md` › "Expenses" (`pcore/server/pshell_core/expenses.py`, unchanged for the app); the
portal page `pcore/web/js/views/expenses.js` has the same features.

- Build: `cd mobile && timeout 900 ./build.sh :apps:expenses:assembleDebug --max-workers=2` →
  `mobile/apps/expenses/build/outputs/apk/debug/expenses-debug.apk`; tests
  `./build.sh :apps:expenses:testDebugUnitTest --max-workers=2` (`ExpensesTest`: money and day words,
  € a month like core, the hero's stacked bar with and without income, the twelve bars, due this week
  and later, notice periods incl. "Too late", entry lines, the price history's ranges, notifications
  once and in time, core's JSON; `MailParserTest`: numbers with comma and dot, receipts in English
  and German, intervals, taxes and discounts, dates, message/rfc822 with encoded headers,
  multipart and quoted-printable, a forwarded mail shared as text). Checklist:
  `docs/testing/expenses-app.md`.
- No sign-in of its own: the base app (`:lib:link` `CoreConnection`) says where core is, lends its
  device token and the palette. Signed like `:core`.

## How it fits together

```
pcore GET /api/expenses ── event expenses (while in front) ──▶ Repo ─▶ screens, widgets, Notify
pcore groups/items/members/income/leave (POST, PATCH, PUT, DELETE) ◀── every change, then the overview again
pcore GET /api/reminders/levels (source expenses) ──────────────▶ Notify (quiet: none, important: heads-up)
share sheet (text/plain, message/rfc822) / an .eml opened ──▶ MailParser ─▶ New entry (prefilled)
Calendar app ── /api/expenses/due + /api/expenses ─▶ calendar "Expenses" ── tap ─▶ this app (group, item)
```

- **Repo** (`data/Repo.kt`): `GET /api/expenses` is everything the app shows (groups with their
  entries, your part, income and what is left, twelve months, 35 days of due days, the smart
  home's payment and forecast, the other members). Kept in `files/cache/overview.json` (cold
  start, widgets, offline), fetched at start, on pull, after every change, by core's `expenses`
  and `hello` events (`/api/events` while the app is in front, a burst once after 0.3 s) and every
  15 minutes (`RefreshWorker`).
- **Overview**: "Your part · December", the sum "of" the income, a stacked bar of the groups'
  parts in their colours against the income (no income: against the part, full), Spent and Left
  ("Short" when below 0, "A year" without income); a tap sets the income. The groups with
  "n entries · shared with EV" (or "Anna's · to read"), your part "of" the whole; the twelve
  months (this one in amber). `+`: New entry, New group. No groups: New group.
- **Group**: your part with your share in % and the whole group (not shared: a month, a year);
  the entries with an icon by their name (rent, power, internet, Netflix … else the group's),
  "Monthly · 1st", "From the smart home", "Yearly · 180 €", "Own split · 100 % me", the tags
  "notice by …" (amber), "renews …" (red), "Paused", "Ended" (dimmed, with their old price);
  the people button (Members), ⋮ Name and look / Delete group (owner) or Leave group; FAB "Entry"
  (owner and write members).
- **Entry**: the amount per interval, "monthly · your part 27 €" (another interval: also a month's
  worth); Due on ("3rd of the month", "Fridays", "Mar 3, every year"), Reminder (tap: None, 1, 3,
  7, 14 days before), Term until ("· then monthly"), Notice period ("2 months · by Jan 31", amber
  from two months before, red "Too late · renews …"), Own split (switch: per member %, the owner
  the rest; off: the group's), the amount source, the note; the price history ("since Jul",
  "Jan – Jun", "2024", bars by the month); Pause/Resume (paused from today), New amount from
  (amount, interval, the day it holds from: `PATCH {amount, interval, since}`, the months before
  keep the old price), Delete. The pencil opens every field (below). Read members only look.
- **Editor** (pencil, and New entry): the mockup's fields: Name, Amount + Every, Due on (a date:
  the anchor; shown as the day of the month) + Reminder; Amount from (Fixed, Electricity payment
  / forecast with today's value, only when the smart home has a provider); Term until + Notice
  period (None, 2 weeks, 1, 2, 3 months) and Then (Ends, every month, year, 2 years); Own split;
  Note; "New amount from" appears when amount or interval change; "No due day", "No term". The
  body is the portal's (`source` set: no amount; `split` only in shared groups).
- **Due**: Notice periods (every running term with a notice period, the late ones first: "Cancel
  by Jan 31 · ends Mar 31" with the days left, or "Renews Feb 1 for 12 months" with "Too late"),
  THIS WEEK (today and the six days after) and LATER (to 35 days) with your part "of" the whole;
  a tap opens the entry.
- **Members & split** (owner): the share bar, the owner and the members with "Can write"/"Can
  read" and their %; a tap on a member: read/write, its %, Remove; Add member (core's other
  users); Save sends `PUT …/members {members, split}` (sum ≤ 100). Others see the list and Leave
  group. Below: your net income a month (`PUT /api/expenses/income`, empty removes it).
- **Name and look** (new group or ⋮): name, the portal's nine colours and its icons (only names
  the portal's font has, so a group looks the same everywhere).
- **New entry from a mail** (`data/MailParser.kt`, pure Kotlin): the share sheet's "New expense"
  takes `text/plain` (subject apart, the body as text; a forwarded header block's From/Date is
  read too) and `message/rfc822` (the mail itself: headers with RFC 2047 words, multipart with
  text/plain first, else text/html without tags, quoted-printable and base64); an `.eml` opened
  from the files (VIEW) does the same. It reads the provider (a known one in sender or subject:
  Netflix, Spotify, Disney+ …, else the sender's name without "Billing", "GmbH" …, else the
  domain: `billing@mail.spotify.com` → Spotify), the amount in euros (`11,99 €`, `€ 11.99`,
  `1.234,56 EUR`; a total before a price, never a tax, subtotal or discount), the interval
  (monthly/yearly/… and monatlich/jährlich/halbjährlich/vierteljährlich/wöchentlich, `/month`,
  `/Monat`; the words next to the amount first; monthly when none), the next payment (a date after
  "next payment", "renews on", "nächste Abbuchung", "wird am", "fällig am" …; ISO, 08.01.2027,
  8. Januar 2027, Jan 8, 2027, without a year the next one; else the mail's day plus one interval).
  The form shows the mail (sender, subject, "Dec 8 · 11.99 € · next payment Jan 8") and is
  prefilled (reminder 1 day before); the group is picked below (the last one used first, `+`
  makes a new one). The shell's mail has no way to hand a mail to the phone's share sheet yet;
  sending a saved `.eml` to the phone (ShareTargets → phone, it lands in Downloads) and opening
  it works.
- **Notifications** (`widget/Notify.kt`): a payment within the entry's reminder ("Netflix is due
  tomorrow", "Subs · 13.99 €") and a notice period two weeks before its last day ("Notice for
  Internet by Jan 31", "Apartment · otherwise it renews for 1 month"), each once (keys like core's
  `sent`), from 9:00, only for entries you carry a part of, not for paused or ended ones; a tap
  opens the entry. Channels "Due payments" and "Notice periods". The level of the reminders'
  source `expenses` (`GET /api/reminders/levels`) counts: quiet tells nothing, important and
  fullscreen come as heads-up. No duplicates: core's `expense_due`/`expense_notice` events go to
  the PCs (Netcore.qml), the base app lists core's expense reminders read only without a
  notification, and the Calendar app shows the days without reminding.
- **Widgets** (Glance, `widget/Widgets.kt`, from the cache): This month (2×2: the month, your part,
  the stacked bar, "1,716 € left"), Next due (2×2: the next two with "Fri · 13.99 €"; a tap opens
  that entry, the widget the Due tab).
- **Deep link**: `MainActivity` (exported) takes the extras `group` and `item` (Calendar app,
  notifications, the Next widget) and `tab` (`overview`, `due`).

## The Calendar app

The calendar "Expenses" (`mobile/apps/calendar`, `data/Expenses.kt`, see `docs/calendar-app.md`):
payments (`/api/expenses/due` from two months back for 270 days, your part in the title), the last
day to give notice and the end of a term (from `/api/expenses`) as all-day entries in cyan, a
switch in ☰ Calendars; a tap opens the entry here. Today shows "Debited this week".

## The phone and the rest

- One app of its own (not in Smart Home or Calendar): groups, shares and the mail import are big
  enough; the Calendar app shows its days, the smart home gives the power amount.
- pcore holds everything (`expenses.py`); the app adds nothing on the server.

## Open
- The shell's mail: a "Send to phone as expense" (or a pcore endpoint that takes a mail) instead of
  the share sheet; recognising subscriptions in the mail list itself.
- Icons per entry are guessed from the name (core keeps no icon per entry).
- The portal's font lacks the mockup's group icons `home_city_outline`, `piggy_bank_outline`,
  `play_box_multiple_outline` (the app offers the portal's set).
- Reminders as core reminders (`/api/reminders` sources) with snooze on the phone.
