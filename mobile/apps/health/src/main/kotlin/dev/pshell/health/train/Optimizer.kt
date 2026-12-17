package dev.pshell.health.train

import dev.pshell.lib.ui.trn
import dev.pshell.lib.ui.tr
import dev.pshell.lib.core.get
import dev.pshell.lib.core.str
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/**
 * `chg:<ms>`: a change of the plan – what, why, kind (today|block), until,
 * undone; `key` names the rule (one active change per key), `effect` what it
 * does to the sessions, `before` the plan it replaced (for undo), `ended`
 * when the rule let it go before `until`.
 */
data class Change(
	val id: String,
	val key: String,
	val what: String,
	val why: String,
	val kind: String,
	val until: String?,
	val undone: Boolean = false,
	val effect: Effect = Effect.NONE,
	val before: Map<String, Any?>? = null,
	val ended: String? = null,
	val day: String? = null,
) {
	fun activeOn(today: LocalDate): Boolean {
		if (undone || ended != null) return false
		if (kind == "today") return day == today.toString()
		val end = until?.let(::date) ?: return before != null
		return !today.isAfter(end)
	}

	fun fields(): Map<String, Any?> = mapOf(
		"key" to key, "what" to what, "why" to why, "kind" to kind, "until" to until, "undone" to undone,
		"effect" to effect.fields().takeIf { it.isNotEmpty() }, "before" to before, "ended" to ended, "day" to day,
	).filterValues { it != null }

	companion object {
		fun of(id: String, o: Fields): Change = Change(
			id, o["key"].str, o["what"].str, o["why"].str, o["kind"].str.ifEmpty { "block" }, o["until"].str.ifEmpty { null }, o["undone"].flag(false),
			Effect.of(o["effect"] as? Fields), (o["before"] as? Fields)?.plain() as? Map<String, Any?>, o["ended"].str.ifEmpty { null }, o["day"].str.ifEmpty { null },
		)

		fun all(training: Map<String, Fields>): List<Change> = training.prefixed("chg:").map { (id, o) -> of(id, o) }
	}
}

/** One day of what the optimizer looks at; null = not known. */
data class DayFacts(
	val date: String,
	val kcal: Double? = null,
	val protein: Double? = null,
	val sleep: Int? = null,
	val hrv: Double? = null,
	val resting: Double? = null,
)

/** What the optimizer decided: new changes, changes to end (id → reason) and a new plan when the block changed. */
data class Review(val added: List<Change>, val ended: Map<String, String>, val plan: Plan?)

/**
 * Every factor can change the plan, but stably: moving averages instead of
 * single days, a value has to stay out for days before a change, and it ends
 * only once the value is clearly back (hysteresis). The split changes only at
 * the end of a block (at least 3 weeks) except for warning signs; each change
 * has a reason and can be undone, and an undone rule rests for two weeks.
 */
object Optimizer {
	const val MIN_BLOCK_DAYS = 21
	const val RULE_DAYS = 14L
	const val QUIET_AFTER_UNDO = 14L
	const val QUIET_AFTER_END = 7L

	/** the food rules' thresholds, as shares of the target (Fuel shows the same) */
	const val FOOD_LOW = 0.75
	const val FOOD_OK = 0.85
	const val PROTEIN_LOW = 0.7
	const val PROTEIN_OK = 0.85
	val PROTEIN_GOALS = setOf("muscle", "strength")

	/** A rule as it stands: its change running, why it would start now, whether it is over. */
	data class RuleState(val key: String, val what: String, val running: Change?, val reason: String?, val over: Boolean, val quiet: Boolean)

	data class Input(
		val today: LocalDate,
		val profile: Profile,
		val plan: Plan?,
		val levels: Levels,
		val library: Library,
		val changes: List<Change>,
		val feelings: List<Feeling>,
		val days: Map<String, DayFacts>,
		val sessions: Map<String, Fields>,
		val trained: Map<String, Set<Group>>,
		val headaches: Set<String> = emptySet(),
		val now: Long = System.currentTimeMillis(),
	)

