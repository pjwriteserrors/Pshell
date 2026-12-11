pragma Singleton

import QtQuick
import Quickshell
import Quickshell.Io
import Quickshell.Services.Notifications
import qs.style.theme

// Notification server, grouped history for the notification center and the
// transient toast stack. Internal messages (e.g. theme task progress) can be
// pushed as toasts without a D-Bus notification behind them.
Singleton {
	id: root

	property int nextToastId: 0
	property var toasts: []
	// toasts of the same program (or the same part of the shell) share one
	// card, newest first; the stacks keep the order they first came in
	readonly property var stacks: {
		const byKey = {};
		const order = [];
		for (const toast of root.toasts) {
			if (!byKey[toast.stackKey]) {
				byKey[toast.stackKey] = { key: toast.stackKey, toasts: [] };
				order.push(byKey[toast.stackKey]);
			}
			byKey[toast.stackKey].toasts.unshift(toast);
		}
		return order;
	}
	readonly property int maxStacks: 5

	// ── look of the toasts ─────────────────────────────────────────────────
	readonly property var toastStyles: [
		{ id: "card", label: "Card" },
		{ id: "accent", label: "Accent" },
		{ id: "compact", label: "Compact" },
		{ id: "floating", label: "Floating" }
	]
	property string toastStyle: "card"

	function setToastStyle(style) {
		if (!root.toastStyles.some(entry => entry.id === style) || style === root.toastStyle) return;
		root.toastStyle = style;
		looks.setText(JSON.stringify({ style: style }, null, 2));
	}

	FileView {
		id: looks

		path: Paths.stateFile("toasts.json")
		blockLoading: true
		printErrors: false
		onLoaded: {
			try {
				const style = String(JSON.parse(String(text() || "{}")).style || "");
				if (root.toastStyles.some(entry => entry.id === style)) root.toastStyle = style;
			} catch (error) {}
		}
	}
	property var groups: []
	readonly property int count: root.groups.length

	// ── do not disturb ─────────────────────────────────────────────────────
	// Notifications still land in the list, only toasts and haptics pause.
	// Critical ones always come through.
	property bool dndManual: false
	// the rhymes window has the keyboard and asks for quiet (Rhymes.qml sets it)
	property bool writingQuiet: false
	property bool dndWhileTracking: true
	property bool dndFullscreen: true
	property bool dndSharing: true
	property bool dndMeetings: true
	readonly property bool trackingNow: QtrackTimer.tracking && !QtrackTimer.paused
	// a screencast of someone else than the shell's own live pins
	readonly property bool sharing: Niri.casts.some(cast => cast.is_active && !Screenshot.liveNodes.includes(Number(cast.pw_node_id)))
	// a focus session of the Work app (focus.json, written by the sync's qtrack
	// adapter): quiet until it ends
	property real focusUntil: 0
	property bool focusDnd: false
	property real focusNow: Date.now()
	readonly property bool focusing: root.focusDnd && root.focusUntil > root.focusNow
	readonly property bool dndAuto: root.focusing || (root.dndWhileTracking && root.trackingNow) || (root.dndFullscreen && Niri.focusedFullscreen) || (root.dndSharing && root.sharing) || (root.dndMeetings && MsCalendar.inMeeting) || (GameMode.active && GameMode.quietNotifications) || root.writingQuiet
	// switched off by hand while a rule applied: stays off until the rule ends
	property bool dndAutoSuppressed: false
	readonly property bool dnd: Plugins.on("dnd") && (root.dndManual || (root.dndAuto && !root.dndAutoSuppressed))
	readonly property string dndReason: {
		if (root.dndManual) return "On";
		if (!root.dnd) return "Off";
		if (root.focusing) return "Focus";
		if (root.dndSharing && root.sharing) return "Sharing";
		if (root.dndMeetings && MsCalendar.inMeeting) return "Meeting";
		return root.dndFullscreen && Niri.focusedFullscreen ? "Fullscreen" : "Tracking";
	}

	onDndAutoChanged: if (!root.dndAuto) root.dndAutoSuppressed = false

	FileView {
		path: Plugins.on("dnd") ? Paths.stateFile("focus.json") : ""
		watchChanges: true
		printErrors: false
		onFileChanged: reload()
		onLoaded: {
			let data = {};
			try {
				data = JSON.parse(String(text() || "{}")) || {};
			} catch (error) {}
			root.focusUntil = Number(data.until) || 0;
			root.focusDnd = data.dnd !== false && root.focusUntil > 0;
			root.focusNow = Date.now();
		}
		onLoadFailed: {
			root.focusUntil = 0;
			root.focusDnd = false;
		}
	}

	// ends the focus session's quiet when its time is up
	Timer {
		running: root.focusing
		repeat: true
		interval: Math.max(1000, Math.min(60000, root.focusUntil - root.focusNow + 500))
		onTriggered: root.focusNow = Date.now()
	}

	function setDnd(on) {
		if (!Plugins.on("dnd") || !!on === root.dnd) return;
		if (on) {
			root.dndManual = true;
		} else {
			root.dndManual = false;
			root.dndAutoSuppressed = root.dndAuto;
		}
		Haptics.play(on ? "dndOn" : "dndOff");
		root.persist();
	}

	function toggleDnd() {
		root.setDnd(!root.dnd);
	}

	function setDndRule(rule, on) {
		if (rule === "tracking") root.dndWhileTracking = !!on;
		else if (rule === "fullscreen") root.dndFullscreen = !!on;
		else if (rule === "sharing") root.dndSharing = !!on;
		else if (rule === "meetings") root.dndMeetings = !!on;
		root.persist();
	}

	function persist() {
		settings.setText(JSON.stringify({
			dnd: root.dndManual,
			whileTracking: root.dndWhileTracking,
			fullscreen: root.dndFullscreen,
			sharing: root.dndSharing,
			meetings: root.dndMeetings
		}, null, 2));
	}

	FileView {
		id: settings

		path: Paths.stateFile("dnd.json")
		blockLoading: true
		printErrors: false
		onLoaded: {
			try {
				const data = JSON.parse(String(text() || "{}"));
				root.dndManual = data.dnd === true;
				root.dndWhileTracking = data.whileTracking !== false;
				root.dndFullscreen = data.fullscreen !== false;
				root.dndSharing = data.sharing !== false;
				root.dndMeetings = data.meetings !== false;
			} catch (error) {}
		}
	}

	function toastDuration(expireTimeout) {
		if (expireTimeout <= 0) return 5000;
		return expireTimeout < 1000 ? expireTimeout * 1000 : expireTimeout;
	}

	function appKey(notification) {
		const parts = [];
		if (notification.appName) parts.push(notification.appName);
		if (notification.appIcon) parts.push(notification.appIcon);
		if (notification.desktopEntry) parts.push(notification.desktopEntry);
		if (parts.length === 0) return String(notification.id);
		return parts.join("::");
	}

	function snapshot(notification) {
		return {
			notificationId: notification.id,
			appKey: root.appKey(notification),
			appName: notification.appName || "Notification",
			summary: notification.summary || notification.appName || "Notification",
			body: notification.body || "",
			urgency: notification.urgency,
			progressValue: notification.hints.value !== undefined ? Number(notification.hints.value) : -1,
			image: notification.image || "",
			appIcon: notification.appIcon || "",
			hasInlineReply: notification.hasInlineReply,
			inlineReplyPlaceholder: notification.inlineReplyPlaceholder || "Reply",
			timestamp: Date.now(),
			active: true
		};
	}

	function formatTime(timestamp) {
		const delta = Math.max(0, Date.now() - Number(timestamp || 0));
		if (delta < 60000) return "now";
		if (delta < 3600000) return `${Math.floor(delta / 60000)} min`;
		return Qt.formatDateTime(new Date(timestamp), "HH:mm");
	}

	function addGroup(notification, snap) {
		const groups = root.groups.slice();
		let existingIndex = -1;
		for (let i = 0; i < groups.length; i += 1) {
			if (groups[i].key === snap.appKey) {
				existingIndex = i;
				break;
			}
		}

		let group;
		if (existingIndex >= 0) {
			group = groups[existingIndex];
			group.notifications = [snap].concat(group.notifications);
			group.latestSnapshot = snap;
			group.latestNotification = notification;
			group.latestNotificationId = snap.notificationId;
			group.appName = snap.appName;
			group.appIcon = snap.appIcon;
			group.image = snap.image;
			group.urgency = snap.urgency;
			groups.splice(existingIndex, 1);
		} else {
			group = {
				key: snap.appKey,
				appName: snap.appName,
				appIcon: snap.appIcon,
				image: snap.image,
				urgency: snap.urgency,
				expanded: false,
				latestSnapshot: snap,
				latestNotification: notification,
				latestNotificationId: snap.notificationId,
				notifications: [snap]
			};
		}
		groups.unshift(group);
		root.groups = groups;
	}

	function register(notification) {
		// niri announces the window shots the screenshot editor takes itself
		if (String(notification.appName) === "niri" && `${notification.image ?? ""} ${notification.appIcon ?? ""}`.indexOf("/qs-screenshot/") >= 0) {
			notification.dismiss();
			return;
		}
		// a program switched off in the settings (Notifications) shows nothing
		if (notification.lastGeneration ? PhoneApps.localMuted.includes(String(notification.appName)) : PhoneApps.arriving(notification.appName)) {
			notification.dismiss();
			return;
		}
		root.addGroup(notification, root.snapshot(notification));
		// carried over from before a shell reload: already seen, no toast again
		if (notification.lastGeneration) return;
		if (root.dnd && notification.urgency !== NotificationUrgency.Critical) return;
		root.addToast(notification);
		// an app that plays its own sound says so (suppress-sound)
		const critical = notification.urgency === NotificationUrgency.Critical;
		Haptics.play("notification", notification.hints["suppress-sound"] ? "" : (critical ? "notificationCritical" : "notification"));
		Keyboard.notified(critical);
		Apex.notified(notification, critical);
		Amazfit.notified(notification);
		Wled.notified(notification, critical);
	}

	function addToast(notification) {
		root.nextToastId += 1;
		root.showToast({
			toastId: root.nextToastId,
			stackKey: root.appKey(notification),
			notificationId: notification.id,
			notification: notification,
			internal: false,
			duration: root.toastDuration(notification.expireTimeout)
		});
	}

	// beyond maxStacks the oldest stack makes room (it stays in the centre)
	function showToast(toast) {
		let toasts = root.toasts.concat([toast]);
		const keys = [...new Set(toasts.map(entry => entry.stackKey))];
		if (keys.length > root.maxStacks) {
			const gone = new Set(keys.slice(0, keys.length - root.maxStacks));
			toasts = toasts.filter(entry => !gone.has(entry.stackKey));
		}
		root.toasts = toasts;
	}

	// A notification of the shell's own, in the centre and as a toast, like
	// one that came over D-Bus (and mirrored to the phone like one):
	//   app, icon (an icon name or path), image, summary, body
	//   urgency  – NotificationUrgency (Normal)
	//   actions  – [{ text, invoke: function }]; the one with identifier
	//              "default" (text "") is the click on the notification
	// Returns the notification; close() takes it away.
	property int posted: 0

	function post(options) {
		const extra = options || {};
		root.posted += 1;
		const notification = localNotification.createObject(root, {
			id: -(2000000 + root.posted),
			appName: String(extra.app || "Pshell"),
			summary: String(extra.summary || ""),
			body: String(extra.body || ""),
			image: String(extra.image || ""),
			appIcon: String(extra.icon || ""),
			urgency: extra.urgency ?? NotificationUrgency.Normal,
			hints: extra.hints ?? ({}),
			actions: (extra.actions || []).map((action, i) => ({
				text: String(action.text ?? ""),
				identifier: String(action.identifier ?? (action.text ? `action-${i}` : "default")),
				invoke: action.invoke ?? (() => {})
			})),
			local: false
		});
		notification.closed.connect(() => root.markClosed(notification.id));
		root.register(notification);
		return notification;
	}

	Component {
		id: localNotification

		LocalNotification {}
	}

	// status: "running" | "done" | "error" | anything
	// options (all optional):
	//   icon     – glyph name instead of the status glyph
	//   image    – file:// or absolute path, shown as a thumbnail
	//   avatar   – the picture of who it is from, small beside the text
	//   app      – what it says above the title instead of "Shell"
	//   reply    – { placeholder, send: function(text) }: it is answered in the toast
	//   actions  – [{ label, icon, run: function }], clicking one closes the toast
	//   duration – ms
	//   sound    – a moment of Sounds to play (an error plays one anyway)
	//   sticky   – stays until it is closed or removed (removeToast)
	//   phone    – false: not mirrored to the phone (it tells by itself)
	// Internal toasts are feedback for something the user just did, so they
	// show during do-not-disturb as well.
	function pushInternal(status, title, detail, options) {
		const extra = options || {};
		// who says it: the file that called, "TimerGuard.qml" → "Timer Guard"
		const caller = String(new Error().stack || "").split("\n").find(line => line.includes(".qml") && !line.includes("/Notifs.qml")) || "";
		const source = (caller.match(/([^\/@]+)\.qml/)?.[1] ?? "").replace(/([a-z])([A-Z])/g, "$1 $2");
		const sound = extra.sound ?? (String(status) === "error" ? "error" : "");
		if (sound !== "") Sounds.play(sound);
		root.nextToastId += 1;
		root.showToast({
			toastId: root.nextToastId,
			stackKey: `shell::${extra.app || source || "Shell"}`,
			notificationId: -root.nextToastId,
			notification: null,
			internal: true,
			status: String(status || ""),
			title: String(title || ""),
			detail: String(detail || ""),
			icon: String(extra.icon || ""),
			image: String(extra.image || ""),
			avatar: String(extra.avatar || ""),
			app: String(extra.app || ""),
			source: String(extra.app || source),
			reply: extra.reply && typeof extra.reply.send === "function" ? extra.reply : null,
			actions: Array.isArray(extra.actions) ? extra.actions : [],
			phone: extra.phone !== false,
			duration: extra.sticky === true ? 2147483647 : (Number(extra.duration) > 0 ? Number(extra.duration) : (String(status) === "running" ? 8000 : 5000))
		});
		return root.nextToastId;
	}

	function removeToast(toastId) {
		root.toasts = root.toasts.filter(toast => toast.toastId !== toastId);
	}

	function dismissToast(toast) {
		if (!toast) return;
		if (toast.notification) toast.notification.dismiss();
		root.removeToast(toast.toastId);
	}

	// thrown away: the programs' notifications go with it
	function dismissStack(key) {
		for (const toast of root.toasts)
			if (toast.stackKey === key && toast.notification) toast.notification.dismiss();
		root.removeStack(key);
	}

	// timed out: the notifications stay in the centre
	function removeStack(key) {
		const kept = root.toasts.filter(toast => toast.stackKey !== key);
		if (kept.length !== root.toasts.length) root.toasts = kept;
	}

	function removeToastByNotificationId(notificationId) {
		const kept = root.toasts.filter(toast => toast.notificationId !== notificationId);
		if (kept.length !== root.toasts.length) root.toasts = kept;
	}

	function markClosed(notificationId) {
		const groups = root.groups.slice();
		let changed = false;
		for (const group of groups) {
			for (const snap of group.notifications) {
				if (snap.notificationId === notificationId && snap.active) {
					snap.active = false;
					changed = true;
				}
			}
			if (group.latestNotification && group.latestNotification.id === notificationId) {
				group.latestNotification = null;
				changed = true;
			}
		}
		if (changed) root.groups = groups;
		root.removeToastByNotificationId(notificationId);
	}

	function setExpanded(key, expanded) {
		const groups = root.groups.slice();
		for (const group of groups) {
			if (group.key === key) {
				group.expanded = expanded;
				root.groups = groups;
				return;
			}
		}
	}

	function dismissGroup(key) {
		const groups = [];
		for (const group of root.groups) {
			if (group.key === key) {
				if (group.latestNotification) group.latestNotification.dismiss();
				continue;
			}
			groups.push(group);
		}
		root.groups = groups;
	}

	function dismissAll() {
		for (const group of root.groups)
			if (group.latestNotification) group.latestNotification.dismiss();
		root.groups = [];
	}

	function urgencyColor(urgency) {
		if (urgency === NotificationUrgency.Critical) return Theme.danger;
		if (urgency === NotificationUrgency.Low) return Theme.textSubtle;
		return Theme.primary;
	}

	function iconFor(image, appIcon) {
		if (image && image !== "") return image;
		return AppIcons.app(appIcon, ["dialog-information-symbolic", "dialog-information"]);
	}

	function sendReply(notification, text) {
		const reply = String(text || "").trim();
		if (!notification || reply === "") return false;
		notification.sendInlineReply(reply);
		return true;
	}

	// without the plugin the name on the bus is free for another daemon
	LazyLoader {
		active: Plugins.on("notifications")

		NotificationServer {
			actionsSupported: true
			bodySupported: true
			bodyMarkupSupported: false
			inlineReplySupported: true
			persistenceSupported: true
			imageSupported: true

			onNotification: notification => {
				notification.tracked = true;
				root.register(notification);
				notification.closed.connect(() => root.markClosed(notification.id));
			}
		}
	}
}
