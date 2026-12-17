package dev.pshell.expenses.data

import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * A receipt Kitchen saved for Expenses ("Save to Expenses" after shopping):
 * the household's sync collection `kitchen`, records `bon:…`. Expenses only
 * reads them; Kitchen writes them.
 */
data class Receipt(
	val id: String, val store: String, val at: Long, val total: Double, val lines: List<Line>,
	/** house (split with the household) or me */
	val split: String, val by: String,
) {
	data class Line(val name: String, val price: Double)

	val day: LocalDate get() = Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()).toLocalDate()

	/** the member's part: half of a household receipt */
	val part: Double get() = if (split == "house") total / 2 else total

	fun json(): JsonObject = JsonObject(mapOf(
		"id" to JsonPrimitive(id), "store" to JsonPrimitive(store), "at" to JsonPrimitive(at), "total" to JsonPrimitive(total),
		"items" to JsonArray(lines.map { JsonObject(mapOf("name" to JsonPrimitive(it.name), "price" to JsonPrimitive(it.price))) }),
		"split" to JsonPrimitive(split), "by" to JsonPrimitive(by),
	))

	companion object {
		fun of(id: String, o: JsonElement?): Receipt = Receipt(
			id, o["store"].str, o["at"].long, o["total"].num ?: 0.0,
			o["items"].list.map { Line(it["name"].str, it["price"].num ?: 0.0) }, o["split"].str.ifEmpty { "house" }, o["by"].str,
		)

		/** pages of `GET /api/sync/kitchen` merged by id → the receipts, newest first */
		fun fromSync(records: Map<String, JsonObject>): List<Receipt> =
			records.filterKeys { it.startsWith("bon:") }.filterValues { !it["_deleted"].bool }.map { (id, o) -> of(id, o) }.sortedByDescending { it.at }

		/** one page's records into [into] (fields of later pages win) */
		fun merge(into: MutableMap<String, JsonObject>, page: JsonElement?) {
			for (record in page["records"].list) {
				val id = record["id"].str
				val fields = record["fields"] as? JsonObject ?: continue
				into[id] = JsonObject((into[id] ?: JsonObject(emptyMap())) + fields)
			}
		}

		fun list(json: JsonElement?): List<Receipt> = json["receipts"].list.map { of(it["id"].str, it) }

		fun save(receipts: List<Receipt>): JsonElement = JsonObject(mapOf("receipts" to JsonArray(receipts.map { it.json() })))

		/** this month's receipts, by store, the biggest first */
		fun byStore(receipts: List<Receipt>): List<Pair<String, Double>> =
			receipts.groupBy { it.store.ifEmpty { "–" } }.mapValues { e -> e.value.sumOf { it.total } }.toList().sortedByDescending { it.second }
	}
}
