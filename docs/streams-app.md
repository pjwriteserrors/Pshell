# Streams (`mobile/apps/streams`)

The feature app for what the user follows (`dev.pshell.streams`, launcher name "Streams"), native
Jetpack Compose after `docs/mockups/streams-app.html` (all eight screens; English like the shell). Plan:
`docs/mobile-apps.md` › "2. Streams" and "Reihenfolge" step 6. The desktop side: `docs/streams.md`.

- Build: `cd mobile && timeout 900 ./build.sh :apps:streams:assembleDebug --max-workers=2` →
  `mobile/apps/streams/build/outputs/apk/debug/streams-debug.apk`; tests
  `./build.sh :apps:streams:testDebugUnitTest --max-workers=2` (the records, episode order and next up
  with progress from every device, progress merge, the week, tonight's order, where to start, what is
  skipped, what plays next, notifications, formats). Checklist: `docs/testing/streams-app.md`.
- No sign-in of its own: the base app (`:lib:link` `CoreConnection`) says where core is, lends its
  device token and the palette, and links the PCs. Signed like `:core`.

## How it fits together

What the user follows lives in the PC's `streams.db` (the streams daemon reads the feeds, decides what
belongs to a series, finds suggestions, keeps the week). The phone must work while every PC is off, so:

```
streams daemon (PC) ──phone.json──▶ scripts/sync (adapter Streams) ──▶ pcore sync `streams` ──▶ app
        ▲                                   │                                   ▲          │
        └────────── phoneApply ◀────────────┘ ◀── w:<video>, do:<id>, tn:order ─┘          │
                                                                                           │
pcore /api/streams/play, /api/streams/live (yt-dlp, Twitch) ◀──── PC off ──────────────────┤
phone daemon topic `streams-pc` → streams.sock (resolve, recap, who, ask, highlights, …) ◀─┘ PC on
```

1. **The export** (`scripts/streams/phone.py`): the daemon writes `~/.local/state/pshell/streams/phone.json`
   at most once a minute while something changes, three seconds after something came from the phone,
   and only while the sync daemon keeps the collection `streams` (`$RUNTIME/sync.json`). `daemon.py call
   phoneExport` writes it at once.
2. **The sync** (`scripts/sync/adapters.py` `Streams`, collection `streams`, user scope): the export's
   records go to pcore when they change and are deleted there when they leave the export. Records of the
   phone are handed to the daemon (`phoneApply`); without the daemon they wait for the next round.
   `Sync.qml` adds the collection while the plugin `streams` is on. The engine sends many records in
   parts (≤ 200, about 400 KB, pcore takes 500 and 1 MB).
3. **The app** keeps a copy of the collection (`files/streams.json`: records, cursor, outbox), pulls it
   when it comes to the front, on pull-to-refresh and every quarter of an hour (WorkManager), and writes
   its own records at once (sent when core answers).

### The records

| Id | From | Fields |
| --- | --- | --- |
| `pc` | PC | `at` (export time), `sponsorBlock`, `autoNext`, `trimSilence` |
| `ch:<source>` | PC | `name, kind, ref, url, avatar` (an address, asked once per channel: `meta avatar-url:<id>`), `favorite, notify, group, live, colors` |
| `se:<series>` | PC | `name, sources, channels, avatar, status, total, watched, left, next, fresh, maybe, rule` (title, desc, not, tags, noShorts, minMinutes, maxMinutes, match), `notify, orderMode, created, lastWatched, colors, remaining, guess, parts, playlist` |
| `ep:<series>:<k>` | PC | `items`: ≤ 150 episodes `{i, n, e (number in the title), t, d, p, th ("" = YouTube's picture of the id), nw (new), g (date guessed)}` |
| `w:<video>` | both | `pos, dur, watched, at` (seconds; the later `at` wins on both sides; 90 % is watched) |
| `live` | PC | `items`: `{source, name, title, category, viewers, started, url, avatar, kind, picture, favorite, platform}` |
| `plan` | PC | `monday`, `items`: the week as on the Plan page `{source, name, starts, ends, title, category, sure, past, live, missed, avatar}` |
| `tonight` | PC | `minutes` (meta `phone-tonight-minutes`, 120), `items`: `{id, series, seriesName, title, n, seconds, recap}` |
| `explore` | PC | `items`: ≤ 40 suggestions `{key, name, sourceName, sources, count, seconds, newest, why, kind, playlist, numbered, detected, videos, latest}` |
| `together` | PC | `items`: "Your channels together" `{id, title, duration, published, with, watched}` |
| `maybe` | PC | `items`: ≤ 60 "maybe" videos `{series, seriesName, video, title, published, duration, why, hit: {before, word, after}}` |
| `feed:<k>` | PC | `items`: the 180 newest videos of all channels in three parts `{i, t, s, d, p, th, k, wl (was live)}` |
| `mk:<video>` | PC | `intro, outro, silences` from `analysis.py` for the next three episodes of each series and tonight's list |
| `do:<id>` | phone | `{op, args, at}`: run once by the PC, then deleted |
| `tn:order` | phone | `{day, items}`: tonight's list in the phone's order, for that day |

The decisions (`do:` ops, `phone.decide`): `follow {key}`, `dismiss {key}`, `teach {series, video, answer:
yes|no}`, `mark {video, watched, upTo?}`, `source {id, favorite?, notify: all|live|silent}`, `series {id,
notify: all|silent, rule (merged into the rule), pauseDays, resume}`, `add {input}`, `unfollow {id}`, `settings {sponsorBlock?, autoNext?, trimSilence?}`.
Anything else is dropped. The result comes back with the next export.

