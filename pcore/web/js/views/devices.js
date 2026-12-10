// Devices: every token that talks to a pshell service – whose it is, the
// caller's access, whom it is shared with; the chosen one opens a panel
// (sharing, scopes); a new one shows its token once with a QR code; rename,
// owner, rotate, revoke.
import { h, icon, clear, when, copyText, plural } from "../util.js";
import * as api from "../api.js";
import { state, on as onStore, isAdmin, refreshServices } from "../store.js";
import { stagger, animate, EASE } from "../motion.js";
import { openDialog, confirm, toast, errorToast, prompt, showMenu, toggle, segmented, shake } from "../ui.js";
import { critical } from "../confirm.js";
import { KIND_ICON, KIND_LABEL, serviceIcon } from "./common.js";

const CORE_CAPS = [
	{ cap: "read", label: "Read", hint: "State, health, services" },
	{ cap: "home", label: "Smart home", hint: "Lights, plugs, devices and scenes" },
	{ cap: "admin", label: "Admin", hint: "Everything here that needs an admin" }
];

export const LEVEL_LABEL = { own: "Own", control: "Control", view: "View", admin: "Admin" };
const LEVEL_TONE = { own: "accent", control: "pc", view: "good", admin: "" };

export function accessBadge(level) {
	return h(`span.chip.small${LEVEL_TONE[level] ? "." + LEVEL_TONE[level] : ""}`, LEVEL_LABEL[level] || level);
}

// a round avatar with the first letters, its colour fixed per name
const AVATAR_TONES = ["var(--primary)", "var(--secondary)", "var(--tertiary)", "var(--warning)", "var(--success)", "var(--danger)"];
export function avatar(name, cls = "") {
	const text = String(name || "?");
	let hash = 0;
	for (const c of text) hash = (hash * 31 + c.codePointAt(0)) >>> 0;
	const initials = /^[A-Z]{2}/.test(text) ? text.slice(0, 2) : text.slice(0, 1).toUpperCase();
	return h(`span.avatar${cls ? "." + cls : ""}`, { title: text, style: { background: AVATAR_TONES[hash % AVATAR_TONES.length] } }, initials);
}

