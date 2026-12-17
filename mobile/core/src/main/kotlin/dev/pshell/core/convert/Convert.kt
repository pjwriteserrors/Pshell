package dev.pshell.core.convert

import dev.pshell.lib.ui.tr
import java.math.BigDecimal
import java.math.BigInteger
import java.math.MathContext
import java.math.RoundingMode
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.ln

/**
 * The PC launcher's converter (core/lib/Convert.js) on the phone, rule for
 * rule, so both answer alike: `5 kg in lb`, `72 f c`, `100 usd eur`,
 * `1/2 cup ml`, `0xff`, `255 in hex`, `14:30+2h`. Units and number bases need
 * nothing; money needs [rates] (units per euro), else the answer is
 * `money = true` and waits. Tested against the PC's own answers
 * (src/test/resources/convert-cases.json, made with node from Convert.js).
 */
object Convert {
	class Unit(
		val symbol: String,
		val name: String,
		/** times this is the kind's base; null when it is no factor (temperatures, fuel) */
		val factor: Double?,
		val to: (Double) -> Double,
		val from: (Double) -> Double,
		val names: List<String>,
		val listed: Boolean,
	) {
		var kind = ""
	}

	class Kind(val id: String, val name: String, val units: List<Unit>) {
		val exact = LinkedHashMap<String, Unit>()
		val loose = LinkedHashMap<String, Unit>()

		init {
			// what is listed wins a name another unit of the kind also goes by
			for (made in units) {
				made.kind = id
				for (name in made.names) {
					exact.putIfAbsent(name, made)
					loose.putIfAbsent(name.lowercase(Locale.ROOT), made)
				}
			}
		}
	}

	data class Row(val value: Double, val plain: String, val text: String, val symbol: String, val name: String)

	/** [exact]: the first row is the target that was asked for; [money]: a currency (or one that waits for rates when not [ok]) */
	data class Result(
		val ok: Boolean,
		val kind: String = "",
		val input: String = "",
		val fromSymbol: String = "",
		val fromName: String = "",
		val exact: Boolean = false,
		val rows: List<Row> = emptyList(),
		val note: String = "",
		val money: Boolean = false,
		val message: String = "",
	)

	private fun lin(symbol: String, name: String, factor: Double, aliases: List<String> = emptyList(), listed: Boolean = true) =
		Unit(symbol, name, factor, { it * factor }, { it / factor }, listOf(symbol, name) + aliases, listed)

	private fun fn(symbol: String, name: String, to: (Double) -> Double, from: (Double) -> Double, aliases: List<String>) =
		Unit(symbol, name, null, to, from, listOf(symbol, name) + aliases, true)

	private fun l(vararg names: String) = names.toList()

