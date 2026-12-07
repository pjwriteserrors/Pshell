#!/usr/bin/env node
// Looks at a running teams-for-linux through the DevTools protocol without
// reading what is written in it: geometry, colours and shapes only.
//
// Teams has to be started with  --remote-debugging-port=9333  (localhost only).
//
//   node inspect.mjs dump  [out.txt]   wireframe of every frame: data-tid, role,
//                                      fui-* classes, box, background, radius,
//                                      shadow; no text, labels, titles or URLs
//   node inspect.mjs css   <file.css>  puts a sheet into every frame at once
//                                      (replaces the previous one), for trying
//                                      changes without restarting Teams
//   node inspect.mjs clear             takes that sheet out again
//   node inspect.mjs eval  <probe.js>  runs a probe expression in every frame
//
// PORT=… picks another port.

import { readFileSync, writeFileSync } from "node:fs";

const port = process.env.PORT || 9333;
const [, , command = "dump", arg] = process.argv;

async function targets() {
	const list = await (await fetch(`http://127.0.0.1:${port}/json/list`)).json();
	return list.filter((t) => (t.type === "page" || t.type === "iframe") && t.webSocketDebuggerUrl);
}

function evaluate(target, expression) {
	return new Promise((resolve) => {
		const ws = new WebSocket(target.webSocketDebuggerUrl);
		const done = (value) => { try { ws.close(); } catch {} resolve(value); };
		ws.onopen = () => ws.send(JSON.stringify({
			id: 1, method: "Runtime.evaluate",
			params: { expression, returnByValue: true, awaitPromise: true },
		}));
		ws.onmessage = (event) => {
			const msg = JSON.parse(event.data);
			if (msg.id === 1) done(msg.result?.result?.value ?? { error: msg.result?.exceptionDetails?.text || msg.error?.message });
		};
		ws.onerror = () => done({ error: "connection failed" });
		setTimeout(() => done({ error: "timeout" }), 8000);
	});
}

// runs in the page; returns lines, never text content
const WIREFRAME = `(() => {
	const scrub = (s) => String(s).replace(/[0-9a-f]{8,}|\\d{3,}|[:@][^\\s]+/gi, "#");
	const out = [];
	const vw = innerWidth, vh = innerHeight;
	const keep = (el, cs, r) => {
		if (el.dataset && el.dataset.tid) return true;
		if (el.getAttribute("role")) return true;
		if ([...el.classList].some((c) => c.startsWith("fui-"))) return true;
		if (cs.backgroundColor !== "rgba(0, 0, 0, 0)" || cs.backgroundImage !== "none") return true;
		if (cs.borderTopLeftRadius !== "0px" || cs.boxShadow !== "none") return true;
		return false;
	};
	const walk = (el, depth) => {
		for (const child of el.children) {
			const cs = getComputedStyle(child);
			if (cs.display === "none" || cs.visibility === "hidden") continue;
			const r = child.getBoundingClientRect();
			const visible = r.width > 1 && r.height > 1 && r.right > 0 && r.bottom > 0 && r.left < vw && r.top < vh;
			let next = depth;
			if (visible && keep(child, cs, r) && out.length < 1500) {
				const tid = child.dataset?.tid ? " tid=" + scrub(child.dataset.tid) : "";
				const role = child.getAttribute("role") ? " role=" + child.getAttribute("role") : "";
				const fui = [...child.classList].filter((c) => c.startsWith("fui-")).slice(0, 2).join(".");
				const bits = [child.tagName.toLowerCase() + (fui ? "." + fui : "") + tid + role,
					Math.round(r.left) + "," + Math.round(r.top) + " " + Math.round(r.width) + "x" + Math.round(r.height)];
				if (cs.backgroundColor !== "rgba(0, 0, 0, 0)") bits.push("bg " + cs.backgroundColor);
				if (cs.backgroundImage !== "none") bits.push("bgimg " + (cs.backgroundImage.startsWith("url(data") ? "data-uri" : cs.backgroundImage.slice(0, 40)));
				if (cs.borderTopLeftRadius !== "0px") bits.push("radius " + cs.borderTopLeftRadius);
				if (cs.borderTopWidth !== "0px" && cs.borderTopStyle !== "none") bits.push("border " + cs.borderTopWidth + " " + cs.borderTopColor);
				if (cs.boxShadow !== "none") bits.push("shadow");
				if (cs.margin !== "0px") bits.push("margin " + cs.margin);
				if (cs.opacity !== "1") bits.push("opacity " + cs.opacity);
				if (child.childNodes.length && [...child.childNodes].some((n) => n.nodeType === 3 && n.textContent.trim())) bits.push("fg " + cs.color + " " + cs.fontSize + " " + cs.fontFamily.split(",")[0]);
				out.push("  ".repeat(depth) + bits.join(" | "));
				next = depth + 1;
			}
			walk(child, next);
		}
	};
	const body = document.body;
	if (!body) return { lines: [] };
	const cs = getComputedStyle(body);
	out.push("body " + vw + "x" + vh + " | bg " + cs.backgroundColor + (cs.backgroundImage !== "none" ? " | bgimg" : "") + " | pshell " + !!document.getElementById("tfl-custom-css-style") );
	walk(body, 1);
	return { lines: out };
})()`;

const LIVE_ID = "pshell-live-css";
const inject = (css) => `(() => {
	let s = document.getElementById(${JSON.stringify(LIVE_ID)});
	if (${css === null}) { s && s.remove(); return "cleared"; }
	if (!s) { s = document.createElement("style"); s.id = ${JSON.stringify(LIVE_ID)}; (document.head || document.documentElement).appendChild(s); }
	s.textContent = ${JSON.stringify(css ?? "")};
	return "ok";
})()`;

const list = await targets().catch(() => null);
if (!list) {
	console.error(`no Teams with --remote-debugging-port=${port}`);
	process.exit(1);
}

if (command === "dump") {
	const lines = [];
	for (const [i, t] of list.entries()) {
		const result = await evaluate(t, WIREFRAME);
		lines.push(`== frame ${i} (${t.type})`);
		lines.push(...(result.lines || [String(result.error)]));
	}
	const text = lines.join("\n") + "\n";
	if (arg) writeFileSync(arg, text); else process.stdout.write(text);
} else if (command === "css" || command === "clear") {
	const css = command === "css" ? readFileSync(arg, "utf8") : null;
	for (const [i, t] of list.entries()) console.log(`frame ${i} (${t.type}):`, await evaluate(t, inject(css)));
} else if (command === "eval") {
	// a probe of one's own (styles and geometry only), run in every frame
	const code = readFileSync(arg, "utf8");
	for (const [i, t] of list.entries()) console.log(`== frame ${i}`, JSON.stringify(await evaluate(t, code), null, 1));
} else {
	console.error("dump | css <file> | clear | eval <probe.js>");
	process.exit(2);
}
