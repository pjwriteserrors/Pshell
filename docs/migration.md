# Moving Pshell to another machine

Cloning and starting is not enough: the shell needs ~100 Arch packages,
udev rules for its devices, a host profile and the state of the old
machine. `install.sh` does all of that; this page is what it cannot do.

## The short way: over ssh

On the old machine: `sudo systemctl start sshd` (and close Floorp). On the
new one:

```
git clone -b <branch> <user>@<old-machine>:.config/quickshell/shell ~/.config/quickshell/shell
git -C ~/.config/quickshell/shell remote set-url origin https://github.com/pjwriteserrors/Pshell
~/.config/quickshell/shell/install.sh --host <profile> --from <user>@<old-machine>
```

`--from` (`setup.py pull`) packs the state there like `export` does, unpacks
it here like `import` and copies the files of `system/pull` by rsync: the
wallpaper library of the profile, `~/todo`, `~/Obsidian`, `~/Music`,
`~/Prints`, `~/Documents`, `~/Pictures/Screenshots`, niri's `config.kdl` with
`settings.kdl`, `keybinds.kdl`, `display-profile.kdl`, Floorp (`~/.floorp`,
skipped while it runs there), `~/.ssh`, git, fonts, the Android debug key.
The VPN connection `pshell-vpn` (scripts/phone/vpn-join) comes along too
when the old machine has the same hostname (this one replaces it: the
WireGuard key is its identity in wg-easy); reading it there asks for the
sudo password of the old machine, which also switches it off there
(autoconnect no): two machines with one key push each other out of the
tunnel. Another machine gets its own client in wg-easy and `vpn-join`.
A file that is here already is kept as `<name>.pre-pshell-<date>` (niri's
default `config.kdl` for one). One password prompt for all of it. Then
`sudo systemctl stop sshd` on the old machine again.

Use `--from` only on the first run; afterwards `install.sh --host <profile>`
alone (or `setup.py pull … --files-only` for what was skipped).

Tracked time on the old machine after that: stop the timer there, then here
`scripts/qtrack/merge.py <user>@<old-machine> [--dry-run]`. It adds the
sessions, checks and Teamwork bookings that are missing here, keeps the
newer version of a session changed on both sides and can run again any time.
An entry deleted here but still there comes back.

## On the old machine

```
python3 ~/.config/quickshell/shell/scripts/setup.py export ~/pshell-state.tar.gz
```

It packs (relative to `$HOME`):

| What | Where |
| --- | --- |
| everything the shell keeps: plugin switches, launcher, notes, mail, WhatsApp session, phone and watch pairings, NAS/core tokens, Files, PDF, … | `~/.local/state/pshell` |
| theme, wallpaper, combinations | `~/.local/state/quickshell-theme` |
| time tracking | `~/.local/state/qtrack` |
| SSH manager | `~/.local/state/quickshell-ssh-manager` |
| launcher commands | `~/.config/pshell` |
| PDF signing certificate | `~/.local/share/pshell/pdf-cert.p12` |
| GNOME keyring: every password the shell stores (NAS, mail, Baikal, Twitch/YouTube, VirusTotal, wallhaven, SteamGridDB, vaults) | `~/.local/share/keyrings` |

