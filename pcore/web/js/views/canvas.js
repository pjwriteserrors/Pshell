// Canvas: the monitors of a PC running niri-canvas, from the phone. A canvas
// is a map (tap a window: focus it, the camera flies there; tap free space:
// the camera goes there), a tiling monitor its workspaces with their windows.
// Below: the PC's bookmarks, the member's scenes (open on this PC) and the
// PC's history (pick a time, restore it).
import { h, icon, clear, when, plural, debounce } from "../util.js";
import * as api from "../api.js";
import { stagger } from "../motion.js";
import { confirm, toast, errorToast, segmented } from "../ui.js";
import { sectionHead, emptyRow } from "./common.js";

const NS = "http://www.w3.org/2000/svg";

function svg(tag, attrs = {}, ...children) {
	const node = document.createElementNS(NS, tag);
	for (const [key, value] of Object.entries(attrs)) if (value !== undefined && value !== null) node.setAttribute(key, value);
	for (const child of children) if (child) node.appendChild(typeof child === "string" ? document.createTextNode(child) : child);
	return node;
}

function hue(text) {
	let n = 0;
	for (const c of String(text)) n = (n * 31 + c.codePointAt(0)) % 360;
	return n;
}

// world rectangle of everything worth showing: windows and the camera's view
function boundsOf(o) {
	const view = [o.camera[0], o.camera[1], o.view[0] / o.zoom, o.view[1] / o.zoom];
	let [x0, y0, x1, y1] = [view[0], view[1], view[0] + view[2], view[1] + view[3]];
	for (const w of o.windows) {
		if (w.pinned) continue;
		x0 = Math.min(x0, w.pos[0]);
		y0 = Math.min(y0, w.pos[1]);
		x1 = Math.max(x1, w.pos[0] + w.size[0]);
		y1 = Math.max(y1, w.pos[1] + w.size[1]);
	}
	const pad = Math.max(x1 - x0, y1 - y0) * 0.04;
	return { view, x: x0 - pad, y: y0 - pad, w: x1 - x0 + 2 * pad, h: y1 - y0 + 2 * pad };
}

// the map of one canvas; onWindow(window), onSpace(x, y) in canvas units
export function canvasMap(o, { onWindow, onSpace } = {}) {
	const b = boundsOf(o);
	const map = svg("svg", { class: "cv-map", viewBox: `${b.x} ${b.y} ${b.w} ${b.h}`, preserveAspectRatio: "xMidYMid meet" });
	const stroke = b.w / 260;
	map.appendChild(svg("rect", { class: "cv-space", x: b.x, y: b.y, width: b.w, height: b.h }));
	const byId = new Map(o.windows.map(w => [w.id, w]));
	for (const island of o.islands || []) {
		const ws = island.windows.map(id => byId.get(id)).filter(Boolean);
		if (ws.length < 2) continue;
		const x0 = Math.min(...ws.map(w => w.pos[0])), y0 = Math.min(...ws.map(w => w.pos[1]));
		const x1 = Math.max(...ws.map(w => w.pos[0] + w.size[0])), y1 = Math.max(...ws.map(w => w.pos[1] + w.size[1]));
		const pad = stroke * 6;
		map.appendChild(svg("rect", { class: "cv-island", x: x0 - pad, y: y0 - pad, width: x1 - x0 + 2 * pad, height: y1 - y0 + 2 * pad, rx: pad * 2 }));
		if (island.name) map.appendChild(svg("text", { class: "cv-island-name", x: x0, y: y0 - pad * 1.6, "font-size": stroke * 14 }, island.name));
	}
	for (const w of o.windows) {
		if (w.pinned) continue;
		const rect = svg("rect", { class: `cv-win${w.focused ? " focused" : ""}`, x: w.pos[0], y: w.pos[1], width: Math.max(stroke * 3, w.size[0]), height: Math.max(stroke * 3, w.size[1]),
			rx: stroke * 4, style: `--h:${hue(w.app_id)}`, "stroke-width": stroke * 1.5 });
		rect.appendChild(svg("title", {}, w.title || w.app_id || ""));
		if (onWindow) rect.addEventListener("click", event => {
			event.stopPropagation();
			onWindow(w);
		});
		map.appendChild(rect);
	}
	map.appendChild(svg("rect", { class: "cv-view", x: b.view[0], y: b.view[1], width: b.view[2], height: b.view[3], rx: stroke * 6, "stroke-width": stroke * 2 }));
	if (onSpace) map.addEventListener("click", event => {
		const point = map.createSVGPoint();
		point.x = event.clientX;
		point.y = event.clientY;
		const at = point.matrixTransform(map.getScreenCTM().inverse());
		onSpace(at.x, at.y);
	});
	return map;
}

