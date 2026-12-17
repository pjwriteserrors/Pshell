package dev.pshell.kitchen.data

import java.time.LocalDate
import java.time.YearMonth

/**
 * Best-before: an estimate from a table of typical shelf lives (days
 * unopened / opened, as the USDA FoodKeeper and the German consumer centres
 * give them, kept short on the safe side), and a date read from the pack
 * (the text ML Kit finds in a photo of it).
 */
object Shelf {
	/** words in the name (German or English) → days unopened, days opened, where it is kept */
	private val TABLE: List<Triple<Regex, Pair<Int, Int>, Place>> = listOf(
		r("hähnchen|huhn|chicken|pute|turkey|hack|mince|ground") to (2 to 1) at Place.Fridge,
		r("lachs|salmon|fisch|fish|thunfisch frisch|garnele|shrimp") to (2 to 1) at Place.Fridge,
		r("rind|beef|schwein|pork|steak|wurst|sausage|schinken|ham|speck|bacon") to (5 to 3) at Place.Fridge,
		r("milch|milk") to (7 to 4) at Place.Fridge,
		r("hafer.?(milch|drink)|oat.?(milk|drink)|soja.?(milch|drink)|mandel.?(milch|drink)") to (180 to 7) at Place.Cupboard,
		r("joghurt|yogurt|yoghurt|skyr|quark") to (14 to 5) at Place.Fridge,
		r("sahne|cream|schmand|crème|creme fraiche") to (14 to 4) at Place.Fridge,
		r("feta|mozzarella|frischkäse|cream cheese|ricotta|hüttenkäse|cottage") to (21 to 5) at Place.Fridge,
		r("parmesan|parmigiano|gouda|emmentaler|cheddar|käse|cheese|grana") to (60 to 21) at Place.Fridge,
		r("butter") to (60 to 30) at Place.Fridge,
		r("\\bei\\b|eier|egg") to (28 to 28) at Place.Fridge,
		r("spinat|spinach|salat|lettuce|rucola|arugula|kräuter|herb|petersilie|parsley|basilikum|basil|koriander|cilantro") to (5 to 3) at Place.Fridge,
		r("beere|berries|berry|erdbeer|strawberr|himbeer|raspberr") to (4 to 2) at Place.Fridge,
		r("tomate|tomato|gurke|cucumber|paprika|pepper|zucchini|aubergine|eggplant|brokkoli|broccoli|pilz|mushroom") to (7 to 3) at Place.Fridge,
		r("banane|banana|avocado") to (5 to 2) at Place.Cupboard,
		r("apfel|äpfel|apple|zitrone|lemon|limette|lime|orange|möhre|karotte|carrot") to (21 to 7) at Place.Fridge,
		r("kartoffel|potato|zwiebel|onion|knoblauch|garlic") to (30 to 7) at Place.Cupboard,
		r("brot|bread|brötchen|toast|tortilla|wrap") to (4 to 4) at Place.Cupboard,
		r("tiefkühl|frozen|tk\\b|gefroren") to (240 to 240) at Place.Freezer,
		r("nudel|pasta|spaghetti|penne|reis|rice|linse|lentil|bulgur|couscous|quinoa|mehl|flour|zucker|sugar|haferflocken|oats") to (365 to 180) at Place.Cupboard,
		r("kichererbse|chickpea|bohne|bean|dose|canned|kokosmilch|coconut milk|passata|gehackte tomaten|tomatenmark") to (365 to 4) at Place.Cupboard,
		r("öl|oil|essig|vinegar|honig|honey|sojasauce|soy sauce") to (540 to 180) at Place.Cupboard,
		r("erdnussbutter|peanut butter|nussmus|marmelade|jam|nutella|aufstrich") to (180 to 60) at Place.Cupboard,
		r("kaffee|coffee") to (180 to 30) at Place.Cupboard,
		r("protein|whey|eiweißpulver") to (365 to 180) at Place.Cupboard,
		r("schokolade|chocolate|nüsse|nuts|mandeln|almonds") to (180 to 60) at Place.Cupboard,
	)

	private fun r(words: String) = Regex(words, RegexOption.IGNORE_CASE)
	private infix fun Pair<Regex, Pair<Int, Int>>.at(place: Place) = Triple(first, second, place)

	private fun find(name: String) = TABLE.firstOrNull { it.first.containsMatchIn(name) }

	/** typical days; the freezer keeps anything for months */
	fun days(name: String, opened: Boolean, place: Place? = null): Int {
		if (place == Place.Freezer) return 180
		val e = find(name)?.second ?: return if (opened) 3 else 7
		return if (opened) e.second else e.first
	}

	fun place(name: String, aisle: String? = null): Place = find(name)?.third ?: when (aisle) {
		"frozen" -> Place.Freezer
		"dairy", "meat", "produce" -> Place.Fridge
		else -> Place.Cupboard
	}

	fun estimate(name: String, opened: Boolean, place: Place?, from: LocalDate = LocalDate.now()): LocalDate = from.plusDays(days(name, opened, place).toLong())

	/**
	 * The best-before date in text read from a pack: "MHD 12.03.26",
	 * "mindestens haltbar bis: 12.03.2026", "12/03/2026", "03.2026" (the
	 * month's last day), "EXP 2026-03-12". A date near the words wins; else the
	 * first plausible one (not more than a month gone, not ten years ahead).
	 */
	fun readDate(text: String, today: LocalDate = LocalDate.now()): LocalDate? {
		val t = text
		val found = ArrayList<Pair<Int, LocalDate>>()
		fun year(y: String): Int = if (y.length == 2) 2000 + y.toInt() else y.toInt()
		fun add(at: Int, d: LocalDate?) { if (d != null && !d.isBefore(today.minusDays(31)) && d.isBefore(today.plusYears(10))) found += at to d }
		for (m in Regex("(\\d{4})-(\\d{2})-(\\d{2})").findAll(t)) add(m.range.first, runCatching { LocalDate.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt()) }.getOrNull())
		for (m in Regex("(?<!\\d)(\\d{1,2})[./\\-\\s](\\d{1,2})[./\\-\\s](\\d{4}|\\d{2})(?!\\d)").findAll(t))
			add(m.range.first, runCatching { LocalDate.of(year(m.groupValues[3]), m.groupValues[2].toInt(), m.groupValues[1].toInt()) }.getOrNull())
		if (found.isEmpty()) for (m in Regex("(?<![\\d.])(\\d{1,2})[./](20\\d{2})(?!\\d)").findAll(t))
			add(m.range.first, runCatching { YearMonth.of(m.groupValues[2].toInt(), m.groupValues[1].toInt()).atEndOfMonth() }.getOrNull())
		if (found.isEmpty()) return null
		val key = Regex("mhd|haltbar|best before|bb|exp|verbrauchen|use by|zu verbr", RegexOption.IGNORE_CASE).find(t)?.range?.first
		return if (key != null) found.minBy { kotlin.math.abs(it.first - key) }.second else found.first().second
	}
}