Not packed, made again on the new machine: caches, the venvs and models in
`~/.local/share/pshell` (whisper, upscaling, `*-venv`), `keyring.cred`
(sealed by this machine's TPM), logs.

The tarball holds the keyring: copy it over directly and delete it afterwards.

**Your own files** are not in it. Move them yourself if the home is not
moved as a whole:

- the wallpaper library (`wallpapers` in the host profile: laptop
  `~/Pictures/Wallpapers`, PC `~/Scripts/themes/color_themes`)
- `~/todo` (Tasks.md and notes), `~/Obsidian`, `~/Music`, `~/Prints`
- `~/.config/niri/config.kdl` (outputs, input, own binds)
- the Floorp profile (`~/.config/floorp`, plus the `~/.floorp` link)
- `~/.android/debug.keystore`: without it a phone app built on the new
  machine does not install over the one on the phone

## On the new machine

```
sudo hostnamectl hostname <name>        # if /etc/hostname is missing
git clone https://github.com/pjwriteserrors/Pshell ~/.config/quickshell/shell
cd ~/.config/quickshell/shell
./install.sh --host <profile> --import ~/pshell-state.tar.gz
```

- `--host laptop|pc` takes the existing profile. A new machine gets its own:
  `--host <name> --base laptop` copies the laptop's profile without
  `primaryOutput` and `lighting` (those belong to the other hardware).
  Commit `hosts/<name>.json` and `hosts/machines.json` afterwards.
- `--import` unpacks the export and rewrites the old home's paths in it
  (`/home/philippjung` → `/home/lu`, whole path components only). A folder
  that already exists is kept as `<name>.pre-pshell-<date>` (only with
  `--force`; without it the import stops). The imported keyring opens
  with the **old machine's login password**.
- `--optional` also installs what only some features use (chromium, wine,
  libreoffice, ollama, sunshine, …); `--dry-run` shows everything first.

What it does, in this order:

1. `setup.py import` – the old state (see above)
2. `system/base.sh pacman` – `/etc/pacman.conf`: Color, ParallelDownloads,
   ILoveCandy, `[multilib]` (the old file stays as `pacman.conf.pre-pshell`),
   then `pacman -Syu`; makepkg builds with every core
3. `setup.py deps` – the packages of `system/packages` for the plugins that
   are on (`pacman -T` skips what is there in any form, e.g. `quickshell-git`);
   AUR through yay or paru, yay-bin is built when neither exists
4. `system/base.sh finish` – zram as big as the RAM, NetworkManager (not
   when systemd-networkd or iwd runs the network), bluetooth, fstrim,
   timesyncd, power-profiles-daemon, SDDM when no login manager is set,
   zsh as login shell, the XDG user folders
5. `setup.py rules` – `/etc/udev/rules.d/70-pshell-devices.rules`:
   `/dev/uinput`, keyboards and mice, Logitech HID++, SteelSeries, 8BitDo,
   Sennheiser, EVO4, each only when its plugin is on
6. `setup.py install` – maps the hostname, links `dotfiles/manifest`
   (also `~/.zshrc`, `~/.config/nano/nanorc`, `~/.config/kitty/kitty.conf`;
   zshrc and kitty only when they do not exist yet), enables
   `keyring-unlock`, `ydotoold`, `pshell-phone`
7. `setup.py doctor`
8. `setup.py theme` – in the session: the current theme applied with every
   hook (oomox GTK theme and Papirus-Wal, kitty, sddm, …), the Pshell
   cursors drawn and worn, `oomox-wal` and `Papirus-Wal` picked while GNOME's
   defaults are still set (dconf does not come along)

`--no-system` skips 2 and 4, the system packages (zsh, oh-my-zsh, starship,
eza, nano-syntax-highlighting, FiraCode, btop, zram-generator …) and those
three dotfiles.

Keys and tokens of the shell (`QTRACK_TEAMWORK_API_KEY` …) go into
`~/.config/zsh/secrets.zsh`, which the zshrc reads and `export` packs; the
zshrc itself is in the public repository.

## By hand afterwards

- `~/.config/niri/config.kdl`: `include "pshell.kdl"`, the outputs of this
  machine's screens. `primaryOutput` in the host profile names the screen
  popups open on (the first screen when it is unset).
- Log out and in once: udev rules, `ydotoold`, `environment.d`.
- Fingerprint login without a keyring prompt:
  `python3 scripts/keyring_unlock.py enroll`. The old `keyring.cred` only
  opens with the old machine's TPM; `doctor` says so.
- Root parts the pages set up themselves when they are opened: fingerprint
  (PAM), Bluetooth adapter (polkit rule), HP camera / webcam
  (`/etc/modprobe.d`), headset. Also `system/install-sddm-theme.sh`,
  `install-remote-login.sh`, `install-phone-sudo.sh` if wanted.
- `setup.py doctor` until it says `all good`.

## What is tied to a machine

| What | Why | Fix |
| --- | --- | --- |
| `hosts/machines.json` | maps `/etc/hostname` to a profile | `--host` |
| `primaryOutput`, `lighting` | connector names and RGB devices of that hardware | new profile via `--base` drops them |
| `keyring.cred` | TPM-sealed (systemd-creds) | `keyring_unlock.py enroll` |
| device access | the Logitech rule came from Solaar, EVO4's was made by hand | `setup.py rules` |
| `ydotoold.service` | was only in `~/.config/systemd/user` | now in `dotfiles/manifest` |
| absolute paths in state | Files, PDF, shelf, places, … keep full paths | `setup.py rehome --from /home/<old>` |
| absolute paths in the browser | Floorp's `prefs.js` (Floorp OS binaries, last download folder), `downloads.json`, the native-messaging manifests; an old Floorp OS path makes Floorp hang a minute after start | same `rehome`, with Floorp closed (otherwise it leaves the profile alone) |
| phone/watch/WhatsApp pairings | keys live in the state | come along with `export`; the phone sees the same certificate |
| pshell-core / NAS device | the token names the old device (`cogi`, `iseeu`) | same token keeps working; a new machine can be minted its own (docs/nas.md) |
| home network | NAS, core and Baikal default to `192.168.178.22` | addresses in the NAS settings when the server moves |
