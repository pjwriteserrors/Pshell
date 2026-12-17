pragma Singleton

import QtQuick
import Quickshell
import Quickshell.Io

// The 3D printer (an Anycubic Kobra S1 in LAN mode) through
// scripts/printer/printer.py: what it does, the slots of its ACE, its light
// and camera, and the jobs – G-code that OrcaSlicer exported into the inbox,
// each moved into a folder of its own and turned into a 3D part for the
// panel. A new job opens the panel; it prints once a slot is picked for each
// filament. The prints that ended make the statistics.
// Where the printer is, the folders and how the panel shows are kept in
// printer.json; the prints that ended in printer-history.json.
Singleton {
	id: root

	readonly property bool enabled: Plugins.on("printer")
	// the layer on the nozzle, in the 3D part and in the pictures alike
	readonly property color hot: "#ff8a30"

	property string address: ""
	property string inbox: "~/Prints/inbox"
	property string jobsDir: "~/Prints/jobs"
	// what the printer does before a print: { leveling, flow, vibration }
	property var options: ({ leveling: true, flow: false, vibration: false })
	property bool loaded: false
	readonly property bool configured: root.address !== ""

	// ── surface: a panel under the bar, or a window of its own ───────────
	property alias surface: popout
	property alias windowed: popout.windowed
	property alias windowOpen: popout.windowOpen
	readonly property bool shown: popout.shown

	Popout {
		id: popout

		popup: "printer"
	}

	// "print" | "ace" | "filament" | "stats"; the ACE's page is Filament while none is connected
	property string tab: "print"
	onTabChanged: if (root.tab === "ace" && root.direct) root.tab = "print"
	onDirectChanged: if (root.tab === "ace" && root.direct) root.tab = "print"

	// ── the printer ───────────────────────────────────────────────────────
	property bool online: false
	property string error: ""
	property string name: "Printer"
	property string firmware: ""
	// "free" | "busy"
	property string state: ""
	property var temps: ({})
	// the job on the printer: { progress, curr_layer, total_layers, remain_time (min), print_time (min), filename, state, pause }
	property var project: null
	property var lastProject: null
	// 1 silent · 2 standard · 3 sport
	property int speed: 2
	property int fan: 0
	property bool light: false
	property string cameraUrl: ""
	property bool camera: false
	property var boxes: []
	// the printer's own spool holder as a slot, when there is no ACE; else null
	property var direct: null
	readonly property var slots: root.direct ? [root.direct] : root.boxes.reduce((all, box) => all.concat(box.slots), [])
	readonly property var ace: root.boxes.length > 0 ? root.boxes[0] : null
	readonly property bool drying: Number(root.ace?.drying?.status ?? 0) === 1
	// without an ACE one spool feeds at a time: the spools are Filament's (pshell-core)
	readonly property bool hasAce: root.boxes.length > 0

	// the last ten minutes of temperatures, one sample each 5 s
	property var nozzleLog: []
	property var bedLog: []

	// ── jobs and history ──────────────────────────────────────────────────
	// newest first: { id, name, file, added, status, meta, shape, frames, marks, preview, remote, rendering }
	property var jobs: []
	// id → { done, total } while a preview renders
	property var renders: ({})
	property var uploads: ({})
	// the job the panel shows; a new one takes it over
	property string selected: ""
	// oldest first: { name, job, ended, minutes, result, progress, layers, grams, filaments }
	property var history: []

	// ── slicing (OrcaSlicer's presets, scripts/printer/slicer.py) ─────────
	property bool slicerAvailable: false
	// [{ name, layer, user, fits, made }] – this printer's first
	property var profiles: []
	property var beds: []
	property string defaultBed: "High Temp Plate"
	// the profile Orca last used with this printer
	property string defaultProcess: ""
	// the filament presets for this printer [{ name, type, user }] and the one Orca last used
	property var filamentProfiles: []
	property string defaultFilament: ""
	// what the last model was sliced with; a new model starts from it
	property var slicing: ({ process: "", bed: "", supports: null, infill: null, brim: null, orient: false })
	property bool importing: false
	// the slots picked per job in this session: id → [{ tool, slot }]
	property var chosen: ({})
	// asking the ACE what it holds
	property bool aceSyncing: false
	property real aceSyncedAt: 0

	readonly property var ended: ["finished", "stoped", "stopped", "canceled", "failed"]
	readonly property bool printing: root.project !== null && !root.ended.includes(String(root.project.state ?? ""))
	readonly property bool paused: root.printing && (Number(root.project.pause ?? 0) === 1 || root.project.state === "paused")
	readonly property real progress: root.printing ? Number(root.project.progress ?? 0) / 100 : 0
	readonly property int layer: root.printing ? Number(root.project.curr_layer ?? 0) : 0
	readonly property int layers: root.printing ? Number(root.project.total_layers ?? 0) : 0
	readonly property real secondsLeft: root.printing ? Number(root.project.remain_time ?? 0) * 60 : 0
	readonly property var printingJob: root.printing ? (root.jobs.find(job => root.isFile(job, root.project.filename)) ?? null) : null

	readonly property var stateWords: ({
		preheating: "Heating up",
		auto_leveling: "Levelling the bed",
		vibrating: "Measuring vibration",
		flow_calibrating: "Calibrating flow",
		printing: "Printing",
		pausing: "Pausing",
		paused: "Paused",
		resuming: "Resuming",
		resumed: "Printing",
		stopping: "Stopping",
		stoped: "Stopped",
		failed: "Failed",
		finished: "Finished",
		updated: "Printing"
	})
	readonly property string status: {
		if (!root.configured) return "Not set up";
		if (!root.online) return "Offline";
		if (root.printing) return root.stateWords[root.project.state] ?? "Printing";
		return root.state === "busy" ? "Busy" : "Ready";
	}
	readonly property var speeds: [
		{ value: "1", label: "Silent", icon: "volume_low" },
		{ value: "2", label: "Standard", icon: "speedometer_medium" },
		{ value: "3", label: "Sport", icon: "speedometer" }
	]
	// what the ACE dries at: material, °C, minutes
	readonly property var dryPresets: [
		{ label: "PLA", temp: 45, minutes: 240 },
		{ label: "PETG", temp: 55, minutes: 360 },
		{ label: "TPU", temp: 50, minutes: 360 },
		{ label: "ABS", temp: 60, minutes: 360 }
	]

	// ── statistics ────────────────────────────────────────────────────────
	readonly property var stats: {
		const items = root.history;
		const done = items.filter(item => item.result === "finished");
		const minutes = items.reduce((sum, item) => sum + Number(item.minutes || 0), 0);
		const grams = items.reduce((sum, item) => sum + Number(item.grams || 0), 0);
		// grams by colour and material, the biggest first
		const byColour = {};
		for (const item of items)
			for (const filament of item.filaments ?? []) {
				const key = `${(filament.color ?? []).join(",")}|${filament.type ?? ""}`;
				byColour[key] = byColour[key] ?? { color: filament.color, type: filament.type, grams: 0 };
				byColour[key].grams += Number(filament.grams || 0);
			}
		const colours = Object.values(byColour).filter(entry => entry.grams > 0).sort((a, b) => b.grams - a.grams);
		// the last fourteen days, oldest first
		const days = [];
		const today = new Date();
		today.setHours(0, 0, 0, 0);
		for (let i = 13; i >= 0; i -= 1) {
			const start = today.getTime() - i * 86400000;
			const those = items.filter(item => item.ended >= start && item.ended < start + 86400000);
			days.push({ start, count: those.length, minutes: those.reduce((sum, item) => sum + Number(item.minutes || 0), 0), failed: those.filter(item => item.result !== "finished").length });
		}
		const longest = items.reduce((best, item) => Number(item.minutes || 0) > Number(best?.minutes ?? -1) ? item : best, null);
		return {
			count: items.length,
			finished: done.length,
			rate: items.length > 0 ? done.length / items.length : 0,
			minutes,
			grams,
			colours,
			days,
			longest,
			average: done.length > 0 ? done.reduce((sum, item) => sum + Number(item.minutes || 0), 0) / done.length : 0
		};
	}

	function job(id) {
		return root.jobs.find(entry => entry.id === id) ?? null;
	}

	// a job's name without what the slicer adds: "Hanger+(Tape)_PLA_0.2_43m37s.gcode" → "Hanger (Tape)"
	// the printer's file is this job's: as printed, or carried on from a layer
	function isFile(job, filename) {
		return !!filename && (job?.remote === filename || job?.carried?.remote === filename);
	}

	// where this job's last print stopped (failed, stopped – not finished): { layer, layers }, else null
	function stoppedAt(job) {
		const last = root.lastProject;
		if (!last || root.printing || !root.isFile(job, last.filename)) return null;
		if (String(last.state) === "finished" || Number(last.progress ?? 0) >= 100) return null;
		const carried = job.carried?.remote === last.filename ? job.carried : null;
		// a print carried on counts its layers from where it began
		const offset = carried ? carried.layer - 1 : 0;
		const layer = Number(last.curr_layer ?? 0);
		return layer > 0 ? { layer: layer + offset, layers: carried ? carried.layers : Number(last.total_layers ?? 0) } : null;
	}

	function title(job) {
		return root.nameOf(job?.name ?? "");
	}

	function nameOf(file) {
		const name = String(file ?? "").replace(/\.(gcode\.3mf|gcode|stl|3mf|obj|step|stp)$/i, "").replace(/_p\d+$/, "").replace(/_(PLA|PETG|ABS|ASA|TPU|PA|PC)[^_]*_[\d.]+_(\d+[dhms])+$/i, "");
		return name.replace(/[+_]/g, " ").replace(/\s+/g, " ").trim();
	}

	function send(command) {
		if (daemon.running) daemon.write(JSON.stringify(command) + "\n");
	}

	function refresh() {
		root.send({ op: "refresh" });
	}

	function pause() {
		root.send({ op: "pause" });
	}

	function resume() {
		root.send({ op: "resume" });
	}

	function stop() {
		root.send({ op: "stop" });
	}

	function setSpeed(mode) {
		root.speed = mode;
		root.send({ op: "speed", mode });
	}

	function setLight(on) {
		root.light = on;
		root.send({ op: "light", on });
	}

	// the printer streams only while asked to; the feed window follows
	function setCamera(on) {
		root.camera = on;
		root.send({ op: "camera", on });
	}

	function dry(preset) {
		root.send({ op: "dry", on: true, temp: preset.temp, minutes: preset.minutes });
	}

	function stopDrying() {
		root.send({ op: "dry", on: false });
	}

	function forget(id) {
		if (root.selected === id) root.selected = "";
		root.send({ op: "forget", id });
	}

	// mapping: [{ tool, slot }] – one ACE slot for each filament of the file;
	// extra: more settings ({ pauses: [layer], pauseCode } from Filament)
	function start(id, mapping, extra) {
		root.send({ op: "print", id, mapping, settings: Object.assign({}, root.options, extra ?? {}) });
	}

	// carries a stopped print on from a layer (1-based): the G-code from there,
	// started without homing Z or levelling; zMode "homed" (the printer still
	// knows Z) or "measured" (zNow: the gap between nozzle and bed in mm)
	function carry(id, layer, mapping, zMode, zNow) {
		root.send({ op: "carry", id, layer, mapping, zMode, zNow });
	}

	// ── slicing ───────────────────────────────────────────────────────────
	// the settings a model is sliced with: its own, else the last ones, else the first profile for this printer
	function sliceSettings(job) {
		const own = job?.slice ?? {};
		const known = name => name && root.profiles.some(p => p.name === name) ? name : "";
		const process = own.process || known(root.slicing.process) || known(root.defaultProcess) || (root.profiles.find(p => p.fits)?.name ?? "");
		return {
			process,
			bed: own.bed || root.slicing.bed || root.defaultBed,
			supports: own.supports !== undefined ? own.supports : root.slicing.supports,
			infill: own.infill !== undefined ? own.infill : root.slicing.infill,
			brim: own.brim !== undefined ? own.brim : root.slicing.brim,
			orient: own.orient !== undefined ? !!own.orient : !!root.slicing.orient,
			// a filament preset picked by hand ("" – Orca's last for this printer)
			filament: own.filament !== undefined ? own.filament : (root.slicing.filament ?? ""),
			filaments: own.filaments ?? []
		};
	}

	// the model's colours as the ACE slots picked for them print them
	function sliceFilaments(job, mapping) {
		return root.filamentsOf(job).map(filament => {
			const pick = (mapping ?? []).find(entry => entry.tool === filament.tool);
			const slot = pick ? root.slot(pick.slot) : null;
			return { tool: filament.tool, type: slot?.type || filament.type || "PLA", color: slot?.color ?? filament.color };
		});
	}

	// the filament preset a slot's material is sliced with (slicer.py MATERIALS): "PLA Matte" is PLA
	readonly property var materials: ["PLA HIGH SPEED", "PLA SILK", "PLA+", "PLA", "PETG", "ABS", "ASA", "TPU", "PA6-CF", "PAHT-CF", "PC-CF", "PC-GF", "PA", "PC", "PEBA"]
	function materialOf(type) {
		const text = String(type || "PLA").toUpperCase();
		return root.materials.find(known => text.startsWith(known)) ?? "PLA";
	}

	// whether picking other slots needs another slice: only another material does
	function needsSlice(job, filaments) {
		const before = job?.slice?.filaments ?? [];
		return filaments.some(filament => {
			const old = before.find(entry => entry.tool === filament.tool);
			return !old || root.materialOf(old.type) !== root.materialOf(filament.type);
		});
	}

	// the same material in another colour: the part is painted, not sliced
	function recolor(job, mapping) {
		if (!job) return;
		const colours = {};
		for (const pick of mapping) {
			const slot = root.slot(pick.slot);
			if (slot) colours[String(pick.tool)] = slot.color;
		}
		root.send({ op: "recolor", id: job.id, mapping, colours });
	}

	function sliceJob(job, settings) {
		if (!job || job.kind !== "model") return;
		const next = Object.assign({}, settings);
		root.send({ op: "slice", id: job.id, settings: next });
		const kept = Object.assign({}, next);
		delete kept.filaments;
		root.slicing = kept;
		root.save();
	}

	function setPlate(id, plate) {
		root.send({ op: "plate", id, plate });
	}

	function layOnFace(id, face) {
		root.send({ op: "lay", id, face });
	}

	function resetPlacement(id) {
		root.send({ op: "unlay", id });
	}

	function loadProfiles() {
		root.send({ op: "profiles" });
	}

	// files dropped on the panel: copied into the inbox, taken like any there
	readonly property var accepts: [".gcode", ".3mf", ".stl", ".obj", ".step", ".stp", ".json", ".orca_printer", ".orca_filament", ".bbscfg", ".bbsflmt"]
	function takes(path) {
		const lower = String(path).toLowerCase();
		return root.accepts.some(ending => lower.endsWith(ending));
	}
	function addFiles(paths) {
		const wanted = (paths ?? []).filter(path => root.takes(path));
		if (wanted.length > 0) root.send({ op: "add", paths: wanted });
		return wanted.length;
	}

	// a print that finished, while the shell runs (the panel throws confetti)
	signal finished(string name)

	// the shell's file chooser; a preset or a bundle goes into Orca's presets
	function importProfile() {
		Files.pick({ title: "Import a slicer profile", multiple: true, filters: ["*.json", "*.orca_printer", "*.orca_filament", "*.bbscfg", "*.bbsflmt", "*.zip"] }, paths => {
			for (const path of paths) {
				root.importing = true;
				root.send({ op: "import", path: path });
			}
		});
	}

	function setOption(key, value) {
		const next = Object.assign({}, root.options);
		next[key] = value;
		root.options = next;
		root.save();
	}

	function setAddress(address) {
		root.address = String(address || "").trim();
		root.save();
	}

	function save() {
		settings.setText(JSON.stringify({ address: root.address, inbox: root.inbox, jobs: root.jobsDir, options: root.options, windowed: root.windowed, slicing: root.slicing }, null, "\t") + "\n");
	}

	// ── surface ───────────────────────────────────────────────────────────
	function open() {
		if (!root.enabled) return;
		popout.open();
	}

	function close() {
		popout.close();
	}

	function toggle() {
		if (root.shown) root.close();
		else root.open();
	}

	function show(id) {
		root.selected = id;
		root.tab = "print";
		root.open();
	}

	function popOut() {
		popout.popOut();
		root.save();
	}

	function dock() {
		popout.dock();
		root.save();
		root.open();
	}

	// ── helpers for the views ─────────────────────────────────────────────
	// the slot that fits a filament best: the same material first, then the nearest colour
	function suggest(filament, taken) {
		const loaded = root.slots.filter(slot => slot.type !== "");
		if (loaded.length === 0) return -1;
		const material = String(filament.type || "").toLowerCase();
		const distance = (a, b) => Math.hypot(a[0] - b[0], a[1] - b[1], a[2] - b[2]);
		let best = -1;
		let bestScore = Infinity;
		for (const slot of loaded) {
			const type = String(slot.type).toLowerCase();
			const same = type === material ? 0 : (type.startsWith(material) || material.startsWith(type) ? 120 : 400);
			const score = same + distance(slot.color, filament.color) + ((taken ?? []).includes(slot.slot) ? 60 : 0);
			if (score < bestScore) {
				bestScore = score;
				best = slot.slot;
			}
		}
		return best;
	}

	// a model's own colours before it is sliced, a G-code's after
	function filamentsOf(job) {
		if (job?.kind === "model") return job.filaments ?? [];
		return job?.meta?.filaments ?? [];
	}

	// the slots a job is printed from: picked before (a model keeps them with its slicing), else suggested
	function mappingFor(job) {
		if (!job) return [];
		const tools = root.filamentsOf(job).map(filament => filament.tool);
		const fits = mapping => Array.isArray(mapping) && tools.every(tool => mapping.some(pick => pick.tool === tool && pick.slot >= 0 && root.slot(pick.slot) !== null));
		for (const kept of [root.chosen[job.id], job.slice?.mapping, job.mapping])
			if (fits(kept)) return kept.filter(pick => tools.includes(pick.tool));
		return root.suggestAll(job);
	}

	function remember(job, mapping) {
		if (!job) return;
		const next = Object.assign({}, root.chosen);
		next[job.id] = mapping;
		root.chosen = next;
	}

	// asks the ACE again what it holds (a spool changed, a new one went in)
	function syncAce() {
		root.aceSyncing = true;
		aceTimeout.restart();
		root.send({ op: "ace" });
	}

	function suggestAll(job) {
		const out = [];
		for (const filament of root.filamentsOf(job)) {
			const slot = root.suggest(filament, out.map(pick => pick.slot));
			out.push({ tool: filament.tool, slot });
		}
		return out;
	}

	// how many filaments a job has too many for the printer's own spool; 0 when it can print
	function needsAce(job) {
		const count = (job?.meta?.filaments ?? root.filamentsOf(job)).length;
		return root.direct && count > 1 ? count : 0;
	}

	function slot(index) {
		return root.slots.find(slot => slot.slot === index) ?? null;
	}

	// the picture of a layer (1-based, as the printer counts) from above
	function frameIndex(job, layer) {
		const marks = job?.marks ?? [];
		if (marks.length === 0) return -1;
		const wanted = Math.max(0, layer - 1);
		let low = 0;
		let high = marks.length - 1;
		while (low < high) {
			const middle = (low + high) >> 1;
			if (marks[middle] >= wanted) high = middle;
			else low = middle + 1;
		}
		return low;
	}

	function frameUrl(job, kind, index) {
		if (!job || index < 0) return "";
		return `file://${job.preview}/${kind}-${String(index).padStart(3, "0")}.png`;
	}

	function rgb(color) {
		const c = color ?? [128, 128, 128];
		return Qt.rgba(c[0] / 255, c[1] / 255, c[2] / 255, 1);
	}

	function grams(value) {
		return value >= 1000 ? `${(value / 1000).toFixed(2)} kg` : `${Math.round(value)} g`;
	}

	function handle(line) {
		let data = null;
		try {
			data = JSON.parse(line);
		} catch (error) {
			return;
		}
		switch (data.ev) {
		case "ready":
			daemon.write(JSON.stringify({
				address: root.address,
				inbox: root.inbox,
				jobs: root.jobsDir,
				cache: `${Paths.cache}/printer`,
				history: Paths.stateFile("printer-history.json")
			}) + "\n");
			root.loadProfiles();
			break;
		case "conn":
			root.online = !!data.online;
			root.error = data.error ?? "";
			if (data.name) root.name = data.name;
			if (data.camera) root.cameraUrl = data.camera;
			break;
		case "status":
			if (data.temps) root.temps = Object.assign({}, root.temps, data.temps);
			if (data.state !== undefined) {
				root.state = data.state;
				root.firmware = data.firmware ?? root.firmware;
				root.project = data.project ?? null;
				if (data.last) root.lastProject = data.last;
				if (data.speed) root.speed = data.speed;
				if (data.fan !== undefined && data.fan !== null) root.fan = data.fan;
			}
			break;
		case "progress":
			if (root.project) {
				const next = Object.assign({}, root.project);
				for (const key of ["progress", "curr_layer", "total_layers", "remain_time", "print_time", "filename"])
					if (data[key] !== undefined && data[key] !== null) next[key] = data[key];
				root.project = next;
			}
			break;
		case "light":
			root.light = !!data.on;
			break;
		case "ace":
			root.boxes = data.boxes ?? [];
			root.direct = data.direct ?? null;
			root.aceSyncing = false;
			root.aceSyncedAt = Date.now();
			break;
		case "jobs":
			root.jobs = data.jobs ?? [];
			if (root.selected !== "" && !root.job(root.selected)) root.selected = "";
			break;
		case "history":
			root.history = data.items ?? [];
			break;
		case "profiles":
			root.slicerAvailable = !!data.available;
			root.profiles = data.processes ?? [];
			root.beds = data.beds ?? [];
			root.defaultBed = data.bed || root.defaultBed;
			root.defaultProcess = data.process ?? "";
			root.filamentProfiles = data.filaments ?? [];
			root.defaultFilament = data.filament ?? "";
			break;
		case "imported":
			root.importing = false;
			if ((data.names ?? []).length > 0)
				Notifs.pushInternal("done", "Profile imported", data.names.join(", "), { icon: "printer_3d" });
			else
				Notifs.pushInternal("error", "Nothing imported", "No process or filament profile in that file", { icon: "printer_3d" });
			break;
		case "render": {
			const next = Object.assign({}, root.renders);
			if (data.done >= data.total) delete next[data.id];
			else next[data.id] = { done: data.done, total: data.total };
			root.renders = next;
			break;
		}
		case "upload": {
			const next = Object.assign({}, root.uploads);
			if (data.sent >= data.size) delete next[data.id];
			else next[data.id] = { sent: data.sent, size: data.size };
			root.uploads = next;
			break;
		}
		case "arrived":
			root.show(data.id);
			break;
		case "started":
			Notifs.pushInternal("done", "Print sent", root.title(root.job(data.id)), { icon: "printer_3d" });
			Filament.started(data.id, data.remote);
			break;
		case "curve":
			Filament.takeCurve(data.id, data.layers, data.seconds);
			break;
		case "ended": {
			const name = root.nameOf(data.name);
			const actions = [{ label: "Show", icon: "printer_3d", run: () => root.open() }];
			if (data.result === "finished") root.finished(name);
			Wled.printEnded(data.result);
			HomeActivity.printEnded(data.result, name);
			// told once core took off the filament it used (the phone tells by itself)
			Filament.printEnded(data.result, name, data.minutes, data.progress, actions);
			break;
		}
		case "answer":
			if (data.code && data.code !== 200)
				Notifs.pushInternal("error", "Printer", `${data.action}: ${data.msg || data.code}`, { icon: "printer_3d" });
			break;
		case "error":
			if (data.what === "import") root.importing = false;
			if (["print", "render", "inbox", "light", "camera", "dry", "speed", "pause", "resume", "stop", "import", "lay", "unlay"].includes(data.what))
				Notifs.pushInternal("error", data.what === "print" ? "Print failed" : "Printer", data.msg ?? "", { icon: "printer_3d" });
			break;
		}
	}

	// the feed closes when the printer goes away
	onOnlineChanged: if (!root.online) root.camera = false

	// the address core found (pshell_core/printer.py), taken while none is
	// set here or the one set here does not answer
	function adoptAddress() {
		if (!root.enabled || !root.loaded || !Netcore.online || root.online) return;
		Netcore.call("GET", "/api/smarthome/printer", null, data => {
			const found = String(data?.address ?? "");
			if (found !== "" && found !== root.address && !root.online) root.setAddress(found);
		});
	}
	onLoadedChanged: root.adoptAddress()
	onEnabledChanged: root.adoptAddress()
	Connections {
		target: Netcore

		function onOnlineChanged() {
			root.adoptAddress();
		}
	}
	Timer {
		interval: 600000
		repeat: true
		running: root.enabled && !root.online && Netcore.online
		onTriggered: root.adoptAddress()
	}

	FileView {
		id: settings

		path: Paths.stateFile("printer.json")
		blockLoading: true
		printErrors: false
		onLoaded: {
			try {
				const data = JSON.parse(String(text() || "{}"));
				root.address = String(data.address ?? "");
				if (data.inbox) root.inbox = data.inbox;
				if (data.jobs) root.jobsDir = data.jobs;
				if (data.options && typeof data.options === "object") root.options = Object.assign({}, root.options, data.options);
				root.windowed = data.windowed === true;
				if (data.slicing && typeof data.slicing === "object") root.slicing = Object.assign({}, root.slicing, data.slicing);
			} catch (error) {}
			root.loaded = true;
		}
		onLoadFailed: root.loaded = true
	}

	Process {
		id: daemon

		running: root.enabled && root.loaded && root.configured
		stdinEnabled: true
		command: ["python3", "-u", `${Paths.scripts}/printer/printer.py`]
		stdout: SplitParser {
			onRead: line => root.handle(line)
		}
		onExited: {
			root.online = false;
			if (root.enabled && root.configured) revive.restart();
		}
	}

	// a daemon that died comes back; a new address means a new one
	onAddressChanged: if (daemon.running) daemon.running = false
	Timer {
		id: revive

		interval: 4000
		onTriggered: if (root.enabled && root.configured && !daemon.running) daemon.running = true
	}

	// the ACE did not answer: the button stops turning
	Timer {
		id: aceTimeout

		interval: 8000
		onTriggered: root.aceSyncing = false
	}


	Timer {
		interval: 5000
		repeat: true
		running: root.online
		onTriggered: {
			root.nozzleLog = root.nozzleLog.concat([Number(root.temps.curr_nozzle_temp ?? 0)]).slice(-120);
			root.bedLog = root.bedLog.concat([Number(root.temps.curr_hotbed_temp ?? 0)]).slice(-120);
		}
	}
}
