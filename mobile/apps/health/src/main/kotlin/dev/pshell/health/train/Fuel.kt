package dev.pshell.health.train

import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.Lang
import dev.pshell.lib.core.str
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

/** A day of the week as Fuel shows it: eaten, its target, whether it is a training day. */
data class FuelDay(val date: LocalDate, val kcal: Double?, val protein: Double?, val target: Targets, val training: Boolean)

/** A step from the goal down to the plan: what it is, its status, what it means for the plan. */
data class FuelNode(val key: String, val title: String, val line: String, val status: String?, val warn: Boolean, val means: List<String>)

/**
 * "Enough to eat?" (docs/health-app.md "Fuel"): the week against the day's
 * targets and the way from the goal to the plan. The statuses come from the
 * optimizer's own rules and thresholds ([Optimizer.states],
 * [Optimizer.FOOD_LOW] …); nothing here decides anything for the plan.
 */
object Fuel {
	/** Mon…Sun of [today]'s week. */
	fun week(trainer: Trainer, eaten: Map<String, Pair<Double?, Double?>>): List<FuelDay> {
		val monday = trainer.today.minusDays((trainer.today.dayOfWeek.value - 1).toLong())
		return (0L..6L).map { i ->
			val d = monday.plusDays(i)
			val t = trainer.targetsOn(d)
			val e = eaten[d.toString()]
			FuelDay(d, e?.first, e?.second, t, t.trainingDay)
		}
	}

	/** kg a week from the weight measured in the last five weeks (at least a week apart); null without. */
	fun weightTrend(body: Body, today: LocalDate): Double? {
		val from = today.minusDays(35).toString()
		val list = body.history["weight"].orEmpty().filter { it.date >= from && it.date <= today.toString() }
		if (list.size < 2) return null
		val days = java.time.temporal.ChronoUnit.DAYS.between(LocalDate.parse(list.first().date), LocalDate.parse(list.last().date))
		if (days < 7) return null
		return ((list.last().value - list.first().value) / days * 7).round2()
	}

	/** kg a week the goal aims at. */
	fun aim(goal: String): Double = when (goal) {
		"muscle" -> 0.25
		"strength" -> 0.1
		"lose" -> -0.5
		else -> 0.0
	}

	fun goalLabel(goal: String): String = when (goal) {
		"muscle" -> tr("Build muscle")
		"strength" -> tr("Strength")
		"lose" -> tr("Lose fat")
		else -> tr("Fit")
	}

	/** Sessions since [from] with food 1–4 h before their start: (with, all). */
	fun beforeTraining(training: Map<String, Fields>, sessions: Map<String, Fields>, from: LocalDate, zone: ZoneId): Pair<Int, Int> {
		val meals = training.keys.filter { it.startsWith("ate:") }.mapNotNull { it.removePrefix("ate:").toLongOrNull() }
		val starts = sessions.keys.mapNotNull { it.removePrefix("ses:").toLongOrNull() }
			.filter { !Instant.ofEpochMilli(it).atZone(zone).toLocalDate().isBefore(from) }
		val fed = starts.count { s -> meals.any { m -> s - m in HOUR..4 * HOUR } }
		return fed to starts.size
	}

	/** What is still to eat today: (kcal, g protein), never below 0. */
	fun still(t: Targets, kcal: Double, protein: Double): Pair<Int, Int> =
		((t.kcal ?: 0) - kcal).coerceAtLeast(0.0).toInt() to ((t.protein ?: 0) - protein).coerceAtLeast(0.0).toInt()

	/**
	 * What the user usually eats (the last 30 days of `ate:`, by food), the
	 * latest entry of each, most eaten first; with [proteinFirst] the ones with
	 * more protein per kcal lead.
	 */
	fun usual(training: Map<String, Fields>, now: Long, n: Int = 3, proteinFirst: Boolean = false): List<Fields> {
		val since = now - 30 * 86_400_000L
		val eaten = training.filterKeys { it.startsWith("ate:") && (it.removePrefix("ate:").toLongOrNull() ?: 0) >= since }.toList().sortedBy { it.first }
		val groups = eaten.groupBy { (_, o) -> o["ref"].str.ifEmpty { o["name"].str } }.filterKeys { it.isNotEmpty() }
		val ranked = groups.values.map { list -> list.last().second to list.size }.filter { (o, _) -> (o["nutrients"].numbers()["kcal"] ?: 0.0) > 0 }
		val order = if (proteinFirst) compareByDescending<Pair<Fields, Int>> { (o, _) ->
			val nut = o["nutrients"].numbers()
			(nut["protein"] ?: 0.0) / (nut["kcal"] ?: 1.0).coerceAtLeast(1.0)
		}.thenByDescending { it.second } else compareByDescending { it.second }
		return ranked.sortedWith(order).take(n).map { it.first }
	}

