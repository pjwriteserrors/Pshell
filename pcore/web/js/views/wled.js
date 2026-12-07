// A WLED strip on its own page (/smarthome/<node>, docs/core.md "LED strips"),
// and all strips together (/smarthome/leds). The head hangs from the top like
// the vacuum's: name, what it shows, power, the real LEDs (/wled/live) and the
// brightness. Below: colour, effect, presets (WLED's own and the presets of the
// shell and core), the socket it hangs on, segments, the timer, sync and the
// strip's setup folded away. Everything goes through core (wled.py); the strip
// pushes its state back as event `wled`.
import { h, icon, clear, plural } from "../util.js";
import * as api from "../api.js";
import { isAdmin } from "../store.js";
import { stagger } from "../motion.js";
import { toast, errorToast, toggle, showMenu, confirm, prompt, openDialog } from "../ui.js";
import { animateWith, paint, previewOf, palCss, rgbHex, hexRgb, stripLook } from "./wled-fx.js";

const SWATCHES = ["#ffffff", "#fff4e0", "#ffb46b", "#ff5a1f", "#ff2050", "#ff3fd0", "#9b5cff", "#3f5cff", "#4fb4ff", "#38d1d1", "#3dff9a", "#b6ff3d"];
const LED_TYPES = [[22, "WS281x"], [30, "SK6812 RGBW"], [31, "TM1814"], [24, "UCS8903"], [25, "UCS8904"], [26, "APA106"], [19, "WS2811 400 kHz"],
	[50, "WS2801"], [51, "APA102"], [52, "LPD8806"], [53, "P9813"], [54, "LPD6803"], [41, "PWM white"], [43, "PWM CCT"], [44, "PWM RGB"]];
const ORDERS = ["GRB", "RGB", "BRG", "RBG", "BGR", "GBR"];
const NL_MODES = [[1, "Fade"], [0, "Instant"], [2, "Colour fade"], [3, "Sunrise"]];
const DAYS = ["Mo", "Tu", "We", "Th", "Fr", "Sa", "Su"];
const favKey = "core.wled.fav";
const favs = () => new Set(JSON.parse(localStorage.getItem(favKey) || "[]"));
const stripName = name => String(name || "").replace(/@.*$/, "");

function slider({ min = 0, max = 255, value = 0, fill, gradient, onInput, onChange }) {
	const el = h("input.wl-range", { type: "range", min, max, value });
	if (gradient) {
		el.classList.add("grad");
		el.style.setProperty("--g", gradient);
	}
	if (fill) el.style.setProperty("--fill", fill);
	let dragging = false;
	let timer = 0;
	const fillTo = () => el.style.setProperty("--p", `${((el.value - min) / (max - min || 1)) * 100}%`);
	fillTo();
	el.addEventListener("pointerdown", () => (dragging = true));
	el.addEventListener("input", () => {
		fillTo();
		onInput?.(+el.value, false);
		clearTimeout(timer);
		timer = setTimeout(() => onChange?.(+el.value), 140);
	});
	el.addEventListener("change", () => {
		dragging = false;
		clearTimeout(timer);
		onChange?.(+el.value);
	});
	el.set = v => {
		if (dragging || document.activeElement === el && el.matches(":active")) return;
		el.value = v;
		fillTo();
	};
	return el;
}

function field(input, unit) {
	return h("label.field.wl-field", input, unit ? h("span.wl-unit", unit) : null);
}