	private fun kinds(): List<Kind> = listOf(
		Kind("length", "Length", listOf(
			lin("mm", "millimetre", 1e-3, l("millimeter", "millimeters", "millimetres")),
			lin("cm", "centimetre", 1e-2, l("centimeter", "centimeters", "centimetres", "zentimeter")),
			lin("m", "metre", 1.0, l("meter", "meters", "metres")),
			lin("km", "kilometre", 1e3, l("kilometer", "kilometers", "kilometres")),
			lin("in", "inch", 0.0254, l("inches", "zoll", "\"")),
			lin("ft", "foot", 0.3048, l("feet", "fuß", "fuss", "'")),
			lin("yd", "yard", 0.9144, l("yards")),
			lin("mi", "mile", 1609.344, l("miles", "meile", "meilen")),
			lin("nmi", "nautical mile", 1852.0, l("nautical miles", "seemeile", "seemeilen", "sm"), false),
			lin("dm", "decimetre", 0.1, l("decimeter", "dezimeter"), false),
			lin("µm", "micrometre", 1e-6, l("um", "micrometer", "micron", "mikrometer"), false),
			lin("nm", "nanometre", 1e-9, l("nanometer"), false),
			lin("ly", "light year", 9.4607304725808e15, l("light years", "lightyear", "lichtjahr", "lichtjahre"), false),
			lin("au", "astronomical unit", 149597870700.0, l("ae"), false),
		)),
		Kind("mass", "Weight", listOf(
			lin("mg", "milligram", 1e-6, l("milligrams", "milligramm")),
			lin("g", "gram", 1e-3, l("grams", "gramm")),
			lin("kg", "kilogram", 1.0, l("kilograms", "kilogramm", "kilo", "kilos")),
			lin("t", "tonne", 1e3, l("tonnes", "tonnen", "metric ton", "metric tons")),
			lin("oz", "ounce", 0.028349523125, l("ounces", "unze", "unzen")),
			lin("lb", "pound", 0.45359237, l("lbs", "pounds")),
			lin("st", "stone", 6.35029318, l("stones")),
			lin("µg", "microgram", 1e-9, l("ug", "mcg", "mikrogramm"), false),
			lin("Pfund", "German pound", 0.5, l("pfund"), false),
			lin("ton", "US ton", 907.18474, l("tons", "short ton", "us ton"), false),
			lin("ct", "carat", 2e-4, l("carats", "karat"), false),
		)),
		Kind("volume", "Volume", listOf(
			lin("ml", "millilitre", 1e-3, l("milliliter", "milliliters", "millilitres")),
			lin("l", "litre", 1.0, l("liter", "liters", "litres")),
			lin("m³", "cubic metre", 1e3, l("m3", "cbm", "kubikmeter", "cubic meter", "cubic meters")),
			lin("tsp", "teaspoon", 0.00492892159375, l("teaspoons", "tl", "teelöffel")),
			lin("tbsp", "tablespoon", 0.01478676478125, l("tablespoons", "el", "esslöffel")),
			lin("cup", "US cup", 0.2365882365, l("cups", "tasse", "tassen")),
			lin("fl oz", "US fluid ounce", 0.0295735295625, l("floz", "fluid ounce", "fluid ounces", "oz")),
			lin("pt", "US pint", 0.473176473, l("pint", "pints")),
			lin("gal", "US gallon", 3.785411784, l("gallon", "gallons", "gallone", "gallonen")),
			lin("cl", "centilitre", 1e-2, l("centiliter", "zentiliter"), false),
			lin("dl", "decilitre", 0.1, l("deciliter", "deziliter"), false),
			lin("hl", "hectolitre", 100.0, l("hektoliter", "hectoliter"), false),
			lin("cm³", "cubic centimetre", 1e-3, l("cm3", "cc", "ccm"), false),
			lin("qt", "US quart", 0.946352946, l("quart", "quarts"), false),
			lin("UK pt", "imperial pint", 0.56826125, l("uk pt", "uk pint", "imperial pint"), false),
			lin("UK gal", "imperial gallon", 4.54609, l("uk gal", "uk gallon", "imperial gallon"), false),
		)),
		Kind("area", "Area", listOf(
			lin("cm²", "square centimetre", 1e-4, l("cm2", "qcm", "sq cm")),
			lin("m²", "square metre", 1.0, l("m2", "qm", "sqm", "sq m", "quadratmeter")),
			lin("km²", "square kilometre", 1e6, l("km2", "qkm", "sq km", "quadratkilometer")),
			lin("ha", "hectare", 1e4, l("hectares", "hektar")),
			lin("ft²", "square foot", 0.09290304, l("ft2", "sqft", "sq ft", "square feet")),
			lin("ac", "acre", 4046.8564224, l("acres")),
			lin("mi²", "square mile", 2589988.110336, l("mi2", "sqmi", "sq mi", "square miles")),
			lin("mm²", "square millimetre", 1e-6, l("mm2", "qmm", "sq mm"), false),
			lin("in²", "square inch", 0.00064516, l("in2", "sqin", "sq in", "square inches"), false),
			lin("yd²", "square yard", 0.83612736, l("yd2", "sqyd", "sq yd", "square yards"), false),
		)),
		Kind("temperature", "Temperature", listOf(
			fn("°C", "Celsius", { it + 273.15 }, { it - 273.15 }, l("c", "grad")),
			fn("°F", "Fahrenheit", { (it + 459.67) * 5 / 9 }, { it * 9 / 5 - 459.67 }, l("f")),
			fn("K", "Kelvin", { it }, { it }, l()),
		)),
		Kind("speed", "Speed", listOf(
			lin("km/h", "kilometres per hour", 1 / 3.6, l("kmh", "kph", "km per hour")),
			lin("m/s", "metres per second", 1.0, l("mps", "m per second")),
			lin("mph", "miles per hour", 0.44704, l("mi/h", "miles per hour")),
			lin("kn", "knot", 1852.0 / 3600, l("knots", "kt", "kts", "knoten")),
			lin("ft/s", "feet per second", 0.3048, l("fps"), false),
			lin("Mach", "Mach", 343.0, l("mach"), false),
		)),
		Kind("time", "Time", listOf(
			lin("ms", "millisecond", 1e-3, l("milliseconds", "millisekunde", "millisekunden")),
			lin("s", "second", 1.0, l("sec", "secs", "seconds", "sekunde", "sekunden")),
			lin("min", "minute", 60.0, l("mins", "minutes", "minuten")),
			lin("h", "hour", 3600.0, l("hr", "hrs", "hours", "stunde", "stunden", "std")),
			lin("d", "day", 86400.0, l("days", "tag", "tage")),
			lin("wk", "week", 604800.0, l("weeks", "woche", "wochen")),
			lin("mo", "month", 2629746.0, l("months", "monat", "monate")),
			lin("yr", "year", 31556952.0, l("y", "yrs", "years", "jahr", "jahre")),
			lin("µs", "microsecond", 1e-6, l("us", "mikrosekunde"), false),
			lin("ns", "nanosecond", 1e-9, l("nanosekunde"), false),
		)),
		Kind("data", "Data", listOf(
			lin("B", "byte", 1.0, l("bytes")),
			lin("kB", "kilobyte", 1e3, l("KB", "kilobytes")),
			lin("MB", "megabyte", 1e6, l("megabytes")),
			lin("GB", "gigabyte", 1e9, l("gigabytes")),
			lin("TB", "terabyte", 1e12, l("terabytes")),
			lin("KiB", "kibibyte", 1024.0, l("kibibytes")),
			lin("MiB", "mebibyte", 1048576.0, l("mebibytes")),
			lin("GiB", "gibibyte", 1073741824.0, l("gibibytes")),
			lin("Mbit", "megabit", 125000.0, l("Mb", "megabits")),
			lin("bit", "bit", 0.125, l("b", "bits"), false),
			lin("kbit", "kilobit", 125.0, l("kb", "kilobits"), false),
			lin("Gbit", "gigabit", 125000000.0, l("Gb", "gigabits"), false),
			lin("PB", "petabyte", 1e15, l("petabytes"), false),
			lin("TiB", "tebibyte", 1099511627776.0, l("tebibytes"), false),
		)),
		Kind("pressure", "Pressure", listOf(
			lin("bar", "bar", 1e5),
			lin("hPa", "hectopascal", 100.0, l("mbar", "millibar", "hektopascal")),
			lin("kPa", "kilopascal", 1e3),
			lin("psi", "pounds per square inch", 6894.757293168),
			lin("atm", "atmosphere", 101325.0, l("atmosphäre")),
			lin("mmHg", "millimetre of mercury", 133.322387415, l("torr")),
			lin("Pa", "pascal", 1.0, l(), false),
			lin("MPa", "megapascal", 1e6, l(), false),
		)),
		Kind("energy", "Energy", listOf(
			lin("J", "joule", 1.0, l("joules")),
			lin("kJ", "kilojoule", 1e3, l("kilojoules")),
			lin("cal", "calorie", 4.184, l("calories", "kalorie", "kalorien")),
			lin("kcal", "kilocalorie", 4184.0, l("kilocalories", "kilokalorie", "kilokalorien")),
			lin("Wh", "watt hour", 3600.0, l("wattstunde", "wattstunden")),
			lin("kWh", "kilowatt hour", 3.6e6, l("kilowattstunde", "kilowattstunden")),
			lin("MJ", "megajoule", 1e6, l(), false),
			lin("MWh", "megawatt hour", 3.6e9, l(), false),
			lin("BTU", "British thermal unit", 1055.05585262, l(), false),
			lin("eV", "electronvolt", 1.602176634e-19, l(), false),
		)),
		Kind("power", "Power", listOf(
			lin("W", "watt", 1.0, l("watts")),
			lin("kW", "kilowatt", 1e3, l("kilowatts")),
			lin("PS", "metric horsepower", 735.49875, l("ps")),
			lin("hp", "horsepower", 745.69987158227, l("horsepower")),
			lin("MW", "megawatt", 1e6, l("megawatts"), false),
		)),
		Kind("angle", "Angle", listOf(
			lin("°", "degree", PI / 180, l("deg", "degree", "degrees")),
			lin("rad", "radian", 1.0, l("radians")),
			lin("gon", "gradian", PI / 200, l("gradians")),
			lin("turn", "turn", 2 * PI, l("turns")),
		)),
		Kind("fuel", "Fuel", listOf(
			fn("l/100km", "litres per 100 km", { 100 / it }, { 100 / it }, l("l/100 km", "l per 100km")),
			lin("km/l", "kilometres per litre", 1.0, l("kml")),
			lin("mpg", "miles per US gallon", 0.425143707),
			lin("UK mpg", "miles per imperial gallon", 0.35400619, l("uk mpg", "mpg uk")),
		)),
	)

