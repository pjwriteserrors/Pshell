pragma Singleton

import QtQuick
import Quickshell
import Quickshell.Io

// The Ollama actions on a piece of text: launcher >ai (clipboard) and the
// shelves (dropped text) offer the same ones. They run with their own model
// (ai-actions.json) or, when none is picked, with the default model for
// other apps chosen in the phone's AI Chat app (ai-default.json, written by
// the sync; docs/chat-app.md) as far as it runs here, else with the chat's.
Singleton {
	id: root

	property string model: ""
	// ai-default.json: {default: {provider, model, pc}, fallback, at}
	property var shared: ({})

	// the launcher's name of a shared choice: claude/<alias>, codex/<model|default>, else Ollama's
	function launcherName(ref) {
		if (!ref || !ref.provider) return "";
		if (ref.provider === "claude" || ref.provider === "codex") return `${ref.provider}/${ref.model || "default"}`;
		return String(ref.model || "");
	}

	// the first of the default and its fallback that runs on this PC (scripts/ai_run.py resolve)
	function sharedModel(installed) {
		for (const ref of [root.shared?.default, root.shared?.fallback]) {
			if (!ref || !ref.provider) continue;
			if (ref.provider === "ollama") {
				if (String(ref.pc || "").toLowerCase() === root.host.toLowerCase() && installed.includes(ref.model)) return ref.model;
			} else if (root.clis.includes(ref.provider)) {
				return root.launcherName(ref);
			}
		}
		return "";
	}

	// what an action runs with: its own pick, the shared default, else "" (the chat's)
	function modelFor(installed) {
		if (root.model !== "" && installed.includes(root.model)) return root.model;
		return root.sharedModel(installed);
	}

	property string host: ""
	// the CLIs installed here (ai_run.py models)
	property var clis: []

	function setModel(name) {
		root.model = String(name || "");
		file.setText(JSON.stringify({ model: root.model }, null, "\t") + "\n");
	}

	FileView {
		id: file

		path: Paths.stateFile("ai-actions.json")
		blockLoading: true
		printErrors: false
		onLoaded: {
			try {
				root.model = String(JSON.parse(String(text() || "{}")).model ?? "");
			} catch (error) {}
		}
	}

	FileView {
		path: Paths.stateFile("ai-default.json")
		printErrors: false
		watchChanges: true
		onFileChanged: reload()
		onLoaded: {
			try {
				const parsed = JSON.parse(String(text() || "{}"));
				root.shared = parsed && typeof parsed === "object" ? parsed : ({});
			} catch (error) {
				root.shared = ({});
			}
			if (root.shared?.default && !tools.ran) tools.running = true;
		}
	}

	Process {
		id: tools

		property bool ran: false

		command: ["python3", `${Paths.scripts}/ai_run.py`, "models"]
		onStarted: tools.ran = true
		stdout: StdioCollector {
			onStreamFinished: {
				try {
					const data = JSON.parse(text);
					root.host = String(data.host || "");
					root.clis = ["claude", "codex"].filter(name => data[name] === true);
				} catch (error) {}
			}
		}
	}

	readonly property var fixed: [
		{ id: "explain", icon: "lightbulb", title: "Explain", prompt: "Erkläre den Text aus der Zwischenablage verständlich. Antworte auf Deutsch.", words: ["erklär", "erklaer", "explain", "versteh", "bedeut", "meaning", "was heißt", "was ist"] },
		{ id: "summarize", icon: "text_short", title: "Summarize", prompt: "Fasse den Text aus der Zwischenablage kurz und präzise zusammen. Antworte auf Deutsch.", words: ["zusammenfass", "zusammen", "summar", "kurz", "short", "tldr", "kernpunkt", "key points"] },
		{ id: "translate", icon: "translate", title: "Translate", prompt: "Übersetze den Text aus der Zwischenablage: Ist er auf Deutsch, übersetze ihn ins Englische, sonst ins Deutsche. Gib nur die Übersetzung aus.", words: ["übersetz", "uebersetz", "translat"] },
		{ id: "improve", icon: "auto_fix", title: "Improve wording", prompt: "Verbessere Formulierung, Rechtschreibung und Grammatik des Textes aus der Zwischenablage. Behalte Sprache, Bedeutung und Ton bei und gib nur den verbesserten Text aus.", words: ["verbesser", "korrigier", "improve", "fix", "rechtschreib", "grammat", "spelling", "formulier", "umformulier", "rewrite", "schöner"] },
		{ id: "reply", icon: "reply", title: "Reply draft", prompt: "Schreibe einen passenden Antwortentwurf auf die Nachricht aus der Zwischenablage. Antworte auf Deutsch.", words: ["antwort", "reply", "answer", "zurückschreib", "respond"] }
	]
}
