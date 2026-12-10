# Health app – test list

The app: docs/health-app.md. Automated first, then by hand on the phone
(PJ's A55) with the watch (Active 2 NFC Square), cogi and iseeu.

## Automated

```
cd mobile && timeout 900 ./build.sh :lib:zepp:testDebugUnitTest :apps:health:testDebugUnitTest --max-workers=2
python3 scripts/amazfit/test_health.py        # decoding, the real night of 2026-12-07, DST, naps, the unfinished record
python3 scripts/amazfit/test_amazfit.py
python3 scripts/phone/test_health.py          # impossible nights dropped on load/merge, `health phone`
~/.local/share/pshell/sync-venv/bin/python scripts/sync/test_health.py
node scripts/amazfit/test_away.js             # the PC's away rule and dedupe
```

Kotlin: `HealthTest` (real night, 1092 h record, wrong sums, twins, nap,
steps = minutes, heart max/manual, stress by hand, DST, no future),
`AwayTest` (away from both, one path, removal/dismissal), `FetchTest`,
`ZeppTest` (Kotlin = Python), `InsightsTest`.

## Before

- [ ] Shell reloaded on cogi and iseeu, phone daemon restarted on both
      (docs/health-app.md › Phone and PC); `--col health` in the sync
      daemon's command line.
- [ ] Gadgetbridge off on the phone. Old app updated (it steps aside).
- [ ] Auth key at hand (Gadgetbridge, or the PC's Settings › Amazfit).

## Watch link

- [ ] Watch tab without a watch: „No watch chosen" → setup lists the
      bonded watch; pick it, key, Connect → „Connected · NN %".
- [ ] Old app's Watch screen shows only „Open Health"; its link stays closed.
- [ ] Keep connected on: foreground notification „Watch"; phone restart →
      it comes back; watch out of reach and back → reconnects.
- [ ] Fetch: card says „fetching", then „synced HH:MM".
- [ ] Find: the watch vibrates; Stop. Watch's „find my phone" rings the
      phone; Found stops it on both.
- [ ] Faces: the list, a tap wears one.
- [ ] Alarms: + Alarm → sheet; time (tap → picker), days, smart wake 30 →
      Save; the list says „Mon–Fri · smart wake 30 min"; switch off/on;
      Delete. Check on the watch.
- [ ] Watch settings: a setting changed shows on the watch; Hidden settings:
      Remember now, change one on the watch, What changed? → name it.

## Data (A)

- [ ] Sleep: last night's total under 24 h, bed–wake right, the stages add
      up (Deep + Light + REM = total, + Awake = the bar), score, heart avg,
      breaths; a nap in the afternoon shows as „Nap · NN min".
- [ ] 14 nights: no bar off the scale, headache days pink.
- [ ] Body Day: heart line through the day, resting/max at HH:MM, stress,
      SpO₂, HRV, skin; Week/Month: means per day; steps bars; calories and
      distance while connected.
- [ ] Steps on Today = the watch's own count (± what came since the fetch).
- [ ] Compare a night with the Zepp app / the watch's own sleep page.
- [ ] Import from Gadgetbridge (an export): „N days and M nights".
- [ ] On the PC: `scripts/phone/phonectl call health get` shows the phone's
      nights; >watch shows them.

## Notifications (B)

Cue each step with notify-send and wait (docs: physical device tests).

- [ ] Notify page: allow reading notifications; switches; an app switched
      off stays off the watch.
- [ ] At the phone (screen on, unlocked): a message → not on the watch.
- [ ] Phone locked 30 s, PC in use: a message → not on the watch.
- [ ] Phone locked, PC locked (or idle 1 min): a phone message → on the
      watch once; dismiss it on the watch → gone on the phone.
- [ ] Same, a PC notification (`notify-send test`) → on the watch once
      (not twice: not also from the old app's copy, not from the PC's
      amazfit plugin); dismiss on the watch → gone on the PC.
- [ ] Reply from the watch to a messenger → arrives.
- [ ] A notification removed on the phone → gone from the watch.
- [ ] Keep connected off, PC holds the watch (its plugin, key set): phone
      locked and PC away → phone and PC notifications come from the PC,
      once.
- [ ] Calls: ringing shows on the watch; reject / mute work.
- [ ] Music: the watch's music app shows the phone's player and steers it.
- [ ] Weather on the watch for the phone's place.

## Workouts and SpO₂ in sleep (data only, no screen yet)

- [ ] After a workout on the watch (with *Sleep breathing quality* on for
      SpO₂): *Fetch*; `watch-health.json` (app files) has `workouts` with
      the right type, start, duration, distance, calories, heart rate and
      zones as Zepp shows them; a strength workout its sets.
- [ ] The night after: `nights[date].spo2` / `spo2Min` near what Zepp shows.
- [ ] The same workout comes once in sync (`wo:<start>`) and on the PC
      (`watch-health.json` of the phone daemon), whoever fetched it first.

## Water, breaks, headaches

- [ ] Glass on Today → the PC's breaks count +250 ml (Breaks panel); without
      a PC the phone's own; Undo.
- [ ] Water & breaks: bottle sizes, Refill; interval switches switch the
      PC's plugins.
- [ ] Headache: strength, where, taken (+ own), the snapshot numbers → Save;
      appears in breaks.json on the PC (with strength/where/taken) after the
      sync daemon's round; Insights › list → open, change, Delete.
- [ ] Pressure falling card when the PC's 3 h change ≤ −3 hPa.

## Insights

- [ ] 30/90/Year switch; rows Headache/Other; findings only with ≥ 2
      headache days; numbers plausible against breaks.json and screen time.

## Widgets

- [ ] Today: steps and sleep rings, tap → app, tap sleep ring → Sleep.
- [ ] Water: + adds a glass (PC or phone), the number follows.
- [ ] Headache 1×1: one tap → „Headache logged", in the list with strength 0.
