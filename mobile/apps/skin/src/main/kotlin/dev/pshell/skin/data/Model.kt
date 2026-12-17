package dev.pshell.skin.data

import dev.pshell.lib.ui.tr
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.time.LocalDate

/*
 * The records of the sync collection `skin` (docs/skin-app.md):
 * `p:<id>` a product or a step without product, `routine`, `d:<date>` a day,
 * `r:<id>` an own reminder, `profile`, `settings`.
 */

enum class Slot(val key: String, private val en: String, val icon: String) {
	Am("am", "Morning", "weather_sunny"),
	Sh("sh", "Before shower", "shower_head"),
	Pm("pm", "Evening", "weather_night");

	val label: String get() = tr(en)

	companion object {
		fun of(key: String): Slot? = entries.firstOrNull { it.key == key }
	}
}

enum class Status(val key: String, private val en: String) {
	Mine("mine", "Mine"), Wish("wish", "Wishlist"), Used("used", "Used up");

	val label: String get() = tr(en)

	companion object {
		fun of(key: String) = entries.firstOrNull { it.key == key } ?: Mine
	}
}

val CATEGORIES: Map<String, String> get() = linkedMapOf("face" to tr("Face"), "body" to tr("Body"), "hair" to tr("Hair"), "spf" to "SPF", "other" to tr("Other"))
val DAY_LETTERS: List<String> get() = DAY_NAMES.map { it.take(1) }
val DAY_NAMES: List<String> get() = listOf(tr("Mon"), tr("Tue"), tr("Wed"), tr("Thu"), tr("Fri"), tr("Sat"), tr("Sun"))
val ALL_DAYS: Set<Int> = (0..6).toSet()

/** Monday 0 … Sunday 6 */
fun LocalDate.wd(): Int = dayOfWeek.value - 1

private fun ints(e: JsonElement?): List<Int> = e.list.mapNotNull { it.num?.toInt() }
private fun strs(e: JsonElement?): List<String> = e.list.map { it.str }.filter { it.isNotEmpty() }

data class Product(
	val id: String,
	val name: String,
	val brand: String = "",
	val cat: String = "face",
	val status: Status = Status.Mine,
	val price: Double? = null,
	val size: String = "",
	val barcode: String = "",
	val ings: List<String> = emptyList(),
	/** recommended uses per week */
	val rec: Int = 7,
	val opened: LocalDate? = null,
	/** months after opening */
	val pao: Int = 12,
	/** 0…100 */
	val left: Int = 100,
	val effect: Int = 0,
	val priceRating: Int = 0,
	val feel: Int = 0,
	/** a step without product (brush teeth) */
	val task: Boolean = false,
	val icon: String = "",
	val added: Long = 0,
	/** Claude's rating from a household PC (skinai.py): quality, formula, price (null: no price) */
	val online: List<Double?>? = null,
	val onlineNotes: List<String> = emptyList(),
) {
	val tags: Set<String> get() = Inci.tags(ings)

	fun rinseOff(): Boolean = Regex("(?i)cleanser|wash|reinig|micellar|shampoo|shower gel|duschgel|scrub|peeling").containsMatchIn(name)

	val glyph: String get() = icon.ifEmpty {
		when {
			task -> "checkbox_marked_circle_outline"
			"retinoid" in tags || "vitc" in tags -> "flask_outline"
			cat == "spf" -> "sun_wireless_outline"
			cat == "hair" -> "spray_bottle"
			cat == "body" -> "lotion_outline"
			rinseOff() -> "water_outline"
			Regex("(?i)cream|creme|balm|lotion").containsMatchIn(name) -> "lotion"
			else -> "bottle_tonic_outline"
		}
	}

	/** months until it should be thrown away (negative: over), null when not opened */
	fun monthsLeft(today: LocalDate): Double? = opened?.let { (it.plusMonths(pao.toLong()).toEpochDay() - today.toEpochDay()) / 30.4 }

	fun mine(): List<Int> = listOf(effect, priceRating, feel)

	fun fields(): Map<String, Any?> = mapOf(
		"kind" to if (task) "task" else "product", "name" to name, "brand" to brand, "cat" to cat, "status" to status.key, "price" to price,
		"size" to size, "barcode" to barcode, "ings" to ings, "rec" to rec, "opened" to opened?.toString(), "pao" to pao, "left" to left,
		"mine" to mapOf("effect" to effect, "price" to priceRating, "feel" to feel), "icon" to icon, "added" to added,
		"online" to online?.let { mapOf("quality" to it[0], "formula" to it[1], "price" to it[2], "notes" to onlineNotes) },
	)

	companion object {
		fun of(id: String, o: JsonObject): Product = Product(
			id = id, name = o["name"].str, brand = o["brand"].str, cat = o["cat"].str.ifEmpty { "face" }, status = Status.of(o["status"].str),
			price = o["price"].num, size = o["size"].str, barcode = o["barcode"].str, ings = strs(o["ings"]), rec = o["rec"].num?.toInt() ?: 7,
			opened = o["opened"].str.takeIf { it.isNotEmpty() }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }, pao = o["pao"].num?.toInt() ?: 12,
			left = o["left"].num?.toInt() ?: 100, effect = o["mine"]["effect"].num?.toInt() ?: 0, priceRating = o["mine"]["price"].num?.toInt() ?: 0,
			feel = o["mine"]["feel"].num?.toInt() ?: 0, task = o["kind"].str == "task", icon = o["icon"].str, added = o["added"].long,
			online = (o["online"] as? JsonObject)?.let { listOf(it["quality"].num, it["formula"].num, it["price"].num) }?.takeIf { it[0] != null && it[1] != null },
			onlineNotes = strs(o["online"]["notes"]),
		)
	}
}

