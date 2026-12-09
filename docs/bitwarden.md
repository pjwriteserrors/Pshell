# Bitwarden

The vault (self-hosted Vaultwarden or bitwarden.com) in the shell: unlocked
with a finger, searched in the launcher, offered at login fields in the
browser. **Pshell only reads the vault.** Adding, editing, moving or deleting
entries stays in Bitwarden's own apps.

| Plugin | What |
| --- | --- |
| `bitwarden` | the daemon, unlocking, `>pw` in the launcher, Settings › Bitwarden |
| `browser-vault` | the list at login fields, defaults of sites (needs `browser-link`) |

## Setting it up

```
sudo pacman -S rbw
scripts/ipc.sh plugins enable bitwarden
scripts/ipc.sh plugins enable browser-vault      # with the browser extension 2.2+
```

Settings › Bitwarden: server and e-mail, Save, Sign in (the master password
in the shell's prompt). Save sets rbw's `base_url`, `email`, `pinentry`
(scripts/bitwarden/pinentry.py) and `lock_timeout`.

## How it is built

```
shell (services/Bitwarden.qml) ──vault.sock──> scripts/bitwarden/vault.py ──> rbw ──> rbw-agent ──> server
                                                     ^                                   │
                                                     └──── scripts/bitwarden/pinentry.py <┘  (master password)
```

- **vault.py** is a daemon of its own (`setsid`, `keyctl session -`): a reload
  of the shell keeps it and what it keeps. It ends ten minutes after the last
  shell went.
- **Read only**: every rbw call goes through `rbw()`, which takes `unlock`,
  `unlocked`, `lock`, `sync`, `login`, `list`, `get`, `code`, `stop-agent` and
  `config show/set` for four keys; anything else is refused before rbw starts.
  `sync` only downloads.
- **The master password**: typed once (after a login or a reboot), it is kept
  in a kernel key of the daemon's own session keyring, permissions possessor
  only: no other process of the user can read it, it never reaches the disk
  and it goes with the daemon. With fingerprint on, rbw's next unlock asks
  vault.py through pinentry.py; vault.py runs `fprintd-verify` itself (three
  tries) and only after a match hands the key to rbw. Without a reader or with
  fingerprint off nothing is kept and the password is asked each time. A
  wrong password drops what was kept; Forget in the settings does too.
- **rbw in a terminal** asks the shell the same way. Without a shell
  pinentry.py hands over to the system's pinentry.
- **Locking**: rbw's `lock_timeout` (Lock after), with the screen and before a
  suspend (Lock with the screen).
- **Clipboard**: `wl-copy --sensitive` (the history and the phone leave it
  out), cleared after the set time if it still holds the secret. Nothing of the
  vault goes through a command line.

`bitwarden.json` in the state dir: `finger`, `lockMinutes`, `lockWithScreen`,
`clearSeconds`, `autofill`, `defaults` (`host[:port]` → entry id). It holds no
secret.

## Launcher

`>pw` (`>bw`, `>vault`): name, user name, folder and addresses are searched.
Enter copies the password, Ctrl+U the user name, Ctrl+O the code, Ctrl+Enter
types the password into the window below. Locked, the launcher steps aside for
the prompt and comes back with the search.

## In the browser

`content/vault.js` (every frame) and `background/vault.js`:

- A login field with the focus (a password field, the user name before it, or
  a lone user name of a two-step login; not sign-up forms with
  `new-password`) asks the shell. The list shows under the field in a closed
  shadow root; ↑/↓ and Enter work while it is open. Locked, it offers to
  unlock and comes back with the entries.
- The entries are matched against the frame's own address (`sender.url`) as
  Bitwarden does: base domain by default, host, starts with, exact, regex,
  never (`*.localhost` has the base domain `localhost`). An `http:` page only
  gets entries whose address is `http:`.
- A pick: vault.py checks again that the entry belongs to that address, the
  extension checks that the frame still has that origin, the page script
  checks `location.origin`; then user name and password are filled. A pick
  submits nothing.
- The star of an entry makes it the default of the site (host and port).
  A page of that site with a login form gets it filled in as it loads (top
  frame only, empty fields only, without moving the focus); locked, once
  unlocked. Settings › Bitwarden lists the defaults.
- **A default is sent right away** (`content/vault.js` runs at
  `document_start`): a `method=post` form to an `https:` or same-origin
  address is submitted as soon as the parser is past it, while the rest of
  the page still loads; any other form once `DOMContentLoaded` ran (its
  scripts are in), by its submit button. Not with a captcha, an empty
  required field or values the user changed, and once per page at most.
  Failed: the same login of that site back in the tab within a minute, the
  same login still there 8 s later, or an HTTP error / network error as the
  answer (`webRequest`). The tab then sends nothing to that site for two
  minutes; an error answer is replaced by the login page, otherwise the page
  with the site's message just loads.
- Private windows: nothing.

Protocol: see the head of `background/vault.js` and `scripts/bitwarden/vault.py`.