Progress does not use the collection `progress`: that one stands for local files (known by name and
size, docs/sync.md), while a stream is known by its video id and lives in `streams.db` `watch`.

### Playing on the phone

`Repo.resolve`: a linked PC with the plugin on is asked first (`streams-pc resolve` → op `phoneStreams`:
its yt-dlp has the browser's sign-in), else core (`GET /api/streams/play?video=…|twitch=…`). Both pick
the same way (`phone.phone_streams`, `pshell_core/streams.py pick`): a video as one picture file (H.264
first, SDR, ≤ 1080p) and the original sound beside it (never an AI dub), which ExoPlayer merges
(`MergingMediaSource`); a live stream as HLS; else one file with both. A YouTube live stream with the PC
off goes by the id in its address; Twitch by the login.

The player (`ui/PlayerScreen.kt`): starts where it was left (3 s before), from 0 once watched; progress
every 10 s here, sent every 30 s, on pause and on leaving; SponsorBlock asked by hash prefix straight from
the phone (sponsor, self promotion and interaction are jumped over once each; intro and outro from the PC's
marks or SponsorBlock get "Skip intro"/"Skip outro" and show green on the seek bar); silences play at
double speed when the PC's `trimSilence` is on; at the end the next of tonight's list (an evening planned
ends where it was planned), else with `autoNext` the next episode, after ten seconds. The recap: with a PC,
`streams-pc recap` hands the recap of the episode before as a blob (≤ 80 MB), which plays first ("Skip
recap"). Landscape and picture-in-picture show only the picture; leaving the app while a video plays goes
to picture-in-picture.

### What needs the PC

Through the base app's link, topic `streams-pc` (owner daemon, plugin `streams`,
`scripts/phone/pshell_phone/features/streams_pc.py`), each forwarded to `$RUNTIME/streams.sock`:
`resolve`, `recap`, `who` (whoNow), `ask` (askSeries), `highlights`, `clip` (clipAdd), `play {video, at}
| {source}` ("On PC"), `story` (timeline), `sheets`, `said` (searchAll). Without a linked PC whose
plugin `streams` is on, Who, Ask, Highlights, Clip, On PC and the tabs Story, Who's who and Said are not
shown. Without the daemon the answer is `unavailable`.

### On core (`pcore/server/pshell_core/streams.py`)

- `GET /api/streams/play?video=<YouTube id>|twitch=<login>[&quality=]` → `{video, audio, hls, height,
  duration, title, live, expires, cached}`. yt-dlp in the container (`CORE_YTDLP`, else on the PATH; the
  Dockerfile installs `yt-dlp[default]`), one at a time, kept while the addresses hold (60). YouTube's bot
  check: 503 `bot_check` and YouTube rests half an hour, Twitch goes on. No yt-dlp: 503 `no_ytdlp`.
- `GET /api/streams/live?twitch=a,b` → `{streams: {login: {title, category, viewers, started}}}` from
  Twitch's web GraphQL (no key), kept a minute. The notifications use it when the PC's list is older than
  ten minutes.
- Tests: `pcore/server/tests/test_streams.py` (a fake yt-dlp, the bot check, the cache, GraphQL faked).

## Screens

1. **Tonight**: who is live (picture, platform, viewers; a tap plays it), Continue (begun, newest first, from
   every device), Tonight's list (the PC's, without what was watched since; long press: move up/down,
   watched; the order is the phone's for that day, `tn:order`), search (series, episodes, the feed).
2. **Plan**: Monday to Sunday, today first; streams of the day: over (category, length, "Missed" in amber),
   running (LIVE), announced (a bell: the channel's notifications on or silent), the usual hours (faint, a
   dashed bar). Below: new episodes of this week.
3. **Explore**: suggestions with three pictures, channel, count, why; Not now / Follow (done by the PC);
   the filter hides what only a playlist points at; "Your channels together".
4. **Series**: the followed series, then one: picture, next episode ("with recap" when there is one), On PC,
   Episodes (long press: watched, not watched, watched up to here), Story, Who's who, Said (with a PC). ⋮:
   notifications, watched up to here. The tune icon opens the workshop.
5. **Player**: as above.
6. **Workshop**: the "maybe" videos of the series with the words that made them one, Not in it / Belongs;
   the rules as chips (a tap removes one, "+ Rule": title, description, not, minutes).
7. **Channels**: All or one channel (merged ones as one; long press: favourite, notifications), what is
   live first, then the newest videos ("was live" for a stream's video); + adds a channel by its address
   (the PC adds it).
8. **Widgets** (Glance): Live (who is live, a tap plays), Next episode, This week (running and coming).

Notifications (`widget/Notify.kt`, every 15 minutes and when the app comes back): a new episode of a
followed series that is not silent, a favourite channel going live (the PC's list, or core's look at
Twitch when that list is old). Each once.

## Open

- The streams daemon itself on the Pi (decision in docs/mobile-apps.md, Teil D): feeds, rules and
  Explore still run on the PC; with every PC off the app shows the last export, plays, and keeps progress
  and decisions until a PC takes them in. Core only resolves streams and looks at Twitch live.
- YouTube on core may need a JavaScript runtime for yt-dlp (deno) and a sign-in when YouTube asks; until
  then the phone plays YouTube best with a PC on.
- Twitch chat, Together, offline copies (night loading) on the phone, per-series volume/subtitles/quality,
  subtitles in the player, Explore's parts and merging channels, pausing or deleting a series from the phone.
- Twitch VODs and RSS videos play only through the PC (core takes YouTube ids and Twitch logins).
