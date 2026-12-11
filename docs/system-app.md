# System (`mobile/apps/system`)

The feature app for the PCs and the server (`dev.pshell.system`, launcher name "System"), native
Jetpack Compose after `docs/mockups/system-app.html` (ten screens, approved 2026-12-10). Five tabs:
Monitor, Tasks, Updates, Access, Studio; pages Plugins, Alarms, VPN, Connections, Picture of the day,
Studio lists, SSH files, Terminal; the task sheet; two widgets. English like the shell. Plan:
`docs/mobile-apps.md` › "12. System" and "Reihenfolge" step 9. It replaces System, Connections,
Updates, SSH, Terminal, Virtual machines and Studio of the old app (`mobile/app/…/features/`).

- Build: `cd mobile && timeout 900 ./build.sh :apps:system:assembleDebug :apps:system:testDebugUnitTest --max-workers=2`
  → `mobile/apps/system/build/outputs/apk/debug/system-debug.apk`. Checklist: `docs/testing/system-app.md`.
- No sign-in of its own: the base app (`:lib:link` `CoreConnection`) lends the links to the PCs, the
  device token (pcore's health, sync `looks`) and the palette. The terminal needs ICore version 5
  (new netcore APK); everything else works with ICore 4.

## Where things are

```
phone ── topic `system` (stats; tasks: alarms, alerts, net, gpuTemp) ──▶ SystemTopic.qml ── TaskManager.qml ── taskmgr daemon
      ── tasks {view, sort} / task {key} / show {key} / alarms {kind, on} / end / kill / pause / resume ──▶
phone ── topic `updates` (check / updateAll / update / readNews) ──▶ UpdatesTopic.qml ── Updates.qml
phone ── vpn status / up / down / autoconnect {on} ──▶ phone daemon features/vpn.py (plugin phone-vpn for phones)
phone ── topics `ssh` (browse / send / connect), `machines`, `connections` ──▶ SshTopic / MachinesTopic / ConnectionsTopic
phone ── plugins list / set {id, on} ──▶ phone daemon features/plugins.py ── ~/.local/state/pshell/plugins.json
phone ── studio look / take / themes / palettes / apply / combinations / combination / styles / style /
         motions / motion / dress / wear / dailies / daily / dailyAuto / adopt ──▶ features/studio.py
phone ── topic `sounds` (mode / volume / quietDnd / pack / previewPack / moment / reset / preview)
         ──▶ SoundsTopic.qml ── Sounds.qml (sounds.json, scripts/sound_packs.py)
phone ── CoreConnection.terminal (ICore 5) ── netcore ── WebSocket /stream/terminal ──▶ features/terminal.py
phone ── GET /api/health/now ──▶ pcore (Server chip)
phone ── GET /api/sync/looks ──▶ pcore ◀── sync `looks` (adapter Looks, scripts/look.py) ◀── every PC
```

Wire formats of the PC's side: `docs/mobile.md` › "System app: the PC's side".

### Decisions

- **Plugins of another PC through its own link**, not through sync: a switch only matters on the PC
  it lies on, and the list must be live to switch it. A PC that is off shows no list and no
  differences. Sub-rows: a plugin that requires exactly one plugin of its category sits under it.
  Switching one on also switches on what it needs; "phone" cannot be switched off from the phone.
- **Looks in sync scope `user`**, one record per PC (`look:<host>`): the sync daemon's engine only
  knows the user scope, and the pattern is the one of `screentime`. Each PC writes only its own; any
  device reads all. "Take" sends the other PC's record to `studio take` on the chosen PC, which applies
  what differs and says what it could not (`missing`, e.g. a wallpaper that is not in its library).
- **Alarms** are the task manager's alerts. The PC keeps the last ten in `system` › tasks.alerts; the
  app posts a notification for each one newer than the last it saw of that PC (one per PC and kind),
  whenever it reads `system` (while open, and every 15 minutes in `CheckWorker`, the fallback) and
  when the PC pushes one. The switches are the PC's own (`settings.alerts`), so the desktop and the
  phone get the same alarms; with the plugin `task-manager-alerts` off the page offers to switch it on.
- **Push for alarms**: the shell's event `system.alert` (SystemTopic.qml) stays with the phone daemon
  (`scripts/phone/pshell_phone/features/alarms.py`, hub `claimed`), which passes it on as
  `system.alert` {id, pc, kind, key, name, text, detail, at} to each linked phone by the rules of the
  PC's notifications to the phone: "away" (default; the desktop already showed it when the user is
  there), "always", "off", decided when it happens. A phone that was not linked gets what it missed
  of the last half hour when it comes back. netcore (`EventsToApps`, routes in `lib/link` `AppPush`)
  hands it to System as the broadcast `dev.pshell.system.ALARM` (`dev.pshell.permission.CORE`);
  `AlarmReceiver` posts it through the same "newer than the last seen of that PC" as the poll
  (`Alert.fresh`), so poll and push never tell one twice. One path only: the desktop notification
  carries the hint `x-pshell-alarm`, the mirror marks it `alarm`, and netcore drops that mirrored
  copy while System is installed (without System it still comes as an ordinary PC notification).
