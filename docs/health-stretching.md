# Health: stretching, posture, plan days and focus, food log

Mockup (approved 2026-12-15): `docs/mockups/redesign/health-stretch.html`
(interactive; Plan, Food, Progress, Cards tabs). This file is the build spec.

## Stretching (profile `features.stretch`, default on)

- Every workout has three phases: **warm-up** (dynamic only, for the muscles
  of the day, plus one light ramp-up set of the first exercise), **training**,
  **cool-down** (static holds, 2 × 30 s per side, for the muscles trained
  that day, most sets first). Long static holds never come before training
  (> 60 s per muscle costs strength).
  `features.warmup` / `features.cooldown` switch a phase off (default on).
  A "longer warm-up" decision (Feedback) adds 2 items.
- **Extra sessions** (profile `stretch.extras`: list of `{id, when: rest|days|per,
  days: [0..6 Mon=0], per, focus: auto|full|hips|back|chest|wind, min}`; a reminder time is not built yet)
  are booked by the user. `rest` = every rest day; `per` = n per week on the
  days with the least load (rest days first). On a training day an extra
  session is an evening card, never before training. `auto` focus = the
  regions stretched least this week, weighted by posture.
- **Weekly goal** `stretch.goal` minutes (default 50). Minutes come from the
  warm-up/cool-down items and extra sessions actually done (`ses:` records,
  `source: "stretch"` for extra sessions, `phase` per exercise).
- `features.stretch` off: no phases, no extras, no flexibility parts anywhere.

## Posture (profile `posture: ["lordosis", "head"]`, empty = off)

- Swaps in the training keep the muscle and the sets (no loss for muscle
  building): crunch → dead bug, leg press → hip thrust, hanging leg raise /
  plank → RKC plank, back extension → bird dog, rear delt fly → prone Y-T-W;
  head: lateral raise −1 set + face pull 3 × 15, pull day + chin tuck head
  lift 2 × 10, full body + band pull-apart 2 × 20.
- Warm-up adds chin tuck + wall slide (upper days, head) / posterior pelvic
  tilt + glute bridge (lower days, lordosis). Cool-down adds upper trap
  stretch + suboccipital release (head) / half-kneeling hip flexor stretch
  with the glute squeezed + child's pose (lordosis).
- Cues on the big lifts while posture is on ("Ribs down, glutes tight – no
  arch" on overhead press, "Brace, pelvis neutral at the bottom" on squats,
  "Hinge at the hips, no arch at the top" on hinges).
- **Checks** `pc:<ms>` records `{wall: cm (back of head to wall), hip: ok|tight
  (Thomas test)}`; monthly. Progress › Posture shows the wall figure: straight
  share `q` = 0.8 · (first − last)/(first − 2 cm) (+0.2 at ≤ 2 cm) (+0.2 hips
  ok), clamped 0..1.

## Plan days and focus

- `profile.weekdays` (optional, list of `mon..sun`, 1–6): the days picked by
  hand. Without it `profile.days` and the engine's own days as today.
  The split for n days stays `PlanEngine.split`; with picked days the
  templates go on those days in the order with the least overlap of compound
  muscle groups on back-to-back days (Sun→Mon counts).
- `profile.focus` (any of legs, glutes, arms, chest, back, shoulders, core;
  empty = full): +1 set (max 5) on the focus group's exercises (legs includes
  calves), one more exercise for each focus group on up to two days that
  already train it (at most two added a day), −1 set (min 2) on isolation exercises of the other groups.
- A change of either rebuilds the plan at once (as other profile changes).

## Exercises (library additions, `PS_` ids)

New in `assets/exercises.json` (with cues, mistakes and a form figure):
`PS_Chin_Tuck`, `PS_Chin_Tuck_Head_Lift`, `PS_Wall_Slide`, `PS_Prone_YTW`,
`PS_Posterior_Pelvic_Tilt`, `PS_Bird_Dog`, `PS_RKC_Plank`,
`PS_Hip_Flexor_Glute`, `PS_Couch_Stretch`, `PS_Doorway_Chest_Stretch`,
`PS_Open_Book`, `PS_Upper_Trap_Stretch`, `PS_Suboccipital_Release`,
`PS_Leg_Swings`, `PS_Lat_Stretch`, `PS_Pigeon`, `PS_Biceps_Wall_Stretch`,
`PS_Cross_Body_Shoulder`, `PS_Thoracic_Extension`, `PS_Supine_Twist`.
Reused: `Cat_Stretch`, `Childs_Pose`, `Dead_Bug`, `Band_Pull_Apart`,
`Face_Pull`, `Butt_Lift_Bridge`, `Barbell_Hip_Thrust`, `Plank`,
`Arm_Circles`, `Standing_Hip_Circles`, `Triceps_Stretch`, `Quad_Stretch`,
`Seated_Floor_Hamstring_Stretch`, `Standing_Gastrocnemius_Calf_Stretch`.

## Cards

Sets "Straight neck", "Neutral pelvis", "Open hips", "Open chest",
"Warm-up" from the exercises above (owned when done once, frames by count as
other cards); achievements "Head to the wall" (wall ≤ 3 cm), "Free hips"
(hip ok), "Stretch week" (weekly goal met). Card art = the form figure.

## Food log

- Food tab: day switch (today and back), the day's `ate:` entries (time,
  name, amount, kcal, protein; unknown kcal "–"). An entry opens a sheet with
  its nutrients and source; **Remove** (with Undo) and **Eat again**.
- Nutrients page for the chosen day: all macros and the eight micros; a
  micro unknown for every food shows "–"; tapping a nutrient lists the foods
  it came from and the ones where it is unknown. Label "known for n of m foods".

## Built (2026-12-15, build 500780)

`train/Stretch.kt` (warm-up, cool-down, extras, weekly minutes), `train/Posture.kt`
(swaps, cues, checks), `PlanEngine.schedule` and focus in `train/Plan.kt`,
phases in `ui/TrainSession.kt` (`stretch` list and `source: "stretch"` in `ses:`),
`ui/TrainStretch.kt` (settings, extra session page, posture check, wall figure,
Progress › Flexibility/Posture), mobility sets and achievements in
`train/Cards.kt`, food log in `ui/TrainFood.kt`. Tests: `StretchTest`.
