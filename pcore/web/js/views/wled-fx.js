// What WLED's effects and palettes look like, close enough for previews in the
// portal (the strip itself shows the real thing, /wled/live). An effect is
// known by its name: a family of look-alikes covers WLED's ~180 effects.

export const hexRgb = hex => {
	const v = String(hex || "").replace("#", "");
	return v.length >= 6 ? [0, 2, 4].map(i => parseInt(v.slice(i, i + 2), 16) || 0) : [0, 0, 0];
};
export const rgbHex = c => "#" + (c || [0, 0, 0]).slice(0, 3).map(v => Math.round(Math.max(0, Math.min(255, v))).toString(16).padStart(2, "0")).join("");
const mix = (a, b, t) => a.map((v, i) => v + (b[i] - v) * t);
const rnd = i => { const s = Math.sin(i * 127.1 + 311.7) * 43758.5453; return s - Math.floor(s); };

// WLED's palettes by name; the ones of the colours (*) are made from them
const PALETTES = {
	"party": ["#5500ab", "#84007c", "#b5004b", "#e5001b", "#e81700", "#b84700", "#ab7700", "#abab00", "#ab5500", "#dd2200", "#f2000e", "#c2003e", "#8f0071", "#5f00a1", "#2f00d0", "#0007f9"],
	"cloud": ["#0000ff", "#00008b", "#00008b", "#00008b", "#00008b", "#00008b", "#00008b", "#00008b", "#0000ff", "#00008b", "#87ceeb", "#87ceeb", "#add8e6", "#ffffff", "#add8e6", "#87ceeb"],
	"lava": ["#000000", "#800000", "#000000", "#800000", "#8b0000", "#800000", "#8b0000", "#8b0000", "#8b0000", "#ff0000", "#ffa500", "#ffffff", "#ffa500", "#ff0000", "#8b0000", "#000000"],
	"ocean": ["#191970", "#00008b", "#191970", "#000080", "#00008b", "#0000cd", "#2e8b57", "#008080", "#5f9ea0", "#0000ff", "#008b8b", "#6495ed", "#7fffd4", "#2e8b57", "#00ffff", "#87cefa"],
	"forest": ["#006400", "#006400", "#556b2f", "#006400", "#008000", "#228b22", "#6b8e23", "#008000", "#2e8b57", "#66cdaa", "#32cd32", "#9acd32", "#90ee90", "#7cfc00", "#66cdaa", "#228b22"],
	"rainbow": ["#ff0000", "#d52a00", "#ab5500", "#ab7f00", "#abab00", "#56d500", "#00ff00", "#00d52a", "#00ab55", "#0056aa", "#0000ff", "#2a00d5", "#5500ab", "#7f0081", "#ab0055", "#d5002b"],
	"rainbow bands": ["#ff0000", "#000000", "#ab5500", "#000000", "#abab00", "#000000", "#00ff00", "#000000", "#00ab55", "#000000", "#0000ff", "#000000", "#5500ab", "#000000", "#ab0055", "#000000"],
	"sunset": ["#780000", "#b31600", "#ff6800", "#a71661", "#640067", "#100031", "#000000"],
	"sunset 2": ["#b5000b", "#d03e00", "#ff9600", "#ae1e5a", "#410068", "#090038"],
	"rivendell": ["#012e0d", "#106b17", "#4a8d4e", "#8bbe94", "#d6e0d6"],
	"breeze": ["#0c4c45", "#2fa8c2", "#cff6ff", "#03727f", "#0c4c45"],
	"red & blue": ["#ff0000", "#0000ff", "#ff0000", "#0000ff"],
	"yellowout": ["#ffff00", "#ff8000", "#000000"],
	"analogous": ["#0300ff", "#1700ff", "#4300ff", "#8e00bd", "#ff0000"],
	"splash": ["#7e0bff", "#c50158", "#d2009c", "#ff0000"],
	"pastel": ["#3d87b8", "#56bbab", "#64f6a8", "#feffde", "#ffa6c5", "#ff6e9e"],
	"beach": ["#fff9e0", "#00ddff", "#008fae", "#1a5a8a", "#00ddff", "#fff9e0"],
	"vintage": ["#04010a", "#9c6c22", "#c69d4c", "#b5683b", "#55283b"],
	"departure": ["#08030a", "#2f2e1c", "#64604c", "#e4e1d0", "#ffffff", "#87ffcb", "#00ff00", "#008000", "#ff0000", "#a00000"],
	"landscape": ["#000000", "#02190a", "#0f7317", "#79fe01", "#e6ff95", "#6ec4fa", "#1458a6"],
	"sherbet": ["#ff2102", "#ff4419", "#ff0719", "#ff5290", "#ffffff", "#ff5290", "#2aff16"],
	"hult": ["#f7012f", "#ff0dc4", "#db0cff", "#2dbcff", "#2d8fc1"],
	"drywet": ["#77a12c", "#a7c51a", "#c9e60f", "#0e3dd5", "#011f3c"],
	"fire": ["#000000", "#120000", "#710000", "#8e0300", "#af1100", "#d52c02", "#ff5204", "#ff7104", "#ffff47", "#ffffff"],
	"icefire": ["#000000", "#00346e", "#0080ff", "#3fc3ff", "#ffffff", "#ff8000", "#ff0000", "#000000"],
	"cyane": ["#3d9b2c", "#5fae4f", "#84c171", "#9ca784", "#f2ffbd", "#33a3ac", "#00618f"],
	"light pink": ["#4f204c", "#d98bd7", "#f6c8ec", "#e398c4", "#4f204c"],
	"autumn": ["#5a0e05", "#8b2902", "#b4460d", "#c1af66", "#b4460d", "#5a0e05"],
	"magenta": ["#000000", "#0000ff", "#ff00ff", "#ffffff"],
	"magred": ["#000000", "#ff00ff", "#ff0000"],
	"yelmag": ["#000000", "#ff0000", "#ff00ff", "#ffff00"],
	"yelblu": ["#0000ff", "#0080ff", "#00ffff", "#ffff00"],
	"orange & teal": ["#00965c", "#00965c", "#ff4800", "#ff4800"],
	"tiamat": ["#010202", "#023c1a", "#1ec8ff", "#d4a6ff", "#c86c97", "#ff5afe"],
	"april night": ["#010501", "#0dae58", "#ffd024", "#fd2b1f", "#ab2a91", "#010501"],
	"orangery": ["#ff5f17", "#ff5200", "#df0d08", "#90130c", "#ff5a00", "#ffff00"],
	"c9": ["#b80400", "#902c02", "#046002", "#070758"],
	"sakura": ["#c40c0c", "#ff3e2e", "#ffa0b7", "#ff4a8c", "#ff0f2d"],
	"aurora": ["#011320", "#00ff40", "#007080", "#00ff40", "#5a0080", "#011320"],
	"atlantica": ["#001c70", "#20608f", "#00ff8b", "#00ff8b", "#29a3a6", "#000080"],
	"temperature": ["#1e5c95", "#28b6e0", "#e8e8e8", "#e3e000", "#e33d00", "#a20003"],
	"retro clown": ["#e3650a", "#e6008c", "#4300d3"],
	"candy": ["#f3f259", "#ff8ce0", "#7f35ff", "#ff2a6b", "#ffd966"],
	"toxy reaf": ["#02ef7e", "#9123d9"],
	"fairy reaf": ["#dc13bb", "#0cbc9d", "#ffffff"],
	"semi blue": ["#000000", "#180424", "#3540b3", "#000000"],
	"pink candy": ["#ffffff", "#0740ff", "#f010f0", "#ffffff"],
	"red reaf": ["#244496", "#94d6ff", "#ff0000", "#250000"],
	"aqua flash": ["#000000", "#82f2f5", "#ffff35", "#000000"],
	"yelblu hot": ["#2b1e39", "#490031", "#ffff00", "#0000ff"],
	"lite light": ["#000000", "#121212", "#ff1b80", "#000000"],
	"red flash": ["#000000", "#ff0000", "#ffffff", "#000000"],
	"blink red": ["#040407", "#ff0000", "#fd1660", "#000000"],
	"red shift": ["#620e4f", "#ff0000", "#ff8f00", "#000000"],
	"red tide": ["#fb2e00", "#ff8b19", "#f6005c", "#000000"],
	"candy2": ["#6d6666", "#2a3a8a", "#fb2e00", "#ffa80a", "#6d6666"]
};

