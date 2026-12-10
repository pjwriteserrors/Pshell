# Health app

`:apps:health` (`dev.pshell.health`, „Health"), built 2026-12-10 from the
approved mockup `docs/mockups/health-app.html`. The Amazfit watch's phone
end (its Bluetooth link lives here), what the watch measured, water, breaks
and headaches, and what comes with headaches. Plan: docs/mobile-apps.md
› 13. Test list: docs/testing/health-app.md. The watch itself:
docs/amazfit.md.

## Pieces

| Where | What |
| --- | --- |
| `mobile/lib/zepp` (`:lib:zepp`) | Zepp OS without the radio, moved out of the old app: transport, auth, endpoints (`Zepp.kt`), the activity fetch (`Fetch.kt`), the store and the days and nights built from it (`HealthStore.kt`, = `scripts/amazfit/zepp/healthbuild.py`), the Gadgetbridge import, the away rule and the dedupe (`Away.kt`), the weather answer; the catalogue `zepp.json` copied in at build time |
| `apps/health/.../watch/` | `Link` (the GATT link, fetch every 30 min), `WatchService` (holds it while *Keep connected* is on; the phone's use; the PCs' presence and notifications), `Forward` (what goes to the watch), `Listener` (the phone's notifications, media sessions), `Duties` (calls, music, weather, find, replies), `Prefs` |
| `apps/health/.../data/` | `Repo` (everything shown), `Records` (sync with an outbox, as Words), `Model`, `Insights` (pure), `Format` |
| `apps/health/.../ui/` | Today, Sleep, Body, Insights, Watch tabs; Water & breaks, Headaches, Watch setup, Faces, Notify, Watch settings, Hidden settings pages; Headache and Alarm sheets |
| `apps/health/.../widget/` | Today (steps and sleep), Water (+ glass), Headache 1×1; a worker every 15 min |

Data comes from three places: the watch (fetched here, or by a PC's
amazfit plugin), pcore's sync (`health`, `screentime`) and the linked PCs'
topics (`breaks` live, `notifications`, `health get`).

## What was wrong with the watch's data

Found in the old app (`features/Health.kt`, `zepp/HealthStore.kt`,
`zepp/Fetch.kt`) and the PC (`fetch.py`, `healthbuild.py`,
`pshell_phone/health.py`), fixed in both:

- **„Over 1000 hours of sleep"**: the watch keeps a sleep record while the
  night still goes on; its end minute is 0xFFFF and its sums are 0. Read as
  is, the wake time became `base + 65 536 min`: a night of 65 536 − start
  minutes (≈ 1092 h), dated about 45 days ahead – and since the nights are
  sorted by date, that one stayed „last night" for weeks and squashed the
  14-night bars. Worse, the fetch's `since` moved past it, so the finished
  record of that night was never fetched. Now such a record decodes as
  `incomplete` (no night), `since` stays at it until the watch closes it,
  and every night is checked wherever it comes from (decoder, store on
  load, the PC daemon on load/merge/handover, sync): total 1–1439 min, wake
  after bed and < 24 h later, the date the local date of the wake, never
  in the future. The real `watch-health.json` on cogi (9 nights) passes.
- **Sums not checked**: rem/light/deep/awake were taken from the record
  even when they could not fit the session; they are now taken from the
  stages when they don't (and stage count capped at 100, stages outside
  the session dropped).
- **The same session twice** (re-sent under another stamp) counted as two
  candidates; now the newer one stays.
- **Day bounds** were midnight + 86 400 s: on DST days an hour went to the
  wrong day. Now the next local midnight (25 h on 2026-10-25).
- **Zeros as values**: stress 0 means „not measured" and pulled the
  averages down; SpO₂, heart rates, HRV and breathing outside what a body
  does are dropped (same ranges on both sides).
- **Merging phone and PC**: the PC's „today" replaced the phone's day
  wholesale; nights without a build time could replace fresher ones. Now
  fields merge, the newer `at` wins, an estimate never replaces a watch night.
- **Kinds fetched but never shown**: maximum and manual heart rates,
  naps (always `[]`), breathing, SpO₂ by the day, skin by the day, PAI of
  the day; stress measured by hand (0x12) was not fetched at all; distance
  and calories (the live steps endpoint 0x0016) not read on the phone.

The tests pin this with the real night of 2026-12-07 (bed 00:13, wake
08:03, 468 min, deep 65 / light 329 / REM 74 / awake 1, score 79): built
back from raw 594-byte records it comes out exactly so, in Kotlin
(`lib/zepp/src/test/.../HealthTest.kt`) and Python
(`scripts/amazfit/test_health.py`).

## What is collected

Every 30 min (and on *Fetch*): activity by the minute (steps, heart rate,
kind: not worn, charging, asleep), sleep sessions (stages, score, average
heart rate, naps: under 3 h and begun 9:00–20:00), stress (automatic and by
hand), SpO₂, skin temperature (only while worn), breathing in sleep,
resting, maximum and manual heart rate, HRV, PAI, SpO₂ in sleep (0x26),
workouts (0x05 summary, 0x06 track); live steps with distance and calories
while connected. Days hold the heart in 10-minute means, stress and SpO₂
by the hour, skin by the half hour, their day values, max with its time,
the last beat with its time. Nights have their SpO₂ (`spo2` mean,
`spo2Min`, `spo2Samples`) – only from readings with a signal: without
measurements (as on the Active 2 on 2026-12-10) the watch sends 100 %
placeholders, which are dropped. Workouts are kept by their start: type, times,
distance, calories, heart rate (avg/max/min, zones, the track every 5 s),
training effect, load, VO₂max, steps, cadence, pace, ascent, strength sets
– the fields and rules in docs/amazfit.md › *Health data*; parsed in
`:lib:zepp` `Workouts.kt` = `scripts/amazfit/zepp/fetch.py`.

Not shown yet: the approved mockup has no place for workouts or for SpO₂
in sleep (Sleep shows heart, breathing, naps; Body's SpO₂ is the day's), so
they are stored and synced only. What a screen would need – for the
Workout Planner's mockup: a workout list (type, date, duration, distance,
calories), one workout (heart rate curve with zones, training effect,
load, sets × reps × kg), weekly load/minutes per type, VO₂max over time;
on Sleep a SpO₂ line or the night's lowest value.

