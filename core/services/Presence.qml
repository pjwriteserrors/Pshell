pragma Singleton

import QtQuick
import Quickshell
import Quickshell.Wayland
import "../lib/WatchAway.js" as WatchAway

// Where the user is, for where notifications ring: at the PC, at the phone,
// or at neither (then the watch). This PC tells pshell-core whether somebody
// sits at it and whether the watch gets notifications through it
// (`PUT /api/presence/self`); core puts that together with the phone's word
// and tells every device of the member (event `presence`, docs/core.md
// "Presence"). Without core the phone's own status over the link stands in.
Singleton {
	id: root

	readonly property bool atPc: WatchAway.atPc(Session.locked, minute.isIdle, held.isIdle, hours.isIdle, KeepAwake.holding)
	// the phone in hand, or put away less than 30 s ago: core's word, else the link's
	readonly property bool atPhone: root.fromCore ? root.core.atPhone === true : root.phoneHere
	readonly property bool phoneHere: Phone.reachable && WatchAway.atPhone(Phone.status, Phone.watch?.phone ?? null, root.now)
	// "pc" | "phone" | "away"
	readonly property string where: root.atPc ? "pc" : root.atPhone ? "phone" : "away"
	// the watch gets notifications through this PC, or through the phone (the Health app holds it)
	readonly property bool watch: Amazfit.enabled && Amazfit.option("notify", true) && (Amazfit.zeppReady || WatchAway.phoneState(Amazfit.phoneSide, root.now).owner)
	// this PC's mirror mode (core/phone/NotificationsTopic.qml)
	property string mirror: "away"

	// what core said: { atPc, atPhone, watch, quiet, where }
	property var core: null
	readonly property bool fromCore: Netcore.online && Netcore.linked && root.core !== null

	property double now: Date.now()
	// when atPc last changed (epoch ms)
	property double since: Date.now()

	onAtPcChanged: {
		root.since = Date.now();
		report.restart();
	}
	onWatchChanged: report.restart()
	onMirrorChanged: report.restart()

	// atPhone runs out 30 s after the phone was put away
	Timer {
		interval: 5000
		repeat: true
		running: Phone.reachable && Phone.status?.inUse === false && root.now - Number(Phone.status?.since ?? 0) < 40000
		onTriggered: root.now = Date.now()
	}

	Connections {
		target: Phone

		function onStatusChanged() {
			root.now = Date.now();
		}
	}

	// ── to core ────────────────────────────────────────────────────────────
	// a change at once (gathered for a moment), and again every minute while
	// it matters: a word older than 150 s counts for nothing in core
	Timer {
		id: report

		interval: 300
		onTriggered: root.tell()
	}

	Timer {
		interval: 60000
		repeat: true
		running: Netcore.online && (root.atPc || root.watch)
		onTriggered: root.tell()
	}

	function tell() {
		if (!Netcore.online) return;
		Netcore.call("PUT", "/api/presence/self", { here: root.atPc, since: root.since, watch: root.watch, mirror: root.mirror }, (data, error) => {
			if (!error && data) root.core = data;
		});
	}

	Connections {
		target: Netcore

		function onOnlineChanged() {
			if (Netcore.online) root.tell();
			else root.core = null;
		}
	}

	Connections {
		target: Nas

		function onCoreEvent(message) {
			if (message.type === "presence") root.core = message;
			else if (message.type === "hello" || (message.type === "link" && message.linked)) report.restart();
		}
	}

	Component.onCompleted: report.restart()

	IdleMonitor {
		id: minute

		timeout: 60
		respectInhibitors: false
	}

	IdleMonitor {
		id: held

		timeout: 60
		respectInhibitors: true
	}

	IdleMonitor {
		id: hours

		timeout: 3 * 3600
		respectInhibitors: false
	}
}
