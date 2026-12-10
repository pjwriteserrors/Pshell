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

## Training (workout planner, round 1)

Train is a tab of the app; inside it the areas Plan · Food · Progress · Album
(Album comes in round 2), profile and settings as icons in its head. Design:
docs/mockups/workout-planner.html (approved 2026-12-10, click-through), the
idea and every decision: docs/mobile-apps.md "Smart Workout Planner".
No watch workout: the app records the session itself and takes the watch's
live heart rate (Zepp OS cannot be told to start a workout).

### Data

Two sync collections (pcore /api/sync, records merged field by field):

- **`training`**, scope `user` (private, also from the admin):
  - `profile`: `sex` (male|female|none), `born`, `weight`, `height`,
    `bodyfat`, `measures` {chest, arm, waist, …}, `equipment` [ids],
    `goal` (muscle|strength|lose|fit), `days` (per week), `minutes`,
    `limits` [e.g. "knee-left"], `experience` (beginner|intermediate|
    advanced, optional, sets the start levels), `cycle` {start (date of
    the last period), length (days)} (optional, used only with
    `features.cycle` and sex female), `coach` {phone, pc}, `features`
    {cards, effects, levels, lose_levels, streak, review, coach_phone,
    coach_pc, watch, playlist, cycle} – all true unless set false, except
    `cycle` (false unless set true).
  - `plan`: the current block – `start` (date), `weeks`, `split` (weekday →
    {name, exercises [{id, sets, reps, kg, group, rest (s), hold (reps
    are seconds), ladder (the variant ladder's key)}]}), `why`, `version`.
  - `chg:<ms>`: a change of the plan – `key` (the rule or `fb:<date>`;
    one active change per key), `what`, `why`, `kind` (today|block),
    `until`, `day` (the day of a `today` change), `effect` {rest, sets,
    kg, minutes, swap, avoid, warmup, no_jumps, volume, hold}, `before`
    (the plan it replaced, for undo), `ended` (the day a rule let it go
    before `until`), `undone`.
  - `fb:<yyyy-mm-dd>`: how I feel – `tags`, `muscles` (only with sore),
    `decision` {change, what, why, effect}, `kept`.
  - `ses:<start ms>`: a session – `day`, `name` (the plan day), `end`,
    `exercises` [{id, target {sets, reps, kg}, sets [{reps, kg, hr,
    at}]}], `hr_avg`, `hr_max`, `kcal`, `source` (plan).
  - `levels`: per muscle group {level, points, last, best (the highest
    reached; a level won back gives no new unlock), fell (the level it fell
    from, until it is back)} plus `total`, `rank` ("Iron Athlete II"),
    `unlocks` (ready, unspent), `settled` (the last day skipped plan days
    were counted).
  - `measure:<yyyy-mm-dd>`: body measurements of that day, {key: value}
    (kg for `weight`, % for `bodyfat`, cm for the rest): `weight`,
    `bodyfat`, `height`, `neck`, `shoulders`, `chest`, `waist`, `hips`,
    `glutes`, `biceps_l`, `biceps_r`, `biceps_flexed` (left), `forearm_l`,
    `forearm_r`, `wrist`, `thigh_l`, `thigh_r`, `calf_l`, `calf_r`. The
    current value is the latest record with the key, the change is since
    the first. Saving one also writes `profile.weight`/`height`/`bodyfat`
    and `profile.measures` {chest, arm (= `biceps_l`), waist} when it is the
    latest, so the engine keeps reading the profile; until something is
    measured the profile's values stand in (no change shown).
  - `profile.body`: `photos` (off|weekly|monthly), `day` (mon…sun),
    `time` ("09:00"), `poses` [front, side, back], `timer`, `nas` (upload),
    `measure_weeks` (1|2|4).
  - `ate:<ms>`: eaten – `ref` (`dish:…`/`ing:…` in `food`, or none),
    `name`, `grams` or `portion` with `factor` (servings × the portion's
    factor), `nutrients` {…} as eaten.
  - `aq:<id>`: a request to Claude Code – `photo` (JPEG ≤ 40 kB base64,
    optional with `text`), `text` (optional with a photo), `from`
    (photo|text), `at` (ms), `dish` (the dish saved from the result),
    `state`
    (waiting|working|done|failed), `pc`, `claimed` (s), `result` {name,
    ingredients [{name, grams, nutrients}], nutrients, portions [{name,
    factor}]}, `error`.
- **`food`**, scope `household` (every member reads and writes; what someone
  ate stays in their `training`):
  - `ing:<barcode | uuid>`: an ingredient – `name`, `brand`, `barcode`,
    `per100` {nutrients}, `unit` (g|ml), `piece` (g, when it comes in
    pieces), `grade` (Nutri-Score), `by`.
  - `dish:<uuid>`: a dish – `name`, `ingredients` [{ref, name, grams}],
    `servings`, `portions` [{name, factor}], `nutrients` (per serving),
    `from` (photo|built|text), `by`.

Nutrient keys (per 100 g or as eaten, missing = unknown): `kcal`,
`protein`, `carbs`, `sugar`, `fat`, `sat`, `fibre`, `salt`, `water`
(ml), `vit_c`, `vit_d`, `b12`, `calcium`, `iron`, `magnesium`,
`potassium`, `zinc`. Units: kcal; g for protein to salt; ml for water;
µg for `vit_d`, `b12`; mg for the rest (convert what Open Food Facts gives,
it reports grams).

### Body: measurements and progress photos

Design: docs/mockups/train-body-photos.html (approved 2026-12-10). Engine
`train/Body.kt` (measures, `Body` over the records, `BodySettings`,
`Schedule`, `PhotoNames`), phone side `data/Progress.kt`, UI
`ui/TrainBody.kt`.

- Progress › Body: the first and the latest photo (front, else the first
  pose there is), the three biggest changes in cm, the next photo day; rows
  Measurements and Photos.
- Measurements (list by group, value and change, Measure now, History) and
  Measure (one step per measure, a pair is one step with Left/Right; a
  figure with the tape, the how-to line, −/+ in 0.5 cm (0.1 kg) or typed,
  the line of earlier values, Skip, Next). Tapping a row starts there.
- Photos: never through sync and never in the phone's gallery. Kept in
  `files/progress/<yyyy-mm-dd>-<pose>.jpg` (upright, ≤ 1600 px, JPEG 88,
  mirrored like the preview with the front camera) and uploaded to the NAS
  as `/Health/<account>/Progress photos/<yyyy-mm-dd>-<pose>.jpg` (account =
  the signed-in core account, `/` replaced) by a WorkManager job
  (`progress-upload`, network required, exponential retry; the same
  day and pose again overwrites). Uploaded names in prefs `progress`. The
  gallery merges the local files with `GET /api/ls` of that folder, so
  another phone of the account sees them; those come as NAS thumbs (256,
  1024 for Compare), cached. NAS client: `:lib:nas` (`mobile/lib/nas`,
  also Rhymes'), the base app's device token or a `nas token` from a PC.
- Camera: CameraX preview, last photo of the pose at 35 % over it, the
  poses (the next one is picked after a shot), 10 s timer (from the
  settings, switchable on the page), front/back camera.
- Reminders: WorkManager one-shot jobs `body-photo` / `body-measure` with
  the delay to the next time (`Schedule`): photos on the chosen weekday
  (monthly: its first in a month), not within 4 (20) days of the last
  photo; measurements on the chosen weekday once 1/2/4 weeks minus 3 days
  have passed, then weekly while overdue. The notification opens the
  camera or Measure. Rescheduled on app start, every refresh, a saved
  measurement, a photo and a settings change.

Differences from the mockup:
- The measurements page is titled "Measurements" (the mockup: "Body"); the
  counter counts the 15 steps (a pair is one), the list shows all 19 values.
- Month rows say "N photos" instead of "N weeks".
- "Keep off the phone's gallery" is always on (shown, not switchable).

### Fuel: enough to eat?

Design: docs/mockups/train-fuel.html (approved 2026-12-10). Engine
`Targets`/`Energy` in `train/Plan.kt`, `train/Fuel.kt`; UI `ui/TrainFuel.kt`.

- **Targets follow the current body**: `Trainer.profile` takes the latest
  `weight`, `height`, `bodyfat` of the `measure:` records (else the
  profile's), so every target and the optimizer recompute when a new
  weight is measured. kcal = BMR (Mifflin-St Jeor) × 1.3 (everyday life,
  `Energy.DAILY`) + the day's training + the goal. Training: a recorded
  session's `kcal` (else its length), else the plan's session estimated as
  4.5 kcal per kg per hour (`Energy.session`); 0 on a rest day. The goal
  is a share of maintenance (average day): muscle +10 % (150–400 kcal),
  strength +5 % (100–250), lose −20 % (300–750), fit 0. Protein per kg
  (muscle 1.8, strength 1.7, lose 2.0, fit 1.4) on the body weight; with
  body fat known on lean mass × 1.2; with a BMI over 30 on the weight at
  BMI 25 plus a quarter of the rest. Fat 25 % of kcal, carbs the rest.
  Water 35 ml/kg, +0.5 l on a training day. `Targets.of(profile, day)`
  without a burn is the average day (training spread over the week): what
  the optimizer's food rules compare with.
- Food › top: the card (kcal ring, "Protein x of y g · training/rest day")
  opens **Today**: day chip, ring with goal and training, protein, carbs,
  fat and water bars (tap: Nutrients), "Still to eat" with the usual foods
  of the last 30 days (most eaten; protein per kcal first when more than
  20 g protein is missing) – a tap logs the same again – and today's
  workout. "This week" (row on Food and Today): kcal bars against each
  day's target (dashed), protein dots, training days with a top line;
  amber under the optimizer's "OK" share (`FOOD_OK`, `PROTEIN_OK`).
- **What it means**: goal → energy (7 days before today, the optimizer's
  window, with the weight trend from the measurements of the last five
  weeks against the goal's aim) → protein → eating 1–4 h before the
  sessions of this week → plan (its active block changes, else "No change"
  and the block's end). Energy and protein statuses come from
  `Optimizer.states()` (the very rules `review` runs: a running change or
  a reason to start one is LOW with the rule's `what`) and its thresholds
  `FOOD_LOW/FOOD_OK/PROTEIN_LOW/PROTEIN_OK` (SHORT between, else ON TRACK
  /GOOD). Protein affects the plan only for muscle and strength goals.

Differences from the mockup: the workout row has no time of day (the plan
has none) and says "eat 1–4 h before"; the week's summary line reads the
tree ("On track · protein short twice").

### Who does what

- Phone (Health, `dev.pshell.health.train`): the exercise library
  (free-exercise-db, Unlicense, bundled), plan engine, levels, feedback
  decision, session with the phone as coach and the watch's live heart
  rate, Open Food Facts search and barcode (directly from the phone), the
  food log and totals.
- PC (`scripts/sync/foodai.py`, run by the sync daemon after each round of
  `training`, in a thread; only where `ai_run.py models` finds Claude Code):
  takes `aq:` records that wait or whose claim is older than 10 min, claims
  one (`state: working`, `pc`, `claimed`) and looks again after the merge
  (a later claim of another PC wins), runs `ai_run.py complete` (Claude,
  the shared default's model when that is Claude, else sonnet; no tools)
  with the photo as image and the text, asks for JSON only, checks it
  (known nutrient keys only, totals from the ingredients when missing),
  writes `result` + `state: done` or `error` + `state: failed`, and
  `photo: null`. With no such PC on, requests wait. The daemon syncs
  `training` and `food` (Sync.qml: with the health plugins or AI chat on)
  and keeps only a copy (`~/.local/state/pshell/sync/<col>.json`, no
  photos); nothing on the PC shows them yet.
- pcore: sync scope `household` (owner `@household`, every member reads and
  writes, `sync` events to every member), allowed only for the collections
  in `sync.HOUSEHOLD_COLS` (now `food`). Phone: `CoreRemote(api, "food",
  scope = "household")`.

### The Train tab (phone, round 1)

`ui/Train*.kt` over `data/Training.kt` (the records `training` and `food`
in `Repo`, a `Trainer` made anew whenever they change). Without a profile
the tab opens the profile; "Make my plan" builds the first block. Once a
day, after the first successful pull of `training` (so nothing written
before it can hide the server's records), the app settles skipped plan
days and runs the optimizer's review (prefs `train-daily`). The workout
takes the watch's live heart rate (`Link.liveHeartRate`, one start and one
stop per session, also when the app goes) and buzzes after a set and at
the end of a rest (`features.watch`); the screen stays on. Food that pcore
refuses (the household scope not deployed yet: 400) stays in the phone's
outbox and goes once pcore takes it. "Ate something" is on Today too.

Differences from the mockup:
- Progress is one page (levels, figure, badges, record, numbers, month,
  workouts) instead of two; the badges are in rows of five (nine groups).
- "Ate something" shows only today's kcal; the profile has no "Food today"
  block (that is the Food area) but a "Born" field (the kcal target needs
  the age), experience and the cycle (female, with `features.cycle`).
- How I feel is a page, not a sheet; the decision updates as tags change,
  "Done" saves it. Without a watch it asks sleep and its quality (no
  weight).
- Train settings show only what round 1 has: levels, losing levels, cycle
  (female), the watch.
- The unlock pill has no "Open" (the album is round 2); a muscle badge or
  the figure opens Levels for that group, an exercise chip on Plan or the
  name in the workout the exercise's ladder; an easier variant picked
  there counts for today's session.
- A dish or ingredient row asks how much (portion, servings, grams); "Eat"
  logs one serving or piece directly when there is nothing to choose.