	private val KINDS = kinds()
	private val TIME_KIND = KINDS.first { it.id == "time" }

	/** code, name, what else it is called, listed without a target */
	private class Currency(val code: String, val name: String, val aliases: List<String>, val listed: Boolean)

	private val CURRENCIES = listOf(
		Currency("eur", "Euro", l("euro", "euros", "€"), true),
		Currency("usd", "US dollar", l("dollar", "dollars", "us dollar", "us dollars", "$"), true),
		Currency("gbp", "Pound sterling", l("pound", "pounds", "pound sterling", "pfund sterling", "quid", "£"), true),
		Currency("chf", "Swiss franc", l("franc", "francs", "franken"), true),
		Currency("jpy", "Japanese yen", l("yen", "¥"), true),
		Currency("cad", "Canadian dollar", l(), true),
		Currency("aud", "Australian dollar", l(), true),
		Currency("cny", "Chinese yuan", l("yuan", "rmb", "renminbi"), true),
		Currency("sek", "Swedish krona", l(), true),
		Currency("nok", "Norwegian krone", l(), true),
		Currency("dkk", "Danish krone", l(), true),
		Currency("pln", "Polish złoty", l("zloty", "złoty"), true),
		Currency("czk", "Czech koruna", l(), true),
		Currency("try", "Turkish lira", l("lira"), true),
		Currency("inr", "Indian rupee", l("rupee", "rupees", "₹"), true),
		Currency("btc", "Bitcoin", l("bitcoin", "bitcoins", "₿"), true),
		Currency("eth", "Ether", l("ether", "ethereum"), false),
		Currency("nzd", "New Zealand dollar", l(), false),
		Currency("huf", "Hungarian forint", l("forint"), false),
		Currency("ron", "Romanian leu", l(), false),
		Currency("bgn", "Bulgarian lev", l(), false),
		Currency("isk", "Icelandic króna", l(), false),
		Currency("rub", "Russian rouble", l("rouble", "ruble", "rubel", "₽"), false),
		Currency("uah", "Ukrainian hryvnia", l("hryvnia", "₴"), false),
		Currency("krw", "South Korean won", l("won", "₩"), false),
		Currency("brl", "Brazilian real", l("real"), false),
		Currency("mxn", "Mexican peso", l(), false),
		Currency("zar", "South African rand", l("rand"), false),
		Currency("hkd", "Hong Kong dollar", l(), false),
		Currency("sgd", "Singapore dollar", l(), false),
		Currency("thb", "Thai baht", l("baht", "฿"), false),
		Currency("idr", "Indonesian rupiah", l("rupiah"), false),
		Currency("php", "Philippine peso", l("₱"), false),
		Currency("myr", "Malaysian ringgit", l("ringgit"), false),
		Currency("vnd", "Vietnamese đồng", l("dong", "₫"), false),
		Currency("ils", "Israeli shekel", l("shekel", "₪"), false),
		Currency("aed", "UAE dirham", l("dirham"), false),
		Currency("sar", "Saudi riyal", l("riyal"), false),
		Currency("egp", "Egyptian pound", l(), false),
		Currency("ltc", "Litecoin", l("litecoin"), false),
		Currency("xmr", "Monero", l("monero"), false),
		Currency("sol", "Solana", l("solana"), false),
		Currency("doge", "Dogecoin", l("dogecoin"), false),
	)

