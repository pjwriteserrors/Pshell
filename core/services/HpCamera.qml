pragma Singleton

import QtQuick
import Quickshell
import Quickshell.Io

// The HP camera built into the ProBook (plugin `hp-camera`): a colour
// camera and an IR camera with its emitter on one USB device – the HP HD
// Camera (30c9:000f, ProBook 450 G8) or the HP 5MP Camera (04f2:b7a8,
// ProBook 445 G10); hpcamera.py's MODELS says what differs.
// scripts/hpcamera/hpcamera.py finds it, puts back what is kept here
// whenever it comes again (the PC awake, the camera reset) and changes it
// on the page's word; ../webcam/stream.py owns the colour picture (preview,
// photos, virtual camera), scripts/hpcamera/ir.py the IR picture and the
// face (enrol, test, the lock screen's check). hpcamera.json:
//
//   perModel: { "vvvv:pppp": { saved: { v4l2: {key: value}, xu: {sunplusN: value},
//                                       roi: {spot: [fx, fy, fw, fh], auto}, ir: {metadata},
//                                       irroi: {spot, auto} },
//                              photoSize: [w, h] } }
//             (one camera's tuning is not the other's; `saved` from before is the HD camera's)
//   lastModel: the camera seen last – the page keeps its values while it is away
//   view:    { zoom, cx, cy, follow, frameFace, mirror }
//   virtual: bool, size: [w, h], fps, photoDir
//   options: { preview, irPreview, irMode, enhanceAi, enhanceModel, faceUnlock, faceTries,
//              faceStart: { lock, sleep, wake } – auto, a modifier (Control, Shift, Alt, Meta) or off }
Singleton {
	id: root

	readonly property bool enabled: Plugins.on("hp-camera")
	readonly property string script: `${Paths.scripts}/hpcamera/hpcamera.py`

	// ── what the daemon says ───────────────────────────────────────────────
	property var device: ({ online: false })
	property bool scanned: false
	property var frame: null           // { path, n, crop, face, mirror }
	property var irFrame: null         // { path, n, lit, dark, face }
	property var streamState: ({})     // the colour picture: { streaming, readers, busyBy, loopback, virtual }
	property var irState: ({})         // { streaming, busyBy, task, lit, dark, mode, faces, modelError }
	property var face: ({})            // the last face event: { kind, result, samples, needed, hint, score }
	property var enhancing: ({})
	property var lastEnhance: []
	property var models: []
	property string error: ""
	property string lastShot: ""
	signal shot(string path, string kind)
	signal faceResult(string result)   // a check's answer: match, nomatch, notlive, noface, nofaces, busy, offline …

	readonly property bool online: root.device.online === true
	readonly property var controls: {
		const out = {};
		for (const c of root.device.controls ?? []) out[c.key] = c;
		return out;
	}
	readonly property var xu: root.device.xu ?? ({})
	readonly property var roi: root.device.roi ?? null
	readonly property var irControls: root.device.irControls ?? null
	readonly property var info: root.device.info ?? ({})
	readonly property var loopback: root.device.loopback ?? ({})
	readonly property var faces: root.irState.faces ?? root.device.irStream?.faces ?? []
	readonly property bool busyElsewhere: (root.streamState.busyBy ?? []).length > 0
	readonly property bool enrolling: root.irState.task === "enroll"
	// the privacy shutter (HP 5MP Camera): only known while a picture runs – true closed, false open, null unknown
	readonly property var shutter: root.streamState.shutter ?? root.irState.shutter ?? null
	readonly property string name: root.device.name ?? "HP camera"

	// ── what the page keeps ───────────────────────────────────────────────
	property var config: ({ perModel: {}, view: {}, options: {} })
	property bool loaded: false
	readonly property string model: root.device.model ?? root.config.lastModel ?? ""
	readonly property var perModel: root.config.perModel ?? ({})
	readonly property var modelConfig: root.perModel[root.model] ?? ({})
	readonly property var saved: root.modelConfig.saved ?? ({})
	readonly property var photoSize: root.modelConfig.photoSize ?? root.device.photoSize ?? null
	readonly property var view: Object.assign({ zoom: 1, cx: 0.5, cy: 0.5, follow: false, frameFace: false, mirror: false }, root.config.view ?? {})
	readonly property bool virtual: root.config.virtual === true
	readonly property var size: root.config.size ?? [1280, 720]
	readonly property int fps: root.config.fps ?? 30
	readonly property string photoDir: root.config.photoDir || `${Quickshell.env("HOME")}/Pictures/Webcam`
	readonly property var options: root.config.options ?? ({})
	readonly property bool previewOn: root.options.preview ?? true
	readonly property bool irPreviewOn: root.options.irPreview ?? false
	readonly property string irMode: root.options.irMode ?? "lit"
	readonly property bool enhanceAi: root.options.enhanceAi ?? false
	readonly property string enhanceModel: root.options.enhanceModel || (root.models[0]?.name ?? "")
	readonly property bool faceUnlock: root.options.faceUnlock ?? false
	readonly property int faceTries: root.options.faceTries ?? 3
	// when the lock screen looks: per occasion (locked, woken from standby, screens back on)
	readonly property var faceStart: Object.assign({ lock: "auto", sleep: "auto", wake: "auto" }, root.options.faceStart ?? {})

	function setFaceStart(occasion, mode) {
		const start = Object.assign({}, root.faceStart);
		start[occasion] = mode;
		root.setOption("faceStart", start);
	}
	// the lock screen may look for a face: the plugin on, the option on, a face enrolled
	readonly property bool faceReady: root.enabled && root.faceUnlock && root.faces.length > 0

	property bool watching: false
	onWatchingChanged: {
		root.send({ op: "watch", on: root.watching });
		root.sendPreviews();
		if (root.watching) root.send({ op: "models" });
		else if (root.irState.task === "enroll" || root.irState.task === "test") root.send({ op: "face-stop" });
	}

	function sendPreviews() {
		root.send({ op: "preview", on: root.watching && root.previewOn });
		root.send({ op: "ir-preview", on: root.watching && root.irPreviewOn, mode: root.irMode });
	}

	function control(key) {
		return root.controls[key] ?? null;
	}

	function keep(patch) {
		root.config = Object.assign({}, root.config, patch);
		saving.restart();
	}

	// what is kept for the camera there now (or seen last)
	function keepModel(patch) {
		if (!root.model) return;
		const perModel = Object.assign({}, root.perModel);
		perModel[root.model] = Object.assign({}, perModel[root.model] ?? {}, patch);
		root.keep({ perModel, lastModel: root.model });
	}

	function keepSaved(kind, key, value) {
		const saved = Object.assign({}, root.saved);
		const part = Object.assign({}, saved[kind] ?? {});
		if (value === undefined) delete part[key];
		else part[key] = value;
		saved[kind] = part;
		root.keepModel({ saved });
	}

	function setOption(key, value) {
		const options = Object.assign({}, root.options);
		options[key] = value;
		root.keep({ options });
		if (key === "preview" || key === "irPreview" || key === "irMode") root.sendPreviews();
	}

	// ── changes ───────────────────────────────────────────────────────────
	// writes coalesce: a slider sends its latest value every 60 ms, not every step
	property var pending: ({})

	function queue(kind, key, value) {
		const pending = Object.assign({}, root.pending);
		pending[`${kind}:${key}`] = { op: "set", kind, key, value };
		root.pending = pending;
		if (!flush.running) flush.start();
	}

	Timer {
		id: flush

		interval: 60
		onTriggered: {
			const pending = root.pending;
			root.pending = {};
			for (const k in pending) root.send(pending[k]);
		}
	}

	function setControl(key, value) {
		root.keepSaved("v4l2", key, Math.round(value));
		root.queue("v4l2", key, Math.round(value));
	}

	function setXu(name, value) {
		// a value the model lists as unsafe is never kept (the 5MP camera's selector 2 hangs it)
		const allowed = root.xu[name]?.allowed;
		if (allowed && !allowed.includes(Math.round(value))) return;
		root.keepSaved("xu", name, Math.round(value));
		root.queue("xu", name, Math.round(value));
	}

	function setIr(key, value) {
		root.keepSaved("ir", key, value);
		root.queue("ir", key, value);
	}

	// the spot the automatic exposure aims at, in fractions of the picture (null: all of it);
	// kept as fractions – the camera's pixels for it change with the mode it streamed last
	function spotOf(kind, roi) {
		const kept = root.saved[kind]?.spot;
		if (kept !== undefined) return kept;
		const r = root.saved[kind]?.rect ?? roi?.rect;
		const max = roi?.max;
		if (!r || !max || (r[0] <= 0 && r[1] <= 0 && r[2] >= max[2] && r[3] >= max[3])) return null;
		return [r[0] / max[2], r[1] / max[3], r[2] / max[2], r[3] / max[3]];
	}
	readonly property var spot: root.spotOf("roi", root.roi)
	readonly property var irSpot: root.spotOf("irroi", root.irControls?.roi ?? null)

	function placeSpot(kind, fx, fy, fw, fh) {
		const spot = fx === null ? null : [fx, fy, fw, fh].map(v => Math.round(v * 1000) / 1000);
		const part = Object.assign({}, root.saved[kind] ?? {});
		delete part.rect;
		part.spot = spot;
		const saved = Object.assign({}, root.saved);
		saved[kind] = part;
		root.keepModel({ saved });
		root.queue(kind, "spot", spot);
	}

	function setSpot(fx, fy, fw, fh) {
		root.placeSpot("roi", fx, fy, fw, fh);
	}

	function setSpotAuto(on) {
		root.keepSaved("roi", "auto", on ? 1 : 0);
		root.queue("roi", "auto", on ? 1 : 0);
	}

	// the IR camera's own spot (HP 5MP Camera): where its exposure looks – the face, not a bright window
	function setIrSpot(fx, fy, fw, fh) {
		root.placeSpot("irroi", fx, fy, fw, fh);
	}

	function setIrSpotAuto(on) {
		root.keepSaved("irroi", "auto", on ? 1 : 0);
		root.queue("irroi", "auto", on ? 1 : 0);
	}

	function setPhotoSize(size) {
		root.keepModel({ photoSize: size });
		root.sendConfig();
	}

	// what the page shows: the kept value while it is on its way, else the camera's
	function shown(kind, key, fallback) {
		const kept = root.saved[kind]?.[key];
		if (kept !== undefined) return kept;
		if (kind === "v4l2") return root.controls[key]?.value ?? fallback;
		if (kind === "xu") return root.xu[key]?.value ?? fallback;
		if (kind === "roi") return root.roi?.[key] ?? fallback;
		if (kind === "irroi") return root.irControls?.roi?.[key] ?? fallback;
		if (kind === "ir") return root.irControls?.[key] ?? fallback;
		return fallback;
	}

	function resetAll() {
		root.keepModel({ saved: {} });
		root.send({ op: "reset" });
	}

	function setView(patch) {
		const view = Object.assign({}, root.view, patch);
		root.config = Object.assign({}, root.config, { view });
		root.send(Object.assign({ op: "view" }, patch));
		saving.restart();
	}

	function setVirtual(on) {
		root.keep({ virtual: on });
		const slot = root.device.slot ?? "hp";  // ../webcam/system.py's device for this model
		if (on && !root.loopback.node) root.system(["loopback", "on", slot]);
		if (!on && root.loopback.node) root.system(["loopback", "off", slot]);
		root.sendConfig();
	}

	function setOutput(size, fps) {
		root.keep({ size: size ?? root.size, fps: fps ?? root.fps });
		root.sendConfig();
	}

	function photo(ofView) {
		root.send({ op: "photo", view: ofView === true });
	}

	function irPhoto() {
		root.send({ op: "ir-photo" });
	}

	function enhance() {
		root.enhancing = { status: "working", step: "" };
		root.send({ op: "enhance", ai: root.enhanceAi, model: root.enhanceModel });
	}

	function cancelEnhance() {
		root.enhancing = Object.assign({}, root.enhancing, { step: "Stopping …" });
		root.send({ op: "enhance-stop" });
	}

	function undoEnhance() {
		for (const c of root.lastEnhance) root.setControl(c.key, c.from);
		root.lastEnhance = [];
		root.enhancing = {};
	}

	// ── the face ──────────────────────────────────────────────────────────
	function enroll(name) {
		root.face = { kind: "enroll", result: "progress", samples: 0, needed: 12, hint: "" };
		root.send({ op: "face-enroll", name });
	}

	function testFace() {
		root.face = { kind: "test", result: "working" };
		root.send({ op: "face-test" });
	}

	function stopFace() {
		root.send({ op: "face-stop" });
	}

	function deleteFace(id) {
		root.send({ op: "face-delete", id });
	}

	// the lock screen: look for an enrolled face for a few seconds; faceResult answers
	function checkFace(seconds) {
		if (!root.faceReady) return false;
		root.send({ op: "face-verify", seconds: seconds ?? 4 });
		return true;
	}

	function system(args) {
		root.send({ op: "system", args });
	}

	function refresh() {
		root.send({ op: "refresh" });
	}

	Timer {
		id: saving

		interval: 400
		onTriggered: file.setText(JSON.stringify(root.config, null, "\t") + "\n")
	}

	FileView {
		id: file

		path: Paths.stateFile("hpcamera.json")
		blockLoading: true
		printErrors: false
		onLoaded: {
			try {
				const data = JSON.parse(text() || "{}");
				const config = typeof data === "object" && data ? data : {};
				// before perModel the settings were the HP HD Camera's
				if (config.saved && !config.perModel) {
					config.perModel = { "30c9:000f": { saved: config.saved } };
					config.lastModel = config.lastModel ?? "30c9:000f";
				}
				delete config.saved;
				root.config = config;
			} catch (error) {
				console.warn("HpCamera: hpcamera.json is not valid JSON");
			}
			root.loaded = true;
		}
		onLoadFailed: root.loaded = true
	}

	// ── the daemon ────────────────────────────────────────────────────────
	function send(command) {
		if (daemon.running) daemon.write(JSON.stringify(command) + "\n");
	}

	function sendConfig() {
		root.send({ op: "config", perModel: root.perModel, view: root.view, virtual: root.virtual, size: root.size, fps: root.fps, photoDir: root.photoDir });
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
			if (data.model && data.model !== root.config.lastModel) root.keep({ lastModel: data.model });
			if (data.stream) root.streamState = data.stream;
			if (data.irStream) root.irState = data.irStream;
			break;
		case "frame":
			root.frame = data;
			break;
		case "irframe":
			root.irFrame = data;
			break;
		case "stream":
			root.streamState = data;
			break;
		case "ir":
			root.irState = data;
			break;
		case "face":
			if (data.kind === "verify") {
				root.faceResult(data.result ?? "error");
				break;
			}
			if (data.kind === "photo") break;
			root.face = data;
			if (data.result === "enrolled") Sounds.play("saved");
			break;
		case "photo":
			root.lastShot = data.path;
			Sounds.play("saved");
			root.shot(data.path, data.ir ? "ir" : "photo");
			break;
		case "enhance":
			root.enhancing = data;
			if (data.status === "cancelled") root.enhancing = {};
			if (data.status === "done" || data.status === "failed") {
				const changes = data.changes ?? [];
				for (const c of changes) root.keepSaved("v4l2", c.key, c.to);
				root.lastEnhance = changes;
			}
			break;
		case "models":
			root.models = data.models ?? [];
			break;
		case "error":
			root.error = data.message ?? "";
			clearError.restart();
			break;
		}
	}

	Timer {
		id: clearError

		interval: 6000
		onTriggered: root.error = ""
	}

	Process {
		id: daemon

		running: root.enabled && root.loaded
		stdinEnabled: true
		command: ["python3", "-u", root.script]
		onStarted: {
			root.sendConfig();
			if (root.watching) {
				root.send({ op: "watch", on: true });
				root.sendPreviews();
			}
		}
		stdout: SplitParser {
			onRead: line => root.handle(line)
		}
		stderr: SplitParser {
			onRead: line => {
				if (!line.startsWith("Corrupt JPEG data") && !line.includes("setPreferableTarget")) console.warn(line);
			}
		}
		onExited: {
			root.device = { online: false };
			root.frame = null;
			root.irFrame = null;
			root.streamState = {};
			root.irState = {};
			if (root.enabled) revive.restart();
		}
	}

	Timer {
		id: revive

		interval: 3000
		onTriggered: if (root.enabled && !daemon.running) daemon.running = true
	}
}
