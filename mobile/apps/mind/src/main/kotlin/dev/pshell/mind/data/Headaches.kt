package dev.pshell.mind.data

import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * A headache (sync `health`, `h:<at ms>`, the record Health has always
 * written): how bad, where, what was taken. Mind logs and lists them; Health
 * keeps reading them for its sleep chart, water and the plan.
 */
data class Headache(val id: String, val at: Long, val date: String, val strength: Int, val where: List<String>, val taken: List<String>) {
	fun day(zone: ZoneId = ZoneId.systemDefault()): LocalDate =
		runCatching { LocalDate.parse(date) }.getOrElse { Instant.ofEpochMilli(at).atZone(zone).toLocalDate() }

	companion object {
		fun of(id: String, f: JsonObject): Headache? {
			if (!id.startsWith("h:") || f["_deleted"].bool) return null
			val at = f["at"].long.takeIf { it > 0 } ?: id.removePrefix("h:").toLongOrNull() ?: return null
			return Headache(id, at, f["date"].str, f["strength"].long.toInt(), f["where"].list.map { it.str }, f["taken"].list.map { it.str })
		}

		fun all(records: Map<String, JsonObject>): List<Headache> = records.mapNotNull { (id, f) -> of(id, f) }.sortedByDescending { it.at }
	}
}

val HEADACHE_WHERE = listOf("Forehead", "Temples", "Back", "One side", "Eyes")
val HEADACHE_TAKEN = listOf("Ibuprofen 400", "Paracetamol", "Water", "Nap")

/** A note of the PCs' desktop and Work before (sync `notes`): title and its text. */
data class Note(val id: String, val title: String, val body: String, val pinned: Boolean, val order: Long) {
	/** when it was made: the id starts with the milliseconds ("<ms>-<n>"), else 0 */
	val at: Long get() = id.substringBefore('-').toLongOrNull()?.takeIf { it > 1_000_000_000_000L } ?: 0L

	val shownTitle: String
		get() = title.trim().ifEmpty { body.lineSequence().firstOrNull { it.isNotBlank() }?.replace(Regex("^#+\\s*"), "")?.trim() ?: "" }
}
