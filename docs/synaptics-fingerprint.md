# Synaptics fingerprint reader (06cb:00f0)

The built-in fingerprint reader of this laptop: a Synaptics **Prometheus**
match-on-chip sensor, USB `06cb:00f0`, full speed, on a fixed port (`1-4`).
It uses the same page as every reader, `fingerprint`
(`scripts/ipc.sh settings open fingerprint`, plugin *Fingerprint reader*), see
[fingerprint.md](fingerprint.md). This file is what the chip itself is and
what was found out about it. In `core/devices.json` it is
`synaptics-prometheus-fingerprint-06cb-00f0`.

## What it is

| | |
| --- | --- |
| USB | class ff/10/ff, one interface ff/00/00, no HID; bulk out `0x01`, bulk in `0x81`, interrupt in `0x83` (8 bytes); 100 mA; remote wakeup (bmAttributes `a0`); no string descriptors but the serial (`892ae28ad150`) |
| Chip | Prometheus (product 65), silicon rev 1, production sensor (security byte 1 bit 5), formal release, target flash |
| Firmware | `10.01.3654703`, built 2022-04-08 10:00 UTC (fwupd's way of writing it) |
| Config | iota 9: CFG1 3633, CFG2 0, version `0006` – what LVFS matches updates by (`USB\VID_06CB&PID_00F0&CFG1_3633&CFG2_0`) |
| Chip serial | `a82ea298051d` (not the USB serial) |
| Driver | libfprint `synaptics` ("Synaptics Sensors"), fprintd 1.94; press sensor, 9 enroll stages as fprintd counts them; hwdb turns runtime autosuspend on (2 s) |

## The protocol

Everything goes over the two bulk endpoints; the first byte of a request is
the firmware command:

- `0x01` *get version* → `status16le` and a 36-byte block (build time,
  build number, major/minor, target, product, silicon rev, formal release,
  platform, patch, 6-byte serial, two security bytes, patch signature,
  interface, OTP signature, device type – fwupd's
  `FuStructSynapticsPrometheusReplyGetVersion`).
- `0x8e` *iota find* (`itype16 flags16 max first 0 0 offset32 nbytes32`) →
  `status16 fullsize32 nbytes16 itype16` + data. Type 9 is the config
  version; `flags` 1 (all iotas) returns 8.4 KB of register and calibration
  tables – nothing a person can set.
- `0xa7` *ACE command* wraps a "bmkt" message: `FE seq id len payload`; the
  answer comes back on `0x81` as `status16 FE seq id len payload`. Answers
  that are not ready yet are announced on the interrupt pipe (byte 0 bit
  `0x04`) and fetched with `0xa8`. Sequence 0 carries events: `0x91` finger
  on/off, `0xc1` general error (code big endian).
- `0x7d` bootloader patch and the update commands are fwupd's – **never sent
  here**.

### What the firmware answers

Probed read only (`chip.py probe`, 2026-12-01):

| bmkt command | Answer on this firmware |
| --- | --- |
| `11` FPS_INIT | ok / 103 "already initialised" (libfprint does the same) |
| `a1` POWER_DOWN_NOTIFY | `a2` ready |
| `51` enroll, `61`/`e1`/`e3` identify, `65` verify, `81` delete one, `84` delete all, `41` cancel | used by libfprint, work |
| `b1` version, `21` mode, `34` security level, `74` capacity, `71`/`72` template list, `73` enrolled fingers, `d1` sensor status, `c5` pairing | **general error 105** – refused |
| `31` set security level, `c2` disable pairing, `06`/`08`/`0b` sensor self test, `01` image capture | not tried: writes, or nothing to win |

So the match threshold (security level LOW `0x10` / MEDIUM `0x40` / HIGH
`0x60`), the number of free slots and the list of stored prints exist in the
protocol but this firmware keeps them to itself – which is why libfprint
dropped its `list` for these chips (it had one up to 1.90). `chip.py` still
asks for them (a newer firmware may answer; the page shows them then) and
reports what was refused as *Not offered*.

## In the shell

- `scripts/fingerprint/chip.py` – the chip over usbfs, no extra libraries:
  `info` (firmware block, config iota, and whatever of the above the firmware
  answers) and `wipe` (DEL_FULL_DB, then `info`); `probe` dumps all of it with
  the raw frames. Each session is a libfprint open/close in small (version,
  FPS_INIT, …, POWER_DOWN_NOTIFY) and lasts well under a second. It claims
  interface 0 first: while fprintd has the reader (someone is enrolling or
  verifying – sudo, the lock screen) that fails with EBUSY and nothing is
  sent; the page says "fprintd is using the reader".
- `fingerprint.py` runs both through `pkexec` (`chip-read`, `chip-wipe`), so
  both ask for the password – on purpose there is no password-free copy: a
  wipe should not be one call away for any program of the user's. What `info`
  read is kept in the state dir (`fingerprint-chip.json`) with the USB port and
  serial it came from; it is shown only while that reader is there.
- The page's *Reader* card: chip, firmware, config, serial, the update path,
  what is not offered, when it was read; *Read the chip* / *Read again* and
  *Wipe the chip*.
- The daemon knows the family (`driver`: `synaptics` from the vendor id or
  fprintd's name). The ELAN's quirks stay with the ELAN: the Synaptics stores
  the print with the last stage (no "once more to finish"), deletes on the chip
  for real, and holds a verify answer until the finger is lifted. Its own
  hints: a full chip and a failing enroll point to *Wipe the chip*.

## How it behaves

- **Delete** really deletes on the chip (`DEL_USER_FP`), unlike the ELAN.
- **Prints from before.** The chip keeps prints that no fprintd knows any
  more – from Windows Hello, an earlier install, another user. They take
  slots and cannot be listed on this firmware. fprintd wipes the chip itself
  before the first print it stores when it knows none; otherwise *Wipe the
  chip* does it: every print on the chip goes (DEL_FULL_DB), then this user's
  fingers in fprintd (`DeleteEnrolledFingers2`, the chip answers "no record",
  which libfprint takes as done). Other users' fprintd entries point at
  nothing afterwards and fail until they enroll again.
- **No finger, no timeout.** Verify waits until it is cancelled (PAM's
  `timeout` ends it there); the ELAN gave up after ~10 s.
- **Wake by touch**: the device may wake (remote wakeup), the switch on the
  page sets `power/wakeup`. libfprint tells the chip it is going down before
  the PC sleeps; whether a touch wakes it from there was not tried here (it
  needs the PC suspended).
- **Firmware updates** come through fwupd's `synaptics_prometheus` plugin from
  LVFS (fwupd is not installed on this machine). The page only shows the
  version and config; it never flashes.

## Testing

`python3 -m unittest scripts/tests/test_fingerprint.py` replays the frames
recorded from this chip (firmware block, config iota, the refusals) and
checks the template list, wipe and busy paths, the family quirks and that
the chip data belongs to its reader. `pkexec python3 -I
scripts/fingerprint/chip.py probe` reads the real chip (read only).
On the reader, 2026-12-01, through the daemon: `chip-read`; enrolling the
right index finger (8 × `enroll-stage-passed`, then `enroll-completed` – no
finishing touch); *Test any* → `verify-match`, right index finger, with
`finger-present` on the way; `chip-wipe` → DEL_FULL_DB ok, then fprintd's
delete found no record left on the chip and the finger was gone. A wipe
deletes prints: run it only when asked to.
