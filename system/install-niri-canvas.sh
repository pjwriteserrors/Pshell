#!/usr/bin/env bash
# The niri-canvas fork (docs/niri-canvas.md): niri v26.04 plus
# system/niri-canvas/niri-canvas.patch, built here and started by niri.service
# from the next login on. /usr/bin/niri (the package) stays as it is.
#   system/install-niri-canvas.sh            build and install (again, e.g. after a pull)
#   system/install-niri-canvas.sh --remove   back to the package's niri at the next login
# Source: $NIRI_CANVAS_SRC (default ~/src/niri-canvas), cloned when missing.
set -euo pipefail
repo="$(cd -- "$(dirname -- "${BASH_SOURCE[0]}")/.." && pwd)"
patch="$repo/system/niri-canvas/niri-canvas.patch"
src="${NIRI_CANVAS_SRC:-$HOME/src/niri-canvas}"
tag=v26.04
bin="$HOME/.local/bin/niri"
share="$HOME/.local/share/niri-canvas"
dropin="$HOME/.config/systemd/user/niri.service.d/canvas.conf"
binds="$HOME/.config/niri/keybinds.kdl"

[[ $(id -u) != 0 ]] || { echo "run as your user, not with sudo" >&2; exit 1; }

if [[ "${1:-}" == "--remove" ]]; then
	rm -f "$dropin"
	# upstream niri refuses the whole config with a canvas action in it
	[[ -f "$binds" ]] && sed -i '/{ *toggle-canvas; *}/d' "$(readlink -f "$binds")"
	systemctl --user daemon-reload
	echo "removed: the package's niri starts at the next login ($bin stays, delete it if you like)"
	exit 0
fi

# what building niri needs; the libraries are there when the niri package is
need=(rust clang pkgconf git cairo glib2 libdisplay-info libinput pipewire libxkbcommon mesa pango seatd wayland)
missing=$(pacman -T "${need[@]}" || true)
if [[ -n "$missing" ]]; then
	echo "installing: $missing"
	# shellcheck disable=SC2086
	sudo pacman -S --needed $missing
fi

# the source: niri $tag with the patch
if [[ ! -d "$src/.git" ]]; then
	git clone --depth 1 --branch "$tag" https://github.com/YaLTeR/niri.git "$src"
fi
cd "$src"
if git apply --reverse --check "$patch" 2>/dev/null; then
	echo "source has the patch already"
else
	if [[ -n "$(git status --porcelain --untracked-files=no)" ]]; then
		echo "$src has other changes; commit or stash them, or set NIRI_CANVAS_SRC" >&2
		exit 1
	fi
	git fetch --depth 1 origin tag "$tag" 2>/dev/null || true
	git checkout -q "$tag"
	git apply "$patch"
	echo "patch applied"
fi

# capped: the build must never squeeze the running session
echo "building (a few minutes) …"
systemd-run --user --scope --quiet -p MemoryMax=6G -p CPUWeight=20 \
	nice -n 19 cargo build --release --locked -j 4
"$src/target/release/niri" validate -c "$HOME/.config/niri/config.kdl"

install -Dm755 "$src/target/release/niri" "$bin.new"
mv -f "$bin.new" "$bin"
install -Dm755 "$repo/system/niri-canvas/add-binds.py" "$share/add-binds.py"

# niri.service starts the fork, and what it starts finds the fork's CLI first
path=$(systemctl --user show-environment | sed -n 's/^PATH=//p')
[[ ":$path:" == *":$HOME/.local/bin:"* ]] || path="$HOME/.local/bin:$path"
mkdir -p "$(dirname "$dropin")"
cat > "$dropin" <<CONF
# niri-canvas fork ($src) instead of /usr/bin/niri; written by
# system/install-niri-canvas.sh, taken out again with its --remove.
[Service]
# Mod+Z = toggle-canvas, written only now: upstream niri rejects it
ExecStartPre=-/usr/bin/python3 $share/add-binds.py
ExecStart=
ExecStart=$bin --session
# what niri starts (the shell, its \`niri msg\`) finds the fork's CLI first
Environment=PATH=$path
CONF
systemctl --user daemon-reload
echo "done: $("$bin" --version). Log out and in again to start it."