export default function wledPage(route, app, known) {
	const id = route.parts[0];
	const admin = isAdmin();
	let node = known || null;
	let data = null;                 // GET …/wled
	let plugs = [];
	let provider = null;
	let liveLeds = null;
	let sel = 0;                     // index of the segment the cards change
	let slot = 0;                    // colour slot 1/2/3
	let fxQuery = "";
	let fxFilter = "all";
	let gone = false;
	const st = () => data?.state || {};
	const info = () => data?.info || {};
	const segs = () => st().seg || [];
	const seg = () => segs()[Math.min(sel, Math.max(0, segs().length - 1))] || {};
	const effects = () => data?.effects || [];
	const palettes = () => data?.palettes || [];
	const leds = () => info().count || node?.view?.leds || 30;
	const base = `/api/smarthome/nodes/${encodeURIComponent(id)}`;

	async function send(state) {
		if (!admin) return;
		// show it at once; the strip's answer comes as event `wled`
		const s = st();
		for (const [k, v] of Object.entries(state)) {
			if (k !== "seg") s[k] = v;
		}
		for (const part of state.seg || []) {
			const target = segs().find(x => x.id === part.id);
			if (target) Object.assign(target, part);
		}
		try {
			const got = await api.post(`${base}/wled/state`, state);
			if (got.state && data) data.state = got.state;
			paintAll();
		} catch (error) {
			errorToast(error);
			load();
		}
	}
	const sendSeg = part => send({ seg: [{ id: seg().id ?? 0, ...part }] });

	// ── the frame ──
	const page = h("div.wl-page");
	const root = h("div.page-scroll.wl-scroll", page);

	// ══ HEAD ══
	const titleName = h("span");
	const titleFx = h("em");
	const renameBtn = admin ? h("button.icon-btn.small", { type: "button", title: "Rename", "aria-label": "Rename" }, icon("pencil_outline")) : null;
	const sub = h("div.wl-sub");
	const fact = (unit, label) => {
		const value = h("b", "–");
		const small = h("small", unit);
		const name = h("span", label);
		return { el: h("div.wl-fact", h("div", value, small), name), value, name };
	};
	const fW = fact(" W", "Socket");
	const fA = fact(" A", "");
	const fRssi = fact(" dBm", "");
	const identifyBtn = admin ? h("button.icon-btn", { type: "button", title: "Show yourself", "aria-label": "Show yourself" }, icon("flash")) : null;
	const powerBtn = h("button.wl-power", { type: "button", title: "On/Off", "aria-label": "On/Off", disabled: !admin }, icon("power"));
	const bigCanvas = h("canvas");
	const segBar = h("div.wl-segbar");
	const briVal = h("b", "–");
	const bri = slider({ min: 1, max: 255, value: 128, onInput: v => (briVal.textContent = `${Math.round(v / 2.55)} %`), onChange: v => send({ bri: v, on: true }) });
	const hero = h("section.wl-hero", { style: { viewTransitionName: "wl-hero" } },
		h("div.wl-glow"),
		h("div.wl-head-text",
			h("div.wl-title", h("h1", titleName, " ", titleFx), renameBtn),
			sub,
			h("div.wl-facts", fW.el, fA.el, fRssi.el)),
		h("div.wl-ctl", identifyBtn, powerBtn),
		h("div.wl-strip-row",
			h("div.wl-strip", bigCanvas, segBar),
			h("div.wl-bri", icon("brightness_6"), bri, briVal)));
	powerBtn.addEventListener("click", () => send({ on: !st().on }));
	identifyBtn?.addEventListener("click", () => api.post(`${base}/wled/identify`, {}).catch(errorToast));
	renameBtn?.addEventListener("click", async () => {
		const name = await prompt({ title: "Rename", label: "Name", value: node?.view?.name || "", icon: "form_textbox", confirmLabel: "Rename" });
		if (!name || name === node?.view?.name) return;
		try {
			const got = await api.patch(base, { name });
			node = got.node;
			renderHead();
			app.el?.top?.setTitle(view);
		} catch (error) {
			errorToast(error);
		}
	});

	// ══ CARDS ══
	const card = (title, iconName, ...rest) => {
		const tools = h("div.wl-card-tools");
		const bodyEl = h("div.wl-card-body");
		const el = h("section.wl-card", h("div.wl-card-head", icon(iconName, "lead"), h("h2", title), tools), bodyEl, ...rest);
		return { el, tools, body: bodyEl };
	};

	// colour
	const cColour = card("Colour", "palette_outline");
	const wheel = h("div.wl-wheel", h("span.wl-knob"));
	const slotsEl = h("div.wl-slots");
	const hexInput = h("input", { spellcheck: false, maxLength: 7 });
	const swatches = h("div.wl-swatches", SWATCHES.map(c => h("button.wl-sw", { type: "button", style: { background: c }, title: c, onclick: () => setColour(hexRgb(c)) })));
	const whiteVal = h("b", "");
	const white = slider({ min: 0, max: 255, gradient: "linear-gradient(90deg,#222,#fff)", onInput: v => (whiteVal.textContent = v), onChange: v => {
		const col = (seg().col || []).map(c => [...c]);
		while (col.length < 3) col.push([0, 0, 0]);
		col[slot] = [...col[slot].slice(0, 3), v];
		sendSeg({ col });
	} });
	const cctVal = h("b", "");
	const cct = slider({ min: 0, max: 255, gradient: "linear-gradient(90deg,#ffb46b,#fff,#cfe3ff)", onInput: v => (cctVal.textContent = `${Math.round(1900 + v / 255 * 8100)} K`), onChange: v => sendSeg({ cct: v }) });
	const whiteRow = h("div.wl-srow", h("span", "White"), white, whiteVal);
	const cctRow = h("div.wl-srow", h("span", "Temperature"), cct, cctVal);
	cColour.body.append(h("div.wl-colour", wheel, h("div.wl-colour-side", slotsEl, field(hexInput, null), swatches, whiteRow, cctRow)));
	hexInput.addEventListener("change", () => {
		const v = hexInput.value.replace("#", "").trim();
		if (/^[0-9a-f]{6}$/i.test(v)) setColour(hexRgb(v));
	});
	function setColour(rgb, quiet) {
		const col = (seg().col || []).map(c => [...c]);
		while (col.length < 3) col.push([0, 0, 0]);
		col[slot] = [...rgb.map(Math.round), ...(col[slot].length > 3 ? [col[slot][3]] : [])];
		if (!quiet) sendSeg({ col });
		else {
			seg().col = col;
			renderColour();
		}
		return col;
	}
	let wheelTimer = 0;
	const pickAt = event => {
		const r = wheel.getBoundingClientRect();
		const R = r.width / 2;
		const dx = event.clientX - r.left - R;
		const dy = event.clientY - r.top - R;
		const s = Math.min(1, Math.hypot(dx, dy) / R);
		const hue = (Math.atan2(dy, dx) * 180 / Math.PI + 360) % 360;
		const f = n => { const k = (n + hue / 60) % 6; return 255 * (1 - s * Math.max(0, Math.min(k, 4 - k, 1))); };
		const col = setColour([f(5), f(3), f(1)], true);
		clearTimeout(wheelTimer);
		wheelTimer = setTimeout(() => sendSeg({ col }), 90);
	};
	wheel.addEventListener("pointerdown", event => {
		if (!admin) return;
		wheel.setPointerCapture(event.pointerId);
		pickAt(event);
		wheel.onpointermove = pickAt;
	});
	wheel.addEventListener("pointerup", () => (wheel.onpointermove = null));

	// effect
	const cEffect = card("Effect", "auto_fix");
	const segPick = h("div.segmented.wl-segpick");
	cEffect.tools.append(segPick);
	const fxSearch = h("input", { placeholder: "Search", type: "search" });
	const fxFilterEl = h("div.segmented.wl-filter",
		h("button", { type: "button", dataset: { f: "all" } }, "All"),
		h("button", { type: "button", dataset: { f: "fav" }, title: "Favourites" }, icon("star")));
	const fxList = h("div.wl-fx-list");
	const sxVal = h("b");
	const ixVal = h("b");
	const sx = slider({ min: 0, max: 255, onInput: v => (sxVal.textContent = v), onChange: v => sendSeg({ sx: v }) });
	const ix = slider({ min: 0, max: 255, onInput: v => (ixVal.textContent = v), onChange: v => sendSeg({ ix: v }) });
	const palList = h("div.wl-pal-list");
	cEffect.body.append(
		h("div.wl-fx-tools", h("label.field.wl-field", icon("magnify"), fxSearch), fxFilterEl),
		fxList,
		h("div.wl-srow", h("span", "Speed"), sx, sxVal),
		h("div.wl-srow", h("span", "Intensity"), ix, ixVal),
		h("div.wl-lbl", "Palette"),
		palList);
	fxSearch.addEventListener("input", () => {
		fxQuery = fxSearch.value.toLowerCase();
		renderEffects();
	});
	for (const b of fxFilterEl.querySelectorAll("button")) b.addEventListener("click", () => {
		fxFilter = b.dataset.f;
		renderEffects();
	});

	// presets: WLED's and the shell's
	const cPresets = card("Presets", "star_outline");
	const presetGrid = h("div.wl-presets");
	const sourceGrid = h("div.wl-sources");
	cPresets.body.append(presetGrid, h("div.wl-lbl", "Shell & server"), sourceGrid);

	// socket
	const cSocket = card("Socket", "power_plug");

	// segments
	const cSegs = card("Segments", "view_sequential_outline");
	const addSegBtn = admin ? h("button.btn.small", { type: "button" }, icon("plus"), "Segment") : null;
	if (addSegBtn) cSegs.tools.append(addSegBtn);
	addSegBtn?.addEventListener("click", () => {
		const used = new Set(segs().map(s => s.id));
		const next = [...Array(32).keys()].find(i => !used.has(i));
		const last = segs().reduce((m, s) => Math.max(m, s.stop || 0), 0);
		const start = last < leds() ? last : Math.floor(leds() / 2);
		if (last >= leds()) {
			// make room: halve the last segment
			const tail = segs().reduce((a, s) => ((s.stop || 0) > (a.stop || 0) ? s : a), segs()[0]);
			send({ seg: [{ id: tail.id, stop: Math.floor((tail.start + tail.stop) / 2) }, { id: next, start: Math.floor((tail.start + tail.stop) / 2), stop: tail.stop, on: true, fx: 0 }] });
		} else {
			send({ seg: [{ id: next, start, stop: leds(), on: true, fx: 0 }] });
		}
	});

	// timer (WLED's nightlight)
	const cTimer = card("Timer", "timer_outline");
	// sync
	const cSync = card("Sync", "sync");

	// setup, folded
	const setupBody = h("div.wl-setup");
	const setup = h("details.wl-card.wl-span-12", h("summary", icon("cog_outline", "lead"), h("h2", "Setup"), icon("chevron_down", "chev")), setupBody);
	let setupLoaded = false;
	setup.addEventListener("toggle", () => setup.open && !setupLoaded && loadSetup());

	const grid = h("div.wl-grid",
		h("div.wl-span-5", cColour.el), h("div.wl-span-7", cEffect.el),
		h("div.wl-span-8", cPresets.el), h("div.wl-span-4", cSocket.el),
		h("div.wl-span-7", cSegs.el), h("div.wl-span-5.wl-stack", cTimer.el, cSync.el),
		setup);
	const offline = h("div.wl-offline", { hidden: true }, icon("wifi_off"), h("span", "The strip does not answer"));
	page.append(hero, offline, grid);

	// ── rendering ──
	function renderHead() {
		const s = st();
		const v = node?.view || {};
		page.style.setProperty("--c", rgbHex(seg().col?.[0] || [79, 180, 255]));
		titleName.textContent = v.name || "LED strip";
		const fx = stripName(effects()[seg().fx]);
		titleFx.textContent = !data?.online ? "offline" : s.on ? (data.layer ? sourceName(data.layer) : fx) : "off";
		titleFx.classList.toggle("off", !s.on || !data?.online);
		sub.textContent = [stripName(palettes()[seg().pal]), plural(leds(), "LED", "LEDs"), info().ver ? `WLED ${info().ver}` : null].filter(Boolean).join(" · ");
		powerBtn.classList.toggle("on", !!s.on);
		bri.set(s.bri ?? 128);
		briVal.textContent = `${Math.round((s.bri ?? 128) / 2.55)} %`;
		const socket = plugs.find(p => p.id === node?.socket);
		fW.value.textContent = socket?.online && socket.reading?.power != null ? socket.reading.power.toFixed(1) : "–";
		fW.name.textContent = socket ? socket.name : "No socket";
		fA.value.textContent = info().pwr != null ? (info().pwr / 1000).toFixed(2) : "–";
		fA.name.textContent = info().maxpwr ? `of ${(info().maxpwr / 1000).toFixed(1)} A` : "";
		fRssi.value.textContent = info().rssi ?? "–";
		fRssi.name.textContent = info().ip || node?.host || "";
		clear(segBar);
		if (segs().length > 1) {
			for (const [i, s2] of segs().entries()) {
				segBar.appendChild(h(`span${i === sel ? ".sel" : ""}`, { style: { flex: String(Math.max(1, (s2.stop || 0) - (s2.start || 0))) } }));
			}
		}
		offline.hidden = !!data?.online || !data;
		grid.classList.toggle("dim", !data?.online);
	}

	function renderColour() {
		const col = seg().col || [[0, 0, 0], [0, 0, 0], [0, 0, 0]];
		clear(slotsEl);
		["Primary", "Background", "Third"].forEach((label, i) => {
			const b = h(`button.wl-slot${i === slot ? ".on" : ""}`, { type: "button" }, h("i", { style: { background: rgbHex(col[i] || [0, 0, 0]) } }), label);
			b.addEventListener("click", () => {
				slot = i;
				renderColour();
			});
			slotsEl.appendChild(b);
		});
		const c = col[slot] || [0, 0, 0];
		if (document.activeElement !== hexInput) hexInput.value = rgbHex(c).slice(1);
		// the knob: hue and saturation of the colour
		const [r, g, b] = c.map(v => v / 255);
		const mx = Math.max(r, g, b);
		const mn = Math.min(r, g, b);
		const d = mx - mn;
		let hue = 0;
		if (d) hue = mx === r ? ((g - b) / d) % 6 : mx === g ? (b - r) / d + 2 : (r - g) / d + 4;
		const sat = mx ? d / mx : 0;
		const a = (hue * 60) * Math.PI / 180;
		const knob = wheel.firstChild;
		knob.style.left = `${50 + Math.cos(a) * sat * 50}%`;
		knob.style.top = `${50 + Math.sin(a) * sat * 50}%`;
		knob.style.background = rgbHex(c);
		whiteRow.hidden = !info().rgbw;
		white.set(c[3] ?? 0);
		whiteVal.textContent = c[3] ?? 0;
		cctRow.hidden = !info().cct;
		cct.set(seg().cct ?? 127);
		cctVal.textContent = `${Math.round(1900 + (seg().cct ?? 127) / 255 * 8100)} K`;
	}

	function renderSegPick() {
		clear(segPick);
		segPick.hidden = segs().length < 2;
		segs().forEach((s, i) => segPick.appendChild(h(`button${i === sel ? ".on" : ""}`, { type: "button", onclick: () => {
			sel = i;
			renderAll();
		} }, s.n || `Segment ${i + 1}`)));
	}

	const previews = [];             // [canvas, fn(i, x, t), n]
	function renderEffects() {
		previews.length = 0;
		previews.push([bigCanvas, null, 0]);
		const fav = favs();
		for (const b of fxFilterEl.querySelectorAll("button")) b.classList.toggle("on", b.dataset.f === fxFilter);
		clear(fxList);
		const s = seg();
		const items = effects().map((name, i) => [i, stripName(name)])
			.filter(([i, name]) => name && name !== "RSVD" && name !== "-" && (!fxQuery || name.toLowerCase().includes(fxQuery)) && (fxFilter === "all" || fav.has(name)));
		for (const [i, name] of items) {
			const canvas = h("canvas");
			const star = h(`button.wl-star${fav.has(name) ? ".fav" : ""}`, { type: "button", title: "Favourite", "aria-label": "Favourite" }, icon(fav.has(name) ? "star" : "star_outline"));
			star.addEventListener("click", event => {
				event.stopPropagation();
				const set = favs();
				set.has(name) ? set.delete(name) : set.add(name);
				localStorage.setItem(favKey, JSON.stringify([...set]));
				renderEffects();
			});
			const b = h(`div.wl-fx${i === s.fx ? ".on" : ""}`, { role: "button", tabindex: 0 }, h("span.wl-fx-name", h("span.ellipsis", name), star), h("div.wl-mini", canvas));
			b.addEventListener("click", () => admin && sendSeg({ fx: i }));
			fxList.appendChild(b);
			previews.push([canvas, previewOf(name, s.col, palettes()[s.pal], { sx: s.sx, ix: s.ix }), 24]);
		}
		if (!items.length) fxList.appendChild(h("div.wl-none", fxFilter === "fav" ? icon("star_outline") : icon("magnify")));
		sx.set(s.sx ?? 128);
		sxVal.textContent = s.sx ?? 128;
		ix.set(s.ix ?? 128);
		ixVal.textContent = s.ix ?? 128;
		clear(palList);
		palettes().forEach((name, i) => {
			if (!name) return;
			const b = h(`button.wl-pal${i === s.pal ? ".on" : ""}`, { type: "button", title: stripName(name) },
				h("i", { style: { background: palCss(name, s.col) } }), h("span.ellipsis", stripName(name).replace(/^\* /, "")));
			b.addEventListener("click", () => admin && sendSeg({ pal: i }));
			palList.appendChild(b);
		});
		renderPresetPreviews();
	}

	function sourceName(sid) {
		return (data?.sources || []).find(s => s.id === sid)?.name || sid;
	}

	function renderPresets() {
		clear(presetGrid);
		const list = Object.entries(data?.presets || {}).filter(([k, p]) => k !== "0" && p && Object.keys(p).length)
			.sort((a, b) => +a[0] - +b[0]);
		for (const [k, p] of list) {
			const playlist = !!p.playlist;
			const canvas = h("canvas");
			const b = h(`button.wl-preset${+k === st().ps || +k === st().pl ? ".on" : ""}`, { type: "button" },
				h("div.wl-mini.big", canvas), h("b.ellipsis", p.n || `Preset ${k}`), playlist ? icon("play", "corner") : null);
			b.addEventListener("click", () => admin && send({ [playlist ? "pl" : "ps"]: +k }));
			b.addEventListener("contextmenu", event => {
				event.preventDefault();
				if (!admin) return;
				showMenu([{ header: p.n || `Preset ${k}` },
					{ label: "Save current here", icon: "content_save_outline", run: () => savePreset(+k, p.n) },
					{ label: "Delete", icon: "delete_outline", danger: true, run: () => deletePreset(+k, p.n) }], event.clientX, event.clientY);
			});
			presetGrid.appendChild(b);
			const ps0 = (p.seg && (Array.isArray(p.seg) ? p.seg[0] : p.seg)) || {};
			b._preview = [canvas, ps0];
		}
		if (admin) {
			const add = h("button.wl-preset.add", { type: "button" }, icon("content_save_outline"), h("b", "Save current"));
			add.addEventListener("click", () => savePreset(null));
			presetGrid.appendChild(add);
		}
		renderPresetPreviews();
		renderSources();
	}

	function renderPresetPreviews() {
		for (const b of presetGrid.querySelectorAll(".wl-preset")) {
			if (!b._preview) continue;
			const [canvas, p] = b._preview;
			const name = effects()[p.fx ?? 0] || "Solid";
			previews.push([canvas, previewOf(stripName(name), p.col || [[255, 160, 80]], palettes()[p.pal ?? 0], { sx: p.sx, ix: p.ix }), 20]);
		}
	}

	async function savePreset(slotId, name) {
		const n = await prompt({ title: "Save preset", label: "Name", value: name || "", icon: "content_save_outline", confirmLabel: "Save" });
		if (!n) return;
		try {
			const got = await api.post(`${base}/wled/presets`, { save: { id: slotId ?? undefined, name: n } });
			data.presets = got.presets;
			renderPresets();
		} catch (error) {
			errorToast(error);
		}
	}

	async function deletePreset(slotId, name) {
		if (!await confirm({ title: `Delete ${name || "preset"}?`, confirmLabel: "Delete", danger: true, icon: "delete_outline" })) return;
		try {
			const got = await api.post(`${base}/wled/presets`, { delete: slotId });
			data.presets = got.presets;
			renderPresets();
		} catch (error) {
			errorToast(error);
		}
	}

	// the presets of the shell and core: a base look (one) and what shows over it or acts
	function renderSources() {
		clear(sourceGrid);
		const links = data?.links || { base: null, on: [], opts: {} };
		for (const s of data?.sources || []) {
			const on = s.kind === "base" ? links.base === s.id : links.on.includes(s.id);
			const live = data.layer === s.id;
			const opts = ["sunrise", "evening", "energy"].includes(s.id);
			const b = h(`div.wl-source.${s.kind}${on ? ".on" : ""}${live ? ".live" : ""}`, { role: "button", tabindex: 0, title: s.name },
				h("span.wl-source-icon", icon(s.icon)),
				h("span.wl-source-text", h("b.ellipsis", s.name), h("small", optsText(s.id, links.opts?.[s.id]))),
				opts && on && admin ? h("button.icon-btn.small.wl-source-opts", { type: "button", title: "Options", "aria-label": "Options", onclick: event => {
					event.stopPropagation();
					editOpts(s, links.opts?.[s.id] || {});
				} }, icon("tune_variant")) : null,
				live ? h("span.wl-live-dot") : null);
			b.addEventListener("click", () => {
				if (!admin) return;
				if (s.kind === "base") setLinks({ base: on ? null : s.id });
				else setLinks({ on: on ? links.on.filter(x => x !== s.id) : [...links.on, s.id] });
			});
			sourceGrid.appendChild(b);
		}
	}

	function optsText(sid, o) {
		if (!o) return "";
		if (sid === "sunrise") return `${o.at} · ${(o.days || []).map(d => DAYS[d]).join(" ")}`;
		if (sid === "evening") return `${o.at} · ${o.bri} %`;
		if (sid === "energy") return `${o.max} W`;
		return "";
	}

	async function setLinks(change) {
		try {
			const got = await api.put(`${base}/wled/links`, change);
			data.links = got.links;
			renderSources();
		} catch (error) {
			errorToast(error);
		}
	}

	function editOpts(s, o) {
		const body = h("div.wl-opts");
		const values = { ...o };
		if (o.at !== undefined) {
			const at = h("input", { type: "time", value: o.at });
			at.addEventListener("change", () => (values.at = at.value));
			body.append(h("div.wl-lbl", s.id === "sunrise" ? "Bright at" : "From"), field(at));
		}
		if (o.minutes !== undefined) {
			const m = h("input", { type: "number", min: 1, max: 120, value: o.minutes });
			m.addEventListener("change", () => (values.minutes = +m.value));
			body.append(h("div.wl-lbl", "Duration"), field(m, "min"));
		}
		if (o.days !== undefined) {
			const days = new Set(o.days);
			const row = h("div.wl-days", DAYS.map((d, i) => {
				const b = h(`button.chip${days.has(i) ? ".on" : ""}`, { type: "button" }, d);
				b.addEventListener("click", () => {
					days.has(i) ? days.delete(i) : days.add(i);
					b.classList.toggle("on", days.has(i));
					values.days = [...days];
				});
				return b;
			}));
			body.append(h("div.wl-lbl", "Days"), row);
		}
		if (o.bri !== undefined) {
			const v = h("input", { type: "number", min: 1, max: 100, value: o.bri });
			v.addEventListener("change", () => (values.bri = +v.value));
			body.append(h("div.wl-lbl", "Brightness"), field(v, "%"));
		}
		if (o.max !== undefined) {
			const v = h("input", { type: "number", min: 50, max: 10000, step: 50, value: o.max });
			v.addEventListener("change", () => (values.max = +v.value));
			body.append(h("div.wl-lbl", "Full at"), field(v, "W"));
		}
		openDialog({ title: s.name, icon: s.icon, body, className: "sh-dialog", actions: [
			{ label: "Cancel", ghost: true },
			{ label: "Save", primary: true, run: () => setLinks({ opts: { [s.id]: values } }) }
		] });
	}

	function renderSocket() {
		const body = cSocket.body;
		clear(body);
		const socket = plugs.find(p => p.id === node?.socket);
		const select = h("select", { disabled: !admin },
			h("option", { value: "" }, "None"),
			plugs.map(p => h("option", { value: p.id, selected: p.id === node?.socket }, p.name)));
		select.addEventListener("change", async () => {
			try {
				const got = await api.patch(base, { socket: select.value || null });
				node = got.node;
				renderSocket();
				renderHead();
			} catch (error) {
				errorToast(error);
			}
		});
		const r = socket?.reading || {};
		body.append(h("div.wl-sock",
			h("span.wl-sock-icon", icon(socket ? "power_plug" : "power_plug_off")),
			h("label.field.wl-field.grow", select),
			socket ? h("span.wl-sock-w", socket.online && r.power != null ? `${r.power.toFixed(1)} W` : "–") : null));
		if (!socket) return;
		const days = (provider?.days || []).slice(-30);
		const mine = (provider?.plugs || []).find(p => p.id === socket.id);
		if (r.today != null) {
			const price = provider?.price;
			body.append(h("div.wl-row", h("span.grow", "Today"), h("b.num", `${r.today.toFixed(2)} kWh${price != null ? ` · ${(r.today * price / 100).toFixed(2).replace(".", ",")} €` : ""}`)));
		}
		if (mine) body.append(h("div.wl-row", h("span.grow", "This month"), h("b.num", `${mine.kwh.toFixed(2)} kWh`)));
		if (r.voltage != null) body.append(h("div.wl-row", h("span.grow", "Voltage"), h("b.num", `${Math.round(r.voltage)} V`)));
		void days;
	}

	function renderSegments() {
		const body = cSegs.body;
		clear(body);
		const total = leds();
		const map = h("div.wl-segmap");
		segs().forEach((s, i) => {
			const canvas = h("canvas");
			const b = h(`button${i === sel ? ".on" : ""}`, { type: "button", style: { flex: String(Math.max(1, (s.stop || 0) - (s.start || 0))) } },
				h("div.wl-mini", canvas), h("span", s.n || `${i + 1}`));
			b.addEventListener("click", () => {
				sel = i;
				renderAll();
			});
			map.appendChild(b);
			previews.push([canvas, previewOf(stripName(effects()[s.fx]), s.col, palettes()[s.pal], { sx: s.sx, ix: s.ix }), 16]);
		});
		const rest = total - segs().reduce((m, s) => Math.max(m, s.stop || 0), 0);
		if (rest > 0) map.appendChild(h("span.wl-segfree", { style: { flex: String(rest) } }));
		body.appendChild(map);
		segs().forEach((s, i) => {
			const start = h("input.num", { type: "number", min: 0, max: total, value: s.start ?? 0, disabled: !admin });
			const stop = h("input.num", { type: "number", min: 0, max: total, value: s.stop ?? total, disabled: !admin });
			const change = () => {
				const a = Math.max(0, Math.min(total, +start.value));
				const b = Math.max(a + 1, Math.min(total, +stop.value));
				send({ seg: [{ id: s.id, start: a, stop: b }] });
			};
			start.addEventListener("change", change);
			stop.addEventListener("change", change);
			const onT = toggle(s.on !== false, v => (admin ? send({ seg: [{ id: s.id, on: v }] }) : false));
			const more = admin ? h("button.icon-btn.small", { type: "button", "aria-label": "More" }, icon("dots_vertical")) : null;
			more?.addEventListener("click", event => {
				const r = event.currentTarget.getBoundingClientRect();
				showMenu([
					{ header: s.n || `Segment ${i + 1}` },
					{ label: "Rename…", icon: "form_textbox", run: async () => {
						const n = await prompt({ title: "Rename", label: "Name", value: s.n || "", icon: "form_textbox", confirmLabel: "Rename" });
						if (n !== null && n !== undefined) send({ seg: [{ id: s.id, n }] });
					} },
					{ label: s.rev ? "Forward" : "Reverse", icon: "swap_horizontal", run: () => send({ seg: [{ id: s.id, rev: !s.rev }] }) },
					{ label: s.mi ? "Not mirrored" : "Mirror", icon: "flip_horizontal", run: () => send({ seg: [{ id: s.id, mi: !s.mi }] }) },
					segs().length > 1 ? { separator: true } : null,
					segs().length > 1 ? { label: "Delete", icon: "delete_outline", danger: true, run: () => {
						sel = 0;
						send({ seg: [{ id: s.id, stop: 0 }] }).then(load);
					} } : null
				].filter(Boolean), r.right - 200, r.bottom + 4);
			});
			const row = h(`div.wl-segrow${i === sel ? ".on" : ""}`,
				h("div.wl-segname", { onclick: () => {
					sel = i;
					renderAll();
				} }, h("b.ellipsis", s.n || `Segment ${i + 1}`), h("span.ellipsis", stripName(effects()[s.fx]) || "")),
				h("label.field.wl-field", h("span.wl-unit", "from"), start),
				h("label.field.wl-field", h("span.wl-unit", "to"), stop),
				onT, more);
			body.appendChild(row);
		});
	}

	function renderTimer() {
		const body = cTimer.body;
		const nl = st().nl || {};
		clear(cTimer.tools).appendChild(toggle(!!nl.on, v => (admin ? send({ nl: { on: v }, ...(v ? { on: true } : {}) }) : false)));
		clear(body);
		const durVal = h("b", `${nl.dur ?? 60} min`);
		const tVal = h("b", `${Math.round((nl.tbri ?? 0) / 2.55)} %`);
		body.append(
			h("div.wl-srow", h("span", "Duration"), slider({ min: 1, max: 255, value: nl.dur ?? 60, onInput: v => (durVal.textContent = `${v} min`), onChange: v => send({ nl: { dur: v } }) }), durVal),
			h("div.wl-srow", h("span", "Brightness to"), slider({ min: 0, max: 255, value: nl.tbri ?? 0, onInput: v => (tVal.textContent = `${Math.round(v / 2.55)} %`), onChange: v => send({ nl: { tbri: v } }) }), tVal));
		const modes = h("div.segmented.wl-modes", NL_MODES.map(([m, label]) => h(`button${(nl.mode ?? 1) === m ? ".on" : ""}`, { type: "button", onclick: () => send({ nl: { mode: m } }).then(renderTimer) }, label)));
		body.appendChild(modes);
	}

	function renderSync() {
		const body = cSync.body;
		const u = st().udpn || {};
		clear(body);
		body.append(
			h("div.wl-row", h("span.grow", "Send"), toggle(!!u.send, v => (admin ? send({ udpn: { send: v } }) : false))),
			h("div.wl-row", h("span.grow", "Receive"), toggle(u.recv !== false, v => (admin ? send({ udpn: { recv: v } }) : false))));
	}

	async function loadSetup() {
		clear(setupBody).appendChild(h("div.wl-none", icon("cog_outline")));
		try {
			const cfg = (await api.get(`${base}/wled/config`)).config;
			setupLoaded = true;
			renderSetup(cfg);
		} catch (error) {
			clear(setupBody).appendChild(h("div.empty", icon("alert_circle_outline"), h("h3", "The strip did not answer"), h("p", error.message)));
		}
	}

	function renderSetup(cfg) {
		clear(setupBody);
		const changes = {};
		const save = h("button.btn.primary.small", { type: "button", disabled: true }, icon("content_save_outline"), "Save");
		const mark = (key, value) => {
			changes[key] = value;
			save.disabled = false;
		};
		const num = (key, min, max, unit) => {
			const input = h("input.num", { type: "number", min, max, value: cfg[key] ?? "", disabled: !admin });
			input.addEventListener("change", () => mark(key, +input.value));
			return field(input, unit);
		};
		const choose = (key, options) => {
			const known = options.some(([v]) => v === cfg[key]);
			const select = h("select", { disabled: !admin },
				known ? null : h("option", { value: cfg[key] }, `${cfg[key]}`),
				options.map(([v, label]) => h("option", { value: v, selected: v === cfg[key] }, label)));
			select.addEventListener("change", () => mark(key, +select.value));
			return field(select);
		};
		const flag = (key, label) => h("label.wl-tog", h("span", label), toggle(!!cfg[key], v => (admin ? mark(key, v) : false)));
		const f = (label, el, wide) => h(`div.wl-f${wide ? ".wide" : ""}`, h("span.wl-lbl", label), el);
		const name = h("input", { value: cfg.name || "", disabled: !admin });
		name.addEventListener("change", () => mark("name", name.value));
		const presetOptions = [[0, "None"], ...Object.entries(data?.presets || {}).filter(([k, p]) => k !== "0" && p?.n).map(([k, p]) => [+k, p.n])];
		setupBody.append(
			h("h3", "LEDs"),
			f("Count", num("count", 1, 8192)),
			f("Type", choose("type", LED_TYPES)),
			f("Colour order", choose("order", ORDERS.map((o, i) => [i, o]))),
			f("Data pin", num("pin", 0, 48, "GPIO")),
			f("Max current", num("maxpwr", 0, 65000, "mA")),
			f("Per LED", num("ledma", 0, 255, "mA")),
			f("Direction", flag("rev", "Reverse")),
			f("Gamma", flag("gamma", "Colour")),
			h("h3", "Start"),
			f("Preset", choose("boot_ps", presetOptions)),
			f("On", flag("boot_on", "Turn on")),
			f("Brightness", num("boot_bri", 0, 255)),
			f("Transition", num("transition", 0, 655, "×0.1 s")),
			h("h3", "Device"),
			f("Name", field(name), true),
			f("Address", field(h("input", { value: info().ip || node?.host || "", disabled: true }))),
			f("Firmware", field(h("input", { value: [info().ver && `WLED ${info().ver}`, info().arch].filter(Boolean).join(" · "), disabled: true }))),
			h("div.wl-setup-actions",
				h("a.btn.small", { href: `http://${node?.host || info().ip}/`, target: "_blank", rel: "noopener" }, icon("open_in_new"), "WLED"),
				admin ? h("button.btn.small", { type: "button", onclick: restart }, icon("restart"), "Restart") : null,
				admin ? h("button.btn.small.danger", { type: "button", onclick: remove }, icon("delete_outline"), "Remove") : null,
				h("span.grow"),
				admin ? save : null));
		save.addEventListener("click", async () => {
			try {
				const got = await api.patch(`${base}/wled/config`, changes);
				toast(got.restarts ? "Saved – the strip restarts" : "Saved", { icon: "check" });
				save.disabled = true;
				if (changes.name) load();
			} catch (error) {
				errorToast(error);
			}
		});
	}

	async function restart() {
		if (!await confirm({ title: "Restart the strip?", confirmLabel: "Restart", icon: "restart" })) return;
		api.post(`${base}/wled/restart`, {}).then(() => toast("Restarting", { icon: "restart" }), errorToast);
	}

	async function remove() {
		if (!await confirm({ title: `Remove ${node?.view?.name || "the strip"}?`, confirmLabel: "Remove", danger: true, icon: "delete_outline" })) return;
		try {
			await api.del(base);
			app.go("/smarthome/leds");
		} catch (error) {
			errorToast(error);
		}
	}

	function renderAll() {
		if (!data) return;
		renderHead();
		renderSegPick();
		renderColour();
		renderEffects();
		renderPresets();
		renderSocket();
		renderSegments();
		renderTimer();
		renderSync();
	}

	// the strip: real LEDs when they came, else what the effect looks like
	function paintAll() {
		renderHead();
	}
	let liveFn = null;
	const stopAnim = animateWith(t => {
		if (!data) return;
		const on = st().on && data.online;
		if (liveLeds && liveLeds.length) {
			paint(bigCanvas, liveLeds.length, i => hexRgb(liveLeds[i]), { glow: true, bri: on ? 1 : 0.06 });
		} else {
			if (!liveFn) liveFn = previewOf(stripName(effects()[seg().fx]), seg().col, palettes()[seg().pal], { sx: seg().sx, ix: seg().ix });
			paint(bigCanvas, Math.min(leds(), 160), (i, x) => liveFn(i, x, t), { glow: true, bri: on ? (st().bri ?? 128) / 255 * 0.8 + 0.2 : 0.06 });
		}
		for (const [canvas, fn, n] of previews) {
			if (fn && canvas.isConnected) paint(canvas, n, (i, x) => fn(i, x, t));
		}
	});
	let liveTimer = 0;
	async function pollLive() {
		clearTimeout(liveTimer);
		if (gone) return;
		if (!document.hidden && data?.online) {
			try {
				liveLeds = (await api.get(`${base}/wled/live`, undefined, { quiet: true })).leds;
			} catch (error) {
				liveLeds = null;
			}
		}
		liveTimer = setTimeout(pollLive, 250);
	}

	async function load() {
		try {
			const [got, all] = await Promise.all([api.get(`${base}/wled`), api.get("/api/smarthome")]);
			if (gone) return;
			data = got;
			node = got.node;
			plugs = all.devices || [];
			provider = all.provider || null;
			sel = Math.min(sel, Math.max(0, segs().length - 1));
			page.dataset.ready = "";
			liveFn = null;
			renderAll();
			app.el?.top?.setTitle(view);
			if (!liveTimer) pollLive();
		} catch (error) {
			if (!data) {
				clear(page).appendChild(h("div.empty", icon("led_strip_variant"), h("h3", "The strip did not load"), h("p", error.message)));
			}
		}
	}

	let refreshTimer = 0;
	const offs = [
		api.on("wled", event => {
			if (event.node !== id || !data) return;
			if (event.state) data.state = event.state;
			if (event.info) data.info = { ...data.info, ...event.info };
			data.online = true;
			liveFn = null;
			clearTimeout(refreshTimer);
			refreshTimer = setTimeout(renderAll, 60);
		}),
		api.on("smarthome", event => {
			if (Array.isArray(event.devices)) {
				plugs = event.devices;
				renderSocket();
				renderHead();
			}
			if (event.provider) provider = event.provider;
			const next = (event.nodes || []).find(n => n.id === id);
			if (next && data) {
				node = next;
				const layer = next.view?.layer || null;
				const online = !!next.view?.online;
				if (layer !== data.layer || online !== data.online) {
					data.layer = layer;
					data.online = online;
					renderHead();
					renderSources();
				}
			}
		}),
		api.on("socket", e => e.open && load())
	];
	load();

	const view = {
		el: root,
		title: "Smart home",
		icon: "power_plug",
		tabTitle: () => node?.view?.name || "LED strip",
		tabIcon: () => "led_strip_variant",
		crumbs: () => [{ label: "Smart home", icon: "power_plug", href: "/smarthome" }, { label: "LED strips", icon: "led_strip_variant", href: "/smarthome/leds" },
			{ label: node?.view?.name || "LED strip", icon: "led_strip_variant" }],
		refresh: load,
		mounted: () => setTimeout(() => (hero.style.viewTransitionName = ""), 700),
		unmount: () => {
			gone = true;
			offs.forEach(off => off());
			stopAnim();
			clearTimeout(liveTimer);
		}
	};
	return view;
}

