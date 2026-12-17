package dev.pshell.health.train

import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.Lang
import dev.pshell.lib.core.get
import dev.pshell.lib.core.str
import java.time.LocalDate
import kotlin.math.roundToInt

/** The tags of "How do you feel?". */
object Tags {
	const val SORE = "sore"
	const val TIRED = "tired"
	const val HEADACHE = "headache"
	const val SLEPT_BADLY = "slept_badly"
	const val STRESSED = "stressed"
	const val ILL = "ill"
	const val JOINT = "joint_pain"
	const val LITTLE_TIME = "little_time"
	const val NO_DRIVE = "no_drive"
	const val GREAT = "great"

	val ALL = listOf(SORE, TIRED, HEADACHE, SLEPT_BADLY, STRESSED, ILL, JOINT, LITTLE_TIME, NO_DRIVE, GREAT)

	/** The muscles asked after "Sore" (the figure's areas) to our groups. */
	fun groups(muscle: String): Set<Group> = when (muscle.lowercase()) {
		"arms" -> setOf(Group.BICEPS, Group.TRICEPS, Group.FOREARMS)
		else -> setOfNotNull(Group.of(muscle.lowercase()))
	}
}

/**
 * Last night and the body this morning: from the watch when there is one,
 * else as entered (sleep, quality). Baselines are 30-day means.
 */
data class Vitals(
	val sleep: Int? = null,
	val hrv: Double? = null,
	val hrvBase: Double? = null,
	val resting: Double? = null,
	val restingBase: Double? = null,
	val quality: String? = null,
	val watch: Boolean = false,
) {
	val shortSleep: Boolean get() = sleep != null && sleep in 1 until 360
	val lowHrv: Boolean get() = hrv != null && hrvBase != null && hrvBase > 0 && hrv < hrvBase * 0.85
	val highResting: Boolean get() = resting != null && restingBase != null && restingBase > 0 && resting > restingBase + 5
}

/** What a decision does to today's session. */
data class Effect(
	val rest: Boolean = false,
	val sets: Int = 0,
	val kg: Double = 1.0,
	val minutes: Int? = null,
	val swap: String? = null,
	val avoid: Set<Group> = emptySet(),
	val warmup: Boolean = false,
	val noJumps: Boolean = false,
	val volume: Double = 1.0,
	val hold: Boolean = false,
) {
	/** Two effects at once: the stricter of each. */
	operator fun plus(o: Effect): Effect = Effect(
		rest || o.rest, sets + o.sets, (kg * o.kg).coerceAtLeast(0.6), listOfNotNull(minutes, o.minutes).minOrNull(), swap ?: o.swap,
		avoid + o.avoid, warmup || o.warmup, noJumps || o.noJumps, (volume * o.volume).coerceAtLeast(0.5), hold || o.hold,
	)

	fun fields(): Map<String, Any?> = mapOf(
		"rest" to rest.takeIf { it }, "sets" to sets.takeIf { it != 0 }, "kg" to kg.takeIf { it != 1.0 }, "minutes" to minutes,
		"swap" to swap, "avoid" to avoid.map { it.key }.takeIf { it.isNotEmpty() }, "warmup" to warmup.takeIf { it }, "no_jumps" to noJumps.takeIf { it },
		"volume" to volume.takeIf { it != 1.0 }, "hold" to hold.takeIf { it },
	).filterValues { it != null }

	companion object {
		val NONE = Effect()

		fun of(o: Fields?): Effect {
			if (o == null) return NONE
			return Effect(
				o["rest"].flag(false), o["sets"].int(), o["kg"].dbl(1.0), o["minutes"].int(0).takeIf { it > 0 }, o["swap"].str.ifEmpty { null },
				o["avoid"].strings().mapNotNull(Group::of).toSet(), o["warmup"].flag(false), o["no_jumps"].flag(false),
				o["volume"].dbl(1.0), o["hold"].flag(false),
			)
		}
	}
}

