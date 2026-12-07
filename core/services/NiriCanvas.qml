pragma Singleton

import QtQuick
import Quickshell
import Quickshell.Io

// The niri-canvas fork: which monitors are an infinite canvas right now, with
// camera, zoom, windows and islands, from the CanvasesChanged events in
// niri's stream (Niri.qml has the one stream). With upstream niri there are
// none of those events and `supported` stays false, so nothing shows.
Singleton {
	id: root

	// the running niri understands canvas actions (niri msg canvases works)
	property bool supported: false
	// output name -> { output, zoom, camera: [x, y], view: [w, h],
	//   windows: [{ id, pos, size, pinned }], islands: [{ name, windows, pos, size }] }
	property var byOutput: ({})
	// output name -> ms when its camera last moved (for the minimap)
	property var movedAt: ({})
	// a monitor switched; who asked (the rule or a person) is set right before
	signal switched(string output, bool canvas, bool byRule)
	property var pendingByRule: ({})

	function isCanvas(output) {
		return !!root.byOutput[String(output)];
	}

	function canvasOf(output) {
		return root.byOutput[String(output)] ?? null;
	}

	// the output whose canvas holds the window, "" when none
	function outputOfWindow(id) {
		for (const name in root.byOutput)
			if (root.byOutput[name].windows.some(w => w.id === id)) return name;
		return "";
	}

	function act(args) {
		if (root.supported) Quickshell.execDetached(["niri", "msg", "action"].concat(args));
	}

	function toggle(output, byRule) {
		if (!root.supported) return;
		const pending = Object.assign({}, root.pendingByRule);
		pending[String(output)] = !!byRule;
		root.pendingByRule = pending;
		root.act(output ? ["toggle-canvas", "--output", String(output)] : ["toggle-canvas"]);
	}

	function zoomFit() { root.act(["canvas-zoom-fit"]); }
	function cameraBack() { root.act(["canvas-camera-back"]); }

	// names the island of the focused window; "" removes the name
	function nameIsland(name) {
		root.act(["canvas-name-island", String(name ?? "")]);
	}

	// a line under the window's title when the canvas is zoomed out; "" clears.
	// Kept here too, since niri forgets it when a monitor leaves the canvas.
	property var statusById: ({})

	function setStatus(id, text) {
		const all = Object.assign({}, root.statusById);
		if (text) all[id] = String(text);
		else delete all[id];
		root.statusById = all;
		root.act(["canvas-set-window-status", "--id", String(id), String(text ?? "")]);
	}

	// coding agents: working while busy, done until the window is looked at
	property var agentsBefore: ({})

	Connections {
		target: Agents

		function onBusyChanged() {
			const now = Agents.busy;
			for (const id in now)
				if (!root.agentsBefore[id]) root.setStatus(Number(id), `${now[id].agent} working`);
			for (const id in root.agentsBefore)
				if (!now[id]) root.setStatus(Number(id), `${root.agentsBefore[id].agent} done`);
			root.agentsBefore = Object.assign({}, now);
		}
	}

	Connections {
		target: Niri

		function onFocusedIdChanged() {
			const id = Niri.focusedId;
			if (String(root.statusById[id] ?? "").endsWith(" done")) root.setStatus(id, "");
		}
	}

	onSwitched: (output, canvas) => {
		if (!canvas) return;
		for (const id in root.statusById)
			root.act(["canvas-set-window-status", "--id", String(id), root.statusById[id]]);
	}

	// the island the focused window is in, null when none
	function focusedIsland() {
		const id = Niri.focusedId;
		for (const name in root.byOutput)
			for (const island of root.byOutput[name].islands)
				if (island.windows.includes(id)) return island;
		return null;
	}

	function apply(canvases) {
		const before = root.byOutput;
		const map = {};
		const moved = Object.assign({}, root.movedAt);
		const now = Date.now();
		for (const canvas of canvases ?? []) {
			map[canvas.output] = canvas;
			const old = before[canvas.output];
			if (!old || old.zoom !== canvas.zoom || old.camera[0] !== canvas.camera[0] || old.camera[1] !== canvas.camera[1])
				moved[canvas.output] = now;
		}
		root.byOutput = map;
		root.movedAt = moved;
		const names = new Set(Object.keys(before).concat(Object.keys(map)));
		for (const name of names) {
			const now_ = !!map[name];
			if (now_ === !!before[name]) continue;
			const byRule = !!root.pendingByRule[name];
			const pending = Object.assign({}, root.pendingByRule);
			delete pending[name];
			root.pendingByRule = pending;
			root.switched(name, now_, byRule);
		}
	}

	Connections {
		target: Niri

		function onLine(text, event) {
			if (event.CanvasesChanged) {
				root.supported = true;
				root.apply(event.CanvasesChanged.canvases);
			}
		}
	}

	// a fork that has nothing to report yet still answers this
	Process {
		running: true
		command: ["niri", "msg", "-j", "canvases"]
		stdout: StdioCollector {
			onStreamFinished: {
				try {
					const canvases = JSON.parse(text);
					root.supported = true;
					root.apply(canvases);
				} catch (error) {}
			}
		}
	}
}