	val SIGNS = mapOf(
		"$" to "usd", "€" to "eur", "£" to "gbp", "¥" to "jpy", "₹" to "inr", "₿" to "btc", "₽" to "rub",
		"₩" to "krw", "₪" to "ils", "₴" to "uah", "฿" to "thb", "₱" to "php", "₫" to "vnd",
	)
	private val BASES = mapOf("hex" to 16, "dec" to 10, "oct" to 8, "bin" to 2)
	private val BASE_NAMES = mapOf("hex" to "Hexadecimal", "dec" to "Decimal", "oct" to "Octal", "bin" to "Binary")
	private val JOINS = listOf("in", "to", "as", "into", "nach", "zu", "auf", "=")

	/** JavaScript's \s, which Java's is not (ASCII only); no inline flags, ICU on Android takes these as they are */
	private const val S = "[\\s\\u00A0\\u1680\\u2000-\\u200A\\u2028\\u2029\\u202F\\u205F\\u3000\\uFEFF]"
	private const val NARROW = " "
	private const val MAX_SAFE = 9007199254740991L

	fun trim(text: String): String = text.replace(Regex("^$S+|$S+$"), "")

	private fun lower(text: String) = text.lowercase(Locale.ROOT)

	/** rates: units of each code per euro */
	fun money(rates: Map<String, Double>): Kind {
		val known = HashSet<String>()
		val units = ArrayList<Unit>()
		for (spec in CURRENCIES) {
			val rate = rates[spec.code] ?: continue
			if (!(rate > 0)) continue
			known += spec.code
			units += lin(spec.code.uppercase(Locale.ROOT), spec.name, 1 / rate, listOf(spec.code) + spec.aliases, spec.listed)
		}
		for ((code, rate) in rates)
			if (code !in known && rate > 0 && Regex("^[a-z]{3,5}$").matches(code)) units += lin(code.uppercase(Locale.ROOT), code.uppercase(Locale.ROOT), 1 / rate, emptyList(), false)
		return Kind("currency", "Currency", units)
	}

