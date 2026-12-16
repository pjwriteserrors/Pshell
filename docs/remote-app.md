# Remote app (`mobile/apps/remote`)

The PC from the phone: stream it, steer it, play its media, run its commands,
arrange its monitors and present from it. Native Android app
`dev.pshell.remote` (Gradle module `:apps:remote`, label "Remote"), built after
the approved mockup `docs/mockups/remote-app.html` (8 screens). Plan:
`docs/mobile-apps.md` "### 1. Remote". Test list: `docs/testing/remote-app.md`.

Build: `cd mobile && timeout 900 ./build.sh :apps:remote:testDebugUnitTest :apps:remote:assembleDebug --max-workers=2`
→ `mobile/apps/remote/build/outputs/apk/debug/remote-debug.apk`.

## Foundation

No sign-in of its own: everything goes through the base app (`dev.pshell.core`,
`:lib:link` `CoreConnection`, docs/core.md › App). Missing base app → "Install
netcore", signed out → "Sign in with netcore". Signed with the same key as the
base app (debug key, like `:apps:nas`).

- PCs: `CoreConnection.pcs` (links) merged with pcore's `GET /api/power`
  (polled every 5 s while the app is in front), the picked one kept in the
  preferences (`pc`).
- Topics of the PC in front: `Remote.topic(name)` follows the picked PC
  (`media`, `sound`, `quick`, `recording`, `commands`, `windows`, `session`).
- Calls: `CoreConnection.call` for anything that answers; `Remote.fire` (ICore
  `send`, oneway) for keys, sliders, the laser and the media buttons. When
  `send` cannot deliver (`CoreConnection.delivery`: base app missing or older
  than version 2, or no link to that PC – the base app would drop a oneway call
  without a word), `fire` makes ordinary calls instead, **one after another**
  so keys keep their order, and a failure shows in the message line.
- Needs **ICore version 2** (base app from 2026-12-08): `send`, `sendBytes`
  (binary touchpad frames) and `blob` (album art, the stream preview). An older
  base app: calls work, the touchpad says "Update netcore to use the touchpad".
- Crashes: `CrashReports` (`mobile/lib/link`, in all feature apps) writes the
  trace to `crash.txt` and hands it at the next start through the base app to
  the preferred PC (`link crash {trace, version, app}`), which appends it to
  `~/.local/state/pshell/phone/crashes.log` (`· remote 1.0` in the header).

## Screens

1. **PC** – PC chips, the PC card (awake/asleep, locked, LAN/VPN, power sheet:
   Wake / Lock / Sleep / Restart / Shut down, restart and shutdown confirmed by
   a second button; through the link, else pcore's `/api/power/{id}/command`),
   "Stream screen", tiles (Touchpad, Keyboard, Media, Commands,
   Present), the mini player.
2. **Stream** (sheet) – see below.
3. **Touchpad & keyboard** – a large pad **without a scroll strip**, two
   buttons below (left, right), keys (Esc, Tab, Ctrl, Alt, Super, arrows;
   modifiers are held on the PC until the next key, as in the old app), Type
   (the phone keyboard, every change sent as it happens, see Keyboard below), Paste (the phone's
   clipboard typed on the PC), Launcher (topic `apps`: search, start). "Air
   mouse" chip (gyroscope) when the daemon reads relative frames.
4. **Media** – art (blob), title, seek, previous / play / next, mixer (system
   volume and every stream, topic `sound`), outputs as chips (`sound sink`),
   players when there are several (`media select`).
5. **Commands & windows** – tiles: Lock, Screenshot, Do not disturb, Record,
   Brightness (sheet: backlight and DDC monitors), Keep awake, Bluetooth,
   Sleep, then the member's own commands (topic `commands`; fields and confirm
   in a dialog, output shown). The pencil hides/shows tiles (kept on the phone).
   The mockup's "Night light" has no source in the shell: "Keep awake" takes its
   place. Windows (topic `windows`): tap focuses, ⇄ moves to a workspace, × closes.
6. **Present** – hold the pad: the shell's laser pointer turns on (session
   `laser {on}`) and the phone steers the pointer, tilted (gyroscope) or with
   the finger; release: off. ‹ / › and the phone's volume keys send Left/Right.
   Title and "Slide n / m" come from session `slides` while the PDF presents;
   the timer counts from opening (tap: from zero).
