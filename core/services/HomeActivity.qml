pragma Singleton

import QtQuick
import Quickshell

// What this PC plays and how its lighting is, for the scenes and notices of
// pshell-core's smart home (docs/core.md "Scenes"): the series or live stream
// Streams plays, the game Games runs, the print of Printer and the OpenRGB
// mode of Lighting go to `POST /api/smarthome/activity`, on every change and
// every minute while something plays (core lets a part go 150 s after its
// last post). Keys are the record ids the phone sees: `se:<series>` of the
// synced `streams` collection ("live" for a live stream of no series) and
// `g:<host>:<game>` of the `games` collection.
//
// Core's event `lighting {pc, mode}` for this PC (a scene) sets every
// OpenRGB device to that mode.
Singleton {
	id: root

	readonly property bool enabled: Netcore.enabled
	readonly property bool online: Netcore.online
	readonly property string deviceId: String(Netcore.me?.device?.id ?? "")
	readonly property string host: String(Host.hostname || "pc").split(".")[0]

	// ── what plays ─────────────────────────────────────────────────────────
	readonly property var stream: Streams.player ?? Streams.playing
	readonly property var series: {
		const item = root.stream;
		if (!item) return null;
		const id = String(item.series ?? "");
		const live = !!item.live;
		if (!id && !live) return null;
		return {
			key: id ? `se:${id}` : "live",
			name: String(item.seriesName || item.channel || ""),
			title: String(item.title ?? ""),
			live: live
		};
	}
	readonly property var game: {
		const id = (Games.running ?? [])[0];
		if (!id) return null;
		return { key: `g:${root.host}:${id}`, name: String(Games.game(id)?.name ?? "") };
	}

	// the end of a print: { state: done|failed, title, at }; stopped by hand is none
	property var printEnd: null
	readonly property var printState: {
		if (Printer.printing) return { state: "printing", title: Printer.printingJob ? Printer.title(Printer.printingJob) : Printer.nameOf(Printer.project?.filename ?? "") };
		if (root.printEnd) return { state: root.printEnd.state, title: root.printEnd.title };
		return null;
	}
	// Printer.qml's "ended"
	function printEnded(result, name) {
		if (result !== "finished" && result !== "failed") {
			root.printEnd = null;
			return;
		}
		root.printEnd = { state: result === "finished" ? "done" : "failed", title: String(name ?? "") };
		printOver.restart();
	}
	Timer {
		id: printOver

		interval: 120000
		onTriggered: root.printEnd = null
	}

	// the OpenRGB devices' mode as one: the mode most of them have
	readonly property var lightingIds: {
		const ids = {};
		for (const device of Lighting.devices ?? []) if (device?.id) ids[device.id] = true;
		for (const id of Object.keys(Lighting.modes ?? {})) ids[id] = true;
		return Object.keys(ids);
	}
	readonly property string lightingMode: {
		if (!Lighting.enabled) return "";
		const count = { live: 0, wallpaper: 0, off: 0 };
		for (const id of root.lightingIds) count[Lighting.modeOf(id)] = (count[Lighting.modeOf(id)] ?? 0) + 1;
		let best = "wallpaper";
		for (const mode of ["live", "off"]) if (count[mode] > count[best]) best = mode;
		return best;
	}

	// ── to core ────────────────────────────────────────────────────────────
	readonly property var body: {
		const out = { series: root.series, game: root.game, print: root.printState };
		if (root.lightingMode) out.lighting = { mode: root.lightingMode };
		return out;
	}
	readonly property bool busy: !!(root.series || root.game || root.printState)
	property string sent: ""

	function send(force) {
		if (!root.online) return;
		const text = JSON.stringify(root.body);
		if (!force && text === root.sent) return;
		root.sent = text;
		Netcore.call("POST", "/api/smarthome/activity", root.body, (data, error) => {
			if (!data) root.sent = "";
		});
	}

	onBodyChanged: later.restart()
	onOnlineChanged: if (root.online) later.restart()

	Timer {
		id: later

		interval: 1000
		onTriggered: root.send(false)
	}
	Timer {
		interval: 60000
		repeat: true
		running: root.online && root.busy
		onTriggered: root.send(true)
	}

	// ── from core ──────────────────────────────────────────────────────────
	property string pendingMode: ""

	function setLighting(mode) {
		if (!Lighting.modeNames.includes(mode)) return;
		if (!Lighting.scanned) {
			root.pendingMode = mode;
			Lighting.scan();
			return;
		}
		root.pendingMode = "";
		for (const id of root.lightingIds) Lighting.setMode(id, mode);
	}

	Connections {
		target: root.pendingMode ? Lighting : null
		function onScannedChanged() {
			if (Lighting.scanned && root.pendingMode) root.setLighting(root.pendingMode);
		}
	}

	Connections {
		target: root.enabled ? Nas : null
		function onCoreEvent(message) {
			const type = String(message.type ?? String(message.event).slice(5));
			if (type === "hello") {
				root.sent = "";
				later.restart();
			} else if (type === "lighting" && root.deviceId && message.pc === root.deviceId && Lighting.enabled)
				root.setLighting(String(message.mode ?? ""));
		}
	}
}
