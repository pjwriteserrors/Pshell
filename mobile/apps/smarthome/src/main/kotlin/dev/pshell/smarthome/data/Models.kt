package dev.pshell.smarthome.data

import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.isNull
import dev.pshell.lib.core.list
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

private fun JsonElement?.int(): Int? = num?.toInt()
private fun JsonElement?.strOrNull(): String? = str.ifEmpty { null }

data class Reading(val power: Double?, val voltage: Double?, val current: Double?, val today: Double?, val yesterday: Double?, val total: Double?) {
	companion object {
		fun of(json: JsonElement?): Reading? = if (json.isNull) null else
			Reading(json["power"].num, json["voltage"].num, json["current"].num, json["today"].num, json["yesterday"].num, json["total"].num)
	}
}

data class Schedule(val offAfter: Int?, val offAt: String?, val alertAbove: Double?) {
	companion object {
		val None = Schedule(null, null, null)
		fun of(json: JsonElement?) = Schedule(json["off_after"].int(), json["off_at"].strOrNull(), json["alert_above"].num)
	}
}

/** A Tasmota plug of `GET /api/smarthome` (`devices`). */
data class Plug(
	val id: String, val name: String, val host: String, val online: Boolean, val on: Boolean?, val reading: Reading?,
	val calibrated: Double?, val schedule: Schedule, val onSince: Double?, val error: String,
) {
	val watts: Double get() = if (online && on != false) reading?.power ?: 0.0 else 0.0

	companion object {
		fun of(json: JsonElement?) = Plug(
			json["id"].str, json["name"].str.ifEmpty { json["host"].str }, json["host"].str, json["online"].bool,
			json["on"].takeUnless { it.isNull }?.bool, Reading.of(json["reading"]), json["calibrated"].num, Schedule.of(json["schedule"]),
			json["on_since"].num, json["error"].str,
		)
	}
}

/**
 * A node of the canvas: a WLED strip (`kind` wled), a device of Home Assistant
 * (`ha`, its `ui` washer or vacuum for the two with a page of their own) or one
 * of the user's own. [socket] is the plug it hangs on.
 */
data class Node(
	val id: String, val kind: String, val name: String, val icon: String, val socket: String?, val host: String,
	val device: String, val ui: String, val busy: Boolean, val available: Boolean?, val head: JsonElement?, val view: JsonElement?,
) {
	val strip get() = kind == "wled"

	/** a vacuum's notes of Home Assistant that ask for something ("Clean the sensors") */
	val care: List<String> get() = view["care"].list.map { it.str }.filter { it.isNotEmpty() }

	companion object {
		fun of(json: JsonElement?): Node {
			val view = json["view"]
			return Node(
				json["id"].str, json["kind"].str, view["name"].str.ifEmpty { json["id"].str }, view["icon"].str.ifEmpty { "devices" },
				json["socket"].strOrNull(), json["host"].str, json["device"].str, view["ui"].str, view["busy"].bool,
				view["available"].takeUnless { it.isNull }?.bool, view["head"].takeUnless { it.isNull }, view,
			)
		}
	}
}

/** A meter reading of `provider.meter.readings` (newest first); [used] / [perDay] since the one before. */
data class MeterReading(val id: String, val at: Double, val kwh: Double, val old: Double?, val used: Double?, val perDay: Double?) {
	companion object {
		fun of(json: JsonElement?) = MeterReading(json["id"].str, json["at"].num ?: 0.0, json["kwh"].num ?: 0.0, json["old"].num, json["used"].num, json["per_day"].num)
	}
}

/** The billing year from the readings: [back] > 0 is a back payment, < 0 a credit. */
data class MeterYear(
	val from: String, val to: String, val kwh: Double, val soFar: Double, val cost: Double?, val payments: Double?, val paid: Double?, val back: Double?,
) {
	companion object {
		fun of(json: JsonElement?) = if (json.isNull) null else MeterYear(
			json["from"].str, json["to"].str, json["kwh"].num ?: 0.0, json["so_far"].num ?: 0.0, json["cost"].num, json["payments"].num, json["paid"].num, json["back"].num,
		)
	}
}

