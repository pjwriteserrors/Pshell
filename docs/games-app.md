# Games (`mobile/apps/games`)

The feature app for the game library of every PC (`dev.pshell.games`, launcher name "Games"), native
Jetpack Compose after `docs/mockups/games-app.html` (all eight screens; English like the shell). Plan:
`docs/mobile-apps.md` › "15. Spiele" and "Reihenfolge" step 8. The desktop side: `docs/games.md`.

- Build: `cd mobile && timeout 900 ./build.sh :apps:games:assembleDebug --max-workers=2` →
  `mobile/apps/games/build/outputs/apk/debug/games-debug.apk`; tests
  `./build.sh :apps:games:testDebugUnitTest --max-workers=2` (the records, the live look and the lobby, stopping,
  the week's stats, the launch steps, store links, what is told, formats). Checklist:
  `docs/testing/games-app.md`.
- No sign-in of its own: the base app (`:lib:link` `CoreConnection`) says where core is, lends its
  device token and the palette, and links the PCs. Signed like `:core`.
- Shares `:lib:stream` with Remote (below).

## How it fits together

```
games.py list / session / export ──games/phone.json──▶ scripts/sync (adapter Games) ──▶ pcore sync `games` ──▶ app
                                                                                                           │
pcore /api/power (wake {login, stream}, command sunshine, pair) ◀── Play here: wake, Sunshine, PIN ────────┤
pcore /api/games/free, /api/games/wishes (gamedeals.py) ◀── Free, Wishlist, notifications, widgets ───────┤
phone daemon topic `games` (features/games.py) ◀── what runs, launch, the PC's own covers, the party ──────┘ PC on
Moonlight (ShortcutTrampoline, AppName "Desktop") ◀── `:lib:stream` hand-over
```

1. **The export** (`scripts/games.py export`, also written by `games.py list` and after every session
   of play): `~/.local/state/pshell/games/phone.json` = `{host, records}`:
   - `pc:<host>`: `{name, kind: pc|laptop, at, steam, partydeck, count}`;
   - `g:<host>:<game id>`: `{pc, id, name, kind, runner, appid, cover, hero, header, art, playtime
     (min), last, week (min), installed, coop, favorite, hidden, genres, sessions, guides}`.
   Pictures: `cover`/`hero`/`header` are the public addresses Steam's store gives for a game with a
   store app whose picture was not changed by hand (`IStoreBrowseService/GetItems` with assets: newer
   apps keep them in hashed folders, `store_item_assets/steam/apps/<appid>/<hash>/library_600x900.jpg`,
   so the old fixed names answer 404 for them; the 1x sizes, a cover ~60 KB). Kept a week per app in
   `~/.cache/pshell/games/public-art.json`; an app the store does not know gets none; while the store
   cannot be asked the old fixed names stand in (not kept). `games.py list` does not wait for the store:
   it writes with what is kept and a new export in the background asks. `art` lists the kinds the PC
   has of its own (custom art, SteamGridDB), which the phone fetches through the link (`games art`) and
   keeps in its files. A game without a public cover carries `thumb`: its own cover (else header,
   hero) as a 200×300 JPEG in base64 (≤ 20 000 characters, Pillow; kept in
   `~/.cache/pshell/games/thumbs/`), so its cover shows while the PC is off.
   `sessions`: the last 60 days (≤ 80) from `game-sessions.json` as `[from, to, via]`, `via` the phone a
   start was streamed to (`games.py streamed <id> <device>` keeps `[at, device]` in
   `game-streamed.json`, a session with such a mark from 10 min before its start counts as streamed).
   `guides`: what `game-guides.json` keeps for the game (≤ 8 tabs).
2. **The sync** (`scripts/sync/adapters.py` `Games`, collection `games`, user scope): every PC owns
   its own records (by the host in the export) and leaves the other PCs' alone; a game gone from the
   export goes. The phone only reads. It runs where `Sync.qml` lists `games` (plugin `games` on, and
   `nas` for the sync itself).
3. **The phone daemon** (`scripts/phone/pshell_phone/features/games.py`, topic `games`, plugin `games`):
   state `{running, since, sunshine, party, partydeck, lobby}` while somebody looks (`games.py running`
   every 5 s, `since` when each game started, `sunshine` whether Sunshine's port 47989 answers);
   actions `library {fresh?}` (the export, `games.py list` first when it is an hour old), `art {id, kind}`
   (`/blob/…`), `launch {id, stream?}` (`games.py launch`, answers `{via, gamemode}`), `running`,
   `stop {id}` (`games.py stop`, below), `sunshine {on}` (`remote.py sunshine start|stop`, answers `{running}`),
   `party {id}`, `party-join|leave {pad}`, `party-layout`, `party-rumble {pad}`, `party-start`,
   `party-close`, `party-stop`. The app merges a linked PC's own `library` answer over the sync's
   records of that PC, so a PC without the sync still shows.

## The screens

- **Library** (screen 1): the PCs with games as chips (monitor/laptop), *Continue* with the game played
  last (Play opens the play sheet), filters All · n, Recent (30 days), Co-op (Steam's store says how it
  is played together), Steam, Other; the covers three a row with the play time and *RUNNING* for what
  runs on that PC. A cover takes the first of its ways that loads (`Pictures.cover`): Steam's address,
  the PC's own (fetched through the link once one failed or there is no address), the record's
  `thumb`, the header; else the name on colours of its own. The hero likewise (`Pictures.hero`). Search by the magnifier. Pull to refresh asks the linked PCs again (`fresh`).
- **Game** (screen 2): the hero with name, how it starts and the PC; *Play here* and *On PC*; played,
  this week (from the sessions), last; *Party* (co-op online/LAN and PartyDeck on the PC) and *Guides*
  (the kept tabs, opened in the phone's browser); the sessions with where they were played. The menu:
  the store page, refresh.
- **Stop** (`docs/mockups/games-stop.html`): while the game runs on its PC the Game screen shows *Play
  here* (back into the stream) and a red *Stop* instead of *On PC*, and the line "Running on <pc> for
  1 h 28 · Sunshine on". Stop opens *Stop on <pc>*: *Close <game> and Sunshine*, *Close only <game>*,
  *Stop only Sunshine* (without Sunshine running only *Close <game>*), Cancel; done, a line says what
  happened ("closed", "force-closed", "did not close", "Sunshine stopped"). *Play* on the Library's
  Continue card opens the game's page under the play sheet, so coming back from Moonlight lands on Stop.
  `games.py stop <id>` (`scripts/games_stop.py`): the game's processes as `running` finds them – Steam's
  reaper of its AppId and all below it, or a games.py watcher's tree and session (the watcher itself
  spared, it keeps its session) – never anything else (a pid counts only with the start time it had);
  its niri windows closed (pid, `steam_app_<id>`, a program's name, a gamescope above it), 10 s to end,
  then SIGTERM to what is left, SIGKILL after 3 s. Answers `{running, since, closed, ended, terminated,
  killed, left, kept}`; a Steam game's session `[since, now]` is kept there (the shell's own record of
  it merges into the same one). Game mode ends by itself with the game's windows and processes.
- **Play here** (screen 3, `PlaySheet`, steps `Launch`): the PC awake (pcore `wake {login, stream}`
  when it sleeps, then waited for until the base app's link is up) → the game started there (`games
  launch {stream: true}`; game mode comes on by itself with the game's window, `games_guard.py`) →
  Sunshine (started by the wake ticket, else `command sunshine`) → Moonlight with the PC's host and
  `AppName "Desktop"` (the game is on the desktop). Not paired yet: the PIN Moonlight shows (pcore `pair`)
  or *Paired* when it was paired already (Remote or Moonlight itself). *On PC* stops after the start.
  Without Moonlight: *Install Moonlight*.
  Without the link (the PC signed in, its phone daemon not up yet) the start goes through pcore:
  `command {action: game, game, stream}` to the PC's shell, then pcore's power look is asked until
  its `games` has the game (or `game_error` says why not), up to 2 min (`Repo.startThroughCore`);
  the PC counts as awake once it is linked or signed in. The desktop's library plays another PC's
  games the same way (docs/games.md "Another PC's games").
- **Stats** (screen 4): today and the week (Monday to Sunday, every PC's sessions), a bar a day (today
  amber), most played; the chip turns to last week.
- **Free** (screen 5): pcore's free games now (Get opens the store) and coming; the bell switches the
  notifications of new ones.
- **Wishlist** (screen 6): on sale (discount, *lowest so far*, *target reached*, the price and the old
  one) and watching (the target or the store). *+* takes a store link; a store page shared to the app
  (*Add to wishlist* in the share sheet: Steam, GOG, Epic) is added the same way. A wish: store page,
  target price (`PATCH /api/games/wishes/<id> {target}`), remove.
- **Party** (screen 7): the lobby on the PC (`games party`): the screen as the layout splits it (a tap
  turns the layout), the controllers that are on – one joins with A at the PC or a tap here, leaves with
  B or a tap – and *Start on <PC>* (`party.py launch` with the lobby's plan, every player on the
  focused screen). Leaving the page closes the lobby.
- **Widgets** (screen 8): *This week* (total and bars), *Continue* (the cover of the game played last,
  play opens the play sheet), *Free now*, *On sale*.

## Notifications

The phone is told nothing of pcore's `free_game`/`game_sale` events (those go to the shells), so the
app looks itself every hour (WorkManager `games-refresh`): a game free now that was not told yet, a
wish whose discount rose since it was told, a wish that reached its target – once each, the first run
silent. A tap opens the store page.

## `:lib:stream`

`mobile/lib/stream`: `PowerPc` and `Power` (pcore's `/api/power`: looks, wake, commands, pairing),
`Stream` (Remote's `prepare()`; for Games `wake(stream, ready)` and `startSunshine()`; the pairing
remembered per app; `connect(app)` → the trampoline with the host Sunshine names), `Moonlight` (the
`ShortcutTrampoline` intent with `UUID`/`Name`/`AppName`/`HDR`, `/serverinfo`), `StepRow` and `PairRow`.
Remote uses it unchanged in behaviour; its tests moved to `lib/stream/src/test`.

## Not yet

- The phone as a controller (a separate later app, plan step 12).
- Proton per game, shelves and achievements on the phone.
- The party on more than one screen and names per player from the phone.
