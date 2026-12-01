#!/usr/bin/env bash
# Sets Pshell up on this machine, packages included.
#
#   ./install.sh --host <profile> [--base laptop|pc]
#                [--from <user@old-machine> | --import <export.tar.gz>] [--force]
#                [--optional] [--no-system] [--no-deps] [--no-rules] [--yes] [--dry-run]
#
#   --host       the host profile (hosts/<profile>.json); a new name is copied
#                from --base, without the other machine's outputs and RGB
#   --from       copy everything over ssh from the old machine: the shell's
#                state and the files of system/pull (wallpapers, todo, niri
#                config, Floorp, ~/.ssh, …); paths of the old home are
#                rewritten to this one; the VPN connection pshell-vpn too
#                when the old machine had this hostname
#   --import     the same for the state only, from scripts/setup.py export
#   --force      take the old state although there is some here already
#                (kept as <folder>.pre-pshell-<date>)
#   --optional   also the packages only some features use (chromium, wine, …)
#   --no-system  leave the system alone: pacman.conf, multilib, makepkg, zram,
#                services, zsh and its plugins, nano, kitty (system/base.sh)
#   --no-deps    skip pacman and the AUR
#   --no-rules   skip /etc/udev/rules.d/70-pshell-devices.rules
#
# Order: --from/--import (so the plugins switched on there count), pacman.conf,
# packages, system services and login shell, udev rules, dotfiles and
# services, doctor, the theme (generated: GTK, icons, cursors).
set -euo pipefail

root="$(dirname -- "$(readlink -f -- "$0")")"
setup=(python3 "$root/scripts/setup.py")

deps_failed=0 host="" base="" import="" from="" force=() optional=() system=1 deps=1 rules=1 yes=() dry=()
while (($#)); do
	case "$1" in
		--host) host="$2"; shift ;;
		--base) base="$2"; shift ;;
		--import) import="$2"; shift ;;
		--from) from="$2"; shift ;;
		--force) force=(--force) ;;
		--optional) optional=(--optional) ;;
		--no-system) system=0 ;;
		--no-deps) deps=0 ;;
		--no-rules) rules=0 ;;
		--yes) yes=(--yes) ;;
		--dry-run) dry=(--dry-run) ;;
		-h|--help) sed -n '2,28p' "$0"; exit 0 ;;
		*) echo "unknown option $1" >&2; exit 2 ;;
	esac
	shift
done

step() { printf '\n\033[1m== %s\033[0m\n' "$*"; }

if ! command -v python3 >/dev/null; then
	command -v pacman >/dev/null || { echo "python3 is missing" >&2; exit 1; }
	sudo pacman -S --needed python
fi

if [[ ! -e /etc/hostname ]]; then
	echo "/etc/hostname is missing; the shell maps machines by it: sudo hostnamectl hostname <name>" >&2
	exit 1
fi

# a new profile has to exist before deps and rules ask it which plugins are on
if [[ -n "$host" && -n "$base" && ! -e "$root/hosts/$host.json" && ${#dry[@]} -eq 0 ]]; then
	cp -- "$root/hosts/$base.json" "$root/hosts/$host.json"
	python3 - "$root/hosts/$host.json" <<'EOF'
import json, sys
path = sys.argv[1]
data = json.load(open(path))
for key in ("primaryOutput", "lighting"):
    data.pop(key, None)
open(path, "w").write(json.dumps(data, indent="\t") + "\n")
EOF
	echo "new profile hosts/$host.json from $base"
fi
if [[ -n "$host" ]]; then
	export PSHELL_HOST="$host"
fi
((system)) || export PSHELL_NO_SYSTEM=1

if [[ -n "$from" && -n "$import" ]]; then
	echo "--from or --import, not both" >&2
	exit 2
fi
if [[ -n "$from" ]]; then
	step "files and state from $from"
	if ! command -v ssh >/dev/null || ! command -v rsync >/dev/null; then
		sudo pacman -S --needed openssh rsync
	fi
	"${setup[@]}" pull "$from" "${force[@]}" "${dry[@]}"
elif [[ -n "$import" ]]; then
	step "state of the old machine"
	"${setup[@]}" import "$import" "${force[@]}" "${dry[@]}"
fi

if ((system)); then
	step "pacman"
	bash "$root/system/base.sh" pacman "${dry[@]}"
fi

if ((deps)); then
	step "packages"
	nosystem=()
	((system)) || nosystem=(--no-system)
	# one AUR package that does not build must not keep the rest of the
	# machine from being set up; doctor names what is still missing
	if ! "${setup[@]}" deps "${optional[@]}" "${nosystem[@]}" "${yes[@]}" "${dry[@]}"; then
		deps_failed=1
		echo "  some packages did not install (above); going on, install.sh again retries them" >&2
	fi
fi

if ((system)); then
	step "system"
	bash "$root/system/base.sh" finish "${dry[@]}"
fi

if ((rules)); then
	step "device access (udev)"
	"${setup[@]}" rules "${dry[@]}"
fi

step "dotfiles, services"
args=(install "${dry[@]}")
[[ -n "$host" ]] && args+=(--host "$host")
[[ -n "$base" ]] && args+=(--base "$base")
"${setup[@]}" "${args[@]}" || true

step "theme: colours, GTK, icons, cursors"
"${setup[@]}" theme "${dry[@]}" || true

((deps_failed)) && printf '\n\033[1mpackages missing: see "== packages" above, run install.sh again\033[0m\n'
cat <<EOF

By hand (docs/migration.md):
  - ~/.config/niri/config.kdl: include "pshell.kdl", outputs of this machine's screens
  - fingerprint logins: python3 $root/scripts/keyring_unlock.py enroll
  - keys and tokens for the shell: ~/.config/zsh/secrets.zsh (never into ~/.zshrc)
  - log out and in once (udev rules, ydotoold, environment.d, zsh)
EOF
((!deps_failed))