/** `provider.meter`: the readings, the estimate for now, kWh a day, the billing year and its months ("past", "now", "future"). */
data class Meter(
	val readings: List<MeterReading>, val now: Double?, val rate: Double?, val rest: Double?, val year: MeterYear?, val months: List<Triple<String, Double, String>>,
) {
	val last get() = readings.firstOrNull()

	companion object {
		fun of(json: JsonElement?) = if (json.isNull) null else Meter(
			json["readings"].list.map(MeterReading::of), json["now"].num, json["rate"].num, json["rest"].num, MeterYear.of(json["year"]),
			json["months"].list.map { Triple(it["month"].str, it["kwh"].num ?: 0.0, it["part"].str) },
		)
	}
}

/** A new tariff from a day on (`provider.changes`). */
data class TariffChange(val from: String, val price: Double?, val base: Double?)

data class Provider(
	val name: String, val now: Double, val today: Double, val yesterday: Double, val month: Double, val lastMonth: Double,
	val forecast: Double?, val cost: Double?, val forecastCost: Double?, val monthly: Double?, val price: Double?, val base: Double?,
	val days: List<Pair<String, Double>>, val plugs: Map<String, Double>,
	val meter: Meter? = null, val home: Double? = null, val rest: Double? = null, val yearFrom: String? = null, val changes: List<TariffChange> = emptyList(),
) {
	/** a plug's share of the month in € (price only, no base fee), null without a price */
	fun costOf(kwh: Double): Double? = price?.let { kwh * it / 100 }

	companion object {
		val Empty = Provider("", 0.0, 0.0, 0.0, 0.0, 0.0, null, null, null, null, null, null, emptyList(), emptyMap())

		fun of(json: JsonElement?) = if (json.isNull) Empty else Provider(
			json["name"].str, json["now"].num ?: 0.0, json["today"].num ?: 0.0, json["yesterday"].num ?: 0.0, json["month"].num ?: 0.0,
			json["last_month"].num ?: 0.0, json["forecast"].num, json["cost"].num, json["forecast_cost"].num, json["monthly"].num,
			json["price"].num, json["base"].num, json["days"].list.map { it["day"].str to (it["kwh"].num ?: 0.0) },
			json["plugs"].list.associate { it["id"].str to (it["kwh"].num ?: 0.0) },
			Meter.of(json["meter"]), json["home"].num, json["rest"].num, json["year_from"].strOrNull(),
			json["changes"].list.map { TariffChange(it["from"].str, it["price"].num, it["base"].num) },
		)
	}
}

data class Home(
	val plugs: List<Plug>, val nodes: List<Node>, val provider: Provider, val haConnected: Boolean, val loaded: Boolean,
) {
	val strips get() = nodes.filter { it.strip }
	val washers get() = nodes.filter { it.ui == "washer" }
	val vacuums get() = nodes.filter { it.ui == "vacuum" }
	fun plug(id: String?) = plugs.firstOrNull { it.id == id }
	fun node(id: String?) = nodes.firstOrNull { it.id == id }
	fun on(plug: String) = nodes.filter { it.socket == plug }
	val loose get() = nodes.filter { it.socket == null || plugs.none { p -> p.id == it.socket } }

	companion object {
		val Empty = Home(emptyList(), emptyList(), Provider.Empty, false, false)

		fun of(json: JsonElement?) = Home(
			json["devices"].list.map(Plug::of).filter { it.id.isNotEmpty() },
			json["nodes"].list.map(Node::of).filter { it.id.isNotEmpty() },
			Provider.of(json["provider"]),
			json["ha"]["connected"].bool,
			true,
		)
	}
}

