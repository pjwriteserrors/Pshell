# Working on this checkout

This directory is the user's **running shell**. They keep using it (watching
videos, music, games) while agents work, so nothing an agent does may tear it
down unasked.

## The live shell does not reload by itself

`core/Ipc.qml` turns `Quickshell.watchFiles` off on every load: saving a file
here no longer reloads the shell. New code reaches the user only through

    quickshell ipc -c shell call shell reload

Do **not** run that on your own. When your work is done and tested, tell the
user it is ready and that they can reload (the command above, or ask you to)
when it suits them, e.g. after the video. `PSHELL_AUTORELOAD=1` in the
shell's environment, or `shell autoReload true`, brings the old behaviour back
for one session.

Daemons under `scripts/` that the shell started keep running their old code
too; restarting one (e.g. the streams daemon) stops what it serves. Same rule:
ask first.

## Test without the live shell

Quality comes from testing the real thing, just not in the user's session:

1. Work in a copy, not here: `rsync -a --exclude .git --exclude mobile
   ~/.config/quickshell/shell/ ~/.cache/pshell-worktrees/<feature>/` (or a git
   worktree). Refresh the copy from here first, other agents change this
   checkout all the time.
2. Run it in a nested niri with its own XDG dirs and a copy of the real state,
   e.g. `~/.cache/pshell-worktrees/streams-test/rnest.sh` (template for other
   features: fake `mpv`/`xdg-open`, plugins that touch hardware switched off,
   `STREAMS_TEST_MUTE`, orphan helpers killed at the end).
   **The test shell needs its own `HOME`** (and `XDG_CONFIG_HOME`,
   `XDG_STATE_HOME`, `XDG_DATA_HOME`, `XDG_CACHE_HOME`, `THEME_STATE_DIR`,
   `NIRI_CONFIG_FILE` below it) with *copies* (`cp -rL`) of `~/.config/niri`
   and whatever state it needs. Its own state dir alone is not enough:
   niri-settings, keybinds, Studio and the cursor theme write to
   `$HOME/.config/niri`, and a test shell with fresh state "adopts" the real
   config again – on 2026-12-01 that emptied the user's real `config.kdl`
   and `settings.kdl`. Template: `~/.cache/pshell-worktrees/hp5mp-test/rnest.sh`.
   Check `~/.config/niri` is unchanged afterwards.
3. Copy the finished files back here. That alone changes nothing the user
   sees until they reload.
4. Never `quickshell kill`, `pkill quickshell` or restart the user's
   `quickshell -c shell`. Use `-p <your copy>` for every ipc/kill of a test
   shell.

`$HOME` may point elsewhere in agent sessions: `export HOME=/home/lu` before
`quickshell`, `git` and the repo scripts.

## Every feature is part of the whole

The shell is meant to be one ecosystem, not a pile of separate features. With
every feature, look for where it connects to the rest:

- other shell features (search/launcher, notifications, calendar, tasks,
  files, music, devices, …): what it can offer them and use from them;
- pshell-core (`pcore/`, `docs/core.md`): whether its data or actions belong
  on the server so the phone, the web UI and other devices reach them too;
- the phone (`mobile/`, `docs/mobile-apps.md`): the base app netcore and the
  feature apps under `mobile/apps/`.

A feature is coupled to the other features of the shell, the server **and**
the phone. Reuse existing services and data instead of building a parallel
island, and wire up the obvious links as part of the feature, not as a later
extra.

### One home per feature

Every feature lives in exactly one place (one app on the phone, one view in
the shell); others show at most a link to it. Before building a feature, look
for anything similar that already exists anywhere (other apps, netcore, the
shell). If something does, do not build a second copy: propose to the user
where the feature belongs best, and whether to merge or move.

This works both ways: a new feature can be the better home for something that
already lives elsewhere. Example: when a documents app is built, propose to
move the receipts out of Expenses into it (Expenses then links to them),
the same way Kitchen's receipts were folded into Expenses. Say what would
move, from where, and what stays behind as a link, and let the user decide
before moving it.

## After changing a feature: the phone app too

With every feature, new or changed, decide whether it belongs on the phone
at all, and if so where: into an existing app (`mobile/apps/…` or netcore),
or whether it is big enough to become an app of its own with its own
features and widgets. Say which, and why, and add it to the plan
(`docs/mobile-apps.md`).

When a feature is changed, change its phone app with it in the same piece of
work (the app under `mobile/apps/` that covers it, or netcore), then build it
(`cd mobile && ./build.sh :apps:<app>:assembleDebug --max-workers=2`, never an
unbounded build). The build puts the APK into pcore's app store by itself
(`scripts/apps/publish.py`), and netcore installs/updates it on the phone
from there. Check that the build printed `… published` (not "already there"
or an error) and tell the user the new build number. Do **not** send APKs
to the phone (`phonectl … files send`) any more; the user wants the app
store only (2026-12-14). New UI on the phone still needs
an HTML mockup the user approved first.
