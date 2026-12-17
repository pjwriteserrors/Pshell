# Smart Home (`mobile/apps/smarthome`)

The feature app for the home (`dev.pshell.smarthome`, launcher name "Smart Home"), native Jetpack
Compose after `docs/mockups/smarthome-app.html` (all sixteen screens; English like the shell) with
the effect list, PC lighting and the scene editor of `docs/mockups/light-app.html`. Lighting is part
of it (no separate Light app). Plan: `docs/mobile-apps.md` › "10. Smart Home (mit Licht)" and
"Reihenfolge" step 9. The server side: `docs/core.md` › "Smart home", "LED strips", "Scenes".

- Build: `cd mobile && timeout 900 ./build.sh :apps:smarthome:assembleDebug --max-workers=2` →
  `mobile/apps/smarthome/build/outputs/apk/debug/smarthome-debug.apk`; tests
  `./build.sh :apps:smarthome:testDebugUnitTest --max-workers=2` (`SmartHomeTest`: hue and wheel,
  colour order, throttle and merging, strip state, effects, plugs and nodes, scenes and the
  libraries; `DevicesTest`: washer, vacuum, printer; `FilamentTest`: the filament view, labels, the
  swap plan, list lines and order, the month's cost, the spool form). Checklist: `docs/testing/smarthome-app.md`.
- No sign-in of its own: the base app (`:lib:link` `CoreConnection`) says where core is, lends its
  device token and the palette, and links the PCs. Signed like `:core`.

## How it fits together

```
pcore /api/smarthome (plugs, nodes, provider) ── events smarthome, wled, hass ──▶ Repo ─▶ screens, widgets
pcore /api/smarthome/scenes (scenes.py) ── event scenes ─────────────────────────────────────────▶ │
pcore /api/smarthome/notices ── event smarthome_notice / every 15 min ─────────────────────────▶ Notify
WLED strip ws://<host>/ws (at home, one per strip on screen) ◀── changes, 30 ms, newest wins ──── │
pcore …/wled/state (away, or the strip does not answer) ◀──────────────────────────────────────── │
PC link (base app) topics `lighting`, `printer`; /stream/printer through ICore.blob ◀───────────── │
pcore sync `streams`, `games` (read only) ── what a scene can wait for ─────────────────────────▶ │
```

- **Repo** (`data/Repo.kt`): `GET /api/smarthome` and `GET /api/smarthome/scenes`, kept in
  `files/cache/*.json` (cold start, widgets), refreshed by core's events (`/api/events`, while the
  app is in front: `smarthome` parts are merged by key, `wled {node, state}`, `scenes`,
  `smarthome_notice`, the rest for the washer and vacuum pages).
- **Strips, fast**: at home (`Addresses.where` = Home) every strip on screen has its own WebSocket to
  the strip (`StripLink`, `ws://<host>/ws`); a change shows at once (the app merges it into its copy
  of the state), goes out through a `Throttle` of 30 ms (first at once, then the newest, changes
  merged so a drag and a colour pick both land: `mergeState`), over the socket or `POST
  /json/state`. Reports of the strip and core are ignored for 1.5 s after the phone sent something
  (they lag behind the finger). Away from home, or when the strip does not answer, the same changes
  go to core (`POST …/wled/state`, 80 ms). Core still learns every LAN change through its own socket
  to the strip, counts effects and takes it as "by hand" (docs/core.md › LED strips).
- **Colours**: one wheel (`Wheel`): drawn as a sweep from 3 o'clock clockwise with hue 0 there, read
  back with `atan2` the same way; HSV ↔ RGB in `Colors`; tiles show the main segment's colour slots
  (black ones left out). Tests check that
  red, green and blue sit where they are drawn.
- **Check colours** (strip setup): the strip shows pure red, green, blue (the old state is put back
  after); the user taps what they see; `ColorOrder.derive` gives the order to set (`hw.led.ins[0].order`
  through `PATCH …/wled/config {order}`): sent channel c goes on wire byte i where the set order has c,
  the LEDs show byte i as what the user saw for it, so the right order is that string. A yellow
  answer or two the same: "The colour order cannot fix this".