export default function canvas(route, app) {
	const pick = h("div.cv-pick");
	const sub = h("div.subtle");
	const monitors = h("div.cv-monitors");
	const marks = h("div.cv-marks");
	const scenesEl = h("div.list-card", { role: "list" });
	const historyEl = h("div.cv-history");
	const root = h("div.page-scroll", h("div.page.cv-page",
		h("div.page-head", h("div", h("h1", "Canvas"), sub), h("div.page-tools", pick)),
		monitors,
		marks,
		h("section.cv-section", sectionHead("Scenes"), scenesEl),
		h("section.cv-section", sectionHead("History"), historyEl)));

	let devices = [];
	let scenes = [];
	let chosen = route.parts?.[0] || localStorage.getItem("cv-device") || "";
	let first = true;

	const device = () => devices.find(d => d.id === chosen) ?? null;

	async function load() {
		try {
			const data = await api.get("/api/canvas");
			devices = (data.devices || []).filter(d => d.online || d.history.length);
			scenes = data.scenes || [];
			if (!device()) chosen = (devices.find(d => d.online) ?? devices[0])?.id ?? "";
			render();
		} catch (error) {
			clear(monitors).appendChild(h("div.empty", icon("crop_free"), h("h3", "Could not load the canvases"), h("p", error.message)));
		}
	}

	async function send(body, done) {
		const d = device();
		if (!d) return;
		try {
			await api.post(`/api/canvas/${encodeURIComponent(d.id)}/command`, body);
			if (done) toast(done, { icon: "check", timeout: 1400 });
		} catch (error) {
			errorToast(error);
		}
	}

	function renderPick() {
		clear(pick);
		if (devices.length > 1) pick.appendChild(segmented(devices.map(d => ({ value: d.id, label: d.name, icon: d.online ? "monitor" : "monitor_off" })), chosen, value => {
			chosen = value;
			localStorage.setItem("cv-device", value);
			render();
		}));
	}

	function monitorCard(o) {
		const canvasMode = o.mode === "canvas";
		const toggle = h("button.btn.small.ghost", { type: "button", title: canvasMode ? "Tiling" : "Canvas" }, icon(canvasMode ? "view_column_outline" : "crop_free"));
		toggle.addEventListener("click", () => send({ action: "toggle", output: o.output }));
		const tools = h("div.cv-tools", toggle);
		let body;
		if (canvasMode) {
			const fit = h("button.btn.small.ghost", { type: "button", title: "Show all" }, icon("fit_to_screen_outline"));
			fit.addEventListener("click", () => {
				const b = boundsOf({ ...o, camera: o.camera, windows: o.windows });
				const zoom = Math.max(0.1, Math.min(1, Math.min(o.view[0] / b.w, o.view[1] / b.h)));
				send({ action: "camera", output: o.output, x: b.x + b.w / 2 - o.view[0] / zoom / 2, y: b.y + b.h / 2 - o.view[1] / zoom / 2, zoom });
			});
			tools.prepend(fit);
			const map = canvasMap(o, {
				onWindow: w => send({ action: "focus", target: w.id }),
				onSpace: (x, y) => send({ action: "camera", output: o.output, x: x - o.view[0] / o.zoom / 2, y: y - o.view[1] / o.zoom / 2 })
			});
			const list = h("div.cv-chips");
			for (const w of [...o.windows].sort((a, b) => a.pos[1] - b.pos[1] || a.pos[0] - b.pos[0])) list.appendChild(windowChip(w));
			body = [h("div.cv-map-wrap", map), list];
		} else {
			body = [h("div.cv-workspaces", ...o.workspaces.map(ws => {
				const label = h("button.cv-ws-label" + (ws.active ? ".on" : ""), { type: "button" }, ws.name || String(ws.idx));
				label.addEventListener("click", () => send({ action: "workspace", target: ws.id }));
				return h("div.cv-ws", label, h("div.cv-chips", ...ws.windows.map(windowChip)));
			}))];
		}
		return h("section.card.cv-monitor", { dataset: { output: o.output } },
			h("div.cv-head", icon(canvasMode ? "crop_free" : "view_column_outline"), h("b", o.output),
				h("span.subtle", canvasMode ? `${Math.round(o.zoom * 100)} % · ${plural(o.windows.length, "window")}` : plural(o.workspaces.reduce((n, ws) => n + ws.windows.length, 0), "window")), tools),
			...body);
	}

	function windowChip(w) {
		const chip = h("button.chip.cv-win-chip" + (w.focused ? ".on" : ""), { type: "button", style: { "--h": hue(w.app_id) } }, h("span.cv-dot"), h("span.ellipsis", w.title || w.app_id || "?"));
		chip.addEventListener("click", () => send({ action: "focus", target: w.id }));
		return chip;
	}

	function renderMonitors() {
		const d = device();
		clear(monitors);
		sub.textContent = d ? `${d.name}${d.online ? "" : ` · last seen ${when((d.at || 0) * 1000)}`}` : "";
		if (!d) {
			monitors.appendChild(emptyRow("monitor_off", "No PC reports a canvas"));
			return;
		}
		if (!d.online || !d.outputs.length) {
			monitors.appendChild(emptyRow("monitor_off", "Off or not running niri-canvas"));
			return;
		}
		for (const o of d.outputs) monitors.appendChild(monitorCard(o));
		if (first) stagger(monitors.children, { step: 40, distance: 12 });
	}

	function renderMarks() {
		const d = device();
		clear(marks);
		const list = d?.online ? d.bookmarks : [];
		if (!list.length) return;
		marks.appendChild(h("div.cv-chips", ...list.map(mark => {
			const chip = h("button.chip", { type: "button" }, icon("bookmark_outline"), mark.name);
			chip.addEventListener("click", () => send({ action: "camera", output: mark.output, x: mark.camera[0], y: mark.camera[1], zoom: mark.zoom }));
			return chip;
		})));
	}

	function renderScenes() {
		clear(scenesEl);
		if (!scenes.length) {
			scenesEl.appendChild(emptyRow("view_dashboard_outline", "No scenes – save one on the PC"));
			return;
		}
		const d = device();
		for (const scene of scenes) {
			const windows = scene.outputs.reduce((n, o) => n + (o.windows?.length || 0), 0);
			const open = h("button.btn.small.soft", { type: "button", disabled: !d?.online }, icon("play_outline"), "Open");
			open.addEventListener("click", () => send({ action: "scene", scene: scene.id }, `${scene.name} opens on ${d.name}`));
			const del = h("button.btn.small.ghost", { type: "button", title: "Delete" }, icon("delete_outline"));
			del.addEventListener("click", async () => {
				if (!await confirm({ title: `Delete ${scene.name}?`, confirmLabel: "Delete", danger: true, icon: "delete_outline" })) return;
				try {
					await api.del(`/api/canvas/scenes/${encodeURIComponent(scene.id)}`);
				} catch (error) {
					errorToast(error);
				}
			});
			const preview = scene.outputs.find(o => o.mode === "canvas");
			scenesEl.appendChild(h("div.list-row.cv-scene", { role: "listitem" },
				h("div.cv-thumb", preview ? canvasMap(preview) : icon("view_dashboard_outline")),
				h("div.row-main", h("div.row-title", h("span.ellipsis", scene.name)),
					h("div.row-sub", [plural(windows, "window"), scene.from, scene.updated ? when(scene.updated * 1000) : null].filter(Boolean).join(" · "))),
				h("div.row-side", open, del)));
		}
	}

	// history: a slider over the PC's snapshots, the picked one as a map
	let picked = null;
	const fetchSnap = debounce(async (d, snap, target) => {
		try {
			const data = await api.get(`/api/canvas/${encodeURIComponent(d.id)}/history/${encodeURIComponent(snap.id)}`);
			const o = data.snapshot.outputs.reduce((best, x) => !best || x.windows.length > best.windows.length ? x : best, null);
			if (picked === snap.id) clear(target).appendChild(o ? canvasMap(o) : emptyRow("crop_free", "Empty"));
		} catch (error) {
			clear(target).appendChild(emptyRow("alert_circle_outline", error.message));
		}
	}, 120);

	function renderHistory() {
		const d = device();
		clear(historyEl);
		const list = d?.history || [];
		if (!list.length) {
			historyEl.appendChild(emptyRow("history", "No snapshots yet"));
			return;
		}
		const preview = h("div.cv-map-wrap.cv-history-map");
		const label = h("b.num");
		const restore = h("button.btn.small.soft", { type: "button", disabled: !d.online }, icon("restore"), "Restore");
		const range = h("input.wl-range", { type: "range", min: 0, max: list.length - 1, step: 1, value: list.length - 1 });
		const show = () => {
			const snap = list[Number(range.value)];
			picked = snap.id;
			range.style.setProperty("--p", `${list.length > 1 ? Number(range.value) / (list.length - 1) * 100 : 100}%`);
			const date = new Date(snap.at);
			label.textContent = `${date.toLocaleDateString("en-GB", { weekday: "short", day: "numeric", month: "short" })} ${date.toLocaleTimeString("en-GB", { hour: "2-digit", minute: "2-digit" })}`;
			fetchSnap(d, snap, preview);
		};
		range.addEventListener("input", show);
		restore.addEventListener("click", async () => {
			const snap = list[Number(range.value)];
			if (!await confirm({ title: `Restore ${label.textContent}?`, confirmLabel: "Restore", icon: "restore" })) return;
			send({ action: "restore", snapshot: snap.id }, "Restored");
		});
		historyEl.append(h("div.card.cv-history-card", preview, h("div.cv-history-row", label, range, restore)));
		show();
	}

	function render() {
		renderPick();
		renderMonitors();
		renderMarks();
		renderScenes();
		renderHistory();
		first = false;
	}

	const offs = [
		api.on("canvas", data => {
			const d = devices.find(x => x.id === data.device);
			if (!d) {
				load();
				return;
			}
			d.outputs = data.outputs || [];
			d.bookmarks = data.bookmarks || [];
			d.online = d.outputs.length > 0;
			d.at = Date.now() / 1000;
			if (d.id === chosen) {
				renderMonitors();
				renderMarks();
			}
		}),
		api.on("canvas_scenes", data => {
			scenes = data.scenes || [];
			renderScenes();
		}),
		api.on("canvas_history", () => load())
	];
	load();
	return { el: root, title: "Canvas", icon: "crop_free", refresh: load, unmount: () => offs.forEach(o => o()) };
}
