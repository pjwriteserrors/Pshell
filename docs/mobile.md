# Mobile app

An Android app that shows and steers the shell: what KDE Connect does, plus
what the shell itself knows (timer, breaks, agents, system load, …).

```
mobile/
  app/             the Android app (Kotlin, Jetpack Compose)
  protocol/        protocol.json: every topic, its owner, the plugins it needs
  tools/           fakephone.py (a phone without Android), adb.sh
scripts/phone/     the daemon (pshell-phone), phonectl, ask, its tests
core/services/Phone.qml   the shell's end; core/phone/ holds one file per topic
```

## The three parts

```
 Android app  ══ TLS, one port ══  phone daemon  ── unix socket ──  shell (Phone.qml)
 foreground service                 pshell-phone.service              services, Plugins
```

- **Daemon** (`scripts/phone/pshell_phone`, asyncio, a systemd user unit).
  Owns what must outlive a shell reload or does not belong in QML: the
  listening port, pairing and certificates, mDNS, the uinput devices, files,
  the clipboard, commands. A style switch reloads the shell; the phone stays
  connected. Each module in `features/` registers its topics.
- **`Phone.qml`** talks to the daemon over
  `$XDG_RUNTIME_DIR/pshell/phone.sock`. The topics in `core/phone/` publish
  what the services know and run what the phone asks for; the services do not
  learn about the phone. `Phone` is also what the shell's phone views ask
  (control centre, `>phone`, bar).
- **App.** One foreground service holds the connection; screens subscribe to
  topics and send calls. The features fall into groups (`features/Feature.kt`):
  **Remote** (touchpad, keyboard, commands, terminal, windows, launcher,
  radial menu, screen), **Media** (player, sound, sounds, lyrics, what
  plays, continue), **Work** (messages, newsletters, timer, days, agents,
  todos, notes, calendar, shelves, downloads, reader, AI chat, translate,
  identities, converter, breaks, weather, asteroids, the useless fact),
  **PC** (unlock, system, screen time, connections, updates, quick settings,
  capture, Studio, lighting, displays, SSH, virtual machines, 3D printer, file manager,
  PC files, RPG, session) and **Phone & PC** (notifications, clipboard,
  files, calls, find, and the Amazfit watch over
  its own Bluetooth link – `docs/amazfit.md`). Each group is a tab of the bar: it opens on
  the group's first feature, the rest sit in a row of chips at the top. The
  home screen is a control centre (what is going on, what is changed most)
  followed by every group under its own heading; a search field at the top
  finds a feature by name, group or a keyword in German or English, a
  command of the grid by its label, and answers a conversion like `5 kg in
  lb` on the spot.

## Security

Nobody talks to the PC without having been paired at the PC.

- Both ends hold a self-signed certificate; the phone's key is made inside
  the Android Keystore and cannot be read out. Pairing exchanges the
  fingerprints. Afterwards the phone refuses every server certificate but the
  pinned one, and the daemon's TLS context accepts no client certificate but
  the paired ones; every request also checks `devices.json`, so a removed
  phone is out at once.
- **Pairing** needs the PC: control centre → phone → *Pair a phone* (or
  `>phone`, or `scripts/phone/phonectl pair`) shows a QR code with the PC's
  addresses, its fingerprint and a secret. The secret works once, for two
  minutes, and dies after five wrong guesses. The phone checks the
  fingerprint during the TLS handshake, before it sends the secret.
- A pairing code that arrives as a link (`pshell://pair?…`) is never used
  without asking: the app shows which PC it names first.
- Topics marked `local` (pairing, the list of phones) never leave the PC; a
  phone cannot start a pairing or remove a device.
- Every topic names the plugins it needs. The daemon and `Phone.qml` both
  refuse a subscription or a call for a plugin that is off; the app hiding
  the button is not the protection.
- Unpaired: `phonectl remove <id>` or *Remove* in the control centre.
- The port (47700) listens on every interface unless the host profile says
  otherwise (`"phone": { "bind": ["192.168.178.20"] }`).

What a paired phone may do is a lot, by design: run the commands of
`commands.json` and edit them (`"phone": { "editCommands": false }` in the
host profile stops the editing), type, read the clipboard. Pair only your own
phone.

## Away from home

The phone reaches the PCs from anywhere through the WireGuard VPN of the
home server (wg-easy on `netcore`, 192.168.178.22; the net 10.8.0.0/24:
server .1, phone .2, PC `iseeu` .3, laptop `cogi` .4). Everything still goes
over the paired TLS link; the VPN only carries it.

```
 phone 10.8.0.2 ══ WireGuard ══ server 10.8.0.1 ══ WireGuard ══ PC 10.8.0.3 / laptop 10.8.0.4
```