/** `fb:<date>`.decision: change none | today | block, what and a short reason. */
data class Decision(val change: String, val what: String, val why: String, val effect: Effect = Effect.NONE) {
	val changes: Boolean get() = change != "none"

	fun fields(): Map<String, Any?> = mapOf("change" to change, "what" to what, "why" to why, "effect" to effect.fields())

	companion object {
		fun of(o: Fields?): Decision? {
			if (o == null || o["change"] == null) return null
			return Decision(o["change"].str, o["what"].str, o["why"].str, Effect.of(o["effect"] as? Fields))
		}
	}
}

/** A day's feedback as kept in `fb:<date>`. */
data class Feeling(val day: String, val tags: Set<String>, val muscles: Set<String>, val decision: Decision? = null, val kept: Boolean = false) {
	val soreGroups: Set<Group> get() = if (Tags.SORE in tags) muscles.flatMap(Tags::groups).toSet() else emptySet()

	fun fields(): Map<String, Any?> = mapOf(
		"tags" to tags.toList(), "muscles" to muscles.toList().takeIf { Tags.SORE in tags && it.isNotEmpty() },
		"decision" to decision?.fields(), "kept" to kept,
	)

	companion object {
		fun of(day: String, o: Fields): Feeling = Feeling(day, o["tags"].strings().toSet(), o["muscles"].strings().toSet(), Decision.of(o["decision"] as? Fields), o["kept"].flag(false))

		fun all(training: Map<String, Fields>): List<Feeling> = training.prefixed("fb:").map { (id, o) -> of(id.removePrefix("fb:"), o) }
	}
}

/**
 * Whether how I feel changes the plan: normal or one-off complaints keep it
 * (maybe with a small tweak for today), repeated or unfit ones change today or
 * the block, each with a short reason. The user can keep the plan anyway.
 */
object FeedbackRules {
	private fun recent(history: List<Feeling>, today: LocalDate, days: Int): List<Feeling> =
		history.filter { f -> date(f.day)?.let { !it.isAfter(today.minusDays(1)) && it.isAfter(today.minusDays(days.toLong() + 1)) } == true }

	private fun count(history: List<Feeling>, today: LocalDate, days: Int, vararg tags: String): Int =
		recent(history, today, days).count { f -> tags.any { it in f.tags } }

	private fun ordinal(n: Int): String = when (n) {
		2 -> tr("second")
		3 -> tr("third")
		4 -> tr("fourth")
		else -> tr("%dth", n)
	}

	/** the groups in running text (German nouns keep their capital) */
	private fun lowerNames(groups: Set<Group>): String = groups.joinToString(tr(" and ")) { it.lower }

	private fun names(groups: Set<Group>): String = lowerNames(groups).replaceFirstChar { it.uppercase() }

	private fun lower(text: String): String = if (Lang.de) text else text.lowercase()

	/** The next training day this week whose muscles are not sore, to take today. */
	private fun swapDay(plan: Plan, today: LocalDate, avoid: Set<Group>): Pair<String, PlanDay>? {
		for (i in 1..6) {
			val d = today.plusDays(i.toLong())
			if (d.dayOfWeek.value == 1) break
			val key = weekday(d)
			val pd = plan.split[key] ?: continue
			if (pd.groups().intersect(avoid).isEmpty()) return key to pd
		}
		return null
	}

	private fun longDay(key: String): String = java.time.DayOfWeek.of(WEEKDAYS.indexOf(key) + 1).getDisplayName(java.time.format.TextStyle.FULL, Lang.locale)

