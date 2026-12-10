pragma Singleton

import QtQuick
import QtMultimedia
import Quickshell
import Quickshell.Io
import "../lib/SoundPick.js" as SoundPick

// Short, quiet sounds for what happens: the buttons and shortcuts of the
// shell (`buttons`) and what the system does on its own (`system`) – a
// notification, a USB stick, a monitor, an error. Features name the moment
// (`Sounds.play("copied")`, or Haptics.play, which hands every moment on);
// the table below picks the file, from the sound pack that is chosen.
//
// A pack is a folder with one WAV for each file and a pack.json
// (scripts/sound_packs.py builds it from the pack's zip): those that may be
// passed on live in assets/sounds, the others are installed on each machine
// into ~/.local/share/pshell/sounds. What a pack lacks comes from the one in
// the shell (gibson). A pack may map moments to its own files (`moments`).
//
// What plays is set on the Sounds page of the settings: everything, only one
// of the two kinds, or nothing, how loud, and each moment on its own
// (sounds.json). Sounds never pile up: a moment of a higher rank cuts what
// still plays below it and keeps the lower ones quiet for a moment, so a
// notification is all that is heard when a device brings one along.
Singleton {
	id: root

	// rank: 0 a press, 1 a surface, 2 the result of an action, 3 the system,
	// 4 something went wrong, 5 a notification
	readonly property var moments: [
		{ id: "click", kind: "buttons", file: "tick", rank: 0, icon: "cursor_default_click", title: "Buttons", subtitle: "A button, a tile or a row is pressed" },
		{ id: "iconTap", kind: "buttons", file: "tick", rank: 0, icon: "circle_small", title: "Icon buttons", subtitle: "A small round button" },
		{ id: "row", kind: "buttons", file: "tick", rank: 0, icon: "format_list_bulleted", title: "Rows", subtitle: "A row of a list or menu" },
		{ id: "confirm", kind: "buttons", file: "tick-up", rank: 0, icon: "check", title: "Confirm", subtitle: "The main button of a dialog" },
		{ id: "danger", kind: "buttons", file: "tick-down", rank: 0, icon: "alert_outline", title: "Danger", subtitle: "A button that removes something" },
		{ id: "toggleOn", kind: "buttons", file: "tick-up", rank: 0, icon: "toggle_switch", title: "Switch on", subtitle: "A switch or a quick setting goes on" },
		{ id: "toggleOff", kind: "buttons", file: "tick-down", rank: 0, icon: "toggle_switch_off", title: "Switch off", subtitle: "A switch or a quick setting goes off" },
		{ id: "select", kind: "buttons", file: "tap", rank: 0, icon: "gesture_tap", title: "Choice", subtitle: "One of a few options is picked" },
		{ id: "navigate", kind: "buttons", file: "tap", rank: 0, icon: "arrow_right", title: "Going deeper", subtitle: "Into a folder, a submenu, the next page" },
		{ id: "open", kind: "buttons", file: "pop-up", rank: 1, icon: "arrow_expand", title: "Panel opens", subtitle: "Launcher, the panels under the bar and the shell's windows" },
		{ id: "close", kind: "buttons", file: "pop-down", rank: 1, icon: "arrow_collapse", title: "Panel closes", subtitle: "One of them goes away again" },
		{ id: "launcherOpen", kind: "buttons", file: "pop-up", rank: 1, icon: "magnify", title: "Launcher opens", subtitle: "The launcher comes up" },
		{ id: "launcherClose", kind: "buttons", file: "pop-down", rank: 1, icon: "magnify", title: "Launcher closes", subtitle: "The launcher goes away" },
		{ id: "dialogOpen", kind: "buttons", file: "pop-up", rank: 1, icon: "dock_window", title: "Dialog opens", subtitle: "A window in front of everything" },
		{ id: "dialogClose", kind: "buttons", file: "pop-down", rank: 1, icon: "window_close", title: "Dialog closes", subtitle: "It goes away again" },
		{ id: "volume", kind: "buttons", file: "pop", rank: 1, icon: "volume_high", title: "Volume keys", subtitle: "Plays at the new volume, so it can be heard how loud it is", repeat: 150 },
		{ id: "workspace", kind: "buttons", file: "tap", rank: 1, icon: "view_grid_outline", title: "Workspaces", subtitle: "The focus moves to another workspace", fallback: false },
		{ id: "captured", kind: "buttons", file: "pluck-low", rank: 2, icon: "camera", title: "Screenshot", subtitle: "A shot is taken" },
		{ id: "copied", kind: "buttons", file: "pluck", rank: 2, icon: "content_copy", title: "Copied", subtitle: "Something is on the clipboard" },
		{ id: "saved", kind: "buttons", file: "pluck", rank: 2, icon: "content_save", title: "Saved", subtitle: "A shot lands in a file" },
		{ id: "colorPicked", kind: "buttons", file: "pluck", rank: 2, icon: "eyedropper", title: "Colour picked", subtitle: "The picker took a colour" },
		{ id: "pinned", kind: "buttons", file: "pluck", rank: 2, icon: "pin", title: "Pinned", subtitle: "A shot is pinned or something lands on a shelf" },
		{ id: "filed", kind: "buttons", file: "pluck", rank: 2, icon: "folder_move_outline", title: "Files in place", subtitle: "Copied or moved, a short job" },
		{ id: "trashed", kind: "buttons", file: "pop-down", rank: 2, icon: "trash_can_outline", title: "Thrown away", subtitle: "To the trash, or deleted" },
		{ id: "recordingStarted", kind: "buttons", file: "chime-up", rank: 2, icon: "record_rec", title: "Recording starts", subtitle: "The screen recording begins" },
		{ id: "recordingStopped", kind: "buttons", file: "chime-down", rank: 2, icon: "stop_circle_outline", title: "Recording stops", subtitle: "The recording is saved" },
		{ id: "dndOn", kind: "buttons", file: "chime-down", rank: 2, icon: "bell_off", title: "Do not disturb on", subtitle: "Notifications go quiet" },
		{ id: "dndOff", kind: "buttons", file: "chime-up", rank: 2, icon: "bell_outline", title: "Do not disturb off", subtitle: "Notifications are back" },
		{ id: "listDone", kind: "buttons", file: "ready", rank: 2, icon: "check_all", title: "List done", subtitle: "The last item of a todo list is ticked" },

		{ id: "notification", kind: "system", file: "notify", rank: 5, icon: "bell_ring", title: "Notification", subtitle: "Cuts every other sound; quiet while do not disturb is on" },
		{ id: "notificationCritical", kind: "system", file: "notify-urgent", rank: 5, icon: "bell_alert", title: "Urgent notification", subtitle: "Plays during do not disturb as well" },
		{ id: "usbIn", kind: "system", file: "connect", rank: 3, icon: "usb", title: "USB device plugged in", subtitle: "A stick, a keyboard, a phone …", repeat: 1500 },
		{ id: "usbOut", kind: "system", file: "disconnect", rank: 3, icon: "usb", title: "USB device removed", subtitle: "Pulled out or powered off", repeat: 1500 },
		{ id: "driveMounted", kind: "system", file: "ready", rank: 3, icon: "usb_flash_drive", title: "Drive ready", subtitle: "A USB stick or card is mounted and can be opened" },
		{ id: "driveUnmounted", kind: "system", file: "eject", rank: 3, icon: "eject", title: "Drive ejected", subtitle: "Unmounted – safe to pull out" },
		{ id: "displayIn", kind: "system", file: "display-on", rank: 3, icon: "monitor", title: "Monitor connected", subtitle: "A screen shows up" },
		{ id: "displayOut", kind: "system", file: "display-off", rank: 3, icon: "monitor_off", title: "Monitor disconnected", subtitle: "A screen goes away" },
		{ id: "bluetoothIn", kind: "system", file: "connect", rank: 3, icon: "bluetooth_connect", title: "Bluetooth connected", subtitle: "Headphones, a mouse, a controller …" },
		{ id: "bluetoothOut", kind: "system", file: "disconnect", rank: 3, icon: "bluetooth_off", title: "Bluetooth disconnected", subtitle: "A device drops off" },
		{ id: "phoneIn", kind: "system", file: "connect", rank: 3, icon: "cellphone", title: "Phone connected", subtitle: "The phone app is there", plugin: "phone" },
		{ id: "phoneOut", kind: "system", file: "disconnect", rank: 3, icon: "cellphone", title: "Phone gone", subtitle: "The phone app lost the shell", plugin: "phone" },
		{ id: "mouseAway", kind: "system", file: "pop-up", rank: 3, icon: "mouse", title: "Mouse goes away", subtitle: "Over to the other PC", plugin: "pc-mouse" },
		{ id: "mouseHome", kind: "system", file: "pop-down", rank: 3, icon: "mouse", title: "Mouse comes back", subtitle: "Back from the other PC", plugin: "pc-mouse" },
		{ id: "chargerIn", kind: "system", file: "ready", rank: 3, icon: "power_plug", title: "Charger plugged in", subtitle: "The battery charges", plugin: "battery" },
		{ id: "chargerOut", kind: "system", file: "pop-down", rank: 3, icon: "power_plug_off", title: "Charger pulled", subtitle: "Back on battery", plugin: "battery" },
		{ id: "batteryLow", kind: "system", file: "warn", rank: 4, icon: "battery_alert", title: "Battery low", subtitle: "At 15 % and again at 5 %", plugin: "battery" },
		{ id: "networkUp", kind: "system", file: "tick-up", rank: 3, icon: "wifi", title: "Online", subtitle: "The network is back", fallback: false },
		{ id: "networkDown", kind: "system", file: "tick-down", rank: 3, icon: "wifi_off", title: "Offline", subtitle: "The network is gone", fallback: false },
		{ id: "error", kind: "system", file: "error", rank: 4, icon: "alert_circle_outline", title: "Error", subtitle: "Something failed, a wrong password, niri said no" },
		{ id: "denied", kind: "system", file: "error", rank: 4, icon: "lock_outline", title: "Wrong password", subtitle: "The lock screen or a password dialog" },
		{ id: "attention", kind: "system", file: "warn", rank: 4, icon: "alert", title: "Question", subtitle: "Something waits for an answer (a Bluetooth pairing …)" },
		{ id: "taskDone", kind: "system", file: "ready", rank: 3, icon: "check_all", title: "Done", subtitle: "Updates, a longer job that finished" },
		{ id: "sent", kind: "system", file: "ready", rank: 3, icon: "send", title: "Sent", subtitle: "Files went to a server or a chat" },
		{ id: "received", kind: "system", file: "ready", rank: 3, icon: "tray_arrow_down", title: "Received", subtitle: "Files came from another PC or the phone" },
		{ id: "download", kind: "system", file: "ready", rank: 3, icon: "download", title: "Download finished", subtitle: "The browser has the file", plugin: "downloads" },
		{ id: "gameStart", kind: "system", file: "ready", rank: 3, icon: "gamepad_variant", title: "Game started", subtitle: "Its window is there", plugin: "games" },
		{ id: "reminder", kind: "system", file: "reminder", rank: 3, icon: "cup_water", title: "Reminder", subtitle: "Time to stretch, drink or rest the eyes", plugin: "breaks" },
		{ id: "locked", kind: "system", file: "lock", rank: 3, icon: "lock", title: "Locked", subtitle: "The screen locks", plugin: "lock-screen" },
		{ id: "unlocked", kind: "system", file: "unlock", rank: 3, icon: "lock_open_variant", title: "Unlocked", subtitle: "Welcome back", plugin: "lock-screen" },
		{ id: "suspend", kind: "system", file: "chime-down", rank: 3, icon: "sleep", title: "Suspend", subtitle: "The PC goes to sleep" },
		{ id: "startup", kind: "system", file: "startup", rank: 3, icon: "power", title: "Start", subtitle: "Once when the session starts, not on a reload" }
	].filter(moment => !moment.plugin || Plugins.on(moment.plugin))

	readonly property var byId: {
		const map = {};
		for (const moment of root.moments) map[moment.id] = moment;
		return map;
	}

	// other names features use for one of the moments (those of Haptics)
	readonly property var aliases: ({
		taskFailed: "error",
		wrongPassword: "denied"
	})

	// ── settings (sounds.json) ─────────────────────────────────────────────
	// "all" | "buttons" | "system" | "off"
	property string mode: "all"
	property real volume: 0.6
	// while do not disturb is on, the system is quiet but for errors, urgent
	// notifications and what waits for an answer
	property bool quietDnd: true
	// moment → on, where it differs from the moment's fallback
	property var switches: ({})
	// the sound pack
	property string pack: "gibson"

	readonly property bool active: Plugins.on("sounds") && root.mode !== "off"

	function kindOn(kind) {
		return root.active && (root.mode === "all" || root.mode === kind);
	}

	function fallback(id) {
		return root.byId[id]?.fallback !== false;
	}

	function enabled(id) {
		const switched = root.switches[id];
		return switched !== undefined ? switched === true : root.fallback(id);
	}

	// would play now, mode and switch considered
	function audible(id) {
		const moment = root.byId[id];
		return !!moment && root.kindOn(moment.kind) && root.enabled(id);
	}

	readonly property bool modified: Object.keys(root.switches).length > 0

	function setMode(mode) {
		root.mode = mode;
		root.save();
	}

	function setVolume(volume) {
		root.volume = Math.max(0, Math.min(1, volume));
		saving.restart();
	}

	function setQuietDnd(on) {
		root.quietDnd = !!on;
		root.save();
	}

	function setEnabled(id, on) {
		const next = Object.assign({}, root.switches);
		if (!!on === root.fallback(id)) delete next[id];
		else next[id] = !!on;
		root.switches = next;
		root.save();
	}

	function resetSwitches() {
		root.switches = {};
		root.save();
	}

	// a pack is heard at once: a click, a switch, a notification
	function setPack(id) {
		root.pack = id;
		root.save();
		demo.restart();
	}

	function save() {
		file.setText(JSON.stringify({ mode: root.mode, volume: root.volume, quietDnd: root.quietDnd, pack: root.pack, switches: root.switches }, null, "\t") + "\n");
	}

	function load(text) {
		try {
			const data = JSON.parse(text || "{}");
			root.mode = ["all", "buttons", "system", "off"].includes(data.mode) ? data.mode : "all";
			root.volume = typeof data.volume === "number" ? Math.max(0, Math.min(1, data.volume)) : 0.6;
			root.quietDnd = data.quietDnd !== false;
			root.pack = typeof data.pack === "string" && data.pack !== "" ? data.pack : "gibson";
			root.switches = data.switches && typeof data.switches === "object" && !Array.isArray(data.switches) ? data.switches : {};
		} catch (error) {
			console.warn("Sounds: sounds.json is not valid JSON");
		}
	}

	// a slider writes once it rests
	Timer {
		id: saving

		interval: 400
		onTriggered: root.save()
	}

	FileView {
		id: file

		path: Paths.stateFile("sounds.json")
		blockLoading: true
		printErrors: false
		watchChanges: true
		onFileChanged: reload()
		onLoaded: root.load(text())
	}

	// ── playing ────────────────────────────────────────────────────────────
	function play(event) {
		if (!root.active) return;
		const id = root.aliases[event] ?? event;
		const moment = root.byId[id];
		if (!moment || !root.audible(id)) return;
		if (moment.kind === "system" && root.quietDnd && Notifs.dnd && id !== "notificationCritical" && moment.rank < 4) return;
		root.sound(moment);
	}

	// the moment's sound whatever the settings say (the settings page)
	function preview(id) {
		const moment = root.byId[id];
		if (moment) root.sound(moment, true);
	}

	// the last sound: what plays, and since when it keeps lower ones quiet
	property var last: ({ rank: -1, at: 0, effect: null })
	property var heard: ({})

	function hold(rank) {
		return rank >= 5 ? 1200 : (rank >= 3 ? 400 : (rank === 2 ? 250 : 80));
	}

	function sound(moment, forced) {
		const effect = root.effects[root.fileFor(moment)];
		if (!effect) return;
		const now = Date.now();
		if (!forced) {
			// the same moment again right away (a hub with three devices, two
			// features reporting one error)
			if (now - (root.heard[moment.id] ?? 0) < (moment.repeat ?? 120)) return;
			if (now - root.last.at < root.hold(root.last.rank) && root.last.rank > moment.rank) return;
		}
		if (root.last.effect && root.last.effect !== effect && root.last.rank < moment.rank && root.last.effect.playing) root.last.effect.stop();
		const heard = Object.assign({}, root.heard);
		heard[moment.id] = now;
		root.heard = heard;
		root.last = { rank: moment.rank, at: now, effect: effect };
		effect.stop();
		// a pack that was just picked may still be loading
		if (effect.status === SoundEffect.Ready) effect.play();
		else effect.waiting = true;
	}

	SequentialAnimation {
		id: demo

		ScriptAction {
			script: root.preview("click")
		}
		PauseAnimation {
			duration: 260
		}
		ScriptAction {
			script: root.preview("toggleOn")
		}
		PauseAnimation {
			duration: 420
		}
		ScriptAction {
			script: root.preview("notification")
		}
	}

	// ── packs ──────────────────────────────────────────────────────────────
	// installed: [{ id, name, author, url, license, description, builtin, sounds, dir }]
	property var packs: []
	// known but not installed here: [{ …, zip }], zip: where it lies in ~/Downloads
	property var available: []
	readonly property var current: root.packs.find(entry => entry.id === root.pack) ?? root.packs.find(entry => entry.id === "gibson") ?? null
	// the pack being installed, and what went wrong last time
	property string installing: ""
	property string installError: ""

	// a pack may say for itself which file plays what (`moments` in pack.json)
	function fileFor(moment) {
		return root.current?.moments?.[moment.id] ?? moment.file;
	}

	function fileOf(name) {
		const dir = root.current && (root.current.sounds ?? []).includes(name) ? root.current.dir : `${Paths.assets}/sounds/gibson`;
		return `file://${dir}/${name}.wav`;
	}

	// the shell's own pack, where what a pack lacks comes from
	readonly property var shellPack: root.packs.find(entry => entry.id === "gibson") ?? ({ id: "gibson", name: "Gibson", dir: `${Paths.assets}/sounds/gibson`, sounds: [] })

	// the pack a moment's sound comes from now (core/lib/SoundPick.js)
	function sourceOf(id) {
		const moment = root.byId[id];
		return moment ? SoundPick.pick(root.current, root.shellPack, moment).pack : null;
	}

	// a pack heard before it is chosen (the phone's Sounds page): a click, a
	// switch, a notification, played by PipeWire at the volume set
	function previewPack(id) {
		const pack = root.packs.find(entry => entry.id === id);
		if (!pack) return false;
		packDemo.running = false;
		packDemo.command = ["sh", "-c", 'v="$1"; shift; for f; do pw-play --volume "$v" "$f"; sleep 0.12; done', "sh", String(root.gain)]
			.concat(SoundPick.demo(pack, root.shellPack, root.byId));
		packDemo.running = true;
		return true;
	}

	Process {
		id: packDemo
	}

	function refreshPacks() {
		if (!lister.running) lister.running = true;
	}

	function install(entry) {
		if (root.installing !== "" || !entry?.zip) return;
		root.installing = entry.id;
		root.installError = "";
		installer.command = ["python3", `${Paths.scripts}/sound_packs.py`, "install", entry.zip];
		installer.running = true;
	}

	function remove(id) {
		if (root.pack === id) root.setPack("gibson");
		Quickshell.execDetached(["python3", `${Paths.scripts}/sound_packs.py`, "remove", id]);
		refreshLater.restart();
	}

	Component.onCompleted: root.refreshPacks()

	Process {
		id: lister

		command: ["python3", `${Paths.scripts}/sound_packs.py`, "list"]
		stdout: StdioCollector {
			onStreamFinished: {
				try {
					const data = JSON.parse(String(text));
					root.packs = Array.isArray(data.packs) ? data.packs : [];
					root.available = Array.isArray(data.available) ? data.available : [];
				} catch (error) {
					console.warn("Sounds: sound_packs.py list said no JSON");
				}
			}
		}
	}

	Process {
		id: installer

		stderr: StdioCollector {
			id: installErrors
		}
		onExited: code => {
			const id = root.installing;
			root.installing = "";
			if (code === 0) {
				root.pack = id;
				root.save();
				pickedLater.restart();
			} else {
				root.installError = String(installErrors.text).trim().split("\n").pop() || "Could not build the pack";
			}
			root.refreshPacks();
		}
	}

	Timer {
		id: refreshLater

		interval: 600
		onTriggered: root.refreshPacks()
	}

	// a freshly installed pack is heard once the list knows it
	Timer {
		id: pickedLater

		interval: 900
		onTriggered: demo.restart()
	}

	// a loudness that sounds even along the slider
	readonly property real gain: Math.pow(root.volume, 1.6)

	// file name → SoundEffect, one each, loaded once
	property var effects: ({})
	// the effects (and Qt Multimedia with them) come after the shell is up,
	// a few at a time: building all of them held up the start
	property bool loading: false

	Timer {
		running: true
		interval: 400
		onTriggered: root.loading = true
	}

	Instantiator {
		asynchronous: true
		model: {
			if (!root.loading) return [];
			const files = [];
			for (const moment of root.moments) {
				const name = root.fileFor(moment);
				if (!files.includes(name)) files.push(name);
			}
			return files;
		}

		delegate: SoundEffect {
			required property string modelData
			// played before it had loaded: plays once it has
			property bool waiting: false

			source: root.fileOf(modelData)
			volume: root.gain
			onStatusChanged: if (status === SoundEffect.Ready && waiting) {
				waiting = false;
				play();
			}
		}

		// built a few at a time: one taken back before it was done is null
		onObjectAdded: (index, object) => {
			if (!object) return;
			const effects = Object.assign({}, root.effects);
			effects[object.modelData] = object;
			root.effects = effects;
		}
		onObjectRemoved: (index, object) => {
			if (!object) return;
			const effects = Object.assign({}, root.effects);
			if (effects[object.modelData] === object) delete effects[object.modelData];
			root.effects = effects;
		}
	}

	// ── what the system does on its own ─────────────────────────────────────
	// The watchers below learn how things are for a few seconds after the
	// shell starts before they say anything, so a reload is silent.
	property bool settled: false

	Timer {
		running: true
		interval: 5000
		onTriggered: root.settled = true
	}

	// A list of names that changed: what came, what went
	function compare(before, after, cameId, wentId) {
		if (!root.settled || before === after) return;
		const old = before === "" ? [] : before.split("\n");
		const now = after === "" ? [] : after.split("\n");
		if (now.some(name => !old.includes(name))) root.play(cameId);
		else if (old.some(name => !now.includes(name))) root.play(wentId);
	}

	// monitors
	readonly property string screenNames: Quickshell.screens.map(screen => String(screen.name)).sort().join("\n")
	property string knownScreens: root.screenNames
	onScreenNamesChanged: {
		root.compare(root.knownScreens, root.screenNames, "displayIn", "displayOut");
		root.knownScreens = root.screenNames;
	}

	// Bluetooth devices
	readonly property string bluetoothDevices: Plugins.on("bluetooth") ? Bluetooth.connected.map(device => device.address).sort().join("\n") : ""
	property string knownBluetooth: root.bluetoothDevices
	onBluetoothDevicesChanged: {
		if (Plugins.on("bluetooth")) root.compare(root.knownBluetooth, root.bluetoothDevices, "bluetoothIn", "bluetoothOut");
		root.knownBluetooth = root.bluetoothDevices;
	}

	// the network
	readonly property bool online: Plugins.on("network") && Network.type !== "offline"
	onOnlineChanged: if (root.settled && Plugins.on("network")) root.play(root.online ? "networkUp" : "networkDown")

	// niri, or the key binds, said no to a change of the settings window
	readonly property bool refused: Plugins.on("niri-settings") && (NiriSettings.error !== "" || Keybinds.error !== "")
	onRefusedChanged: if (root.refused) root.play("error")

	// the lock screen
	readonly property bool locked: Session.locked
	onLockedChanged: if (root.settled && !Session.sleeping) root.play(root.locked ? "locked" : "unlocked")

	// the phone app
	readonly property bool phone: Plugins.on("phone") && Phone.connected
	onPhoneChanged: if (root.settled) root.play(root.phone ? "phoneIn" : "phoneOut")

	// the charger and the battery
	readonly property string battery: Plugins.on("battery") ? SysStats.batteryStatus : ""
	readonly property bool charging: root.battery !== "" && root.battery !== "Discharging"
	onChargingChanged: if (root.settled && root.battery !== "") root.play(root.charging ? "chargerIn" : "chargerOut")
	readonly property int batteryStep: {
		if (root.battery !== "Discharging" || SysStats.batteryPercent < 0) return 0;
		return SysStats.batteryPercent <= 5 ? 2 : (SysStats.batteryPercent <= 15 ? 1 : 0);
	}
	onBatteryStepChanged: if (root.settled && root.batteryStep > 0) root.play("batteryLow")

	// the focused workspace
	readonly property string workspace: {
		const focused = Niri.workspaces.find(ws => ws.is_focused);
		return focused ? String(focused.id) : "";
	}
	onWorkspaceChanged: if (root.settled && root.workspace !== "") root.play("workspace")

	// panels and modals; reminders that open one bring their own sound
	readonly property string surface: Popups.modal !== "" ? `modal:${Popups.modal}` : (Popups.current !== "" ? Popups.current : "")
	property string knownSurface: ""
	onSurfaceChanged: {
		const before = root.knownSurface;
		root.knownSurface = root.surface;
		if (!root.settled) return;
		const quiet = ["modal:eyerest", "modal:stretch"];
		if (quiet.includes(before) || quiet.includes(root.surface)) return;
		const kind = surface => surface.startsWith("modal:") ? "dialog" : (surface === "launcher" ? "launcher" : "");
		if (before === "" && root.surface !== "") root.play(kind(root.surface) ? `${kind(root.surface)}Open` : "open");
		else if (before !== "" && root.surface === "") root.play(kind(before) ? `${kind(before)}Close` : "close");
	}

	// USB devices: udev tells about every one that comes or goes, a line
	// each ("UDEV [12.3] add /devices/…/1-2 (usb)"); only whole devices, not
	// their interfaces, and what a hub brings along counts once (`repeat`)
	Process {
		running: root.kindOn("system") && (root.enabled("usbIn") || root.enabled("usbOut"))
		command: ["udevadm", "monitor", "--udev", "--subsystem-match=usb/usb_device"]
		stdout: SplitParser {
			onRead: line => {
				const action = (String(line).match(/^UDEV\s+\[[^\]]*\]\s+(\w+)/) ?? [])[1];
				if (action === "add") root.play("usbIn");
				else if (action === "remove") root.play("usbOut");
			}
		}
	}

	// drives: a removable one mounted where file managers mount them
	Process {
		running: root.kindOn("system") && (root.enabled("driveMounted") || root.enabled("driveUnmounted"))
		command: ["findmnt", "--poll", "--pairs", "--noheadings", "--output", "ACTION,SOURCE,TARGET"]
		stdout: SplitParser {
			onRead: line => {
				const field = name => (String(line).match(new RegExp(`${name}="([^"]*)"`)) ?? [])[1] ?? "";
				if (!/^\/dev\/(sd|mmcblk)/.test(field("SOURCE"))) return;
				if (!/^\/(run\/media|media|mnt)\//.test(field("TARGET"))) return;
				if (field("ACTION") === "mount") root.play("driveMounted");
				else if (field("ACTION") === "umount") root.play("driveUnmounted");
			}
		}
	}

	// once a session: the runtime directory is new after every login
	Process {
		id: greeting

		running: true
		command: ["sh", "-c", 'mkdir -p "$1" && if [ -e "$1/sounds-greeted" ]; then echo no; else touch "$1/sounds-greeted"; echo yes; fi', "sh", Paths.runtime]
		stdout: StdioCollector {
			onStreamFinished: if (String(text).trim() === "yes") greet.start()
		}
	}

	// after the effects have loaded and the screen has come up
	Timer {
		id: greet

		interval: 1500
		onTriggered: root.play("startup")
	}
}