	private fun last(input: Input, n: Int): List<DayFacts> =
		(1..n).map { input.today.minusDays(it.toLong()).toString() }.map { input.days[it] ?: DayFacts(it) }

	private fun mean(values: List<Double>): Double? = values.takeIf { it.isNotEmpty() }?.average()

	private fun tagDays(input: Input, days: Int, vararg tags: String): Int {
		val from = input.today.minusDays(days.toLong())
		val fb = input.feelings.filter { f -> date(f.day)?.let { it.isAfter(from) && !it.isAfter(input.today) } == true && tags.any { it in f.tags } }.map { it.day }
		val extra = if (Tags.HEADACHE in tags) input.headaches.filter { h -> date(h)?.let { it.isAfter(from) && !it.isAfter(input.today) } == true } else emptyList()
		return (fb + extra).toSet().size
	}

	/** A rule: when it starts (a reason) and when it is clearly over. */
	private class Rule(
		val key: String,
		val what: String,
		val effect: Effect,
		val warning: Boolean = false,
		val days: Long = RULE_DAYS,
		val enter: (Input) -> String?,
		val exit: (Input) -> Boolean,
	)

	private fun rules(): List<Rule> = listOf(
		Rule("food_low", tr("Volume −10 % for 2 weeks"), Effect(volume = 0.9), enter = { input ->
			val target = Targets.of(input.profile, input.today).kcal ?: return@Rule null
			val logged = last(input, 10).mapNotNull { it.kcal }.take(7)
			val low = logged.takeWhile { it < target * FOOD_LOW }.size
			if (low >= 6) tr("Under %1\$d kcal for %2\$d days in a row", ((target * FOOD_LOW) / 100).toInt() * 100, low) else null
		}, exit = { input ->
			val target = Targets.of(input.profile, input.today).kcal
			val recent = last(input, 7).mapNotNull { it.kcal }.take(5)
			target == null || recent.size >= 3 && recent.average() >= target * FOOD_OK
		}),
		Rule("protein_low", tr("No new weights until protein is up"), Effect(hold = true), enter = { input ->
			if (input.profile.goal !in PROTEIN_GOALS) return@Rule null
			val target = Targets.of(input.profile, input.today).protein ?: return@Rule null
			val logged = last(input, 7).mapNotNull { it.protein }
			if (logged.size >= 5 && logged.average() < target * PROTEIN_LOW) tr("Protein %1\$d of %2\$d g a day this week", logged.average().toInt(), target.toInt()) else null
		}, exit = { input ->
			val target = Targets.of(input.profile, input.today).protein
			val logged = last(input, 7).mapNotNull { it.protein }
			target == null || logged.size >= 3 && logged.average() >= target * PROTEIN_OK
		}),
		Rule("sleep_low", tr("Volume −10 % for 2 weeks"), Effect(volume = 0.9), enter = { input ->
			val nights = last(input, 7).mapNotNull { it.sleep?.takeIf { s -> s > 0 } }
			val short = nights.count { it < 360 }
			if (nights.size >= 5 && short >= 5 && nights.average() < 360) tr("Under 6 h of sleep on %1\$d of %2\$d nights", short, nights.size) else null
		}, exit = { input ->
			val nights = last(input, 5).mapNotNull { it.sleep?.takeIf { s -> s > 0 } }
			nights.size >= 3 && nights.average() >= 390
		}),
		Rule("hrv_low", tr("No new weights for now"), Effect(hold = true), enter = { input ->
			val week = mean(last(input, 7).mapNotNull { it.hrv })
			val base = mean(last(input, 30).mapNotNull { it.hrv })
			val count = last(input, 7).count { it.hrv != null }
			if (week != null && base != null && count >= 5 && week < base * 0.9) tr("HRV %1\$d this week, usually %2\$d", week.toInt(), base.toInt()) else null
		}, exit = { input ->
			val week = mean(last(input, 7).mapNotNull { it.hrv })
			val base = mean(last(input, 30).mapNotNull { it.hrv })
			week == null || base == null || week >= base * 0.97
		}),
		Rule("resting_high", tr("Volume −10 % for 2 weeks"), Effect(volume = 0.9), enter = { input ->
			val week = mean(last(input, 7).mapNotNull { it.resting })
			val base = mean(last(input, 30).mapNotNull { it.resting })
			val count = last(input, 7).count { it.resting != null }
			if (week != null && base != null && count >= 5 && week > base + 4) tr("Resting HR %1\$d this week, usually %2\$d", week.toInt(), base.toInt()) else null
		}, exit = { input ->
			val week = mean(last(input, 7).mapNotNull { it.resting })
			val base = mean(last(input, 30).mapNotNull { it.resting })
			week == null || base == null || week <= base + 2
		}),
		Rule("tired", tr("Volume −10 % for 2 weeks"), Effect(volume = 0.9), enter = { input ->
			val n = tagDays(input, 14, Tags.TIRED, Tags.SLEPT_BADLY)
			if (n >= 4) tr("Tired on %d days in two weeks", n) else null
		}, exit = { input -> tagDays(input, 7, Tags.TIRED, Tags.SLEPT_BADLY) <= 1 }),
		Rule("headaches", tr("Lighter weights for 2 weeks"), Effect(kg = 0.9), enter = { input ->
			val n = tagDays(input, 14, Tags.HEADACHE)
			if (n >= 3) tr("%d headaches in two weeks", n) else null
		}, exit = { input -> tagDays(input, 7, Tags.HEADACHE) == 0 }),
		Rule("ill", tr("Easy week"), Effect(volume = 0.7, kg = 0.8), warning = true, days = 7, enter = { input ->
			val n = tagDays(input, 7, Tags.ILL)
			if (n >= 3) tr("Ill on %d days this week", n) else null
		}, exit = { false }),
		Rule("joint", tr("Joint-friendly for 2 weeks"), Effect(kg = 0.8, noJumps = true), warning = true, enter = { input ->
			val n = tagDays(input, 7, Tags.JOINT)
			if (n >= 2) tr("Joint pain on %d days this week", n) else null
		}, exit = { input -> tagDays(input, 10, Tags.JOINT) == 0 }),
	)

