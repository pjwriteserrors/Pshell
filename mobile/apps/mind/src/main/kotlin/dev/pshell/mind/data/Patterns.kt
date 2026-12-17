package dev.pshell.mind.data

import dev.pshell.lib.ui.Lang
import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.trn
import java.time.LocalDate
import kotlin.math.abs
import kotlin.math.roundToInt

/** A bucket of a numeric factor: label and the range [from, to). */
data class Bucket(val label: String, val from: Double, val to: Double)

/**
 * Something that may go with better or worse days. [test] says whether a
 * day has it (null: unknown that day); [metric] is the number behind it for
 * the detail's buckets and line.
 */
data class Factor(
	val key: String,
	val icon: String,
	val title: String,
	val source: String,
	val unit: String,
	val metric: ((DayFacts) -> Double?)? = null,
	val buckets: List<Bucket> = emptyList(),
	/** what today's hint says: "on short nights" */
	val onSuch: String = "on such days",
	val test: (DayFacts, Thresholds) -> Boolean?,
)

/** Limits that depend on the person: their own lower quarter of HRV, three quarters of their usual kcal. */
data class Thresholds(val lowHrv: Double, val lowKcal: Double)

data class Pattern(val factor: Factor, val effect: Double, val with: Double, val without: Double, val days: Int, val tag: String? = null) {
	val key get() = tag?.let { "tag:$it" } ?: factor.key
}

object Patterns {
	private fun h(min: Int) = min / 60.0

	val FACTORS = listOf(
		Factor("sleep", "sleep", "Under 6 h sleep", "Watch", "nights", { it.sleepMin?.let(::h) },
			listOf(Bucket("<5 h", 0.0, 5.0), Bucket("5–6", 5.0, 6.0), Bucket("6–7", 6.0, 7.0), Bucket("7–8", 7.0, 8.0), Bucket("8+", 8.0, 99.0)),
			"on short nights") { f, _ -> f.sleepMin?.let { it < 360 } },
		Factor("headache", "heart_pulse", "Headache", "Health", "days", onSuch = "with a headache") { f, _ -> f.headache },
		Factor("hrv", "heart_pulse", "Low HRV", "Watch", "days", { it.hrv?.toDouble() }, onSuch = "on low-HRV days") { f, t -> f.hrv?.let { it < t.lowHrv } },
		Factor("stress", "thermometer", "Stressful day", "Watch", "days", { it.stress?.toDouble() },
			listOf(Bucket("<25", 0.0, 25.0), Bucket("25–50", 25.0, 50.0), Bucket("50–75", 50.0, 75.0), Bucket("75+", 75.0, 101.0)),
			"on stressful days") { f, _ -> f.stress?.let { it >= 50 } },
		Factor("events", "calendar", "5+ events", "Calendar", "days", { it.events?.toDouble() },
			listOf(Bucket("0", 0.0, 1.0), Bucket("1–2", 1.0, 3.0), Bucket("3–4", 3.0, 5.0), Bucket("5+", 5.0, 999.0)),
			"on busy days") { f, _ -> f.events?.let { it >= 5 } },
		Factor("screen", "cellphone", "Over 5 h screen time", "Health", "days", { it.screenSec?.let { s -> s / 3600.0 } },
			listOf(Bucket("<2 h", 0.0, 2.0), Bucket("2–5", 2.0, 5.0), Bucket("5–8", 5.0, 8.0), Bucket("8+", 8.0, 99.0)),
			"on long screen days") { f, _ -> f.screenSec?.let { it > 5 * 3600 } },
		Factor("steps", "walk", "8,000+ steps", "Watch", "days", { it.steps?.toDouble() },
			listOf(Bucket("<4k", 0.0, 4000.0), Bucket("4–8k", 4000.0, 8000.0), Bucket("8–12k", 8000.0, 12000.0), Bucket("12k+", 12000.0, 1e9)),
			"on active days") { f, _ -> f.steps?.let { it >= 8000 } },
		Factor("training", "dumbbell", "Training day", "Health", "days", onSuch = "on training days") { f, _ -> f.training },
		Factor("food", "coffee_outline", "Ate less than usual", "Health", "days", { it.kcal }, onSuch = "when you ate less") { f, t -> f.kcal?.let { it < t.lowKcal } },
	)

