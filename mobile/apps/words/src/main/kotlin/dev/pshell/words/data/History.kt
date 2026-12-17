package dev.pshell.words.data

import dev.pshell.lib.ui.tr
import dev.pshell.lib.core.get
import dev.pshell.lib.core.long
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonObject
import java.security.MessageDigest

/**
 * One line of the history, the sync collection `words` (shared with the
 * launcher's >d and >t through scripts/sync/adapters.py `Words`): `d:<hash>`
 * a word looked up, `t:<hash>` a translation.
 */
data class HistoryItem(
	val id: String,
	val kind: String,
	val word: String = "",
	val lang: String = "",
	val gloss: String = "",
	val text: String = "",
	val result: String = "",
	val source: String = "",
	val target: String = "",
	val at: Long = 0,
) {
	val isWord get() = kind == "d"

	companion object {
		fun of(id: String, fields: JsonObject): HistoryItem? {
			val kind = fields["kind"].str.ifEmpty { if (id.startsWith("t:")) "t" else "d" }
			val item = HistoryItem(
				id, kind, fields["word"].str, fields["lang"].str, fields["gloss"].str, fields["text"].str,
				fields["result"].str, fields["source"].str, fields["target"].str, fields["at"].long,
			)
			return item.takeIf { if (kind == "d") it.word.isNotBlank() else it.text.isNotBlank() }
		}
	}
}

object History {
	/** what the services on the PC keep of each kind; what falls out goes everywhere */
	const val LIMIT = 100

	private fun sha1(text: String) = MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

	/** the same as adapters.word_id */
	fun wordId(word: String) = "d:" + sha1(word.trim().lowercase()).take(16)

	/** the same as adapters.translation_id */
	fun translationId(text: String, target: String) = "t:" + sha1(text.trim().lowercase() + "\n" + target).take(16)

	fun cut(text: String, limit: Int) = if (text.length > limit) text.take(limit - 1).trimEnd() + "…" else text

	/** newest first, one per word (pcore may hold the same word twice from before) */
	fun items(records: Map<String, JsonObject>, kind: String): List<HistoryItem> {
		val all = records.mapNotNull { (id, fields) -> HistoryItem.of(id, fields) }.filter { it.kind == kind }.sortedByDescending { it.at }
		val seen = HashSet<String>()
		return all.filter { seen.add(if (it.isWord) it.word.lowercase() else it.text.lowercase() + "\n" + it.target) }
	}

	/** ids past the limit of their kind, oldest */
	fun beyond(records: Map<String, JsonObject>, limit: Int = LIMIT): List<String> =
		listOf("d", "t").flatMap { kind ->
			records.mapNotNull { (id, fields) -> HistoryItem.of(id, fields) }.filter { it.kind == kind }.sortedByDescending { it.at }.drop(limit).map { it.id }
		}

	/**
	 * A translation kept: its record, and the ones it replaces – the same text
	 * to the same language, and what was typed on from within the last minute
	 * (as the launcher's Translator.remember).
	 */
	fun translation(records: Map<String, JsonObject>, text: String, result: String, source: String, target: String, now: Long): Pair<HistoryItem, List<String>> {
		val item = HistoryItem(translationId(text, target), "t", text = cut(text.trim(), 500), result = cut(result, 500), source = source, target = target, at = now)
		val gone = items(records, "t").filter {
			it.id != item.id && now - it.at < 60_000 && item.text.lowercase().startsWith(it.text.lowercase())
		}.map { it.id }
		return item to gone
	}

	fun word(word: String, lang: String, gloss: String, now: Long) =
		HistoryItem(wordId(word), "d", word = word.trim(), lang = lang, gloss = cut(gloss, 160), at = now)

	fun fields(item: HistoryItem): Map<String, Any?> = if (item.isWord)
		mapOf("kind" to "d", "word" to item.word, "lang" to item.lang, "gloss" to item.gloss, "at" to item.at)
	else mapOf("kind" to "t", "text" to item.text, "result" to item.result, "source" to item.source, "target" to item.target, "at" to item.at)

	/** "now", "5 min", "2 h", "Mon", "3 Dec" */
	fun ago(at: Long, now: Long, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): String {
		if (at <= 0) return ""
		val seconds = (now - at) / 1000
		return when {
			seconds < 60 -> tr("now")
			seconds < 3600 -> tr("%d min", seconds / 60)
			seconds < 86_400 -> tr("%d h", seconds / 3600)
			seconds < 6 * 86_400 -> java.time.Instant.ofEpochMilli(at).atZone(zone).dayOfWeek.getDisplayName(java.time.format.TextStyle.SHORT, dev.pshell.lib.ui.Lang.locale)
			else -> java.time.format.DateTimeFormatter.ofPattern("d MMM", dev.pshell.lib.ui.Lang.locale).format(java.time.Instant.ofEpochMilli(at).atZone(zone))
		}
	}
}