## Notifications while away

Both rules in one place: `:lib:zepp` `Away` (phone) and
`core/lib/WatchAway.js` (PC), docs/amazfit.md › *Notifications: one way*.

- A notification goes to the watch only while the user is at neither the
  phone (screen off or locked for 30 s) nor any PC (each linked PC is away:
  locked or a minute idle, from its `notifications` topic and its lock).
- The PC itself shows no toast for a phone notification while the user is
  at the phone: netcore's `phone.status` carries `inUse` and `since`
  (`WatchAway.atPhone`, the same 30 s; the Health app's `health phone`
  word stands in for a base app without them). It still lands in the
  notification list.
- **The phone owns the link** (Health app, *Keep connected*): it hands on
  its own notifications (rules of the old link: no ongoing, group summary,
  media, call; importance at least default; apps switched off on *Notify*
  stay off) and the PCs' (they mirror theirs to the phone only while nobody
  sits at them, topic `notifications`). Every 5 min and on each change it
  tells the PCs `health phone {owner, inUse}`; their amazfit plugin then
  sends nothing.
- **A PC owns it** (no word from the phone for 10 min): the PC forwards its
  own and the phone's (as they reach the shell) when away from both.
- One path, each once: a key gets one watch id; the same text again within
  a minute (another path, a re-post) is not sent; removed at the source →
  removed on the watch; dismissed on the watch → dismissed at the source
  (phone, or the PC's `notifications dismiss`); replies go back the same way.
- The copies of PC notifications that the base app (`dev.pshell.core`) or
  the old app show on the phone (tag `pc`, `Away.pcCopy`) are left out –
  the PC's come straight from its topic. Before 2026-12-10 only the old
  app's were, so with netcore every PC notification reached the watch
  twice (its two copies differ in the app label, so the same-text check
  let both through).
- A PC's presence (`Presence`): its topic's `away` and its session lock
  each as last heard, away when either says so. It used to be
  `last away || locked`, which an unlock never cleared without a word of
  the topic – the watch then got notifications while the user sat at it.

**Why it had stopped**: Gadgetbridge used to forward every phone
notification – including the old app's copies of the PC's, which the PC
sends only while nobody is at it. With Gadgetbridge off and the old app's
own link in its place, the old app dropped all notifications of its own
package, so the PC's never reached the watch any more; it also forwarded
the phone's while the phone was in use. On cogi (installed 2026-11-30)
there is no `amazfit.json`, so no auth key and no Zepp session: the PC
path sent nothing at all.

**One Bluetooth owner on the phone**: the old app checks for
`dev.pshell.health` and does not open its link once it is installed (its
Watch screen offers *Open Health*). Switch Gadgetbridge off too.

## Sync `health`

Collection of the user (adapter `Health`, docs/sync.md):
`day:<device>:<date>` water, glasses, screen, breaks, pressure per device
(the PCs' from `breaks.json`; the phone's `day:<node>:<date>` for glasses
counted without a PC); `h:<at ms>` headaches {strength 1–5 (0 from the
widget), where, taken, and the snapshot: ml, screen, sinceMove, hPa,
change3h}, written into `breaks.json` by the PC; `wd:<date>` / `wn:<date>`
the watch's days and nights, `wo:<start>` its workouts (newer `at` wins;
whoever fetched them). Screen
time of all devices comes from `screentime`.

