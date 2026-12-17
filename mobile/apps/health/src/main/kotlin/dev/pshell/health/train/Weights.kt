package dev.pshell.health.train

import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str

/**
 * The weights at home (profile `weights`): dumbbells from a handle and the
 * plates, or fixed pairs; a bar with the same plates. Every load is both
 * sides alike: a pair of dumbbells takes 4 plates a step, the bar 2.
 */
data class Weights(
	/** "plates" (handles and plates) or "pairs" (fixed dumbbells) */
	val mode: String = PLATES,
	val handle: Double? = null,
	val bar: Double? = null,
	/** plate kg → how many */
	val plates: Map<Double, Int> = emptyMap(),
	/** kg of each fixed pair */
	val pairs: List<Double> = emptyList(),
) {
	/** kg one dumbbell of a pair can be, lightest first; empty when unknown */
	fun dumbbell(): List<Double> = if (mode == PAIRS) pairs.distinct().sorted() else handle?.let { loads(it, 4) }.orEmpty()

	/** kg the bar can be loaded to, the bar itself first */
	fun barbell(): List<Double> = bar?.let { loads(it, 2) }.orEmpty()

	private fun loads(base: Double, perStep: Int): List<Double> {
		var sums = setOf(0.0)
		for ((kg, count) in plates) {
			if (kg <= 0) continue
			val most = (count / perStep).coerceAtMost(20)
			sums = sums.flatMap { v -> (0..most).map { (v + it * 2 * kg).round2() } }.toSet()
		}
		return sums.map { (base + it).round2() }.sorted()
	}

	/**
	 * The plates on each side for [kg] (the bar's, or each dumbbell's of a
	 * pair): the fewest, heaviest first; empty for the bar or the handles
	 * alone, null when the plates cannot make it.
	 */
	fun side(barbell: Boolean, kg: Double): List<Double>? {
		val base = (if (barbell) bar else if (mode == PAIRS) null else handle) ?: return null
		val perStep = if (barbell) 2 else 4
		var best = mapOf(0.0 to emptyList<Double>())
		for ((plate, count) in plates.toSortedMap(compareByDescending { it })) {
			if (plate <= 0) continue
			val next = HashMap<Double, List<Double>>()
			for ((sum, list) in best) for (i in 0..(count / perStep).coerceAtMost(20)) {
				val key = (sum + i * plate).round2()
				val made = list + List(i) { plate }
				if (next[key].let { it == null || it.size > made.size }) next[key] = made
			}
			best = next
		}
		return best[((kg - base) / 2).round2()]
	}

	fun fields(): Map<String, Any?> = mapOf(
		"mode" to mode, "handle" to handle, "bar" to bar,
		"plates" to plates.filterValues { it > 0 }.mapKeys { (k, _) -> key(k) }.takeIf { it.isNotEmpty() },
		"pairs" to pairs.takeIf { it.isNotEmpty() },
	).filterValues { it != null }

	companion object {
		const val PLATES = "plates"
		const val PAIRS = "pairs"

		fun of(o: Fields): Weights = Weights(
			if (o["mode"].str == PAIRS) PAIRS else PLATES,
			o["handle"].num?.takeIf { it > 0 },
			o["bar"].num?.takeIf { it > 0 },
			o["plates"].obj().mapNotNull { (k, v) -> k.toDoubleOrNull()?.takeIf { it > 0 }?.let { kg -> v.num?.toInt()?.takeIf { it > 0 }?.let { kg to it } } }.toMap(),
			o["pairs"].list.mapNotNull { it.num?.takeIf { kg -> kg > 0 } }.distinct().sorted(),
		)

		fun key(kg: Double): String = if (kg % 1.0 == 0.0) kg.toLong().toString() else kg.toString()

		/** the load of [options] nearest to [kg], the lighter one when two are as near */
		fun nearest(options: List<Double>, kg: Double): Double =
			options.minWithOrNull(compareBy<Double>({ Math.abs(it - kg) }, { it })) ?: kg

		/** the next heavier / lighter load, or null at the end */
		fun heavier(options: List<Double>, kg: Double): Double? = options.firstOrNull { it > kg + 1e-6 }

		fun lighter(options: List<Double>, kg: Double): Double? = options.lastOrNull { it < kg - 1e-6 }
	}
}
