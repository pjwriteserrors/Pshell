// Bitwarden's logins in the page (background/vault.js, docs/bitwarden.md):
//
// - a login field (password, or the user name before it, also a lone user
//   name of a two-step login) with the focus asks the shell for the entries
//   of this page; they show in a small list under the field. Locked, the list
//   offers to unlock. A pick fills user name and password, nothing is sent.
// - the star of an entry makes it the default of this site: the shell fills
//   it in as soon as such a page loads (top frame only).
// - the page never sees the list; it lives in a closed shadow root. A fill
//   only lands while the frame still has the origin the shell matched.

(() => {
	let config = { on: false, autofill: true };

	browser.storage.local.get("vault").then(kept => {
		if (kept.vault) config = kept.vault;
		if (config.on) start();
	});
	browser.storage.onChanged.addListener((changes, area) => {
		if (area !== "local" || !changes.vault) return;
		const was = config.on;
		config = changes.vault.newValue || config;
		if (config.on && !was) start();
		if (!config.on) removeMenu();
	});

	// ── which fields are a login ───────────────────────────────────────────
	const USER = /user|login|e-?mail|benutzer|anmelde|account|konto|kennung|nutzer|identifier|nickname|kundennummer|customer/i;
	const NOT_USER = /search|suche|query|captcha|coupon|gutschein|code|otp|newsletter/i;
	const SIGNUP = /regist|sign.?up|create.?(an.?)?account|konto.?(erstellen|anlegen)|account.?erstellen/i;

	function visible(field) {
		const box = field.getBoundingClientRect();
		if (box.width < 20 || box.height < 10) return false;
		const style = getComputedStyle(field);
		return style.visibility !== "hidden" && style.display !== "none" && Number(style.opacity) > 0.05;
	}

	function usable(field) {
		return field instanceof HTMLInputElement && !field.disabled && !field.readOnly && visible(field);
	}

	function words(field) {
		const label = field.labels && field.labels[0] ? field.labels[0].textContent : "";
		return `${field.name} ${field.id} ${field.placeholder} ${field.getAttribute("aria-label") || ""} ${label}`;
	}

	function isPassword(field) {
		return usable(field) && field.type === "password" && field.autocomplete !== "new-password" && !/one-time-code/.test(field.autocomplete);
	}

	function isUser(field) {
		if (!usable(field) || !/^(text|email|tel|)$/.test(field.type)) return false;
		const auto = String(field.autocomplete || "").toLowerCase();
		if (/(^|\s)(username|email)$/.test(auto)) return true;
		if (auto === "one-time-code" || auto === "off" && !USER.test(words(field))) return false;
		const text = words(field);
		return USER.test(text) && !NOT_USER.test(text);
	}

	// the login a field belongs to: { scope, user, password } or null
	function loginOf(field) {
		const scope = field.form || field.closest("[role=dialog], [role=main], main, section, div") || document;
		const inputs = [...scope.querySelectorAll("input")];
		const passwords = inputs.filter(isPassword);
		// two new passwords, or a sign-up: not a login
		if (passwords.length > 1 || inputs.some(each => each.autocomplete === "new-password")) return null;
		if (field.form && SIGNUP.test(`${field.form.action || ""} ${field.form.id} ${field.form.className}`)) return null;
		const password = passwords[0] || null;
		let user = null;
		if (password) {
			const before = inputs.slice(0, inputs.indexOf(password)).filter(isUser);
			user = before[before.length - 1] || null;
		} else {
			// a two-step login: only the user name on this page
			const users = inputs.filter(isUser);
			const texts = inputs.filter(each => usable(each) && /^(text|email|tel|)$/.test(each.type));
			if (users.length === 1 && texts.length <= 2) user = users[0];
		}
		if (field !== password && field !== user) return null;
		return { scope, user, password };
	}

	// the first login of the page (for a default)
	function firstLogin() {
		for (const field of document.querySelectorAll("input")) {
			if (!isPassword(field) && !isUser(field)) continue;
			const login = loginOf(field);
			if (login) return login;
		}
		return null;
	}

	// ── filling ────────────────────────────────────────────────────────────
	function put(field, value, auto) {
		const setter = Object.getOwnPropertyDescriptor(HTMLInputElement.prototype, "value").set;
		if (!auto) field.focus();
		setter.call(field, value);
		field.dispatchEvent(new InputEvent("input", { bubbles: true, inputType: "insertReplacementText" }));
		field.dispatchEvent(new Event("change", { bubbles: true }));
	}

	function fill(login, username, password, auto) {
		if (!auto) quietUntil = Date.now() + 1000;
		if (login.user && username && (!auto || login.user.value === "")) put(login.user, username, auto);
		if (login.password && password && (!auto || login.password.value === "")) put(login.password, password, auto);
		if (!auto) (login.password || login.user).focus();
	}

	// ── the list under the field ───────────────────────────────────────────
	let current = null; // { field, login }
	let menu = null;    // { host, place, rows, index }
	let quietUntil = 0; // a fill moves the focus: no list for that

	function removeMenu() {
		if (menu) menu.host.remove();
		menu = null;
	}

	const ICON_KEY = `<svg viewBox="0 0 16 16"><circle cx="5" cy="10.5" r="3"/><path d="M7.2 8.3 13.5 2M11 4.5l1.8 1.8M9.6 5.9l1.5 1.5"/></svg>`;
	const ICON_FINGER = `<svg viewBox="0 0 16 16"><path d="M4.2 13.2c.8-1.4 1.3-3.2 1.3-5.2a2.5 2.5 0 0 1 5 0c0 .7 0 1.4-.1 2M8 8c0 2.6-.7 4.8-2 6.6M10.2 12.5c-.3.9-.6 1.6-1 2.3M2.6 10.5c.3-.8.4-1.6.4-2.5a5 5 0 0 1 9.4-2.4M13 8.4c0 1.3-.1 2.4-.4 3.5"/></svg>`;
	const ICON_STAR = `<svg viewBox="0 0 16 16"><path d="m8 1.8 1.9 3.9 4.3.6-3.1 3 .7 4.3L8 11.6l-3.8 2 .7-4.3-3.1-3 4.3-.6z"/></svg>`;

	function showMenu(state, items, defaultId) {
		const field = current && current.field;
		if (!field || !field.isConnected || document.activeElement !== field) return false;
		removeMenu();
		if (state !== "locked" && state !== "unlocked") return false;
		if (state === "unlocked" && items.length === 0) return false;
		const host = document.createElement("pshell-vault");
		host.style.cssText = "position:absolute;z-index:2147483647;top:0;left:0;";
		const root = host.attachShadow({ mode: "closed" });
		root.innerHTML = `<style>
			:host { all: initial; }
			.card { min-width: 240px; max-width: 360px; max-height: 300px; overflow: auto; padding: 4px; border-radius: 12px;
				background: #1d1d1f; color: #f4ede6; box-shadow: 0 0 0 1px rgba(255,255,255,.12), 0 8px 24px rgba(0,0,0,.4);
				font: 12.5px system-ui, sans-serif; }
			.row { display: flex; align-items: center; gap: 9px; padding: 7px 8px; border-radius: 9px; cursor: pointer; }
			.row.on { background: rgba(255,255,255,.1); }
			.text { display: grid; gap: 1px; flex: 1; min-width: 0; }
			.text b { font-weight: 600; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
			.text span { opacity: .62; font-size: 11.5px; overflow: hidden; text-overflow: ellipsis; white-space: nowrap; }
			svg { width: 15px; height: 15px; fill: none; stroke: currentColor; stroke-width: 1.4; stroke-linecap: round; flex: none; }
			.star { all: unset; display: grid; place-items: center; width: 24px; height: 24px; border-radius: 7px; opacity: .35; cursor: pointer; }
			.star:hover { opacity: .8; background: rgba(255,255,255,.08); }
			.star.set { opacity: 1; color: #f5c451; }
			.star.set svg { fill: currentColor; }
		</style><div class="card"></div>`;
		const card = root.querySelector(".card");
		const rows = [];
		const addRow = (icon, title, line, run, star) => {
			const row = document.createElement("div");
			row.className = "row";
			row.insertAdjacentHTML("afterbegin", icon);
			const text = document.createElement("div");
			text.className = "text";
			const name = document.createElement("b");
			name.textContent = title;
			text.append(name);
			if (line) {
				const sub = document.createElement("span");
				sub.textContent = line;
				text.append(sub);
			}
			row.append(text);
			if (star) row.append(star);
			row.addEventListener("mousedown", event => event.preventDefault());
			row.addEventListener("click", event => {
				event.preventDefault();
				event.stopPropagation();
				run();
			});
			row.addEventListener("mouseenter", () => select(rows.indexOf(row)));
			card.append(row);
			rows.push({ row, run });
		};
		if (state === "locked") {
			addRow(ICON_FINGER, "Bitwarden entsperren", "", () => {
				browser.runtime.sendMessage({ pshell: "vaultUnlock" }).catch(() => {});
				removeMenu();
			});
		} else {
			for (const item of items) {
				const star = document.createElement("button");
				star.className = item.id === defaultId ? "star set" : "star";
				star.title = item.id === defaultId ? "Standard für diese Seite" : "Als Standard für diese Seite";
				star.innerHTML = ICON_STAR;
				star.addEventListener("mousedown", event => event.preventDefault());
				star.addEventListener("click", event => {
					event.preventDefault();
					event.stopPropagation();
					browser.runtime.sendMessage({ pshell: "vaultDefault", id: item.id, on: item.id !== defaultId }).catch(() => {});
				});
				addRow(ICON_KEY, item.name || item.user, item.name ? item.user : "", () => {
					browser.runtime.sendMessage({ pshell: "vaultPick", id: item.id }).catch(() => {});
					removeMenu();
				}, star);
			}
		}
		const select = index => {
			if (!menu) return;
			menu.index = index;
			rows.forEach((entry, i) => entry.row.classList.toggle("on", i === index));
		};
		const place = () => {
			if (!field.isConnected || !visible(field)) return removeMenu();
			const rect = field.getBoundingClientRect();
			host.style.transform = `translate(${Math.round(window.scrollX + rect.left)}px, ${Math.round(window.scrollY + rect.bottom + 4)}px)`;
		};
		document.documentElement.append(host);
		menu = { host, place, rows, index: -1, select };
		place();
		return true;
	}

	function start() {
		if (start.done) return;
		start.done = true;

		window.addEventListener("scroll", () => menu && menu.place(), { passive: true, capture: true });
		window.addEventListener("resize", () => menu && menu.place(), { passive: true });

		document.addEventListener("focusin", event => {
			if (!config.on) return;
			const field = event.composedPath ? event.composedPath()[0] : event.target;
			if (!(field instanceof HTMLInputElement)) return;
			const login = loginOf(field);
			if (!login) return;
			if (current && current.field === field && menu) return;
			if (Date.now() < quietUntil) {
				current = { field, login };
				return;
			}
			current = { field, login };
			browser.runtime.sendMessage({ pshell: "vaultField", kind: field === login.password ? "password" : "username" }).catch(() => {});
		}, true);

		document.addEventListener("focusout", () => {
			// a click in the list keeps the focus (mousedown is held back); anything else ends it
			setTimeout(() => {
				if (current && document.activeElement !== current.field) removeMenu();
			}, 150);
		}, true);

		// the arrows walk the list, Enter takes, Escape closes; only while it is open
		document.addEventListener("keydown", event => {
			if (!menu || !current || event.target !== current.field) return;
			if (event.key === "Escape") {
				removeMenu();
				return;
			}
			if (event.key === "ArrowDown" || event.key === "ArrowUp") {
				event.preventDefault();
				event.stopPropagation();
				const count = menu.rows.length;
				menu.select(event.key === "ArrowDown" ? (menu.index + 1) % count : (menu.index - 1 + count) % count);
			} else if (event.key === "Enter" && menu.index >= 0) {
				event.preventDefault();
				event.stopPropagation();
				menu.rows[menu.index].run();
			}
		}, true);

		// a page with a login: its default may come (top frame only)
		if (window.top === window) {
			const told = new WeakSet();
			let due = null;
			const scan = () => {
				due = null;
				if (!config.on || !config.autofill) return;
				const login = firstLogin();
				const key = login && (login.password || login.user);
				if (!key || told.has(key)) return;
				told.add(key);
				browser.runtime.sendMessage({ pshell: "vaultForm" }).catch(() => {});
			};
			scan();
			new MutationObserver(() => {
				if (!due) due = setTimeout(scan, 500);
			}).observe(document.documentElement, { childList: true, subtree: true, attributes: true, attributeFilter: ["type", "style", "class", "hidden"] });
		}
	}

	browser.runtime.onMessage.addListener(message => {
		if (!message || typeof message.pshell !== "string") return;
		if (message.pshell === "vaultMenu") {
			return Promise.resolve(showMenu(message.state, message.items || [], message.defaultId || ""));
		}
		if (message.pshell === "vaultFill") {
			if (message.origin !== location.origin) return Promise.resolve(false);
			const login = message.auto ? firstLogin() : (current && current.field.isConnected ? loginOf(current.field) : firstLogin());
			if (!login) return Promise.resolve(false);
			fill(login, message.username, message.password, message.auto);
			return Promise.resolve(true);
		}
	});
})();
