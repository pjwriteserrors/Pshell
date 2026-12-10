package dev.pshell.health.train

import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import java.time.LocalDate

/** A record as the planner reads it: the fields of a sync record (records.all()). */
typealias Fields = JsonObject

/** One record to write: `Records(col).put(id, fields)`, or a delete. */
data class Put(val col: String, val id: String, val fields: Map<String, Any?>, val delete: Boolean = false)

const val TRAINING = "training"
const val FOOD = "food"

internal fun JsonElement?.obj(): JsonObject = this as? JsonObject ?: JsonObject(emptyMap())

internal fun JsonElement?.dbl(default: Double = 0.0): Double = num ?: default

internal fun JsonElement?.int(default: Int = 0): Int = num?.toInt() ?: default

internal fun JsonElement?.flag(default: Boolean): Boolean = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.booleanOrNull ?: default

internal fun JsonElement?.strings(): List<String> = list.map { it.str }.filter { it.isNotEmpty() }

internal fun JsonElement?.numbers(): Map<String, Double> =
	obj().mapNotNull { (k, v) -> v.num?.takeIf { !it.isNaN() }?.let { k to it } }.toMap()

/** JsonElement to plain Kotlin values (maps, lists, strings, numbers), for writing back. */
internal fun JsonElement?.plain(): Any? = when (this) {
	null, JsonNull -> null
	is JsonObject -> mapValues { it.value.plain() }
	is JsonArray -> map { it.plain() }
	is JsonPrimitive -> if (isString) content else booleanOrNull ?: content.toLongOrNull() ?: content.toDoubleOrNull() ?: content
}

internal fun date(text: String): LocalDate? = runCatching { LocalDate.parse(text.take(10)) }.getOrNull()

internal fun Double.round1(): Double = Math.round(this * 10) / 10.0

internal fun Double.round2(): Double = Math.round(this * 100) / 100.0

internal val WEEKDAYS = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")

internal fun weekday(day: LocalDate): String = WEEKDAYS[day.dayOfWeek.value - 1]

internal fun Map<String, Fields>.prefixed(prefix: String): List<Pair<String, Fields>> =
	filterKeys { it.startsWith(prefix) }.toList().sortedBy { it.first }

internal fun Fields.text(key: String): String = this[key].str