export default function devices(route, app) {
	const admin = isAdmin();
	let list = [];
	let users = [];
	let filter = "all";
	let owner = "";
	let selected = route.parts[0] || "";
	const table = h("div.dev-table");
	const panel = h("aside.dev-panel");
	const addBtn = admin ? h("button.btn.primary.small", icon("plus"), "New device") : null;
	const counts = h("div.subtle", "");
	const filters = segmented([{ value: "all", label: "All" }, { value: "online", label: "Online" }, { value: "pc", label: "PCs" }, { value: "phone", label: "Phones" }], filter, v => {
		filter = v;
		render(true);
	});
	const ownerBtn = admin ? h("button.chip", { type: "button" }, icon("account_outline"), h("span", "All owners")) : null;
	ownerBtn?.addEventListener("click", () => {
		const r = ownerBtn.getBoundingClientRect();
		const names = [...new Set(list.map(ownerOf))].sort((a, b) => a.localeCompare(b));
		showMenu([{ label: "All owners", icon: "account_multiple_outline", checked: !owner, run: () => pickOwner("") }, { separator: true },
			...names.map(n => ({ label: n || "No owner", icon: n ? "account_outline" : "alert_circle_outline", checked: owner === (n || "-"), run: () => pickOwner(n || "-") }))], r.left, r.bottom + 4);
	});
	const pickOwner = n => {
		owner = n;
		ownerBtn.classList.toggle("on", !!n);
		ownerBtn.lastChild.textContent = n ? (n === "-" ? "No owner" : n) : "All owners";
		render(true);
	};
	const split = h("div.dev-split", table, panel);
	const page = h("div.page",
		h("div.page-head", h("div", h("h1", "Devices"), counts), h("div.page-tools", filters, ownerBtn, addBtn)),
		split);
	const root = h("div.page-scroll", page);

	async function load(first) {
		if (first) clear(table).append(...[1, 2, 3, 4].map(() => h("div.skeleton", { style: { height: "52px", borderRadius: "14px", margin: "4px" } })));
		try {
			const [data, people] = await Promise.all([api.get("/api/devices"), users.length ? null : api.get("/api/users").catch(() => null)]);
			list = api.listOf(data, "devices");
			if (people) users = api.listOf(people, "users");
			list.sort((a, b) => Number(!!b.online) - Number(!!a.online) || String(a.name).localeCompare(String(b.name)));
			const online = list.filter(d => d.online).length;
			counts.textContent = `${plural(list.length, "device")} · ${online} online now`;
			render(first);
		} catch (error) {
			clear(table).appendChild(h("div.empty", icon("devices"), h("h3", "Could not load the devices"), h("p", error.message)));
		}
	}

	const svcTitle = name => (name === "core" ? "Core" : state.services.find(s => s.name === name)?.title || name);
	const stateText = d => `${KIND_LABEL[d.kind] || d.kind || "Device"} · ${d.online ? "online" : d.last_seen ? when(d.last_seen) : "never seen"}`;
	const canShare = d => d.access === "own" || d.access === "admin";

	function sharedCell(d) {
		const grants = d.grants || [];
		if (!grants.length) return h("div.dev-shared");
		const first = grants[0];
		return h("div.dev-shared", h("span.avatars", grants.slice(0, 4).map(g => avatar(g.user, "tiny"))),
			h("span.ellipsis", grants.length === 1 ? `${first.user} · ${first.level}` : `${grants.length} people`));
	}

	// whose it is: the owner, else who added it (as core reads it); a device
	// of neither only falls to the admin – flagged
	const ownerOf = d => d.owner || (users.some(u => u.name === String(d.by || "").replace(/\s+via\s+\S+$/, "").trim()) ? d.member : "");

	function ownerCell(d) {
		const name = ownerOf(d);
		if (!name) return h("div", h("span.chip.small.warn", { title: d.member ? `Counts as ${d.member}'s` : "" }, icon("alert_circle_outline"), "No owner"));
		return h("div.ellipsis", name);
	}

	function render(animateIn) {
		clear(table);
		const shown = list.filter(d => (filter === "all" || (filter === "online" ? d.online : filter === "pc" ? d.kind === "pc" || d.kind === "laptop" : d.kind === filter))
			&& (!owner || (owner === "-" ? !ownerOf(d) : ownerOf(d) === owner)));
		if (!shown.length) {
			table.appendChild(h("div.empty", icon("devices"), h("h3", list.length ? "None here" : "No devices yet")));
		} else {
			table.appendChild(h("div.dev-tr.head", h("span"), h("span", "Device"), h("span", "Owner"), h("span", "Access"), h("span.dev-col-shared", "Shared with"), h("span")));
			for (const d of shown) {
				const mine = state.me?.device?.id === d.id;
				const row = h(`button.dev-tr${d.id === selected ? ".sel" : ""}`, { type: "button", dataset: { id: d.id }, onclick: () => select(d.id === selected ? "" : d.id) },
					h("span.dev-ic", icon(KIND_ICON[d.kind] || "devices"), h(`span.live-dot.${d.online ? "open" : "idle"}`)),
					h("span.dev-name", h("b.ellipsis", d.name, mine ? h("span.chip.small.accent", "this one") : null), h("span.ellipsis", stateText(d))),
					ownerCell(d),
					h("div", accessBadge(d.access)),
					h("div.dev-col-shared", sharedCell(d)),
					icon("chevron_right", "dev-end"));
				table.appendChild(row);
			}
			if (animateIn) stagger([...table.children].slice(1, 24), { step: 24, distance: 8 });
		}
		renderPanel();
	}

	function select(id) {
		selected = id;
		history.replaceState(null, "", id ? `/devices/${encodeURIComponent(id)}` : "/devices");
		for (const row of table.querySelectorAll(".dev-tr[data-id]")) row.classList.toggle("sel", row.dataset.id === id);
		renderPanel();
		if (id && matchMedia("(max-width: 1100px)").matches) requestAnimationFrame(() => panel.scrollIntoView({ behavior: "smooth", block: "nearest" }));
	}

	function renderPanel() {
		clear(panel);
		const d = list.find(x => x.id === selected);
		split.classList.toggle("open", !!d);
		if (!d) return;
		const scopes = Object.entries(d.scopes || {}).filter(([, caps]) => caps?.length);
		panel.append(
			h("div.dev-panel-head",
				h("h3", icon(KIND_ICON[d.kind] || "devices"), h("span.ellipsis", d.name)),
				admin ? h("button.icon-btn.small", { title: "More", "aria-label": `${d.name}: more`, onclick: event => menu(d, event) }, icon("dots_vertical")) : null,
				h("button.icon-btn.small", { title: "Close", onclick: () => select("") }, icon("close"))),
			h("div.subtle", ownerOf(d) ? `Owner ${ownerOf(d)}` : d.member ? `No owner · counts as ${d.member}'s` : "No owner"),
			h("div.subtle", `${stateText(d)}${d.last_ip ? ` · ${d.last_ip}` : ""}${d.last_service ? ` · ${svcTitle(d.last_service)}` : ""}`));
		if (canShare(d)) panel.append(shareBlock(d));
		else panel.append(h("div.dev-panel-label", "Shared with you"), h("div.share-row", h("div.share-who", avatar(d.member), d.member || "?"), accessBadge(d.access)));
		if (admin) {
			panel.append(h("div.dev-panel-label", "Scopes"),
				h("div.device-caps", scopes.length ? scopes.map(([svc, caps]) => h(`span.scope${svc === "core" ? ".core" : ""}`, { title: `${svcTitle(svc)}: ${caps.join(", ")}` }, h("span.scope-svc", svcTitle(svc)), caps.map(c => h(`span.scope-cap${c === "admin" ? ".admin" : ""}`, c)))) : h("span.subtle", "None")),
				h("div.dev-panel-tools", h("button.btn.small.soft", { onclick: () => editScopes(d) }, icon("tune_variant"), "Scopes")));
		}
	}

	function shareBlock(d) {
		const grants = d.grants || [];
		const box = h("div.share-block", h("div.dev-panel-label", "Shared with"));
		const path = `/api/devices/${encodeURIComponent(d.id)}/grants`;
		const apply = async run => {
			try {
				const data = await run();
				d.grants = api.listOf(data, "grants");
				render();
			} catch (error) {
				errorToast(error);
				load();
			}
		};
		for (const g of grants) {
			box.appendChild(h("div.share-row",
				h("div.share-who", avatar(g.user), g.user),
				segmented([{ value: "view", label: "View" }, { value: "control", label: "Control" }], g.level, level => apply(() => api.post(path, { user: g.user, level }))),
				h("button.icon-btn.small", { title: `Stop sharing with ${g.user}`, "aria-label": `Stop sharing with ${g.user}`, onclick: () => apply(() => api.del(`${path}/${encodeURIComponent(g.user)}`)) }, icon("close"))));
		}
		const taken = new Set([d.member, ...grants.map(g => g.user)]);
		const free = users.filter(u => !taken.has(u.name));
		const add = h("button.share-add", { type: "button", disabled: !free.length }, icon("account_plus"), "Share with…");
		add.addEventListener("click", () => {
			const r = add.getBoundingClientRect();
			showMenu([{ header: "Share with" }, ...free.map(u => ({ label: u.name, icon: "account_outline", run: () => apply(() => api.post(path, { user: u.name, level: "view" })) }))], r.left, r.bottom + 4);
		});
		box.appendChild(add);
		return box;
	}

	function menu(d, event) {
		const r = event.currentTarget.getBoundingClientRect();
		showMenu([
			{ header: d.name },
			{ label: "Rename…", icon: "form_textbox", run: async () => {
				const name = await prompt({ title: "Rename the device", label: "Name", value: d.name, icon: "form_textbox", confirmLabel: "Rename" });
				if (name && name !== d.name) patch(d, { name }, "Renamed");
			} },
			{ label: "Scopes…", icon: "tune_variant", run: () => editScopes(d) },
			{ label: "Owner…", icon: "account_outline", children: [{ label: "No owner", checked: !d.owner, run: () => patch(d, { owner: "" }, "Saved") },
				...users.map(u => ({ label: u.name, checked: d.owner === u.name, run: () => patch(d, { owner: u.name }, "Saved") }))] },
			{ label: d.mac ? "MAC address…" : "Add a MAC address…", icon: "lan", run: async () => {
				const mac = await prompt({ title: "MAC address", label: "aa:bb:cc:dd:ee:ff", value: d.mac || "", icon: "lan", hint: "For waking it on the LAN.", confirmLabel: "Save" });
				if (mac !== null) patch(d, { mac }, "Saved");
			} },
			{ separator: true },
			{ label: "Rotate the token…", icon: "key_variant", run: () => rotate(d) },
			{ label: "Revoke…", icon: "link_variant_off", danger: true, run: () => revoke(d) }
		], r.right - 220, r.bottom + 4, { keyboard: event.detail === 0 });
	}

	async function patch(d, data, message) {
		try {
			await api.patch(`/api/devices/${encodeURIComponent(d.id)}`, data);
			toast(message || "Saved", { icon: "check", tone: "good", timeout: 1400 });
			load();
		} catch (error) {
			errorToast(error);
		}
	}

	// per service its caps as toggles; core's own read/admin at the end
	function scopesEditor(initial = {}) {
		const value = {};
		for (const [k, v] of Object.entries(initial)) value[k] = [...(v || [])];
		const servicesWithCaps = state.services.filter(s => s.auth === "core" || s.caps?.length);
		const blocks = [...servicesWithCaps.map(s => ({ name: s.name, title: s.title || s.name, icon: serviceIcon(s), caps: (s.caps || []).map(c => ({ cap: c, label: c })) })), { name: "core", title: "Core", icon: "server", caps: CORE_CAPS }];
		// scopes for services that are gone stay as they are
		for (const k of Object.keys(value)) if (!blocks.some(b => b.name === k)) blocks.push({ name: k, title: k, icon: "help_circle_outline", caps: value[k].map(c => ({ cap: c, label: c })) });
		const el = h("div.scope-editor", blocks.map(b => h("div.scope-block",
			h("div.scope-head", icon(b.icon), h("strong", b.title), h("span.subtle", b.name)),
			b.caps.length ? h("div.scope-caps", b.caps.map(c => {
				const on = (value[b.name] || []).includes(c.cap);
				const t = toggle(on, next => {
					const caps = new Set(value[b.name] || []);
					if (next) caps.add(c.cap);
					else caps.delete(c.cap);
					value[b.name] = [...caps];
				});
				t.setAttribute("aria-label", `${b.title}: ${c.label}`);
				return h(`label.scope-cap-row${c.cap === "admin" ? ".admin" : ""}`, h("div", h("div.scope-cap-name", c.label), c.hint ? h("div.form-hint", c.hint) : null), t);
			})) : h("div.form-hint", "This service declares no caps."))));
		el.value = () => {
			const out = {};
			for (const [k, v] of Object.entries(value)) if (v.length) out[k] = v;
			return out;
		};
		return el;
	}

	function editScopes(d) {
		const editor = scopesEditor(d.scopes);
		openDialog({
			title: `What ${d.name} may do`,
			subtitle: "Per service, the caps of its token",
			icon: "tune_variant",
			body: editor,
			wide: true,
			actions: [
				{ label: "Cancel", ghost: true },
				{ label: "Save", primary: true, run: async () => {
					const scopes = editor.value();
					const becomesAdmin = Object.values(scopes).some(c => c.includes("admin")) && !Object.values(d.scopes || {}).some(c => c.includes("admin"));
					if (becomesAdmin && !(await confirm({ title: `Give ${d.name} admin?`, body: "An admin token may change settings, devices and users. Only your own PC should hold one.", confirmLabel: "Yes, admin", danger: true, icon: "shield_account_outline" }))) return false;
					await api.patch(`/api/devices/${encodeURIComponent(d.id)}`, { scopes });
					toast("Scopes saved", { icon: "check", tone: "good", timeout: 1400 });
					load();
				} }
			]
		});
	}

	async function rotate(d) {
		const ok = await confirm({ title: `New token for ${d.name}?`, body: "The old token dies at once – the device has to get the new one before it can talk again.", confirmLabel: "Rotate", danger: true, icon: "key_variant" });
		if (!ok) return;
		try {
			const made = await api.post(`/api/devices/${encodeURIComponent(d.id)}/rotate`, {});
			showToken({ ...d, ...(made.device || {}) }, made.token, "New token");
			load();
		} catch (error) {
			errorToast(error);
		}
	}

	async function revoke(d) {
		const mine = state.me?.device?.id === d.id;
		const text = `Its token stops working at once, for every service.${d.online ? " It is online right now." : ""}`;
		const run = () => api.del(`/api/devices/${encodeURIComponent(d.id)}`);
		let ok;
		if (mine) {
			ok = await critical({ title: `Revoke ${d.name}?`, body: `${text} This is the device you use right now.`, confirmLabel: "Revoke", icon: "link_variant_off", run });
		} else {
			ok = await confirm({ title: `Revoke ${d.name}?`, body: text, confirmLabel: "Revoke", danger: true, icon: "link_variant_off" });
			if (ok) {
				try {
					await run();
				} catch (error) {
					errorToast(error);
					return;
				}
			}
		}
		if (!ok) return;
		toast(`${d.name} revoked`, { icon: "link_variant_off" });
		load();
	}

	addBtn?.addEventListener("click", async () => {
		if (!state.services.length) await refreshServices();
		const name = h("input", { placeholder: "e.g. phone", autocomplete: "off", spellcheck: false });
		let kind = "phone";
		const kinds = segmented(["pc", "laptop", "phone", "other"].map(k => ({ value: k, label: KIND_LABEL[k], icon: KIND_ICON[k] })), kind, v => (kind = v));
		const mac = h("input", { placeholder: "aa:bb:cc:dd:ee:ff (optional)", autocomplete: "off", spellcheck: false });
		const nas = state.services.find(s => s.name === "nas");
		const editor = scopesEditor({ ...(nas ? { nas: (nas.user_caps || ["files"]).slice() } : {}), core: ["read"] });
		const body = h("div.form",
			h("p.dialog-intro", "It gets a token for the pshell services. The token is shown once – put it into the device right away."),
			h("label.form-row", h("span", "Name"), h("div.field", name)),
			h("div.form-row", h("span.form-label", "Kind"), kinds),
			h("div.form-row", h("span.form-label", "Scopes"), editor),
			h("label.form-row", h("span", "MAC address"), h("div.field", mac)));
		openDialog({
			title: "New device",
			icon: "devices",
			body,
			wide: true,
			actions: [
				{ label: "Cancel", ghost: true },
				{ label: "Make the token", primary: true, icon: "key_outline", run: async () => {
					if (!name.value.trim()) {
						shake(name.parentElement);
						name.focus();
						return false;
					}
					const scopes = editor.value();
					if (Object.values(scopes).some(c => c.includes("admin")) && !(await confirm({ title: "An admin device?", body: "It may change settings, devices and users. Only your own PC should be one.", confirmLabel: "Yes, admin", danger: true, icon: "shield_account_outline" }))) return false;
					const made = await api.post("/api/devices", { name: name.value.trim(), kind, scopes, mac: mac.value.trim() || undefined });
					setTimeout(() => showToken(made.device || { name: name.value.trim(), kind }, made.token, "Device added"), 120);
					load();
				} }
			]
		});
	});

	// the token, once: text, copy, QR (core url, id and token for the apps)
	async function showToken(device, token, heading) {
		const { qrSvg } = await import("../../vendor/qrcode.js");
		const payload = JSON.stringify({ core: location.origin, id: device.id, name: device.name, token });
		const copy = h("button.btn.small.soft", { type: "button" }, icon("content_copy"), "Copy");
		copy.addEventListener("click", () => copyText(token).then(() => {
			copy.replaceChildren(icon("check"), "Copied");
			animate(copy, [{ transform: "scale(0.92)" }, { transform: "none" }], { duration: 420, easing: EASE.spring, fill: "none" });
			setTimeout(() => copy.replaceChildren(icon("content_copy"), "Copy"), 1800);
		}));
		const body = h("div.token-box",
			h("div.token-warn", icon("alert_outline"), h("div", "Shown only now. Whoever has it can do what the device may do.")),
			h("div.token-line", h("div.token", { tabindex: 0 }, token), copy),
			h("div.qr-wrap", h("div.qr", { html: qrSvg(payload) }), h("div.form-hint", "The QR holds the core address, the device id and the token – the phone app reads it.")),
			device.id ? h("div.form-hint", { style: { textAlign: "center" } }, `Device id ${device.id}`) : null);
		openDialog({
			title: `${heading}: ${device.name || "device"}`,
			icon: "key_outline",
			tone: "var(--warning)",
			body,
			dismissable: false,
			actions: [{ label: "I have it", primary: true }]
		});
	}

	const offs = [api.on("device", () => load()), api.on("grants", () => load()), onStore("services", () => list.length && render())];
	load(true);
	const timer = setInterval(() => document.visibilityState === "visible" && load(), 60000);
	return { el: root, title: "Devices", icon: "devices", refresh: load, update: next => select(next.parts[0] || ""), unmount: () => {
		offs.forEach(o => o());
		clearInterval(timer);
	} };
}