// → [[r, g, b], …] for a palette name and the segment's three colours
export function palStops(name, cols) {
	const key = String(name || "").toLowerCase().replace(/^\* /, "");
	const c = (cols || []).map(x => Array.isArray(x) ? x.slice(0, 3) : hexRgb(x));
	while (c.length < 3) c.push([0, 0, 0]);
	if (key === "color 1") return [c[0], c[0]];
	if (key === "colors 1&2") return [c[0], c[1], c[0]];
	if (key === "color gradient") return [c[0], c[1], c[2], c[0]];
	if (key === "colors only") return [c[0], c[0], c[1], c[1], c[2], c[2]];
	if (PALETTES[key]) return PALETTES[key].map(hexRgb);
	if (key === "random cycle") return PALETTES.party.map(hexRgb);
	return null;
}

export function palCss(name, cols) {
	const stops = palStops(name, cols) || [cols?.[0] || [80, 80, 80], cols?.[1] || [40, 40, 40]];
	return `linear-gradient(90deg, ${stops.map(rgbHex).join(", ")})`;
}

function palAt(stops, t) {
	t = ((t % 1) + 1) % 1;
	const x = t * (stops.length - 1);
	const i = Math.floor(x);
	return mix(stops[i], stops[Math.min(i + 1, stops.length - 1)], x - i);
}

