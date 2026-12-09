pragma Singleton

import QtQuick
import Quickshell
import Quickshell.Io

// Coding agents in terminals. A window runs a busy agent while its title
// carries Claude Code's spinner (◐ ◑, ✳ when it waits for input) or while a
// hook reported it busy (scripts/agent_hook.py, used by Codex). When a turn
// that ran for a long time ends in a window that is not in front, a
// notification says so; clicking it focuses the window.
Singleton {
	id: root

	readonly property int minimumSeconds: 180

	// window id → { since, agent, source: "title" | "hook" }
	property var busy: ({})
	// window id → { question, since, agent }: an agent that waits for an answer
	// (scripts/agent_hook.py `waiting`: Claude Code's Notification and Stop hooks)
	property var waiting: ({})

	function titleState(title) {
		const t = String(title || "");
		if (/^[◐◑◒◓] /.test(t)) return "busy";
		if (/^✳ /.test(t)) return "idle";
		return "";
	}

	function topic(title) {
		return String(title || "").replace(/^[◐◑◒◓✳] /, "").trim();
	}

	function unwait(id) {
		if (!root.waiting[id]) return;
		const next = Object.assign({}, root.waiting);
		delete next[id];
		root.waiting = next;
	}

	function start(id, agent, source) {
		if (root.busy[id]) return;
		// works again: the question was answered
		root.unwait(id);
		const next = Object.assign({}, root.busy);
		next[id] = { since: Date.now(), agent: agent, source: source };
		root.busy = next;
		TaskManager.agentStarted(id);
	}

	function finish(id) {
		const entry = root.busy[id];
		if (!entry) return;
		const next = Object.assign({}, root.busy);
		delete next[id];
		root.busy = next;
		const seconds = (Date.now() - entry.since) / 1000;
		const window = Niri.windows.find(w => Number(w.id) === Number(id));
		TaskManager.agentFinished(id, entry.agent, root.topic(window?.title));
		if (!window || seconds < root.minimumSeconds) return;
		if (window.is_focused && !Session.locked) return;
		root.announce(window, entry.agent, seconds);
	}

	function announce(window, agent, seconds) {
		const minutes = Math.round(seconds / 60);
		const id = Number(window.id);
		Notifs.post({
			app: agent,
			icon: window.app_id || "utilities-terminal",
			summary: `${agent} is done`,
			body: `${root.topic(window.title) || window.app_id} · ${minutes} min`,
			actions: [{ text: "", invoke: () => Niri.focusWindow(id) }]
		});
	}

	// the hook of an agent that shows no spinner (Codex), and the question an
	// agent waits on ("waiting", from any agent's hook)
	function report(windowId, state, agent, question) {
		if (!Plugins.on("agents")) return;
		const id = Number(windowId);
		if (!Niri.windows.some(w => Number(w.id) === id)) return;
		if (state === "busy") {
			root.start(id, agent || "Agent", "hook");
			return;
		}
		if (root.busy[id]?.source === "hook") root.finish(id);
		if (state === "waiting") {
			const next = Object.assign({}, root.waiting);
			next[id] = { question: String(question || "").slice(0, 600), since: root.waiting[id]?.since ?? Date.now(), agent: agent || "Agent" };
			root.waiting = next;
		} else {
			root.unwait(id);
		}
	}

	function sync() {
		if (!Plugins.on("agents")) return;
		const seen = {};
		for (const window of Niri.windows) {
			const id = Number(window.id);
			seen[id] = true;
			const state = root.titleState(window.title);
			if (state === "busy") root.start(id, "Claude", "title");
			else if (root.busy[id]?.source === "title") root.finish(id);
		}
		let gone = false;
		const next = {};
		for (const id in root.busy) {
			if (seen[id]) next[id] = root.busy[id];
			else gone = true;
		}
		if (gone) root.busy = next;
		// a window that is gone waits no more
		const waits = {};
		let answered = false;
		for (const id in root.waiting) {
			if (seen[id]) waits[id] = root.waiting[id];
			else answered = true;
		}
		if (answered) root.waiting = waits;
	}

	Connections {
		target: Niri
		function onWindowsChanged() {
			root.sync();
		}
	}

}