	fun isMoney(name: String): Boolean {
		val wanted = lower(clean(name))
		return CURRENCIES.any { it.code == wanted || wanted in it.aliases }
	}

	private fun clean(name: String): String =
		trim(name).replace(Regex("$S+"), " ").replace(Regex("\\^([23])$"), "$1").replace(Regex("\\.$"), "")

	private fun lookup(kind: Kind, name: String): Unit? {
		val wanted = clean(name)
		if (wanted.isEmpty()) return null
		kind.exact[wanted]?.let { return it }
		val low = lower(wanted)
		val forms = listOf(
			low, low.replaceFirst("²", "2").replaceFirst("³", "3"), low.replace(Regex("s$"), ""), low.replace(Regex("e?n$"), ""),
		)
		for (form in forms) kind.loose[form]?.let { return it }
		return null
	}

	/** JavaScript's Number() of what is left of a number: "" is 0, anything else not a number NaN */
	private fun jsNumber(text: String): Double {
		val value = trim(text)
		if (value.isEmpty()) return 0.0
		if (!Regex("^[-+]?(\\d+\\.?\\d*|\\.\\d+)([eE][-+]?\\d+)?$").matches(value)) return Double.NaN
		return value.toDouble()
	}

	fun number(text: String): Double {
		var value = text.replace(Regex("[' _]"), "")
		val comma = value.lastIndexOf(',')
		val dot = value.lastIndexOf('.')
		if (comma >= 0 && dot >= 0)
			value = if (comma > dot) value.replace(".", "").replaceFirst(",", ".") else value.replace(",", "")
		else if (comma >= 0)
			value = if (value.indexOf(',') == comma) value.replaceFirst(",", ".") else value.replace(",", "")
		else if (dot >= 0 && value.indexOf('.') != dot)
			value = value.replace(".", "")
		return jsNumber(value)
	}

	/** 1234567.891 → "1 234 567.891" (narrow spaces) */
	fun grouped(text: String): String {
		val parts = text.split(".").toMutableList()
		if (text.contains('e') || parts[0].replaceFirst("-", "").length < 5) return text
		val sign = if (parts[0].startsWith("-")) "-" else ""
		val digits = parts[0].removePrefix("-")
		val out = StringBuilder()
		digits.forEachIndexed { index, char ->
			if (index > 0 && (digits.length - index) % 3 == 0) out.append(NARROW)
			out.append(char)
		}
		parts[0] = sign + out
		return parts.joinToString(".")
	}

	/** JavaScript's String(number) of a value with at most [digits] significant digits */
	private fun jsString(value: Double, digits: Int = 15): String {
		if (value.isNaN()) return "NaN"
		if (value.isInfinite()) return if (value > 0) "Infinity" else "-Infinity"
		if (value == 0.0) return "0"
		val exact = BigDecimal(value).round(MathContext(digits, RoundingMode.HALF_UP)).stripTrailingZeros()
		val sign = if (exact.signum() < 0) "-" else ""
		val unscaled = exact.unscaledValue().abs().toString()
		val k = unscaled.length
		val n = k - exact.scale()
		return sign + when {
			n in k..21 -> unscaled + "0".repeat(n - k)
			n in 1..21 -> unscaled.substring(0, n) + "." + unscaled.substring(n)
			n in -5..0 -> "0." + "0".repeat(-n) + unscaled
			else -> {
				val exponent = n - 1
				(if (k == 1) unscaled else unscaled[0] + "." + unscaled.substring(1)) + "e" + (if (exponent >= 0) "+" else "-") + abs(exponent)
			}
		}
	}

	/** String(Number(value.toPrecision(digits))) */
	private fun precise(value: Double, digits: Int) = jsString(value, digits)

	private fun fixed2(value: Double): String = BigDecimal(value).setScale(2, RoundingMode.HALF_UP).toPlainString()

	fun plain(value: Double, kind: String): String {
		if (!value.isFinite()) return ""
		if (kind == "currency" && abs(value) >= 1 && abs(value) < 1e15) return fixed2(value)
		return precise(value, if (kind == "currency") 4 else 7)
	}

	private fun row(value: Double, made: Unit): Row {
		val text = plain(value, made.kind)
		return Row(value, text, grouped(text), made.symbol, made.name)
	}