/** One segment of a WLED state. */
data class Segment(val id: Int, val on: Boolean, val bri: Int, val col: List<Rgb>, val fx: Int, val sx: Int, val ix: Int, val pal: Int, val start: Int, val stop: Int)

/** A WLED strip's `state` (from core's event, the strip's own WebSocket or an answer). */
data class StripState(val on: Boolean, val bri: Int, val mainseg: Int, val segs: List<Segment>, val ps: Int, val live: Boolean) {
	val main: Segment? get() = segs.firstOrNull { it.id == mainseg } ?: segs.firstOrNull()

	companion object {
		fun of(json: JsonElement?): StripState? {
			if (json !is JsonObject || json["on"] == null) return null
			val segs = json["seg"].list.mapNotNull { seg ->
				if (seg["stop"].num?.toInt() == 0) return@mapNotNull null
				Segment(
					seg["id"].int() ?: 0, seg["on"].let { it.isNull || it.bool }, seg["bri"].int() ?: 255, colours(seg["col"]),
					seg["fx"].int() ?: 0, seg["sx"].int() ?: 128, seg["ix"].int() ?: 128, seg["pal"].int() ?: 0,
					seg["start"].int() ?: 0, seg["stop"].int() ?: 0,
				)
			}
			return StripState(json["on"].bool, json["bri"].int() ?: 128, json["mainseg"].int() ?: 0, segs, json["ps"].int() ?: -1, (json["lor"].int() ?: 0) > 0)
		}
	}
}

/** A source a strip can follow (wled.py SOURCES): `base` (one at a time), `show`, `act`. */
data class Source(val id: String, val kind: String, val from: String, val name: String, val icon: String)

data class Links(val base: String?, val on: List<String>, val opts: JsonObject) {
	fun follows(source: Source) = if (source.kind == "base") base == source.id else source.id in on

	companion object {
		val None = Links(null, emptyList(), JsonObject(emptyMap()))
		fun of(json: JsonElement?) = Links(json["base"].strOrNull(), json["on"].list.map { it.str }, json["opts"] as? JsonObject ?: JsonObject(emptyMap()))
	}
}

data class Preset(val id: Int, val name: String)

/** `GET /api/smarthome/nodes/<id>/wled`: what the strip page needs besides the state. */
data class StripDetail(
	val effects: List<String>, val palettes: List<String>, val presets: List<Preset>, val links: Links, val sources: List<Source>,
	val used: List<Pair<Int, Int>>, val leds: Int?, val ip: String, val name: String, val layer: String?, val online: Boolean,
) {
	companion object {
		fun of(json: JsonElement?) = StripDetail(
			json["effects"].list.map { it.str }, json["palettes"].list.map { it.str },
			(json["presets"] as? JsonObject).orEmpty().mapNotNull { (key, value) ->
				val id = key.toIntOrNull() ?: return@mapNotNull null
				val name = value["n"].str
				if (id == 0 || (name.isEmpty() && value["on"] == null)) null else Preset(id, name.ifEmpty { "Preset $id" })
			}.sortedBy { it.id },
			Links.of(json["links"]),
			json["sources"].list.map { Source(it["id"].str, it["kind"].str, it["from"].str, it["name"].str, it["icon"].str) },
			json["used"].list.mapNotNull { u -> u["fx"].int()?.let { it to (u["n"].int() ?: 0) } },
			json["info"]["count"].int(), json["info"]["ip"].str, json["info"]["name"].str, json["layer"].strOrNull(), json["online"].bool,
		)
	}
}

/** Effects for the strip page: the most used first (core counts per strip), then the usual ones. */
object Effects {
	val USUAL = listOf("Solid", "Colorwaves", "Breathe", "Aurora", "Rainbow", "Fire 2012", "Pacifica", "Twinklefox")