	/** The way from the goal to the plan this week. */
	fun tree(trainer: Trainer, training: Map<String, Fields>, states: List<Optimizer.RuleState>, days: Map<String, DayFacts>, eaten: Map<String, Pair<Double?, Double?>>, zone: ZoneId): List<FuelNode> {
		val p = trainer.profile
		val today = trainer.today
		val out = ArrayList<FuelNode>()
		val kgText = p.weight?.let { " · ${fmt(it)} kg" }.orEmpty()
		out += FuelNode("goal", goalLabel(p.goal) + kgText + tr(", %d days a week", p.days), "", null, false, emptyList())

		// the optimizer's window: the seven days before today
		val window = (1L..7L).map { today.minusDays(it).toString() }
		fun kcal(d: String) = days[d]?.kcal ?: eaten[d]?.first
		fun protein(d: String) = days[d]?.protein ?: eaten[d]?.second
		val average = Targets.of(p, today)
		val byKey = states.associateBy { it.key }

		// energy
		run {
			val logged = window.mapNotNull(::kcal)
			val target = average.kcal
			val state = byKey["food_low"]
			val trend = weightTrend(trainer.body, today)
			val line = trend?.let { tr("Weight %1\$s kg a week (aim %2\$s)", signed(it), signed(aim(p.goal))) }.orEmpty()
			val title = if (logged.isEmpty() || target == null) tr("Energy") else tr("Energy · avg %1\$s of %2\$s kcal", count(logged.average()), count(target.toDouble()))
			val (status, warn, means) = when {
				state?.running != null -> Triple("LOW", true, listOf("${state.running.what} · ${state.running.why}"))
				state?.reason != null -> Triple("LOW", true, listOf(state.what))
				logged.isEmpty() || target == null -> Triple(null, false, emptyList())
				logged.average() < target * Optimizer.FOOD_OK -> Triple("SHORT", true, listOf(tr("%1\$s after 6 days under %2\$s kcal", state?.what ?: tr("Volume −10 %"), count(target * Optimizer.FOOD_LOW))))
				else -> Triple("ON TRACK", false, listOf(tr("Volume stays")))
			}
			out += FuelNode("energy", title, line, status, warn, means)
		}

		// protein
		run {
			val logged = window.mapNotNull { d -> protein(d)?.let { d to it } }
			val target = average.protein
			val state = byKey["protein_low"]
			val counts = p.goal in Optimizer.PROTEIN_GOALS
			if (target != null && logged.isNotEmpty()) {
				val avg = logged.map { it.second }.average()
				val shortDays = logged.filter { it.second < target * Optimizer.PROTEIN_OK }.sortedBy { it.first }
					.map { LocalDate.parse(it.first).dayOfWeek.getDisplayName(TextStyle.SHORT, Lang.locale) }
				val line = if (shortDays.isEmpty()) "" else tr("Under %1\$d g on %2\$s", (target * Optimizer.PROTEIN_OK).toInt(), and(shortDays))
				val (status, warn, means) = when {
					counts && state?.running != null -> Triple("LOW", true, listOf(state.running.what))
					counts && state?.reason != null -> Triple("LOW", true, listOf(state.what))
					avg < target * Optimizer.PROTEIN_OK -> Triple(
						"SHORT", true,
						listOf(if (counts) tr("New weights wait under %d g on average", (target * Optimizer.PROTEIN_LOW).toInt()) else tr("No effect on the plan")),
					)
					else -> Triple("GOOD", false, listOf(if (counts) tr("New weights go on") else tr("No effect on the plan")))
				}
				out += FuelNode("protein", tr("Protein · avg %1\$d of %2\$d g", avg.toInt(), target), line, status, warn, means)
			} else out += FuelNode("protein", tr("Protein") + (target?.let { tr(" · %d g a day", it) }.orEmpty()), "", null, false, emptyList())
		}

		// eating before training
		run {
			val monday = today.minusDays((today.dayOfWeek.value - 1).toLong())
			val (fed, all) = beforeTraining(training, trainer.sessions, monday, zone)
			if (all > 0) out += FuelNode(
				"before", tr("Before training · %1\$d of %2\$d", fed, all), if (fed == all) tr("Ate 1–4 h before every session") else tr("Ate 1–4 h before %1\$d of %2\$d sessions", fed, all),
				if (fed == all) "GOOD" else "SOMETIMES", fed < all, listOf(tr("No effect on the plan")),
			)
		}

		// the plan
		run {
			val active = trainer.changes.filter { !it.undone && it.ended == null && it.kind == "block" && it.activeOn(today) && it.what.isNotEmpty() }.sortedByDescending { it.id }
			val end = trainer.plan?.end()
			val line = if (active.isEmpty()) tr("No change") + (end?.let { tr(" · block until %s", shortDate(it)) }.orEmpty())
			else active.take(3).joinToString("\n") { it.what }
			out += FuelNode("plan", tr("Plan"), line, null, false, emptyList())
		}
		return out
	}

	private const val HOUR = 3_600_000L

	private fun shortDate(d: LocalDate): String {
		val month = d.month.getDisplayName(TextStyle.SHORT, Lang.locale)
		return if (Lang.de) "${d.dayOfMonth}. $month" else "$month ${d.dayOfMonth}"
	}

	private fun fmt(kg: Double) = if (kg % 1.0 == 0.0) kg.toInt().toString() else "%.1f".format(Locale.ROOT, kg)

	fun signed(v: Double): String = (if (v < 0) "−" else "+") + "%.2f".format(Locale.ROOT, kotlin.math.abs(v)).trimEnd('0').trimEnd('.')

	fun count(v: Double): String {
		val n = Math.round(v)
		return if (n >= 1000) "${n / 1000} ${"%03d".format(n % 1000)}" else n.toString()
	}

	private fun and(items: List<String>): String = if (items.size <= 1) items.joinToString() else items.dropLast(1).joinToString(", ") + tr(" and ") + items.last()
}
