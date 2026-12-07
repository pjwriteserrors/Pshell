pragma Singleton

import QtQuick
import Quickshell
import Quickshell.Io

// What the canvases keep beyond the moment (docs/niri-canvas.md, Phase 6):
//
// - History: every 5 minutes a snapshot of every canvas (windows with app,
//   title, place and size; camera; island names) when something changed.
//   The newest 40 stay, of older ones the last of each day for 14 days.
// - Scenes: named snapshots, kept on pcore for all PCs of the member (and
//   here, so they open offline too). Opening one moves the windows that are
//   there and starts the apps that are not.
// - Bookmarks: camera places on a monitor's canvas.
// - pcore: the monitors are reported while they change, so the phone shows
//   them; its commands (focus, camera, mode, restore, scene) come back here.
Singleton {
	id: root

	readonly property bool available: Plugins.on("canvas") && NiriCanvas.supported
	readonly property bool linked: root.available && Netcore.online && root.selfId !== ""
	readonly property string selfId: String(Netcore.me?.device?.id ?? "")

	property var history: []      // [{ id, at, outputs }]
	property var scenes: []       // [{ id, name, updated, outputs, from, local? }]
	property var bookmarks: []    // [{ name, output, camera, zoom }]

	readonly property int keepRecent: 40
	readonly property int keepDays: 14
	readonly property int every: 300000

	// ── snapshots ─────────────────────────────────────────────────────────
	function round(value) {
		return Math.round(Number(value) * 10) / 10;
	}

	function canvasOutput(canvas) {
		return {
			output: canvas.output,
			mode: "canvas",
			zoom: canvas.zoom,
			camera: canvas.camera.map(root.round),
			view: canvas.view,
			windows: canvas.windows.map(w => {
				const n = Niri.windowMap[w.id];
				return { id: w.id, app_id: String(n?.app_id ?? ""), title: String(n?.title ?? "").slice(0, 160), pos: w.pos.map(root.round),
					size: w.size.map(root.round), pinned: !!w.pinned, focused: w.id === Niri.focusedId };
			}),
			islands: canvas.islands.map(i => ({ name: i.name ?? null, windows: i.windows }))
		};
	}

	function tilingOutput(screen) {
		const name = String(screen.name);
		const windows = Object.values(Niri.windowMap);
		return {
			output: name,
			mode: "tiling",
			view: [screen.width, screen.height],
			workspaces: Object.values(Niri.workspaceMap).filter(ws => String(ws.output) === name).sort((a, b) => a.idx - b.idx).map(ws => ({
				id: ws.id, idx: ws.idx, name: ws.name ?? null, active: !!ws.is_active,
				windows: windows.filter(w => w.workspace_id === ws.id).map(w => ({ id: w.id, app_id: String(w.app_id ?? ""), title: String(w.title ?? "").slice(0, 160), focused: w.id === Niri.focusedId }))
			}))
		};
	}

	// the canvases right now
	function snapshot() {
		return { id: Math.random().toString(16).slice(2, 14), at: Date.now(), outputs: Object.values(NiriCanvas.byOutput).map(root.canvasOutput) };
	}

	// every monitor, for the phone
	function monitors() {
		return Quickshell.screens.map(screen => {
			const canvas = NiriCanvas.canvasOf(screen.name);
			return canvas ? root.canvasOutput(canvas) : root.tilingOutput(screen);
		});
	}

	function keyOf(snap) {
		return JSON.stringify(snap.outputs.map(o => [o.output, o.camera, o.zoom, o.windows.map(w => [w.app_id, w.pos, w.size]),
			o.islands.map(i => i.name)]));
	}

	function prune(list) {
		const sorted = list.slice().sort((a, b) => a.at - b.at);
		const recent = sorted.slice(-root.keepRecent);
		const byDay = {};
		const limit = Date.now() - root.keepDays * 86400000;
		for (const snap of sorted.slice(0, -root.keepRecent)) {
			if (snap.at < limit) continue;
			const day = new Date(snap.at);
			byDay[`${day.getFullYear()}-${day.getMonth()}-${day.getDate()}`] = snap;
		}
		return Object.values(byDay).concat(recent);
	}

	function record() {
		if (!root.available || Object.keys(NiriCanvas.byOutput).length === 0) return;
		const snap = root.snapshot();
		if (snap.outputs.every(o => o.windows.length === 0)) return;
		const last = root.history[root.history.length - 1];
		if (last && root.keyOf(last) === root.keyOf(snap)) return;
		root.history = root.prune(root.history.concat([snap]));
		root.save();
		root.pushHistory();
	}

	Timer {
		interval: root.every
		repeat: true
		running: root.available
		onTriggered: root.record()
	}

	// ── restoring ─────────────────────────────────────────────────────────
	// windows still to come from a started app: [{ app_id, output, pos, size, until }]
	property var awaited: []
	// a restore waiting for monitors to become canvases
	property var waiting: null
	property var knownIds: ({})

	function niri(args) {
		return ["niri", "msg", "action"].concat(args.map(String));
	}

	function moveArgs(id, pos, size) {
		const args = ["canvas-move-window", "--id", id, "--x", pos[0], "--y", pos[1]];
		if (size && size[0] >= 1 && size[1] >= 1) args.push("--width", size[0], "--height", size[1]);
		return root.niri(args);
	}

	function outputOfWindow(w) {
		return String(Niri.workspaceMap[w?.workspace_id]?.output ?? "");
	}

	// where each saved canvas goes: its own monitor, else the focused one
	function targets(snap) {
		const names = Quickshell.screens.map(s => String(s.name));
		const focused = root.outputOfWindow(Niri.windowMap[Niri.focusedId]) || names[0] || "";
		const used = new Set();
		const pairs = [];
		const canvases = snap.outputs.filter(o => o.mode === "canvas");
		for (const o of canvases)
			if (names.includes(o.output)) {
				pairs.push([o, o.output]);
				used.add(o.output);
			}
		for (const o of canvases)
			if (!names.includes(o.output) && focused && !used.has(focused)) {
				pairs.push([o, focused]);
				used.add(focused);
			}
		return pairs;
	}

	function similarity(a, b) {
		a = String(a);
		b = String(b);
		if (a === b) return 1;
		let n = 0;
		while (n < a.length && n < b.length && a[n] === b[n]) n++;
		return n / Math.max(1, Math.max(a.length, b.length)) * 0.9;
	}

	// saved window -> window here: the same window (same id and app) first,
	// then the same app with the most similar title, its monitor preferred
	function assign(pairs) {
		const used = new Set();
		const found = new Map();
		for (const [o] of pairs)
			for (const saved of o.windows.filter(w => !w.pinned)) {
				const same = Niri.windowMap[saved.id];
				if (same && !used.has(same.id) && String(same.app_id ?? "") === saved.app_id) {
					used.add(same.id);
					found.set(saved, same);
				}
			}
		for (const [o, target] of pairs)
			for (const saved of o.windows.filter(w => !w.pinned && !found.has(w))) {
				let best = null;
				let score = -1;
				for (const w of Object.values(Niri.windowMap)) {
					if (used.has(w.id) || String(w.app_id ?? "") !== saved.app_id) continue;
					const s = root.similarity(w.title ?? "", saved.title) + (root.outputOfWindow(w) === target ? 0.05 : 0);
					if (s > score) {
						score = s;
						best = w;
					}
				}
				if (best) {
					used.add(best.id);
					found.set(saved, best);
				}
			}
		return found;
	}

	// puts the canvases of `snap` back; `launch` starts apps whose windows are missing
	function restore(snap, launch) {
		if (!root.available || !snap?.outputs) return;
		const pairs = root.targets(snap);
		if (pairs.length === 0) return;
		const off = pairs.filter(([, target]) => !NiriCanvas.isCanvas(target));
		if (off.length > 0 && !root.waiting) {
			root.waiting = { snap: snap, launch: !!launch, until: Date.now() + 4000 };
			for (const [, target] of off) NiriCanvas.toggle(target, true);
			waitTimer.restart();
			return;
		}
		root.waiting = null;
		if (Object.keys(NiriCanvas.byOutput).length > 0) root.record();
		const found = root.assign(pairs);
		const commands = [];
		const names = [];
		const awaited = [];
		for (const [o, target] of pairs) {
			const ids = {};
			for (const saved of o.windows.filter(w => !w.pinned)) {
				const w = found.get(saved);
				if (!w) {
					if (launch && saved.app_id) awaited.push({ app_id: saved.app_id, output: target, pos: saved.pos, size: saved.size, until: Date.now() + 30000 });
					continue;
				}
				ids[saved.id] = w.id;
				if (root.outputOfWindow(w) !== target) commands.push(root.niri(["move-window-to-monitor", "--id", w.id, target]));
				commands.push(root.moveArgs(w.id, saved.pos, saved.size));
			}
			for (const island of o.islands ?? []) {
				const first = island.name ? island.windows.map(id => ids[id]).find(id => id !== undefined) : undefined;
				if (first !== undefined) names.push([first, island.name]);
			}
			commands.push(root.niri(["canvas-set-camera", "--output", target, "--x", o.camera[0], "--y", o.camera[1], "--zoom", o.zoom]));
		}
		if (commands.length > 0) Niri.inOrder(commands);
		root.pendingNames = names;
		if (names.length > 0) nameTimer.restart();
		if (awaited.length > 0) {
			root.knownIds = Object.assign({}, Niri.windowMap);
			root.awaited = root.awaited.filter(a => a.until > Date.now()).concat(awaited);
			const counts = {};
			for (const a of awaited) counts[a.app_id] = (counts[a.app_id] ?? 0) + 1;
			for (const app in counts) {
				const entry = DesktopEntries.heuristicLookup(app);
				if (!entry) continue;
				for (let i = 0; i < counts[app]; i++) entry.execute();
			}
		}
	}

	property var pendingNames: []

	// island names, once the windows have arrived and docked
	Timer {
		id: nameTimer

		interval: 1500
		onTriggered: {
			for (const [id, name] of root.pendingNames) NiriCanvas.act(["canvas-name-island", "--window", String(id), String(name)]);
			root.pendingNames = [];
		}
	}

	Timer {
		id: waitTimer

		interval: 150
		repeat: true
		running: root.waiting !== null
		onTriggered: {
			const w = root.waiting;
			if (!w) return;
			const ready = root.targets(w.snap).every(([, target]) => NiriCanvas.isCanvas(target));
			if (ready || Date.now() > w.until) {
				root.waiting = null;
				// the switch glides to "show all"; placing after it keeps the camera
				Qt.callLater(() => root.restore(w.snap, w.launch));
			}
		}
	}

	// an awaited app's window arrived: to its place
	Connections {
		target: Niri
		enabled: root.awaited.length > 0

		function onWindowsChanged() {
			const now = Date.now();
			const commands = [];
			let awaited = root.awaited.filter(a => a.until > now);
			for (const w of Object.values(Niri.windowMap)) {
				if (root.knownIds[w.id]) continue;
				const i = awaited.findIndex(a => a.app_id === String(w.app_id ?? ""));
				if (i < 0) continue;
				const a = awaited[i];
				awaited = awaited.slice(0, i).concat(awaited.slice(i + 1));
				if (root.outputOfWindow(w) !== a.output) commands.push(root.niri(["move-window-to-monitor", "--id", w.id, a.output]));
				commands.push(root.moveArgs(w.id, a.pos, a.size));
			}
			root.knownIds = Object.assign({}, Niri.windowMap);
			root.awaited = awaited;
			if (commands.length > 0) Niri.inOrder(commands);
		}
	}

	// ── scenes ────────────────────────────────────────────────────────────
	function sceneNamed(name) {
		const key = String(name).trim().toLowerCase();
		return root.scenes.find(s => s.name.toLowerCase() === key) ?? null;
	}

	function saveScene(name) {
		name = String(name ?? "").trim();
		const snap = root.snapshot();
		if (!name || snap.outputs.length === 0) return false;
		const old = root.sceneNamed(name);
		const scene = { id: old?.id ?? `local-${snap.id}`, name: name, updated: Date.now() / 1000, outputs: snap.outputs, from: Host.hostname, local: !old || !!old.local };
		root.scenes = root.scenes.filter(s => s !== old).concat([scene]);
		root.save();
		root.uploadScene(scene);
		return true;
	}

	function uploadScene(scene) {
		if (!root.linked) return;
		const body = { name: scene.name, outputs: scene.outputs, from: scene.from };
		Netcore.call(scene.local ? "POST" : "PUT", scene.local ? "/api/canvas/scenes" : `/api/canvas/scenes/${scene.id}`, body, (data, error) => {
			if (error || !data?.scene) return;
			root.scenes = root.scenes.map(s => s.id === scene.id ? data.scene : s);
			root.save();
		});
	}

	function openScene(scene) {
		root.restore(scene, true);
	}

	function deleteScene(scene) {
		root.scenes = root.scenes.filter(s => s.id !== scene.id);
		root.save();
		if (!scene.local && root.linked) Netcore.call("DELETE", `/api/canvas/scenes/${scene.id}`, null, null);
	}

	// the server's list wins; scenes made offline go up
	function takeScenes(list) {
		const local = root.scenes.filter(s => s.local);
		root.scenes = (list ?? []).concat(local);
		root.save();
		for (const scene of local) root.uploadScene(scene);
	}

	// ── bookmarks ─────────────────────────────────────────────────────────
	function focusedCanvas() {
		const output = root.outputOfWindow(Niri.windowMap[Niri.focusedId]);
		return NiriCanvas.canvasOf(output) ?? Object.values(NiriCanvas.byOutput)[0] ?? null;
	}

	function bookmarkNamed(name) {
		const key = String(name).trim().toLowerCase();
		return root.bookmarks.find(b => b.name.toLowerCase() === key) ?? null;
	}

	function saveBookmark(name) {
		name = String(name ?? "").trim();
		const canvas = root.focusedCanvas();
		if (!name || !canvas) return false;
		const mark = { name: name, output: canvas.output, camera: canvas.camera.map(root.round), zoom: canvas.zoom };
		root.bookmarks = root.bookmarks.filter(b => b.name.toLowerCase() !== name.toLowerCase()).concat([mark]);
		root.save();
		root.dirty = true;
		return true;
	}

	function jump(mark) {
		NiriCanvas.act(["canvas-set-camera", "--output", mark.output, "--x", String(mark.camera[0]), "--y", String(mark.camera[1]), "--zoom", String(mark.zoom)]);
	}

	function deleteBookmark(mark) {
		root.bookmarks = root.bookmarks.filter(b => b !== mark);
		root.save();
		root.dirty = true;
	}

	// ── pcore ─────────────────────────────────────────────────────────────
	property bool dirty: true
	property string lastSent: ""
	property real sentAt: 0

	function report() {
		if (!root.linked) return;
		const body = { host: Host.hostname, outputs: root.monitors(), bookmarks: root.bookmarks };
		const text = JSON.stringify(body);
		if (text === root.lastSent && Date.now() - root.sentAt < 60000) return;
		root.lastSent = text;
		root.sentAt = Date.now();
		Netcore.call("PUT", "/api/canvas/self", body, null);
	}

	function pushHistory() {
		if (root.linked) Netcore.call("PUT", "/api/canvas/self/history", { entries: root.history }, null);
	}

	function pull() {
		if (!root.linked) return;
		Netcore.call("GET", "/api/canvas", null, (data, error) => {
			if (!error && data) root.takeScenes(data.scenes);
		});
	}

	onLinkedChanged: if (root.linked) {
		root.lastSent = "";
		root.report();
		root.pushHistory();
		root.pull();
	}

	// at most twice a second while things change; once a minute to stay "online"
	Timer {
		interval: 500
		repeat: true
		running: root.linked
		onTriggered: {
			if (root.dirty || Date.now() - root.sentAt > 60000) {
				root.dirty = false;
				root.report();
			}
		}
	}

	Connections {
		target: NiriCanvas

		function onByOutputChanged() { root.dirty = true; }
	}

	Connections {
		target: Niri

		function onWindowsChanged() { root.dirty = true; }
		function onWorkspacesChanged() { root.dirty = true; }
		function onFocusedIdChanged() { root.dirty = true; }
	}

	property var seenNonces: ({})

	function once(message) {
		const nonce = String(message.nonce ?? "");
		if (!nonce || root.seenNonces[nonce]) return false;
		const next = Object.assign({}, root.seenNonces);
		next[nonce] = true;
		root.seenNonces = next;
		return true;
	}

	Connections {
		target: Nas
		enabled: root.available

		function onCoreEvent(message) {
			if (message.type === "canvas_scenes") {
				root.takeScenes(message.scenes);
				return;
			}
			if (message.type !== "canvas_command" || message.device !== root.selfId || !root.once(message)) return;
			switch (message.action) {
			case "focus":
				Niri.focusWindow(Number(message.target));
				break;
			case "workspace":
				Niri.focusWorkspace(Niri.workspaceMap[message.target]);
				break;
			case "camera":
				root.jump({ output: message.output, camera: [message.x, message.y], zoom: message.zoom ?? NiriCanvas.canvasOf(message.output)?.zoom ?? 1 });
				break;
			case "toggle":
				NiriCanvas.toggle(message.output, false);
				break;
			case "restore": {
				const snap = root.history.find(s => s.id === message.snapshot);
				if (snap) root.restore(snap, false);
				break;
			}
			case "scene":
				if (message.scene) root.openScene(message.scene);
				break;
			}
		}
	}

	// ── file ──────────────────────────────────────────────────────────────
	function save() {
		file.setText(JSON.stringify({ history: root.history, scenes: root.scenes, bookmarks: root.bookmarks }) + "\n");
	}

	FileView {
		id: file

		path: Paths.stateFile("canvas-store.json")
		blockLoading: true
		printErrors: false
		onLoaded: {
			try {
				const data = JSON.parse(String(text() || "{}"));
				root.history = data.history ?? [];
				root.scenes = data.scenes ?? [];
				root.bookmarks = data.bookmarks ?? [];
			} catch (error) {}
		}
	}
}
