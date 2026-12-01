# Touchpad

`touchpad` is a page of the Pshell settings for Precision Touchpads
(`scripts/ipc.sh touchpad open`, `>settings` → Touchpad), made on the
ELAN079F 04F3:3245 (I²C, hid-multitouch). It shows the pad live as its
firmware sees it, sets what the pad itself can do, answers gestures that
niri and libinput leave free, and holds libinput's touchpad settings
(niri's `input { touchpad { … } }`, the same `PointerPanel` as the Input
page). The plugin is off by default; the pad need not be there – the
daemon looks for it every two seconds and writes the settings again
whenever it comes back or the PC wakes.

- `scripts/touchpad/ptp.py` – the device: parses the report descriptor
  (nothing is fixed to one model: any PTP is found by its Touch Pad
  collection – a Logitech receiver's is skipped), decodes touch reports
  (hybrid ones too), reads and writes the PTP feature reports, speaks to
  the ELAN register channel. `python3 ptp.py` prints what the pads say
  (read only).
- `scripts/touchpad/gestures.py` – the gestures on the raw contacts (pure,
  in millimetres; tested by `scripts/tests/test_touchpad.py`).
- `scripts/touchpad/touchpad.py` – the daemon (JSON lines), `dump` = `ptp.py`.
  Actions are the mouse's (`scripts/mouse/actions.py`: keys and buttons
  through uinput "Pshell touchpad keys/buttons", made only when a rule needs
  them; niri; commands; the shell's come back to the page).
- `core/services/Touchpad.qml` – starts it, keeps `touchpad.json`, is the
  `store` of the mouse's `ActionPicker`.
- `core/views/settings/TouchpadPage.qml`, `touchpad/TouchpadFigure.qml` –
  the page and the pad drawn to scale.

Nothing is grabbed: hidraw hands every report to everyone who reads it, so
hid-multitouch, libinput and niri go on as before. Reading `/dev/hidraw*`
of the pad and switching the wakeup need `scripts/setup.py rules` (an
I²C ELAN's hidraw gets `uaccess`; its `power/wakeup` the user's group).

## What the ELAN079F 04F3:3245 has (and how)

Report descriptor (decoded): a mouse collection (report 1: two buttons,
relative X/Y) with a vendor feature 0x0E; a vendor collection FF00:01
(input 0x5C, 11 bytes; features 0x0D 4 bytes, 0x0C 840 bytes, 0x0B 130
bytes); the touch pad (report 0x54: click, contact count, scan time, five
fingers with confidence, tip, id, X 0–3520 = 112 mm, Y 0–1945 = 62 mm;
features 2: contact count max 5 and pad type, 7: latency mode, 6: the
256-byte PTPHQA certificate); device configuration (feature 3: input mode,
5: surface switch and button switch).

| Feature | Where | Use |
| --- | --- | --- |
| Contacts live | input 0x54 | up to 5, each with id, x, y and the firmware's confidence (a palm), the click, ~130 reports/s while touched |
| Touch on / click only / off | feature 5 (selective reporting) | surface off = no contacts but the click still comes (*Click only*); both off = the pad sends nothing (*Off*). The button switch alone (click off, surface on) is ignored by the firmware – there is no "touch but no click". The report cannot be read (EINVAL): the daemon remembers what it wrote. |
| Power saving | feature 7 (latency mode) | 1 = high latency: the pad scans less often while untouched; while a finger moves it still reports ~131/s (138 normal). hid-multitouch writes 0 on resume. |
| Recalibrate | ELAN 0x0300 ← mode \| 2, 0x0316 ← 1, wait for 0x0316 = 0, 0x0300 ← mode | elan_i2c's sequence; takes ~250 ms. Hands off the pad. |
| Wake from sleep | `/sys/bus/i2c/devices/i2c-ELAN079F:00/power/wakeup` | on by default |
| Identity | ELAN registers via feature 0x0D: `[0D 05 03 reg_lo reg_hi]` set, then get 0x0D, value at bytes 3–4 | pattern 1, module 0x00b1, firmware 2, IC 0x10, SM 2, IAP 1, firmware checksum 0xec9b, IAP checksum 0x90d5, 26 × 15 traces, 31.5 points/mm, clickpad, no force sensing or haptics (0x0104 bits 0 and 1 clear), running the firmware (0x0310 bit 9) |
| Pad facts | features 2, 3, 6 | 5 contacts, clickpad, input mode 3 (touchpad), certified |

Tried and not there: input mode 0 (mouse mode) is ignored – the pad goes on
sending touch reports; the min/max baseline registers (0x0317/0x0318) read 0
over HID, before and after a calibration; feature 0x0E is a second door to
the same register channel (it answers what 0x0D answers). Input 0x5C was
never sent (likely ELAN's debug stream, switched on by commands that are not
known). Left alone on purpose: the firmware and its boot loader (features
0x0B/0x0C – the IAP pages –, registers 0x030E password, 0x0311 IAP, 0x0314
reset, 0x0304 page size), sleep/wake (0x0005), report mode (0x0306) – fwupd's
and Linux' tools, not settings.

## Gestures

| Control | Triggers |
| --- | --- |
| Four fingers | tap, swipe left/right, pinch, spread (up/down are niri's overview) |
| Five fingers | tap, swipe left/right/up/down, pinch, spread |
| From an edge | one finger in from the left/right/top/bottom edge (starts within 4 mm, 12 mm in, in 0.7 s) |
| A corner | one-finger tap in a 12 mm corner |

Three fingers stay niri's (view and workspaces). A swipe fires after the
fingers' centre travelled the *swipe distance* (15 mm; `swipeMm`) with one
axis leading 1.6 times; a pinch when their spread changed 10 mm, more than
they moved; a tap is all fingers up within 0.4 s (one finger 0.3 s) having
wandered under 3 mm, without a click. Palms (confidence 0) do not count.
Once per touch – or, with *Again while moving* (`repeat`), on every further
swipe distance the same way (volume, zoom). The most exact rule wins (the
focused app, then everywhere). Libinput still sees everything: an edge swipe
also moves the pointer, a corner tap also clicks while *tap to click* is on
(the page warns), and with edge scrolling a swipe in from the right or
bottom edge also scrolls.

Rules are the mouse's shape `{ id, control, trigger, app, action, on,
repeat }` in `touchpad.json`, with `device: { surface, latency, wakeup }`
and `options: { gestures, swipeMm, apps }` (state dir).

## The rest of the shell

- The mouse's and the keyboard's rules (and the touchpad's own) can switch
  the pad: *Touchpad on/off*, *Touchpad: click only* (shell actions), *Power
  saving on/off*, *Recalibrate* (the touchpad's own). The OSD shows the
  change.
- `scripts/ipc.sh touchpad on|off|toggle|click|power on|off|toggle|calibrate|read|state|open`
  – for key binds (e.g. the laptop's touchpad key).
- Devices page: `04f3:3245` is known (`core/devices.json`). The older ELAN
  `04f3:3169` stays on the Input page.

## Testing

`PSHELL_TOUCHPAD_DRY=1` reads the pad but writes nothing and runs no
action but the shell's (both logged). `python3 -m unittest
scripts/tests/test_touchpad.py` – the descriptor, real reports, the
features built, the gestures. On the way out (plugin off, shell gone) the
pad goes back as the kernel had it (touch and click on, normal latency), so
a switched-off pad never outlives the shell: the daemon does it when it
ends, and – since Quickshell ends its processes with SIGKILL – a guard
process it forks at start (own session, holding only a pipe) does it when
the pipe closes while the daemon had left the pad changed. A reload of the
shell switches a pad that was set off on again for the moment until the new
daemon writes the setting once more.
