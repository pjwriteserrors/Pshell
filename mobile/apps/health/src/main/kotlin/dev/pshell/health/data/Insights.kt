package dev.pshell.health.data

import dev.pshell.lib.ui.tr
import java.time.LocalDate

/** What is known of one day; null where nothing was measured. */
data class Facts(
	val date: String,
	val headache: Boolean,
	/** the night that ended this morning, minutes asleep */
	val sleep: Int? = null,
	val water: Int? = null,
	/** seconds on screens, all devices */
	val screen: Long? = null,
	val breaks: Int? = null,
	val stress: Int? = null,
	/** the pressure's swing over the day, hPa */
	val swing: Double? = null,
)

/** The headache days next to the others: what comes with them (Insights tab). */
object Insights {
	data class Row(val key: String, val label: String, val headache: Double?, val other: Double?)

	data class Finding(val title: String, val text: String, val icon: String, val strength: Double)

	data class Result(val headaches: Int, val days: Int, val rows: List<Row>, val findings: List<Finding>)

	const val SHORT_NIGHT = 390      // 6 h 30
	const val LONG_SCREEN = 7 * 3600L
	const val SWING = 8.0
	const val LITTLE_WATER = 1000
	const val FEW_BREAKS = 3
	const val HIGH_STRESS = 40

	private fun avg(values: List<Double>): Double? = if (values.isEmpty()) null else values.average()

	/** [facts] by date; the [period] days up to [today]. */
	fun compute(facts: Map<String, Facts>, today: String, period: Int): Result {
		val end = LocalDate.parse(today)
		val dates = (period - 1 downTo 0).map { end.minusDays(it.toLong()).toString() }
		val days = dates.mapNotNull { facts[it] }
		val hurt = days.filter { it.headache }
		val fine = days.filter { !it.headache }

		fun row(key: String, label: String, value: (Facts) -> Double?) =
			Row(key, label, avg(hurt.mapNotNull(value)), avg(fine.mapNotNull(value)))

		val rows = listOf(
			row("sleep", tr("Sleep")) { it.sleep?.toDouble() },
			row("water", tr("Water")) { it.water?.toDouble() },
			row("screen", tr("Screen")) { it.screen?.toDouble() },
			row("breaks", tr("Breaks")) { it.breaks?.toDouble() },
			row("stress", tr("Stress")) { it.stress?.toDouble() },
			row("swing", tr("Pressure")) { it.swing },
		)

		val findings = ArrayList<Finding>()
		/** "k of n" headache days with [test] true, when that is clearly more than among the other days */
		fun share(title: String, icon: String, value: (Facts) -> Double?, test: (Double) -> Boolean, text: (Int, Int) -> String) {
			val hurtKnown = hurt.mapNotNull(value)
			val fineKnown = fine.mapNotNull(value)
			val k = hurtKnown.count(test)
			val n = hurtKnown.size
			if (n < 2 || k < 2 || k * 2 < n) return
			val hurtShare = k.toDouble() / n
			val fineShare = if (fineKnown.isEmpty()) 0.0 else fineKnown.count(test).toDouble() / fineKnown.size
			if (fineKnown.isNotEmpty() && hurtShare < fineShare * 1.3) return
			findings.add(Finding(title, text(k, n), icon, hurtShare - fineShare))
		}

		share(tr("Short nights"), "sleep", { it.sleep?.toDouble() }, { it < SHORT_NIGHT }) { k, n -> tr("%1\$d of %2\$d headaches came after less than %3\$s of sleep.", k, n, Format.hm(SHORT_NIGHT)) }
		share(tr("Falling pressure"), "weather_cloudy_arrow_right", { it.swing }, { it > SWING }) { k, n -> tr("%1\$d of %2\$d on days with a swing over %3\$d hPa.", k, n, SWING.toInt()) }
		share(tr("Little water"), "cup_water", { it.water?.toDouble() }, { it < LITTLE_WATER }) { k, n -> tr("%1\$d of %2\$d on days with less than %3\$s of water.", k, n, Format.litres(LITTLE_WATER)) }
		share(tr("Few breaks"), "coffee_outline", { it.breaks?.toDouble() }, { it < FEW_BREAKS }) { k, n -> tr("%1\$d of %2\$d on days with fewer than %3\$d breaks.", k, n, FEW_BREAKS) }
		share(tr("Stress"), "gauge", { it.stress?.toDouble() }, { it > HIGH_STRESS }) { k, n -> tr("%1\$d of %2\$d on days with stress over %3\$d.", k, n, HIGH_STRESS) }

		// the screen of the day before: how much more often a headache follows a long one
		val pairs = dates.zipWithNext().mapNotNull { (before, day) -> facts[before]?.screen?.let { s -> facts[day]?.let { s to it.headache } } }
		val long = pairs.filter { it.first > LONG_SCREEN }
		val short = pairs.filter { it.first <= LONG_SCREEN }
		val longHurt = long.count { it.second }
		if (longHurt >= 2 && short.isNotEmpty()) {
			val longRate = longHurt.toDouble() / long.size
			val shortRate = short.count { it.second }.toDouble() / short.size
			val hours = LONG_SCREEN / 3600
			if (shortRate == 0.0) findings.add(Finding(tr("Long screen days"), tr("%1\$d of %2\$d headaches came after over %3\$d h on screens.", longHurt, pairs.count { it.second }, hours), "monitor", longRate))
			else if (longRate / shortRate >= 1.5) findings.add(Finding(tr("Long screen days"), tr("Over %1\$d h on screens the day before: %2\$s× as many headaches.", hours, "%.1f".format(java.util.Locale.ROOT, longRate / shortRate)), "monitor", longRate - shortRate))
		}
		return Result(hurt.size, days.size, rows, findings.sortedByDescending { it.strength })
	}
}