- **Effects**: "Most used" from core's counts (`used` of `GET …/wled`), filled with usual ones,
  the current effect always among them; All effects (search), Palettes, Presets (save the look as a
  preset). Follows: the strip's sources (`links`), the followed first, three shown, "n more".
- **No lamps of Home Assistant** (decision 2026-12-09): Home Assistant only collects the smart
  devices and serves the API; lights are strips and PC lighting.
- **PC lighting**: the shell's topic `lighting` of every linked PC with `hook-openrgb` or
  `hook-openrgb-leds` on: per device Wallpaper / Live / Off, screen, FPS, smoothing, rescan; the tile
  toggles all devices between off and the mode they had.
- **Scenes**: core keeps them (`scenes.py`); the app lists, applies (tap), creates and edits them:
  name and icon, "Take lights as they are now" (`GET …/scenes/capture`), per light on/brightness,
  colour, effect or a source to follow (strips), mode (PC);
  starts: a time range on days (Mo–Fr, every day, own days) or from sunset to a time; series of
  Streams and games of Games (the synced collections `streams` `se:<id>` and `games`
  `g:<host>:<id>`, "Twitch: any live stream" = `live`), or any; "Back afterwards".
- **Plugs**: tap toggles (`POST …/devices/<id>/power`), the plug page shows watts, volts, amps,
  today/yesterday/month, what hangs on it (and adds devices: own ones, Home Assistant's, or ones
  already on the board), the schedule (`PUT …/devices/<id>/schedule`: off after, off at, tell me
  above), calibrate (voltage, a known load; undo), name and address.
- **Energy** (mockup `docs/mockups/redesign/smarthome-meter.html`): with meter readings on top
  the billing year (back payment or credit, the forecast against twelve payments, paid so far),
  "Meter today" (estimated between readings; Reading opens the keypad sheet, a tap the
  readings), kWh by month of the billing year (past solid, ahead faded); then now and the month
  (the whole home when the meter knows it), 30 days as bars, every plug's kWh and € with its
  devices, "Rest of the home" (meter minus plugs). The € icon opens Tariff: provider, price, base
  fee, payment, billing year from and the reading then, new prices from a day (`PATCH
  /api/smarthome/provider` with `year_from`, `from`).
- **Readings**: every reading with kWh and kWh/day since the one before, today's estimate on top,
  the billing year's first one flagged; tap removes (`DELETE …/provider/readings/<id>`), Reading
  adds (`POST …/provider/readings {kwh, day, old?}`). The sheet shows the expected number; one
  lower than the reading before is red until "New meter" takes the old meter's last number.
- **Home**: power now, the month, scenes, Running, then only the devices there is something to
  set or do with (LED strips, washer, vacuum, printer) as cards; a tap opens the device. Plugs are
  switched only on Sockets and the Plug page, never on Home.
- **Sockets** (tab, was "Devices"): by plug with a switch each, "Not on a plug", search the network (`POST
  /api/smarthome/scan`: plugs and strips, add with a name), add a device.
- **Washing machine, vacuum, printer**: see below.
- **Notifications** (`widget/Notify.kt`): core's notices (washer done, vacuum stuck, print done or
  failed, plug alert, spool swap soon, spool swap with the actions Resume and "Other spool",
  filament low, "Read the meter" once a month with the number typed right into it:
  `MeterReplyReceiver`), each once by id; heard on the event socket while the app runs and fetched
  every 15 minutes (`RefreshWorker`, `GET /api/smarthome/notices?since=`). Channels "Devices" and
  "Plug alerts" (the swaps go there too). A tap opens the device. Resume is a broadcast
  (`FilamentReceiver`): `POST …/filament/load {id: the waiting swap's spool, resume: true}`.
- **Widgets** (Glance, `widget/Widgets.kt`): Scenes (4×1, tap applies), Light (2×1, the strip
  opened last, tap toggles), Power (2×2, now, this month, forecast), Meter (2×1, 2×2, 4×2: today's
  estimate, back payment or credit, Reading opens the sheet), Washer (2×1), All off (1×1),
  Clean (1×1, `vacuum.start`), Filament (2×2 the spool in the printer with its grams; 4×1 while
  printing the swap counting down with a button to the swap on the printer page, a waiting swap
  with a button to choose the spool, idle the spool, the stock and weighing).