	// `0xff`, `255 in hex`, `1010 bin dec`
	private fun based(text: String): Result? {
		val low = trim(lower(text))
		var from: String
		var digits: String
		var target: String
		val prefixed = Regex("^(0x[0-9a-f]+|0b[01]+|0o[0-7]+)(?:$S+(?:(?:in|to|as)$S+)?(hex|dec|oct|bin))?$").find(low)
		val named = Regex("^([0-9a-f]+)$S+(hex|dec|oct|bin)(?:$S+(?:(?:in|to|as)$S+)?(hex|dec|oct|bin))?$").find(low)
		val decimal = Regex("^(\\d+)$S+(?:in|to|as)$S+(hex|oct|bin)$").find(low)
		when {
			prefixed != null -> {
				from = mapOf('x' to "hex", 'b' to "bin", 'o' to "oct").getValue(prefixed.groupValues[1][1])
				digits = prefixed.groupValues[1].substring(2)
				target = prefixed.groupValues[2]
			}
			named != null -> {
				from = named.groupValues[2]
				digits = named.groupValues[1]
				target = named.groupValues[3]
			}
			decimal != null -> {
				from = "dec"
				digits = decimal.groupValues[1]
				target = decimal.groupValues[2]
			}
			else -> return null
		}
		val base = BASES.getValue(from)
		val valid = Regex("^[" + "0123456789abcdef".substring(0, base) + "]+$").matches(digits)
		val value = if (valid) BigInteger(digits, base) else null
		if (value == null || value > BigInteger.valueOf(MAX_SAFE)) return Result(false, message = tr("%s is no %s number", digits, from))
		val long = value.toLong()
		val rows = listOf("dec", "hex", "bin", "oct").filter { it != from }.map {
			val written = long.toString(BASES.getValue(it))
			Row(long.toDouble(), written, written, it, BASE_NAMES.getValue(it))
		}.sortedBy { if (it.symbol == target) 0 else 1 }
		return Result(true, "Number", digits, from, BASE_NAMES.getValue(from), target.isNotEmpty(), rows, "")
	}

	// clock times: `14:30+2h`, `9:00 + 1h30 - 15min`, `now + 90 min`, `4pm+3h`,
	// `17:00-8:30` (how long from one to the other)
	private val TIME = Regex("^(?:(now|jetzt)|(\\d{1,2})(?::(\\d{2}))?(?::(\\d{2}))?$S*(am|pm|a\\.m\\.|p\\.m\\.)?$S*(?:uhr)?)", RegexOption.IGNORE_CASE)

	private class At(val seconds: Int, val now: Boolean, val length: Int, val colon: Boolean = false)
	private class Span(val seconds: Double, val length: Int)

	private fun clockAt(text: String, now: Int): At? {
		val match = TIME.find(text) ?: return null
		if (trim(match.value).isEmpty()) return null
		if (match.groups[1] != null) return At(now / 60 * 60, true, match.value.length)
		val half = lower(match.groups[5]?.value.orEmpty()).replace(".", "")
		// a bare number is no time
		if (match.groups[3] == null && half.isEmpty() && !Regex("uhr$S*$", RegexOption.IGNORE_CASE).containsMatchIn(match.value)) return null
		var hours = match.groupValues[2].toInt()
		val minutes = match.groups[3]?.value?.toInt() ?: 0
		val seconds = match.groups[4]?.value?.toInt() ?: 0
		if (minutes > 59 || seconds > 59) return null
		if (half.isNotEmpty()) {
			if (hours < 1 || hours > 12) return null
			hours = hours % 12 + if (half == "pm") 12 else 0
		} else if (hours > 24) {
			return null
		}
		return At(hours * 3600 + minutes * 60 + seconds, false, match.value.length, match.groups[3] != null && half.isEmpty())
	}

	// `2h30`, `1.5 h`, `2 h 15 min`, `90min`, `1 day` → seconds, or null
	private fun clockSpan(text: String): Span? {
		val piece = Regex("^$S*(\\d+(?:[.,]\\d+)?)$S*([a-zA-Zµ]+)?")
		var rest = text
		var total = 0.0
		var last: Unit? = null
		var any = false
		while (trim(rest).isNotEmpty() && !Regex("^$S*[-+]").containsMatchIn(rest)) {
			val match = piece.find(rest) ?: return null
			val value = number(match.groupValues[1])
			val name = match.groups[2]?.value
			val made = when {
				name != null -> (if (lower(name) == "m") TIME_KIND.exact["min"] else lookup(TIME_KIND, name)) ?: return null
				last?.symbol == "h" -> TIME_KIND.exact.getValue("min")
				last?.symbol == "min" -> TIME_KIND.exact.getValue("s")
				else -> return null
			}
			total += made.to(value)
			last = made
			any = true
			rest = rest.substring(match.value.length)
		}
		return if (any) Span(total, text.length - rest.length) else null
	}

