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
(Album: round 2, *Collection cards*), profile and settings as icons in its head. Design:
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
    `paused_ms` (the pauses: left out of minutes and kcal, `activeMinutes`),
    `exercises` [{id, target {sets, reps, kg}, sets [{reps, kg, hr,
    at}]}], `hr_avg`, `hr_max`, `kcal`, `source` (plan).
  - `levels`: per muscle group {level, points, last, best (the highest
    reached; a level won back gives no new unlock), fell (the level it fell
    from, until it is back)} plus `total`, `rank` ("Iron Athlete II"),
    `unlocks` (ready, unspent), `settled` (the last day skipped plan days
    were counted).
  - `cards`: the collection, one field per card id → {at (ms), how
    (done|unlock|booster|set|achievement), seen (revealed)}; fields
    `b:<monday>` {at, cards [ids]} are the opened Sunday boosters. A field
    is written whole (records merge field by field).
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
    `for_dish` (an estimate of that dish's one serving: Dish › Estimate
    with Claude, or Kitchen's Estimate; the answer's nutrients go into the
    dish with `estimated: true` and the request is deleted),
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
  - Both kinds may carry `i18n`: `{"en": {"<source text>": "<English>"}, "de":
    {"<source text>": "<German>"}}` with every source text (ing: `name`;
    dish: `name` + `ingredients[].name`) in both languages. Written only by
    `scripts/sync/foodlang.py` (Claude haiku on a PC, field-level, never by
    the apps); brand names map to themselves; the apps fall back to the text.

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
- The AI worker on the Pi (docs/core.md "AI worker") runs the same foodai.py for every
  member, right away and whether a PC is on or not; the PCs below still take a request when it
  is away.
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
- Train settings: collection cards, reveal effects, levels, losing levels,
  streak, Sunday review, cycle (female); the coach block (see below).
- A muscle badge or
  the figure opens Levels for that group, an exercise chip on Plan or the
  name in the workout the exercise's ladder; an easier variant picked
  there counts for today's session.
- A dish or ingredient row asks how much (portion, servings, grams); "Eat"
  logs one serving or piece directly when there is nothing to choose.

### Scanned products without values (2026-12-16)

Open Food Facts knows some products without any nutrition facts
(`nutrition-facts-to-be-completed`). A scan of one
(docs/mockups/health-scan-no-facts.html) opens "No nutrition facts" instead
of the eat sheet: **Photo of the label** (up to 1200 px / 60 kB,
`Training.labelPhoto`) or **Estimate** (name, brand, barcode). Both are an
`aq:` of `training` with `kind: facts`, `for_ing`, `from: label|estimate`;
foodai.py answers with its facts prompt (per 100 g or ml; read off the
table, or estimated) and the app that sees the answer first (Health
`settleRequests`, Kitchen `applyEstimates`) writes `per100` and `facts:
label|est` into the household's `ing:` and drops the request. The eat sheet
then shows where the values came from (OPEN FOOD FACTS, FROM THE LABEL,
ESTIMATED). A product saved without values asks Open Food Facts again at
the next scan. In a dish being built the same block opens as its own sheet
(`Sheet.Facts`). Kitchen: the pantry entry of such a product and the
ingredient picker show it too (`FactsPanel`, `Sheet.Facts`).

The label goes to Claude in two forms: the photo (the camera's whole
picture now, `TakePicture` into the cache, not the preview; grey, up to
1600 px / 60 kB) and the text ML Kit reads off the full picture on the
phone (`ocr`, ≤ 3000 chars, as data). Claude takes the digits from the
text and the rows and columns from the photo, always per 100 g/ml (a
per-serving column only with its stated size). Facts without kcal,
protein, carbs and fat are refused (foodai.py "Could not read the label",
and the apps mark such an answer failed), so a label half read never lands
in the ingredient. **Delete ingredient** (second tap to confirm) is at the
end of an ingredient's sheet and on the no-facts sheet.

### Stop, hold, weights at home (2026-12-16)

- **Stop a workout** (docs/mockups/health-workout-stop.html): the ✕ asks.
  *Continue later* parks it on the phone (prefs `workout`, `Parked` in
  `ui/TrainSession.kt`: items, logged sets, skipped, index, pauses, heart
  rate) and lets the watch and the PCs go; the Plan tab shows it instead of
  today's card ("Paused · today 18:42", Resume / End). Resume brings it back
  with the same `start` id, waiting for Start; the time away counts as a
  pause. *End and save* (only with a set logged) saves what was done,
  *Discard* saves nothing. A PC's End still ends and saves.
  A running workout (after Start) also writes itself there on every change
  and every 30 s: when an update or Android ends the app, the Plan tab
  offers it back the same way (the time away counts as a pause).
