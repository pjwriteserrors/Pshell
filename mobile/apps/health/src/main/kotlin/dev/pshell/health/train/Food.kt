package dev.pshell.health.train

import dev.pshell.lib.ui.Names
import dev.pshell.lib.ui.tr
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

/**
 * Nutrient keys (per 100 g/ml, per serving or as eaten; missing = unknown).
 * Units: kcal; g for protein to salt; ml for water; µg for vit_d and b12; mg
 * for the rest.
 */
object Nutrients {
	val MACROS = listOf("kcal", "protein", "carbs", "sugar", "fat", "sat", "fibre", "salt", "water")
	val MICROS = listOf("vit_c", "vit_d", "b12", "calcium", "iron", "magnesium", "potassium", "zinc")
	val KEYS = MACROS + MICROS

	/** a product's facts worth keeping: kcal, protein, carbs and fat all there */
	fun whole(n: Map<String, Double>): Boolean = listOf("kcal", "protein", "carbs", "fat").all { it in n }
	val UNITS = mapOf("kcal" to "kcal", "water" to "ml", "vit_d" to "µg", "b12" to "µg") +
		listOf("protein", "carbs", "sugar", "fat", "sat", "fibre", "salt").associateWith { "g" } +
		listOf("vit_c", "calcium", "iron", "magnesium", "potassium", "zinc").associateWith { "mg" }

	/** Share of a dish's grams that must know a nutrient for the dish to state it. */
	const val COVER = 0.9

	fun clean(values: Map<String, Double>): Map<String, Double> =
		values.filter { (k, v) -> k in KEYS && !v.isNaN() && v >= 0 }.mapValues { (k, v) -> if (k == "kcal") v.round1() else v.round2() }

	/** per100 × grams / 100. */
	fun scale(per100: Map<String, Double>, grams: Double): Map<String, Double> = clean(per100.mapValues { it.value * grams / 100.0 })

	fun times(values: Map<String, Double>, factor: Double): Map<String, Double> = clean(values.mapValues { it.value * factor })
}

data class Portion(val name: String, val factor: Double) {
	fun fields(): Map<String, Any?> = mapOf("name" to name, "factor" to factor)

	companion object {
		fun list(e: kotlinx.serialization.json.JsonElement?): List<Portion> =
			e.list.mapNotNull { p -> p["name"].str.takeIf { it.isNotEmpty() }?.let { Portion(it, p["factor"].dbl(1.0)) } }
	}
}

/** `ing:<barcode | uuid>` in `food` (household). */
data class Ingredient(
	val id: String,
	val name: String,
	val brand: String = "",
	val barcode: String = "",
	val per100: Map<String, Double> = emptyMap(),
	val unit: String = "g",
	val piece: Double? = null,
	val grade: String = "",
	val by: String = "",
	/** what one piece is called ("Toast", "Riegel"); empty: "piece" */
	val pieceName: String = "",
	/** where [per100] came from when not Open Food Facts: "label" (Claude read the pack), "est" (Claude's estimate) */
	val facts: String = "",
	/** the translations of the name (`i18n`, only for showing) */
	val i18n: Names = Names.None,
) {
	val label: String get() = i18n.of(name)

	fun fields(): Map<String, Any?> = mapOf(
		"name" to name, "brand" to brand.ifEmpty { null }, "barcode" to barcode.ifEmpty { null }, "per100" to per100, "unit" to unit,
		"piece" to piece, "piece_name" to pieceName.ifEmpty { null }, "grade" to grade.ifEmpty { null }, "by" to by.ifEmpty { null },
		"facts" to facts.ifEmpty { null },
	).filterValues { it != null }

	companion object {
		fun id(barcode: String?): String = "ing:" + (barcode?.filter { it.isDigit() }?.takeIf { it.isNotEmpty() } ?: UUID.randomUUID().toString())

		fun of(id: String, o: Fields): Ingredient = Ingredient(
			id, o["name"].str, o["brand"].str, o["barcode"].str, Nutrients.clean(o["per100"].numbers()), o["unit"].str.ifEmpty { "g" },
			o["piece"].dbl(0.0).takeIf { it > 0 }, o["grade"].str, o["by"].str, o["piece_name"].str, o["facts"].str, Names.of(o["i18n"]),
		)
	}
}