- **The server** hands every client `AllowedIPs = 192.168.178.0/24,
  10.8.0.0/24` (`WG_ALLOWED_IPS` in `~/wireguard/docker-compose.yml`) and
  forwards wg0 to wg0, so the clients reach each other. A client is made in
  its web page (http://192.168.178.22:51821, home LAN only).
- **A PC or laptop** joins with `scripts/phone/vpn-join <client.conf>`: a
  NetworkManager connection `pshell-vpn` that comes up by itself and routes
  only 10.8.0.0/24 – no DNS, no home LAN, no internet – so a laptop keeps
  the network it is in. `vpn-join --remove` takes it out. At home the
  Pi-hole answers the server's name with its LAN address and WireGuard keeps
  the address it resolved, so the daemon (`features/vpn.py`, `keep`) brings
  `pshell-vpn` up again when the default route changes, when the tunnel is
  down, and when the server (10.8.0.1) misses two pings in a row (checked
  every 30 s) – a foreign network with the home net's addresses looks like
  no change at all. A try that does not get through (right after login or
  wake DNS is often not there yet) is repeated after 15 s, doubling up to
  5 min. `connection.autoconnect no` leaves the tunnel down; NetworkManager
  itself retries without end (`autoconnect-retries 0`, set by `vpn-join`).
  `scripts/phone/test_vpn.py` plays these cases through.
- **The phone** needs the WireGuard app with a config that has 10.8.0.0/24
  in `AllowedIPs` (the server hands it out since 2026-11-15; an older one is
  edited by hand).
- **Addresses.** `pairing.addresses()` includes the VPN's, so a new pairing
  carries it. The daemon's `hello` sends them too, and the app (1.6) and
  other PCs add them to what they know: a phone paired at home learns the
  VPN address on its next connection there, without pairing again. The app
  knocks on all addresses at once; the first that opens wins. Wake on LAN
  does not cross the VPN.
- **The overview**: `>vpn` in the launcher, control centre → phone → *VPN*, or `qs ipc call vpn
  toggle`. A map – the server in the middle, its clients around it, green
  while one is in the VPN and answers, amber while it is in but silent,
  dashed while out, a dot running along the lines that carry a Pshell link –
  then what is wrong with what to do (copyable), the Pshell links and the
  way each takes (VPN, VPN into the home LAN, LAN), and the server's clients
  with endpoint, last handshake and traffic. It asks `vpn status`
  (`features/vpn.py`, also `phonectl call vpn status`) every four seconds
  while open; the server's client list comes over SSH
  (`"phone": { "vpn": { "server": "lu@192.168.178.22" } }` in the host
  profile), so away from home the map shows this machine and its links only.

## Protocol

JSON text frames on one WebSocket (`/link`); binary frames for touch.

```
hello     both ways    version, device name
sub/unsub              { topics }           what somebody looks at right now
state     owner →      { topic, data }      a full snapshot
call      → owner      { id, topic, action, args, timeout }
result    owner →      { id, ok, data | error: { code, message } }
event     either way    { topic, name, data }   one-off: a notification, a file
cancel    → owner      { id }               whoever called is gone
```

A topic has one owner (`daemon`, `shell` or `phone`), which publishes its
state and answers its calls. Snapshots, not diffs, and only for subscribed
topics: `Phone.qml` tells each topic whether anybody looks (`wanted`), and a
topic computes nothing otherwise. A file in a snapshot is `{"$blob": path}`
in QML; the daemon turns it into a URL the phone fetches (`/blob/<token>`).
A file sent to the phone (`files send` → `phone.files receive`) carries the PC in its URL
(`https://<first 16 of the PC's fingerprint>.pc.pshell/blob/<token>`): a phone linked to several
PCs fetches it from this one, not from the PC in front. With two apps of one phone on the link,
a call without a device goes to the first that knows the action.

Other paths on the port: `PUT /upload/<name>` (a file for the downloads
folder), `PUT /wallpaper/<name>`, `GET /stream/screen` (JPEG frames),
`GET /stream/printer` (the printer's camera, passed through from the LAN). A feature app
gets the camera through the base app: `ICore.blob` also takes the path `/stream/printer` and
pipes the stream as it comes (the Smart Home app, docs/smarthome-app.md, plays it).

## Plugins decide what the app offers

The app gets the switches of `core/plugins.json` as the PC resolved them
(topic `plugins`) and offers a feature only while all its plugins are on
(Lighting: either of its two); switching one in `>plugins` changes the phone within a second. Features of
the phone alone have plugins of their own in the tab **Phone**, all requiring
`phone`.

| App | Plugins | Shows | Does |
| --- | --- | --- | --- |
| Home | `phone` | a control centre: player and volume, timer, agents, unread mail, downloads, the quick settings, brightness, the first commands, system load; below it every group with its features as icons | search; wake on LAN while unreachable |
| Media | `media`, `sound` | player, cover, position, players | play, seek, volume; the phone's media controls and volume keys |
| Touchpad | `phone-touchpad` | | a multitouch touchpad, three buttons |
| Keyboard | `phone-keyboard` | | typing, special keys, sticky modifiers |
| Commands | `phone-commands` | a grid of tiles with state | run, with a form or output, or in the terminal; edit the grid |
| Terminal | `phone-terminal` | your login shell on the PC, with what it loads (xterm.js, kitty's colours and font) | type, a line at a time or straight in; the update, to enter the password |
| Timer | `qtrack` | running timer, today; `guess`: what the untracked work looks like (TimerGuard, for the Work app's "Looks like") | pause, resume, switch, start |
| Days | `qtrack` | the day board: every tracked day, its entries by project, what is queued for and sent to Teamwork | check an entry for Teamwork, change its description, billable, shift start or end, pick a ticket, delete, send the day |
| Messages | `messages`, `mail` | mail as chats: who, subject, preview, unread; a chat's mails as bubbles with attachments; the outbox | open (marks it read on the PC too), reply to all or write a new mail (plain text, sent after the PC's grace period, with undo), snippets, flag, mark unread, snooze, archive, delete, search, older mails; an attachment opens on the PC or comes to the phone; the mail assistant (`mail-ai`) drafts and summarises |
| Newsletters | `messages`, `mail`, `mail-unsubscribe` | who sends newsletters to the private mailboxes, how many and when last; who was left | scan the mailboxes, unsubscribe from the senders that are ticked, take one back |
| Downloads | `downloads` | what the browser on the PC downloads, with progress and speed; `source` of each (the browser's, `torrent`, `boost`) | pause, resume, cancel; a finished file opens on the PC, shows in its folder, or comes to the phone |
| Torrents | `torrents` (topic `torrents`) | the PC's torrents for the Files app (docs/files-app.md): phase, progress, rates, seeds, ratio, sequential | pause, resume, remove (with the files or not), sequential, show in the folder; `add {uri, destination?}`: a magnet or a .torrent link goes straight in, without the sheet on the PC |
| Streams | `streams` | what could go on and who is live | tap plays on the PC, the phone icon opens it here at the place it was left |
| Streams app | `streams` (topic `streams-pc`) | what the Streams app (docs/streams-app.md) needs of the PC: addresses its player plays, the recap file, who was named, an answer, highlights, a clip, playing on the PC, the story, the sheets, what was said | forwarded to the streams daemon's socket |
| Games app | `games` (topic `games`) | what the Games app (docs/games-app.md) needs of the PC: what runs, the party that runs, the phone's party lobby (controllers live, players, layout) | the export (`library`), the PC's own covers (`art`), start a game (`launch`, `stream` for its session), end it (`stop`), Sunshine on/off (`sunshine`), the lobby (`party`, `party-join`/`leave`/`layout`/`rumble`/`start`/`close`, `party-stop`) |
| Lyrics | `lyrics`, `media` | the words of the song that plays, the sung line following the player | tap a line to seek there |
| Reader | `fast-reader` | a text one word at a time, on the phone (pasted, or marked in another app → *Read fast*) | speed; the same text on the PC's reader, with play, pause and steps while it runs |
| Converter | `converter` | | `5 kg in lb`, `72 f c`, `100 usd eur`, `0xff`: the launcher's converter, also from the home screen's search; `rates`: the table of rates itself (`{date, rates}`) for the Words app |
| Agents | `agents` | agents working or waiting, with the waiting one's last question (`question`, `waitingSince`, `host`; the hook `scripts/agent_hook.py waiting`) | answer, focus the window |
| Breaks | `breaks` (+ `eye-rest`, `stretch`, `water`, `headache-log`) | next breaks, water, the week | log water, a headache, a break |
| System | `system-monitor` | CPU, memory, disks, graphs | |
| Screen time | `screentime` | a day's time at the screen against the one before, its week, its top apps, windows, workspaces and pages | step to earlier days |
| Connections | `connections` | where the PC's connections go, by app and by place, with what moves; sampled only while the screen is open | |
| Sound | `sound` | outputs, a volume per app | volume, mute, switch output |
| Sounds | `sounds` | the shell's own sounds: the pack, which kind plays, how loud, every sound on its own | pick a pack, all / buttons / automatic / off, volume, quiet during do not disturb, single sounds on or off; play one on the PC, play a pack without choosing it (`previewPack`); each sound says which pack it comes from (`pack`) |
| Updates | `updates` | packages, progress, news | check, update |
| Todos | `todos` | the groups of Tasks.md, each task's state, priority, category, description and linked notes | tick, set state or priority, edit, move to another group or category, delete, add (`!`–`!!!` priority, `#group`), a new group; read a linked note; show the task on the PC |
| Notes | `notes` | notes | add, edit |
| Windows | `overview` | the monitors where they stand, their workspaces, the windows where they sit | tap to focus, hold and drag to another workspace or monitor, close |
| Launcher, Radial menu | `apps`, `radial-menu`, `web-search` | programs, the menu's entries | start, run, search the web on the PC |
| Quick settings | `quick-settings` (+ `dnd`, `keep-awake`, `power-profiles`, `ddc`, `backlight`, `bluetooth`, `network`, `autocorrect`) | each tile | toggle, brightness, monitor input, Bluetooth devices, autocorrect on or off |
| Capture | `screenshot`, `recording`, `screenshot-history` | a screenshot on the phone; the PC's recent shots | shoot, start the PC's capture modes (region, window, OCR, QR, pin, …), fetch or copy a shot, record an output |
| Screen | `phone-screen` | an output, a few pictures a second | pinch to zoom |
| Studio | `studio-wallpaper`, `studio-styles`, `studio-motion`, `studio-dress`, `studio-combinations` | the wallpaper library; the shell in miniature in each palette wallust makes of a wallpaper; animations, icon and cursor themes, saved combinations | apply a wallpaper with a palette; fetch the wallpaper of the day; a phone photo becomes the wallpaper; switch style, animation, icons, pointer, or a whole combination |
| Lighting | `hook-openrgb` or `hook-openrgb-leds` | the OpenRGB devices and what each shows (also used by the Smart Home app) | wallpaper, live or off per device; the mirrored monitor, frames per second and smoothing of live; look for devices again |
| What plays? | `song-detection`, `media` | the song the PC heard, cover and links | listen |
| Weather | `weather` | the Today panel's weather, hours and week | |
| Asteroids | `asteroids` | the asteroids that pass the earth this week: when, how close, how big, and when one stands in the sky | |
| Useless fact | `useless-fact` | the fact of the day | ask for a new one, open its source |
| Calendar | `calendar`, `microsoft-calendar` | the next two weeks of the Microsoft 365 calendar | sign in with the device code, join a meeting here or on the PC |
| Shelves | `shelves` | the stashes on the desktop and what lies on them | a thing to the phone, files from the phone onto a shelf, the PC's clipboard onto one, close, reopen |
| Translate | `translate` | | the PC's translator, for a text of the phone |
| Identities | `identities` | the made-up people to sign up with: every field of one, what its mailbox and number received, the code a message is about | copy a field or a code, read a mail and open its links, a new identity, save with a title, remove, a new mailbox or number for one that is gone |
| Displays | `niri-settings` | the desk setups | switch |
| Agents | `agents` | agents working or waiting; the last answer from the transcript; the waiting one's question | answer, focus the window, read or copy the last answer; the recent turns (`transcript` `turns`: you, tool steps, answers; at most 40) |
| AI chat | `chat` | the PC's Ollama models (size, loaded, sees images, thinks, last used), disk space, Claude Code and Codex where installed, installs running | chat with a model on the PC (Ollama, Claude Code, Codex – the CLIs without tools), with pictures and text files; edit, ask again, thinking, short answers, stop; install a model (progress), remove one (docs/chat-app.md) |
| SSH | `ssh` | saved hosts; a host's folders, listed by the PC over SSH | open a session on the PC; files of the phone go to a folder of the host (up to the PC, then scp) |
| 3D printer | `printer` | what prints: progress, layer, time left, the layer on the nozzle from above, nozzle and bed; the jobs from the slicer's inbox with the ACE slot of each filament; the ACE's spools, humidity and drying; statistics and the last prints; the camera | pause, resume, stop, speed, light; print a job (slots, levelling and calibration), forget one; dry with a preset or stop |
| Virtual machines | `vm-launcher` | the machines of libvirt, running or off; a launch's three steps, and why one failed | start, shut down, force off, try again; Looking Glass on the PC for a machine that runs |
| File manager | `filemanager`, `phone-files` | the file manager's home: the places (home, Downloads, Documents, Pictures), favourites, recently opened files, tags, collections; the PC's folders, the files of a tag or a collection; each entry's tags and collections | walk through folders, search by name below one; a file comes to the phone, opens on the PC or shows in its folder there; favourite folders, tags and collections on and off, new tags and collections; `thumb` (a thumbnail as a blob), `read` (the file as a blob), `info` (width, height, duration), `rename`, `upload` (a ticket for `PUT /upload/<name>?ticket=` into a folder) – the Files app (docs/files-app.md) |
| RPG | `rpg` | level and XP | |
| Notifications | `phone-notifications`, `phone-mirror` | | phone → PC with actions and replies; PC → phone; questions both ways |
| Clipboard | `phone-clipboard` (+ `clipboard`) | the PC's clipboard and history | sync, send, copy an entry |
| Files | `phone-files` | transfers | send, receive, "Share → Send to PC" |
| PC files | `phone-fs` (off) | folders below the shared one | fetch, upload, new folder |
| Continue | `phone-handoff` | what plays on the PC | open it on the phone at its position; links both ways |
| Calls | `phone-telephony` | | pause media during a call, show the caller, silence |
| Find | `phone-find` (+ `find-mouse`) | | ring the phone; make the PC speak up; light up where the PC's pointer is |
| Unlock | `phone-unlock` (off), `lock-screen` | | a fingerprint lifts the lock screen |
| Presence | `phone-presence` (off) | | lock, pause when the phone leaves; the lock as `phone-presence-lock` of its own |
| Session | | locked or not | lock, suspend, log out, restart, shut down |

`scripts/dev/plugin.py check` fails when a topic names a plugin that is not
registered.

The app's colours are the shell's: the topic `theme` carries the wallust
palette and the app derives the roles like `style/theme/Theme.qml` does
(Settings → *Wallpaper colours* or *Default*). Icons are the shell's names;
the build copies `style/theme/Icons.qml` over the font's full set.

Outside the app: the PC's player in the notification shade, three quick
settings tiles (clipboard to PC, lock, play/pause), three home screen
widgets (commands as buttons, the player, a status line with timer and
lock; each is told which PC it shows when it is placed) and three entries in
the menu over marked text: *Send to PC* (a link opens there, text lands in
its clipboard), *Ask AI* (explain, summarise, translate, improve, or a
question of your own), *Translate (AI)* and *Read fast* (the marked text,
one word at a time, in the app).
The Words app (`docs/words-app.md`) adds *Look up* and *Translate*, which
need no PC.

Several PCs can be paired; the app keeps a connection to each. What it
shows is the PC in front: the preferred one while it is connected, otherwise
any that is (tap the name on the home screen to choose). Notifications and
calls of the phone reach every connected PC.

## How things work

**Touchpad.** The daemon creates a uinput device that looks like a laptop
clickpad (`INPUT_PROP_BUTTONPAD`, multitouch slots, a size in millimetres)
for as long as the touchpad screen is open. The phone sends raw contacts and
interprets nothing: libinput makes pointer motion, taps, two-finger scrolling
and niri's three- and four-finger swipes out of them, with the `touchpad`
settings of the niri config. That section must not say `off`, and `tap`
should be on. `/dev/uinput` must be writable for the user.
The Remote app (docs/remote-app.md) reads the gestures itself instead: when
`touchpad open` answers `relative: true` it sends binary frames `0x04 dx:i16
dy:i16 wheel:i16 hwheel:i16` (big-endian) to the mouse below the pad – pointer
motion with libinput's mouse acceleration, high-resolution wheels (120 a
notch, the classic notches follow) – and clicks with `0x02`.

**Keyboard.** Text goes through `wtype`, which types any character. Keys
and modifiers go through a uinput keyboard: a modifier stays down for as long
as the phone says (binary frame `0x03`), so Super held on the touchpad
screen moves a window with a finger on the pad, and a modifier tapped in the
keyboard bar holds until the next key. Letters pressed with a modifier follow
the first xkb layout of the niri config.

**Media controls and volume keys.** The PC's player is a media session of
the phone with a remote volume: it sits in the notification shade and on the
lock screen, and the volume keys set the PC's volume while the PC plays.
While the app is open the keys are always the PC's. The track's position is
sent as an anchor, not every second.

**Notifications.** Phone → PC: a notification listener sends each one with
its actions; the shell shows them like any other (a `LocalNotification`
stands in for a D-Bus one), and a click, a reply or a dismissal goes back. A
code in a message gets a *Copy* button. Which apps sent something is kept
(`PhoneApps.qml`, phone-apps.json: the app, how many, when – not what was
said); the Pshell settings list them under *Notifications*, each
with a switch, and an app switched off there shows nothing on the PC (with
netcore the list is the phone's, topic `phone.apps`: the phone drops those
apps before sending and keeps them off the watch, docs/core.md › Muted apps);
the same page lists the programs of the PC that sent something to the
phone, and one switched off there stays on the PC. Messengers keep one notification per
chat and re-post it: the PC toasts it when its text changed (a new message),
silently refreshes it otherwise, and asks the phone for everything it has
(`phone.notifications sync`) whenever the shell or the link starts. PC → phone: every notification and
every toast of the shell, by default only while the PC is locked or idle for
a minute (the app's Notifications screen: when away, always, never). The
same notification again within a minute is not sent twice, and on the phone
one of the same program and title replaces its predecessor.

**Questions.** `scripts/phone/ask "Deploy?" --action yes:Deploy --field
TAG:Tag` shows a notification on the phone and prints the answer as JSON;
buttons or one text field are answered in the notification, a larger form in
the app. The other way, the app can ask the PC (`notifications.ask`).

**Terminal.** `/stream/terminal` opens the login shell on a pseudo terminal
and bridges it over a WebSocket; the page is xterm.js, the connection the
app's. `?run=<tile>` types a command of the grid first (`"terminal": true`
on a tile opens it that way), `?cmd=` any command where the phone may edit
commands.

**Commands.** `~/.config/pshell/commands.json`, see
`scripts/phone/pshell_phone/features/commands.py` for the keys. A field's
answer is in `$PSHELL_<ID>`; a `state` command lights the tile.

**Continue.** PC → phone: the player's `xesam:url` and position; Bluetooth
headphones connected to the PC are let go and the phone asks them to come
over (Android's call for that is hidden; where it is refused, the headphones
reconnect by themselves or by hand). A YouTube
link opens as `https://youtu.be/<id>?t=<s>` in the app chosen on the phone
(a patched one, say). Android lets an app in the background open something
only with "display over other apps"; without it the link waits in a
notification. Phone → PC: share to *Send to PC*; share to *Continue on PC*
and the link does not open but waits as the phone's page (`phone.handoff`
state `{ page: { url, title, at } }`, kept while the app runs) on the
browser's new tab page and first in `>tab` (docs/browser.md).

**Clipboard.** PC → phone at once (`wl-paste --watch`; entries a password
manager marks as secret are skipped). Android lets only the app in front read
the clipboard, so phone → PC happens when the app comes to the front, by the
quick settings tile, or by sharing text.

**Unlock.** A second key on the phone that signs only right after a
fingerprint; enrolling it is confirmed on the PC. The daemon checks a signed
challenge and tells the shell to lift the lock. Local network only; the
keyring stays locked. While a PC is locked the phone shows a notification:
a tap opens the fingerprint prompt and nothing else; the quick settings tile
and the status widget's button do the same.

**sudo by fingerprint.** `sudo system/install-phone-sudo.sh` puts
`scripts/phone/pam_phone` into `/etc/pam.d/sudo` as a `sufficient` module
before the password. It asks the daemon (`unlock.pam`), which asks every
enrolled, connected phone on the LAN (`phone.unlock.prove`): the phone shows
the request over whatever is on its screen, a finger signs the challenge,
the daemon checks it and sudo goes on. At the same time the terminal asks
for the password (checked with `unix_chkpwd`): whichever comes first counts,
and the request vanishes from the phone. A wrong password, no phone or no
answer within 45 s, and pam_unix asks for the password as before.
`--remove` takes it out.

**Messages.** The topic `messages` publishes what `Mail.qml` holds: the
chats (200 newest), the open chat with its mails as plain text and their
attachments, the outbox, snippets. The open chat is the shell's
(`Mail.openId`): opening one on the phone marks it read and shows the same
chat in the Messages panel when that is open. A reply or new mail from the
phone is plain text, turned into the same draft the panel posts, and waits
the same eight seconds in the outbox (undo, send now). An attachment asked
for comes as a file (`Mail.attachmentPath` → `fileReady`). Incoming mails
reach the phone as the shell's notifications do (mirroring).

**Messages app.** The Messages app (`dev.pshell.messages`,
docs/messages-app.md) reads the same topic through the base app, with what
was added for it: each mailbox's addresses and notify level, each chat's
folders, importance, customer and snooze time, the archived chats; calls
`assist`/`summarize` (the mail assistant writes for the phone and answers
with the text and the model), `attachmentFile` (an attachment as a
`/blob/…`), `send` with `from` (an alias). Snooze, drafts, notify levels and
customers go through pcore's sync (`mail`, `customers`), identities come
from the vault; the topics `identities` and `newsletters` are used as they
are.

**Days.** `tracking` is the day board of `Tracking.qml`; the day it shows is
the shell's too. Entries are addressed by project and description, as
`qtrack-local` does.

**Music app.** The Music app (`dev.pshell.music`, docs/music-app.md) reads
the `media` topic of every linked PC for its mini player and steers it with
the same actions. A song of the shell's own player that lies below the NAS
mount carries its NAS path (`nas`); `handoff` then answers `{ nas, position,
queue, index }` (NAS paths) and pauses, and `playNas { path, start, list,
paused }` plays a NAS song through the mount at that second with the phone's
queue around it (the plugin `music` on, the NAS mounted).

**Lyrics.** Looking from the phone counts as looking (`Lyrics.remote`), so
the words are fetched although the media panel is closed. The phone works
out the sung line from the media topic's position; nothing is sent per line.

**Presence.** `"phone": { "presence": { "after": 120, "leave": ["lock",
"pause", "timer"], "arrive": [] } }` in the host profile.

Every feature exists whether or not its plugin is on at the PC: a plugin
that is off hides the feature in the app and makes the PC refuse its calls,
nothing more. Not in the app, on purpose: the calculator (the phone has
one), the OSD, the bar, the clipboard hints and the drop commands (they live
on the PC's pointer), the lock screen's fingerprint, the mouse haptics,
WhatsApp (the phone has its own), the multicursor, the bottom corners and
the Pshell settings window.

**Identities.** Looking from the phone counts as looking
(`Identities.remote`), for the identity that is open there: its mailbox and
number are read every few seconds although the surface on the PC is closed,
and that surface stays as it is. A mail's whole text is asked for when it is
opened.

**Shelves** are the shell's: `~/.local/state/pshell/shelf.json` holds every
open and recently closed shelf with its place and its things, so they are
back after a reboot. A file shelved from `/tmp` or the runtime dir is copied
into `~/.local/state/pshell/shelf/` first (`shelf.py keep`), since the
original would be gone by then. A YouTube link on a shelf gets the video's
thumbnail and title (`shelf.py linkpreview`, the picture lands in the same
folder) and shows it as its preview, on the desktop and in the app.

## System app: the PC's side

What the System app (`mobile/apps/`, plan in docs/mobile-apps.md) calls on
each PC. Every answer is JSON; errors as `{code, message}`.

- **Task manager** (topic `system`, owner shell, `SystemTopic.qml`; plugin
  `task-manager` and its daemon connected, else `plugin-off`).
  `tasks {view: apps|all|paused, sort: cpu|mem, limit=200}` →
  `{counts: {apps, all, paused}, items: [{key, name, kind, icon, cpu, mem,
  threads, count, paused, window}]}` (`cpu` in cores: 1.0 is one core full,
  `mem` bytes; `all` is per process, key `p:<pid>`, kernel threads left out;
  `paused`: groups whose processes are all stopped, and stopped processes of
  groups that are not). `task {key}` → `{key, name, kind, icon, pid,
  threads, uptime (s), cpu, mem, count, paused, windows: [ids], command}`,
  error `gone`. `show {key}` focuses its first window (`no-window`).
  `alarms {kind: heat|memory|leak|busy|oom, on}` → the new `alarms`.
  `end`/`kill`/`pause`/`resume {key}` as before. The snapshot's `tasks`
  carries `alarms {plugin, heat, memory, leak, busy, oom}`, `alerts` (the
  last 10, newest first: `{id, kind, key, name, text, detail, at}`), `net
  {down, up}` (bytes/s, virtual interfaces left out), `gpuTemp`, `uptime`;
  each new alert is also the event `system` `alert` with the same object,
  which the phone daemon keeps and passes on to the phones itself
  (features/alarms.py: by the notification mode, plus `pc`).
  The daemon ops behind them: `list`, `task` (scripts/taskmgr, level light
  is enough; tests in scripts/tests/test_taskmgr.py).
- **VPN** (topic `vpn`, daemon): `status`, `up`, `down`, `autoconnect {on}`;
  the three switches answer with the fresh status, `not-configured` without
  `pshell-vpn`. The topic needs no plugin (the shell's VPN panel uses it); a
  phone needs `phone-vpn`.
- **Plugins** (topic `plugins`, daemon; not for other PCs): `list` →
  `{host, categories, plugins: [{id, name, category, icon, group?, requires,
  wanted, on, missing, switched}]}` in registry order; `set {id, on}` writes
  `plugins.json` like the settings do (switching on also switches on what it
  requires) and answers with the new list; a phone cannot switch `phone`
  off (`not-here`).
- **Looks** (topic `studio`): `look` → `scripts/look.py current` + `preview`
  (blob); `take {look}` wears another PC's look (sync collection `looks`)
  as far as its parts are here → `{applied, missing}` (parts: combination,
  wallpaper, palette, motion, icons, cursor, branch; `busy` while a theme is
  applied); `dailies {fetch}` → `{providers: [{provider, name, title,
  detail, credit, date, kind, preview, picture, current}], auto}`;
  `dailyAuto {provider}` ("" is off; `~/.local/state/pshell/daily-auto.json`)
  puts that source's picture on once a day; `adopt {path}` moves a picture
  the phone sent with `PUT /upload/<name>` (downloads folder only, else
  `bad-path`) into the wallpaper library and applies it → `{path}`. Tests:
  `scripts/phone/test_studio.py`.

## Other PCs

The daemon also pairs with other PCs that run Pshell (a laptop, say), for
what the app does between phone and PC: files and folders, links, text.
Plugins `pc-link` (on) and `pc-fs` ("Files for other PCs", off); both need
`phone`, so the daemon runs on both PCs.

- **Pairing.** On the laptop: control centre → phone → *Pair a phone or
  PC*; under the QR code stands the same secret, typeable: `ABCDE-FGHJK`. On
  the PC: *Pair with another PC* lists the PCs with Pshell it sees on the LAN
  (mDNS, `_pshell._tcp`; phones do not announce themselves) – pick one, or
  give an address – and takes the code. `phonectl pair-pc <code> [address]`
  does the same; a `pshell://pair?…` link pins the fingerprint as well.
- The PC learns the laptop's certificate only in the handshake, so it never
  sends the code: it sends `HMAC(code, "pshell-pc|" + laptop + "|" + pc)`
  over both fingerprints, and the laptop answers with
  `HMAC(code, "pshell-pc-back|" + pc + "|" + laptop)` and its certificate. A
  machine in between holds other certificates, so neither proof it could pass
  on fits, and the code (≈49 bits, two minutes, five tries) cannot be guessed
  in time. While pairing the PC shows no certificate of its own: the laptop's
  TLS refuses every unknown one. Both PCs keep the other in `devices.json`
  (`kind: "pc"`, with its addresses and port); removing it on one side
  removes it on the other too when they are linked.
- **Links.** Each daemon keeps a link to the other one as a client, like a
  phone (`/link`, the certificate pinned as the only trusted one), so both
  can send whatever the network allows. Where to look: what mDNS says now,
  the address it last connected from, then what it said at pairing; again
  every 10 s while unlinked, at once when it shows up.
- **What a PC may ask** is little: it is a peer of kind `pc`, which reaches
  only the topics marked `"pc": true` (`link`, `plugins`, `pc`, `pcfs`) and
  of those only the daemon's actions that name it; no phone path
  (`/upload`, `/stream/*`, …), no shell topic, no event. `pc.begin` /
  `PUT /pc/put/<ticket>?path=` / `pc.end` put files into the downloads
  folder – a folder as a new folder there, `Photos (1)` if `Photos` is taken
  – or, with `pc-fs` on, into a folder below the shared one (`phone.files`
  of the host profile, the home by default); `pc.open` opens a link,
  `pc.copy` sets the clipboard. `pcfs` lists, makes folders, and walks
  folders for `pcs.fetch`, which pulls the files as blobs.
- **The shell.** `Pcs.qml` (topic `pcs`: this PC's `name`, paired PCs,
  those nearby, what is on its way, four updates a second at most, and the
  last 20 finished transfers `recent` {transfer, id, name, direction,
  label, count, files, size, at, failed, stopped, folder?, paths?}, kept in
  the daemon's `pcs-recent.json`). Phones see the topic too (the Files app's
  Transfers) and may `send` and `cancel`; pairing, removing, text, listing
  and fetching stay with the PC. The control centre's phone
  page lists them with *Remove* and the clipboard; the file manager has them
  under *Other PCs* in the sidebar: a PC that shares its files is a place
  to walk through (`{ kind: "pc", id, path }`, open fetches into the cache,
  *Get to …*, F5 between the sides of a split, dragging out of it), and a
  drop on it sends there. *Send to* in the file manager, the shelves and the
  drop ring name every linked PC. `qs ipc call pcs sendFile <pc> <path>`,
  `sendText`, `sendClipboard`, `list`, `pair`.

```
phonectl pcs                    # paired ● linked ◐ only it reaches here ○ neither; nearby ones
phonectl pair-pc K7M2Q-XR9TB 192.168.178.32
phonectl send cogi ~/Photos/2026 notes.txt
phonectl text cogi https://example.org
```

## Devices known to pshell-core

Besides pairing by code, the daemon trusts the devices pshell-core lists for
its member (`features/peers.py`, docs/core.md "Peers"): every minute,
while the NAS is set up (its token is the PC's core token), it tells core its
certificate, port and addresses and pairs what core lists – a phone, or with
`pc-link` a PC or laptop as kind `pc` – as `"via": "core"` in devices.json,
after checking each certificate has the fingerprint it claims. A device
removed in the portal is unpaired here at the next round and its connections
close; devices paired by code are left alone. `phonectl call peers sync` runs
a round now. The base app (`mobile/core`, docs/core.md "App") is the app's side:
its certificate to core, the PCs from core, a link to each.

## Mouse across PCs

One mouse and keyboard for two paired PCs, without a receiver on the other
one (plugin `pc-mouse`, needs `pc-link`; `scripts/phone/pshell_phone/features/kvm.py`,
`core/services/Kvm.qml`).

- **Edges.** Control centre → phone → *Mouse across PCs* shows the screens
  as they stand; clicking an edge steps through the paired PCs (and none).
  The shell lays a strip one pixel wide on each edge whose PC is linked
  (`KvmEdge.qml`, layer *top*: above windows, below fullscreen ones, so a
  game is never left by accident; the pixel is the strip's, a click there
  does nothing; a faint line marks it, a glow lights up while the pointer
  pushes on it). It only says that the pointer is on it and where along it.
- **Pushing over.** While the pointer is on a strip the daemon reads the
  mice and touchpads (evdev, not grabbed) and counts outward motion: three
  frames or more, *Hold* long (400 ms by default), no pause over 250 ms,
  any inward motion starts over. Not while a mouse button or a key is down
  (it would stick here). Then `kvm-link.enter` there with what each device
  is, `EVIOCGRAB` here, and every frame over the link as a binary frame
  (`0x10 device { type code value }…`). Key repeats stay here; the other
  side repeats by itself.
- **Over there** each device gets a clone (uinput, the same capabilities;
  kept while the link lasts), so its libinput treats them as its own: its
  acceleration, scrolling, touchpad gestures. The mouse daemon's remapped
  buttons (`Pshell mouse buttons/keys`) go along; what it does itself (niri
  actions, haptics) stays here. The pointer starts at that PC's own edge
  for this one, else at the side facing it on the outermost output, at the
  same height: an absolute pointer of ours (`pshell kvm pointer`), which
  niri spreads over the bounding box of all outputs.
- **Back.** Pushing out of the lit edge there; Ctrl+Alt+Esc here (the
  keyboards are listened to while away, whether they go along or not); *Bring
  the mouse back* or `qs ipc call pcs mouseHome` on either side; a link that
  breaks. Whatever is held over there is let go.
- **Felt, not read.** A jump plays a haptic on the PC the mouse is plugged
  into (`mouseAway`, `mouseHome` in `Haptics.qml`, with the MX Master's
  haptics); only the first jump of a session says how to come back.
- The strip is reported every 80 ms while the pointer moves on it; reports
  and jumps go one at a time (a lock), since two watchers used to jump both
  and the keyboard the first had grabbed stayed grabbed after coming back
  (or, grabbed twice, never went along).
- **The keyboard goes along** (on by default): the keyboards are grabbed and
  cloned too, so typing happens where the mouse is.
  Multicursor grabs the keyboards itself while a window with text has the
  focus; it stands down while the mouse is away (`Multicursor.active`), and
  the daemon tries the grab again until it has them – only grabbed devices
  go over, so nothing is typed on both PCs.
- Devices of tools that type on their own (`pshell …` uinput devices,
  ydotool, autocorrect) stay out. `PSHELL_KVM_FAKE=1` (the tests) reads and
  grabs nothing and moves no pointer; `kvm.fake` feeds frames, `kvm.log`
  shows what would have happened.

## Not built

- The phone as webcam and microphone.
- The phone's files as a mounted drive. The PC's file manager shows the
  phone's pictures, videos, downloads, WhatsApp media, music and documents
  as places (`phone.files` browse / thumbs / upload, `service/PhoneMedia.kt`;
  the app asks for the photo permission under Files; what is neither picture,
  video nor music – a PDF or an archive in Downloads – shows once the app
  may see all files, asked for in the same place) and imports them, but
  cannot rename or delete on the phone.
- SMS as a list of threads: messages come as notifications and are answered
  there. A call can be silenced from the PC, not answered.
- The screen view is a series of pictures, not a video, and takes no touch.
- The AI chat of this app does not share the launcher's conversations, only
  the models; the AI Chat app (`dev.pshell.chat`, docs/chat-app.md) does,
  through the sync collection `chats`. It takes pictures (for models that
  see) and text files, a message of yours can be changed, the last answer
  asked for again.

## Battery

The link is one WebSocket per PC with a keepalive every 50 s (the PC pings
every 45 s). Round trips are measured only while the app is on screen. A PC
that does not answer is asked less and less often, up to every three
minutes in the background; a network change asks at once. Topics are
subscribed only while something shows them: a screen, the media controls,
a widget that is placed. The commands' state commands run on the PC only
while the commands grid or its widget is looked at.

## Building and testing

```
mobile/build.sh                      # app/build/outputs/apk/debug/app-debug.apk
scripts/phone/test_daemon.py         # the daemon against a scripted phone (and a second daemon: -k PC)
mobile/tools/adb.sh -e install       # into the emulator (-d: the phone on adb)
mobile/tools/adb.sh -e pair          # pair it with the daemon on this PC
mobile/tools/adb.sh -e shot out.png
mobile/tools/smoke.sh -e             # opens every screen once, fails on a crash
mobile/tools/fakephone.py pair …     # a phone without Android
```

`mobile/core` is a second app in the same project, the pshell-core portal in a WebView
(docs/core.md › App): `mobile/build.sh :core:assembleDebug`.

The build needs JDK 17 or 21 and the Android SDK (`~/Android/Sdk`, platform
37). The emulator reaches the PC as `10.0.2.2`; mDNS and leaving the Wi-Fi
can only be tested on a real phone.

Build with `mobile/build.sh clean assembleDebug` before handing an APK to a
phone: an incremental build once shipped a class without a field its callers
expected, and one screen crashed. When the app dies, it writes the stack
trace down and hands it to the PC at the next connection
(`~/.local/state/pshell/phone/crashes.log`).

`python3 scripts/setup.py doctor` checks what the daemon needs.

## NAS

The app talks to pshell-nas on the home server (`docs/nas.md`) by itself,
with or without a PC: tab **NAS** (plugin `nas`; app 1.7), `mobile/app/…/nas/`.

- **The token** comes from the PC once. When a paired phone connects and the
  PC has a NAS token of its own (`~/.local/state/pshell/nas.json`), the
  daemon (`features/nas.py`) mints one for the phone – `scripts/nas/nas.py
  call mint {"name", "kind": "phone"}`, or `POST /api/devices` with the PC's
  token where nas.py is missing – keeps it per phone in
  `~/.local/state/pshell/phone/nas.json` (mode 600) and sends it as the event
  `nas.token` `{server_id, addresses: {home, vpn}, device, token, name}` to
  that phone only. The app keeps it and asks with `nas token` when it has
  none, `{fresh: true}` when the NAS answered 401 (once per ten minutes).
  The laptop asks its paired PC the same way: `phonectl call pcs nas-token`
  (`pc.nas-token`, minted with kind `laptop`, only for a paired PC).
- **Where.** Every request goes to `http://nas.pshell/…`; the client puts in
  the home address while a network of the phone (not the VPN) has its
  default gateway in the home net and `/api/hello` names the paired
  server, else the VPN address, and looks again whenever the networks
  change or a connection fails. The chip at the top says which. Plain HTTP
  is allowed for 192.168.178.22, 10.8.0.1 and 10.0.2.2 only
  (`res/xml/network_security.xml`).
- **Files**: folders with thumbnails (list or grid), search, pictures in a
  viewer (swipe through the folder, pinch or double tap to zoom), videos
  streamed with the token (Media3), songs to the music player, anything else
  fetched and handed to another app. A file's sheet: download (to
  `Download/NAS`), share, *Keep on the phone* (an offline copy in the app's
  storage, fetched again on opening when size or mtime changed on the NAS;
  *Offline* lists them, also without a connection), *Open on PC* (`nas
  open`, which runs `scripts/ipc.sh nas open <path>` there), to the trash.
  Upload from the phone into the folder shown (resumable), a new folder,
  the trash with restore, *Wake PC* (`GET /api/devices` → `POST /api/wake`).
- **Photo upload**: pictures and videos to `/Phone photos/<yyyy>/<mm>/`,
  WorkManager every hour and when MediaStore changes (a content URI trigger,
  armed again after each run); Wi-Fi only (on), while charging only (off);
  *only new ones* or *all* when switched on. An upload resumes where the NAS
  has it (same path and size); a photo already there with the same size is
  not sent again; done is kept by MediaStore id with the size the NAS
  confirmed. *Offer to delete from the phone* (off, with a warning): after
  a run a notification, then *Free up space* offers only the confirmed ones
  in Android's own delete request. With `ACCESS_MEDIA_LOCATION` the originals
  go up with their place.
- **Music** (the Music app `dev.pshell.music` replaces this, docs/music-app.md):
  `/Songs` (or every audio file the index knows), search, a media
  session of its own (`MusicService`), so it plays on in the background with
  the shade's controls.

Testing against the dev server: run `python3 -m pshell_nas --dev …` on
port 8097, a phone daemon of its own whose `PSHELL_NAS_PY` points to a mint
script answering `addresses: {home: "http://10.0.2.2:8097"}`, and pair the
emulator with that daemon.

## Calendar (1.8)

Feature `baikal` ("Calendar", group Work, needs the plugin `nas`): the Baikal
calendar straight from the phone, without the PC (`app/…/calendar/`). The
account comes from pshell-core with the NAS token (`GET :8097/api/calendar/account`,
docs/core.md "Calendar"; the phone's device belongs to its `owner`, else the
only admin); when core has none for an account made before it, the screen asks
for the Baikal password once and gives it to core. Then CalDAV with Digest
(`Dav.kt`): the month (dots in the calendars' colours), the day, a line of text
as an event (`When.kt`, the rules of the shell's `>cal`), the editor (title,
calendar, all day, from/to with the Material pickers, repeat, reminder, place,
notes; an event that exists is edited in place, `Ics.kt` keeps alarms and what
DAVx5 wrote), details with Join / Edit / Delete (a repeating one: its series).
Page `feature/baikal/calendars`: new calendars with a colour, rename, colour,
delete or leave, and per calendar the members of core with No / Read / Read &
write (CalDAV sharing). `feature/baikal/new:<yyyy-mm-dd>` opens the editor.
Unit tests: `app/src/test/…/calendar/CalendarTest.kt`.

Widget "Calendar" (`widget/CalendarWidget.kt`): today and the next two weeks
by day with the calendars' colours, + for a new event; it reads
`Calendars.upcoming`, kept in the prefs (`calendar`/`upcoming`) and refreshed
by WorkManager every 30 minutes and after every change, so it shows without a
connection too. Its background's strength is its own setting
(`CalendarWidgetConfig`, reconfigurable: the launcher's widget settings, on
Samsung long press › Settings).

## Reminders

Feature `reminders` ("Reminders", group Work, needs the plugin `nas`): the
reminders of pshell-core (docs/core.md "Reminders") on the phone, with the
NAS token like the calendar (`app/…/reminders/`).

- **Screen**: what fires now (Done, 5 min / 1 h / Tomorrow / At PC), the
  upcoming ones, what core knows besides (Baikal alarms, expenses; read only – the
  Expenses app gives their notifications, docs/expenses-app.md),
  the done ones. A line of text becomes a reminder (`POST
  /api/reminders/parse`, the preview below the field while typing); the editor
  has title, note, trigger, time, repeat (every n days, weeks on weekdays,
  months, years), level, and for *important* when it turns into an alarm.
  Chips at the top lead to what Android has not allowed yet (notifications,
  exact alarms, full screen on Android 14).
- **Offline**: the list is kept (`reminders` prefs) and every open one gets an
  exact alarm for its next occurrence (`Schedule.kt`, the same series rules as
  core: wall clock over DST, the 31st clamped, all-day at 9). Set again after
  every sync and change, on boot, update, time zone or clock change and when
  the exact alarm permission comes; one that passed while the phone was off is
  shown up to 6 h late.
- **Levels**: quiet shows nothing; normal a notification (channel
  *Reminders*); important a high one that stays until Done (*Important
  reminders*); fullscreen (*Reminder alarms*, alarm sound, through Do not
  disturb) `ReminderAlertActivity` over the lock screen through a full-screen
  intent, Done or Snooze close it. An important one not acknowledged after
  `escalate_min` becomes fullscreen, by the phone's own alarm or core's
  `escalated` event, whichever comes first.
- **One ring per occurrence**: one notification per reminder; the phone's
  alarm, core's `reminder` event and `/active` are deduplicated by id and
  occurrence (`Dedupe`); two fires of one reminder within 5 min are one, core's
  occurrence wins (a snooze, a trigger seen by both).
- **Done / Snooze** (notification, alert, screen) take the notification away at
  once and go to core in a queue that survives restarts (WorkManager retries
  while offline). Done before core fired the occurrence is sent again when
  core reports it.
- **Elsewhere**: while the link service runs, core's WebSocket `/api/events`
  (`reminder`, `reminder_ack`, `reminder_snooze`, `reminders`; without core
  `read` only the events of its member, retried every 5 min when lost); else
  `/active` every 3 min while something is
  shown, and a sync every 15 min (WorkManager). What `/active` no longer lists
  is taken away.
- **Home**: when `Nas.atHome()` changes (the network callback, 8 s settled),
  armed `arrive_home` / `leave_home` reminders are shown at once and core is
  told (`POST /api/reminders/trigger`, queued while offline).

Unit tests: `app/src/test/…/reminders/RemindersTest.kt`.