	fun tagFactor(tag: String) = Factor("tag:$tag", tagIcon(tag), tag, "Tag", "days") { _, _ -> null }

	fun thresholds(facts: Map<LocalDate, DayFacts>): Thresholds {
		val hrv = facts.values.mapNotNull { it.hrv }.sorted()
		val kcal = facts.values.mapNotNull { it.kcal }.filter { it > 300 }.sorted()
		return Thresholds(
			if (hrv.size >= 8) hrv[hrv.size / 4].toDouble() else 0.0,
			if (kcal.size >= 8) kcal[kcal.size / 2] * 0.75 else 0.0,
		)
	}

	/**
	 * Every factor with enough days on both sides (3 each) since [from]: the
	 * mean mood with it minus without, worst first.
	 */
	fun compute(
		moods: Map<LocalDate, Double>, facts: Map<LocalDate, DayFacts>, tags: Map<LocalDate, Set<String>>, from: LocalDate,
	): List<Pattern> {
		val days = moods.filterKeys { !it.isBefore(from) }
		val t = thresholds(facts)
		val out = ArrayList<Pattern>()
		for (factor in FACTORS) {
			val yes = ArrayList<Double>()
			val no = ArrayList<Double>()
			for ((day, mood) in days) {
				when (facts[day]?.let { factor.test(it, t) }) {
					true -> yes += mood
					false -> no += mood
					null -> {}
				}
			}
			if (yes.size >= 3 && no.size >= 3) out += Pattern(factor, yes.average() - no.average(), yes.average(), no.average(), yes.size)
		}
		val allTags = tags.filterKeys { it in days }.values.flatten().toSet()
		for (tag in allTags) {
			val yes = days.filter { tags[it.key]?.contains(tag) == true }.values
			val no = days.filter { tags[it.key]?.contains(tag) != true }.values
			if (yes.size >= 3 && no.size >= 3) out += Pattern(tagFactor(tag), yes.average() - no.average(), yes.average(), no.average(), yes.size, tag)
		}
		return out.filter { abs(it.effect) >= 0.05 }.sortedBy { it.effect }
	}

	/** The mean mood of each bucket of [factor]'s number (null: no day there). */
	fun buckets(factor: Factor, moods: Map<LocalDate, Double>, facts: Map<LocalDate, DayFacts>, from: LocalDate): List<Pair<Bucket, Double?>> {
		val metric = factor.metric ?: return emptyList()
		return factor.buckets.map { b ->
			val values = moods.filter { (day, _) -> !day.isBefore(from) && facts[day]?.let(metric)?.let { it >= b.from && it < b.to } == true }.values
			b to values.takeIf { it.isNotEmpty() }?.average()
		}
	}

	fun signed(value: Double): String = (if (value >= 0) "+" else "−") + "%.1f".format(Lang.locale, abs(value))

	/** "1.5 lower" / "0.8 higher" */
	fun phrase(effect: Double): String = tr(if (effect < 0) "%.1f lower" else "%.1f higher", abs(effect))

	/** Today's hint: the strongest pattern that holds today (or last night), with what was measured. */
	fun hint(patterns: List<Pattern>, today: DayFacts?, t: Thresholds): Pair<Pattern, String>? {
		today ?: return null
		val hit = patterns.filter { it.tag == null && abs(it.effect) >= 0.5 && it.factor.test(today, t) == true }.maxByOrNull { abs(it.effect) } ?: return null
		val what = when (hit.factor.key) {
			"sleep" -> today.sleepMin?.let { tr("%d h %d min sleep", it / 60, it % 60) }
			"steps" -> today.steps?.let { tr("%,d steps", it) }
			"events" -> today.events?.let { trn(it, "%d event", "%d events") }
			"screen" -> today.screenSec?.let { tr("%d h screen time", (it / 3600.0).roundToInt()) }
			"hrv" -> today.hrv?.let { tr("HRV %d ms", it) }
			"stress" -> today.stress?.let { tr("Stress %d", it) }
			else -> tr(hit.factor.title)
		} ?: tr(hit.factor.title)
		return hit to tr("%s · %s your mood is %s", what, tr(hit.factor.onSuch), phrase(hit.effect))
	}
}