- **Holds count down**: a hold item's button is "Hold 30 s"; the ring counts
  the hold, at 0 the set is logged (buzz) and the rest starts; "Done" ends it
  early with the seconds it lasted. The watch button and the PC's Done do
  the same (`Session.primary()`). Rep items say "Done · rest" (just "Done"
  without a rest). While a rest runs the main button is "Skip rest" (`Session.skip()`),
  next to "+30 s".
- **Weights at home** (docs/mockups/health-equipment-plates.html): profile
  `weights` = `{mode: plates|pairs, handle, bar, plates: {"2.5": 8}, pairs}`
  (`train/Weights.kt`). Dumbbells from a handle and the plates (4 plates a
  step for a pair) or fixed pairs; the bar with the same plates (2 a step).
  Start weights are the nearest load they make (the bar counts, at least
  `StartWeights.BAR` without one), progression goes to the next load, the
  workout's kg −/+ walks the loads. Under the target the workout shows what to put on
  (docs/mockups/health-plate-loading.html, `Weights.side`): "2 × 2.5 kg +
  1 kg each side" (fewest plates, heaviest first), "Bar only", "Handles
  only"; it follows the kg of the set. The old "heaviest dumbbell"
  (`dumbbells:24`) still caps when `weights` has no dumbbells.

### Form guide (2026-12-16)

Every exercise of the library has its movement pattern (`FormPattern`, 129
of them, each with its own looping figure, cues, mistakes and tempo),
checked by hand per exercise in `scripts/health/exercise-forms.tsv` and
bundled as the `form` field of `assets/exercises.json`; the name rules in
`Form.pattern` are only the fallback for exercises without one. The steps
are free-exercise-db's whole instructions, one per line
(`scripts/health/exercises.py`; before they were cut at 280 characters and
mostly lost the movement itself). The figures not built in
`ui/FormGuide.kt` are in `ui/FormFigures.kt` (two poses, lines for bench,
bar or box, some facing the viewer). All of them, with their exercises:
`docs/mockups/health-form-figures.html`.

The workout opens ready, not running: the clock, heart rate and sets start
with "Start" (the wait counts as a pause). The weight of a set is typed in
or stepped (1 kg for dumbbells) for every exercise with a weight, also
when the plan has none.

### Collection cards (round 2)

Engine `train/Cards.kt` (`Catalog`, `Album`, `Streak`, `Sunday`) and
`train/Moves.kt` (the pictograms); UI `ui/TrainCards.kt`; the reminder
`data/WeekReview.kt`.

- **Cards**: every exercise of the library but stretching and cardio (739),
  a bonus card per hand-made ladder of three or more rungs (its *set*,
  `set:<ladder>`) and the achievements (`a:<key>`): 775. Numbered in that
  order. Rarity by the level of the first hand-made ladder the variant is
  on, else `Ladders.levelOf`: Common L1–2, Uncommon 3–4, Rare 5–6, Epic
  7–8, Legendary 9–10; a set's bonus one above its rarest card; Mythic only
  for achievements (52 weeks in a row, 10 000 push-ups).
- **Owned** = the `cards` record ∪ what the sessions show: an exercise's
  first clean set, an achievement met (workouts 1/10/50/100/250, streak
  4/12/26/52 weeks, first pull-up, push-ups 100/1000/10 000, records 1/25,
  total level 10/30/60), a set complete. So sessions from before (or another
  device) count, without a reveal. Frames and foil are never stored: clean
  sets of all sessions (Bronze 10, Silver 50, Gold 100), foil ✦ after a
  record (a top set above the best before).
- **Earned → reveal**: `Trainer.finish` writes what the session newly earns
  (`seen: false`, `features.cards`); unlocks and boosters too. Waiting
  cards show as "New card · Open" on Plan and Album and open by themselves
  when Train shows again within 3 minutes of the workout. The reveal marks
  each card seen, buzzes the watch (`features.watch`), and with
  `features.effects` flips the card in with a flash; Uncommon+ particles,
  Rare+ holo shimmer (moved by the gravity sensor), Epic+ rays and glow,
  Legendary/Mythic bigger, more rays and sparks. "Show on the PC"
  (`features.coach_pc`) → `PcCoach.showCard`; "To the album".