- **VPN card**: the phone's own tunnel comes from Android (`TRANSPORT_VPN`, its address); the switch
  opens Android's VPN settings, since the tunnel belongs to the WireGuard app. The server's ping, the
  devices and the problems come from `vpn status` of the chosen PC. The VPN page switches that PC's
  tunnel and "Connect on start" (NetworkManager autoconnect).
- **Picture of the day**: `studio dailies` lists every source of the chosen PC (a refresh fetches
  new ones); a PC button runs `studio daily` there, "Phone" fetches the picture as a blob and sets it
  with `WallpaperManager` (home and lock screen). "Every day on <PC>" is `studio dailyAuto` (the
  daemon applies it once a day); "Every day on the phone" is a `DailyWorker` every 6 hours that sets
  it once per day.
- **New wallpaper from the phone** (Studio's picture button): uploaded into the PC's downloads, then
  `studio adopt` moves it into the library and applies it.
- **Terminal**: netcore ICore 5 `terminal(pc, query, listener)` opens the daemon's `/stream/terminal`
  WebSocket with the link's pinned client certificate and hands the bytes over binder; the shell on
  the PC ends when the app's process dies. Updates' "Terminal" runs `yay -Syu`, SSH's runs
  `ssh user@host` (needs `editCommands` on the PC, as before).
- **Sounds** (Studio › "Sounds" chip, while the PC's plugin `sounds` is on; mockup
  `docs/mockups/old-app-rest.html`): the PC's own sounds, not the mixer. Mode Off / Buttons / All
  (the PC's fourth mode, only the automatic ones, shows no segment chosen), volume (sent when the
  finger lets go), "Quiet during do not disturb", "Single sounds" with how many are on, the packs
  (play: `previewPack` plays a click, a switch and a notification of that pack with `pw-play`
  without choosing it; a tap chooses it, the PC then plays its demo itself). Single sounds: every
  moment (buttons first, then the automatic ones), play (`preview`, heard whatever the settings
  say), the pack its sound comes from now (`pack` per moment: the chosen pack, or the shell's own
  where it lacks the file; `core/lib/SoundPick.js`), on/off, reset in the header while something
  differs. Switches show at once and are corrected by the topic.
- **Server chip**: pcore's `/api/health/now` every 5 s (CPU, load, memory, temperature, storage);
  services, guard and devices stay in netcore.

## Widgets

- **PC**: CPU, RAM, temperature (amber from 85 °C), GPU; a grid at 2×2, a row when wide. A tap on the
  name switches to the next PC (per widget), elsewhere opens Monitor on that PC. Numbers older than
  20 minutes show their age.
- **Updates**: all PCs' updates in all, each PC's count, "Arch news" when some wait.

Both read what the app kept (`snaps`, `waiting` in `system-app` preferences), refreshed while the app
runs and by `CheckWorker`.

## Phone and ecosystem

- Alarms reach the phone through the same alerts as the desktop notifications, pushed through the
  phone daemon and netcore like Work's waiting agents.
- Looks are shared with every PC through pcore; plugins and VPN are read on each PC itself.
- Tasks offers "Switch on" for the task manager plugin; Alarms for its alerts plugin.

## Differences from the mockup

- Access, Plugins, Tasks, Updates and Studio show PC chips when there is more than one PC (Access has
  none in the mockup); the VPN page follows the chosen PC.
- Updates show "repo"/"AUR" per package (the PC does not say which repository).
- Busy alarm's line says "3 min" (the daemon's real limit), heat "near the CPU's limit".
- Sounds: the mode segment has the PC's three main modes; the "automatic only" mode exists on the
  PC but has no segment. The number after "Single sounds" counts the ones switched on.
- Studio's palette row shows the palettes of the current wallpaper (one dot per palette and style);
  the looks row is the saved combinations.

## Open

- "Take" cannot bring over a wallpaper the other PC does not have; pictures of the day have the same
  path on every PC, so two different ones look the same to `take`.
- The phone's own look in `looks`.