	private fun two(value: Long) = (if (value < 10) "0" else "") + value

	private fun clockText(seconds: Double, twelve: Boolean = false): String {
		val whole = Math.round(seconds)
		val hours = floor(whole / 3600.0).toLong()
		val minutes = floor(whole / 60.0).toLong() % 60
		val rest = whole % 60
		val tail = two(minutes) + if (rest > 0) ":" + two(rest) else ""
		if (!twelve) return two(hours) + ":" + tail
		return "${if (hours % 12 == 0L) 12 else hours % 12}:$tail${if (hours < 12) " AM" else " PM"}"
	}

	private fun spanText(seconds: Double): String {
		var left = Math.round(abs(seconds))
		val parts = ArrayList<String>()
		for ((step, unit) in listOf(86400L to "d", 3600L to "h", 60L to "min", 1L to "s")) {
			if (left >= step) {
				parts += "${left / step} $unit"
				left %= step
			}
		}
		return if (parts.isNotEmpty()) parts.joinToString(" ") else "0 min"
	}

	private fun clock(query: String, now: Int): Result? {
		val text = trim(query)
		val start = clockAt(text, now) ?: return null
		var rest = text.substring(start.length)
		val steps = ArrayList<Double>()
		val wrong = if (start.colon || start.now) Result(false, message = tr("No time")) else null
		while (trim(rest).isNotEmpty()) {
			val sign = Regex("^$S*([-+])$S*").find(rest) ?: return wrong
			rest = rest.substring(sign.value.length)
			// `17:00 - 8:30`: the time between
			val other = if (sign.groupValues[1] == "-" && steps.isEmpty()) clockAt(rest, now) else null
			if (other != null && other.length == rest.replace(Regex("$S+$"), "").length &&
				(other.colon || other.now || Regex("[ap]\\.?m|uhr", RegexOption.IGNORE_CASE).containsMatchIn(rest))
			) {
				var between = (start.seconds - other.seconds).toDouble()
				if (between < 0) between += 86400
				val hours = precise(between / 3600, 7)
				val minutes = Math.round(between / 60).toString()
				return Result(
					true, "Time", clockText(start.seconds.toDouble()) + " − " + clockText(other.seconds.toDouble()), "", "Between", true,
					listOf(
						Row(between, spanText(between), spanText(between), "", "Duration"),
						Row(between / 3600, hours, hours, "h", "hours"),
						Row(between / 60, minutes, grouped(minutes), "min", "minutes"),
					),
				)
			}
			val colon = Regex("^(\\d{1,3}):(\\d{2})(?![\\d:])").find(rest)
			val span = if (colon != null && colon.groupValues[2].toInt() < 60)
				Span(colon.groupValues[1].toDouble() * 3600 + colon.groupValues[2].toDouble() * 60, colon.value.length)
			else clockSpan(rest)
			if (span == null) return wrong
			steps += (if (sign.groupValues[1] == "-") -1 else 1) * span.seconds
			rest = rest.substring(span.length)
		}
		val total = start.seconds + steps.sum()
		val days = floor(total / 86400).toLong()
		val time = total - days * 86400
		val input = (if (start.now) tr("now") else clockText(start.seconds.toDouble())) +
			steps.joinToString("") { (if (it < 0) " − " else " + ") + spanText(it) }
		val day = when (days) {
			0L -> ""
			1L -> tr("tomorrow")
			-1L -> tr("yesterday")
			else -> (if (days > 0) "+" else "") + tr("%d days", days)
		}
		val rows = arrayListOf(
			Row(time, clockText(time), clockText(time), day, "Time"),
			Row(time, clockText(time, true), clockText(time, true), "", "12-hour"),
		)
		if (!start.now) {
			val away = days * 86400 + time - now / 60 * 60
			val span = spanText(away)
			rows += Row(away, span, if (away < 0) tr("%s ago", span) else tr("in %s", span), "", "From now")
		}
		return Result(true, "Time", input, "", if (steps.isNotEmpty()) "Clock" else "Time", true, rows, "")
	}

	private class Found(val kind: Kind, val from: Unit, val to: Unit?, val filter: String)

	private const val SIGN = "[\\u0024€£¥₹₿₽₩₪₴฿₱₫]"
	private val AMOUNT = Regex("^([-+]?(?:\\d[\\d.,']*|[.,]\\d+)(?:e[-+]?\\d+)?)(?:$S*/$S*(\\d+(?:[.,]\\d+)?))?$S*([\\s\\S]*)$", RegexOption.IGNORE_CASE)

