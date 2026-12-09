# Music (`mobile/apps/music`)

The native Music app (`dev.pshell.music`, label "Music"), step 9 of
docs/mobile-apps.md ("4. Musik"), built after the approved mockup
`docs/mockups/music-app.html`: Library (Albums, Artists, Playlists, Songs,
Own) with a mini player, Album, Now playing with the waveform and the output
chip, timed Lyrics, the Play on sheet, Recognize, Offline and three widgets.
Like the other feature apps it has no sign-in of its own: it binds the base
app (netcore) through `:lib:link` and reaches the NAS with the device token.

## How it fits together

```
  NAS (Pi)                         pcore                     PCs (shell)
  music.py: tag index, albums,     sync `music`:             ~/Music/Playlists/*.m3u8 ⇄ p:<id>
  covers, waves, lyrics,           playlists p:<id>,         song.json → f:<hash>
  recognize (song_detect.py)       found songs f:<hash>      media topic: what plays, nas path,
  /api/file (range, token)         sync `rhymes` (read)      handoff / playNas (hand-over)
        │                                │                            │
        └──────────── the app: library, player (Media3), offline, lyrics, recognize ─┘
```

- **Library index (NAS)**: `nas/server/pshell_nas/music.py` and the task
  `music` (`tasks/music.py`, ffprobe – the NAS image has no mutagen, ffprobe
  reads the PC worker's inputs as URLs as well). The feeder
  (`taskqueue.feed_music`) starts it for new and changed audio files, 60 at a
  time, marked `auto`; rows of files gone from the index go. Hidden folders
  (Rhymes' `.pshell`, phone backups' `.thumbnails`) are no songs;
  `music_folders` (default /Songs) makes the library; the other audio files are folded under "Other audio files" below Albums and Songs. Albums by album artist and album, else
  by album and folder; untagged files take their name as the title and the
  folder as the album. The app groups the same way (`data/Library.kt`) and
  uses the NAS's `albumId`. API in docs/nas.md › Music.
- **Covers**: the song's own picture (the thumbnail task extracts it), else a
  picture beside it (cover.jpg, folder.jpg, …), 256 or 1024 px webp. 404
  while it is being made (the app asks again a few times), 410 when there is
  none.
- **Own songs**: the Rhymes records `s:<folder>` with a mixdown (`mix.nas`,
  `/Lyrics/.pshell/<folder>/<Title>.flac`) are songs under "Own", grouped as
  an album per artist name; their words are the record's `timed` pairs (line,
  start), so they come timed without the Automerge text. The app reads the
  collection `rhymes` and writes nothing to it.

## The collection `music` (user scope)

