#!/usr/bin/env node
// Test vectors for the Work app's port of Todos.qml's markdown rules
// (TodoText.kt): the pure functions are taken out of core/services/Todos.qml
// as they are and run on a made-up Tasks.md; the results go to
// src/test/resources/todo_parity.json. Run again after changing Todos.qml:
//
//     node mobile/apps/work/tools/todo_fixtures.js
const fs = require("fs");
const path = require("path");

const shell = path.resolve(__dirname, "../../../..");
const qml = fs.readFileSync(path.join(shell, "core/services/Todos.qml"), "utf8");

const root = {
	inbox: "Inbox",
	taskPattern: /^(\s*)[-*+]\s+\[(.)\](?:\s+(.*))?$/,
	states: [
		{ mark: " ", name: "Open" }, { mark: "/", name: "In progress" }, { mark: "!", name: "Important" },
		{ mark: "?", name: "Question" }, { mark: ">", name: "Later" }, { mark: "r", name: "Ready to ship" },
		{ mark: "x", name: "Done" }, { mark: "-", name: "Cancelled" }
	],
	priorities: [{ level: 3, sign: "⏫" }, { level: 2, sign: "🔼" }, { level: 1, sign: "🔽" }],
	priorityPattern: /[ \t]*(🔺|⏫|🔼|🔽|⏬)️?/g,
	linkPattern: /[ \t]*\[\[([^\]|#]+)(?:[|#][^\]]*)?\]\]/g,
};

const wanted = ["state", "isDone", "priorityOf", "withoutPriority", "linksOf", "withoutLinks", "columns", "parse", "counts",
	"buildBoard", "openOf", "closedOf", "withMark", "markAt", "toggled", "cycled", "signOf", "withPriority", "taskLine", "blockOf",
	"groupRange", "sectionRange", "endOf", "withBlockIn", "withTaskIn", "withoutBlock", "movedTo", "withContent", "withLink"];
for (const name of wanted) {
	const start = qml.indexOf(`\tfunction ${name}(`);
	if (start < 0) throw new Error(`no ${name} in Todos.qml`);
	const end = qml.indexOf("\n\t}\n", start);
	const source = qml.slice(start + 1, end + 3);
	root[name] = eval(`(${source.replace(/^function \w+/, "function")})`);
}
// openOf/closedOf are given a group; findGroup is not needed for them

const sample = [
	"## Inbox",
	"",
	"- [ ] Call the bank ⏫",
	"- [x] Renew SSL certificate",
	"",
	"## Work",
	"",
	"- [ ] Loose task without a category 🔽",
	"",
	"### Shop relaunch",
	"- [/] Checkout address validation [[postcode rules]] ⏫",
	"\tPostcode rules differ per country",
	"\tsee the ticket",
	"- [ ] PayPal Express button 🔼",
	"- [ ] Ask client about tax display",
	"  - [ ] sub task one",
	"  - bullet below",
	"",
	"### Admin",
	"- [ ] Send November invoice ⏫",
	"- [x] Renew SSL certificate",
	"- [-] Cancelled thing",
	"",
	"```",
	"- [ ] not a task, code",
	"```",
	"",
	"## Home",
	"",
	"- [?] Ask about the heating [[Heating|the heater]]",
	"- [!] Tax return 🔺",
	"- [>] Paint the hall ⏬",
	"",
	"Some text",
	"---",
	"",
].join("\n");

function board(text) {
	const b = root.buildBoard(text);
	return {
		groups: b.groups.map(g => ({
			name: g.name, line: g.line, open: g.open, done: g.done, categories: g.categories,
			order: root.openOf(g).concat(root.closedOf(g)).map(t => t.key),
		})),
		tasks: b.tasks.map(t => ({
			key: t.key, line: t.line, lines: t.lines, mark: t.mark, done: t.done, closed: t.closed, text: t.text, raw: t.raw,
			priority: t.priority, notes: t.notes, note: t.note, indent: t.indent, group: t.group, section: t.section,
		})),
	};
}

const tasks = root.buildBoard(sample).tasks;
const lineOf = text => tasks.find(t => t.text === text).line;
const edits = [];
const edit = (name, fn) => edits.push({ name, result: fn() });
edit("mark", () => root.withMark(sample, lineOf("PayPal Express button"), "/"));
edit("cycle-open", () => root.cycled(sample, lineOf("PayPal Express button")));
edit("cycle-progress", () => root.cycled(sample, lineOf("Checkout address validation")));
edit("cycle-done", () => root.cycled(sample, lineOf("Send November invoice") + 1));
edit("toggle", () => root.toggled(sample, lineOf("Call the bank")));
edit("priority-3", () => root.withPriority(sample, lineOf("Ask client about tax display"), 3));
edit("priority-0", () => root.withPriority(sample, lineOf("Checkout address validation"), 0));
edit("add-inbox", () => root.withTaskIn(sample, "Inbox", "Buy stamps", 0));
edit("add-work", () => root.withTaskIn(sample, "Work", "Deploy hotfix", 2));
edit("add-new-group", () => root.withTaskIn(sample, "Garden", "Cut the hedge", 0));
edit("add-empty", () => root.withTaskIn("", "Inbox", "First", 1));
edit("add-no-inbox-heading", () => root.withTaskIn("- [ ] loose\n\n## Work\n- [ ] w\n", "Inbox", "Second", 0));
edit("add-category", () => root.withBlockIn(sample, "Work", ["- [ ] Into admin"], "Admin"));
edit("add-new-category", () => root.withBlockIn(sample, "Home", ["- [ ] Fix the tap"], "Repairs"));
edit("delete-with-block", () => root.withoutBlock(sample, lineOf("Ask client about tax display")));
edit("delete-with-note", () => root.withoutBlock(sample, lineOf("Checkout address validation")));
edit("content", () => root.withContent(sample, lineOf("Checkout address validation"), "Checkout: address check", "new note\n\nsecond line"));
edit("content-empty", () => root.withContent(sample, lineOf("Checkout address validation"), "Checkout", ""));
edit("move", () => root.movedTo(sample, lineOf("PayPal Express button"), "Home", ""));
edit("move-category", () => root.movedTo(sample, lineOf("Loose task without a category"), "Work", "Admin"));

const out = {
	sample,
	board: board(sample),
	counts: root.counts(sample),
	edits,
	boards: edits.map(e => ({ name: e.name, board: board(e.result) })),
};
const target = path.join(__dirname, "../src/test/resources/todo_parity.json");
fs.mkdirSync(path.dirname(target), { recursive: true });
fs.writeFileSync(target, JSON.stringify(out, null, 1));
console.log(`${target}: ${edits.length} edits`);
