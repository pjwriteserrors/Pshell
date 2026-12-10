# Amazfit watch

`amazfit` is a page of the Pshell settings for Amazfit watches on Zepp OS
(`scripts/ipc.sh amazfit open`), made on an **Active 2 NFC Square**
(Bluetooth SIG vendor 0x0157 Huami, product 0x009C, firmware 3.3.2.1,
hardware 0.136.25.18). It is not the shell's watch face and app
(`docs/watch.md`, `>watch`): those run *on* the watch; this talks to the
watch's own firmware. The plugin is off by default; the watch need not be
there – the daemon waits for it and sets it up again whenever it comes back.

- `scripts/amazfit/amazfit.py` – the daemon (JSON lines on stdin and stdout);
  `amazfit.py dump` prints what the watch says over plain GATT, `amazfit.py
  probe` runs the first, keyless step of the Zepp OS handshake (the watch's
  public key) to check the link and the curve.
- `scripts/amazfit/gatt.py` – BlueZ as GATT client (dbus-python on GLib's loop
  in a thread of its own); HID reports are told apart by their Report
  Reference descriptor (`report:<id>:<type>`).
- `scripts/amazfit/zepp/` – Zepp OS without the radio: `ecdh.py` (B-163),
  `chunked.py` (the chunked transport and its encryption), `protocol.py`
  (`Session`: auth; `Zepp`: every endpoint used), `catalog.json` (every
  known setting with its group, type, label and values; the phone app gets a
  copy at build time).
- `scripts/amazfit/weather.py` – the watch's weather app asks the phone over
  Zepp OS's HTTP endpoint; this answers from open-meteo for the shell's
  place (`Weather.latitude/longitude`), in the JSON the watch expects.
- `scripts/amazfit/fakewatch.py` – a made-up watch (the watch's end of the
  transport and auth, and answers for every endpoint) for the tests and for
  `PSHELL_AMAZFIT_FAKE=1`.
- `core/services/Amazfit.qml` – starts the daemon, keeps `amazfit.json`
  (state dir, `chmod 600`: it holds the auth key), forwards notifications
  (`Notifs` calls `Amazfit.notified`), pushes what plays while the watch's
  music app is open, rings when the watch looks for the PC.
- `core/views/settings/AmazfitPage.qml`, `amazfit/AmazfitFigure.qml` (the
  watch, live: time, battery ring, a beating heart while it shares the
  heart rate, the keys lighting up), `amazfit/SettingRow.qml` (one setting,
  edited by its type).
- Phone: `mobile/lib/zepp` (`:lib:zepp`, the same protocol in Kotlin, the
  fetch and the days and nights, the away rule) and the Health app
  (`mobile/apps/health`, docs/health-app.md), which owns the phone's link;
  the old app (`dev.pshell.app`, `features/Watch.kt`) steps aside once the
  Health app is installed – see *Without the PC*.

## What the watch has

Found by reading its GATT database and report map, probing, and from
Gadgetbridge's Zepp OS support (which found out the protocol; this is a
fresh implementation of what goes over the air).