	private fun quiet(input: Input, key: String): Boolean = input.changes.any { c ->
		c.key == key && run {
			val at = c.id.removePrefix("chg:").toLongOrNull() ?: 0
			val days = (input.now - at) / 86_400_000L
			c.undone && days < QUIET_AFTER_UNDO ||
				c.ended?.let(::date)?.let { ChronoUnit.DAYS.between(it, input.today) < QUIET_AFTER_END } == true ||
				!c.undone && c.until?.let(::date)?.let { ChronoUnit.DAYS.between(it, input.today) in 0 until QUIET_AFTER_END } == true
		}
	}

	/** The combined effect of the block changes active today. */
	fun effect(changes: List<Change>, today: LocalDate): Effect =
		changes.filter { it.kind == "block" && it.activeOn(today) }.fold(Effect.NONE) { acc, c -> acc + c.effect }

	/** Every rule as it stands now (the same rules [review] runs), for screens that show why. */
	fun states(input: Input): List<RuleState> {
		val active = input.changes.filter { it.activeOn(input.today) }
		return rules().map { r ->
			RuleState(r.key, r.what, active.firstOrNull { it.key == r.key }, r.enter(input), r.exit(input), quiet(input, r.key))
		}
	}

	fun review(input: Input): Review {
		var stamp = input.now
		fun id() = "chg:${stamp++}"
		val added = ArrayList<Change>()
		val ended = LinkedHashMap<String, String>()
		val active = input.changes.filter { it.activeOn(input.today) }

		for (rule in rules()) {
			val running = active.firstOrNull { it.key == rule.key }
			if (running != null) {
				if (rule.exit(input)) ended[running.id] = input.today.toString()
				continue
			}
			if (quiet(input, rule.key)) continue
			val why = rule.enter(input) ?: continue
			added += Change(id(), rule.key, rule.what, why, "block", input.today.plusDays(rule.days).toString(), effect = rule.effect)
		}

		val plan = input.plan ?: return Review(added, ended, null)
		var next: Plan? = null
		val warnings = added.any { it.key == "ill" || it.key == "joint" }
		val end = plan.end()
		val blockOver = end != null && !input.today.isBefore(end)
		if (blockOver && plan.age(input.today) >= MIN_BLOCK_DAYS) {
			val lines = ArrayList<String>()
			var profile = input.profile
			val planned = adherence(plan, input.trained, input.today, 21)
			if (planned != null && planned.second >= 4 && planned.first < planned.second * 0.6 && profile.days > 2) {
				profile = profile.copy(days = profile.days - 1)
				lines += tr("%1\$d days instead of %2\$d: %3\$d of %4\$d sessions done", profile.days, input.profile.days, planned.first, planned.second)
			}
			val levels = Group.entries.associateWith { input.levels.level(it) }
			val avg = levels.values.average()
			val behind = levels.filter { it.value <= avg - 2 }.keys
			if (behind.isNotEmpty()) lines += tr("One more set for %s: behind the rest", behind.joinToString(", ") { it.lower })
			val built = PlanEngine.build(profile, input.levels, input.library, input.today, plan.version + 1, tr("New block"), plan, behind)
			val swaps = swaps(plan, built, input.library)
			lines += swaps
			next = built.copy(why = (listOf(tr("New block")) + lines).joinToString(". "))
			added += Change(id(), "block", tr("New block · %d weeks", built.weeks), lines.joinToString(". ").ifEmpty { tr("Block of %d weeks done", plan.weeks) }, "block", null, before = plan.fields())
		} else if (!warnings) {
			val hold = effect(active + added, input.today).hold
			if (!hold) {
				val steps = Progression.steps(plan, input.sessions, input.library, input.profile).filter { !quiet(input, "progress:${it.id}") }
				if (steps.isNotEmpty()) {
					next = Progression.apply(plan, steps).copy(version = plan.version + 1)
					for (s in steps) {
						val name = input.library[s.id]?.name ?: s.id
						val what = if (s.to.kg != s.from.kg) "$name ${fmt(s.to.kg)} kg" else if (s.to.hold) "$name ${s.to.reps} s" else tr("%1\$s %2\$d reps", name, s.to.reps)
						added += Change(id(), "progress:${s.id}", what, s.why, "block", null, before = plan.fields())
					}
				}
			}
		}
		return Review(added, ended, next)
	}

	/** Sessions done and planned in the last `days` days. */
	fun adherence(plan: Plan, trained: Map<String, Set<Group>>, today: LocalDate, days: Int): Pair<Int, Int>? {
		var planned = 0
		var done = 0
		val start = date(plan.start)
		for (i in 1..days) {
			val d = today.minusDays(i.toLong())
			if (start != null && d.isBefore(start)) continue
			if (plan.split[weekday(d)] == null) continue
			planned++
			if (trained[d.toString()].orEmpty().isNotEmpty()) done++
		}
		return if (planned == 0) null else done to planned
	}

	private fun swaps(old: Plan, new: Plan, library: Library): List<String> {
		val out = ArrayList<String>()
		for ((day, d) in new.split) {
			val before = old.split[day] ?: continue
			for ((a, b) in before.exercises.zip(d.exercises)) {
				if (a.id != b.id && a.ladder != null && a.ladder == b.ladder) out += "${library[a.id]?.name ?: a.id} → ${library[b.id]?.name ?: b.id}"
			}
		}
		return out.distinct().take(4)
	}

	private fun fmt(kg: Double): String = if (kg % 1.0 == 0.0) kg.toInt().toString() else kg.toString()
}
