package dev.pshell.messages.data

import dev.pshell.lib.ui.tr
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.util.Locale

/**
 * A file picked for a mail (docs/messages-app.md › Attachments): one of the
 * phone ([uri], content:// or file://) or one of the NAS ([nas], its path).
 */
data class Pick(val name: String, val size: Long, val type: String, val uri: String = "", val nas: String = "") {
	val id get() = if (nas.isNotEmpty()) "nas:$nas" else uri
	val fromNas get() = nas.isNotEmpty()
	val image get() = type.startsWith("image/") || name.substringAfterLast('.', "").lowercase() in setOf("jpg", "jpeg", "png", "webp", "heic", "gif")

	val icon get() = when {
		type.contains("pdf") || name.endsWith(".pdf", true) -> "file_pdf_box"
		type.startsWith("video/") -> "file_video_outline"
		image -> "image_outline"
		else -> "file_outline"
	}

	fun json(): JsonObject = JsonObject(mapOf("name" to JsonPrimitive(name), "size" to JsonPrimitive(size), "type" to JsonPrimitive(type),
		"uri" to JsonPrimitive(uri), "nas" to JsonPrimitive(nas)))

	companion object {
		fun of(json: JsonElement?): Pick? = Pick(json["name"].str, json["size"].long, json["type"].str, json["uri"].str, json["nas"].str)
			.takeIf { it.name.isNotEmpty() && (it.uri.isNotEmpty() || it.nas.isNotEmpty()) }

		fun list(json: JsonElement?): List<Pick> = json.list.mapNotNull(::of)
	}
}

/** The chips of a mail being written: added once each, × takes one away, a tick toggles. */
object Picks {
	fun add(picks: List<Pick>, more: List<Pick>): List<Pick> = (picks + more).distinctBy { it.id }

	fun remove(picks: List<Pick>, id: String): List<Pick> = picks.filterNot { it.id == id }

	fun toggle(picks: List<Pick>, pick: Pick): List<Pick> = if (picks.any { it.id == pick.id }) remove(picks, pick.id) else picks + pick

	fun has(picks: List<Pick>, id: String) = picks.any { it.id == id }
}

/**
 * What goes in the mail and what as a NAS link. Gmail and Outlook take about
 * 25 MB with the encoding (a third more), so a mail carries at most [LIMIT]
 * of files; the smallest go in first, what does not fit (a file over it
 * alone, or the biggest of several) goes as a download link of the NAS.
 * The mail daemon holds the phone's uploads to the same limit.
 */
object MailPlan {
	const val LIMIT = 18L * 1024 * 1024

	data class Split(val mailed: List<Pick>, val linked: List<Pick>) {
		val mailedSize get() = mailed.sumOf { it.size }
	}

	fun split(picks: List<Pick>, limit: Long = LIMIT): Split {
		var room = limit
		val fits = HashSet<String>()
		for (pick in picks.sortedBy { it.size }) {
			if (pick.size <= room) {
				fits += pick.id
				room -= pick.size
			}
		}
		val (mailed, linked) = picks.partition { it.id in fits }
		return Split(mailed, linked)
	}

	/** the line under the chips: what goes as a link ("" for nothing) */
	fun linkLine(linked: List<Pick>): String = when (linked.size) {
		0 -> ""
		1 -> tr("%s goes as a NAS link (too big for mail)", linked[0].name)
		else -> tr("%d files go as NAS links (too big for mail)", linked.size)
	}

	/** the text of the mail with the links of what went to the NAS below it */
	fun withLinks(text: String, links: List<Pair<Pick, String>>): String {
		if (links.isEmpty()) return text
		val lines = links.joinToString("\n") { (pick, url) -> "${pick.name} (${Sizes.size(pick.size)}): $url" }
		return if (text.isBlank()) lines else "${text.trimEnd()}\n\n$lines"
	}

	/** the folder of the NAS that big files of a mail go to, by day (yyyy-MM-dd) */
	fun nasFolder(day: String) = "/Shared/Mail/$day"

	/** a name in a folder that is not taken: a.mp4, a (1).mp4, … */
	fun freeName(name: String, taken: Set<String>): String {
		val clean = name.replace(Regex("[/\\\\\u0000]"), "_").trim().trimStart('.').ifEmpty { "file" }
		if (clean !in taken) return clean
		val dot = clean.lastIndexOf('.').takeIf { it > 0 }
		val stem = if (dot != null) clean.substring(0, dot) else clean
		val suffix = if (dot != null) clean.substring(dot) else ""
		var n = 1
		while ("$stem ($n)$suffix" in taken) n++
		return "$stem ($n)$suffix"
	}
}

/** Sizes as the chips and the progress say them. */
object Sizes {
	private const val KB = 1024.0
	private const val MB = KB * 1024
	private const val GB = MB * 1024

	fun size(bytes: Long): String = when {
		bytes < KB -> "$bytes B"
		bytes < MB -> "${(bytes / KB).toInt().coerceAtLeast(1)} KB"
		bytes < 100 * MB -> String.format(Locale.ROOT, "%.1f MB", bytes / MB)
		bytes < GB -> "${(bytes / MB).toInt()} MB"
		else -> String.format(Locale.ROOT, "%.1f GB", bytes / GB)
	}

	/** "Sending · 2.2 of 3.5 MB"; only "Sending" while nothing goes up */
	fun progress(done: Long, total: Long): String =
		if (total <= 0) tr("Sending") else tr("Sending · %.1f of %.1f MB", done.coerceIn(0, total) / MB, total / MB)
}