| Service | What | Use |
| --- | --- | --- |
| 0x180F Battery | level, notifies | battery on the page and the bar's warning |
| 0x180A Device Information | system id, serial, hardware, software (= firmware), PnP id | the page |
| 0xFEE0 → 0x2A2B Current Time | read, write, notifies | the watch's clock and how far off it is; set from the PC (11 bytes: GATT's 10 with day of week from Sunday = 0, a DST flag, the offset in quarter hours) |
| 0x180D Heart Rate → 0x2A37 | notifies – only while the watch shares it (*Share heart rate*, a Zepp OS setting) | live heart rate; with Zepp OS the daemon also starts a measurement (endpoint 0x001D) |
| 0x1811 Alert Notification → 0x2A46 New Alert | takes an alert (category, count, text) | answered, but shows nothing on this firmware (tested) – kept as *Plain Bluetooth alert* |
| 0x1812 HID, report 2 (input) | 8 bits: volume up, volume down, mute, play/pause, next, previous, stop, eject (consumer page) | the watch's music remote and camera shutter (volume up, meant for iOS); rules per key and app |
| 0x1812 HID, report 1 (input) | 8 bytes in keyboard layout – **not in the report map**, so the kernel drops it | read over GATT, shown on the page, a rule can answer it (*Keyboard report*) |
| 0xFEE0 → 0x0016 / 0x0017 | Zepp OS's chunked transport | everything below |
| 0xFEE0 → 0x0001, 0x0002, 0x0004–0x0006 | Huami's older sensor/activity/battery channels | not used: Zepp OS has endpoints for all of it |
| 0x1530 | firmware update | **never touched** |
| 0xFEE1 (0xFEDD/0xFEDE), 0x3802 (0x4A02), cc353442-… (c551c36a-…) | vendor services with a write and a notify characteristic each | nothing known about them; subscribing to them for 20 s brought nothing, and nothing is written to them |

Zepp OS (with the auth key) lists 30-odd endpoints; the daemon asks the
watch which it has (endpoint 0x0000) and only uses those:

- **Settings** (0x000A): every group the watch names (display, sound and
  vibration, lock screen, wearing side, offline voice, language, health,
  workout, system, Bluetooth, aGPS). The daemon asks each group twice: for
  the settings the catalogue knows, and with an empty list, which makes the
  watch send *everything* it has – also settings nobody has named yet. Those
  show on the page as *Setting 0x..* (hidden) and can be changed by their
  type like the others. A value is written back in the type the watch
  reported (the steps and weight goals changed type between group versions).
- **Alarms** (0x000F): 10, smart wake, days of the week.
- **Watch faces** (0x0023) and **apps** (0x00A0): the list, the face in use,
  switching faces, removing an app (asks first).
- **Menus** (0x0026): the app list, the shortcut cards and the control
  centre – order, shown and hidden.
- **Notifications** (0x001E): the shell's and the phone's notifications on
  the watch – only while nobody is at the PC (locked, or a minute without
  input) nor at the phone, and never while the phone holds the watch (see
  *Notifications: one way*); not while DND is on, if so set; dismissing one
  on the watch dismisses it in the shell (or on the phone), a reply goes to
  apps that take an inline reply. **Quick
  replies** (0x0013). Calls (`call`) exist in the daemon for the phone link's
  calls, not wired yet.
- **Music** (0x001B): while the watch's music app is open it gets title,
  artist, album, position, length and the volume; its buttons arrive as
  keys (play, pause, next, previous, volume) and go through the same rules. While a browser tab plays (plugin `browser-media`), play, next and
  previous go to that tab: play/pause, +10 s, −10 s (docs/browser.md).
- **Find** (0x001A): *Find* makes the watch vibrate; the watch's *find my
  phone* rings the PC and shows a notification (*Found* stops it).
- **Silent mode** (0x003B): *Do not disturb, both ways* links the watch's
  silent mode and the shell's DND.
- **Reminders** (0x0038), **calendar** (0x0007, events with place), **world
  clocks** (0x0008, with DST), **vibration patterns** (0x0018, per kind of
  alert, with a try), **user info** (0x0017: height, weight, year of birth,
  gender for calories and sleep), **time** (0x0047, with the next DST change),
  **device info** (0x0043), **battery** (0x0029, also the last charge),
  **steps** live (0x0016), **heart rate** live (0x001D), **weather**
  (0x000E + the HTTP endpoint 0x0001), **connection** (0x0015: MTU, pings).

Left out, and why: firmware and aGPS updates, voice memos, maps, Wi-Fi,
FTP, the assistant, loyalty cards and installing faces or apps need file
transfer (0x000D and the v3 channel 0x0023/0x0024 of service 0x1530) or the
vendor's servers – Gadgetbridge does them; app icons on notifications need
file transfer too, so the watch shows its own. The activity download
(0x004B) is Gadgetbridge's and the shell's face syncs the health data
(`>watch`).

