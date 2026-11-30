#!/usr/bin/env bash
# Sets Pshell up on this machine, packages included.
#
#   ./install.sh --host <profile> [--base laptop|pc] [--import <export.tar.gz>]
#                [--optional] [--no-deps] [--no-rules] [--yes] [--dry-run]
#
#   --host       the host profile (hosts/<profile>.json); a new name is copied
#                from --base, without the other machine's outputs and RGB
#   --import     state of the old machine (scripts/setup.py export there);
#                paths of the old home are rewritten to this one
#   --optional   also the packages only some features use (chromium, wine, …)
#   --no-deps    skip pacman and the AUR
#   --no-rules   skip /etc/udev/rules.d/70-pshell-devices.rules
#
# Order: import (so the plugins switched on there count), packages, udev
# rules, dotfiles and services, doctor.
set -euo pipefail

root="$(dirname -- "$(readlink -f -- "$0")")"
setup=(python3 "$root/scripts/setup.py")

host="" base="" import="" optional=() deps=1 rules=1 yes=() dry=()
while (($#)); do
	case "$1" in
		--host) host="$2"; shift ;;
		--base) base="$2"; shift ;;
		--import) import="$2"; shift ;;
		--optional) optional=(--optional) ;;
		--no-deps) deps=0 ;;
		--no-rules) rules=0 ;;
		--yes) yes=(--yes) ;;
		--dry-run) dry=(--dry-run) ;;
		-h|--help) sed -n '2,16p' "$0"; exit 0 ;;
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

if [[ -n "$import" ]]; then
	step "state of the old machine"
	"${setup[@]}" import "$import" "${dry[@]}"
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

if ((deps)); then
	step "packages"
	"${setup[@]}" deps "${optional[@]}" "${yes[@]}" "${dry[@]}"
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

cat <<EOF

By hand (docs/migration.md):
  - ~/.config/niri/config.kdl: include "pshell.kdl", outputs of this machine's screens
  - fingerprint logins: python3 $root/scripts/keyring_unlock.py enroll
  - log out and in once (udev rules, ydotoold, environment.d)
EOF
