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
		return await browser.tabs.sendMessage(message.tabId, {
			pshell: "vaultFill",
			origin: originOf(message.url),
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
