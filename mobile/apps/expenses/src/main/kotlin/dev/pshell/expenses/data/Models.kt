package dev.pshell.expenses.data

import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.isNull
import dev.pshell.lib.core.list
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.LocalDate

// What core's expenses.py answers (docs/core.md "Expenses"), as the screens use it.

/** A price an entry had from a day on (`prices`). */
data class Price(val from: String, val amount: Double, val interval: String) {
	companion object {
		fun of(json: JsonElement?) = Price(json["from"].str, json["amount"].num ?: 0.0, json["interval"].str.ifEmpty { "monthly" })
	}
}

/** One entry of a group (`item_view`). [part] is the member's share of [monthly]; [share] in %. */
data class Item(
	val id: String,
	val name: String,
	val note: String = "",
	val amount: Double = 0.0,
	val interval: String = "monthly",
	val monthly: Double = 0.0,
	val part: Double = 0.0,
	val share: Double = 100.0,
	/** "" fixed, power_monthly, power_forecast */
	val source: String = "",
	val due: String? = null,
	val next: String? = null,
	val remind: Int = 0,
	val paused: String? = null,
	val ended: Boolean = false,
	val termEnd: String? = null,
	val term: String? = null,
	val noticeDays: Int = 0,
	val renewMonths: Int = 0,
	val cancelBy: String? = null,
	/** null, soon, late */
	val notice: String? = null,
	val split: Map<String, Double>? = null,
	val prices: List<Price> = emptyList(),
) {
	val nextDay: LocalDate? get() = next?.let(::day)
	val cancelDay: LocalDate? get() = cancelBy?.let(::day)
	val termDay: LocalDate? get() = term?.let(::day)

	companion object {
		fun of(json: JsonElement?) = Item(
			id = json["id"].str, name = json["name"].str, note = json["note"].str,
			amount = json["amount"].num ?: 0.0, interval = json["interval"].str.ifEmpty { "monthly" },
			monthly = json["monthly"].num ?: 0.0, part = json["part"].num ?: 0.0, share = json["share"].num ?: 100.0,
			source = json["source"].str, due = json["due"].opt, next = json["next"].opt, remind = json["remind"].num?.toInt() ?: 0,
			paused = json["paused"].opt, ended = json["ended"].bool, termEnd = json["term_end"].opt, term = json["term"].opt,
			noticeDays = json["notice_days"].num?.toInt() ?: 0, renewMonths = json["renew_months"].num?.toInt() ?: 0,
			cancelBy = json["cancel_by"].opt, notice = json["notice"].opt, split = json["split"].shares,
			prices = json["prices"].list.map(Price::of),
		)
	}
}

data class Member(val user: String, val access: String)

data class MonthSum(val month: String, val total: Double, val part: Double)

/** A group (`group_view`); [access] owner, write or read. */
data class Group(
	val id: String,
	val name: String,
	val icon: String = "",
	val color: String = "",
	val owner: String = "",
	val access: String = "owner",
	val members: List<Member> = emptyList(),
	val split: Map<String, Double> = emptyMap(),
	val ownerShare: Double = 100.0,
	val items: List<Item> = emptyList(),
	val total: Double = 0.0,
	val part: Double = 0.0,
	val yearly: Double = 0.0,
	val active: Int = 0,
	val months: List<MonthSum> = emptyList(),
) {
	val mine get() = access == "owner"
	val writable get() = access != "read"
	val shared get() = members.isNotEmpty()

	/** the member's share of the group in % (the owner carries what the others do not) */
	fun shareOf(user: String): Double = if (user == owner) ownerShare else split[user] ?: 0.0

	fun item(id: String) = items.firstOrNull { it.id == id }

	companion object {
		fun of(json: JsonElement?) = Group(
			id = json["id"].str, name = json["name"].str, icon = json["icon"].str, color = json["color"].str,
			owner = json["owner"].str, access = json["access"].str.ifEmpty { "owner" },
			members = json["members"].list.map { Member(it["user"].str, it["access"].str) },
			split = json["split"].shares.orEmpty(), ownerShare = json["owner_share"].num ?: 100.0,
			items = json["items"].list.map(Item::of), total = json["total"].num ?: 0.0, part = json["part"].num ?: 0.0,
			yearly = json["yearly"].num ?: 0.0, active = json["active"].num?.toInt() ?: 0, months = months(json["months"]),
		)
	}
}

/** A day something is due (`upcoming`, `/api/expenses/due`). */
data class Due(
	val group: String, val groupName: String, val color: String, val icon: String,
	val item: String, val name: String, val date: LocalDate, val amount: Double, val part: Double,
) {
	companion object {
		fun of(json: JsonElement?): Due? {
			val date = day(json["date"].str) ?: return null
			return Due(json["group"].str, json["group_name"].str, json["color"].str, json["icon"].str, json["item"].str, json["name"].str, date,
				json["amount"].num ?: 0.0, json["part"].num ?: 0.0)
		}
	}
}

/** The smart home's provider: the monthly payment and the forecast, for an amount taken from there. */
data class Power(val monthly: Double?, val forecast: Double?)

/** `GET /api/expenses`. [loaded]: it came from core now, not only from the cache. */
data class Overview(
	val me: String = "",
	val groups: List<Group> = emptyList(),
	val part: Double = 0.0,
	val total: Double = 0.0,
	val yearly: Double = 0.0,
	val income: Double? = null,
	val left: Double? = null,
	val months: List<MonthSum> = emptyList(),
	val upcoming: List<Due> = emptyList(),
	val power: Power? = null,
	val users: List<String> = emptyList(),
	val loaded: Boolean = false,
) {
	fun group(id: String) = groups.firstOrNull { it.id == id }

	companion object {
		val Empty = Overview()

		fun of(json: JsonElement?): Overview {
			if (json.isNull || json !is JsonObject) return Empty
			val power = json["power"].takeUnless { it.isNull }?.let { Power(it["monthly"].num, it["forecast"].num) }
			return Overview(
				me = json["me"].str, groups = json["groups"].list.map(Group::of), part = json["part"].num ?: 0.0,
				total = json["total"].num ?: 0.0, yearly = json["yearly"].num ?: 0.0, income = json["income"].num, left = json["left"].num,
				months = months(json["months"]), upcoming = json["upcoming"].list.mapNotNull(Due::of), power = power,
				users = json["users"].list.map { it.str }, loaded = true,
			)
		}
	}
}

private fun months(json: JsonElement?) = json.list.map { MonthSum(it["month"].str, it["total"].num ?: 0.0, it["part"].num ?: 0.0) }

private val JsonElement?.opt: String? get() = str.ifEmpty { null }

private val JsonElement?.shares: Map<String, Double>?
	get() = (this as? JsonObject)?.mapNotNull { (k, v) -> v.num?.let { k to it } }?.toMap()

fun day(text: String): LocalDate? = runCatching { LocalDate.parse(text.take(10)) }.getOrNull()

fun jsonOf(vararg pairs: Pair<String, Any?>): JsonObject = JsonObject(pairs.associate { (key, value) -> key to json(value) })

fun json(value: Any?): JsonElement = when (value) {
	null -> JsonNull
	is JsonElement -> value
	is Boolean -> JsonPrimitive(value)
	is Number -> JsonPrimitive(value)
	is String -> JsonPrimitive(value)
	is LocalDate -> JsonPrimitive(value.toString())
	is Map<*, *> -> JsonObject(value.entries.associate { it.key.toString() to json(it.value) })
	is Iterable<*> -> JsonArray(value.map(::json))
	else -> JsonPrimitive(value.toString())
}