A glass goes to a linked PC's breaks (its reminders start again), else into
the phone's own day record. A headache is always written from the phone
with what it knows of the moment (water of all devices, screen time,
minutes since the last break and pressure from a linked PC).

## Insights

`Insights.compute(facts, today, 30 | 90 | 365)`: per day sleep (the night
that ended that morning), water (all devices), screen (all devices), breaks,
stress (watch), pressure swing (the PC's). Rows: averages on headache days
and on the others. Findings only when a share among the headache days is
at least half of them, two or more, and 1.3× the share among the other
days: short nights (< 6 h 30), pressure swing > 8 hPa, under 1 L of water,
fewer than 3 breaks, stress > 40; long screen days (> 7 h the day before)
as a rate against the other days (≥ 1.5×).

## Differences from the mockup

- Watch: the device card opens the setup page (watch, auth key, connect,
  battery, firmware); *Watch settings* (every group, hidden settings with
  *Remember now* / *What changed?*) is a line under *Keep connected* – the
  old Watch screen had them.
- Insights has a button to the list of headaches (open one to change or
  delete it).
- Water & breaks: the bottle line opens the sizes; the interval switches
  switch the PC's plugins (`eye-rest`, `stretch`, `water`); without a
  linked PC the bottle and intervals are not shown.
- Body: calories, distance and PAI of today as numbers under the steps when
  the watch gave them.
- The Today breaks card shows only with a linked PC (its live breaks).

## Phone and PC

Needs on each PC (cogi, iseeu): shell reload (Amazfit, Breaks, BreaksTopic,
Incoming, Sync with `--col health`, `core/lib/WatchAway.js`), then the sync
daemon restarts by itself; phone daemon restart (`health.py`,
`features/health.py`); the amazfit daemon restarts with the shell
(`fetch.py`, `healthbuild.py`, `protocol.py`). No pcore deploy. On cogi
the watch's auth key must be set once for the PC path (Settings › Amazfit).