// ── all strips: /smarthome/leds ──
export function ledsPage(route, app) {
	const admin = isAdmin();
	let nodes = [];
	const grid = h("div.wl-all");
	const sub = h("div.subtle");
	const searchBtn = admin ? h("button.btn.primary.small", { type: "button" }, icon("radar"), "Search") : null;
	const page = h("div.wl-page.wl-overview",
		h("div.page-head.wl-all-head", h("div", h("h1", "LED strips"), sub), h("div.page-tools", searchBtn)),
		grid);
	const root = h("div.page-scroll.wl-scroll", page);
	searchBtn?.addEventListener("click", () => searchStrips(app, () => load()));
	const canvases = new Map();

	function render() {
		const strips = nodes.filter(n => n.kind === "wled");
		const on = strips.filter(n => n.view?.on && n.view?.online).length;
		sub.textContent = strips.length ? `${plural(strips.length, "strip", "strips")} · ${on} on` : "";
		const first = !grid.childElementCount;
		clear(grid);
		canvases.clear();
		if (!strips.length) {
			grid.appendChild(h("div.empty", icon("led_strip_variant"), h("h3", "No LED strips yet"),
				admin ? h("button.btn.small", { type: "button", onclick: () => searchStrips(app, load) }, icon("radar"), "Search") : null));
			return;
		}
		for (const n of strips) {
			const v = n.view || {};
			const canvas = h("canvas");
			const power = h(`button.wl-power.small${v.on ? ".on" : ""}`, { type: "button", disabled: !admin || !v.online, "aria-label": "On/Off" }, icon("power"));
			const bri = slider({ min: 1, max: 255, value: v.bri ?? 128, onChange: value => post(n, { bri: value, on: true }) });
			const cardEl = h(`div.wl-strip-card${v.online ? "" : ".away"}`, { style: { "--c": rgbHex(v.col?.[0] || [79, 180, 255]) } },
				h("div.wl-strip-card-head",
					h("span.sh-dev-icon.wl-led-icon", icon("led_strip_variant")),
					h("div.wl-strip-card-text", h("b.ellipsis", v.name), h("span.ellipsis", !v.online ? "Offline" : !v.on ? "Off" : [stripName(v.fx), v.layer ? `· ${v.layer}` : ""].join(" "))),
					power),
				h("div.wl-mini.big", canvas),
				h("div.wl-bri", icon("brightness_6"), bri));
			cardEl.addEventListener("click", event => {
				if (event.target.closest("button, input")) return;
				app.go(`/smarthome/${encodeURIComponent(n.id)}`);
			});
			power.addEventListener("click", () => post(n, { on: !v.on }));
			grid.appendChild(cardEl);
			canvases.set(canvas, n);
		}
		if (first) stagger(grid.children, { step: 40 });
	}

	async function post(n, state) {
		try {
			await api.post(`/api/smarthome/nodes/${encodeURIComponent(n.id)}/wled/state`, state);
		} catch (error) {
			errorToast(error);
		}
	}

	const stopAnim = animateWith(t => {
		for (const [canvas, n] of canvases) {
			const v = n.view || {};
			const fn = stripLook(v);
			paint(canvas, 48, (i, x) => fn(i, x, t), { bri: v.on && v.online ? 1 : 0.08 });
		}
	});

	async function load() {
		try {
			nodes = (await api.get("/api/smarthome")).nodes || [];
			render();
		} catch (error) {
			clear(grid).appendChild(h("div.empty", icon("alert_circle_outline"), h("h3", "Smart home did not load"), h("p", error.message)));
		}
	}
	const offs = [api.on("smarthome", data => {
		if (!Array.isArray(data.nodes)) return;
		nodes = data.nodes;
		render();
	})];
	load();
	return {
		el: root, title: "Smart home", icon: "power_plug",
		tabTitle: () => "LED strips", tabIcon: () => "led_strip_variant",
		crumbs: () => [{ label: "Smart home", icon: "power_plug", href: "/smarthome" }, { label: "LED strips", icon: "led_strip_variant" }],
		refresh: load,
		unmount: () => {
			offs.forEach(o => o());
			stopAnim();
		}
	};
}