	fun decide(
		tags: Set<String>,
		muscles: Set<String>,
		vitals: Vitals,
		history: List<Feeling>,
		plan: Plan?,
		today: LocalDate,
		headaches: Set<String> = emptySet(),
	): Decision {
		val day = plan?.day(today)
		val planned = day?.groups().orEmpty()
		val strain = listOf(
			Tags.TIRED in tags, Tags.SLEPT_BADLY in tags || vitals.quality == "bad", vitals.shortSleep, vitals.lowHrv, vitals.highResting, Tags.STRESSED in tags,
		).count { it }
		val signs = buildList {
			if (vitals.shortSleep) add(tr("short night"))
			if (vitals.lowHrv) add(tr("HRV is low"))
			if (vitals.highResting) add(tr("resting HR is up"))
		}

		if (Tags.ILL in tags) {
			val days = count(history, today, 7, Tags.ILL) + 1
			return Decision("today", tr("Rest today"), if (days >= 3) tr("Ill for %d days. Rest until it's gone, the streak waits.", days) else tr("Ill: rest. The streak waits."), Effect(rest = true))
		}
		if (day == null) {
			return Decision("none", tr("Rest day"), if (strain >= 2) tr("Good day for rest.") else tr("No training planned today."))
		}
		if (Tags.JOINT in tags) {
			val times = count(history, today, 14, Tags.JOINT) + 1
			return if (times >= 2) Decision("block", tr("Joint-friendly for 2 weeks"), if (times == 2) tr("Joint pain twice in two weeks. No jumps, 20 % lighter.") else tr("Joint pain %d times in two weeks. No jumps, 20 %% lighter.", times), Effect(kg = 0.8, noJumps = true))
			else Decision("today", tr("Lighter today, no jumps"), tr("Joint pain once: lighter today."), Effect(kg = 0.8, noJumps = true))
		}
		val sore = muscles.flatMap(Tags::groups).toSet().takeIf { Tags.SORE in tags }.orEmpty()
		val hit = sore.intersect(planned)
		if (hit.isNotEmpty()) {
			var streak = 1
			for (f in recent(history, today, 14).sortedByDescending { it.day }) {
				if (f.soreGroups.intersect(hit).isNotEmpty()) streak++ else break
			}
			if (streak >= 3 || streak >= 2 && (vitals.lowHrv || strain >= 2)) {
				val why = buildString {
					append(tr("%1\$s sore for the %2\$s session in a row", names(hit), ordinal(streak)))
					if (signs.size == 1) append(tr(" and ") + signs[0])
					if (signs.size > 1) append(", " + signs.dropLast(1).joinToString(", ") + tr(" and ") + signs.last())
					append(".")
				}
				val swap = swapDay(plan, today, sore)
				return if (swap != null) {
					val (key, other) = swap
					val sets = if (strain >= 2 || vitals.lowHrv) -1 else 0
					val minutes = other.copy(exercises = other.exercises.map { it.copy(sets = (it.sets + sets).coerceAtLeast(1)) }).minutes
					Decision("today", tr("%1\$s today, %2\$s on %3\$s", tr(other.name), lower(tr(day.name)), longDay(key)),
						"$why " + (if (sets < 0) tr("%1\$s from %2\$s, one set less, %3\$d min.", tr(other.name), longDay(key), minutes) else tr("%1\$s from %2\$s, %3\$d min.", tr(other.name), longDay(key), minutes)),
						Effect(swap = key, sets = sets))
				} else Decision("today", tr("Today without %s", lowerNames(hit)), why, Effect(avoid = hit))
			}
			return Decision("none", tr("Plan stays"), tr("Sore %s after training is normal. Longer warm-up.", lowerNames(hit)), Effect(warmup = true))
		}
		if (strain >= 3 || strain >= 2 && count(history, today, 7, Tags.TIRED, Tags.SLEPT_BADLY) >= 2) {
			val repeated = count(history, today, 14, Tags.TIRED, Tags.SLEPT_BADLY) + 1
			val why = (if (signs.isNotEmpty()) signs.joinToString(", ").replaceFirstChar { it.uppercase() } + ". " else "") +
				if (repeated >= 4) tr("Tired %d times in two weeks.", repeated) else tr("Body needs a lighter day.")
			return if (repeated >= 4) Decision("block", tr("Volume −10 % for 2 weeks"), why, Effect(volume = 0.9))
			else Decision("today", tr("Lighter today: one set less"), why, Effect(sets = -1, kg = 0.9))
		}
		val headacheDays = (recent(history, today, 7).filter { Tags.HEADACHE in it.tags }.map { it.day } + headaches.filter { h ->
			date(h)?.let { !it.isAfter(today.minusDays(1)) && it.isAfter(today.minusDays(8)) } == true
		}).toSet().size
		if (Tags.HEADACHE in tags) {
			return if (headacheDays >= 1) Decision("today", tr("Lighter today, no heavy sets"), tr("Headache again this week. Lighter until it settles."), Effect(sets = -1, kg = 0.85, warmup = true))
			else Decision("none", tr("Plan stays"), tr("A headache once is fine. Longer warm-up, drink first. If it comes back this week, the plan gets lighter."), Effect(warmup = true))
		}
		if (Tags.LITTLE_TIME in tags) {
			val times = count(history, today, 14, Tags.LITTLE_TIME) + 1
			val minutes = 20
			return if (times >= 3) Decision("block", tr("Shorter sessions"), tr("Little time %d times in two weeks.", times), Effect(minutes = minutes))
			else Decision("today", tr("Short version, %d min", minutes), tr("Little time: the main exercises only."), Effect(minutes = minutes))
		}
		if (Tags.NO_DRIVE in tags) {
			val times = count(history, today, 14, Tags.NO_DRIVE) + 1
			return if (times >= 3) Decision("today", tr("10 minutes today"), tr("No drive %d times lately. 10 minutes counts too.", times), Effect(minutes = 10))
			else Decision("none", tr("Plan stays"), tr("Start with the first exercise, then see. 10 minutes counts too."))
		}
		if (strain >= 2 || Tags.STRESSED in tags && strain >= 1) {
			return Decision("none", tr("Plan stays"), tr("One rough night is fine. Longer warm-up, no new weights today."), Effect(warmup = true))
		}
		return Decision("none", tr("Plan stays"), if (Tags.GREAT in tags) tr("Good day for it.") else tr("Plan stays: %1\$s, %2\$d min.", lower(tr(day.name)), day.minutes))
	}

