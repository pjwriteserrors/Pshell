package dev.pshell.kitchen.data

import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.trn
import dev.pshell.lib.ui.Lang
import dev.pshell.lib.core.get
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonObject
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

/** kcal, protein, carbs, fat */
data class Macros(val kcal: Double = 0.0, val protein: Double = 0.0, val carbs: Double = 0.0, val fat: Double = 0.0) {
	operator fun plus(o: Macros) = Macros(kcal + o.kcal, protein + o.protein, carbs + o.carbs, fat + o.fat)
	operator fun minus(o: Macros) = Macros(kcal - o.kcal, protein - o.protein, carbs - o.carbs, fat - o.fat)
	operator fun times(f: Double) = Macros(kcal * f, protein * f, carbs * f, fat * f)
	fun atLeastZero() = Macros(kcal.coerceAtLeast(0.0), protein.coerceAtLeast(0.0), carbs.coerceAtLeast(0.0), fat.coerceAtLeast(0.0))

	companion object {
		fun of(n: Map<String, Double>) = Macros(n["kcal"] ?: 0.0, n["protein"] ?: 0.0, n["carbs"] ?: 0.0, n["fat"] ?: 0.0)
	}
}

/** A day as Health sees it: the targets, what was eaten, the micros and on how many foods they are known. */
data class Today(
	val target: Macros?,
	val eaten: Macros,
	val micros: Map<String, Double>,
	val known: Map<String, Int>,
	val foods: Int,
	val trainingDay: Boolean,
) {
	val left: Macros? get() = target?.let { (it - eaten).atLeastZero() }
}

/** a day of the last week from Health's `ate:` sums */
data class Day(val date: LocalDate, val sums: Map<String, Double>, val proteinTarget: Double?)

data class Hint(val key: String, val icon: String, val title: String, val body: String, val recipe: String? = null, val warn: Boolean = false)

data class Reason(val icon: String, val text: String, val ok: Boolean)

data class Fit(val score: Double, val why: List<Reason>, val serving: Macros)

object Nutrition {
	/** daily reference values for adults (EFSA/DGE): key → (amount, name, unit) */
	val MICRO_REF = linkedMapOf(
		"fibre" to Triple(30.0, "Fibre", "g"),
		"iron" to Triple(14.0, "Iron", "mg"),
		"magnesium" to Triple(375.0, "Magnesium", "mg"),
		"vit_d" to Triple(20.0, "Vitamin D", "µg"),
		"calcium" to Triple(1000.0, "Calcium", "mg"),
	)
	const val SUGAR_LIMIT = 50.0
	const val SALT_LIMIT = 6.0

	// ── Health's targets (apps/health train/Plan.kt: Profile, Energy, Targets.of; keep in step) ──
	data class Profile(val sex: String, val born: String, val weight: Double?, val height: Double?, val bodyfat: Double?, val goal: String, val days: Int, val minutes: Int) {
		fun age(today: LocalDate): Int? {
			val birthday = runCatching { LocalDate.parse(born) }.getOrNull()
			val year = born.take(4).toIntOrNull() ?: return null
			return if (birthday != null) ChronoUnit.YEARS.between(birthday, today).toInt() else today.year - year
		}

		companion object {
			fun of(o: JsonObject?): Profile? {
				if (o == null) return null
				return Profile(
					o["sex"].str.ifEmpty { "none" }, o["born"].str, o["weight"].dbl().takeIf { it > 0 }, o["height"].dbl().takeIf { it > 0 },
					o["bodyfat"].dbl().takeIf { it > 0 }, o["goal"].str.ifEmpty { "fit" }, o["days"].dbl(3.0).toInt().coerceIn(1, 6), o["minutes"].dbl(40.0).toInt().coerceIn(10, 120),
				)
			}
		}
	}

	private fun round(value: Double, step: Int) = ((value / step).roundToInt() * step).toDouble()

	private fun proteinPerKg(goal: String) = when (goal) { "muscle" -> 1.8; "strength" -> 1.7; "lose" -> 2.0; else -> 1.4 }

	private fun goalKcal(goal: String, maintenance: Double) = when (goal) {
		"muscle" -> (maintenance * 0.10).coerceIn(150.0, 400.0)
		"strength" -> (maintenance * 0.05).coerceIn(100.0, 250.0)
		"lose" -> -(maintenance * 0.20).coerceIn(300.0, 750.0)
		else -> 0.0
	}

	private fun proteinBase(weight: Double, height: Double?, bodyfat: Double?): Pair<Double, Double> {
		if (bodyfat != null && bodyfat in 3.0..60.0) return weight * (1 - bodyfat / 100) to 1.2
		if (height != null && height > 100) {
			val m = height / 100
			val ideal = 25 * m * m
			if (weight / (m * m) > 30) return ideal + 0.25 * (weight - ideal) to 1.0
		}
		return weight to 1.0
	}

