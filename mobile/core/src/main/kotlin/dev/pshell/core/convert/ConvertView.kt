package dev.pshell.core.convert

import dev.pshell.lib.ui.tr
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** A table of rates: units of each code per euro, of [date] (the table's day), fetched at [at] (ms). */
data class Rates(val date: String, val rates: Map<String, Double>, val at: Long = 0)

/** How netcore's search shows an answer of [Convert]. */
object ConvertView {
	private val signs = Convert.SIGNS.entries.associate { (sign, code) -> code.uppercase(Locale.ROOT) to sign }
	private val numeric = Regex("^-?[\\d\\u202F]+(\\.\\d+)?(e[-+]\\d+)?$")
	private val invariant = setOf("yen", "won", "baht", "yuan", "rand", "đồng", "rupiah", "Mach", "horsepower", "real")

	/** What was converted, spelled out: "100 US dollars", "72 °F", "Decimal 255". */
	fun from(result: Convert.Result, decimal: Char = mark()): String {
		val input = if (numeric.matches(result.input)) result.input.replace('.', decimal) else result.input
		return when (result.kind) {
			"Number" -> "${tr(result.fromName)} ${result.input}"
			"Time" -> if (result.fromSymbol.isEmpty()) result.input else "$input ${if (result.input == "1") result.fromName else plural(result.fromName)}"
			"Temperature" -> "$input ${result.fromSymbol}"
			else -> "$input ${if (result.input == "1") result.fromName else plural(result.fromName)}"
		}
	}

	fun mark(): Char = java.text.DecimalFormatSymbols.getInstance().decimalSeparator

	fun plural(name: String): String {
		if (name == "Euro") return "euros"
		if (name == "Pound sterling") return "pounds sterling"
		// "kilometres per hour", "millimetre of mercury": the first word counts
		Regex(" (per|of) ").find(name)?.let { join ->
			val head = name.substring(0, join.range.first)
			return (if (head.endsWith("s")) head else plural(head)) + name.substring(join.range.first)
		}
		val words = name.split(" ")
		val last = words.last()
		val many = when {
			name.uppercase(Locale.ROOT) == name -> last
			last in invariant || last.endsWith("s") -> last
			last == "foot" -> "feet"
			last.endsWith("ch") || last.endsWith("sh") || last.endsWith("x") -> last + "es"
			else -> last + "s"
		}
		return (words.dropLast(1) + many).joinToString(" ")
	}

	/** A row as the phone writes it: its decimal mark, € for EUR. */
	fun shown(row: Convert.Row, decimal: Char = mark()): String {
		val text = if (numeric.matches(row.text)) row.text.replace('.', decimal) else row.text
		val symbol = signs[row.symbol] ?: row.symbol
		return "$text $symbol".trim()
	}

	/** The PC's table (`convert` `rates`): { date, rates: { code: per euro } }. */
	fun rates(json: JsonElement?): Rates? {
		val table = (json as? JsonObject)?.get("rates") as? JsonObject ?: return null
		val rates = LinkedHashMap<String, Double>()
		for ((code, value) in table) {
			val rate = (value as? JsonPrimitive)?.takeIf { !it.isString }?.doubleOrNull ?: continue
			if (rate > 0) rates[code] = rate
		}
		if (rates.isEmpty()) return null
		rates["eur"] = 1.0
		return Rates((json["date"] as? JsonPrimitive)?.contentOrNull.orEmpty(), rates, System.currentTimeMillis())
	}

	/** A shell without `rates`: its answer to "1 eur" lists what one euro is in every listed currency. */
	fun fromRows(json: JsonElement?): Rates? {
		val answer = json as? JsonObject ?: return null
		if ((answer["ok"] as? JsonPrimitive)?.booleanOrNull != true || (answer["money"] as? JsonPrimitive)?.booleanOrNull != true) return null
		val rates = linkedMapOf("eur" to 1.0)
		for (row in (answer["rows"] as? JsonArray).orEmpty()) {
			val code = ((row as? JsonObject)?.get("symbol") as? JsonPrimitive)?.contentOrNull?.lowercase(Locale.ROOT) ?: continue
			val value = (row["value"] as? JsonPrimitive)?.doubleOrNull ?: continue
			if (value > 0) rates[code] = value
		}
		return if (rates.size > 1) Rates("", rates, System.currentTimeMillis()) else null
	}

	/** "Rate of today 14:00", "Rate of 8 Dec" */
	fun rateLine(rates: Rates, now: Long = System.currentTimeMillis()): String {
		val day = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT)
		val today = day.format(Date(now))
		val of = rates.date.ifEmpty { day.format(Date(rates.at)) }
		if (of == today && rates.at > 0) return tr("Rate of today %s", SimpleDateFormat("HH:mm", Locale.ROOT).format(Date(rates.at)))
		val date = runCatching { day.parse(of) }.getOrNull() ?: return tr("Rate of %s", of)
		return tr("Rate of %s", SimpleDateFormat("d MMM", dev.pshell.lib.ui.Lang.locale).format(date))
	}
}