## Every setting, tried on the watch (2026-11-03)

With the key, every setting of the display, sound, wearing, voice,
language, health, workout and system groups was written with another value
the watch allows, read back, put back and read again (`sweep`, below);
the lock code and the Bluetooth group were left alone, the aGPS values only
read. The watch took them all, with these findings:

- **0 is "never set"** for some bytes: the offline voice language, the pool
  length and workout 0x50 were 0 and do not take a 0 back (the pool length
  answers `06 02`, refused). They stay at 1 after the test.
- Changes the watch makes itself come back late: language, voice language,
  the button choice – read back right away they still show the old value.
- The system group acks with `06 02` although it takes the value.
- Coupled settings show what hidden ones are: whatever else changed when one
  was written was noted (and put back).

What the hidden ones are (the catalogue names them; *likely* ones say so):

| Code | Type | What |
| --- | --- | --- |
| system 0x29 | bool | **Battery saver** – on, the watch turns off raise to wake, cover to mute, read aloud, breathing quality and the workout prompt, cuts the screen timeout to 5 s, lowers workout detection |
| agps 0x07 | string | the GNSS chip's firmware (`AG3352B_V3.1.0_20250120,S`, Airoha AG3352) |
| display 0x07 | byte 0–2 | the always-on look, likely: it follows *Always-on follows the watch face* (off → 0, 2 switches that off) |
| wearing 0x01 | byte 0/1 | likely the wrist (next to *Buttons on*) |
| workout 0x04 | byte 0/1 | likely how heart rate zones are worked out: while 1, zones written to 0x05 land in 0x06 |
| workout 0x06 | 6 shorts | the second set of heart rate zones (reserve) |
| workout 0x07 | short 30–100 | likely the resting heart rate for the zones (0: the watch's own; not written) |

Not known yet: display 0x11, 0x12; health 0x15–0x18 (0x18 takes the
intervals 0/1/5/10/15/30 min), 0x61, 0x71; workout 0x50; system 0x09, 0x0d,
0x19, 0x1f, 0x20, 0x24 (0–12), 0x27, 0x2a; Bluetooth 0x01, 0x03; aGPS
0x0b–0x0f. Writing them changes nothing else the watch reports, and 0x1f,
0x20, 0x27, 0x2a were not taken. Their meaning shows on the watch only:
the page's *Hidden settings* card remembers every value, and after one
setting is changed in the watch's own menu, *What changed?* lists the code
that moved – and lets it be named (`names` in amazfit.json).

## Health data

The daemon fetches what the watch measured after it connects and every 30
minutes (`zepp/fetch.py`): endpoint 0x004B takes `01 type since`, answers
`10 01 01 length start`; `02` sends the data as numbered packets on
characteristic 0x0005, then `10 02 01 crc32`; `03 09` acks and **keeps it on
the watch** (`03 01` would clear it – Gadgetbridge does that, which is why the
watch hands out only what came after Gadgetbridge's last sync). Types:
activity (8 bytes a minute: kind, intensity, steps, heart rate, ?, sleep,
deep, REM; kind 115 not worn, 118 charging, 120 asleep), sleep sessions (594
bytes: bed, wake, score, average heart rate, the stages light 4 / deep 5 /
REM 8 / awake 7, their sums), stress (a byte a minute; 0x12 the manual
measurements, 5 bytes each), blood oxygen (70–100 kept), skin temperature,
breathing rate in sleep (4–40), resting/manual/max heart rate (25–230), HRV
(1–250), PAI, SpO₂ in sleep (0x26: version 2, then 30 bytes each – time,
SpO₂, duration, 6 highs, 6 lows, 6 signal qualities and 6 more bytes;
time and SpO₂ are read, 70–100, and only when one of the six qualities is
not 0 – without measurements the Active 2 writes placeholders: 100, highs
100, lows 99, no signal, every 31 min of the night, seen on 2026-12-10;
a night whose readings are all 100 gets no SpO₂ either), workouts (below).
A kind the watch has nothing of gets its `since` kept where it was asked
from (the Active 2 had no workouts in 60 days and no SpO₂ outside sleep
on 2026-12-10). Stores from before (`version` < 2) drop their SpO₂-in-sleep
samples on load, and nights with only placeholders lose `spo2` (the phone
builds and syncs them again).

**Re-read window (36 h, `REREAD`)**: an unfinished record (a night still
going, a workout not yet ended) holds `since` at it only while it is less
than 36 h old; an older one is passed over by a minute. On 2026-12-10 the
phone's `since.sleep` stood at 2026-11-13 17:21 – a record the watch never
closed – and every fetch read four weeks of sleep again. The kinds kept a
minute at a time (activity, stress, temperature) move `since` to the end of
what came, minutes without a value included (stress not measured: 0xFF),
but no further than 36 h ago, and the next round is asked from there. The
watch hands stress out in pieces (2026-12-10: 33 bytes of 0xFF from
11-12 13:01, then 11-13 17:21 – 11-25, 11-26 – 12-08, 12-08 – now); before,
the first piece without a value ended the kind's fetch and left `since`
where it was, so the phone had no stress after 2026-11-12 (3 508 readings
came with the first fetch after the fix). The same fetch showed three
unfinished sleep records (11-13 17:21, 11-26 23:57, 12-09 22:53), each
beside the finished night: the first two are passed over now, the last
holds `since` until 36 h after it. Samples are keyed by time, so whatever
is read again replaces itself. The Health app and the PC daemon log each round
(`pshell-fetch` in logcat on the phone).

**Workouts** (Gadgetbridge's `FetchSportsSummaryOperation.java`,
`FetchSportsDetailsOperation.java`, `ZeppOsActivitySummaryParser.java`,
`ZeppOsActivityDetailsParser.java`, `ZeppOsActivityType.java`, `huami.proto`)
come one per round: 0x05 from `since` gives the first workout's summary –
2 bytes version 0x8000, then the protobuf `WorkoutSummary` – with its start
as the round's start time; 0x06 asked from that start gives its track (BER
TLVs); the next summary is asked from the workout's end (a minute later
when it began and ended in the same minute), at most 10 a fetch. Read:
type (the code and Gadgetbridge's kind name, `auto` when the watch found
it itself), duration, active and paused time, distance, calories, average,
maximum and minimum heart rate, the seconds in the 6 heart rate zones and
their upper bounds, aerobic and anaerobic training effect, load, VO₂max,
steps, cadence, stride, pace (s/km; swimming s/100 m), ascent and descent,
jumps, laps; from the track the heart rate (the last value of each second,
one every 5 s, as `[s from start, bpm]`) and strength sets (`[reps, kg]`,
0 without weight). Every value outside what a body or the watch can do is
left out; a summary without a duration of 1 s – 24 h is passed over (the
fetch goes on a minute after it), one that would end in the future is not
kept and fetched again. GPS, speed, laps and swimming intervals of the
track are skipped.