// an effect's family by its name
function family(name) {
	const n = String(name || "").toLowerCase();
	const has = (...w) => w.some(x => n.includes(x));
	if (n === "solid" || has("solid pattern")) return "solid";
	if (has("percent")) return "percent";
	if (has("colorloop")) return "colorloop";
	if (has("breath", "heartbeat", "fade", "sunrise")) return "breathe";
	if (has("strobe", "blink", "lightning", "flash")) return "blink";
	if (has("fire", "candle")) return "fire";
	if (has("scan", "lighthouse", "sinelon", "two dots", "larson", "android")) return "scanner";
	if (has("meteor", "comet", "ripple", "bouncing", "rolling", "drip", "popcorn")) return "meteor";
	if (has("chase", "theater", "railway", "traffic", "tetrix", "running dual", "saw")) return "chase";
	if (has("wipe", "sweep", "loading")) return "wipe";
	if (has("rainbow", "pride")) return "rainbow";
	if (n === "rain" || has("twinkle", "sparkle", "glitter", "dissolve", "fairy", "firework", "starburst", "spots", "random colors", "halloween")) return "twinkle";
	if (has("running")) return "running";
	return "flow";
}

const FAMILIES = {
	solid: (x, t, c) => c[0],
	percent: (x, t, c, s, i, ix) => (x <= ix / 100 ? c[0] : c[1]),
	breathe: (x, t, c) => c[0].map(v => v * (0.2 + 0.8 * (0.5 + 0.5 * Math.sin(t * 2.2)))),
	blink: (x, t, c) => ((t * 2) % 1 < 0.5 ? c[0] : c[1]),
	colorloop: (x, t, c, s) => palAt(s, t * 0.08),
	rainbow: (x, t, c, s) => palAt(s, x * 0.9 - t * 0.15),
	running: (x, t, c, s) => palAt(s, x * 0.5 - t * 0.12).map(v => v * (0.5 + 0.5 * Math.sin(x * 30 - t * 5))),
	chase: (x, t, c) => (((x * 12 - t * 2.4) % 1) + 1) % 1 < 0.35 ? c[0] : c[1],
	wipe: (x, t, c) => { const p = (t * 0.35) % 2; return p < 1 ? (x < p ? c[0] : c[1]) : (x < p - 1 ? c[1] : c[0]); },
	scanner: (x, t, c) => { const p = 0.5 + 0.5 * Math.sin(t * 1.6); const d = Math.abs(x - p); return d < 0.12 ? c[0].map(v => v * (1 - d / 0.12)) : c[1].map(v => v * 0.1); },
	meteor: (x, t, c) => { const p = (t * 0.45) % 1.3; const d = p - x; return d >= 0 && d < 0.3 ? c[0].map(v => v * (1 - d / 0.3)) : c[1].map(v => v * 0.08); },
	fire: (x, t, c, s, i) => { const k = Math.max(0, 1 - x * 1.1) * (0.55 + 0.45 * Math.sin(t * 7 + rnd(i) * 30) * Math.sin(t * 3.1 + i)); return mix([0, 0, 0], mix([255, 40, 0], [255, 220, 120], Math.min(1, k)), Math.min(1, k * 1.6)); },
	twinkle: (x, t, c, s, i) => { const k = Math.max(0, Math.sin(t * (1 + rnd(i) * 2) + rnd(i + 9) * 40)); return palAt(s, rnd(i + 3)).map(v => v * k * k * k); },
	flow: (x, t, c, s) => palAt(s, x * 0.6 + t * 0.06).map(v => v * (0.55 + 0.45 * Math.sin(x * 7 + t * 0.8)))
};

