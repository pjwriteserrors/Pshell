pragma Singleton

import QtQuick
import Quickshell
import Quickshell.Io

// When a monitor is better off as a canvas (docs/niri-canvas.md, "Canvas-Regel").
//
// Working set: the monitor's windows focused at least twice or for 20 s in
// the last 5 minutes, plus the focused one. R = their area ÷ the usable area.
// R between the (learned) threshold and 4, plus a sign that tiling costs
// effort (going back and forth, the overview, overlapping floating windows),
// for 2 minutes → canvas. Back to tiling: R at or below the threshold for
// 5 minutes, one window alone for 10 minutes, or fullscreen.
//
// Level per monitor: "off", "suggest" (the bar's mode icon lights up),
// "auto" (switches, but not in a game, fullscreen or 15 min after a manual
// switch). A manual switch to canvas teaches the threshold; a suggestion left
// alone for 2 minutes raises it by 15 %.
Singleton {
	id: root

	readonly property bool available: Plugins.on("canvas") && NiriCanvas.supported
	// output -> "canvas" | "tiling" | ""
	property var suggest: ({})
	// output -> current R (for the settings page)
	property var ratio: ({})
	// output -> { level, threshold, samples: [R …] }
	property var outputs: ({})

	readonly property real upper: 4
	readonly property int tick: 10000

	// focus history: [{ id, output, at }] for the last 5 minutes
	property var focusLog: []
	// overview openings: [ms]
	property var overviewLog: []
	// output -> ms of the last manual switch
	property var manualAt: ({})
	// output -> { canvas: ms since the condition holds, tiling: ms, suggested: ms }
	property var since: ({})
	property int lastFocus: -1

	function settingsOf(output) {
		return root.outputs[output] ?? { level: "suggest", threshold: 1, samples: [] };
	}

	function level(output) { return root.settingsOf(output).level; }
	function threshold(output) { return root.settingsOf(output).threshold; }

	function store(output, change) {
		const all = Object.assign({}, root.outputs);
		all[output] = Object.assign({}, root.settingsOf(output), change);
		root.outputs = all;
		file.setText(JSON.stringify({ outputs: all }, null, "\t") + "\n");
	}

	function setLevel(output, value) {
		root.store(output, { level: value });
		if (value === "off") root.setSuggest(output, "");
	}

	function resetThreshold(output) {
		root.store(output, { threshold: 1, samples: [] });
	}

	function setSuggest(output, value) {
		if ((root.suggest[output] ?? "") === value) return;
		const all = Object.assign({}, root.suggest);
		all[output] = value;
		root.suggest = all;
	}

	function screenOf(output) {
		return Quickshell.screens.find(s => String(s.name) === String(output)) ?? null;
	}

	function outputOfWindow(window) {
		return String(Niri.workspaceMap[window?.workspace_id]?.output ?? "");
	}

	// ── measuring ─────────────────────────────────────────────────────────
	function workingSet(output, now) {
		const recent = root.focusLog.filter(f => f.output === output && now - f.at < 300000);
		const ids = new Set();
		const counts = {};
		const time = {};
		for (let i = 0; i < recent.length; i++) {
			const f = recent[i];
			counts[f.id] = (counts[f.id] ?? 0) + 1;
			const until = i + 1 < recent.length ? recent[i + 1].at : now;
			time[f.id] = (time[f.id] ?? 0) + (until - f.at);
		}
		for (const id in counts)
			if (counts[id] >= 2 || time[id] >= 20000) ids.add(Number(id));
		const focused = Niri.windowMap[Niri.focusedId];
		if (focused && root.outputOfWindow(focused) === output) ids.add(Niri.focusedId);
		return [...ids].map(id => Niri.windowMap[id]).filter(w => w && root.outputOfWindow(w) === output);
	}

	function measure(output, now) {
		const screen = root.screenOf(output);
		if (!screen) return 0;
		// the bar takes a strip; 4 % is close enough for a threshold
		const usable = screen.width * screen.height * 0.96;
		const area = root.workingSet(output, now).reduce((sum, w) => {
			const size = w.layout?.tile_size ?? [0, 0];
			return sum + size[0] * size[1];
		}, 0);
		return usable > 0 ? area / usable : 0;
	}

	// going back and forth: focus returning to a window it left within 3 minutes
	function backAndForth(output, now) {
		const recent = root.focusLog.filter(f => f.output === output && now - f.at < 180000);
		let count = 0;
		for (let i = 1; i < recent.length; i++)
			if (recent.slice(0, i - 1).some(f => f.id === recent[i].id)) count++;
		return count;
	}

	function overlappingFloating(output) {
		const ws = Object.values(Niri.workspaceMap).find(w => String(w.output) === output && w.is_active);
		if (!ws) return 0;
		const rects = Object.values(Niri.windowMap)
			.filter(w => w.workspace_id === ws.id && w.is_floating && w.layout?.tile_pos_in_workspace_view)
			.map(w => [w.layout.tile_pos_in_workspace_view[0], w.layout.tile_pos_in_workspace_view[1], w.layout.tile_size[0], w.layout.tile_size[1]]);
		let overlapping = 0;
		for (let i = 0; i < rects.length; i++) {
			const a = rects[i];
			if (rects.some((b, j) => j !== i && a[0] < b[0] + b[2] && b[0] < a[0] + a[2] && a[1] < b[1] + b[3] && b[1] < a[1] + a[3]))
				overlapping++;
		}
		return overlapping;
	}

	function aloneFor(output, now) {
		const recent = root.focusLog.filter(f => f.output === output);
		const last = recent[recent.length - 1];
		return last ? now - last.at : 0;
	}

	// ── deciding ──────────────────────────────────────────────────────────
	function evaluate() {
		if (!root.available) return;
		const now = Date.now();
		root.focusLog = root.focusLog.filter(f => now - f.at < 300000);
		root.overviewLog = root.overviewLog.filter(t => now - t < 300000);
		const ratios = {};
		const since = Object.assign({}, root.since);
		for (const screen of Quickshell.screens) {
			const output = String(screen.name);
			const settings = root.settingsOf(output);
			const r = root.measure(output, now);
			ratios[output] = r;
			if (settings.level === "off") {
				root.setSuggest(output, "");
				continue;
			}
			const canvas = NiriCanvas.isCanvas(output);
			const focusedHere = root.outputOfWindow(Niri.windowMap[Niri.focusedId]) === output;
			const signal = root.backAndForth(output, now) >= 6
				|| (focusedHere && root.overviewLog.length >= 3)
				|| root.overlappingFloating(output) >= 3;
			const state = Object.assign({ canvas: 0, tiling: 0, suggested: 0 }, since[output] ?? {});

			const wantCanvas = !canvas && r > settings.threshold && r <= root.upper && signal;
			const fullscreen = focusedHere && Niri.focusedFullscreen;
			const wantTiling = canvas && (fullscreen || root.aloneFor(output, now) >= 600000 || r <= settings.threshold);

			state.canvas = wantCanvas ? (state.canvas || now) : 0;
			state.tiling = wantTiling ? (state.tiling || now) : 0;
			const readyCanvas = wantCanvas && now - state.canvas >= 120000;
			const readyTiling = wantTiling && (fullscreen || root.aloneFor(output, now) >= 600000 || now - state.tiling >= 300000);
			const want = readyCanvas ? "canvas" : (readyTiling ? "tiling" : "");

			if (want === "") {
				state.suggested = 0;
				root.setSuggest(output, "");
			} else if (settings.level === "auto" && root.mayAutoSwitch(output, now)) {
				root.setSuggest(output, "");
				NiriCanvas.toggle(output, true);
			} else if (want === "canvas" || want === "tiling") {
				if (!state.suggested) state.suggested = now;
				// ignored for 2 minutes: ask less eagerly next time
				if (want === "canvas" && now - state.suggested >= 120000) {
					root.store(output, { threshold: Math.min(2.5, settings.threshold * 1.15) });
					state.canvas = 0;
					state.suggested = 0;
					root.setSuggest(output, "");
				} else {
					root.setSuggest(output, want);
				}
			}
			since[output] = state;
		}
		root.since = since;
		root.ratio = ratios;
	}

	function mayAutoSwitch(output, now) {
		if (GameMode.active || Niri.focusedFullscreen) return false;
		return now - (root.manualAt[output] ?? 0) >= 900000;
	}

	// ── following niri ────────────────────────────────────────────────────
	Connections {
		target: Niri

		function onFocusedIdChanged() {
			const id = Niri.focusedId;
			if (id < 0 || id === root.lastFocus) return;
			root.lastFocus = id;
			const output = root.outputOfWindow(Niri.windowMap[id]);
			if (output) root.focusLog = root.focusLog.concat([{ id: id, output: output, at: Date.now() }]);
		}

		function onLine(text, event) {
			if (event.OverviewOpenedOrClosed?.is_open) root.overviewLog = root.overviewLog.concat([Date.now()]);
		}
	}

	Connections {
		target: NiriCanvas

		function onSwitched(output, canvas, byRule) {
			root.setSuggest(output, "");
			if (byRule) return;
			const manual = Object.assign({}, root.manualAt);
			manual[output] = Date.now();
			root.manualAt = manual;
			// a manual switch to canvas teaches where the threshold is
			if (canvas) {
				const settings = root.settingsOf(output);
				const samples = settings.samples.concat([root.measure(output, Date.now())]).slice(-30);
				let threshold = settings.threshold;
				if (samples.length >= 10) {
					const sorted = samples.slice().sort((a, b) => a - b);
					threshold = Math.max(0.8, Math.min(2.5, sorted[Math.floor(sorted.length / 2)]));
				}
				root.store(output, { samples: samples, threshold: threshold });
			}
		}
	}

	Timer {
		interval: root.tick
		repeat: true
		running: root.available
		onTriggered: root.evaluate()
	}

	FileView {
		id: file

		path: Paths.stateFile("canvas-rule.json")
		blockLoading: true
		printErrors: false
		onLoaded: {
			try {
				root.outputs = JSON.parse(String(text() || "{}")).outputs ?? {};
			} catch (error) {}
		}
	}
}