data class Step(val p: String, val days: Set<Int> = ALL_DAYS) {
	fun fields(): Map<String, Any?> = mapOf("p" to p, "d" to days.sorted())

	companion object {
		fun of(e: JsonElement): Step? = e["p"].str.takeIf { it.isNotEmpty() }?.let { Step(it, ints(e["d"]).filter { d -> d in 0..6 }.toSet()) }
	}
}

data class Routine(val slots: Map<Slot, List<Step>> = Slot.entries.associateWith { emptyList() }) {
	operator fun get(slot: Slot): List<Step> = slots[slot].orEmpty()

	fun with(slot: Slot, steps: List<Step>) = Routine(slots + (slot to steps))

	fun fields(): Map<String, Any?> = Slot.entries.associate { it.key to this[it].map(Step::fields) }

	companion object {
		fun of(o: JsonObject?): Routine = Routine(Slot.entries.associateWith { s -> o?.get(s.key).list.mapNotNull(Step::of) })
	}
}

/** "d" used, "s" skipped */
data class DayLog(
	val date: LocalDate,
	val marks: Map<Slot, Map<String, String>> = emptyMap(),
	val shower: Boolean = false,
	val why: Map<Slot, String> = emptyMap(),
	val done: List<Pair<String, String>> = emptyList(),
) {
	fun of(slot: Slot): Map<String, String> = marks[slot].orEmpty()

	fun fields(): Map<String, Any?> = mapOf(
		"date" to date.toString(), "shower" to shower,
		"am" to of(Slot.Am), "pm" to of(Slot.Pm), "sh" to of(Slot.Sh),
		"why" to why.mapKeys { it.key.key }, "rem" to done.map { mapOf("name" to it.first, "icon" to it.second) },
	)

	companion object {
		fun of(o: JsonObject): DayLog? {
			val date = runCatching { LocalDate.parse(o["date"].str) }.getOrNull() ?: return null
			val marks = Slot.entries.associateWith { s -> (o[s.key] as? JsonObject)?.mapValues { it.value.str }?.filterValues { it == "d" || it == "s" }.orEmpty() }
			val why = (o["why"] as? JsonObject)?.entries?.mapNotNull { (k, v) -> Slot.of(k)?.let { it to v.str } }?.filter { it.second.isNotEmpty() }?.toMap().orEmpty()
			return DayLog(date, marks, o["shower"].bool, why, o["rem"].list.map { it["name"].str to it["icon"].str })
		}
	}
}

