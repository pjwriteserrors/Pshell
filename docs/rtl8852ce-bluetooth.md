# Realtek RTL8852CE Bluetooth

The Bluetooth half of the Realtek RTL8852CE Wi-Fi 6E card in the HP ProBook
445 G10 (USB `0bda:c85c`, *Bluetooth Radio*, maker *Realtek*, serial
`00e04c000001`, bcd 0.00, fixed port 1-3, full speed; the Wi-Fi half is PCI
`10ec:c852`, `rtw89_8852ce`). It has no page of its own: the `btadapter`
page (`scripts/ipc.sh settings open btadapter`, plugin *Bluetooth adapter*)
serves it and the Intel AX201 alike and shows what each one has. See
btadapter.md for the page itself. Registered in `core/devices.json` as
`realtek-rtl8852ce-bluetooth-0bda-c85c`.

## What it is

- Two interfaces, class e0/01/01 (Bluetooth HCI over USB), both `btusb`:
  0 with the event (interrupt in 0x81) and ACL endpoints (bulk 0x02/0x82,
  64 B), 1 with the isochronous SCO endpoints (0x03/0x83, alternate settings
  for the voice packet sizes). No HID, no DFU, no vendor interface:
  everything goes through HCI.
- ROM: lmp subversion 0x8852, HCI revision 0xc → RTL8852C, ROM version 2
  (`0xFC6D` answers 1), USB. btrtl loads `rtl_bt/rtl8852cu_fw_v2.bin` and
  `rtl_bt/rtl8852cu_config.bin` (Arch links it to the RTL8761BU's; 6 bytes,
  only the header: no config entries). After the patch: HCI/LMP 5.3, HCI
  revision 0x040d, LMP subversion 0x7225 (firmware 0x040d7225), Realtek
  (company 93).
- Kernel extras: AOSP extension v1.00 with quality reports, the Microsoft
  extension (advertisement monitor offload: 32 monitors, 16 patterns, OR
  patterns), devcoredump, WBS (mSBC over alternate setting 6).

## What it has (and how)

| Feature | How | Page |
| --- | --- | --- |
| Everything of the generic page (power, visibility, pairing, links, PHYs, channels, modes, privacy, timing, keys, bluetoothd, USB power, module parameters, debugfs) | mgmt, HCI, BlueZ, sysfs | as on the AX201 |
| Hold and park (the AX201 had neither) | LMP features → link policy | *Radio* › *Link policy* |
| PHYs: BR 3/5-slot, EDR 2M/3M 1/3/5-slot, LE 2M, LE Coded (BR 1-slot and LE 1M fixed) | mgmt Get/Set PHY | *Radio* |
| Advertising: 9 sets in BlueZ (`LEAdvertisingManager1`), hardware offload, TX power settable, secondary 1M/2M/Coded, 251 B data and scan response | mgmt + BlueZ | *Advertising* |
| LE TX power range 1…29 dBm (mgmt capabilities) | mgmt Read Controller Capabilities | *About* |
| **LE Audio**: CIS central and peripheral, ISO broadcaster, synchronized receiver; 16 ISO buffers of 251 B | LE features, mgmt settings, HCI 0x2060 | *LE Audio* |
| LE Audio on/off | ISO socket (kernel experimental feature, global index) now and `main.conf` `KernelExperimental` for every start of bluetoothd; BAP, BASS, CSIP, MICP, TMAP, GMAP come with bluetoothd's next start | *LE Audio* switch + *Restart* |
| **Auracast** broadcast and receiving | WirePlumber drop-in `~/.config/wireplumber/wireplumber.conf.d/60-pshell-le-audio.conf`: the roles `bap_bcast_source`/`bap_bcast_sink` and `bluez5.bcast_source.config` (LC3 preset: 16/24/32/48 kHz, 80/96/124 kb/s at 48 kHz, 7.5/10 ms frames, latency or reliability; channels, retransmissions, sync factor, broadcast code) | *LE Audio* › *Auracast*, *Restart audio* |
| **Quality reports** (AOSP Bluetooth Quality Report): per link packet type, RSSI, SNR, TX power, unused/unideal AFH channels, retransmissions, missed packets, NAKs, flow off, buffer over/underflow | mgmt experimental *quality report* → mgmt event 0x0031, decoded in `core.quality_report` | *Experimental* switch, values under each link |
| **LE power control**: own TX power now/max per PHY, the remote's TX power and its changes, path loss with zones (high 75 dB, low 55 dB, 4 dB hysteresis) | HCI 0x2076 (read), 0x2077, 0x2078/0x2079, 0x207A; events 0x20/0x21 through the root helper's monitor socket; LE event mask (below) | *Connections*, per LE link *Power reports* |
| Firmware crash dumps | devcoredump of the hci device (btusb asks for one on a hardware error or the Realtek coredump event); read, saved to `$XDG_STATE_HOME/pshell/btadapter/coredumps/`, discarded | *Debug* › *Firmware crashes* |
| Hangs, resets, crash dumps this boot | the kernel log (`tx timeout`, `Resetting usb device`) | *Debug* |
| Codecs: µ-law, A-law, CVSD (SCO), transparent (ACL, SCO, CIS, BIS) | HCI 0x100D (v2) | *About* |
| Direction finding (claimed): AoD transmit and sample, AoA switch and sample at 1 µs, 4 antennae, switching patterns up to 12, CTE up to 160 µs | LE features, HCI 0x2058 | *About* only: the laptop has no antenna array and BlueZ no API |
| LE extras: 932 B advertising data, 7 periodic advertisers, 251 B / 17040 µs suggested packets, PAST, SCA updates, LE power class, path loss monitoring, periodic advertising ADI | HCI reads | *About* |
| Android extension: v1.00, quality reports only (no energy counters, no offloaded filters or advertisers) | HCI 0xFD53 | *About* |

