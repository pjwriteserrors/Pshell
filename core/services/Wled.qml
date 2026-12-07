pragma Singleton

import QtQuick
import Quickshell
import Quickshell.Io
import qs.style.theme
import "../lib/GameText.js" as GameText

// WLED strips of pshell-core (docs/core.md "LED strips"): the list the
// settings show (every strip core has, nothing to add here), their on/off,
// brightness and presets, and what the shell tells core for the presets of
// the shell a strip can follow – the printer, downloads, notifications, the
// calendar, the microphone, a game, the wallpaper's colours, the PC going to
// sleep. Only sources a strip follows are sent. Music and the screen are drawn
// here (scripts/wled/wled_live.py, UDP straight to the strip) while core shows
// them on a strip. Everything else goes through Netcore.call.
Singleton {
	id: root

	readonly property bool enabled: Plugins.on("wled") && Netcore.enabled
	readonly property bool online: root.enabled && Netcore.online

	// [{ id, name, host, socket, sources: [id], view: { on, bri, fx, col, online, leds, layer, base } }]
	property var strips: []
	// [{ id, kind: base|show|act, from: shell|core, name, icon }]
	property var sources: []
	property bool loaded: false
	property string error: ""
	// node id → { presets, links } as the settings asked for them
	property var details: ({})

	readonly property var wanted: {
		const out = {};
		for (const strip of root.strips) for (const source of strip.sources ?? []) out[source] = true;
		return out;
	}
	function wants(source) {
		return root.online && !!root.wanted[source];
	}

	// ── calls ──────────────────────────────────────────────────────────────
	property bool loading: false
	property var asking: ({})

	function load() {
		if (!root.online || root.loading) return;
		root.loading = true;
		Netcore.call("GET", "/api/smarthome/wled/shell", null, (data, error) => {
			root.loading = false;
			if (!data) {
				root.error = error;
				return;
			}
			root.error = "";
			root.strips = data.strips ?? [];
			root.sources = data.sources ?? [];
			root.loaded = true;
			root.pushWanted(false);
		});
	}

	function loadDetails(id) {
		if (root.asking[id]) return;
		root.asking[id] = true;
		Netcore.call("GET", `/api/smarthome/nodes/${encodeURIComponent(id)}/wled`, null, data => {
			delete root.asking[id];
			if (!data) return;
			const next = Object.assign({}, root.details);
			next[id] = { presets: data.presets ?? {}, links: data.links ?? {}, effects: data.effects ?? [], layer: data.layer };
			root.details = next;
		});
	}

	function state(id, change) {
		Netcore.call("POST", `/api/smarthome/nodes/${encodeURIComponent(id)}/wled/state`, change, (data, error) => {
			if (!data) Notifs.pushInternal("error", "LED strip", error, { icon: "led_strip_variant" });
			reload.restart();
		});
	}
	function setOn(id, on) { root.state(id, { on: on }); }
	function setBri(id, value) { root.state(id, { bri: Math.round(Math.max(1, Math.min(255, value))), on: true }); }
	function preset(id, ps) { root.state(id, { ps: ps }); }

	// a preset of the shell or the server: a base (one at a time) or one that shows over it
	function toggleSource(id, source) {
		const kind = (root.sources.find(s => s.id === source) ?? {}).kind;
		const links = root.details[id]?.links ?? { base: null, on: [] };
		const strip = root.strips.find(s => s.id === id);
		const has = (strip?.sources ?? []).includes(source);
		const change = kind === "base" ? { base: has ? null : source }
			: { on: has ? (links.on ?? []).filter(s => s !== source) : [...(links.on ?? []), source] };
		Netcore.call("PUT", `/api/smarthome/nodes/${encodeURIComponent(id)}/wled/links`, change, (data, error) => {
			if (!data) Notifs.pushInternal("error", "LED strip", error, { icon: "led_strip_variant" });
			root.load();
			root.loadDetails(id);
		});
	}

	function open(id) {
		if (Netcore.url) Qt.openUrlExternally(`${Netcore.url}/smarthome/${id ? encodeURIComponent(id) : "leds"}`);
	}

	// ── signals for core ───────────────────────────────────────────────────
	property var sent: ({})
	property var sentAt: ({})

	// sends a source's state when it changed (progress at most every 5 s)
	function signal(source, data, force) {
		if (!root.wants(source)) return;
		const body = Object.assign({ source: source }, data);
		const key = JSON.stringify(body);
		const now = Date.now();
		const last = root.sent[source];
		if (!force && last === key) return;
		if (!force && data.state === "progress" && last && JSON.parse(last).state === "progress" && now - (root.sentAt[source] ?? 0) < 5000) {
			progressLater.restart();
			return;
		}
		const sent = Object.assign({}, root.sent);
		sent[source] = key;
		root.sent = sent;
		const at = Object.assign({}, root.sentAt);
		at[source] = now;
		root.sentAt = at;
		Netcore.call("POST", "/api/smarthome/signals", body, () => {});
	}
	// only what was sent before: core knows nothing else
	function clear(source) {
		const last = root.sent[source];
		if (last && JSON.parse(last).active !== false) root.signal(source, { active: false });
	}

	function hex(c) {
		return "#" + [c.r, c.g, c.b].map(v => Math.round(v * 255).toString(16).padStart(2, "0")).join("");
	}

	// what holds now, for sources a strip took up since; `fresh` after core
	// started again (it forgot every signal)
	function pushWanted(fresh) {
		if (fresh) root.sent = ({});
		root.printer();
		root.downloads();
		root.mic();
		root.game();
		root.wallpaper();
		root.music();
		root.screen();
	}

	// the printer (Anycubic Kobra S1, Printer.qml)
	function printer() {
		if (!root.wants("printer")) return;
		if (Printer.printing) root.signal("printer", { state: "progress", progress: Math.round(Printer.progress * 100), color: Printer.paused ? "#e6b45e" : null });
		else if (root.sent.printer && JSON.parse(root.sent.printer).state === "progress") root.clear("printer");
	}
	// Printer.qml's "ended": finished, failed or stopped
	function printEnded(result) {
		root.signal("printer", { state: result === "finished" ? "done" : "error", ttl: 120 }, true);
	}
	Connections {
		target: root.enabled ? Printer : null
		function onPrintingChanged() { root.printer(); }
		function onProgressChanged() { root.printer(); }
		function onPausedChanged() { root.printer(); }
	}

	// downloads
	function downloads() {
		if (!root.wants("downloads")) return;
		if (Downloads.phase === "running" && Downloads.ratio >= 0) root.signal("downloads", { state: "progress", progress: Math.round(Downloads.ratio * 100) });
		else if (Downloads.phase === "running") root.signal("downloads", { state: "busy" });
		else if (root.sent.downloads && JSON.parse(root.sent.downloads).state !== "done") root.clear("downloads");
	}
	Connections {
		target: root.enabled ? Downloads : null
		function onPhaseChanged() { root.downloads(); }
		function onRatioChanged() { root.downloads(); }
		function onFinished(item) {
			if (Downloads.running.length === 0) root.signal("downloads", { state: item?.state === "failed" ? "error" : "done", ttl: 20 }, true);
		}
	}

	// notifications (Notifs.register, after do-not-disturb)
	property real lastFlash: 0
	function notified(notification, critical) {
		if (!root.wants("notify")) return;
		const now = Date.now();
		if (now - root.lastFlash < 2500) return;
		root.lastFlash = now;
		root.signal("notify", { state: "flash", color: critical ? "#ff3030" : root.hex(Theme.primary), ttl: 3, app: String(notification?.appName ?? "") }, true);
	}

	// the calendar: an event's alarm (MsCalendar.remind, for both calendars)
	function calendarSoon() {
		root.signal("calendar", { state: "alert", color: root.hex(Theme.tertiary), ttl: 20 }, true);
	}

	// the microphone
	function mic() {
		if (!root.wants("mic")) return;
		if (Audio.micMuted) root.signal("mic", { state: "on" });
		else root.clear("mic");
	}
	Connections {
		target: root.enabled ? Audio : null
		function onMicMutedChanged() { root.mic(); }
	}

	// a game: its own colour while it runs
	function game() {
		if (!root.wants("game")) return;
		const id = (Games.running ?? [])[0];
		if (id) root.signal("game", { state: "on", color: String(GameText.accent(Games.game(id), root.hex(Theme.primary))).slice(0, 7), name: String(Games.game(id)?.name ?? "") });
		else root.clear("game");
	}
	Connections {
		target: root.enabled ? Games : null
		function onRunningChanged() { root.game(); }
	}

	// the wallpaper's colours
	function wallpaper() {
		if (!root.wants("wallpaper")) return;
		root.signal("wallpaper", { state: "on", colors: [root.hex(Theme.primary), root.hex(Theme.secondary), root.hex(Theme.tertiary)] });
	}
	Connections {
		target: root.enabled ? Theme : null
		function onPrimaryChanged() { wallpaperLater.restart(); }
		function onSecondaryChanged() { wallpaperLater.restart(); }
	}

	// music and the screen: core gives the strip to the shell (wled_live.py
	// draws it) while these hold; renewed, so a shell that is gone lets go
	function music() {
		if (!root.wants("music")) return;
		if (root.musicPlays) root.signal("music", { state: "on", ttl: 120 }, true);
		else root.clear("music");
	}
	function screen() {
		if (!root.wants("screen")) return;
		if (!Session.sleeping) root.signal("screen", { state: "on", ttl: 120 }, true);
		else root.clear("screen");
	}
	onMusicPlaysChanged: root.music()
	Timer {
		interval: 60000
		repeat: true
		running: root.online && !!(root.wanted.music || root.wanted.screen)
		onTriggered: {
			root.music();
			root.screen();
		}
	}

	// the PC: asleep or off turns the strips off that follow it, awake turns them on again
	Connections {
		target: root.enabled ? Session : null
		function onSleepingChanged() {
			root.signal("pc", { state: Session.sleeping ? "off" : "on" }, true);
			root.screen();
		}
	}
	function goingDown() {
		root.signal("pc", { state: "off" }, true);
	}

	Timer {
		id: progressLater
		interval: 5200
		onTriggered: {
			root.printer();
			root.downloads();
		}
	}
	Timer {
		id: wallpaperLater
		interval: 1500
		onTriggered: root.wallpaper()
	}
	Timer {
		id: reload
		interval: 600
		onTriggered: root.load()
	}

	Connections {
		target: root.enabled ? Nas : null
		function onCoreEvent(message) {
			const type = String(message.type ?? String(message.event).slice(5));
			if (type === "hello") {
				root.sent = ({});
				reload.restart();
			}
			else if (type === "smarthome" && message.nodes) reload.restart();
			else if (type === "wled") reload.restart();
		}
	}
	Component.onCompleted: {
		if (root.online) reload.restart();
	}
	onOnlineChanged: if (root.online) {
		reload.restart();
		root.signal("pc", { state: "on" }, true);
	}

	// ── music and the screen, live ─────────────────────────────────────────
	// the strips core shows music or the screen on right now
	readonly property var liveStrips: root.strips.filter(s => s.view?.online && s.view?.on && (s.view?.layer === "music" || s.view?.layer === "screen"))
	readonly property bool musicPlays: Music.playing || Media.playing
	readonly property bool needsMusic: root.liveStrips.some(s => s.view.layer === "music") && root.musicPlays
	readonly property bool needsLive: root.online && root.liveStrips.length > 0
	readonly property var liveConfig: ({
		strips: root.liveStrips.map(s => ({ host: s.host, leds: s.view.leds || 30, mode: s.view.layer })),
		colors: Music.playing && Music.accentHex ? [Music.accentHex, root.hex(Theme.primary), root.hex(Theme.tertiary)] : [root.hex(Theme.primary), root.hex(Theme.secondary), root.hex(Theme.tertiary)],
		output: Lighting.output ?? "",
		fps: 30
	})

	onNeedsMusicChanged: root.needsMusic ? Cava.want("wled", 24, 30) : Cava.release("wled")
	onLiveConfigChanged: if (live.running) live.write(JSON.stringify(root.liveConfig) + "\n")

	Connections {
		target: root.needsMusic ? Cava : null
		function onValuesChanged() {
			if (live.running) live.write(`{"bands":${JSON.stringify(Cava.values)}}\n`);
		}
	}

	Process {
		id: live

		running: root.needsLive
		stdinEnabled: true
		command: ["python3", `${Paths.scripts}/wled/wled_live.py`]
		onStarted: live.write(JSON.stringify(root.liveConfig) + "\n")
		stderr: SplitParser {
			onRead: line => console.log(line)
		}
	}
}
