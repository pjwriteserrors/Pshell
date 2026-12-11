import QtQuick
import Quickshell
import Quickshell.Io
import qs.core.services

// messages: mail as chats, the way the Messages panel shows it, for the old
// app and the Messages app (docs/messages-app.md). The open chat is the
// shell's (Mail.openId), so opening one here marks it read on the PC too.
// Bodies travel as plain text; an attachment is fetched on request and sent
// as a file (`attachment`) or offered as a blob (`attachmentFile`). The mail
// assistant writes, frames and summarizes for the phone (`assist`,
// `summarize`) with the shared AI default or the fastest local model. Files
// of a mail written on the phone come up through the phone daemon's upload
// into a ticketed folder (`uploadTicket`) or are NAS paths attached from the
// mount; big ones the phone put on the NAS itself and sends as a link.
Topic {
	id: topic

	name: "messages"
	throttle: 150

	// attachment requests under way: request number → done
	property var waiting: ({})
	property int request: 0

	function avatar(email) {
		const path = Mail.avatars[email];
		return path ? { "$blob": String(path) } : null;
	}

	function person(entry) {
		return { name: String(entry?.name || ""), email: String(entry?.email || "") };
	}

	function chatOf(chat) {
		return {
			id: String(chat.id),
			account: String(chat.account || ""),
			subject: String(chat.subject || ""),
			people: (chat.people || []).map(topic.person),
			group: !!chat.group,
			date: Number(chat.date) || 0,
			preview: String(chat.preview || ""),
			sender: String(chat.sender || ""),
			mine: !!chat.mine,
			unread: Number(chat.unread) || 0,
			count: Number(chat.count) || 0,
			flagged: !!chat.flagged,
			attachments: !!chat.attachments,
			snoozed: Mail.snoozed[chat.id] !== undefined,
			until: Number(Mail.snoozed[chat.id]) || 0,
			folders: (chat.folders || []).map(folder => String(folder)),
			important: !!chat.important,
			customer: String(chat.customer || ""),
			from: String(chat.from || ""),
			avatar: topic.avatar(chat.people?.[0]?.email)
		};
	}

	data: topic.wanted ? ({
		known: Mail.known,
		running: Mail.running,
		trouble: Mail.trouble,
		unread: Mail.unread,
		accounts: Mail.accounts.map(account => ({
			id: String(account.id),
			kind: String(account.kind || ""),
			address: String(account.address || ""),
			name: String(account.name || ""),
			state: String(account.state || ""),
			error: String(account.error || ""),
			label: Mail.label(account),
			own: (account.own || []).map(address => String(address)),
			notify: Mail.levelOf(account.id)
		})),
		chats: Mail.chats.slice(0, 200).map(topic.chatOf),
		archived: Mail.archived.slice(0, 100).map(topic.chatOf),
		open: Mail.openId === "" ? null : {
			id: Mail.openId,
			loading: Mail.loading,
			messages: Mail.messages.map(message => ({
				id: String(message.id),
				from: topic.person(message.from),
				to: (message.to || []).map(topic.person),
				cc: (message.cc || []).map(topic.person),
				date: Number(message.date) || 0,
				mine: !!message.mine,
				read: message.read !== false,
				flagged: !!message.flagged,
				subject: String(message.subject || ""),
				text: String(message.text || ""),
				signature: String(message.signature || ""),
				quote: String(message.quote || ""),
				importance: String(message.importance || ""),
				invite: !!message.invite,
				forward: !!message.forward,
				attachments: (message.attachments || []).map(attachment => ({
					id: String(attachment.id),
					name: String(attachment.name || ""),
					size: Number(attachment.size) || 0,
					type: String(attachment.type || ""),
					preview: attachment.preview ? { "$blob": String(attachment.preview) } : null
				})),
				avatar: topic.avatar(message.from?.email)
			})),
			assistant: MailAssist.enabled ? {
				said: MailAssist.said(Mail.openId),
				writing: MailAssist.writing === Mail.openId,
				error: MailAssist.error
			} : null
		},
		outbox: Mail.outbox.map(entry => ({
			id: String(entry.id),
			key: String(entry.key),
			state: String(entry.state),
			error: String(entry.error || ""),
			text: String(entry.text || ""),
			at: Number(entry.at) || 0,
			grace: Mail.grace
		})),
		searched: Mail.searched,
		searching: Mail.searching,
		hits: Mail.hits,
		snippets: Snippets.list.map(snippet => ({ id: String(snippet.id), name: String(snippet.name || ""), text: String(snippet.text || "") })),
		assistant: MailAssist.enabled,
		// what the phone's assistant is writing right now ("" for nothing)
		helping: helper.running ? helper.chat : ""
	}) : null

	onWantedChanged: if (topic.wanted) Mail.refresh()

	Connections {
		target: Mail
		function onFileReady(request, path) {
			const done = topic.waiting[request];
			if (!done) return;
			const next = Object.assign({}, topic.waiting);
			delete next[request];
			topic.waiting = next;
			if (path === "") return done.fail("failed", "The attachment is not there");
			if (done.blob) return done({ file: { "$blob": path }, name: String(path).split("/").pop() });
			topic.link.sendFiles([path]);
			done({ path: path });
		}
	}

	function markup(text) {
		return String(text).replace(/&/g, "&amp;").replace(/</g, "&lt;").replace(/>/g, "&gt;")
			.replace(/https?:\/\/[^\s<]+/g, url => `<a href="${url}">${url}</a>`).replace(/\n/g, "<br>");
	}

	// where the phone's uploads for mails go (the mail daemon clears them once sent)
	readonly property string outgoing: `${Paths.cache}/messages/outgoing`

	// the files of a mail from the phone as paths of this PC: uploads only from
	// the outgoing folder, NAS paths through the mount
	function attached(files, nas) {
		const out = [];
		for (const raw of (Array.isArray(files) ? files : [])) {
			const path = String(raw);
			if (!path.startsWith(topic.outgoing + "/") || path.includes("/../")) throw new Error("Not an upload of the phone");
			out.push(path);
		}
		for (const raw of (Array.isArray(nas) ? nas : [])) {
			const path = String(raw);
			if (!path.startsWith("/") || path.split("/").includes("..")) throw new Error("Not a NAS path");
			const here = Nas.localPath(path);
			if (here === "") throw new Error("The NAS is not mounted on the PC");
			out.push(here);
		}
		return out;
	}

	function addresses(value) {
		return (Array.isArray(value) ? value : String(value || "").split(/[,;\s]+/)).map(entry => String(entry).trim()).filter(entry => entry !== "");
	}

	function context() {
		const chat = Mail.chats.find(entry => entry.id === Mail.openId);
		const account = Mail.account(chat?.account) ?? Mail.accounts[0] ?? null;
		return {
			me: account ? { name: account.name, email: account.address } : {},
			to: (chat?.people || []).map(topic.person),
			thread: Mail.messages.slice(-12).map(message => ({
				from: String(message.from?.name || ""),
				email: String(message.from?.email || ""),
				mine: !!message.mine,
				date: Number(message.date) || 0,
				text: String(message.text || ""),
				signature: String(message.signature || "")
			})),
			draft: ""
		};
	}

	// the phone's assistant: one request at a time, answered when assist.py is done
	Process {
		id: helper

		property string chat: ""
		property var done: null
		property string line: ""

		stdout: SplitParser {
			onRead: line => helper.line = line
		}
		onExited: {
			const done = helper.done;
			helper.done = null;
			helper.chat = "";
			if (!done) return;
			let data = {};
			try {
				data = JSON.parse(helper.line);
			} catch (error) {}
			helper.line = "";
			if (data.error) return done.fail("failed", String(data.error));
			if (data.greeting !== undefined) return done({ greeting: String(data.greeting), thanks: String(data.thanks || ""), closing: String(data.closing || ""), model: String(data.model || ""), default: data.default === true });
			if (data.done) return done({ text: String(data.text || ""), model: String(data.model || ""), default: data.default === true });
			done.fail("failed", "The assistant did not answer");
		}
	}

	function help(verb, args, done) {
		if (!MailAssist.enabled) throw new Error("The mail assistant is off");
		const chat = String(args.chat || Mail.openId);
		if (chat === "" || Mail.openId !== chat) throw new Error("The chat is not open");
		if (helper.running) throw new Error("The assistant is busy");
		const context = topic.context();
		context.me = String(context.me?.name || context.me?.email || "");
		context.draft = String(args.draft || "");
		context.speed = String(args.speed || "good") === "fast" ? "fast" : "good";
		if (verb === "write") context.chat = [{ role: "user", text: String(args.text || "") }].concat((Array.isArray(args.again) ? args.again : []).map(entry => ({ role: String(entry.role || "user"), text: String(entry.text || "") })));
		helper.chat = chat;
		helper.done = done;
		helper.line = "";
		helper.exec(["python3", `${Paths.scripts}/messages/assist.py`, verb, JSON.stringify(context)]);
		return topic.link.later;
	}

	function call(action, args, done) {
		switch (action) {
		case "open":
			Mail.open(String(args.id));
			return {};
		case "close":
			Mail.close();
			return {};
		case "read":
			Mail.setRead(String(args.id), args.value !== false);
			return {};
		case "flag":
			Mail.setFlag(String(args.id), args.value !== false);
			return {};
		case "archive":
			Mail.archive(String(args.id));
			return {};
		case "remove":
			Mail.remove(String(args.id));
			return {};
		case "snooze":
			Mail.snooze(String(args.id), Number(args.until) || (Date.now() + 3600000));
			return {};
		case "wake":
			Mail.wake(String(args.id), true);
			return {};
		case "refresh":
			Mail.refresh();
			return {};
		case "search":
			Mail.search(String(args.query || ""));
			return {};
		case "older":
			Mail.older();
			return {};
		// a folder of this PC the phone uploads a mail's files into (the phone
		// daemon's ticketed PUT /upload); `send` takes them from there
		case "uploadTicket": {
			const folder = `${topic.outgoing}/${Date.now()}-${Math.floor(Math.random() * 100000)}`;
			Phone.call("files", "ticket", { folder: folder }, (data, error) => {
				if (error || !data?.ticket) return done.fail(error?.code || "failed", error?.message || "No upload ticket");
				done({ ticket: String(data.ticket), folder: folder });
			});
			return topic.link.later;
		}
		// a mail written on the phone: plain text, sent after the same grace as on the PC;
		// `files` were uploaded by the phone (uploadTicket), `nas` are NAS paths attached from the mount
		case "send": {
			const text = String(args.text || "").trim();
			const files = topic.attached(args.files, args.nas);
			if (text === "" && files.length === 0) throw new Error("Nothing to send");
			const mode = String(args.mode || "new");
			const key = String(args.key || "new");
			const chat = Mail.chats.find(entry => entry.id === key);
			const accountId = String(args.account || chat?.account || Mail.accounts[0]?.id || "");
			if (accountId === "") throw new Error("No mail account");
			const to = topic.addresses(args.to);
			if (to.length === 0) throw new Error("Nobody to send it to");
			const draft = {
				account: accountId,
				from: String(args.from || ""),
				mode: mode,
				reply: String(args.reply || ""),
				to: to,
				cc: topic.addresses(args.cc),
				bcc: topic.addresses(args.bcc),
				subject: String(args.subject || ""),
				text: text,
				html: topic.markup(text),
				files: files
			};
			return { id: Mail.post(key, draft, draft.html, text.split("\n")[0].slice(0, 120)) };
		}
		case "undo":
			Mail.undo(String(args.id));
			return {};
		case "dispatch":
			Mail.dispatch(String(args.id));
			return {};
		case "forget":
			Mail.forget(String(args.id));
			return {};
		case "openAttachment":
			if (Mail.openId !== String(args.chat)) throw new Error("The chat is not open");
			Mail.openAttachment(String(args.message), String(args.attachment));
			return {};
		// the attachment comes to the phone as a file
		case "attachment": {
			topic.request += 1;
			const next = Object.assign({}, topic.waiting);
			next[topic.request] = done;
			topic.waiting = next;
			Mail.attachmentPath(String(args.chat || Mail.openId), String(args.message), String(args.attachment), topic.request);
			return topic.link.later;
		}
		case "ask":
			if (!MailAssist.enabled) throw new Error("The mail assistant is off");
			if (Mail.openId === "") throw new Error("No chat is open");
			MailAssist.ask(Mail.openId, topic.context(), String(args.text || ""));
			return {};
		// the phone's assistant: the whole mail from notes, or greeting and closing around what is written
		case "assist":
			return topic.help(args.whole === false ? "frame" : "write", args, done);
		case "summarize":
			return topic.help("summarize", args, done);
		case "stopHelping":
			helper.running = false;
			return {};
		// a mailbox's notify level: important | all | never
		case "notify":
			Mail.setNotify(String(args.account || ""), String(args.level || ""));
			return {};
		// the attachment as a file the phone fetches ({ file: "/blob/…", name })
		case "attachmentFile": {
			topic.request += 1;
			const next = Object.assign({}, topic.waiting);
			done.blob = true;
			next[topic.request] = done;
			topic.waiting = next;
			Mail.attachmentPath(String(args.chat || Mail.openId), String(args.message), String(args.attachment), topic.request);
			return topic.link.later;
		}
		case "forgetAssistant":
			MailAssist.forget(Mail.openId);
			return {};
		case "stopAssistant":
			MailAssist.stop();
			return {};
		}
		throw new Error("unknown-action");
	}
}
