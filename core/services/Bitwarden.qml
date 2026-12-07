pragma Singleton
pragma ComponentBehavior: Bound

import QtQuick
import Quickshell
import Quickshell.Io

// Bitwarden (plugin `bitwarden`, docs/bitwarden.md). The vault is read through
// rbw by scripts/bitwarden/vault.py, a daemon of its own on vault.sock that
// outlives a reload of the shell (it keeps the master password, in a kernel
// key only it can read). Pshell never writes to the vault: the daemon only
// runs rbw's reading commands.
//
// Unlocking: the daemon asks for a finger (fprintd-verify, its own) once it
// knows the password, else for the password; both show in
// views/overlays/VaultDialog.qml. The vault locks with the screen and before a
// suspend (setting), and after rbw's lock_timeout.
//
// In the browser (plugin `browser-vault`, dotfiles/floorp/pshell
// content/vault.js): a login field with the focus gets a list of the entries
// for its page; a pick fills user name and password, nothing is sent. A site
// can have an entry as its default, filled in as the page loads.
Singleton {
	id: root

	readonly property bool enabled: Plugins.on("bitwarden")
	readonly property bool browserOn: Plugins.on("browser-vault") && root.enabled
	readonly property string daemon: `${Paths.scripts}/bitwarden/vault.py`
	readonly property string socketPath: `${Paths.runtime}/vault.sock`

	// ── what the daemon says ───────────────────────────────────────────────
	property bool connected: false
	// absent (no rbw) | setup | loggedout | locked | unlocked
	property string state: "absent"
	property string server: ""
	property string email: ""
	// rbw asks the shell for the password (its pinentry is ours)
	property bool ours: false
	// the master password is kept: a finger unlocks
	property bool kept: false
	property bool finger: false
	property string error: ""
	// "" | unlock | login | sync
	property string busy: ""
	property var settings: ({ finger: true, lockMinutes: 15, lockWithScreen: true, clearSeconds: 30, autofill: true, defaults: {} })
	// [{ id, name, user, folder, uris: [{ uri, match }], totp, notes, fields }]
	property var items: []

	readonly property bool unlocked: root.state === "unlocked"
	readonly property bool ready: root.state === "locked" || root.state === "unlocked"

	// the prompt in front: null, or { why: unlock|login, mode: finger|password, status, error }
	property var prompt: null

	function unlock() {
		if (root.unlocked) return;
		root.call("unlock", {});
	}

	// the launcher gives way to the prompt and comes back with the search once unlocked
	property string reopen: ""

	function unlockFromLauncher(query) {
		root.reopen = String(query || "");
		root.unlock();
	}

	function lock() {
		root.call("lock", {});
	}

	function forget() {
		root.call("forget", {});
	}

	function sync() {
		root.call("sync", {});
	}

	function login() {
		root.call("login", {});
	}

	function setup(server, email, done) {
		root.call("setup", { server: server, email: email }, done);
	}

	function answer(password) {
		root.call("password", { password: password });
		if (root.prompt) root.prompt = Object.assign({}, root.prompt, { status: "checking" });
	}

	function cancel() {
		root.call("cancel", {});
		root.prompt = null;
	}

	// the finger is not at hand: straight to the password
	function usePassword() {
		root.call("usePassword", {});
	}

	function setOption(key, value) {
		root.call("settings", { settings: { [key]: value } });
	}

	function dropDefault(host) {
		root.call("dropDefault", { host: host });
	}

	// a secret of an entry: field password | username | totp | notes | field:<name>
	function copy(id, field, label) {
		root.call("copy", { id: id, field: field }, (data, error) => {
			if (error !== "") return Notifs.pushInternal("error", "Bitwarden", error, { icon: "shield_key" });
			Sounds.play("copied");
			const seconds = root.settings.clearSeconds ?? 30;
			Notifs.pushInternal("done", `${label} copied`, seconds > 0 ? `Cleared in ${seconds} s` : "", { icon: "content_copy", app: "Bitwarden" });
		});
	}

	function type(id, field) {
		root.call("type", { id: id, field: field, delay: 0.5 });
	}

	function entry(id, done) {
		root.call("entry", { id: id }, done);
	}

	function secret(id, field, done) {
		root.call("secret", { id: id, field: field }, done);
	}

	function hostOf(item) {
		const uri = String(item?.uris?.[0]?.uri ?? "");
		const found = uri.match(/^[a-z][\w+.-]*:\/\/([^\/?#:]+)/i);
		return found ? found[1] : uri;
	}

	// the entries of a launcher search: name, user, address
	function search(text) {
		const words = String(text || "").toLowerCase().split(/\s+/).filter(word => word !== "");
		if (words.length === 0) return root.items;
		return root.items.filter(item => {
			const hay = `${item.name} ${item.user} ${item.folder} ${(item.uris || []).map(each => each.uri).join(" ")}`.toLowerCase();
			return words.every(word => hay.includes(word));
		});
	}

	// ── the line to the daemon ─────────────────────────────────────────────
	property var socket: null
	property int attempts: 0
	property int lastId: 0
	property var callbacks: ({})
	property var queued: []

	function call(op, args, done) {
		if (!root.enabled) {
			if (done) done(null, "Bitwarden is off");
			return;
		}
		const rid = ++root.lastId;
		const message = Object.assign({}, args || {}, { rid: rid, op: op });
		if (done) root.callbacks[rid] = done;
		if (root.connected && root.socket) root.write(message);
		else {
			root.queued.push(message);
			root.wake();
		}
	}

	function write(message) {
		root.socket.write(JSON.stringify(message) + "\n");
		root.socket.flush();
	}

	function receive(line) {
		let message;
		try {
			message = JSON.parse(line);
		} catch (error) {
			return;
		}
		if (message.event) return root.event(message);
		const done = root.callbacks[message.rid];
		if (message.rid === 0 && message.ok) root.take(message.data);
		if (done) {
			delete root.callbacks[message.rid];
			done(message.ok ? message.data : null, message.ok ? "" : String(message.error || "That went wrong"));
		}
	}

	function take(state) {
		if (!state) return;
		const was = root.state;
		root.state = String(state.state || "absent");
		root.server = String(state.server || "");
		root.email = String(state.email || "");
		root.ours = state.ours === true;
		root.kept = state.kept === true;
		root.finger = state.finger === true;
		root.error = String(state.error || "");
		root.busy = String(state.busy || "");
		if (state.settings) root.settings = state.settings;
		if (root.state !== "unlocked") root.items = [];
		if (was !== "unlocked" && root.state === "unlocked") root.unlockedNow();
		// a shell that came after the unlock (a reload) asks for what it missed
		if (root.state === "unlocked" && root.items.length === 0) root.call("items", {}, items => {
			if (!root.unlocked || !Array.isArray(items) || items.length === 0 || root.items.length > 0) return;
			root.items = items;
			root.itemsCame();
		});
	}

	function event(message) {
		switch (message.event) {
		case "state":
			root.take(message);
			return;
		case "items":
			root.items = message.items || [];
			root.itemsCame();
			return;
		case "verify":
			if (message.status === "match") {
				root.prompt = Object.assign({}, root.prompt ?? { why: "unlock" }, { mode: "finger", status: "match" });
				return;
			}
			root.prompt = { why: "unlock", mode: "finger", status: String(message.status || ""), error: "" };
			return;
		case "askPassword":
			root.prompt = { why: String(message.why || "unlock"), mode: "password", status: "", error: String(message.error || "") };
			return;
		case "done":
			root.prompt = null;
			if (!root.unlocked) root.reopen = "";
			if (root.error !== "" && !root.unlocked) Notifs.pushInternal("error", "Bitwarden", root.error, { icon: "shield_key" });
			return;
		}
	}

	onEnabledChanged: root.enabled ? root.wake() : root.hangUp()
	Component.onCompleted: if (root.enabled) wakeSoon.start()

	Timer {
		id: wakeSoon

		interval: 1200
		onTriggered: root.wake()
	}

	Component {
		id: socketMaker

		Socket {
			id: link

			path: root.socketPath
			parser: SplitParser {
				onRead: line => root.receive(line)
			}
			onConnectionStateChanged: {
				if (link !== root.socket) return;
				if (link.connected) {
					root.connected = true;
					root.attempts = 0;
					retry.stop();
					const waiting = root.queued;
					root.queued = [];
					root.write({ rid: 0, op: "hello", role: "shell" });
					for (const message of waiting) root.write(message);
				} else {
					root.dropped();
				}
			}
			onError: if (link === root.socket) root.dropped()
		}
	}

	function dial() {
		if (root.socket) root.socket.destroy();
		root.socket = socketMaker.createObject(root, {});
		root.socket.connected = true;
	}

	function hangUp() {
		retry.stop();
		root.connected = false;
		if (root.socket) root.socket.destroy();
		root.socket = null;
		root.prompt = null;
	}

	function dropped() {
		root.connected = false;
		root.prompt = null;
		const waiting = root.callbacks;
		root.callbacks = {};
		for (const id of Object.keys(waiting)) {
			if (!root.queued.some(message => message.rid === Number(id))) waiting[id](null, "The vault daemon went away");
			else root.callbacks[id] = waiting[id];
		}
		if (root.enabled) root.wake();
	}

	// the daemon lives apart from the shell (a reload keeps it and the kept
	// password), in a session keyring of its own
	function wake() {
		if (!root.enabled || root.connected) return;
		if (!retry.running) {
			root.attempts = 0;
			Quickshell.execDetached(["setsid", "-f", "keyctl", "session", "-", "python3", root.daemon]);
			retry.start();
		}
	}

	Timer {
		id: retry

		interval: root.attempts < 15 ? 200 : 3000
		repeat: true
		onTriggered: {
			if (!root.enabled || root.connected) return retry.stop();
			root.attempts += 1;
			// a daemon that went away in between (idle, or killed) is started anew
			if (root.attempts % 15 === 0) Quickshell.execDetached(["setsid", "-f", "keyctl", "session", "-", "python3", root.daemon]);
			root.dial();
		}
	}

	// ── locking with the screen ────────────────────────────────────────────
	Connections {
		target: Session
		enabled: root.connected && root.settings.lockWithScreen !== false

		function onLockedChanged() {
			if (Session.locked && root.unlocked) root.lock();
		}

		function onSleepingChanged() {
			if (Session.sleeping && root.unlocked) root.lock();
		}
	}

	// ── the browser ────────────────────────────────────────────────────────
	// the login field that asked last: { source, tabId, frameId, url, at }
	property var field: null
	// pages with a login form waiting for the vault: [{ source, tabId, frameId, url, at }]
	property var forms: []

	readonly property string browserConfig: JSON.stringify({ on: root.browserOn, autofill: root.settings.autofill !== false })
	onBrowserConfigChanged: tellBrowsers.restart()

	Timer {
		id: tellBrowsers

		interval: 400
		onTriggered: {
			if (!WebLink.connected) return;
			const config = JSON.parse(root.browserConfig);
			for (const source of Object.keys(WebLink.links)) WebLink.command("vaultConfig", config, null, source);
		}
	}

	Connections {
		target: root.enabled ? WebLink : null

		function onLinksChanged() {
			tellBrowsers.restart();
		}

		function onEventReceived(event) {
			if (root.browserOn) root.fromBrowser(event);
		}
	}

	function fromBrowser(event) {
		const where = { source: event.source, tabId: event.tabId, frameId: event.frameId || 0, url: String(event.url || ""), at: Date.now() };
		switch (event.name) {
		case "vaultField":
			root.field = where;
			root.offer(where);
			return;
		case "vaultForm":
			if (where.frameId !== 0 || root.settings.autofill === false) return;
			root.forms = root.forms.filter(form => !(form.source === where.source && form.tabId === where.tabId)).concat([where]).slice(-8);
			if (root.unlocked && root.items.length > 0) root.autofill(where);
			return;
		case "vaultUnlock":
			root.field = where;
			root.unlock();
			return;
		case "vaultPick":
			root.fill(where, String(event.id || ""), false);
			return;
		case "vaultDefault":
			if (event.on) root.call("setDefault", { host: where.url, id: String(event.id || "") }, () => root.offer(where));
			else root.call("match", { url: where.url }, data => {
				if (data?.host) root.call("dropDefault", { host: data.host }, () => root.offer(where));
			});
			return;
		}
	}

	// the list at the field: the entries for its page, or a way to unlock
	function offer(where) {
		if (!root.unlocked) {
			WebLink.command("vaultMenu", { tabId: where.tabId, frameId: where.frameId, url: where.url, state: root.ready ? "locked" : "off", items: [], defaultId: "" }, null, where.source);
			return;
		}
		root.call("match", { url: where.url }, data => {
			if (!data) return;
			WebLink.command("vaultMenu", { tabId: where.tabId, frameId: where.frameId, url: where.url, state: "unlocked", items: data.items, defaultId: data.default }, null, where.source);
		});
	}

	// the daemon checks again that the entry belongs to the page
	function fill(where, id, auto) {
		root.call("fill", { url: where.url, id: id }, (data, error) => {
			if (!data) {
				if (!auto) Notifs.pushInternal("error", "Bitwarden", error, { icon: "shield_key" });
				return;
			}
			WebLink.command("vaultFill", { tabId: where.tabId, frameId: where.frameId, url: where.url, username: data.username, password: data.password, auto: auto }, null, where.source);
		});
	}

	function autofill(where) {
		root.call("match", { url: where.url }, data => {
			if (data && data.default !== "") root.fill(where, data.default, true);
		});
	}

	// unlocked: the field that asked gets its list, waiting pages their defaults
	function unlockedNow() {
		root.prompt = null;
		if (root.reopen !== "") {
			const query = root.reopen;
			root.reopen = "";
			Popups.withFocusedScreen(screen => Popups.open("launcher", screen, "", query));
		}
	}

	function itemsCame() {
		if (!root.unlocked || root.items.length === 0 || !root.browserOn) return;
		const now = Date.now();
		if (root.field && now - root.field.at < 120000) root.offer(root.field);
		const waiting = root.forms.filter(form => now - form.at < 120000);
		root.forms = [];
		if (root.settings.autofill !== false) for (const form of waiting) root.autofill(form);
	}
}
