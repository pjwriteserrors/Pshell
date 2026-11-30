#!/usr/bin/env bash
# The system around the shell, as on the laptop. Run by install.sh as the
# user; asks for sudo itself. Every step only changes what is not set yet,
# so running it again does nothing.
#
#   base.sh pacman    before the packages: pacman.conf (colour, parallel
#                     downloads, multilib), makepkg uses every core
#   base.sh finish    after the packages: zram, services, zsh as login
#                     shell, the XDG user folders
#   --dry-run         only show
set -euo pipefail

phase="${1:-}"
dry=0
[[ "${2:-}" == --dry-run || "${1:-}" == --dry-run ]] && dry=1

say() { printf '  %s\n' "$*"; }
run() { if ((dry)); then say "would: $*"; else "$@"; fi; }

pacman_conf() {
	local conf="${PACMAN_CONF:-/etc/pacman.conf}" changed=0 tmp
	tmp="$(mktemp)"
	cp "$conf" "$tmp"
	# the defaults Arch ships commented out
	sed -i -E 's/^#(Color)\s*$/\1/; s/^#(ParallelDownloads\s*=.*)$/\1/; s/^#(CheckSpace)\s*$/\1/' "$tmp"
	grep -qE '^ILoveCandy' "$tmp" || sed -i -E '/^ParallelDownloads/a ILoveCandy' "$tmp"
	# [multilib]: Steam, Wine, gamescope's 32-bit parts
	if ! grep -qE '^\[multilib\]' "$tmp"; then
		sed -i -E '/^#\[multilib\]/{s/^#//;n;s/^#//}' "$tmp"
	fi
	if ! cmp -s "$conf" "$tmp"; then
		changed=1
		diff -u "$conf" "$tmp" | sed -n '3,$p' | grep -E '^[+-]' | sed 's/^/    /' || true
		if ((!dry)); then
			[[ -e "$conf.pre-pshell" ]] || sudo cp -a "$conf" "$conf.pre-pshell"
			sudo install -m644 "$tmp" "$conf"
		fi
	fi
	rm -f "$tmp"
	((changed)) && say "pacman.conf: colour, parallel downloads, multilib (old one: $conf.pre-pshell)" || say "pacman.conf is set"
	((changed && !dry)) && sudo pacman -Syu
	return 0
}

makepkg_conf() {
	local file=/etc/makepkg.conf.d/pshell.conf
	if [[ -e "$file" ]] || grep -qE '^MAKEFLAGS=' /etc/makepkg.conf; then
		say "makepkg is set"
		return
	fi
	say "makepkg: MAKEFLAGS=-j\$(nproc) ($file)"
	if ((!dry)); then
		printf '# install.sh: AUR builds use every core\nMAKEFLAGS="-j$(nproc)"\n' | sudo tee "$file" >/dev/null
	fi
}

zram() {
	local file=/etc/systemd/zram-generator.conf
	if [[ -e "$file" ]]; then
		say "zram is set"
		return
	fi
	pacman -Qq zram-generator &>/dev/null || { say "zram: zram-generator is not installed"; return; }
	say "zram: as big as the RAM, zstd ($file)"
	if ((!dry)); then
		printf '[zram0]\nzram-size = ram\ncompression-algorithm = zstd\n' | sudo tee "$file" >/dev/null
		sudo systemctl daemon-reload
		sudo systemctl start systemd-zram-setup@zram0.service || true
	fi
}

enable_unit() {
	local unit="$1"
	systemctl list-unit-files "$unit" &>/dev/null && systemctl list-unit-files "$unit" | grep -q "^$unit" || return 0
	systemctl is-enabled -q "$unit" 2>/dev/null && return 0
	say "enable $unit"
	run sudo systemctl enable --now "$unit"
}

services() {
	# NetworkManager only when nothing else runs the network
	if systemctl is-enabled -q systemd-networkd.service 2>/dev/null || systemctl is-enabled -q iwd.service 2>/dev/null; then
		systemctl is-enabled -q NetworkManager.service 2>/dev/null ||
			say "NetworkManager stays off: systemd-networkd or iwd runs the network (the shell's network page needs NetworkManager)"
	else
		enable_unit NetworkManager.service
	fi
	enable_unit bluetooth.service
	enable_unit fstrim.timer
	enable_unit systemd-timesyncd.service
	enable_unit power-profiles-daemon.service
	# SDDM only when no other login manager is set up
	if [[ -e /etc/systemd/system/display-manager.service ]]; then
		say "login manager: $(basename "$(readlink -f /etc/systemd/system/display-manager.service)")"
	elif pacman -Qq sddm &>/dev/null; then
		say "enable sddm.service (login screen; its theme: system/install-sddm-theme.sh)"
		run sudo systemctl enable sddm.service
	fi
}

login_shell() {
	local zsh=/usr/bin/zsh current
	current="$(getent passwd "$USER" | cut -d: -f7)"
	[[ -x "$zsh" && "$current" != "$zsh" ]] || return 0
	say "login shell: $current → $zsh"
	run sudo chsh -s "$zsh" "$USER"
}

case "$phase" in
	pacman)
		pacman_conf
		makepkg_conf
		;;
	finish)
		zram
		services
		login_shell
		command -v xdg-user-dirs-update >/dev/null && run xdg-user-dirs-update
		;;
	*)
		sed -n '2,10p' "$0"
		exit 2
		;;
esac