7. **Widgets** (Glance) – Media 4×2 (art, title, previous/play/next, volume
   opens the app), Commands 2×2 (four tiles, picked in `TilesSetup` when placed
   and from the widget's settings; Stream opens the stream sheet),
   PC 2×1 (wake when asleep, lock when awake). They draw `WidgetCache` (what the
   app saw last) and refresh after their own buttons.

## Touchpad

It behaves like a real laptop trackpad. **One finger** is read on the phone
(`input/Gestures.kt`, pure, JVM-tested): it moves, a tap is a left click,
tap-and-drag drags, the air mouse works. **From the second finger on** the
whole touch goes to the PC's virtual clickpad as raw contacts (`0x01`, one
slot per finger, `Pad.fingers`) until the last finger lifts, and libinput
reads it like a built-in touchpad: two-finger scrolling with kinetic
scrolling in the apps, pinch, two/three-finger tap = right/middle click (needs
`tap` in niri's `touchpad` section), and niri's three- and four-finger swipes
(workspaces, columns, overview). The phone sends no clicks or wheels of its
own then. A drag that holds the button stays on the phone even when a second
finger lands. (Removed 2026-12-14: Canvas, the Scenes widget.)

Without `rawMulti` (JVM tests only) the phone reads two fingers itself:

- slop 7 dp; a tap lasts at most 220 ms; three fingers tapped = middle click;
- a tap's click waits 170 ms: a finger down within that holds the left button
  for a drag (lifted without moving: a double click);
- two fingers: their middle scrolls (natural direction); the finger left when
  one lifts neither moves nor scrolls.

Transport: the daemon's binary frames on the link, through the base app's
oneway `sendBytes` (no reply, in order). Motion and scrolling of one display
frame go as **one** `0x04 dx dy wheel hwheel` frame (`input/Frames.kt`
`Batcher`, fractions carried over), buttons (`0x02`) at once after what was
gathered. Pointer: 2.2 counts per dp, libinput's mouse acceleration on top;
scroll: one notch (120) per 42 dp of finger travel, sent in high-resolution
units (`REL_WHEEL_HI_RES`) so it is smooth.

A daemon from before `0x04` answers `touchpad open` without `relative`: the app
then sends the raw fingers (`0x01`) as the old app did and libinput reads them;
no air mouse then (`Pad.modeFor`, JVM-tested; an answer without the pad's size
fails visibly). Present mode points with one raw finger then.

Nothing is dropped silently: frames that cannot reach the PC (see
`CoreConnection.delivery` above) put a short line on the pad ("cogi is not
connected", "Update netcore to use the touchpad"); while the PC is not linked
the pad waits and says so. The daemon keeps the touchpad per connection, so
after 15 s without a finger the next touch sends `touchpad open` again
(oneway): a link that came back or a restarted daemon then takes the frames.

## Keyboard

`input/Typing.kt` (pure, JVM-tested): the field's change is diffed against
what was sent – lost characters go as that many `BackSpace`s, new ones as
text – so autocorrect, a replaced selection or a changed composing word are
redone on the PC. The field starts with an invisible sentinel (U+200B): a
BackSpace on a field that looks empty deletes it, which becomes one BackSpace
on the PC, and the sentinel is put back. The field keeps the last 40
characters once a line passes 200. Return sends `Return` and starts afresh.

The daemon presses named keys (BackSpace, Return, arrows) on its uinput
keyboard but types text with `wtype`; both go through one lock in arrival
order, so a BackSpace no longer overtakes text still being typed (that lost
deletions when typing and deleting fast).

Air mouse: gyroscope (`SENSOR_DELAY_GAME`), the phone's top towards the screen:
turning (z) moves across, tilting (x) up and down; 1400 counts per radian, rates
under 0.03 rad/s ignored.

## Stream

`:lib:stream` (`mobile/lib/stream`: `Stream.kt`, `Moonlight.kt`, `Power.kt`, `Steps.kt`; shared with the
Games app, docs/games-app.md):

1. **Sunshine** – pcore's power look says `stream` (Sunshine's port answers):
   done. Asleep: `POST /api/power/{id}/wake {login: true, stream: true}` (the
   PC signs in and starts Sunshine itself, up to 4 min). Awake: `POST
   /api/power/{id}/command {action: sunshine}` (up to 90 s). Before it
   starts, `remote.py sunshine start` sets `output_name` in
   `~/.config/sunshine/sunshine.conf` to the middle monitor (niri, left to
   right) and `capture = wlr` unless a capture is set: portal capture shows a
   picker on the PC, and its restore token stops working (iseeu 2026-12-16).
2. **Paired** – Moonlight makes the PIN itself, so pairing happens in Moonlight:
   add/tap the PC there, type the 4-digit PIN it shows into the sheet → `POST
   /api/power/{id}/pair {pin, name}` (the shell hands it to Sunshine). Kept per
   PC on the phone; tapping "Paired" forgets it.
3. **Moonlight** – `GET http://<ip>:47989/serverinfo` (plain HTTP, answers
   without pairing) names the host (`hostname`, `uniqueid`), then
   `com.limelight/.ShortcutTrampoline` (exported, what Moonlight's own
   shortcuts use) with string extras `UUID` (only when it is a valid UUID),
   `Name`, `AppName` ("Desktop"; "Apps" leaves it out and Moonlight opens the
   host's list) and boolean `HDR`. Moonlight wakes a sleeping host itself.
   "Mute PC" mutes the PC's output first. Moonlight missing → "Install
   Moonlight" (store page).

Preview: a picture of the PC's main monitor every 5 s while the sheet is open
(`capture outputs` / `capture screen`, fetched with `blob`), "Preview · n s ago".
The JPEG stream of the old app (`/stream/screen`) is a separate WebSocket the
feature apps cannot open through the base app.

Touchpad preview: above the pad a 16:9 card (rounded 22 dp) with the latest
picture of one monitor, refreshed every ~1.8 s (never two requests at once)
while the screen is visible and the app in front; an age pill ("now" / "n s
ago") bottom right, a fullscreen button top right (dialog, turned to
landscape, tap turns it back, close button). Chips below the card ("DP-2
2160p", vertical pixels of the current mode) pick the monitor, a horizontal
swipe on the card moves to the next/previous one. Default is the middle
monitor by logical x (as `middle_output()` for Sunshine); the pick is kept per
PC (`preview-output-<pc>`). The eye button (`monitor_eye`) in the top bar
switches the preview off and on (`preview-on`); off, the pad takes the full
height. `capture outputs` also returns `x`, `y`, `pixels_width`,
`pixels_height`. Code: `ui/ScreenPreview.kt` (shared with the stream sheet).

Moonlight takes resolution and frame rate only from its own settings, so the
mockup's "1080p · 60" chip is not there.

## Server and shell pieces

- Phone daemon (`scripts/phone/pshell_phone/features/input.py`): binary frame
  `0x04` (relative motion, high-resolution wheels on the "pshell phone
  buttons" mouse), `touchpad open` answers `relative: true`; keys pressed on
  the uinput keyboard wait for `wtype` text before them (`features/input.py`);
  `link crash` logs the reporting app's name (`features/core.py`). Tests in
  `scripts/phone/test_daemon.py` (`Input`, `Pairing`). Needs a restart of the
  daemon on every PC.
- Shell (`core/phone/SessionTopic.qml`): action `laser {on}`, data `canLaser`,
  `laser`, `slides {title, page, pages}`. Needs a shell reload.
- pcore: nothing new (`/api/power` as it is).
- Base app (`mobile/core`, `mobile/lib/link`): ICore version 2.

## Files

`App.kt` (connection, palette, image cache), `MainActivity.kt` (widget
intents, volume keys), `data/` (`Models.kt` topic parsing, `Remote.kt` state and
calls, `Tiles.kt`), `input/` (`Gestures.kt`, `Frames.kt` with
`Batcher` and `AirMouse`, `Pad.kt`), `stream/`, `ui/` (one file per screen),
`widget/` (`Widgets.kt`, `WidgetCache.kt`, `TilesSetup.kt`). Tests:
`src/test/.../InputTest.kt` (gestures, batching, frames, air mouse),
`DataTest.kt` (Moonlight intent and serverinfo, topic parsing).