enum class Repeat(val key: String, private val en: String) {
	Once("once", "Once"), Weekly("w1", "Weekly"), TwoWeeks("w2", "Every 2 weeks"), Monthly("m1", "Monthly");

	val label: String get() = tr(en)

	companion object {
		fun of(key: String) = entries.firstOrNull { it.key == key } ?: Once
	}
}

data class Reminder(val id: String, val name: String, val icon: String, val date: LocalDate, val time: String, val repeat: Repeat) {
	fun fields(): Map<String, Any?> = mapOf("name" to name, "icon" to icon, "date" to date.toString(), "time" to time, "rep" to repeat.key)

	fun occurs(day: LocalDate): Boolean {
		if (day.isBefore(date)) return false
		if (day == date) return true
		val diff = day.toEpochDay() - date.toEpochDay()
		return when (repeat) {
			Repeat.Once -> false
			Repeat.Weekly -> diff % 7 == 0L
			Repeat.TwoWeeks -> diff % 14 == 0L
			Repeat.Monthly -> day.dayOfMonth == date.dayOfMonth
		}
	}

	/** the next date after it was done on [today] */
	fun next(today: LocalDate): LocalDate = when (repeat) {
		Repeat.Once -> today
		Repeat.Weekly -> today.plusDays(7)
		Repeat.TwoWeeks -> today.plusDays(14)
		Repeat.Monthly -> today.plusMonths(1)
	}

	companion object {
		fun of(id: String, o: JsonObject): Reminder? {
			val date = runCatching { LocalDate.parse(o["date"].str) }.getOrNull() ?: return null
			return Reminder(id, o["name"].str, o["icon"].str.ifEmpty { "bell_outline" }, date, o["time"].str.ifEmpty { "20:00" }, Repeat.of(o["rep"].str))
		}
	}
}

data class Profile(val type: String = "", val concerns: List<String> = emptyList(), val avoid: List<String> = emptyList(), val preg: Boolean = false) {
	fun fields(): Map<String, Any?> = mapOf("type" to type, "concerns" to concerns, "avoid" to avoid, "preg" to preg)

	companion object {
		fun of(o: JsonObject?): Profile = if (o == null) Profile() else Profile(o["type"].str, strs(o["concerns"]), strs(o["avoid"]), o["preg"].bool)
	}
}

data class Settings(
	val times: Map<Slot, String> = mapOf(Slot.Am to "08:00", Slot.Pm to "21:30", Slot.Sh to "19:00"),
	val remind: Boolean = true,
	val askShower: Boolean = true,
	val plan: Boolean = true,
	/** showers a week, 0 = from the last four weeks */
	val per: Int = 0,
	val sportFromHealth: Boolean = true,
) {
	fun time(slot: Slot): String = times[slot] ?: "08:00"

	fun fields(): Map<String, Any?> = mapOf(
		"times" to times.mapKeys { it.key.key }, "remind" to remind, "ask_shower" to askShower, "plan" to plan, "per" to per, "sport_health" to sportFromHealth,
	)

	companion object {
		fun of(o: JsonObject?): Settings {
			if (o == null) return Settings()
			val d = Settings()
			val t = (o["times"] as? JsonObject)?.entries?.mapNotNull { (k, v) -> Slot.of(k)?.let { it to v.str } }?.filter { it.second.matches(Regex("\\d\\d:\\d\\d")) }?.toMap().orEmpty()
			fun b(k: String, def: Boolean) = (o[k] as? kotlinx.serialization.json.JsonPrimitive)?.let { it.str == "true" } ?: def
			return Settings(d.times + t, b("remind", true), b("ask_shower", true), b("plan", true), o["per"].num?.toInt() ?: 0, b("sport_health", true))
		}
	}
}