// → fn(i, x, t) giving [r, g, b] for LED i at place x (0…1)
export function previewOf(effectName, cols, paletteName, { sx = 128, ix = 128 } = {}) {
	const fam = family(effectName);
	const c = (cols || []).map(x => Array.isArray(x) ? x.slice(0, 3) : hexRgb(x));
	while (c.length < 3) c.push([0, 0, 0]);
	const rainbowish = fam === "rainbow" || fam === "colorloop";
	const stops = palStops(paletteName, c) || (rainbowish ? palStops("rainbow") : [c[0], c[1], c[0]]);
	const speed = 0.25 + (sx / 255) * 1.75;
	const pct = fam === "percent" ? Math.round(ix / 2.55) : ix;
	return (i, x, t) => FAMILIES[fam](x, t * speed, c, stops, i, pct);
}

// paints n LEDs into a canvas; glow draws them as dots on a dark strip
export function paint(canvas, n, colourOf, { glow = false, bri = 1 } = {}) {
	const r = canvas.getBoundingClientRect();
	const dpr = devicePixelRatio || 1;
	const W = Math.max(1, Math.round(r.width * dpr));
	const H = Math.max(1, Math.round(r.height * dpr));
	if (canvas.width !== W || canvas.height !== H) {
		canvas.width = W;
		canvas.height = H;
	}
	const g = canvas.getContext("2d");
	g.clearRect(0, 0, W, H);
	const step = W / Math.max(1, n);
	if (glow) {
		g.fillStyle = "#0b0d11";
		g.beginPath();
		g.roundRect(0, H * 0.2, W, H * 0.6, H * 0.3);
		g.fill();
	}
	for (let i = 0; i < n; i++) {
		const c = colourOf(i, (i + 0.5) / n).map(v => Math.round(Math.max(0, Math.min(255, v * bri))));
		const col = `rgb(${c.join(",")})`;
		if (glow) {
			g.shadowColor = col;
			g.shadowBlur = H * 0.8;
			g.fillStyle = col;
			g.beginPath();
			g.arc(step * (i + 0.5), H / 2, Math.max(1.4, Math.min(H * 0.2, step * 0.42)), 0, 7);
			g.fill();
		} else {
			g.fillStyle = col;
			g.fillRect(i * step, 0, step + 0.6, H);
		}
	}
	g.shadowBlur = 0;
}

// one animation loop for every canvas on the page; → stop()
const drawers = new Set();
let running = false;
function loop(ms) {
	if (!drawers.size) {
		running = false;
		return;
	}
	const t = ms / 1000;
	for (const fn of drawers) {
		try {
			fn(t);
		} catch (error) {
			drawers.delete(fn);
		}
	}
	requestAnimationFrame(loop);
}
export function animateWith(fn) {
	drawers.add(fn);
	if (!running && !matchMedia("(prefers-reduced-motion: reduce)").matches) {
		running = true;
		requestAnimationFrame(loop);
	} else if (!running) {
		fn(0);
	}
	return () => drawers.delete(fn);
}

// a strip's look as the canvas and the sidebar show it: its main segment
export function stripLook(view) {
	return previewOf(view?.fx || "Solid", view?.col || [], null, { sx: view?.sx ?? 128 });
}