- **Unlocks**: Progress "n unlocks ready · Open" → per muscle group the
  easiest variant not owned (hand-made ladders first, fitting equipment and
  limits) → spending one writes `levels.unlocks − 1` and the card
  (`how: unlock`). An unlocked variant can be picked on Levels before its
  level.
- **Album** (4th Train area, only with `features.cards`): owned of all,
  rarity rings (→ Rarities: per rarity the count, a sample, frames and
  foil), chips per muscle group and Achievements, the group's set bars,
  the cards (sets first, owned first; 24, then "All n"), locked ones as
  silhouettes; a card opens its page (big card, level, clean sets and the
  next frame, records, sets, the ladder's variants, how-to).
- **Pictograms** (`Moves`): a hand-made stick-figure pose per movement
  (≈70: push-up kinds, bench press, fly, pull-up, row, squat, lunge, hinge,
  bridge, plank, crunch, curl, press, raise, dips, carry, jumps …), picked by
  name, else by group and force; changed by seated, kneeling,
  incline/decline, one arm, alternating, wide/close grip, one leg, jumps;
  the equipment in the hands (dumbbells, barbell, kettlebell, cable to its
  pulley, machine, band, balls, plate), bench/bar/box/bars of the movement,
  an arrow of the motion, and a few degrees of arm angle from the id. Every
  rung of a hand-made ladder looks different (test).
- **Streak** (`features.streak`): weeks in a row with a session (plan or
  watch workout); a week with an ill or headache day pauses it; the running
  week does not break it. On Progress and the Sunday page.
- **Sunday review** (`features.review`): WorkManager `train-review` at the
  next Sunday 18:00 (scheduled with the body reminders), notification "Your
  week" → the page (also from Progress): sessions of planned, time, streak,
  volume against the week before (kg × reps; without weight ⅔ of the body
  weight), records, average resting HR; "Next week": the optimizer's look
  now (not written: progressions, a new block's lines) and the changes of
  the last 7 days; Adjust lets each be skipped (written as undone, so the
  rule rests) or undone; Looks good writes the rest. **Booster**: a week
  with at least one session and half the plan's days earns one, from its
  Sunday on (the last four weeks, unopened): three cards not owned near the
  levels reached (weighted to the common ones, the third Uncommon or
  better), the same on every device (seeded by the week).
- No buying, trading or deadlines.

Differences from the mockup: the album shows every set of the chosen group
(not one); the rarity rings are a row on the album and a page of their
own; the reveal's second line is the card's set progress; "Next" leads
through several cards.

### The PC and the watch as coach (round 2)

The session runs on the phone (`ui/TrainSession.kt`, `Session`); the PC and
the watch follow it. Settings › Coach: "On the PC" (`features.coach_pc`,
on), "Watch buzzes and counts" (`features.watch`, on), "Start the workout
playlist" (`features.playlist`, off, needs On the PC).

**PC** (`data/PcCoach.kt` → phone daemon `features/train.py` → shell
`core/services/TrainCoach.qml`, view `core/views/train/CoachView.qml`,
plugin `train-coach`, on with `phone`). Topic `train` (owner daemon):

| call | who | what |
| --- | --- | --- |
| `coach` {id, day, started, exercise, name, index, total, set, sets, reps, kg, hold, logged [{reps, kg}], rest_ms, rest_total, hr, next {name, sets, reps, kg, hold}, done_sets, total_sets, playlist, paused, paused_ms} | phone | the state; answer `{shown}` (a shell is there) |
| `end` {id} | phone | the coach closes, the playlist pauses |
| `card` {name, rarity, sub, number, frame, foil, kick} | phone | a card big for 9 s ("Show on the PC") |
| `act` {action: done \| more \| skip \| end \| pause \| resume} | shell, cli | to the phone of the session |
| `get` | shell, cli | `{session}`: what runs (after a reload) |

- The phone sends to every linked PC with the plugin on that is not
  locked, on every change (set, reps/kg, exercise, rest), the heart rate at
  most every 5 s, at least every minute. `id` is the session's start (ms).
- The daemon turns `rest_ms` into `rest_until` on the PC's clock (no clock
  skew between phone and PC), keeps the one session, forwards it to the
  shell only (an event straight to the shell peer, not to other phones) and
  ends one it has not heard of for 15 min.
- **Back-channel**: the shell calls `train.act`; the daemon sends the event
  `train`/`action` {action, id} with `hub.emit(..., device_id=<the phone
  that sent coach>)`, so only that phone gets it. The app listens with
  `core.events(pc, "train")` (like the notifications' `posted`/`closed`)
  and runs it on the session (`Session.act`): done = Set done, more =
  +30 s, skip = rest over, end = end and save, pause/resume. The rest timer lives in the
  session, not the page, so this also works with the page left.
- The coach opens on the screen focused when the session starts (Top
  layer, keyboard on demand): exercise n of m and the day, the name, sets
  × reps · kg, the sets as chips (done ones ticked, the current one lit),
  the rest as a big ring with its countdown (else the set number), heart
  rate, next exercise, progress over all sets, the song with play/pause and
  next while the workout playlist plays. Buttons +30 s, Skip (both while
  resting), pause and Set done, in a pause only Resume; keys Space/Enter,
  +, S, P (pause/go on), Esc (hide). IPC `train
  done|more|skip|pause|end|open|close|state`.
- **Pause** (phone, PC; mockup `docs/mockups/workout-pause.html`): the
  session's clock, the heart rate it keeps and the rest stand still
  (`rest_held` on the PC, the rest runs on after it); Set done, +30 s and
  Skip wait. Its time is saved as `paused_ms` and left out of the
  minutes, kcal and the week's minutes. The daemon turns `paused_ms` into
  `paused_since` on the PC's clock.
- Playlist: with `playlist` on, the daemon finds the playlist once per
  session in `~/Music/Playlists` (`PSHELL_PLAYLISTS_DIR`): the music
  player's setting "Workout playlist" (`workoutPlaylist` in `music.json`,
  default "Workout") by `#PLAYLIST:` name or file name, else the first
  whose name has workout/training/gym/sport/fitness. The shell loads it into
  the music player without opening its window and pauses it at the end if
  it still plays.
- Cards: the app's "Show on the PC" calls `PcCoach.showCard(core, card)`;
  it goes to the same PCs, the shell shows it on the focused screen (rays
  and pulse from rare up), a click or Esc closes it.

**Watch** (`features.watch`): live heart rate and the buzzes as before.
New: while the session runs, the watch's music screen is the coach
(`Duties.coachLine`, `Coaching.WatchLine`): during a rest it "plays" a
song named "Rest · Romanian deadlift 3/4" whose length is the rest, so the
watch's own bar counts it down; otherwise "Romanian deadlift 3/4 · 10 ·
16 kg"; the artist line is the heart rate ("128 bpm") or the day. Sent
when the picture or the heart rate changes and only while the music screen
is open. In a pause the title is "Paused · Romanian deadlift 3/4" and
any of the buttons goes on (it does not log a set; pausing stays on the
phone and the PC, so a press meant for the music cannot stop the
workout). The watch's play/pause and next buttons are **Set done** (`Zepp`
endpoint 0x001b button events, `Coach.button`; a second press within 3 s
counts once); previous and the volume stay music. At the end the screen
shows what plays again. A custom watch app (Zepp OS) would be needed for
anything more (own screen, a real button).

Needs: shell reload (TrainCoach, views, `core/plugins.json`,
`Surfaces.qml`, music settings), phone daemon restart (`features/train.py`,
`protocol.json`), the Health APK.

## Tabs (2026-12-14, docs/mockups/health-tabs.html)

Die Uhr ist ein Bereich unter anderen, nicht mehr der Kern: unten Plan ·
Food · Progress · Album (nur mit Sammelkarten) · Watch. Watch hat eigene
Tabs Today · Sleep · Body · Insights · Device (der frühere Watch-Bildschirm).
Watch-Today zeigt nur, was von der Uhr kommt (Schritte, Schlaf, Puls,
Stress, Sauerstoff). Wasser, Glas, Kopfschmerz und fallender Luftdruck
stehen oben auf Plan; die Pausen (Augen, Bewegen) auf „Water & breaks“.
Ohne gewählte Uhr gibt es keinen Watch-Tab; die Uhr wird dann in den
Train-Einstellungen gewählt. Widgets: Schlaf → Watch › Sleep, Heute →
Watch › Today, Wasser und Kopfschmerz → Plan.
