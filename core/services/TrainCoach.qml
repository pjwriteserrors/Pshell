pragma Singleton

import QtQuick
import Quickshell
import Quickshell.Io

// The PC as the workout's coach (plugin "train-coach", docs/health-app.md).
// The Health app runs the session and sends its state through the phone
// daemon (scripts/phone/pshell_phone/features/train.py, topic "train"); this
// shows it big on one screen (core/views/train/TrainCoach.qml) from the first
// message to the end, starts the workout playlist in the music player when
// the phone asks for it and pauses it at the end. Set done, +30 s, skip,
// pause, resume and end go back to the phone (train.act). A new card the phone shows here
// (train.card) stays a few seconds (core/views/train/TrainCard.qml).
Singleton {
	id: root

	readonly property bool enabled: Plugins.on("train-coach") && Phone.enabled

	// { id, day, started, exercise, name, index, total, set, sets, reps, kg,
	// hold, logged, rest_until, rest_total, rest_held, paused, paused_since, hr,
	// next, done_sets, total_sets, device, playlist_name?, playlist_path? }; null while no workout runs
	property var session: null
	property bool hidden: false
	// the screen it opened on (its name)
	property string screenName: ""
	// { name, rarity, sub, number, frame, foil, kick } while one is shown
	property var card: null
	property bool musicStarted: false
	property string musicName: ""

	readonly property bool open: root.enabled && root.session !== null && !root.hidden
	property real now: Date.now()
	readonly property bool resting: (root.session?.rest_until ?? 0) > root.now
	readonly property int restLeft: root.resting ? Math.ceil((root.session.rest_until - root.now) / 1000) : 0
	readonly property bool paused: root.session?.paused === true
	readonly property int pausedSecs: root.paused ? Math.max(0, Math.floor((root.now - (root.session.paused_since ?? root.now)) / 1000)) : 0
	readonly property int restHeld: root.paused ? Math.ceil((root.session.rest_held ?? 0) / 1000) : 0

	Timer {
		running: root.session !== null
		interval: 200
		repeat: true
		onTriggered: root.now = Date.now()
	}

	Connections {
		target: Phone
		enabled: root.enabled

		function onEvent(topic, name, data, device) {
			if (topic !== "train") return;
			if (name === "coach") root.take(data);
			else if (name === "end") root.finish(String(data.id ?? ""));
			else if (name === "card") root.showCard(data);
		}

		// after a reload of the shell or the daemon: the workout that runs now
		function onConnectedChanged() {
			root.ask();
		}
	}

	onEnabledChanged: {
		if (root.enabled) root.ask();
		else root.finish("");
	}
	Component.onCompleted: root.ask()

	function ask() {
		if (!root.enabled || !Phone.connected) return;
		Phone.call("train", "get", {}, data => {
			if (data?.session) root.take(data.session, true);
		});
	}

	// resumed: one that already ran before a reload (its music was started then)
	function take(data, resumed) {
		if (!data?.id) return;
		const fresh = root.session === null || root.session.id !== data.id;
		root.now = Date.now();
		root.session = data;
		if (!fresh) return;
		root.hidden = false;
		root.screenName = String(Popups.focusedScreen()?.name ?? Quickshell.screens[0]?.name ?? "");
		if (resumed) {
			root.musicName = String(data.playlist_name ?? "");
			root.musicStarted = !!data.playlist_path;
		} else if (data.playlist_path) root.startMusic(String(data.playlist_path), String(data.playlist_name ?? ""));
	}

	function finish(id) {
		if (root.session === null || (id && id !== root.session.id)) return;
		if (root.musicStarted && Music.playing) Music.pause();
		root.musicStarted = false;
		root.musicName = "";
		root.session = null;
		root.hidden = false;
	}

	function startMusic(path, name) {
		if (!Music.enabled) return;
		Music.request("open", { paths: [path], index: 0 });
		root.musicStarted = true;
		root.musicName = name;
	}

	// done | more | skip | end | pause | resume, answered by the phone with a new state
	function act(action) {
		if (root.session === null) return;
		Phone.call("train", "act", { action: action });
	}

	function show() {
		if (root.session !== null) root.hidden = false;
	}

	function hide() {
		root.hidden = true;
	}

	function showCard(data) {
		if (!data?.name) return;
		root.card = data;
		cardTimer.restart();
	}

	function closeCard() {
		cardTimer.stop();
		root.card = null;
	}

	Timer {
		id: cardTimer

		interval: 9000
		onTriggered: root.card = null
	}

	IpcHandler {
		target: "train"

		function done(): void {
			root.act("done");
		}

		function more(): void {
			root.act("more");
		}

		function skip(): void {
			root.act("skip");
		}

		function pause(): void {
			root.act(root.paused ? "resume" : "pause");
		}

		function end(): void {
			root.act("end");
		}

		function open(): void {
			root.show();
		}

		function close(): void {
			root.hide();
		}

		function state(): string {
			return JSON.stringify({ session: root.session, hidden: root.hidden, rest: root.restLeft });
		}
	}
}