// ── the search for strips (and the plugs' list beside it) ──
export async function searchStrips(app, done, { at = null, onPlug } = {}) {
	const body = h("div.wl-scan", h("div.wl-scanning", icon("radar"), h("span", "Searching…")));
	const dialog = openDialog({ title: "Search devices", icon: "radar", body, className: "sh-dialog", actions: [{ label: "Close", ghost: true }] });
	try {
		const got = await api.post("/api/smarthome/scan", {});
		clear(body);
		const strips = got.found.filter(f => f.kind === "wled");
		const plugsFound = got.found.filter(f => f.kind !== "wled");
		const group = (title, rows) => h("div.wl-scan-group", h("h3", title), rows);
		if (!got.found.length) {
			body.appendChild(h("div.empty", icon("radar"), h("h3", "None found"), h("p", got.subnet)));
			return;
		}
		if (strips.length) {
			body.appendChild(group("LED strips", strips.map((f, n) => {
				const name = h("input", { value: f.name || f.host, disabled: !!f.known });
				const add = f.known
					? h("span.chip.small.good", icon("check"), "Added")
					: h("button.btn.small.primary", { type: "button" }, icon("plus"), "Add");
				const row = h(`div.wl-scan-row${f.known ? ".added" : ""}`,
					h("span.sh-dev-icon", icon("led_strip_variant")),
					h("label.field.wl-field", icon("form_textbox"), name),
					add,
					h("div.wl-scan-meta", h("span.num", f.host), f.leds ? h("span", plural(f.leds, "LED", "LEDs")) : null, h("span", `WLED ${f.ver}`),
						h("span.grow"),
						f.known ? null : h("button.icon-btn.small", { type: "button", title: "Show yourself", "aria-label": "Show yourself",
							onclick: () => api.post("/api/smarthome/wled/identify", { host: f.host }).catch(errorToast) }, icon("flash"))));
				if (!f.known) add.addEventListener("click", async () => {
					try {
						const placed = at || [80 + n * 260, 420];
						await api.post("/api/smarthome/wled", { host: f.host, name: name.value.trim() || f.name, at: placed });
						row.classList.add("added");
						name.disabled = true;
						add.replaceWith(h("span.chip.small.good", icon("check"), "Added"));
						done?.();
					} catch (error) {
						errorToast(error);
					}
				});
				return row;
			})));
		}
		if (plugsFound.length) {
			body.appendChild(group("Plugs", plugsFound.map(f => h(`div.wl-scan-row.plug${f.known ? ".added" : ""}`,
				h("span.sh-dev-icon", icon(f.locked ? "lock_outline" : "power_plug")),
				h("div.wl-scan-name", h("b.ellipsis", f.name || f.host), h("span.num", [f.host, f.hardware].filter(Boolean).join(" · "))),
				f.known ? h("span.chip.small.good", icon("check"), "Added")
					: h("button.btn.small.primary", { type: "button", onclick: () => {
						dialog?.close?.();
						onPlug?.({ host: f.host, suggested: f.name, locked: f.locked });
					} }, icon("plus"), "Add")))));
		}
		done?.();
	} catch (error) {
		clear(body).appendChild(h("div.empty", icon("alert_circle_outline"), h("h3", "Search failed"), h("p", error.message)));
	}
}