/** A dish's ingredient: always its grams; [pieces] when it was given in pieces (shown so, counted by the grams). */
data class DishPart(val ref: String, val name: String, val grams: Double, val pieces: Double? = null) {
	fun fields(): Map<String, Any?> = mapOf("ref" to ref.ifEmpty { null }, "name" to name, "grams" to grams, "pieces" to pieces).filterValues { it != null }
}

/** `dish:<uuid>` in `food`: nutrients per serving. */
data class Dish(
	val id: String,
	val name: String,
	val ingredients: List<DishPart>,
	val servings: Double,
	val portions: List<Portion>,
	val nutrients: Map<String, Double>,
	val from: String,
	val by: String = "",
	val i18n: Names = Names.None,
) {
	val label: String get() = i18n.of(name)
	fun partLabel(p: DishPart): String = i18n.of(p.name)

	fun fields(): Map<String, Any?> = mapOf(
		"name" to name, "ingredients" to ingredients.map { it.fields() }, "servings" to servings, "portions" to portions.map { it.fields() },
		"nutrients" to nutrients, "from" to from, "by" to by.ifEmpty { null },
	).filterValues { it != null }

	companion object {
		fun of(id: String, o: Fields): Dish = Dish(
			id, o["name"].str,
			o["ingredients"].list.map { DishPart(it["ref"].str, it["name"].str, it["grams"].dbl(), it["pieces"].num?.takeIf { p -> p > 0 }) },
			o["servings"].dbl(1.0).takeIf { it > 0 } ?: 1.0, Portion.list(o["portions"]), Nutrients.clean(o["nutrients"].numbers()),
			o["from"].str.ifEmpty { "built" }, o["by"].str, Names.of(o["i18n"]),
		)
	}
}

/** A day's sums: each nutrient with the number of foods it was known for. */
data class Totals(val nutrients: Map<String, Double>, val known: Map<String, Int>, val foods: Int, val knownAny: Int = 0) {
	operator fun get(key: String): Double? = nutrients[key]

	/** "known for n of m foods" of a nutrient. */
	fun knownFor(key: String): Int = known[key] ?: 0
}

object Food {
	/** a food's name in the language in use: [name] as stored in an entry, by the translations of its saved dish or ingredient [food] */
	fun label(name: String, food: Fields?): String = Names.of(food?.get("i18n")).of(name)

	/**
	 * A dish per serving from its ingredients (per100 by ref; a part without one
	 * may carry its own `nutrients` per 100 g). A nutrient counts when the
	 * ingredients that know it make up at least 90 % of the grams.
	 */
	fun perServing(parts: List<DishPart>, per100: (DishPart) -> Map<String, Double>?, servings: Double): Map<String, Double> {
		val grams = parts.sumOf { it.grams.coerceAtLeast(0.0) }
		if (grams <= 0) return emptyMap()
		val sums = HashMap<String, Double>()
		val cover = HashMap<String, Double>()
		for (p in parts) {
			val values = per100(p) ?: continue
			for ((k, v) in values) {
				if (k !in Nutrients.KEYS) continue
				sums.merge(k, v * p.grams / 100.0, Double::plus)
				cover.merge(k, p.grams, Double::plus)
			}
		}
		val n = servings.takeIf { it > 0 } ?: 1.0
		return Nutrients.clean(sums.filterKeys { (cover[it] ?: 0.0) >= grams * Nutrients.COVER }.mapValues { it.value / n })
	}

	/** A dish built from ingredients in the food collection. */
	fun dish(name: String, parts: List<DishPart>, servings: Double, food: Map<String, Fields>, portions: List<Portion> = emptyList(), by: String = "", from: String = "built", id: String? = null): Dish {
		val nutrients = perServing(parts, { p -> food[p.ref]?.let { Ingredient.of(p.ref, it).per100 } }, servings)
		return Dish(id ?: "dish:${UUID.randomUUID()}", name, parts, servings, portions, nutrients, from, by)
	}