	/** Applies a decision's effect to today's plan day (with the plan, for a swap). */
	fun apply(day: PlanDay?, effect: Effect, plan: Plan?, library: Library?): PlanDay? {
		if (effect.rest) return null
		var d = (effect.swap?.let { plan?.split?.get(it) } ?: day) ?: return null
		var list = d.exercises.filter { it.group !in effect.avoid }
		if (effect.noJumps && library != null) list = list.filter { e -> library[e.id]?.let { it.category != "plyometrics" && "jump" !in it.name.lowercase() } ?: true }
		list = list.map { e ->
			e.copy(sets = (e.sets + effect.sets).coerceAtLeast(1), kg = if (e.kg > 0) (e.kg * effect.kg * 2).roundToInt() / 2.0 else 0.0)
		}
		if (effect.volume < 1.0) {
			// fewer sets in all, taken from the exercises with the most sets first
			val total = list.sumOf { it.sets }
			var drop = total - (total * effect.volume).roundToInt().coerceAtLeast(list.size)
			val sets = list.map { it.sets }.toMutableList()
			while (drop > 0) {
				val i = sets.indices.maxByOrNull { sets[it] } ?: break
				if (sets[i] <= 1) break
				sets[i]--
				drop--
			}
			list = list.mapIndexed { i, e -> e.copy(sets = sets[i]) }
		}
		effect.minutes?.let { budget ->
			val out = ArrayList<PlanExercise>()
			for (e in list.sortedByDescending { library?.get(it.id)?.compound == true }) {
				val trial = PlanDay(d.name, out + e.copy(sets = minOf(e.sets, 2)))
				if (out.isNotEmpty() && (trial.minutes > budget || out.size >= (budget / 6.5).toInt().coerceAtLeast(1))) break
				out += e.copy(sets = minOf(e.sets, 2))
			}
			list = list.filter { e -> out.any { it.id == e.id } }.map { e -> out.first { it.id == e.id } }
		}
		d = d.copy(exercises = list)
		return d
	}
}
