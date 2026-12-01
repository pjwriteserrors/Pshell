pragma Singleton

import QtQuick
import Quickshell
import Quickshell.Io

// The touchpad (`touchpad` plugin): a Precision Touchpad's own settings over
// hidraw (surface on / click only / off, power-saving latency, ELAN
// recalibration, waking from sleep), its contacts live, and gestures the
// shell answers (4/5-finger taps, swipes and pinches, edge swipes, corner
// taps) with the mouse's actions. scripts/touchpad/touchpad.py speaks to
// it; libinput's settings stay niri's (PointerPanel). The pad may be gone
// or asleep: the daemon writes the settings again whenever it comes back.
// Kept in touchpad.json (docs/touchpad.md):
//
//   device:  { surface: "on" | "click" | "off", latency: "normal" | "low", wakeup: bool }
//   rules:   [{ id, control, trigger, app, action, on, repeat }]
//   options: { gestures, swipeMm, apps }
Singleton {
	id: root

	readonly property bool enabled: Plugins.on("touchpad")
	readonly property string script: `${Paths.scripts}/touchpad/touchpad.py`

	// ── what the daemon says ───────────────────────────────────────────────
	property var device: ({ online: false })
	readonly property bool online: root.device.online === true
	readonly property bool access: root.device.access !== false
	readonly property var caps: root.device.caps ?? ({})
	readonly property var elan: root.device.elan ?? null
	readonly property var hwState: root.device.state ?? ({})
	readonly property var wakeup: root.device.wakeup ?? null
	property bool scanned: false
	property string error: ""
	property string focusApp: ""
	// live, while the page watches: [{ id, x, y (0..1), palm }]
	property var contacts: []
	property bool button: false
	property int rate: 0
	property var calibration: null // { ok, ms, message, at }
	property bool calibrating: false
	signal fired(string rule, string control, string trigger)

	// ── what the page keeps ───────────────────────────────────────────────
	property var config: ({ device: {}, rules: [], options: {} })
	property bool loaded: false
	readonly property var rules: root.config.rules ?? []
	readonly property var options: root.config.options ?? ({})
	readonly property var wanted: root.config.device ?? ({})
	readonly property string surface: root.wanted.surface ?? "on"
	readonly property bool lowPower: root.wanted.latency === "low"

	property bool watching: false
	onWatchingChanged: {
		root.send({ op: "watch", on: root.watching });
		if (!root.watching) {
			root.contacts = [];
			root.button = false;
		}
	}

	function option(key, fallback) {
		return root.options[key] ?? fallback;
	}

	function setOption(key, value) {
		const options = Object.assign({}, root.options);
		options[key] = value;
		root.config = Object.assign({}, root.config, { options });
		root.commit();
	}

	// a setting of the pad: to it at once, kept for next time
	function set(key, value) {
		const device = Object.assign({}, root.wanted);
		device[key] = value;
		root.config = Object.assign({}, root.config, { device });
		saving.restart();
		root.send({ op: "set", values: { [key]: value } });
	}

	function setSurface(value) {
		root.set("surface", value);
		Osd.show("touchpad", "Touchpad", value === "off" ? 0 : 1, ({ on: "On", click: "Click only", off: "Off" })[value] ?? value, value === "off" ? "hand_back_left_off_outline" : "gesture_tap");
	}

	// for keys, buttons and the launcher: on ↔ off
	function toggle() {
		root.setSurface(root.surface === "on" ? "off" : "on");
	}

	function calibrate() {
		root.calibrating = true;
		root.calibration = null;
		root.send({ op: "calibrate" });
	}

	function refresh() {
		root.send({ op: "refresh" });
	}

	// ── rules (the mouse's shape) ─────────────────────────────────────────
	function ruleFor(control, trigger, app) {
		return root.rules.find(r => r.control === control && r.trigger === trigger && (r.app ?? "") === (app ?? "")) ?? null;
	}

	function effective(control, trigger, app) {
		return root.ruleFor(control, trigger, app) ?? (app ? root.ruleFor(control, trigger, "") : null);
	}

	function putRule(rule) {
		const rules = root.rules.slice();
		const at = rules.findIndex(r => r.id === rule.id);
		if (at >= 0) rules[at] = rule;
		else rules.push(rule);
		root.config = Object.assign({}, root.config, { rules });
		root.commit();
	}

	function assign(control, trigger, app, action, extra) {
		const old = root.ruleFor(control, trigger, app);
		if (!action) {
			if (old) root.removeRule(old.id);
			return;
		}
		const id = old?.id ?? `t${Date.now().toString(36)}${Math.floor(Math.random() * 1296).toString(36)}`;
		root.putRule(Object.assign({ id, control, trigger, app: app ?? "", on: true }, old ?? {}, extra ?? {}, { action }));
	}

	function removeRule(id) {
		root.config = Object.assign({}, root.config, { rules: root.rules.filter(r => r.id !== id) });
		root.commit();
	}

	readonly property var apps: {
		const out = [];
		for (const app of root.option("apps", []).concat(root.rules.map(r => r.app ?? "")))
			if (app && !out.includes(app)) out.push(app);
		return out;
	}

	function addApp(app) {
		const apps = root.option("apps", []).slice();
		if (!app || apps.includes(app)) return;
		apps.push(app);
		root.setOption("apps", apps);
	}

	function removeApp(app) {
		root.config = Object.assign({}, root.config, {
			rules: root.rules.filter(r => (r.app ?? "") !== app),
			options: Object.assign({}, root.options, { apps: root.option("apps", []).filter(a => a !== app) })
		});
		root.commit();
	}

	// ── the gestures ──────────────────────────────────────────────────────
	// niri keeps 3 fingers (view, workspaces) and 4 fingers up/down (overview)
	readonly property var controls: [
		{ id: "fingers4", label: "Four fingers", icon: "gesture_two_double_tap", triggers: ["tap", "left", "right", "pinch-in", "pinch-out"] },
		{ id: "fingers5", label: "Five fingers", icon: "hand_back_left_outline", triggers: ["tap", "left", "right", "up", "down", "pinch-in", "pinch-out"] },
		{ id: "edge-left", label: "From the left edge", icon: "arrow_right_bold", triggers: ["swipe"] },
		{ id: "edge-right", label: "From the right edge", icon: "arrow_left_bold", triggers: ["swipe"] },
		{ id: "edge-top", label: "From the top edge", icon: "arrow_down_bold", triggers: ["swipe"] },
		{ id: "edge-bottom", label: "From the bottom edge", icon: "arrow_up_bold", triggers: ["swipe"] },
		{ id: "corner-tl", label: "Top left corner", icon: "gesture_tap", triggers: ["tap"] },
		{ id: "corner-tr", label: "Top right corner", icon: "gesture_tap", triggers: ["tap"] },
		{ id: "corner-bl", label: "Bottom left corner", icon: "gesture_tap", triggers: ["tap"] },
		{ id: "corner-br", label: "Bottom right corner", icon: "gesture_tap", triggers: ["tap"] }
	]

	readonly property var triggerInfo: ({
		"tap": { label: "Tap", icon: "gesture_tap" },
		"left": { label: "Swipe left", icon: "gesture_swipe_left" },
		"right": { label: "Swipe right", icon: "gesture_swipe_right" },
		"up": { label: "Swipe up", icon: "gesture_swipe_up" },
		"down": { label: "Swipe down", icon: "gesture_swipe_down" },
		"pinch-in": { label: "Pinch", icon: "gesture_pinch" },
		"pinch-out": { label: "Spread", icon: "gesture_spread" },
		"swipe": { label: "Swipe in", icon: "gesture_swipe" }
	})

	function controlInfo(control) {
		return root.controls.find(c => c.id === control) ?? null;
	}

	// ── what ActionPicker asks (the same calls as Mouse and Keyboard) ─────
	readonly property var shellActions: Mouse.shellActions.filter(a => a.group !== "Profiles")
	readonly property var niriActions: Mouse.niriActions
	readonly property var profiles: []
	readonly property var state: ({})
	readonly property var ownGroup: ({ id: "touchpad", label: "The touchpad", icon: "gesture_tap_button" })
	readonly property string ownKind: "touchpad"
	readonly property var ownActions: [
		{ id: "toggle", label: "Touchpad on/off", icon: "hand_back_left_off_outline", detail: "The pad stops sending anything; the same again brings it back" },
		{ id: "click-toggle", label: "Click only on/off", icon: "cursor_default_click", detail: "Touches are ignored, the click still works" },
		{ id: "power-toggle", label: "Power saving on/off", icon: "leaf", detail: "The pad looks for fingers less often while nothing touches it" },
		{ id: "calibrate", label: "Recalibrate", icon: "crosshairs", detail: "Measures the pad anew – keep the hands off it" }
	]

	function nativeLabel(control) {
		return "Nothing";
	}

	function suggestions(control, trigger) {
		if (trigger === "left" || trigger === "right")
			return [{ kind: "niri", action: trigger === "left" ? "focus-column-right" : "focus-column-left" }, { kind: "keys", keys: ["alt", trigger === "left" ? "right" : "left"] }, { kind: "shell", id: trigger === "left" ? "next" : "previous" }, { kind: "shell", id: trigger === "left" ? "volume-down" : "volume-up" }];
		if (trigger === "up" || trigger === "down")
			return [{ kind: "shell", id: trigger === "up" ? "volume-up" : "volume-down" }, { kind: "niri", action: trigger === "up" ? "focus-workspace-up" : "focus-workspace-down" }, { kind: "shell", id: "launcher" }];
		if (trigger === "pinch-in" || trigger === "pinch-out")
			return [{ kind: "niri", action: "toggle-overview" }, { kind: "shell", id: "launcher" }, { kind: "keys", keys: ["ctrl", trigger === "pinch-in" ? "minus" : "equal"] }, { kind: "shell", id: "overview" }];
		if (control.startsWith("edge-"))
			return [{ kind: "shell", id: control === "edge-right" ? "notifications" : (control === "edge-left" ? "overview" : "control") }, { kind: "shell", id: "launcher" }, { kind: "shell", id: "clipboard" }, { kind: "niri", action: "toggle-overview" }];
		return [{ kind: "shell", id: "launcher" }, { kind: "shell", id: "play" }, { kind: "shell", id: "radial" }, { kind: "niri", action: "toggle-overview" }, { kind: "shell", id: "shot-region" }, { kind: "touchpad", op: "toggle" }];
	}

	function describe(action, control) {
		if (!action) return { label: "Nothing", icon: "", plain: true };
		if (action.kind === "touchpad") {
			const a = root.ownActions.find(x => x.id === action.op);
			return { label: a?.label ?? action.op, icon: a?.icon ?? "gesture_tap_button" };
		}
		return Mouse.describe(action, control);
	}

	function test(action) {
		if (action?.kind === "shell") Mouse.runShell(action.id, action.value);
		else root.send({ op: "test", action });
	}

	function play(value) {
	}

	// ── the daemon ────────────────────────────────────────────────────────
	function send(command) {
		if (daemon.running) daemon.write(JSON.stringify(command) + "\n");
	}

	function commit() {
		saving.restart();
		pushing.restart();
	}

	Timer {
		id: saving

		interval: 400
		onTriggered: file.setText(JSON.stringify(root.config, null, "\t") + "\n")
	}

	Timer {
		id: pushing

		interval: 60
		onTriggered: root.send({ op: "config", config: root.config })
	}

	FileView {
		id: file

		path: Paths.stateFile("touchpad.json")
		blockLoading: true
		printErrors: false
		onLoaded: {
			try {
				const data = JSON.parse(text() || "{}");
				root.config = {
					device: data.device && typeof data.device === "object" ? data.device : {},
					rules: Array.isArray(data.rules) ? data.rules : [],
					options: data.options && typeof data.options === "object" ? data.options : {}
				};
			} catch (error) {
				console.warn("Touchpad: touchpad.json is not valid JSON");
			}
			root.loaded = true;
		}
		onLoadFailed: root.loaded = true
	}

	function handle(line) {
		let data;
		try {
			data = JSON.parse(line);
		} catch (error) {
			return;
		}
		switch (data.event) {
		case "device":
			root.device = data;
			root.scanned = true;
			break;
		case "touch":
			root.contacts = data.contacts ?? [];
			root.button = data.button === true;
			if (data.rate) root.rate = data.rate;
			break;
		case "fired":
			root.fired(data.rule ?? "", data.control ?? "", data.trigger ?? "");
			break;
		case "keep":
			{
				// what an action changed (touchpad on/off from a gesture or a key)
				const device = Object.assign({}, root.wanted, data.values ?? {});
				root.config = Object.assign({}, root.config, { device });
				saving.restart();
				if (data.values?.surface) Osd.show("touchpad", "Touchpad", data.values.surface === "off" ? 0 : 1, ({ on: "On", click: "Click only", off: "Off" })[data.values.surface], data.values.surface === "off" ? "hand_back_left_off_outline" : "gesture_tap");
			}
			break;
		case "calibrated":
			root.calibrating = false;
			root.calibration = { ok: data.ok === true, ms: data.ms ?? 0, message: data.message ?? "", at: Date.now() };
			break;
		case "action":
			Mouse.runShell(data.id, data.value);
			break;
		case "focus":
			root.focusApp = data.app ?? "";
			break;
		case "state":
			root.daemonState = data;
			break;
		case "error":
			root.error = data.message ?? "";
			clearError.restart();
			break;
		}
	}

	property var daemonState: ({})

	Timer {
		id: clearError

		interval: 8000
		onTriggered: root.error = ""
	}

	Connections {
		target: Niri
		enabled: daemon.running

		function onLine(text, event) {
			if (/^\{"Window/.test(text)) daemon.write(`{"op":"niri","event":${text}}\n`);
		}
	}

	Process {
		id: daemon

		running: root.enabled && root.loaded
		stdinEnabled: true
		command: ["python3", "-u", root.script]
		stdout: SplitParser {
			onRead: line => root.handle(line)
		}
		stderr: SplitParser {
			onRead: line => console.warn(line)
		}
		onRunningChanged: if (daemon.running) {
			root.send({ op: "config", config: root.config });
			if (Niri.ready) for (const line of Niri.replay()) if (/^\{"Window/.test(line)) daemon.write(`{"op":"niri","event":${line}}\n`);
			if (root.watching) root.send({ op: "watch", on: true });
		}
		onExited: {
			root.device = { online: false };
			root.contacts = [];
			root.calibrating = false;
			if (root.enabled) revive.restart();
		}
	}

	Timer {
		id: revive

		interval: 4000
		onTriggered: if (root.enabled && !daemon.running) daemon.running = true
	}
}