	fun mostUsed(effects: List<String>, used: List<Pair<Int, Int>>, current: Int?, count: Int = 4): List<Int> {
		val out = LinkedHashSet<Int>()
		used.sortedByDescending { it.second }.map { it.first }.filter { it in effects.indices }.forEach { out += it }
		for (name in USUAL) effects.indexOfFirst { it.equals(name, ignoreCase = true) }.takeIf { it >= 0 }?.let { out += it }
		val top = out.take(count).toMutableList()
		if (current != null && current in effects.indices && current !in top) top[top.lastIndex.coerceAtLeast(0)] = current
		return top
	}

	/** WLED's names carry flags after `@` (`Name@Speed,…`); only the name is shown */
	fun name(raw: String) = raw.substringBefore('@')

	fun search(effects: List<String>, query: String): List<Int> {
		val q = query.trim().lowercase()
		return effects.indices.filter { effects[it] != "RSVD" && effects[it] != "-" }
			.filter { q.isEmpty() || name(effects[it]).lowercase().contains(q) }
			.sortedBy { name(effects[it]).lowercase() }
	}
}

/** A PC's OpenRGB devices (the shell's topic `lighting`). */
data class Lighting(
	val enabled: Boolean, val devices: List<RgbDevice>, val output: String, val outputs: List<String>, val fps: Int, val smoothing: Double,
	val scanning: Boolean, val liveRunning: Boolean,
) {
	/** the mode most devices show */
	val mode: String get() = devices.filter { it.present }.groupingBy { it.mode }.eachCount().maxByOrNull { it.value }?.key ?: "off"

	companion object {
		fun of(json: JsonElement?): Lighting? = if (json.isNull) null else Lighting(
			json["enabled"].bool,
			json["devices"].list.map { RgbDevice(it["id"].str, it["name"].str, it["kind"].str, it["present"].bool, it["mode"].str) },
			json["output"].str, json["outputs"].list.map { it.str }, json["fps"].int() ?: 15, json["smoothing"].num ?: 0.5,
			json["scanning"].bool, json["liveRunning"].bool,
		)
	}
}

data class RgbDevice(val id: String, val name: String, val kind: String, val present: Boolean, val mode: String)

/** A notice of core for the phone (`GET /api/smarthome/notices`). */
data class Notice(val id: String, val at: Double, val kind: String, val title: String, val text: String, val node: String) {
	companion object {
		/** the printer's notices: the Printer app shows those */
		val PRINTER = setOf("print_done", "print_failed", "spool_swap_soon", "spool_swap", "filament_low")

		fun of(json: JsonElement?) = Notice(json["id"].str, json["at"].num ?: 0.0, json["kind"].str, json["title"].str, json["text"].str, json["node"].str)
	}
}

/** The printer in short (core's `printer`), for Home's link to the Printer app. */
data class PrinterBrief(val configured: Boolean, val online: Boolean, val printing: Boolean, val paused: Boolean, val progress: Double) {
	companion object {
		fun of(json: JsonElement?): PrinterBrief? = if (json.isNull || json !is JsonObject) null else
			PrinterBrief(json["configured"].bool, json["online"].bool, json["printing"].bool, json["paused"].bool, json["progress"].num ?: 0.0)
	}
}

fun JsonElement?.intOr(default: Int) = this.num?.toInt() ?: default

fun jsonOf(vararg pairs: Pair<String, Any?>): JsonObject = JsonObject(pairs.associate { (key, value) -> key to json(value) })

fun json(value: Any?): JsonElement = when (value) {
	null -> JsonNull
	is JsonElement -> value
	is Boolean -> JsonPrimitive(value)
	is Number -> JsonPrimitive(value)
	is String -> JsonPrimitive(value)
	is Rgb -> value.json()
	is Map<*, *> -> JsonObject(value.entries.associate { it.key.toString() to json(it.value) })
	is Iterable<*> -> kotlinx.serialization.json.JsonArray(value.map(::json))
	else -> JsonPrimitive(value.toString())
}
