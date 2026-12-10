// Security: your password and two-step sign-in, the users (admins), and the
// security log with filters.
import { h, icon, clear, when, plural, fullDate, dayLabel, toDate, debounce } from "../util.js";
import * as api from "../api.js";
import { state, isAdmin, myName, user, refreshMe, setting } from "../store.js";
import { stagger, animate, EASE } from "../motion.js";
import { toast, errorToast, openDialog, formDialog, confirm, segmented, shake, showMenu } from "../ui.js";
import { critical } from "../confirm.js";
import { LOG_KINDS, logKind, detailText, KIND_LABEL } from "./common.js";
import { avatar } from "./devices.js";

const timeFmt = new Intl.DateTimeFormat("en-GB", { hour: "2-digit", minute: "2-digit" });

export default function security(route, app) {
	const admin = isAdmin();
	let deviceNames = {};
	const body = h("div.settings-body");
	const root = h("div.page-scroll", h("div.page.narrow",
		h("div.page-head", h("div", h("h1", "Security"), h("div.subtle", "Your sign-in, the people who may sign in, and what happened."))),
		body));

	function group(id, title, iconName, sub, ...cards) {
		return h("section.set-group", { dataset: { section: id } },
			h("div.set-group-head", h("div.set-icon", icon(iconName)), h("div.set-group-titles", h("h2", title), sub ? h("div.subtle", sub) : null)),
			...cards);
	}

	// ── you ──────────────────────────────────────────────────────────────
	function youGroup() {
		const u = user();
		if (!u) return group("you", "You", "account_circle", "Signed in with a device token – nothing to change here.");
		const totp = !!u.totp;
		const required = setting("totp_required", false);
		return group("you", "You", "account_circle", "",
			h("div.set-card",
				h("div.set-row", h("div.row-icon.avatar-icon", u.name.slice(0, 1).toUpperCase()), h("div.set-text", h("div.set-title", u.name, u.role === "admin" ? h("span.chip.small.warn", "admin") : h("span.chip.small", "user")), h("div.set-hint", u.created ? `since ${when(u.created)}` : "One sign-in for every pshell service here"))),
				h("div.set-row", h("div.set-text", h("div.set-title", "Password"), h("div.set-hint", "At least 8 characters; your other sessions stay signed in")), h("div.set-control", h("button.btn.small", { onclick: changePassword }, icon("key_outline"), "Change…"))),
				h(`div.set-row${required && !totp ? ".critical" : ""}`,
					h("div.set-text", h("div.set-title", "Two-step sign-in", totp ? h("span.chip.small.good", icon("check"), "On") : h("span.chip.small", "Off")), h("div.set-hint", required && !totp ? "Required here – set it up now" : "A six-digit code from an authenticator app at every sign-in")),
					h("div.set-control", totp
						? h("button.btn.small.danger", { onclick: totpOff }, "Turn off…")
						: h("button.btn.small.primary", { onclick: totpSetup }, icon("shield_key_outline"), "Set up…")))));
	}

	async function changePassword() {
		const v = await formDialog({
			title: "Change your password",
			icon: "key_outline",
			fields: [
				{ key: "old", label: "Your password now", type: "password" },
				{ key: "new", label: "New password", type: "password", hint: "At least 8 characters" },
				{ key: "again", label: "Once more", type: "password" }
			],
			confirmLabel: "Change"
		});
		if (!v) return;
		if ((v.new || "").length < 8) return toast("The new one needs at least 8 characters", { tone: "bad", icon: "alert_circle_outline" });
		if (v.new !== v.again) return toast("The two do not match", { tone: "bad", icon: "alert_circle_outline" });
		try {
			await api.post("/api/auth/password", { old: v.old, new: v.new });
			toast("Password changed", { icon: "key_outline", tone: "good" });
			loadLog();
		} catch (error) {
			errorToast(error);
		}
	}

	async function totpSetup() {
		let data;
		try {
			data = await api.post("/api/auth/totp/start", {});
		} catch (error) {
			errorToast(error);
			return;
		}
		let svg = data.svg;
		if (!svg && data.uri) svg = (await import("../../vendor/qrcode.js")).qrSvg(data.uri);
		const code = h("input.code-input", { inputmode: "numeric", maxlength: 6, placeholder: "123456", autocomplete: "one-time-code", "aria-label": "The code" });
		const body = h("div.form",
			h("p.dialog-intro", "Scan it with an authenticator app (Aegis, 2FAS, Google Authenticator …), then type the code it shows."),
			h("div.totp-qr", { html: svg || "" }),
			h("div.secret", { title: "Or type this into the app" }, (data.secret || "").replace(/(.{4})/g, "$1 ").trim()),
			h("label.form-row", h("span", "The code"), h("div.field", code)));
		const dialog = openDialog({
			title: "Two-step sign-in",
			icon: "shield_key_outline",
			body,
			actions: [
				{ label: "Cancel", ghost: true },
				{ label: "Turn on", primary: true, run: async () => {
					try {
						await api.post("/api/auth/totp/finish", { code: code.value.trim() });
					} catch (error) {
						shake(code.parentElement);
						code.select();
						toast(error.message || "That code did not fit", { tone: "bad", icon: "alert_circle_outline" });
						return false;
					}
					toast("Two-step sign-in is on", { icon: "shield_check_outline", tone: "good" });
					await refreshMe();
					rebuild();
				} }
			]
		});
		code.addEventListener("input", () => {
			code.value = code.value.replace(/\D/g, "").slice(0, 6);
			if (code.value.length === 6) dialog.buttons[1].click();
		});
	}

	async function totpOff() {
		const ok = await critical({
			title: "Turn two-step sign-in off?",
			body: setting("totp_required", false) ? "It is required here – you will be asked to set it up again at the next sign-in." : "Signing in then needs only the password.",
			confirmLabel: "Turn off",
			icon: "shield_outline",
			run: () => api.post("/api/auth/totp/off", {}),
			success: "Two-step sign-in is off"
		});
		if (!ok) return;
		await refreshMe();
		rebuild();
	}

	// ── users ────────────────────────────────────────────────────────────
	function usersGroup() {
		const listEl = h("div.user-table");
		const add = h("button.btn.small.primary", icon("account_plus"), "Add");
		let users = [];
		const load = async () => {
			try {
				const [data, devs] = await Promise.all([api.get("/api/users"), api.get("/api/devices").catch(() => null)]);
				users = api.listOf(data, "users");
				const devices = devs ? api.listOf(devs, "devices") : [];
				deviceNames = Object.fromEntries(devices.map(d => [d.id, d.name]));
				const admins = users.filter(u => u.role === "admin").length;
				clear(listEl).appendChild(h("div.user-tr.head", h("span"), h("span", "Name"), h("span", "Role"), h("span", "Two-factor"), h("span", "Devices"), h("span")));
				for (const u of users) {
					const me = u.name === myName();
					const lastAdmin = u.role === "admin" && admins <= 1;
					const owned = devices.filter(d => d.member === u.name).length;
					const shared = devices.filter(d => (d.grants || []).some(g => g.user === u.name)).length;
					const more = h("button.icon-btn.small", { title: "More", "aria-label": `${u.name}: more` }, icon("dots_vertical"));
					more.addEventListener("click", event => {
						const r = more.getBoundingClientRect();
						showMenu([
							{ header: u.name },
							u.role === "admin"
								? { label: "Make user", icon: "account_outline", enabled: !lastAdmin, hint: lastAdmin ? "The last admin" : "", run: () => setRole(u, "user", me) }
								: { label: "Make admin…", icon: "shield_account_outline", run: () => setRole(u, "admin", me) },
							{ label: "New password…", icon: "key_outline", run: () => resetPassword(u) },
							{ label: "Two-step off…", icon: "shield_outline", shown: !!u.totp && !me, run: () => totpOffFor(u) },
							{ separator: true },
							{ label: "Remove…", icon: "delete_outline", danger: true, enabled: !lastAdmin && !me, run: () => removeUser(u) }
						], r.right - 220, r.bottom + 4, { keyboard: event.detail === 0 });
					});
					listEl.appendChild(h("div.user-tr",
						avatar(u.name),
						h("div.ellipsis", h("b", u.name), me ? h("span.chip.small.accent", "you") : null),
						h("div", h(`span.chip.small${u.role === "admin" ? ".accent" : ""}`, u.role === "admin" ? "Admin" : "User")),
						h(`span.user-totp.${u.totp ? "on" : "off"}`, u.totp ? "On" : "Off"),
						h("span.subtle", shared ? `${owned} · ${shared} shared` : String(owned)),
						h("div.user-tools",
							me ? null : h("button.btn.small.soft", { onclick: () => readData(u.name) }, icon("eye_outline"), "Read data"),
							more)));
				}
				stagger([...listEl.children].slice(1), { step: 30, distance: 8 });
			} catch (error) {
				clear(listEl).appendChild(h("div.set-row", h("div.subtle", error.message)));
			}
		};
		const setRole = async (u, next, me) => {
			if (next === "admin" && !(await confirm({ title: `Make ${u.name} an admin?`, body: "Admins change every setting, device and user – of every pshell service.", confirmLabel: "Make admin", danger: true, icon: "shield_account_outline" }))) return;
			try {
				await api.patch(`/api/users/${encodeURIComponent(u.name)}`, { role: next });
				toast("Saved", { icon: "check", timeout: 1200 });
				if (me) await refreshMe();
			} catch (error) {
				errorToast(error);
			}
			load();
		};
		const resetPassword = async u => {
			const v = await formDialog({ title: `New password for ${u.name}`, icon: "key_outline", fields: [{ key: "password", label: "New password", type: "password", hint: "At least 8 characters – tell it to them in person" }], confirmLabel: "Set it" });
			if (!v) return;
			if ((v.password || "").length < 8) return toast("At least 8 characters", { tone: "bad", icon: "alert_circle_outline" });
			try {
				await api.patch(`/api/users/${encodeURIComponent(u.name)}`, { password: v.password });
				toast(`New password for ${u.name}`, { icon: "key_outline", tone: "good" });
			} catch (error) {
				errorToast(error);
			}
		};
		const totpOffFor = async u => {
			const ok = await critical({
				title: `Turn off two-step sign-in for ${u.name}?`,
				body: "For when their phone is gone: they sign in with the password only and set it up again.",
				confirmLabel: "Turn off",
				icon: "shield_outline",
				run: () => api.post("/api/auth/totp/off", { name: u.name }),
				success: `Two-step sign-in off for ${u.name}`
			});
			if (ok) load();
		};
		const removeUser = async u => {
			const ok = await critical({
				title: `Remove ${u.name}?`,
				body: "Their sessions end at once, everywhere. Devices they added stay.",
				confirmLabel: "Remove",
				icon: "account_outline",
				run: () => api.del(`/api/users/${encodeURIComponent(u.name)}`),
				success: `${u.name} removed`
			});
			if (ok) load();
		};
		add.addEventListener("click", async () => {
			const v = await formDialog({ title: "Add a user", icon: "account_plus", fields: [
				{ key: "name", label: "Name", type: "text", hint: "Letters, digits, . _ -" },
				{ key: "password", label: "Password", type: "password", hint: "At least 8 characters" },
				{ key: "role", label: "Role", type: "choice", default: "user", choices: [{ value: "user", label: "User" }, { value: "admin", label: "Admin" }] }
			], confirmLabel: "Add" });
			if (!v) return;
			if (!v.name?.trim() || (v.password || "").length < 8) return toast("A name and a password of 8 characters", { tone: "bad", icon: "alert_circle_outline" });
			try {
				await api.post("/api/users", { name: v.name.trim(), password: v.password, role: v.role });
				toast(`${v.name.trim()} added`, { icon: "account_plus", tone: "good" });
				load();
			} catch (error) {
				errorToast(error);
			}
		});
		load();
		return group("users", "Users", "account_multiple_outline", "", h("div.group-tools", add), listEl);
	}

	// ── an admin reads a member's data: read only, every view logged ──────
	const AREA_LABEL = { reminders: "Reminders", watches: "Watches", games: "Game wishes", expenses: "Expenses", reader: "Reader", vault: "Vault",
		sessions: "Sessions", devices: "Devices", peers: "Phone links", canvas_scenes: "Canvas scenes", login_history: "Sign-ins" };
	const AREA_ICON = { reminders: "bell_outline", watches: "eye_outline", games: "gamepad_variant_outline", expenses: "currency_eur", reader: "book_open_variant",
		vault: "shield_lock_outline", sessions: "account_switch_outline", devices: "devices", peers: "cellphone_link", canvas_scenes: "view_dashboard_outline", login_history: "login" };
	const FIRST = ["reminders"];
	const AFTER = ["expenses", "sessions", "devices"];
	const COL_ICON = { notes: "note_outline", todos: "checkbox_marked_outline", calendar: "calendar_month", events: "calendar_month", contacts: "account_box_outline", progress: "play_circle_outline", chats: "chat_outline", words: "translate", qtrack: "timer_outline", streams: "television", games: "gamepad_variant_outline" };
	const label = text => String(text).replace(/[_-]+/g, " ").replace(/^./, c => c.toUpperCase());

	async function readData(name) {
		const chips = h("div.read-chips");
		const listBox = h("div.read-list");
		const counts = {};
		let current = "";
		let reads = [];
		let collections = [];
		let more = false;
		const body = h("div.read-view",
			h("div.admin-bar", icon("eye_outline"), "Admin read · read only · every view is logged"),
			chips, listBox);
		openDialog({ title: `${name}'s data`, icon: "eye_outline", tone: "var(--warning)", body, wide: true, actions: [{ label: "Close", ghost: true }] });

		const chipFor = (key, text, iconName) => h(`button.chip${key === current ? ".on" : ""}`, { type: "button", onclick: () => show(key) },
			iconName ? icon(iconName) : null, counts[key] !== undefined ? `${text} · ${counts[key]}` : text);
		function renderChips() {
			const shownReads = reads.filter(a => a !== "sync");
			const main = [...FIRST.filter(a => shownReads.includes(a)).map(a => [a, AREA_LABEL[a], AREA_ICON[a]]),
				...collections.map(c => [`sync:${c}`, label(c), COL_ICON[c] || "database_outline"]),
				...AFTER.filter(a => shownReads.includes(a)).map(a => [a, AREA_LABEL[a], AREA_ICON[a]])];
			const rest = shownReads.filter(a => !FIRST.includes(a) && !AFTER.includes(a)).map(a => [a, AREA_LABEL[a] || label(a), AREA_ICON[a] || "database_outline"]);
			const open = more || rest.some(([k]) => k === current);
			clear(chips).append(...main.map(c => chipFor(...c)), ...(open ? rest.map(c => chipFor(...c)) : [h("button.chip", { type: "button", onclick: () => { more = true; renderChips(); } }, "More…")]));
		}

		async function show(key) {
			current = key;
			renderChips();
			clear(listBox).appendChild(h("div.skeleton", { style: { height: "120px", borderRadius: "16px" } }));
			const [area, col] = key.startsWith("sync:") ? ["sync", key.slice(5)] : [key, ""];
			try {
				const data = await api.get(`/api/admin/users/${encodeURIComponent(name)}/${area}`, col ? { col } : undefined);
				const rows = recordsOf(data, area);
				counts[key] = rows.length;
				renderChips();
				clear(listBox);
				if (!rows.length) listBox.appendChild(h("div.empty", icon(AREA_ICON[area] || COL_ICON[col] || "database_outline"), h("h3", "Nothing here")));
				for (const row of rows.slice(0, 300)) {
					const item = describe(row, area);
					listBox.appendChild(h("div.read-row", icon(item.icon || AREA_ICON[area] || COL_ICON[col] || "circle_small", item.tone ? `tone-${item.tone}` : ""),
						h("div.read-text", h("div.ellipsis", item.title), item.sub ? h("div.subtle.ellipsis", item.sub) : null)));
				}
			} catch (error) {
				clear(listBox).appendChild(h("div.empty", icon("alert_circle_outline"), h("h3", "Could not read it"), h("p", error.message)));
			}
		}

		try {
			const areas = await api.get("/api/admin/areas");
			reads = areas.reads || [];
			if (reads.includes("sync")) {
				const data = await api.get(`/api/admin/users/${encodeURIComponent(name)}/sync`);
				const seen = {};
				for (const c of data.collections || []) {
					if (c.scope !== "user" || c.col === "vault") continue;
					seen[c.col] = (seen[c.col] || 0) + (c.count || 0);
				}
				collections = Object.keys(seen).sort();
				for (const c of collections) counts[`sync:${c}`] = seen[c];
			}
		} catch (error) {
			clear(listBox).appendChild(h("div.empty", icon("alert_circle_outline"), h("h3", "Could not read it"), h("p", error.message)));
			return;
		}
		show(reads.includes("reminders") ? "reminders" : collections.length ? `sync:${collections[0]}` : reads[0]);
	}

	// the list in an admin read's answer: the first array (expenses: all of theirs)
	function recordsOf(data, area) {
		if (area === "sync") return (data.records || []).filter(r => !r.deleted && !r.fields?._deleted);
		if (area === "vault") return (data.vault?.devices || []);
		if (area === "expenses") {
			const groups = data.groups || [];
			const items = groups.flatMap(g => (g.items || []).map(i => ({ ...i, _kind: g.name })));
			return items.length ? items : groups;
		}
		const list = Object.entries(data).find(([k, v]) => k !== "levels" && Array.isArray(v));
		return list ? list[1] : [];
	}

	const TITLE_KEYS = ["title", "name", "text", "summary", "subject", "label", "word", "browser", "agent", "url", "page", "col", "id"];
	const TIME_KEYS = ["at", "start", "due", "when", "date", "last_seen", "updated", "created"];
	const SUB_KEYS = ["level", "kind", "state", "list", "status", "amount", "currency", "ip", "trigger", "where", "place", "_kind"];
	function describe(row, area) {
		if (row === null || typeof row !== "object") return { title: String(row) };
		const f = area === "sync" ? { ...row.fields, updated: row.updated ?? row.fields?.updated } : row;
		let title = "";
		for (const k of TITLE_KEYS) {
			const v = f[k];
			if (typeof v === "string" && v.trim()) {
				title = v.trim().split("\n")[0];
				break;
			}
			if (typeof v === "number" && k !== "id") {
				title = String(v);
				break;
			}
		}
		if (!title) title = row.id || "–";
		if (area === "login_history" && f.kind) title = `${logKind(f.kind).label}${f.who ? ` · ${f.who}` : ""}`;
		const bits = [];
		const time = TIME_KEYS.map(k => f[k]).find(v => typeof v === "number" && v > 1e8 || (typeof v === "string" && /^\d{4}-\d\d-\d\d/.test(v)));
		if (time !== undefined) bits.push(when(time));
		for (const k of SUB_KEYS) {
			const v = f[k];
			if (area === "login_history" && k === "kind") continue;
			if (area === "devices" && k === "kind") {
				bits.push(KIND_LABEL[v] || label(v));
				continue;
			}
			if ((typeof v === "string" && v && v.length < 40 && v !== title) || (typeof v === "number" && k !== "at")) bits.push(typeof v === "string" ? label(v) : String(v));
			if (bits.length >= 3) break;
		}
		const important = /important|fullscreen|urgent/i.test(String(f.level || ""));
		return { title, sub: bits.join(" · "), icon: area === "reminders" && important ? "bell_ring_outline" : "", tone: important ? "warn" : "" };
	}

	// ── the log ──────────────────────────────────────────────────────────
	const logEl = h("div.timeline.log-list");
	let kind = route.query.kind || "";
	let who = "";
	let limit = 100;
	let entries = [];
	const KIND_GROUPS = [
		{ value: "", label: "All" },
		{ value: "sign-in", label: "Sign-ins", kinds: ["login", "login_failed", "locked", "logout", "confirm"] },
		{ value: "devices", label: "Devices", kinds: ["device_added", "device_revoked", "token_rotated", "device_token", "device_changed", "device_granted", "device_ungranted"] },
		{ value: "admin_read", label: "Admin reads", kinds: ["admin_read"] },
		{ value: "account", label: "Accounts", kinds: ["password_changed", "totp_on", "totp_off", "user_added", "user_removed"] },
		{ value: "system", label: "System", kinds: ["container_action", "pressure", "service_down", "service_up"] }
	];
	// entries that read as a sentence: "lu read ev's reminders", "lu shared windows with ev · control"
	const AREA_WORDS = { calendar_backup: "the calendar backup", login_history: "sign-ins", canvas_scenes: "canvas scenes", peers: "phone links", games: "game wishes" };
	function sentence(e) {
		let d = e.detail;
		if (typeof d === "string" && /^\s*\{/.test(d)) {
			try {
				d = JSON.parse(d);
			} catch (error) {
				d = null;
			}
		}
		if (!d || typeof d !== "object") return "";
		const device = d.id ? deviceNames[d.id] || d.id : "";
		if (e.kind === "admin_read") {
			const what = d.area === "sync" && d.col ? d.col : AREA_WORDS[d.area] || String(d.area || "").replace(/_/g, " ");
			if (d.area === "calendar_backup") return `${e.who} downloaded ${what}`;
			return d.user ? `${e.who} read ${d.user}'s ${what}` : `${e.who} read ${what}`;
		}
		if (e.kind === "device_granted") return `${e.who} shared ${device} with ${d.user} · ${d.level}`;
		if (e.kind === "device_ungranted") return `${e.who} stopped sharing ${device} with ${d.user}`;
		return "";
	}
	const kindBtn = h("button.btn.small", { type: "button" }, icon("filter_variant"), h("span", "Every kind"));
	const exact = () => (kind && !KIND_GROUPS.some(g => g.value === kind) ? kind : "");
	const group0 = () => KIND_GROUPS.find(g => g.value === kind) || (exact() ? null : KIND_GROUPS[0]);
	const seg = segmented(KIND_GROUPS.map(g => ({ value: g.value, label: g.label })), group0()?.value ?? "", v => {
		kind = v;
		kindBtn.lastChild.textContent = "Every kind";
		loadLog();
	});
	kindBtn.addEventListener("click", () => {
		const r = kindBtn.getBoundingClientRect();
		showMenu([{ header: "One kind" }, { label: "Every kind", icon: "filter_outline", checked: !exact(), run: () => pickKind("") }, { separator: true },
			...Object.keys(LOG_KINDS).map(k => ({ label: logKind(k).label, icon: logKind(k).icon, checked: kind === k, run: () => pickKind(k) }))], r.left, r.bottom + 4);
	});
	const pickKind = k => {
		kind = k;
		seg.select(k ? "__none" : "");
		kindBtn.lastChild.textContent = k ? logKind(k).label : "Every kind";
		loadLog();
	};
	const whoInput = h("input", { type: "search", placeholder: "Name or address", "aria-label": "Filter by name or address", spellcheck: false });
	whoInput.addEventListener("input", debounce(() => {
		who = whoInput.value.trim().toLowerCase();
		renderLog();
	}, 200));
	const more = h("button.btn.small.ghost", icon("chevron_down"), "Older");
	more.addEventListener("click", () => {
		limit += 200;
		loadLog();
	});

	async function loadLog() {
		logEl.classList.add("loading");
		try {
			const g = KIND_GROUPS.find(x => x.value === kind && x.kinds);
			// a group of kinds is filtered here; one kind asks the server
			const [data, devs] = await Promise.all([api.get("/api/log", { kind: g ? undefined : kind || undefined, limit: g ? limit * 3 : limit }),
				Object.keys(deviceNames).length ? null : api.get("/api/devices").catch(() => null)]);
			if (devs) deviceNames = Object.fromEntries(api.listOf(devs, "devices").map(d => [d.id, d.name]));
			entries = api.listOf(data, "log", "entries");
			if (g) entries = entries.filter(e => g.kinds.includes(e.kind)).slice(0, limit);
			renderLog(true);
		} catch (error) {
			clear(logEl).appendChild(h("div.empty", icon("shield_outline"), h("h3", "No log"), h("p", error.status === 403 ? "Only admins read the security log." : error.message)));
		} finally {
			logEl.classList.remove("loading");
		}
	}

	function renderLog(animateIn) {
		clear(logEl);
		const shown = entries.filter(e => !who || [e.who, e.ip, detailText(e.detail)].some(x => String(x || "").toLowerCase().includes(who)));
		if (!shown.length) {
			logEl.appendChild(h("div.empty", icon("shield_check_outline"), h("h3", "Nothing here"), h("p", who || kind ? "Nothing matches the filter." : "Nothing happened yet.")));
			more.hidden = true;
			return;
		}
		let day = "";
		for (const e of shown) {
			const d = toDate(e.at);
			const label = dayLabel(d);
			if (label !== day) {
				day = label;
				logEl.appendChild(h("div.day-head", label));
			}
			const k = logKind(e.kind);
			logEl.appendChild(h(`div.event-row${k.tone ? "." + k.tone : ""}`, { title: fullDate(d) },
				h("span.event-time", d ? timeFmt.format(d) : ""),
				h("span.event-dot", icon(k.icon)),
				h("div.event-main",
					h("div.ellipsis", h("strong", k.label), e.who ? ` · ${e.who}` : ""),
					h("div.subtle.ellipsis", [sentence(e) || detailText(e.detail), e.ip].filter(Boolean).join(" · ") || " "))));
		}
		more.hidden = entries.length < limit;
		if (animateIn) stagger([...logEl.querySelectorAll(".event-row")].slice(0, 24), { step: 14, distance: 6 });
	}

	function logGroup() {
		return group("log", "Security log", "shield_search", "Sign-ins, devices, accounts and the guard – kept 90 days.",
			h("div.log-filters", seg, kindBtn, h("label.filter-box", icon("magnify"), whoInput)),
			logEl,
			h("div.load-more", more));
	}

	function rebuild() {
		clear(body);
		body.append(...[youGroup(), admin ? usersGroup() : null, logGroup()].filter(Boolean));
		stagger(body.children, { step: 60, distance: 12 });
	}

	rebuild();
	loadLog();
	if (route.query.log) setTimeout(() => body.querySelector('[data-section="log"]')?.scrollIntoView({ behavior: "smooth", block: "start" }), 350);
	if (route.query.totp && user() && !user().totp) setTimeout(totpSetup, 400);
	const later = debounce(loadLog, 600);
	const offs = ["login", "login_failed", "locked", "device", "grants", "pressure", "service"].map(t => api.on(t, later));
	return { el: root, title: "Security", icon: "shield_lock_outline", refresh: loadLog, unmount: () => offs.forEach(o => o()), update: next => {
		if (next.query.log) body.querySelector('[data-section="log"]')?.scrollIntoView({ behavior: "smooth", block: "start" });
		if (next.query.totp && user() && !user().totp) totpSetup();
	} };
}
