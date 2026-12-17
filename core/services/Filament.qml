pragma Singleton

import QtQuick
import Quickshell
import Quickshell.Io

// The spools at home (docs/printer.md "Filament"): kept by pshell-core
// (pshell_core/filament.py) beside the printer, so the shell, the phone and
// the portal see one stock. Here: the stock and the running plan as core
// sends them (GET and the event `filament`), every change to them, the
// filament curve of a job (printer.py `curve`) against the spools picked
// for it (core's forecast), the plan core follows once the print started,
// and around it the notifications, a task when a spool runs low, the swap
// and the end in the calendar.
// What only this PC keeps (filament.json): the task list for low spools and
// the spools a task was made for.
Singleton {
	id: root

	readonly property bool enabled: Plugins.on("printer") && Netcore.enabled
	readonly property bool online: root.enabled && Netcore.online
	property bool ready: false
	readonly property string base: "/api/smarthome/filament"

	// ── core's view ───────────────────────────────────────────────────────
	property var spools: []
	property string loaded: ""
	property var brands: ({})
	property var settings: ({ low: 100, buffer: 15, warn: 10, pauseBy: "core", kwh: 0.32, plug: "", dryDays: 30 })
	property var stock: ({ grams: 0, value: 0, count: 0 })
	// the print core follows: { file, name, layer, layers, grams, segments, swaps, waiting, started, pauseBy }
	property var plan: null
	property var prints: []

	readonly property var loadedSpool: root.spool(root.loaded)
	readonly property var waiting: root.plan?.waiting ?? null
	// the next swap of the running plan that has not happened
	readonly property var nextSwap: (root.plan?.swaps ?? []).find(swap => !swap.done && swap.layer > (root.plan?.layer ?? 0)) ?? null

	// ── this PC ───────────────────────────────────────────────────────────
	// the tasks group a low spool goes to
	property string taskGroup: "Inbox"
	// spool ids a task was made for (until the spool is full again)
	property var tasked: []
	// job id → { layers, seconds, key } from the daemon
	property var curves: ({})
	// job id → { segments, name, remote } while a print starts from here
	property var starting: ({})
	// the file of the plan this PC posted: its end may add tasks here
	property string ownFile: ""

	// ── names and numbers ─────────────────────────────────────────────────
	readonly property var materials: ["PLA", "PLA Matte", "PLA Silk", "PLA+", "PETG", "TPU", "ABS", "ASA", "PA", "PC"]
	// g per metre of 1.75 mm: the density times 2.405 cm³ a metre
	readonly property var densities: ({ PLA: 1.24, PETG: 1.27, TPU: 1.21, ABS: 1.04, ASA: 1.07, PA: 1.14, PC: 1.2 })
	readonly property var palette: [
		{ name: "Black", hex: "#1f1f22" }, { name: "White", hex: "#f2f0ea" }, { name: "Grey", hex: "#8a8d91" },
		{ name: "Red", hex: "#c8302e" }, { name: "Orange", hex: "#f07a2a" }, { name: "Yellow", hex: "#f2c531" },
		{ name: "Green", hex: "#3f8f4a" }, { name: "Blue", hex: "#2f62b8" }, { name: "Purple", hex: "#6c45a8" },
		{ name: "Pink", hex: "#e58bb5" }, { name: "Brown", hex: "#7a5233" }, { name: "Beige", hex: "#d9c7a3" }
	]

	function spool(id) {
		return id ? (root.spools.find(entry => entry.id === id) ?? null) : null;
	}

	function label(spool) {
		if (!spool) return "";
		return spool.name || spool.material || "Spool";
	}

	function colour(spool) {
		return spool?.colour || "#808080";
	}

	function rgbOf(hex) {
		const c = String(hex || "#808080").replace("#", "");
		return [parseInt(c.slice(0, 2), 16) || 0, parseInt(c.slice(2, 4), 16) || 0, parseInt(c.slice(4, 6), 16) || 0];
	}

	function hexOf(rgb) {
		return "#" + (rgb ?? [128, 128, 128]).slice(0, 3).map(v => Math.max(0, Math.min(255, Math.round(v))).toString(16).padStart(2, "0")).join("");
	}

	// how far apart two colours look (redmean, as core counts it)
	function distance(a, b) {
		const x = root.rgbOf(a);
		const y = root.rgbOf(b);
		const mean = (x[0] + y[0]) / 2;
		const dr = x[0] - y[0];
		const dg = x[1] - y[1];
		const db = x[2] - y[2];
		return Math.sqrt((2 + mean / 256) * dr * dr + 4 * dg * dg + (2 + (255 - mean) / 256) * db * db);
	}

	// the plain word for a colour, for search: "black", "blue" …
	function colourWord(hex) {
		let best = root.palette[0];
		let far = Infinity;
		for (const entry of root.palette) {
			const d = root.distance(hex, entry.hex);
			if (d < far) {
				far = d;
				best = entry;
			}
		}
		return best.name;
	}

	function baseOf(material) {
		const upper = String(material || "PLA").toUpperCase();
		for (const known of ["PETG", "PLA", "TPU", "ABS", "ASA", "PA", "PC", "PVA", "HIPS"])
			if (upper.startsWith(known)) return known;
		return upper.split(" ")[0] || "PLA";
	}

	function metres(spool) {
		const density = root.densities[root.baseOf(spool?.material)] ?? 1.24;
		return Number(spool?.left ?? 0) / (density * 2.405);
	}

	function money(value) {
		return `€${Number(value || 0).toFixed(2)}`;
	}

	function grams(value) {
		const v = Number(value || 0);
		return v >= 1000 ? `${(v / 1000).toFixed(1)} kg` : `${Math.round(v)} g`;
	}

	function day(text) {
		if (!text) return "–";
		const date = new Date(`${text}T12:00:00`);
		return Qt.formatDate(date, date.getFullYear() === new Date().getFullYear() ? "d MMM" : "MMM yyyy");
	}

	function ago(ms) {
		if (!ms) return "never weighed";
		const days = Math.floor((Date.now() - ms) / 86400000);
		if (days <= 0) return "weighed today";
		if (days === 1) return "weighed yesterday";
		return `weighed ${days} days ago`;
	}

	function at(ms) {
		return Qt.formatTime(new Date(ms), "HH:mm");
	}

	// a time of day at night, when nobody swaps a spool
	function atNight(ms) {
		const hour = new Date(ms).getHours();
		return hour >= 22 || hour < 7;
	}

	// what a job looks like it is printed in: the slicer's first filament
	function slicedColour(job) {
		const filament = (Printer.filamentsOf(job) ?? [])[0];
		return filament?.color ? root.hexOf(filament.color) : "";
	}

	function slicedMaterial(job) {
		return String((Printer.filamentsOf(job) ?? [])[0]?.type ?? "");
	}

	// the stock's spool that suits a job best: the one in the printer when it
	// is of the material, else the same material, nearest colour, enough
	function suggestFor(job) {
		const usable = root.spools.filter(entry => !entry.empty);
		if (usable.length === 0) return "";
		const colour = root.slicedColour(job);
		const material = root.baseOf(root.slicedMaterial(job) || "PLA");
		const need = Number(job?.meta?.grams ?? 0) + Number(root.settings.buffer ?? 15);
		const loaded = root.loadedSpool;
		// the one in the printer when it is of the material (another colour gets a hint, not another spool)
		if (loaded && !loaded.empty && root.baseOf(loaded.material) === material) return loaded.id;
		const score = entry => (root.baseOf(entry.material) === material ? 0 : 600) + (colour ? root.distance(entry.colour, colour) : 0) + (entry.left >= need ? 0 : 200) + entry.left / 100;
		return usable.slice().sort((a, b) => score(a) - score(b))[0].id;
	}

	// a spool of the same material and look that holds the whole job alone
	function fullFor(spoolId, grams) {
		const picked = root.spool(spoolId);
		if (!picked) return null;
		const need = Number(grams || 0) + Number(root.settings.buffer ?? 15);
		const same = root.spools.filter(entry => !entry.empty && entry.left >= need && root.baseOf(entry.material) === root.baseOf(picked.material) && root.distance(entry.colour, picked.colour) < 60);
		return same.sort((a, b) => a.left - b.left)[0] ?? null;
	}

	// ── talking to core ───────────────────────────────────────────────────
	function call(method, path, body, done) {
		Netcore.call(method, root.base + path, body, (data, error) => {
			if (data && Array.isArray(data.spools)) root.take(data);
			if (error && !done) Notifs.pushInternal("error", "Filament", error, { icon: "printer_3d", phone: false });
			if (done) done(data, error);
		});
	}

	function load() {
		if (!root.online) return;
		root.call("GET", "", null, null);
	}

	function take(view) {
		const before = root.spools;
		root.spools = view.spools ?? [];
		root.loaded = String(view.loaded ?? "");
		root.brands = view.brands ?? {};
		if (view.settings) root.settings = Object.assign({}, root.settings, view.settings);
		root.stock = view.stock ?? root.stock;
		// the plan from here ended: its low spools were told before
		if (root.plan && !view.plan) root.ownFile = "";
		root.plan = view.plan ?? null;
		root.prints = view.prints ?? [];
		root.ready = true;
		root.checkLow(before);
	}

	function add(fields, done) {
		root.call("POST", "/spools", fields, done);
	}

	function edit(id, fields, done) {
		root.mine = true;
		root.call("PATCH", `/spools/${encodeURIComponent(id)}`, fields, done);
	}

	function remove(id, done) {
		root.call("DELETE", `/spools/${encodeURIComponent(id)}`, null, done);
	}

	function weigh(id, gross, tare, done) {
		const body = { gross: Number(gross) };
		if (tare !== undefined && tare !== null && tare !== "") body.tare = Number(tare);
		root.mine = true;
		root.call("POST", `/spools/${encodeURIComponent(id)}/weigh`, body, done);
	}

	// the spool now in the printer ("" none); during a swap the one the print goes on with
	function putIn(id, resume, done) {
		root.call("POST", "/load", resume ? { id, resume: true } : { id }, done);
	}

	function setSetting(key, value) {
		const body = {};
		body[key] = value;
		root.settings = Object.assign({}, root.settings, body);
		root.call("PATCH", "/settings", body, null);
	}

	function swapNow(spoolId) {
		root.call("POST", "/swap", spoolId ? { spool: spoolId } : {}, null);
	}

	function dropPlan() {
		root.call("DELETE", "/plan", null, null);
	}

	// done(result, error): where each spool ends, the swaps, what is short, the cost
	function forecast(curve, segments, done) {
		const body = { layers: curve.layers, seconds: curve.seconds };
		if (segments && segments.length > 0) body.segments = segments;
		Netcore.call("POST", root.base + "/forecast", body, (data, error) => done(data, error));
	}

	// ── the jobs of this PC: core says which spool a job fits ─────────────
	property string jobsSent: ""

	function pushJobs() {
		if (!root.online) return;
		const jobs = Printer.jobs.filter(job => Number(job.meta?.grams ?? 0) > 0).slice(0, 300).map(job => ({ name: Printer.title(job), grams: Number(job.meta.grams), material: root.slicedMaterial(job) }));
		const text = JSON.stringify(jobs);
		if (text === root.jobsSent) return;
		root.jobsSent = text;
		Netcore.call("PUT", root.base + "/jobs", { jobs }, (data, error) => {
			if (error) root.jobsSent = "";
		});
	}

	Timer {
		id: jobsLater

		interval: 3000
		onTriggered: root.pushJobs()
	}

	Connections {
		target: Printer

		function onJobsChanged() {
			if (root.online) jobsLater.restart();
		}
	}

	// ── the filament curve of a job ───────────────────────────────────────
	function curveKey(job) {
		return `${job?.file ?? ""}|${job?.meta?.grams ?? 0}|${job?.meta?.layers ?? 0}`;
	}

	function curveOf(job) {
		const kept = root.curves[job?.id ?? ""];
		return kept && kept.key === root.curveKey(job) && kept.layers.length > 0 ? kept : null;
	}

	property var asked: ({})

	function askCurve(job) {
		if (!job || !(Number(job.meta?.layers ?? 0) > 0) || root.curveOf(job)) return;
		const key = root.curveKey(job);
		if (root.asked[job.id] === key) return;
		root.asked[job.id] = key;
		Printer.send({ op: "curve", id: job.id });
	}

	// printer.py's `curve` event
	function takeCurve(id, layers, seconds) {
		const job = Printer.job(id);
		const next = Object.assign({}, root.curves);
		next[id] = { layers: layers ?? [], seconds: seconds ?? [], key: root.curveKey(job) };
		root.curves = next;
		if (root.starting[id]?.remote) root.postPlan(id);
	}

	// ── a print from here ─────────────────────────────────────────────────
	// segments: [{ spool, from, then? }] as the forecast took them; swaps: its swaps
	function start(job, segments, swaps) {
		if (!job) return;
		const extra = {};
		if (root.settings.pauseBy === "gcode") {
			const layers = (swaps ?? []).map(swap => swap.layer).filter(layer => layer > 1);
			if (layers.length > 0) {
				extra.pauses = layers;
				extra.pauseCode = "M600";
			}
		}
		const next = Object.assign({}, root.starting);
		next[job.id] = { segments: segments ?? [], name: Printer.title(job), remote: "" };
		root.starting = next;
		// the printer's own holder is a slot too: printer.py knows a print without an ACE by it
		Printer.start(job.id, Printer.mappingFor(job).filter(pick => pick.slot >= 0), extra);
	}

	// printer.py's `started`: core follows the print from now on
	function started(id, remote) {
		if (!root.starting[id]) return;
		root.starting[id].remote = String(remote ?? "");
		const job = Printer.job(id);
		if (root.curveOf(job)) root.postPlan(id);
		else root.askCurve(job);
	}

	function postPlan(id) {
		const job = Printer.job(id);
		const what = root.starting[id];
		const curve = root.curveOf(job);
		if (!what || !curve) return;
		const next = Object.assign({}, root.starting);
		delete next[id];
		root.starting = next;
		const body = { file: what.remote, name: what.name, layers: curve.layers, seconds: curve.seconds };
		if (what.segments.length > 0) body.segments = what.segments;
		root.ownFile = what.remote;
		root.call("POST", "/plan", body, (data, error) => {
			if (error) Notifs.pushInternal("error", "No filament plan", error, { icon: "printer_3d", phone: false });
			else root.load();
		});
	}

	// ── notifications ─────────────────────────────────────────────────────
	function notice(notice) {
		if (!notice || !Plugins.on("printer")) return;
		const kind = String(notice.kind ?? "");
		const show = { label: "Show", icon: "printer_3d", run: () => {
				Printer.tab = "print";
				Printer.open();
			} };
		if (kind === "spool_swap_soon") {
			Notifs.pushInternal("running", notice.title, notice.text, { icon: "printer_3d", sound: "reminder", duration: 20000, phone: false, actions: [show] });
		} else if (kind === "spool_swap") {
			// the plan's `waiting` comes with the next event: the spool is looked up when clicked
			const actions = [{ label: "Resume", icon: "play", run: () => {
					const wanted = root.waiting?.spool ?? "";
					if (wanted) root.putIn(wanted, true);
					else root.openPage();
				} }];
			actions.push({ label: "Other spool", icon: "swap_horizontal", run: () => {
					Printer.tab = "print";
					Printer.open();
				} });
			if (Printer.cameraUrl !== "") actions.push({ label: "Camera", icon: "video", run: () => Printer.setCamera(true) });
			Notifs.pushInternal("running", notice.title, notice.text, { icon: "printer_3d", sound: "reminder", sticky: true, phone: false, actions });
		} else if (kind === "filament_low") {
			// the task follows the event `filament_low` (only on the PC that printed)
			lowLater.notice = notice;
			lowLater.restart();
		}
	}

	Timer {
		id: lowLater

		property var notice: null
		interval: 1500
		onTriggered: {
			const n = lowLater.notice;
			if (!n) return;
			Notifs.pushInternal("running", n.title, root.lastTasked !== "" ? "On the shopping list" : String(n.text ?? ""), {
				icon: "printer_3d",
				phone: false,
				duration: 12000,
				actions: [{ label: "Filament", icon: "printer_3d", run: () => root.openPage() }]
			});
			root.lastTasked = "";
		}
	}

	// a print that ended (Printer.qml): told once core took off what it used
	property var ending: null

	function printEnded(result, name, minutes, progress, actions) {
		root.ending = { result, name, minutes, progress, actions };
		// core may have logged it already, else it comes in a moment while a plan ran
		const last = root.prints[root.prints.length - 1];
		if (last && Date.now() - Number(last.ended) < 120000) root.tellEnd(last);
		else if (root.online && root.plan) endLater.restart();
		else root.tellEnd(null);
	}

	Timer {
		id: endLater

		interval: 8000
		onTriggered: root.tellEnd(null)
	}

	function tellEnd(record) {
		const end = root.ending;
		if (!end) return;
		root.ending = null;
		endLater.stop();
		const extra = { icon: "printer_3d", actions: end.actions, duration: 15000, phone: false };
		if (end.result === "finished") {
			let detail = `${end.name} · ${Format.duration(Number(end.minutes) * 60)}`;
			if (record && record.grams > 0) {
				const last = (record.spools ?? []).map(part => root.spool(part.spool)).filter(spool => spool !== null).pop();
				detail = `−${Math.round(record.grams)} g${last ? ` · ${root.label(last)}: ${Math.round(last.left)} g left` : ""} · ${root.money(Number(record.cost || 0) + Number(record.power || 0))}`;
			}
			Notifs.pushInternal("done", `${end.name} finished`, detail, Object.assign(extra, { sound: "taskDone" }));
		} else {
			const waste = record && record.grams > 0 ? ` · ${Math.round(record.grams)} g waste` : "";
			Notifs.pushInternal("error", end.result === "failed" ? "Print failed" : "Print stopped", `${end.name} · at ${end.progress} %${waste}`, extra);
		}
	}

	// ── tasks: a spool going low lands on the shopping list ───────────────
	property bool mine: false
	property string lastTasked: ""
	property var waitingTasks: []

	Connections {
		target: Plugins.on("todos") ? Todos : null

		function onTasksLoadedChanged() {
			const waiting = root.waitingTasks;
			root.waitingTasks = [];
			if (Todos.tasksLoaded) for (const spool of waiting) root.addTask(spool);
		}
	}

	function taskText(spool) {
		return `Filament: ${[spool.name, spool.material].filter(part => !!part).join(" ")}${spool.brand ? ` (${spool.brand})` : ""}`;
	}

	function addTask(spool) {
		if (!spool || root.tasked.includes(spool.id) || !Plugins.on("todos")) return false;
		// the tasks file is read a moment after the shell starts: then
		if (!Todos.tasksLoaded) {
			if (!root.waitingTasks.some(entry => entry.id === spool.id)) root.waitingTasks = root.waitingTasks.concat([spool]);
			return false;
		}
		const text = root.taskText(spool);
		if (Todos.openTasks.some(task => task.text === text)) {
			root.tasked = root.tasked.concat([spool.id]);
			root.saveLocal();
			return false;
		}
		const group = Todos.findGroup(root.taskGroup) ? root.taskGroup : Todos.inbox;
		Todos.addPlain(group, text);
		root.tasked = root.tasked.concat([spool.id]);
		root.lastTasked = spool.id;
		root.saveLocal();
		return true;
	}

	// after a change: low spools of a change from here get a task; full ones lose the mark
	function checkLow(before) {
		const refilled = root.tasked.filter(id => {
			const spool = root.spool(id);
			return !spool || (!spool.low && !spool.empty);
		});
		if (refilled.length > 0) {
			root.tasked = root.tasked.filter(id => !refilled.includes(id));
			root.saveLocal();
		}
		if (!root.mine) return;
		root.mine = false;
		for (const spool of root.spools) {
			const was = before.find(entry => entry.id === spool.id);
			if ((spool.low || spool.empty) && was && !was.low && !was.empty) root.addTask(spool);
		}
	}

	function openPage() {
		Printer.tab = "filament";
		Printer.open();
	}

	// the Filament page on a spool, or with its popover: { kind: "show" | "weigh" | "add" | "edit", id }
	property var pending: null

	function show(kind, id) {
		root.pending = { kind: String(kind || "show"), id: String(id || "") };
		root.openPage();
	}

	// ── core's events ─────────────────────────────────────────────────────
	Connections {
		target: root.enabled ? Nas : null

		function onCoreEvent(message) {
			const type = String(message.type ?? String(message.event).slice(5));
			if (type === "hello") {
				root.jobsSent = "";
				loadLater.restart();
			} else if (type === "filament") {
				const before = root.prints.length;
				root.take(message);
				if (root.ending && root.prints.length > before) root.tellEnd(root.prints[root.prints.length - 1]);
			} else if (type === "filament_low") {
				// a print from here took it low: onto the list
				const spool = message.spool;
				if (spool && root.ownFile !== "") root.addTask(spool);
			} else if (type === "smarthome_notice") {
				root.notice(message.notice);
			}
		}
	}

	Timer {
		id: loadLater

		interval: 800
		onTriggered: {
			root.load();
			root.pushJobs();
		}
	}

	onOnlineChanged: if (root.online) loadLater.restart()
	Component.onCompleted: if (root.online) loadLater.restart()

	// the countdown to the swap and the calendar move with the clock
	property real now: Date.now()

	Timer {
		interval: 30000
		repeat: true
		running: root.enabled
		onTriggered: root.now = Date.now()
	}

	// grams still to print from a layer on: the curve of the job printing, else by its progress
	function restFrom(layer) {
		const curve = root.curveOf(Printer.printingJob);
		if (curve) {
			const total = Number(curve.layers[curve.layers.length - 1] ?? 0);
			return total - (layer >= 2 ? Number(curve.layers[Math.min(layer, curve.layers.length) - 2] ?? 0) : 0);
		}
		return Number(root.plan?.grams ?? 0) * (1 - Printer.progress);
	}

	// ── the calendar: the swap and the end of the running plan ────────────
	function calendarOn(key) {
		const plan = root.plan;
		if (!plan || !Printer.printing) return [];
		const out = [];
		const make = (id, subject, at, minutes) => {
			// to the minute, so the entry does not move with every layer
			const start = Math.round(at / 60000) * 60000;
			return {
				id: `printer:${id}`,
				source: "printer",
				readOnly: true,
				subject,
				start: new Date(start).toISOString(),
				end: new Date(start + minutes * 60000).toISOString(),
				allDay: false,
				days: [key],
				location: "",
				joinUrl: "",
				online: false,
				webLink: "",
				body: "",
				showAs: "free",
				cancelled: false,
				response: "",
				recurring: false,
				private: false,
				isOrganizer: true,
				organizer: { name: "Printer", email: "" },
				attendees: [],
				calendar: "Printer",
				color: "",
				reminder: -1
			};
		};
		const dayOf = ms => {
			const d = new Date(ms);
			return `${d.getFullYear()}-${String(d.getMonth() + 1).padStart(2, "0")}-${String(d.getDate()).padStart(2, "0")}`;
		};
		for (const swap of plan.swaps ?? []) {
			if (swap.done || !swap.at || dayOf(swap.at) !== key) continue;
			out.push(make(`swap:${plan.file}:${swap.layer}`, `${swap.change ? "Colour change" : "Spool swap"} · ${plan.name}`, swap.at, 15));
		}
		if (Printer.secondsLeft > 0) {
			const end = root.now + Printer.secondsLeft * 1000;
			if (dayOf(end) === key) out.push(make(`end:${plan.file}`, `${plan.name} ends`, end, 15));
		}
		return out;
	}

	// ── labels: a sheet with a QR code per spool (pshell:spool:<id>) ──────
	function labels(ids) {
		const chosen = (ids ?? []).map(id => root.spool(id)).filter(spool => spool !== null);
		if (chosen.length === 0) return;
		const items = chosen.map(spool => ({ id: spool.id, name: root.label(spool), material: spool.material, brand: spool.brand, colour: spool.colour, net: spool.net }));
		const out = `${Paths.cache}/printer/labels.html`;
		Quickshell.execDetached(["python3", `${Paths.scripts}/printer/labels.py`, out, JSON.stringify(items)]);
	}

	// ── what only this PC keeps ───────────────────────────────────────────
	function setTaskGroup(name) {
		root.taskGroup = String(name || "Inbox");
		root.saveLocal();
	}

	function saveLocal() {
		local.setText(JSON.stringify({ taskGroup: root.taskGroup, tasked: root.tasked }, null, "\t") + "\n");
	}

	FileView {
		id: local

		path: Paths.stateFile("filament.json")
		blockLoading: true
		printErrors: false
		onLoaded: {
			try {
				const data = JSON.parse(String(local.text() || "{}"));
				if (data.taskGroup) root.taskGroup = String(data.taskGroup);
				if (Array.isArray(data.tasked)) root.tasked = data.tasked.map(String);
			} catch (error) {}
		}
	}
}