| id | what | fields |
| --- | --- | --- |
| `p:<id>` | a playlist | `kind: "p"`, `name`, `songs` (NAS paths), `updated` (ms, the app's) |
| `f:<hash>` | a recognized song | `kind: "f"`, `title`, `artist`, `album`, `cover` (URL), `at` (ms), `where` (`phone` or the PC's host), `path` (the library's song or "") |

`<hash>` of a found song: the first 16 hex of sha1 of `"<title>\n<artist>"`
in lower case, the same on the PC (`adapters.found_id`) and the phone
(`Grouping.foundId`). On the PC `scripts/sync/adapters.py` `Music` writes
each playlist as `~/Music/Playlists/<name>.m3u8` with its songs below the NAS
mount (the desktop player opens it like any playlist file) and sends
song.json's song once (docs/sync.md › Music). The shell syncs `music` while
the plugin `music` or `song-detection` is on (`Sync.qml`). There is no
playlist UI on the desktop yet: a playlist is a file there.

## Playback (phone)

`play/PlaybackService.kt`: ExoPlayer in a `MediaLibraryService`, so the
shade, the lock screen, Bluetooth and Android Auto steer it; Auto browses
Albums, Playlists, Own and Offline (`Items`), and a song picked there plays
with its album or playlist around it. A song is its NAS path (the media id);
the address is made in the service: the copy on the phone when there is one,
else `/api/file` of the NAS with the token (OkHttp, range requests, so
seeking does not load the whole file). Songs follow each other in one
ExoPlayer playlist, which plays gapless where the format carries the
encoder delay (MP3 with LAME header, AAC, FLAC, Opus). The queue and where it
was are kept, so Bluetooth's play after the app was gone starts it again
(`onPlaybackResumption`). Covers for the notification come through the same
client.

## Offline

Albums, playlists and own albums can be kept on the phone (the button beside
Play/Shuffle). `data/OfflineSet.kt` works out which songs belong there now: a
kept playlist that changed on a PC brings its new songs and lets the old ones
go ("keeps itself up to date"), a song whose size or time changed on the NAS
is fetched again, nothing goes while the library is not loaded or a kept
playlist is unknown. `data/OfflineWork.kt` (WorkManager, with a network) runs
after every change and every 6 hours. Copies lie in `files/offline/songs/`,
an `.lrc` and the NAS's lyrics and wave beside them in `files/offline/meta/`.
Offline shows the space used, the space free and each kept thing.

## Lyrics

The order: an own song's `timed` pairs; a kept song's `.lrc` or kept answer;
else the NAS (`/api/music/lyrics`): the `.lrc` beside the song, else LRCLIB.
LRCLIB is asked on the NAS through `scripts/lyrics.py` itself (deployed into
the NAS's `files/`), so the tidying and scoring of the desktop are the same
code, the answer is kept for every device and the phone needs no second
implementation; the phone parses `.lrc` itself only for offline copies
(`data/Lrc.kt`, the same rules, tested against `lyrics.py`'s output). The
sung line is worked out from the player's position; a tap on a line seeks
there. For a PC's song that is not in the library the words come by title
and artist (`?title=&artist=`).

## Hand-over

- **Phone → PC**: "Play on" lists this phone, the linked PCs ("Continues at
  1:34") and the PCs pcore knows that are off ("Wake", pcore `/api/power`
  through `:lib:stream` Power). A PC gets `media playNas {path, start,
  list, paused}`; the shell (`core/phone/MediaTopic.qml`) plays the song
  through the NAS mount at that second with up to 400 songs of the phone's
  queue around it (`Music.open`), and the phone pauses. A PC without the NAS
  mounted says so.
- **PC → phone**: when a PC's own player plays a song below the NAS mount,
  its `media` topic carries the NAS path (`nas`); "This phone" calls `media
  handoff`, which answers the NAS path, the position, the queue (NAS paths)
  and its index and pauses the PC; the phone plays from there.
- **Mini player**: the phone's player while it plays (or holds a song), else
  a PC that plays (`on cogi`), steered through the `media` topic like the old
  app did; Now playing shows the PC's song with its wave and words when the
  NAS path is known. The PCs' topics are watched only while the app is in
  front.

## Recognize

The phone records 16 kHz mono from the microphone and sends it to the NAS
(`POST /api/music/recognize?pcm=16000`): first after 7 s, once more with
the last 12 s of up to 16 s while nothing matched. The NAS turns it into a
Shazam signature with `scripts/song_detect.py` (`identify`, the same code
the desktop uses for its own output) and looks for the song in the library.
On the NAS rather than in pcore: the pcore image is kept small (Python,
aiohttp, yt-dlp; it shares the Pi with Pi-hole) and has neither numpy nor
ffmpeg, the NAS container on the same Pi has both and holds the library for
"in your library", and both work while every PC is off. Found songs go to
the collection `music` (`f:`), the PCs' found songs (song.json) come from
there too; a found song in the library plays, one that is not shows its
words.

## Widgets (Glance)

- Player (4×1): cover, title, artist and the device it plays on, previous,
  play/pause, next – of what the mini player shows (the phone or a PC).
- Lyrics line (4×1): the sung line, updated as the line changes.
- Recognize (1×1): opens Recognize and starts listening.

## Code

- `data/`: `Library.kt` (songs, albums, artists, grouping, search, match),
  `Lrc.kt` (LRC, timed words, the sung line), `Handover.kt` (positions from
  anchors, the hand-over both ways), `OfflineSet.kt` (what belongs on the
  phone), `Offline.kt` (the copies), `OfflineWork.kt`, `Recognizer.kt`,
  `Nas.kt`, `Records.kt` (sync), `Repo.kt`.
- `play/`: `PlaybackService.kt` (session, Auto's tree), `Player.kt` (the
  controller as a flow).
- `ui/`: `Root.kt` (tabs, mini player, sheets), `LibraryScreen.kt`,
  `Detail.kt` (album, artist, playlist), `NowPlaying.kt` (now playing, wave,
  lyrics, queue, Play on), `Tabs.kt` (Recognize, Offline).
- `widget/Widgets.kt`.

Tests: `MusicTest.kt` (grouping and ids against the Python side, LRC and
timing, hand-over, offline set); `nas/server/tests/test_units.py` and
`test_server.py` (tag index, endpoints, recognize); `scripts/sync/test_music.py`
(the adapter against pcore). Checklist: docs/testing/music-app.md.

## Open

- music-session.json in sync `progress`, so the phone can go on where a PC
  that is off stopped.
- A playlist view in the desktop player (today a playlist is an `.m3u8`
  file there); the desktop player's library from the NAS index.
- Song recognition through a PC when the NAS is away.
- Spotify and an own smart shuffle (step 11, docs/mobile-apps.md).