	/**
	 * [rates]: units per euro, null while there are none; [now]: seconds since
	 * midnight, for `now` and "from now" of clock times.
	 */
	fun convert(query: String, rates: Map<String, Double>?, now: Int = nowSeconds()): Result {
		var text = trim(query)
		if (text.isEmpty()) return Result(false)
		based(text)?.let { return it }
		clock(text, now)?.let { return it }

		// $100 → 100 usd, 100€ → 100 eur
		Regex("($SIGN)$S*([-+]?[\\d.,']+)").find(text)?.let { text = text.replaceRange(it.range, "${it.groupValues[2]} ${SIGNS.getValue(it.groupValues[1])}") }
		text = Regex(SIGN).replace(text) { " ${SIGNS.getValue(it.value)} " }
		text = trim(Regex("→|->|=>").replace(text, " to "))

		var amount = 1.0
		AMOUNT.find(text)?.let { match ->
			amount = number(match.groupValues[1]) / (if (match.groupValues[2].isNotEmpty()) number(match.groupValues[2]) else 1.0)
			text = trim(match.groupValues[3])
		}
		if (!amount.isFinite()) return Result(false, message = tr("No number"))
		val words = text.split(Regex("$S+")).filter { it.isNotEmpty() }
		if (words.isEmpty()) return Result(false)

		val all = if (rates != null) KINDS + money(rates) else KINDS
		var found: Found? = null
		var waits = false
		var split = words.size
		while (split >= 1 && found?.to == null) {
			val source = words.subList(0, split).joinToString(" ")
			var rest = words.subList(split, words.size)
			if (rest.size > 1 && lower(rest[0]) in JOINS) rest = rest.drop(1)
			val target = rest.joinToString(" ")
			if (rates == null && isMoney(source) && (target.isEmpty() || isMoney(target))) waits = true
			for (kind in all) {
				val from = lookup(kind, source) ?: continue
				val to = if (target.isEmpty()) null else lookup(kind, target)
				if (to != null && to !== from) {
					found = Found(kind, from, to, "")
					break
				}
				// the longest source, in the first kind that knows it
				if (found == null) {
					val typed = if (rest.size == 1 && lower(target) in JOINS) "" else target
					found = Found(kind, from, null, typed)
				}
			}
			split -= 1
		}
		// a currency whose rates are not here yet
		if (rates == null && (if (found != null) found.to == null && isMoney(found.filter) else waits)) return Result(false, money = true)
		val hit = found ?: return Result(false, message = tr("Unknown unit: %s", words[0]))
		val target = hit.to

		val base = hit.from.to(amount)
		var units = hit.kind.units.filter { it !== hit.from }
		if (target != null) {
			units = listOf(target) + units.filter { it !== target && it.listed }
		} else {
			val filter = lower(clean(hit.filter))
			val narrowed = if (filter.isEmpty()) emptyList() else units.filter { made -> made.names.any { lower(it).startsWith(filter) } }
			units = narrowed.ifEmpty { units.filter { it.listed } }
		}
		var rows = units.map { row(it.from(base), it) }.filter { it.plain.isNotEmpty() }
		// numbers one can read first: 11 lb before 5 000 000 mg
		if (hit.kind.id != "currency") {
			val handy = { made: Row -> if (made.value == 0.0) 0.0 else abs(ln(abs(made.value)) / LN10 - 1) }
			val head = if (target != null) rows.take(1) else emptyList()
			rows = head + rows.drop(head.size).sortedBy(handy)
		}
		if (rows.isEmpty()) return Result(false, message = tr("No result"))

		// what one of the source is in the target
		val fromFactor = hit.from.factor
		val toFactor = target?.factor
		val note = if (target != null && fromFactor != null && fromFactor != 0.0 && toFactor != null && toFactor != 0.0)
			"1 ${hit.from.symbol} = ${grouped(plain(fromFactor / toFactor, "rate"))} ${target.symbol}" else ""
		return Result(
			true, hit.kind.name, grouped(precise(amount, 12)), hit.from.symbol, hit.from.name, target != null, rows, note,
			money = hit.kind.id == "currency",
		)
	}

	private val LN10 = ln(10.0)

	fun nowSeconds(): Int {
		val now = java.util.Calendar.getInstance()
		return now.get(java.util.Calendar.HOUR_OF_DAY) * 3600 + now.get(java.util.Calendar.MINUTE) * 60 + now.get(java.util.Calendar.SECOND)
	}
}
