# System app – test list

Needs: the shell reloaded on both PCs, the phone daemon restarted, the new netcore APK, the System APK.

## Monitor
- [ ] cogi chosen: CPU and Memory tiles with graphs, temperature, GPU with its temperature, ↓/↑ rate, disks.
- [ ] iseeu off: "iseeu · Seen …"; Server chip: CPU, load, memory, temperature, storage, updates every 5 s.
- [ ] `stress -c 16` until the heat alert: the amber card on top with "Tasks"; a notification on the phone.
- [ ] Connections opens, Apps/Places switch, rates move.
- [ ] Puzzle button opens Plugins.

## Tasks
- [ ] Apps · n / All · n / Paused · n counts; CPU and RAM sort; search by name and by pid.
- [ ] Tap a task: sheet with pid, uptime, CPU, RAM, threads, command; Pause → it shows Paused, Resume.
- [ ] End and Kill close the sheet; the task is gone from the list.
- [ ] Show focuses its window on the PC; a task without one says "No window".
- [ ] Task manager plugin off on the PC: "Switch on" turns it on.
- [ ] Alarms: four switches follow the PC's task manager settings both ways; alerts plugin off → "Alerts on cogi" row.

## Updates
- [ ] Chips "cogi · n", "iseeu · n"; big count, repo/AUR, checked time; refresh checks.
- [ ] Arch news card, tap opens the link, Read marks them read.
- [ ] "+ n more" expands; a package → "Update …"; Update all shows progress.
- [ ] Terminal runs `yay -Syu` in the phone's terminal (phone-terminal on).
- [ ] Widget Updates: total, per PC, "Arch news".

## Access
- [ ] VPN card: "VPN connected" with the phone's address while WireGuard runs, "VPN off" without; the switch opens Android's VPN settings.
- [ ] "Devices n of m online" opens VPN: tunnel switch (down/up), server with ping, Connect on start, devices with handshake and traffic, problems.
- [ ] `phone-vpn` off on the PC: the card shows no devices, VPN says "Off on the PC".
- [ ] SSH: folder opens the host's files, upload a file from the phone; console opens `ssh user@host` here; row → "Open on cogi".
- [ ] Machines: start, show (Looking Glass), shut down / force off; a failed launch → Try again / Dismiss.
- [ ] Console button: a login shell; keys row, line field, resize on rotation; back ends the shell on the PC.

## Studio
- [ ] Current wallpaper with name and palette; tap → Wallpapers grid, apply one.
- [ ] Palette dots apply the wallpaper with that palette and style.
- [ ] Change the look on iseeu: "Look of iseeu" appears on cogi; Take applies it; a missing wallpaper is said.
- [ ] Combinations row applies one; Styles, Motion, Cursor, Icons lists apply and mark the current one.
- [ ] Picture button: pick a phone photo → it lands in the library and is applied.
- [ ] Picture of the day: six sources, refresh fetches, cogi / iseeu / Phone buttons; the phone's wallpaper changes.
- [ ] "Every day on cogi" survives a daemon restart and applies the next day; "Every day on the phone" sets it once per day.

## Studio › Sounds (Shell vorher neu geladen)
- [ ] Studio zeigt den Chip „Sounds“ (Plugin `sounds` am PC an)
- [ ] Off / Buttons / All schaltet den Modus am PC (Einstellungen › Sounds zeigt dasselbe)
- [ ] Lautstärke ziehen und loslassen → am PC gleiche Lautstärke; „Quiet during do not disturb“ schaltet
- [ ] Play bei einem Paket: am PC klingen Klick, Schalter, Benachrichtigung dieses Pakets, das aktive bleibt
- [ ] Tipp auf ein Paket → wird aktiv (Haken), PC spielt die Demo
- [ ] Single sounds: Anzahl stimmt; Play spielt den Ton am PC; Zeile darunter nennt das Paket (bei fehlender Datei das eigene der Shell)
- [ ] Schalter aus → Zeile blass, am PC aus; Reset oben erscheint und stellt alles zurück

## Plugins
- [ ] cogi's plugins by category, sub-rows (Task manager › alerts); differences "off on iseeu".
- [ ] Switching one changes it on the PC at once (the shell follows); one with requirements switches them on; "phone" off is refused.

## Widgets
- [ ] PC widget 2×2 and wide; tap on the name switches PC; tap opens Monitor on that PC; old numbers show their age.
