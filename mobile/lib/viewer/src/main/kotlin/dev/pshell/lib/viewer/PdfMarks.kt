package dev.pshell.lib.viewer

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.max
import kotlin.math.min

/** A highlight on a PDF page, in parts of the page (0..1 from the top left), like a marker pen. */
data class Mark(val page: Int, val left: Float, val top: Float, val right: Float, val bottom: Float) {
	fun contains(x: Float, y: Float) = x in left..right && y in top..bottom

	companion object {
		/** A drag from one point to another as a mark; null when it is too small to mean one. */
		fun of(page: Int, x0: Float, y0: Float, x1: Float, y1: Float): Mark? {
			val left = min(x0, x1).coerceIn(0f, 1f)
			val right = max(x0, x1).coerceIn(0f, 1f)
			val top = min(y0, y1).coerceIn(0f, 1f)
			val bottom = max(y0, y1).coerceIn(0f, 1f)
			if (right - left < 0.01f || bottom - top < 0.004f) return null
			return Mark(page, left, top, right, bottom)
		}

		fun encode(marks: List<Mark>): String = JsonArray(marks.map {
			JsonObject(mapOf("page" to JsonPrimitive(it.page), "l" to JsonPrimitive(it.left), "t" to JsonPrimitive(it.top), "r" to JsonPrimitive(it.right), "b" to JsonPrimitive(it.bottom)))
		}).toString()

		fun decode(text: String?): List<Mark> = runCatching {
			Json.parseToJsonElement(text ?: return emptyList()).jsonArray.mapNotNull { item ->
				val o = item.jsonObject
				fun f(key: String) = o[key]?.jsonPrimitive?.floatOrNull
				Mark(o["page"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null, f("l") ?: return@mapNotNull null, f("t") ?: return@mapNotNull null, f("r") ?: return@mapNotNull null, f("b") ?: return@mapNotNull null)
			}
		}.getOrDefault(emptyList())

		/** The marks without the one under a tap (the last drawn first); the same list when none is there. */
		fun without(marks: List<Mark>, page: Int, x: Float, y: Float): List<Mark> {
			val hit = marks.indexOfLast { it.page == page && it.contains(x, y) }
			return if (hit < 0) marks else marks.filterIndexed { index, _ -> index != hit }
		}
	}
}

/** Text for the phone's voice: in pieces it takes (TextToSpeech has a limit), cut after sentences. */
object Speech {
	fun chunks(text: String, limit: Int = 3000): List<String> {
		val clean = text.replace(Regex("-\\n(?=\\p{Ll})"), "").replace(Regex("\\s+"), " ").trim()
		if (clean.isEmpty()) return emptyList()
		val out = mutableListOf<String>()
		var rest = clean
		while (rest.length > limit) {
			val window = rest.substring(0, limit)
			val cut = Regex("[.!?;:](\\s)").findAll(window).lastOrNull()?.range?.first?.plus(1)
				?: window.lastIndexOf(' ').takeIf { it > limit / 2 }
				?: limit
			out += rest.substring(0, cut).trim()
			rest = rest.substring(cut).trim()
		}
		if (rest.isNotEmpty()) out += rest
		return out
	}
}