	/** Targets.of(profile, today) without a burn: the average training day, as Health's food tab shows it */
	fun targets(p: Profile, today: LocalDate): Macros? {
		val w = p.weight ?: return null
		val h = p.height ?: return null
		val age = p.age(today) ?: return null
		val sexTerm = when (p.sex) { "male" -> 5.0; "female" -> -161.0; else -> -78.0 }
		val (on, factor) = proteinBase(w, h, p.bodyfat)
		val protein = round(on * proteinPerKg(p.goal) * factor, 5)
		val bmr = 10 * w + 6.25 * h - 5 * age + sexTerm
		val base = bmr * 1.3
		val average = 4.5 * w * p.minutes / 60.0 * p.days / 7.0
		val kcal = round(base + average + goalKcal(p.goal, base + average), 50)
		val fat = round(kcal * 0.25 / 9, 5)
		val carbs = round(((kcal - protein * 4 - fat * 9) / 4.0).coerceAtLeast(0.0), 5)
		return Macros(kcal, protein, carbs, fat)
	}

	fun dayOf(id: String, zone: ZoneId = ZoneId.systemDefault()): LocalDate? =
		id.removePrefix("ate:").toLongOrNull()?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate() }

	/** the sums of every day with `ate:` records */
	fun days(training: Map<String, JsonObject>, zone: ZoneId = ZoneId.systemDefault()): Map<LocalDate, Pair<Map<String, Double>, Map<String, Int>>> {
		val sums = HashMap<LocalDate, HashMap<String, Double>>()
		val known = HashMap<LocalDate, HashMap<String, Int>>()
		val foods = HashMap<LocalDate, Int>()
		for ((id, o) in training) {
			if (!id.startsWith("ate:")) continue
			val day = dayOf(id, zone) ?: continue
			foods.merge(day, 1, Int::plus)
			for ((k, v) in o["nutrients"].numbers()) {
				sums.getOrPut(day) { HashMap() }.merge(k, v, Double::plus)
				known.getOrPut(day) { HashMap() }.merge(k, 1, Int::plus)
			}
		}
		return foods.keys.associateWith { (sums[it].orEmpty() + ("_foods" to foods[it]!!.toDouble())) to known[it].orEmpty() }
	}

	fun today(training: Map<String, JsonObject>, day: LocalDate): Today {
		val target = Profile.of(training["profile"])?.let { targets(it, day) }
		val d = days(training)[day]
		val sums = d?.first.orEmpty()
		return Today(target, Macros.of(sums), sums.filterKeys { it in MICRO_REF || it == "sugar" || it == "salt" }, d?.second.orEmpty(), sums["_foods"]?.toInt() ?: 0, false)
	}

	fun week(training: Map<String, JsonObject>, day: LocalDate): List<Day> {
		val all = days(training)
		val protein = Profile.of(training["profile"])?.let { targets(it, day) }?.protein
		return (7 downTo 1).mapNotNull { i -> val d = day.minusDays(i.toLong()); all[d]?.let { Day(d, it.first, protein) } }
	}

	/** low today: under 60 % of the reference with most of the day's foods knowing it */
	fun lowMicros(t: Today): List<String> =
		if (t.foods == 0) emptyList()
		else MICRO_REF.keys.filter { k -> (t.known[k] ?: 0) * 2 >= t.foods && (t.micros[k] ?: 0.0) / MICRO_REF.getValue(k).first < 0.6 }

	/** a serving of [r] from the ingredients' per-100 values (or the dish's per serving when no part knows them) */
	fun serving(r: Recipe, ings: Map<String, Ing>, dish: Dish?): Map<String, Double> {
		val sums = HashMap<String, Double>()
		var knownGrams = 0.0
		for (p in r.parts) {
			val per100 = ings[p.ref]?.per100 ?: continue
			knownGrams += p.grams
			for ((k, v) in per100) sums.merge(k, v * p.grams / 100.0, Double::plus)
		}
		val total = r.parts.sumOf { it.grams }
		if (knownGrams <= 0 || total <= 0 || knownGrams < total * 0.6) return dish?.nutrients.orEmpty()
		return sums.mapValues { it.value / r.servings }
	}

	/** how a serving fits what is left today: protein towards the rest, not over the kcal, carbs within, low micros */
	fun fit(serving: Map<String, Double>, today: Today): Fit {
		val nu = Macros.of(serving)
		val left = today.left ?: return Fit(0.0, emptyList(), nu)
		val why = ArrayList<Reason>()
		var s = 0.0
		if (left.protein > 0) {
			val p = minOf(nu.protein, left.protein) / left.protein
			s += p * 4
			if (p >= 0.3) why += Reason("arm_flex", tr("%d g protein", nu.protein.roundToInt()), true)
		}
		if (nu.kcal > left.kcal) {
			s -= (nu.kcal - left.kcal) / 150
			why += Reason("alert_outline", tr("%d kcal over", (nu.kcal - left.kcal).roundToInt()), false)
		}
		if (left.carbs > 0 && nu.carbs > left.carbs * 1.1) {
			s -= 1
			why += Reason("bread_slice_outline", tr("%d g carbs", nu.carbs.roundToInt()), false)
		}
		for (k in lowMicros(today)) {
			val share = (serving[k] ?: 0.0) / MICRO_REF.getValue(k).first
			if (share >= 0.15) {
				s += 1
				why += Reason("leaf", "${tr(MICRO_REF.getValue(k).second)} +${(share * 100).roundToInt()} %", true)
			}
		}
		return Fit(s, why, nu)
	}

	/** what the last days say, each with the recipe that helps most ([servings]: recipe id → a serving) */
	fun hints(week: List<Day>, today: Today, servings: Map<String, Map<String, Double>>, names: Map<String, String>): List<Hint> {
		val out = ArrayList<Hint>()
		fun best(score: (Map<String, Double>) -> Double): String? = servings.maxByOrNull { score(it.value) }?.key
		val left = today.left
		if (left != null && left.protein >= 25 && today.foods > 0) {
			val r = best { s -> minOf(s["protein"] ?: 0.0, left.protein) - maxOf(0.0, (s["kcal"] ?: 0.0) - left.kcal) / 20 }
			out += Hint("ptoday", "arm_flex", tr("%d g protein still to go today", left.protein.roundToInt()),
				r?.let { tr("%1\$s has %2\$d g a serving", names[it], (servings[it]?.get("protein") ?: 0.0).roundToInt()) }.orEmpty(), r)
		}
		if (week.size >= 3) {
			val short = week.count { d -> val t = d.proteinTarget; t != null && (d.sums["protein"] ?: 0.0) < t * 0.85 }
			if (short >= 3) {
				val r = best { s -> (s["protein"] ?: 0.0) / maxOf(1.0, s["kcal"] ?: 1.0) * 100 }
				out += Hint("pweek", "chart_bar", tr("Protein short on %1\$d of the last %2\$d days", short, week.size),
					r?.let { tr("%1\$s: %2\$d g for %3\$d kcal", names[it], (servings[it]?.get("protein") ?: 0.0).roundToInt(), (servings[it]?.get("kcal") ?: 0.0).roundToInt()) }.orEmpty(), r)
			}
			fun avg(k: String): Double? = week.mapNotNull { it.sums[k] }.takeIf { it.size >= 3 }?.average()
			avg("fibre")?.takeIf { it < 25 }?.let { f ->
				val r = best { it["fibre"] ?: 0.0 }
				out += Hint("fibre", "leaf", tr("Little fibre last week: %d g a day", f.roundToInt()), tr("Goal 30 g") + (r?.let { " · " + tr("%1\$s has %2\$d g", names[it], (servings[it]?.get("fibre") ?: 0.0).roundToInt()) } ?: ""), r)
			}
			avg("sugar")?.takeIf { it > SUGAR_LIMIT + 5 }?.let { sg ->
				val r = best { -(it["sugar"] ?: 99.0) + if ((it["kcal"] ?: 0.0) > 300) 0.0 else -100.0 }
				out += Hint("sugar", "candy_outline", tr("Lots of sugar last week: %d g a day", sg.roundToInt()), tr("Limit 50 g") + (r?.let { " · " + tr("%1\$s has %2\$d g", names[it], (servings[it]?.get("sugar") ?: 0.0).roundToInt()) } ?: ""), r)
			}
			val ironDays = week.count { (it.sums["iron"] ?: 99.0) < 14 * 0.6 && it.sums.containsKey("iron") }
			if (ironDays >= 3) {
				val r = best { it["iron"] ?: 0.0 }
				out += Hint("iron", "water_outline", tr("Iron low on %1\$d of %2\$d days", ironDays, week.count { it.sums.containsKey("iron") }),
					r?.let { tr("%1\$s: +%2\$d %% a serving", names[it], ((servings[it]?.get("iron") ?: 0.0) / 14 * 100).roundToInt()) }.orEmpty(), r)
			}
			avg("salt")?.takeIf { it > SALT_LIMIT + 0.5 }?.let { st ->
				out += Hint("salt", "shaker_outline", tr("Salt above 6 g on most days: %s g a day", "%.1f".format(Lang.locale, st)), tr("Cooking at home helps: season at the end"), null, true)
			}
		}
		return out
	}
}