A sleep session the watch has not finished carries 0xFFFF as its end and
zeros for the sums. Read as it was, it made a night of 65 536 minutes
("1092 h of sleep"), dated six weeks ahead, which stayed "last night" for
weeks. Now a session is a night only with a real start and end, at most
20 h; its stages are cut at 100 and must lie inside it; sums that cannot
be (larger than the night, or zero beside stages) come from the stages;
score > 100 and an average heart rate outside 30–200 count as none. An
unfinished one is not kept, and the next fetch starts no later than it,
so the finished one comes again. The same session under a second record
time is kept once. The night of a date is its longest session ending
between noon before and 18:00; short sleeps (under 3 h, begun 9:00–20:00)
are its `naps`; a night has `breathing` (the mean while asleep) and `at`,
and with readings `spo2` (the mean), `spo2Min` and `spo2Samples` (`[minutes
from bed, %]`); a reading before midnight rebuilds the night that ends the
next day. A workout is kept by its start (epoch s), dated by the local day
it began; the same one twice is one (another start within a minute and the
same type counts as the same).
Days run from local midnight to midnight (23 or 25 h when the clocks
change); the day's maximum takes the watch's max heart rate too, `manual`
lists the manual measurements, manual stress counts with the automatic.
No day or night is built for a date after today, and the phone daemon
(`sane_night`) drops impossible nights when it loads, merges or gets one
from the face. With the realtime steps (0x0016) come today's distance (m)
and calories (kcal). `zepp/healthbuild.py` keeps them raw (`amazfit-health.json`, 120 days)
and builds the days and nights of the watch's health history
(`pshell_phone/health.py`): the shell hands them to the phone daemon
(`health.add`), where >watch and the phone app see them. A Gadgetbridge
database export (Gadgetbridge → Settings → Export database) brings the
history before that: *Import* on the page, read only. The days and nights
also go through the sync collection `health` (`wd:<date>`, `wn:<date>`,
`wo:<start>` for workouts, docs/sync.md), so every PC and the Health app
have what any of them fetched. A Gadgetbridge export brings its workouts
too (`BASE_ACTIVITY_SUMMARY.RAW_SUMMARY_DATA`, without the track).

