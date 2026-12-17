pragma Singleton

import QtQuick
import Quickshell
import Quickshell.Io

// The shell's data on pshell-core (docs/mobile-apps.md, Teil A; docs/core.md
// "Sync"): `scripts/sync/daemon.py` keeps the sticky notes (notes.json), the
// todos (~/todo), the shelves (shelf.json), how far videos and PDFs were
// seen and the fast reader's texts (video-progress.json, pdf-files.json,
// reader.json) and what the Streams app needs
// (streams/phone.json, docs/streams-app.md) and the lyrics library
// (~/Music/Lyrics, docs/rhymes-app.md) and what the Games app shows of this
// PC (games/phone.json, docs/games-app.md), the time tracking (qtrack's
// tracker.db: sessions, checked entries, shifted times, what went to
// Teamwork, focus sessions; docs/work-app.md) and the screen time of each
// day (screentime.json) and the dictionary's and translator's history
// (dictionary.json, translations.json; docs/words-app.md) and the launcher's
// AI chats with the default model for other apps (launcher-ai-state.json,
// ai-default.json; docs/chat-app.md) and the music playlists and found songs
// (~/Music/Playlists/*.m3u8, song.json; docs/music-app.md) and what the
// Messages panel shares with the Messages app (snoozed chats, drafts, notify
// levels in mail-shared.json; customers.json) and the saved identities in the
// vault (identities.json ↔ vault record `identities`; docs/messages-app.md)
// and the file manager's tags, favourites and collections (files.json;
// docs/files-app.md), each PC's look (scripts/look.py) and the health
// log with the watch's days and nights (breaks.json, the phone daemon's
// watch-health.json; docs/health-app.md) and the workout planner's
// `training` and the household's `food` (a copy only; Claude Code answers
// the food requests, scripts/sync/foodai.py) in sync with
// every other device of the member. It runs while the NAS is set up (its
// token is the device's core token) and one of those plugins is on; it
// outlives a reload, like the NAS daemon. The services keep reading and
// writing their files as before and watch them.
Singleton {
	id: root

	readonly property string daemon: `${Paths.scripts}/sync/daemon.py`
	readonly property string python: `${Paths.data}/sync-venv/bin/python`
	// the workout planner's data; a PC with Claude Code answers its food requests (scripts/sync/foodai.py)
	readonly property bool training: Plugins.on("breaks") || Plugins.on("headache-log") || Plugins.on("amazfit") || Plugins.on("watch") || Plugins.on("chat")
	readonly property var collections: [Plugins.on("notes") ? "notes" : "", Plugins.on("todos") ? "todo" : "", Plugins.on("shelves") ? "shelves" : "", Plugins.on("video") || Plugins.on("pdf") || Plugins.on("fast-reader") ? "progress" : "", Plugins.on("streams") ? "streams" : "", Plugins.on("rhymes") ? "rhymes" : "", Plugins.on("games") ? "games" : "", Plugins.on("qtrack") ? "qtrack" : "", Plugins.on("screentime") ? "screentime" : "", Plugins.on("dictionary") || Plugins.on("translate") ? "words" : "", Plugins.on("chat") ? "chats" : "", Plugins.on("music") || Plugins.on("song-detection") ? "music" : "", Plugins.on("messages") && Plugins.on("mail") ? "mail" : "", Plugins.on("messages") ? "customers" : "", Plugins.on("identities") ? "identities" : "", Plugins.on("filemanager") ? "files" : "", Plugins.on("studio-wallpaper") ? "looks" : "", Plugins.on("breaks") || Plugins.on("headache-log") || Plugins.on("amazfit") || Plugins.on("watch") ? "health" : "", root.training ? "training" : "", root.training ? "food" : "", root.training ? "kitchen" : "", root.training ? "ai" : ""].filter(col => col !== "")
	readonly property bool enabled: Plugins.on("nas") && root.collections.length > 0
	// what the daemon last said ($XDG_RUNTIME_DIR/pshell/sync.json)
	property var status: ({})
	readonly property bool online: root.status.online === true
	property bool installing: false
	property string running: ""
	property bool haveVenv: false

	function start() {
		if (!root.enabled) return;
		const args = [];
		root.collections.forEach(col => args.push("--col", col));
		const wanted = args.join(" ");
		if (root.running !== "" && root.running !== wanted) {
			// other collections: the old one goes first
			Quickshell.execDetached([root.python, root.daemon, "stop"]);
		}
		root.running = wanted;
		Quickshell.execDetached(["sh", "-c", 'exec "$@" </dev/null >/dev/null 2>&1', "sh", root.python, root.daemon, "run"].concat(args));
	}

	function stop() {
		root.running = "";
		Quickshell.execDetached(["python3", root.daemon, "stop"]);
	}

	function wake() {
		if (!root.enabled || root.installing) return;
		if (!root.haveVenv) {
			venvCheck.running = true;
			return;
		}
		root.start();
	}

	onEnabledChanged: root.enabled ? root.wake() : root.stop()
	onCollectionsChanged: if (root.enabled) root.wake()

	// the venv with automerge, made once (daemon.py install)
	Process {
		id: venvCheck

		command: ["test", "-x", root.python]
		onExited: code => {
			if (code === 0) {
				root.haveVenv = true;
				root.start();
			} else if (!root.installing) {
				root.installing = true;
				installer.running = true;
			}
		}
	}

	Process {
		id: installer

		command: ["python3", root.daemon, "install"]
		onExited: code => {
			root.installing = false;
			if (code === 0) {
				root.haveVenv = true;
				root.start();
			}
		}
	}

	FileView {
		path: `${Paths.runtime}/sync.json`
		watchChanges: true
		printErrors: false
		onFileChanged: reload()
		onLoaded: {
			try {
				root.status = JSON.parse(text()) || {};
			} catch (error) {
				root.status = {};
			}
		}
	}

	// a daemon that died comes back; a running one answers "running" and stays
	Timer {
		running: root.enabled
		repeat: true
		triggeredOnStart: true
		interval: 30000
		onTriggered: root.wake()
	}
}
