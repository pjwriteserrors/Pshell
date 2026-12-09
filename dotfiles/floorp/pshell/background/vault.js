// Bitwarden's logins in the pages (docs/bitwarden.md): what content/vault.js
// reports goes to the shell (core/services/Bitwarden.qml), which answers with
// the entries for the page and, after a pick, with the one entry's user name
// and password. Loaded after bridge.js and adds to its COMMANDS.
//
// to the shell (events): vaultField {tabId, frameId, url, kind}   a login field got the focus
//                        vaultForm {tabId, frameId, url}          a page with a login form loaded
//                        vaultPick {tabId, frameId, url, id}
//                        vaultUnlock {tabId, frameId, url}
//                        vaultDefault {tabId, frameId, url, id, on}
// from the shell (cmd):  vaultConfig {on, autofill}
//                        vaultMenu {tabId, frameId, url, state, items, defaultId}
//                        vaultFill {tabId, frameId, url, username, password, auto}
// only here (content):   vaultSubmit {kind}   a default is being sent
//                        vaultFailed          the same login came back
//
// A default sent (top frame, content/vault.js) is kept per tab for a minute.
// The same login on that site again, or an error as the answer, means it
// failed: the tab's site gets no sending for two minutes, an error page is
// replaced by the login page again.
//
// url is always the frame's own address as the browser knows it (sender.url),
// never what the page says. Before anything reaches a frame its address is
// read again: a frame that went elsewhere in between gets nothing. Nothing of
// a private window goes to the shell or comes from it.

let vaultConfig = { on: false, autofill: true };

browser.storage.local.get("vault").then(kept => {
	if (kept.vault) vaultConfig = kept.vault;
});

function originOf(url) {
	try {
		return new URL(url).origin;
	} catch (error) {
		return "";
	}
}

// the frame still shows the page the shell answered for
async function frameAt(tabId, frameId, url) {
	const tab = await browser.tabs.get(tabId);
	if (tab.incognito) return false;
	const frame = await browser.webNavigation.getFrame({ tabId, frameId: frameId || 0 });
	const origin = originOf(url);
	return !!frame && origin !== "" && origin !== "null" && originOf(frame.url) === origin;
}

const vaultSent = new Map();    // tabId → { origin, url, kind, at, answered }
const vaultResting = new Map(); // tabId → { origin, until }

function vaultMaySend(tabId, origin) {
	const resting = vaultResting.get(tabId);
	return !resting || resting.origin !== origin || Date.now() > resting.until;
}

function vaultLast(tabId, origin) {
	const sent = vaultSent.get(tabId);
	return sent && sent.origin === origin && Date.now() - sent.at < 60000 ? sent.kind : "";
}

function vaultRest(tabId, origin) {
	vaultSent.delete(tabId);
	vaultResting.set(tabId, { origin, until: Date.now() + 120000 });
}

// the answer to a login sent: an error loads the login page again
function vaultAnswer(details, failed) {
	const sent = vaultSent.get(details.tabId);
	if (!sent || sent.answered || Date.now() - sent.at > 30000) return;
	sent.answered = true;
	if (!failed) return;
	vaultRest(details.tabId, sent.origin);
	browser.tabs.update(details.tabId, { url: sent.url }).catch(() => {});
}

browser.webRequest.onCompleted.addListener(details => vaultAnswer(details, details.statusCode >= 400), { urls: ["<all_urls>"], types: ["main_frame"] });
browser.webRequest.onErrorOccurred.addListener(details => {
	if (details.error !== "NS_BINDING_ABORTED") vaultAnswer(details, true);
}, { urls: ["<all_urls>"], types: ["main_frame"] });
browser.tabs.onRemoved.addListener(tabId => {
	vaultSent.delete(tabId);
	vaultResting.delete(tabId);
});

Object.assign(COMMANDS, {
	async vaultConfig(message) {
		vaultConfig = { on: !!message.on, autofill: message.autofill !== false };
		await browser.storage.local.set({ vault: vaultConfig });
	},
	async vaultMenu(message) {
		if (!(await frameAt(message.tabId, message.frameId, message.url))) return false;
		const items = (message.items || []).slice(0, 30).map(item => ({ id: String(item.id), name: String(item.name || ""), user: String(item.user || "") }));
		return await browser.tabs.sendMessage(message.tabId, { pshell: "vaultMenu", state: String(message.state || ""), items, defaultId: String(message.defaultId || "") }, { frameId: message.frameId || 0 });
	},
	async vaultFill(message) {
		if (!(await frameAt(message.tabId, message.frameId, message.url))) return false;
		const origin = originOf(message.url);
		const top = !message.frameId;
		return await browser.tabs.sendMessage(message.tabId, {
			pshell: "vaultFill",
			origin,
			submit: !!message.auto && top && vaultMaySend(message.tabId, origin),
			last: top ? vaultLast(message.tabId, origin) : "",
			username: String(message.username || ""),
			password: String(message.password || ""),
			auto: !!message.auto
		}, { frameId: message.frameId || 0 });
	}
});

browser.runtime.onMessage.addListener((message, sender) => {
	if (!message || typeof message.pshell !== "string" || !message.pshell.startsWith("vault")) return;
	const tab = sender.tab;
	if (message.pshell === "vaultConfig") return Promise.resolve(vaultConfig);
	if (!vaultConfig.on || !tab || tab.incognito || !/^https?:/.test(sender.url || "")) return;
	if (message.pshell === "vaultSubmit") {
		if (sender.frameId) return Promise.resolve(false);
		vaultSent.set(tab.id, { origin: originOf(sender.url), url: sender.url, kind: message.kind === "user" ? "user" : "password", at: Date.now(), answered: false });
		return Promise.resolve(true);
	}
	if (message.pshell === "vaultFailed") {
		if (!sender.frameId) vaultRest(tab.id, originOf(sender.url));
		return Promise.resolve(true);
	}
	const event = Object.assign({ type: "event", name: message.pshell, tabId: tab.id, frameId: sender.frameId || 0, url: sender.url }, {
		kind: message.kind === "password" ? "password" : "username",
		id: typeof message.id === "string" ? message.id : "",
		on: !!message.on
	});
	switch (message.pshell) {
		case "vaultField":
		case "vaultPick":
		case "vaultUnlock":
		case "vaultDefault":
			toShell(event);
			return Promise.resolve(true);
		case "vaultForm":
			if (!vaultConfig.autofill || sender.frameId) return Promise.resolve(false);
			toShell(event);
			return Promise.resolve(true);
	}
});