	/** An ingredient eaten: grams, or pieces when it comes in pieces. */
	fun eat(ingredient: Ingredient, grams: Double? = null, pieces: Double? = null): Map<String, Any?> {
		val g = grams ?: ((pieces ?: 1.0) * (ingredient.piece ?: 100.0))
		return mapOf(
			"ref" to ingredient.id, "name" to ingredient.name, "grams" to g.round1(), "nutrients" to Nutrients.scale(ingredient.per100, g),
			"pieces" to pieces?.takeIf { grams == null && ingredient.piece != null }, "piece_name" to ingredient.pieceName.ifEmpty { null }?.takeIf { grams == null },
		).filterValues { it != null }
	}

	/** A dish eaten: a serving times the portion's factor. */
	fun eat(dish: Dish, portion: Portion? = null, servings: Double = 1.0): Map<String, Any?> {
		val factor = (portion?.factor ?: 1.0) * servings
		return mapOf(
			"ref" to dish.id, "name" to dish.name, "portion" to (portion?.name ?: if (servings == 1.0) tr("serving") else tr("%s servings", servings.toString())),
			"factor" to factor, "nutrients" to Nutrients.times(dish.nutrients, factor),
		)
	}

	/** Something eaten without a saved food (Claude's result, or typed). */
	fun eat(name: String, nutrients: Map<String, Double>, grams: Double? = null): Map<String, Any?> =
		mapOf("name" to name, "grams" to grams, "nutrients" to Nutrients.clean(nutrients)).filterValues { it != null }

	fun dayOf(id: String, zone: ZoneId): LocalDate? = id.removePrefix("ate:").toLongOrNull()?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }

	/** A day's `ate:` records, by time. */
	fun eaten(training: Map<String, Fields>, day: LocalDate, zone: ZoneId = ZoneId.systemDefault()): List<Pair<String, Fields>> =
		training.filterKeys { it.startsWith("ate:") && dayOf(it, zone) == day }.toList().sortedBy { it.first.removePrefix("ate:").toLongOrNull() ?: 0L }

	/** The totals of a day from the `ate:` records. */
	fun totals(training: Map<String, Fields>, day: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Totals {
		val eaten = training.filterKeys { it.startsWith("ate:") && dayOf(it, zone) == day }.values.map { it["nutrients"].numbers() }
		return totals(eaten)
	}

	fun totals(eaten: List<Map<String, Double>>): Totals {
		val sums = HashMap<String, Double>()
		val known = HashMap<String, Int>()
		for (n in eaten) for ((k, v) in Nutrients.clean(n)) {
			sums.merge(k, v, Double::plus)
			known.merge(k, 1, Int::plus)
		}
		return Totals(Nutrients.clean(sums), known, eaten.size, eaten.count { n -> Nutrients.MICROS.any { it in n } })
	}

	/** kcal and protein of each day with entries, for the optimizer (days without any entry stay unknown). */
	fun days(training: Map<String, Fields>, zone: ZoneId = ZoneId.systemDefault()): Map<String, Pair<Double?, Double?>> {
		val by = HashMap<String, MutableList<Map<String, Double>>>()
		for ((id, o) in training) {
			if (!id.startsWith("ate:")) continue
			val day = dayOf(id, zone) ?: continue
			by.getOrPut(day.toString()) { ArrayList() } += o["nutrients"].numbers()
		}
		return by.mapValues { (_, list) -> totals(list).let { it["kcal"] to it["protein"] } }
	}

	/** Saved foods matching a search, recently eaten first. */
	fun search(food: Map<String, Fields>, training: Map<String, Fields>, text: String): List<Pair<String, Fields>> {
		val words = text.lowercase().split(' ').filter { it.isNotBlank() }
		val recent = training.filterKeys { it.startsWith("ate:") }.toList().sortedByDescending { it.first }.map { it.second["ref"].str }.distinct()
		return food.toList().filter { (id, o) ->
			(id.startsWith("ing:") || id.startsWith("dish:")) && (o["name"].str + " " + o["brand"].str).lowercase().let { n -> words.all { it in n } }
		}.sortedWith(compareBy({ recent.indexOf(it.first).let { i -> if (i < 0) Int.MAX_VALUE else i } }, { it.second["name"].str }))
	}
}