## Washing machine, vacuum, printer

- **Washing machine** (`ui/WasherScreen.kt`, `data/Washer.kt`; core `…/washer`, event `washer`,
  `hass`): my presets first (tap applies; hold: rename, use current settings, delete; "+" saves the
  current settings, `PUT …/washer/presets`), programs folded into families like the portal (length
  and steam variants), favourites from the runs, "All · n" with search by category; temperature and
  spin from the machine's selects, options (prewash, extra rinse 0–3, steam, anti-crease, hygiene+,
  good night, soil, water), "≈ duration · ends", "Ends at" (next 24 h, 30 min steps → `delayTime`),
  Start (locked while remote start or the machine is off). Running: ring with minutes left and
  the end, Wash/Rinse/Spin, program · temp · spin · options, water · power, hold 0.9 s to stop.
  More: last runs, done alert, remote start, drum clean · check-up · the device's other entities
  (`…/washer/call`).
- **Vacuum** (`ui/VacuumScreen.kt`, `data/Vacuum.kt`; core `…/vacuum`, `…/vacuum/map`,
  `…/vacuum/call`, `…/vacuum/dismiss`): Home Assistant's notes of the robot ("Clean the sensors")
  under the buttons, ✓ dismisses one there (mockup `redesign/vacuum-care.html` A), the first on
  Home's card in amber, each new one as notification `vacuum_care`; the map from the pixel runs (rooms, walls, path, robot, charger, obstacles), live (again on every camera change, every 3 s while it drives), rooms
  tapped in order, zone (a box, ×1–3), go here, find robot; mode, suction, water, passes; one main
  button by state (all, n rooms, zone, go here, stop, resume), pause, dock; station levels, last run.
  Settings: every group of the portal compact (cleaning, per room, station, care with hold to reset,
  obstacles, robot, map, schedule, do not disturb, drive). Not here: map zoom, room order by drag,
  no-go zones drawn, the run statistics.
- **3D printer** (`ui/PrinterScreen.kt`, `data/Printer.kt`): the shell's topic `printer` on the PC
  with the plugin `printer`; camera live (`camera {on}` while shown), fullscreen, light; progress,
  time left, layer, temperatures; pause/resume, stop; ACE slots, speed, dryer; jobs (print with the
  suggested slots, forget). The camera's FLV comes from the daemon's `/stream/printer` through the
  base app (`ICore.blob` allows that path; `CoreConnection.stream` hands out the pipe) into ExoPlayer
  over a `PipeDataSource`. Not here: print options.
- **Filament** (`ui/FilamentScreens.kt`, `data/Filament.kt`; core `/api/smarthome/filament`, event
  `filament`, docs/core.md "Filament"; mockup `docs/mockups/redesign/printer-filament.html`
  "Phone · Smart Home app" and "Phone · widgets"). Here and not in an app of its own: the spools
  belong to the printer, which is a device of this app, and the swap lives on the printer's page.
  The printer page gets Print / Filament / Stats (the tabs only with a core that has filament).
  Filament: the spool in the printer (Weigh, Swap = which spool is in, `POST …/load {id}`), the
  stock by grams (low in amber, "Low" filters), "+ Spool" (material, colour and its name, brand,
  net, empty spool, price, count, Orca profile as text), QR scan in the app bar (zxing, as the base
  app; the label says `pshell:spool:<id>`, as the shell prints it), without a camera a spool picker.
  Weigh: the gross weight typed on a keypad, the empty spool's weight (the spool's, else its
  brand's, typed once and kept for the brand), what is left; the printer key also loads it.
  A spool's page: ring, material · brand · price, grams, Weigh / Load, opened and dried (a tap
  sets today), the jobs that fit, its history; edit, delete, the label as a QR code. Print tab
  while printing with a plan: the next swap counting down (spool emptying, the next one, its
  layer) and "Swap now" (`POST …/swap`, asked first); a swap that waits: "Load <spool>", the spool
  that is in picked from the stock, Resume (`POST …/load {id, resume: true}`). Stats: this month's
  cost (filament and power), used, waste (prints that did not finish), the stock and its value,
  the last prints with their cost.
