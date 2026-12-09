package dev.pshell.chat.data

/**
 * "Ask AI" on text selected in any app: the actions of the PC's `>ai`
 * (core/services/AiActions.qml `fixed`, without Translate) with the same
 * prompts, the text attached as the launcher attaches the clipboard.
 */
enum class AskAction(val id: String, val label: String, val icon: String, val prompt: String) {
	Explain("explain", "Explain", "lightbulb", "Erkläre den Text aus der Zwischenablage verständlich. Antworte auf Deutsch."),
	Summarize("summarize", "Summarize", "text_short", "Fasse den Text aus der Zwischenablage kurz und präzise zusammen. Antworte auf Deutsch."),
	Improve("improve", "Improve wording", "auto_fix", "Verbessere Formulierung, Rechtschreibung und Grammatik des Textes aus der Zwischenablage. Behalte Sprache, Bedeutung und Ton bei und gib nur den verbesserten Text aus."),
	Reply("reply", "Reply draft", "reply", "Schreibe einen passenden Antwortentwurf auf die Nachricht aus der Zwischenablage. Antworte auf Deutsch."),
}

object AskAi {
	const val NAME = "Clipboard"

	/** an own question about the text (core/views/launcher/AiActionsView.qml, `custom`) */
	fun custom(question: String) = "${question.trim()}\n\n(Bezieht sich auf den Text aus der Zwischenablage. Antworte auf Deutsch, sofern nicht anders verlangt.)"

	/** the message: the prompt, then the text as the launcher's clipboard attachment */
	fun content(prompt: String, text: String) = prompt + "\n\n" + Chats.block(NAME, text.replace("\r\n", "\n"))

	fun content(action: AskAction, text: String) = content(action.prompt, text)
}
