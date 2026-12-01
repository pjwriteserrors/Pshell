# HP 5MP Camera

The camera built into the HP ProBook 445 G10 (USB `04f2:b7a8`, *HP 5MP
Camera*, maker string *SunplusIT Inc*, bcd 0.06, serial 01.00.00, fixed
port 5-1 at the top of the panel). It is the HP HD Camera's successor
on the same Sunplus platform, with the same extension units, so it has no
page of its own: the `hpcamera` page (`scripts/ipc.sh hpcamera open`,
plugin *HP camera (HD, 5MP)*) serves both, and `MODELS` in
`scripts/hpcamera/hpcamera.py` holds what differs. See hpcamera.md for the
page, the face unlock and the virtual camera. Registered in
`core/devices.json` as `hp-5mp-camera-04f2-b7a8`.

## What it has (and how)

Five interfaces: two UVC 1.5 functions (IAD each) and a DFU interface.

- **Colour**: interfaces 0/1, `/dev/video0` (+ `/dev/video1` UVC metadata).
  Camera terminal 1, processing unit 2, extension units 3 (Sunplus) and 4
  (Sunplus ISP). MJPEG at 2560×1920 (the 5 MP, 4:3), 2560×1440, 1920×1080,
  1280×720, 640×480 and 640×360; YUYV only at 640×480 and 640×360. Every
  size at 30 or 15 fps (measured: 30 fps at all of them, the first frame
  after about 0.2 s). The sensor itself is 2592×1944 (the region of
  interest's maximum). BT.709. `bStillCaptureMethod` 1: a still is a frame
  of the stream.
- **IR**: interfaces 2/3, `/dev/video2` (+ `/dev/video3`). GREY 640×480 at
  30 fps, the emitter lit on every other frame (lit ≈ 100, dark ≈ 7 in a
  lit room). Microsoft's XU 7 and the ISP unit 4, a camera terminal with
  privacy and the region of interest.
- **DFU**: interface 4, class fe/01/01 (*APP Mode*, DFU 1.1 runtime: detach,
  download and upload; 4 KiB transfers). The firmware. Left alone.

| Feature | Where | Page |
| --- | --- | --- |
| Brightness −64…64, contrast 0–64, saturation 0–128, hue ±40, gamma 0.72–5.00, sharpness 0–5, gain 0–4 | processing unit (V4L2) | *Picture* |
| White balance auto / 2800–6500 K | processing unit | *Picture* |
| Backlight compensation 0/1 | processing unit | *Picture* |
| Anti-flicker off / 50 / 60 Hz (default 60) | processing unit | *Picture*, Enhance measures it |
| Auto exposure (aperture priority) / manual 3.9 ms–1 s | camera terminal | *Exposure* |
| Low light: frame rate may drop | camera terminal | *Exposure* |
| Spot exposure (colour) | camera terminal, UVC 1.5 region of interest (bit 0: exposure) | *Exposure* › *Place* |
| **Spot exposure (IR)** | the IR function's own region of interest | *IR camera* › *Exposure aims at the spot* |
| Privacy (read only) | camera terminal, both functions | *Camera* › *Shutter* (it always says 0) |
| The privacy shutter | the camera's stand-in frames (below) | preview, *Camera* › *Shutter*, the lock screen |
| Sunplus selector 2: 1 or 3 only | XU 3 `0fb885c3-…` sel 2 (offers 0–6) | *Sunplus* (a choice of the two) |
| Sunplus selectors 3 (1–4) and 4 (4 or 8) | XU 3 sel 3, 4 | *Sunplus* |
| Sunplus info `28 10 01 00 1f 00 00 00 ff` | XU 3 sel 1 (read only) | `dump` |
| Photos 2560×1920, 2560×1440, 1920×1080 | the stream (MJPEG) | the size beside *Photo* |
| Face authentication: interface 3, alternating illumination | Microsoft XU 7 `0f3f95dc-…` sel 6 | *IR camera*'s subtitle |
| Frame metadata on/off | Microsoft XU 7 sel 9 (the kernel switches it on) | *IR camera* › *Frame metadata* |
| Camera extrinsics / intrinsics | Microsoft XU 7 sel 7/8 | empty (GET_DEF has a header `01 03 00 30 00 01…`, the values are zero: not calibrated) |

No microphone, no LED control (the LED is wired to the stream), no button
(`bTriggerSupport` 0), no lens-cover switch through `hp-wmi` (its only
switch is SW_DOCK).

### The shutter

The camera's `privacy` control stays 0 whatever the shutter does, idle or
streaming, and so do the control events (`V4L2_EVENT_CTRL`) and every
vendor register (all small XU 3/4/7 selectors were read twice a second
while the shutter moved). The firmware still knows: while the shutter is
closed it sends a fixed stand-in instead of the sensor's picture – the
colour side the same frame over and over, bit for bit (mostly black, a few
bright pixels: Y ≈ 7), the IR side perfectly flat frames (lit 13, dark 1,
standard deviation 0). A sensor never gives two identical frames, so:

- `../webcam/stream.py` (`shutter_check`, on for this model): 12 identical
  frames in a row are "closed", the next different one "open". A photo
  refuses the stand-in.
- `ir.py`: a lit frame with a standard deviation under 0.5 is the
  shutter's – unless it is blown out: for a second after the shutter opens
  the IR exposure is still up and frames come saturated (255, flat too). A face check that saw mostly that answers `shutter`; the lock
  screen then says *Open the camera's shutter* and tries again while tries
  are left.

Tried on the page in a test shell: closed and open again were noticed on
both sides within a second. It is only known while a picture runs (the page's preview, the virtual
camera, a face check), never with the camera asleep: reading anything
without streaming showed no difference.

### Sunplus selector 2 hangs the camera

The descriptor offers 0–6 (default 1). Written while streaming, nothing
changes; but the next stream start with **0, 2, 4 or 5** gets no frame,
and the control pipe times out (`-110`) until the camera is reset (the
kernel did once) or comes back by itself after about a minute (autosuspend
and resume) – with the value still set, so it would hang again. 1 and 3
work (no measurable difference between them); 6 was not tried. The daemon
refuses everything else and never puts it back, the page offers 1 or 3.
Selectors 3 and 4 were tried at every value, set before the stream and
during it: no effect on brightness, colour, contrast, sharpness, JPEG size
or frame rate, the camera fine.

### Not used

- The ISP unit (XU 4 `63610682-…`, 23 working selectors on each function;
  18 and 19 are in the descriptor but refused): the chip's flash window
  (sel 15, 1 KiB; its start is a header with the USB ids and a 32-byte
  hash `95 28 04f2 b7a8 02 00 01 ff 41 ff …`, no USB strings, so the page
  shows no chip name), its address (sel 13/14), a write buffer (sel 10) and
  registers. Moving the flash address or writing there is no setting and
  can brick the camera; nothing of it is written.
- Sunplus sel 5: in the descriptor, refused by the camera.
- The DFU interface: firmware.

## How it behaves

- **Slow controls**: about 30 ms a request (16 V4L2 values 0.26 s, the
  whole control list 0.67 s). The daemon reads the control descriptions and
  the Sunplus ranges once per arrival and only the values afterwards
  (a snapshot 0.57 s), keeps the control ids for writes, and while the page
  is open refreshes at most every twice as long as a refresh took – a
  slider's value reaches the camera within a fraction of a second.
- **The region of interest's pixels follow the sensor mode it streamed
  last**: 1280×720 at power-on, 2592×1944 after a 4:3 stream, 2592×1456
  after 16:9 (the IR one: 640×480). It reads 1284×724 at power-on, beyond
  the maximum, like the HD camera. So the spot is kept in fractions of the
  picture (`roi.spot`, `irroi.spot`) and turned into pixels when it is
  written – and again whenever the daemon's own stream has started.
- **The live picture is 1080p** (preview, virtual camera; enough for 1.5×
  zoom at 720p without upscaling); photos are taken at the chosen size
  (2560×1920 by default), the stream paused meanwhile.
- **Settings**: kept per model in `hpcamera.json` (`perModel["04f2:b7a8"]`),
  so the HD camera's tuning (from before, now `perModel["30c9:000f"]`) does
  not land on this sensor. Put back when the camera comes again or the PC
  wakes, an automatic before its manual value.
- **The faces** added on the HD camera's IR camera stay and are tried; the
  page shows on which camera each was added – adding the face again here
  matches better.
- **The virtual camera** is its own v4l2loopback device: `/dev/video44`,
  *HP 5MP Camera (Pshell)* (`system.py loopback on hp5`).

## Testing

`python3 scripts/hpcamera/hpcamera.py dump` prints what the camera says.
`python3 -m unittest scripts/tests/test_hpcamera.py` covers the model
table, the refused Sunplus values (also on restore), the settings per
model and the old file, the spot in fractions, the shutter (both sides) and
the third loopback device.
