package dev.pshell.chat.data

import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonElement

/**
 * An answer as it comes from a PC (topic `chat`: `thinking`, `delta`, `done`),
 * the same events whether Ollama, Claude Code or Codex answers. [key] is
 * the chat it belongs to (or the popup's question).
 */
data class Answer(
	val id: String, val key: String, val ref: Ref, val started: Long,
	val raw: String = "", val reasoning: String = "",
	val thinkingFrom: Long = 0, val thinkingUntil: Long = 0,
	val done: Boolean = false, val stopped: Boolean = false, val error: String = "",
) {
	/** what is shown: a model that thinks aloud in `<think>` has that moved to [thinking] */
	val text: String get() = Stream.split(raw).second
	val thinking: String get() = (reasoning + Stream.split(raw).first).trim()
	val running get() = !done

	/** "Thought for 4 s" */
	val thought: Long get() = if (thinkingFrom > 0 && thinkingUntil >= thinkingFrom) ((thinkingUntil - thinkingFrom + 500) / 1000).coerceAtLeast(1) else 0
}

object Stream {
	/** Applies one event of the topic `chat` to the answer with that id; other ids leave it alone. */
	fun apply(answer: Answer, name: String, data: JsonElement?, now: Long): Answer {
		if (data["id"].str != answer.id || answer.done) return answer
		return when (name) {
			"thinking" -> {
				val text = data["text"].str
				if (text.isEmpty()) answer
				else answer.copy(reasoning = answer.reasoning + text, thinkingFrom = answer.thinkingFrom.takeIf { it > 0 } ?: now)
			}
			"delta" -> {
				val text = data["text"].str
				if (text.isEmpty()) return answer
				val raw = answer.raw + text
				val (inline, _) = split(raw)
				var from = answer.thinkingFrom
				var until = answer.thinkingUntil
				if (inline.isNotEmpty() && from == 0L) from = now
				val thinkingNow = raw.trimStart().startsWith("<think>") && !raw.contains("</think>")
				if (from > 0 && until == 0L && !thinkingNow && split(raw).second.isNotEmpty()) until = now
				answer.copy(raw = raw, thinkingFrom = from, thinkingUntil = until)
			}
			"done" -> {
				val until = if (answer.thinkingFrom > 0 && answer.thinkingUntil == 0L) now else answer.thinkingUntil
				answer.copy(done = true, stopped = data["stopped"].bool, error = data["error"].str, thinkingUntil = until)
			}
			else -> answer
		}
	}

	/** (what was thought in `<think>…</think>`, the rest) */
	fun split(raw: String): Pair<String, String> {
		val start = raw.trimStart()
		if (!start.startsWith("<think>")) return "" to raw
		val end = start.indexOf("</think>")
		return if (end < 0) start.removePrefix("<think>").trim() to ""
		else start.substring(7, end).trim() to start.substring(end + 8).trimStart()
	}
}
