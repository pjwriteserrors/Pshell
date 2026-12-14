// redesign kit: icons from the shell's symbols font (MDI names, icons.js), the apps' own
// launcher icons (appicons.js, from res/drawable/ic_launcher_*.xml) and the palette switch
(function () {
	const g = window.GLYPHS || {};
	const glyphs = root => {
		for (const el of root.querySelectorAll("[data-i]"))
			el.textContent = String.fromCodePoint(parseInt(g[el.dataset.i] || g.help_circle_outline || "f0625", 16));
	};

	// ── app icons ─────────────────────────────────────────────────────────
	const ACCENT = { netcore: "--primary", remote: "--blue", streams: "--red", calendar: "#7ec8ff", music: "--pink", rhymes: "#f2b880", nas: "#6cc4b8", files: "--amber", messages: "#8fa8ff", work: "#c8d86a", smarthome: "#ffd166", expenses: "#46c9a6", system: "--cyan", health: "#9be36b", games: "#8b7bff", words: "#a0b4c8", chat: "#e8b98a", mind: "#c4a7ff" };
	const ALIAS = { "smart home": "smarthome", "home": "smarthome", "pcore": "netcore", "ai chat": "chat", "dictionary": "words", "translate": "words", "pc files": "files", "mail": "messages", "weather": "calendar", "watch": "health" };
	const hex = c => { c = c.trim(); if (c.length === 4) c = "#" + [...c.slice(1)].map(x => x + x).join(""); return [1, 3, 5].map(i => parseInt(c.slice(i, i + 2), 16)); };
	const css = ([r, gg, b]) => "#" + [r, gg, b].map(v => Math.round(Math.max(0, Math.min(255, v))).toString(16).padStart(2, "0")).join("");
	const mix = (a, b, t) => css(hex(a).map((v, i) => v + (hex(b)[i] - v) * t));
	const accentOf = app => { const a = ACCENT[app] || "--primary"; return a.startsWith("--") ? getComputedStyle(document.documentElement).getPropertyValue(a).trim() || "#ff9971" : a; };
	let uid = 0;
	/** style: "new" (accent tile, glyph in the app's accent), "orig" (as the app ships it today), "mono" (Android themed icon) */
	window.appIcon = function (app, style = "new", shape = "squircle") {
		const ic = (window.APPICONS || {})[app];
		if (!ic) return "";
		const id = "ai" + (++uid), acc = accentOf(app), light = document.documentElement.dataset.palette === "paper";
		let bg, fg = ic.fg.replace(/id="([gm][a-z]+\d+)"/g, `id="${id}$1"`).replace(/url\(#([gm][a-z]+\d+)\)/g, `url(#${id}$1)`);
		if (style === "orig") bg = `<rect width="108" height="108" fill="${ic.tile}"/>`;
		else if (style === "mono") {
			bg = `<rect width="108" height="108" fill="${light ? mix(acc, "#ffffff", .78) : mix(acc, "#101010", .78)}"/>`;
			fg = ic.mono.replace(/#FFFFFF|#ffffff|#000000|#000/g, light ? mix(acc, "#000000", .55) : mix(acc, "#ffffff", .35));
		} else {
			bg = `<rect width="108" height="108" fill="${mix(acc, "#15110f", .8)}"/>`;
			if (light) bg = `<rect width="108" height="108" fill="${mix(acc, "#ffffff", .72)}"/>`;
			// the app's own colours, in order of appearance, become accent shades
			const seen = [];
			fg.replace(/#[0-9a-fA-F]{6}\b/g, c => { c = c.toLowerCase(); if (!seen.includes(c)) seen.push(c); return c; });
			const deep = light ? mix(acc, "#000000", .35) : acc;
			const shades = light ? [deep, mix(acc, "#000000", .55), mix(acc, "#ffffff", .1)] : [acc, mix(acc, "#ffffff", .55), "#f6eee8", mix(acc, "#ffffff", .3)];
			fg = fg.replace(/#[0-9a-fA-F]{6}\b/g, c => shades[seen.indexOf(c.toLowerCase()) % shades.length]);
			// flat: each gradient becomes its first colour
			const flat = {};
			fg = fg.replace(/<linearGradient id="([^"]+)"[^>]*><stop offset="0" stop-color="([^"]+)"\/>.*?<\/linearGradient>/g, (_, gid, c) => { flat[gid] = c; return ""; });
			fg = fg.replace(/url\(#([^)]+)\)/g, (m, gid) => flat[gid] || m);
		}
		const r = shape === "circle" ? 54 : shape === "square" ? 0 : shape === "teardrop" ? null : 34;
		// clipPath may only hold shapes (no <g>), so the transform sits on the shape
		const t = `transform="translate(18 18) scale(.6667)"`;
		const clip = shape === "teardrop" ? `<path ${t} d="M54 0H108V54A54 54 0 1 1 54 0Z"/>` : `<rect ${t} width="108" height="108" rx="${r}"/>`;
		// adaptive icon: 108 dp, the launcher shows the middle 72 dp
		return `<svg viewBox="18 18 72 72" width="100%" height="100%" style="display:block"><clipPath id="${id}c">${clip}</clipPath><g clip-path="url(#${id}c)">${bg}${fg}</g></svg>`;
	};
	const appOf = text => { const t = (text || "").trim().toLowerCase(); return (window.APPICONS || {})[t] ? t : ALIAS[t]; };
	const icons = () => {
		if (!window.APPICONS) return;
		const page = location.pathname.split("/").pop().replace(/(-widgets)?\.html$/, "");
		const mark = document.querySelector(".page-top .app-mark");
		if (mark && window.APPICONS[page]) { mark.innerHTML = appIcon(page); mark.style.background = "none"; mark.style.overflow = "hidden"; }
		for (const el of document.querySelectorAll("[data-app]")) el.innerHTML = appIcon(el.dataset.app, el.dataset.style || "new", el.dataset.shape || "squircle");
		// home screens: an app icon by its label
		for (const el of document.querySelectorAll(".appicon")) {
			const b = el.querySelector("b"), app = appOf(el.textContent.replace(b ? b.textContent : "", ""));
			if (b && app) { b.innerHTML = appIcon(app); b.style.background = "none"; b.style.overflow = "hidden"; }
		}
	};

	// ── one widget alone ──────────────────────────────────────────────────
	// <page>-widgets.html#w=Board|2×2[|from>to]: only that widget, on a
	// transparent page at home screen cell size (home-oneui.html embeds it),
	// so a home screen shows exactly the widget its page designed.
	const isolate = () => {
		const m = decodeURIComponent(location.hash).match(/^#w=([^|]+)\|([^|]+)(?:\|(.+)>(.+))?$/);
		if (!m) return;
		const [, title, size, from, to] = m;
		const board = [...document.querySelectorAll(".board")].find(b => b.querySelector("h3")?.textContent.trim() === title.trim());
		const slot = board && [...board.querySelectorAll(".slot")].find(sl => sl.querySelector(".sz")?.textContent.trim() === size.trim());
		const widget = slot && slot.querySelector(".wg");
		if (!widget) return;
		if (from) for (const n of widget.querySelectorAll("*")) for (const t of n.childNodes) if (t.nodeType === 3 && t.textContent.includes(from)) t.textContent = t.textContent.replace(from, to);
		const root = document.documentElement;
		root.style.background = document.body.style.background = "transparent";
		root.style.overflow = "hidden";
		document.body.style.visibility = "hidden";
		// it keeps the size it was designed at (a square 1×1 stays square) and sits in the middle of the cell
		Object.assign(widget.style, { visibility: "visible", position: "fixed", left: "50%", top: "50%", transform: "translate(-50%, -50%)", margin: "0", boxShadow: "none" });
		window.scrollTo(0, 0);
	};

	// ── palette ───────────────────────────────────────────────────────────
	glyphs(document);
	const saved = localStorage.getItem("pshell-redesign-palette");
	if (saved) document.documentElement.dataset.palette = saved;
	icons();
	isolate();
	const seg = document.querySelector(".page-top .seg");
	if (!seg) return;
	for (const p of ["wall", "default", "paper"]) {
		const b = document.createElement("button");
		b.textContent = p === "wall" ? "Wallpaper" : p === "default" ? "Default" : "Light";
		b.classList.toggle("on", (saved || "wall") === p);
		b.onclick = () => {
			document.documentElement.dataset.palette = p;
			localStorage.setItem("pshell-redesign-palette", p);
			for (const o of seg.children) o.classList.toggle("on", o === b);
			icons();
		};
		seg.appendChild(b);
	}
})();