Not there on this chip: a changeable public address (mgmt's configuration
lists no *public-address*; btrtl has no `set_bdaddr`), the AX201's Intel
diagnostics and telemetry, Wi-Fi coexistence switches (`rtw89` has no
module parameter for it; the two halves share the antenna through the
Wi-Fi firmware), LL privacy, sniff subrating, Bluetooth 6 channel sounding.

### The LE event mask

Path loss and transmit power events come only when the LE event mask lets
them, and the kernel leaves both bits (31, 32) off and has no read for the
mask. The root helper watches the monitor channel: when the kernel sends
its mask at power on it keeps it in `/var/lib/pshell/btadapter/le-event-mask.json`
(root's; per address, firmware and kernel release – this one:
`5ffe8a3f02000000`) and sends it with the two bits added while a link
reports. The next power on brings the kernel's mask back (the reports end;
the page shows them off). Until the helper has seen one power on with this
kernel the page offers *Radio off and on*.

## Found while probing

- **HCI 0x100E hangs the firmware.** Read Local Supported Codec
  Capabilities (asked for LC3 over BR/EDR ACL) gets no answer; after 2 s the
  kernel calls it a `tx timeout`, resets the USB device and loads the
  firmware again, and the adapter comes back as **hci1**. Nothing sends
  0x100E or 0x100F (controller delay) any more. The page and the daemon
  find the adapter under whatever number it has (`core.find_dev`) instead
  of assuming hci0; the old hci0 entry stays in debugfs until the kernel
  frees it.
- **The rtw89 debugfs crashes the kernel.** Reading the Wi-Fi driver's
  debugfs (`/sys/kernel/debug/ieee80211/phy0/rtw89/*`) hit `kernel BUG at
  mm/usercopy.c:102` (a read of a `kmalloc-8k` object past its end) and the
  reading process was killed, five times. Nothing of the shell reads it;
  coexistence is shown through the Wi-Fi channel over the channel map
  only.
- The Wi-Fi firmware of this card crashes on its own (SER, `firmware failed
  to ack for leaving ps mode`, a mac80211 warning in the scan code) – not
  Bluetooth's doing, but it leaves Wi-Fi devcoredumps (failing device
  `0000:02:00.0`), which the page does not list.
- The debugfs key files (`link_keys`, `long_term_keys`,
  `identity_resolving_keys`) are never read.
- The AOSP capabilities' version reads 0x0100 (v1.00); only the quality
  report is supported, so energy info (0xFD59) is never asked for.
- Realtek's other vendor commands (coexistence mailbox 0xFC8F, profile
  reports 0xFC1B, register reads 0xFC61 …) are undocumented and meant for
  Realtek's own drivers; after the 0x100E hang nothing but what btrtl
  itself sends (0xFC6D) is used. The Windows driver offers nothing beyond
  Windows' own LE Audio switch.
- The bluetoothd `[CSIS]` keys (SIRK, encryption, size, rank: this PC as a
  member of a coordinated set) are under *LE Audio* › *Coordinated set*;
  they matter once LE Audio runs.

## Testing

`python3 -m unittest scripts/tests/test_btadapter.py`: the chip's answers
through a fake mgmt socket, quality reports, the power events, the event
mask, the Auracast drop-in, finding the adapter. On the device, a second
`root.py serve` was driven as root (`static`, `snapshot`, `coredumps`,
radio off and on to learn the mask, the mask with the bits and back) and
the page ran in a nested niri with its own HOME (template
`~/.cache/pshell-worktrees/btrtl-test/rnest.sh`).