## Notifications: one way

A notification goes to the watch only while the user is at neither the PC
nor the phone, and only by one way (`core/lib/WatchAway.js`):

- **The Health app holds the watch** (`dev.pshell.health`, *Keep
  connected*): it tells the phone daemon every few minutes (`health phone`
  {owner, inUse}, in the `watch` topic as `phone`). The phone delivers its
  own notifications and the PC's – those reach it through the topic
  `notifications`, which the PC sends only while nobody is at it. The PC
  sends nothing to the watch.
- **The PC holds it** (the phone's word is missing or older than ten
  minutes, or says it does not): the PC forwards its own notifications
  and the phone's (as they arrive in the shell, `Incoming.qml`) when it is
  locked or idle for a minute and the phone is not in use; a dismissal on
  the watch dismisses the phone's notification on the phone.

Whether the user is at the phone, on the PC: the base app's `phone.status`
(`inUse`, `since`; in use, or put away less than 30 s ago), else the Health
app's word (`WatchAway.atPhone`). While at the phone a phone notification
makes no toast on the PC either; it only lands in the list.

Each notification once: one posted again unchanged is not sent again, a
changed one replaces itself under the same id (PC ids below 2³⁰, the
phone's above), one removed at its source goes from the watch.

## Smart wake

An alarm wakes at the best moment when it has a window: the watch then rings
in light sleep up to that many minutes before the time. Found on the Active
2: the window is the last byte of the alarm (`03 01 flags pos h m days 00 00
00 00 window`) and the watch marks such an alarm with flag 0x02 itself; flag
0x01 alone (Gadgetbridge's smart flag) it drops. It takes 10, 20, 30, 40 and
50 minutes; anything else it keeps as 70. The *Smart* chip of an alarm (PC)
or its moon (phone) goes off → 10 → 20 → 30 → 40 → 50 min.

## Auth key

Zepp OS encrypts everything with a session key made from ECDH on NIST
B-163 and the 16-byte key the watch was paired with: the phone sends `04 02
00 02` + its public key to endpoint 0x0082, the watch answers `10 04 01` +
16 random bytes + its public key, the phone answers `05` + AES(key, random)
+ AES(session, random), the watch `10 05 01` (or `25`: wrong key). The
session key is bytes 8–23 of the shared point xor the auth key, the first
sequence number its bytes 0–3; each message is padded with the sequence
number and a CRC32 and encrypted with AES-ECB under the session key xor
the message's handle.

The key is Gadgetbridge's (the watch's settings there, *Auth key*) or, when
the watch was paired with Zepp, the one Zepp's servers hand out
(huafetcher). The page takes it (32 hex digits, `0x` allowed), or
`scripts/ipc.sh amazfit key <hex>`. A wrong key costs nothing: the watch
answers 0x25 and the page says so. The session is the PC's own, on the PC's
own connection: the phone's link to the watch is a different one.

## The connection

The watch is bonded with the PC (paired once in the Bluetooth panel) and
connects to it by itself – the shell's watch face and app use that link
for the phone daemon's peripheral, and BlueZ resolves the watch's GATT
server over it. While it is not connected the daemon asks BlueZ to connect
every 90 s (*Connect when it is near*). Each time it comes: the GATT values
are read, the HID reports and the battery subscribed, the clock set when it
is off by 3 s or more, the Zepp OS session started; the session's things
(weather place, world clocks, quick replies, user info) go on again once
the watch has listed its endpoints. The uhid input device BlueZ makes for
the HID service is grabbed while the shell answers the keys, so apps do not
get them twice.

## Without the PC: instead of Gadgetbridge

The **Health app** (`dev.pshell.health`, docs/health-app.md) is the phone's
end of the watch: the watch the phone is bonded with, the same auth key, and
over its own GATT connection the Zepp OS settings (all groups, the hidden
ones too, with *Remember now* / *What changed?* and names kept in the app),
alarms with smart wake, faces, battery, firmware and *find*. With *Keep
connected* its service holds the link (Android's autoConnect brings it back
when the watch is near) and does Gadgetbridge's job, so Gadgetbridge should
be off: notifications while the user is away from phone and PCs (*Notifications:
one way*; replies go back through the notification's reply action or the PC's
`notifications reply`, a dismissal clears it at its source), calls (reject
needs *answer calls*, mute silences the ringer), the watch's music app
steering the phone's player (media sessions, read with the notification
access), weather for the phone's place (coarse location, open-meteo), *find
my phone* (rings until *Found*), and the health data every 30 min – kept in
the app (`watch-health.json`, the same builder as the PC's), put into sync
(`health`: `wd:<date>`, `wn:<date>`, `wo:<start>`) and handed to each linked PC
(`health.add`); what a PC fetched comes back the other way (`health.get`,
sync).

The old app (`dev.pshell.app`) had all of this in its Watch and Health
screens; once the Health app is installed it no longer opens the link (its
Watch screen only offers *Open Health*), so there is one Bluetooth owner of
the watch on the phone. Its Health screen still shows what it had, through
the same checked builder (`:lib:zepp`).

## Testing

```
python3 scripts/amazfit/test_amazfit.py          # the protocol against fakewatch.py
python3 scripts/amazfit/test_health.py           # decoding and the days and nights, a real night
python3 scripts/phone/test_health.py             # the phone daemon drops impossible nights
node scripts/amazfit/test_away.js                # away from both, one way per notification
mobile/build.sh :lib:zepp:testDebugUnitTest --max-workers=2   # Kotlin = Python, the real night, the away rule
python3 scripts/amazfit/amazfit.py dump          # plain GATT, read only
python3 scripts/amazfit/amazfit.py probe         # the keyless first auth step
PSHELL_AMAZFIT_FAKE=1 python3 scripts/amazfit/amazfit.py   # a made-up watch
```

`PSHELL_AMAZFIT_DRY=1` reads but writes nothing to the watch once the
session is up (logged) and runs no action. On the real watch (2026-11-03)
the GATT side, the time write and the keyless auth step were tested; the
watch's public key came back and lies on B-163, so the transport, the
decoder and the curve are right. Everything after the key – the session
itself and every Zepp OS endpoint – was tested only against
`fakewatch.py`.
