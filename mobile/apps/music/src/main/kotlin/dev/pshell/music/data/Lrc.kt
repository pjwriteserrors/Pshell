package dev.pshell.music.data

import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A line of the words: [t] seconds into the song, -1 without timing; an empty text is a pause. */
data class Line(val t: Double, val text: String)

/** What the lyrics of a song are: found (timed or not), none, or not known yet. */
data class Words(val state: String = "", val synced: Boolean = false, val lines: List<Line> = emptyList(), val source: String = "") {
	val found get() = state == "found" && lines.isNotEmpty()

	fun json(): JsonElement = JsonObject(mapOf(
		"state" to JsonPrimitive(state), "synced" to JsonPrimitive(synced), "source" to JsonPrimitive(source),
		"lines" to JsonArray(lines.map { JsonObject(mapOf("t" to JsonPrimitive(it.t), "text" to JsonPrimitive(it.text))) }),
	))

	companion object {
		val Loading = Words("loading")
		val None = Words("none")

		fun of(json: JsonElement?) = Words(json["state"].str, json["synced"].bool, json["lines"].list.map { Line(it["t"].num ?: -1.0, it["text"].str) }, json["source"].str)

		/** an own song's words from its Rhymes record: `timed` as [[line, time | null | {ref}], …] */
		fun ofTimed(timed: JsonElement?): Words {
			val lines = timed.list.mapNotNull { pair ->
				val parts = pair as? JsonArray ?: return@mapNotNull null
				val text = parts.getOrNull(0).str
				val time = (parts.getOrNull(1) as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.toDoubleOrNull() ?: -1.0
				Line(time, text.trim())
			}
			if (lines.none { it.text.isNotEmpty() }) return None
			val synced = lines.any { it.t >= 0 }
			return Words("found", synced, if (synced) Lrc.fill(lines) else lines, "rhymes")
		}
	}
}

/**
 * LRC as scripts/lyrics.py reads it: `[mm:ss.xx]` stamps at the start of a
 * line (several for a repeated line), enhanced LRC's `<mm:ss.xx>` word
 * stamps dropped, sorted by time; and which line is sung at a moment.
 */
object Lrc {
	private val stamp = Regex("\\[(\\d{1,3}):(\\d{1,2})(?:[.:](\\d{1,3}))?]")
	private val word = Regex("<\\d+:\\d+(?:[.:]\\d+)?>")

	fun timed(text: String): List<Line> {
		val lines = mutableListOf<Line>()
		for (raw in text.lines()) {
			val stamps = stamp.findAll(raw).toList()
			if (stamps.isEmpty() || stamps[0].range.first != raw.length - raw.trimStart().length) continue
			val words = raw.replace(stamp, "").replace(word, "").trim()
			for (match in stamps) {
				val fraction = match.groupValues[3].ifEmpty { "0" }
				val seconds = match.groupValues[1].toInt() * 60 + match.groupValues[2].toInt() + fraction.toInt() / Math.pow(10.0, fraction.length.toDouble())
				lines += Line(Math.round(seconds * 100) / 100.0, words)
			}
		}
		return squeeze(lines.sortedBy { it.t })
	}

	fun untimed(text: String) = squeeze(text.trim().lines().map { Line(-1.0, it.trim()) })

	/** lyrics.py `squeeze`: one pause between two verses, none at the end */
	fun squeeze(lines: List<Line>): List<Line> {
		val out = mutableListOf<Line>()
		for (line in lines) {
			if (line.text.isEmpty() && (out.isEmpty() || out.last().text.isEmpty()) && line.t < 0) continue
			if (line.text.isEmpty() && out.isNotEmpty() && out.last().text.isEmpty()) continue
			out += line
		}
		while (out.isNotEmpty() && out.last().text.isEmpty() && out.last().t < 0) out.removeAt(out.lastIndex)
		return out
	}

	/** An `.lrc` file's words: timed when it has stamps, else its lines as they are. */
	fun words(text: String): Words {
		val timed = timed(text)
		if (timed.any { it.text.isNotEmpty() }) return Words("found", true, timed, "lrc")
		val plain = untimed(text)
		return if (plain.isEmpty()) Words.None else Words("found", false, plain, "lrc")
	}

	/** Lines without a time between timed ones get the one before (an own song's unfinished timing). */
	fun fill(lines: List<Line>): List<Line> {
		var last = 0.0
		return lines.map { line -> if (line.t >= 0) line.also { last = it.t } else line.copy(t = last) }
	}

	/** The line sung at [position] seconds: the last that started, -1 before the first or without timing. */
	fun index(lines: List<Line>, position: Double): Int {
		if (lines.isEmpty() || lines.first().t < 0) return -1
		var low = 0
		var high = lines.lastIndex
		var found = -1
		while (low <= high) {
			val middle = (low + high) / 2
			if (lines[middle].t <= position + 0.05) {
				found = middle
				low = middle + 1
			} else high = middle - 1
		}
		return found
	}

	/** The text of the sung line, the last line with words at or before it (a pause shows the line before). */
	fun current(lines: List<Line>, position: Double): String {
		var at = index(lines, position)
		while (at >= 0 && lines[at].text.isEmpty()) at--
		return if (at >= 0) lines[at].text else ""
	}
}
