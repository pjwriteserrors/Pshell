package dev.pshell.work.data

import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** A turn of an agent's conversation: "you", "agent" or "tool" (one line, [tool] its name); [at] ISO time. */
data class Turn(val kind: String, val text: String, val at: String, val tool: String = "")

/**
 * An agent's recent turns, read from its session on the PC (the phone
 * daemon's `transcript` `turns`, scripts/phone/pshell_phone/features/transcripts.py).
 */
data class Transcript(val title: String, val cwd: String, val file: String, val turns: List<Turn>) {
	val lastAnswer: String get() = turns.lastOrNull { it.kind == "agent" }?.text.orEmpty()

	/** A piece of an answer: plain, `inline code` or a fenced block. */
	data class Piece(val text: String, val code: Boolean = false, val block: Boolean = false)

	companion object {
		fun of(json: JsonElement?): Transcript? {
			if (json !is JsonObject) return null
			return Transcript(
				json["title"].str, json["cwd"].str, json["file"].str,
				json["turns"].list.map { Turn(it["kind"].str, it["text"].str, it["at"].str, it["tool"].str) }.filter { it.kind in setOf("you", "agent", "tool") && it.text.isNotEmpty() },
			)
		}

		fun icon(tool: String): String = when (tool) {
			"Read" -> "file_document_outline"
			"Edit", "Write" -> "pencil_outline"
			"Bash" -> "console"
			"Grep", "Glob", "WebSearch" -> "magnify"
			"WebFetch" -> "web"
			"Agent" -> "robot_outline"
			"TodoWrite" -> "format_list_checks"
			else -> "wrench_outline"
		}

		/** "2026-12-10T14:02:00Z" → "14:02" here */
		fun clock(at: String, zone: ZoneId = ZoneId.systemDefault()): String =
			runCatching { DateTimeFormatter.ofPattern("HH:mm").withZone(zone).format(Instant.parse(at)) }.getOrDefault("")

		/** Fenced blocks first, then `inline code` within the rest. */
		fun pieces(text: String): List<Piece> {
			val out = ArrayList<Piece>()
			val fences = text.split("```")
			fences.forEachIndexed { index, part ->
				if (index % 2 == 1 && index < fences.lastIndex) {
					// the language after the fence is not shown
					val body = part.substringAfter('\n', part).trimEnd('\n')
					if (body.isNotEmpty()) out += Piece(body, code = true, block = true)
					return@forEachIndexed
				}
				val plain = if (index % 2 == 1) "```$part" else part
				val ticks = plain.split('`')
				ticks.forEachIndexed { at, piece ->
					// `` is no code, a tick without its pair neither
					val code = at % 2 == 1 && at < ticks.lastIndex && piece.isNotEmpty()
					val shown = when {
						at % 2 == 0 || code -> piece
						at < ticks.lastIndex -> "``"
						else -> "`$piece"
					}
					if (shown.isNotEmpty()) {
						val last = out.lastOrNull()
						if (!code && last != null && !last.code) out[out.lastIndex] = last.copy(text = last.text + shown)
						else out += Piece(shown, code = code)
					}
				}
			}
			// blank lines around blocks come from the fences
			return out.map { if (it.code) it else it.copy(text = it.text.trim('\n')) }.filter { it.text.isNotEmpty() }
		}
	}
}
