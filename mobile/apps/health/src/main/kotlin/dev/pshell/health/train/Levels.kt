package dev.pshell.health.train

import dev.pshell.lib.ui.trn
import dev.pshell.lib.ui.tr
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.str
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** A muscle group's level: `best` is the highest it reached (a level won back gives no new unlock), `fell` the level it fell from. */
data class GroupLevel(val level: Int = 1, val points: Int = 0, val last: String? = null, val best: Int = 1, val fell: Int? = null)

/** Something to show after a session or a settle: a level up (an unlock ready) or a level lost. */
data class LevelEvent(val group: Group, val from: Int, val to: Int, val why: String)

/**
 * The `levels` record: per muscle group {level, points, last, best, fell},
 * `total`, `rank`, `unlocks` (ready, unspent) and `settled` (the last day the
 * skipped days were counted).
 */
data class Levels(val groups: Map<Group, GroupLevel>, val unlocks: Int = 0, val settled: String? = null) {
	fun of(group: Group): GroupLevel = groups[group] ?: GroupLevel()

	fun level(group: Group): Int = of(group).level

	/** 1 plus every level above 1 of every group. */
	val total: Int get() = 1 + Group.entries.sumOf { level(it) - 1 }

	val rank: String get() = Leveling.rank(total)

	/** How far to the next level, 0..1 (the variant screen shows it; unlocks never show a distance). */
	fun progress(group: Group): Double {
		val g = of(group)
		val from = Leveling.need(g.level)
		val to = Leveling.need(g.level + 1)
		return ((g.points - from).toDouble() / (to - from)).coerceIn(0.0, 1.0)
	}

	fun fields(): Map<String, Any?> = Group.entries.associate { g ->
		val v = of(g)
		g.key to mapOf("level" to v.level, "points" to v.points, "last" to v.last, "best" to v.best, "fell" to v.fell)
	} + mapOf("total" to total, "rank" to rank, "unlocks" to unlocks, "settled" to settled)

	companion object {
		fun of(record: Fields?): Levels {
			if (record == null) return Levels(emptyMap())
			val groups = Group.entries.associateWith { g ->
				val o = record[g.key].obj()
				val level = o["level"].int(1).coerceAtLeast(1)
				GroupLevel(level, o["points"].int(), o["last"].str.ifEmpty { null }, o["best"].int(level), o["fell"].int(0).takeIf { it > 0 })
			}
			return Levels(groups, record["unlocks"].int(), record["settled"].str.ifEmpty { null })
		}
	}
}

object Leveling {
	const val MAX = 20
	const val CLEAN = 10
	const val DONE = 3
	const val SECONDARY = 4
	const val MISSED = 40

	/** Points needed to be at a level: 2 → 100, 3 → 300, 5 → 1000, 10 → 4500. */
	fun need(level: Int): Int = 50 * level * (level - 1)

	private val TIERS = listOf(1 to "Rookie", 4 to "Bronze Mover", 10 to "Silver Mover", 20 to "Iron Athlete", 30 to "Steel Athlete", 45 to "Gold Athlete", 60 to "Titan", 75 to "Legend")

	/** "Iron Athlete II": the tier of the total level, I–III by thirds of the tier. */
	fun rank(total: Int): String {
		val index = TIERS.indexOfLast { total >= it.first }.coerceAtLeast(0)
		val (from, name) = TIERS[index]
		val to = TIERS.getOrNull(index + 1)?.first ?: (from + 15)
		val third = ((total - from) * 3 / (to - from)).coerceIn(0, 2)
		return "${tr(name)} ${listOf("I", "II", "III")[third]}"
	}

	/** Start levels from experience; for a female body the upper body starts one lower (all can be changed). */
	fun start(profile: Profile): Levels {
		val base = when (profile.experience) {
			"advanced" -> 5
			"intermediate" -> 3
			else -> 1
		}
		val upper = setOf(Group.CHEST, Group.SHOULDERS, Group.TRICEPS, Group.BICEPS, Group.BACK)
		return Levels(Group.entries.associateWith { g ->
			val level = (if (profile.sex == "female" && g in upper) base - 1 else base).coerceAtLeast(1)
			GroupLevel(level, need(level), null, level)
		})
	}

	/** Whether a set met its target (no target: any reps count). */
	fun clean(set: Fields, target: Target?): Boolean {
		val reps = set["reps"].int()
		if (target == null) return reps > 0
		return reps >= target.reps && set["kg"].dbl() + 1e-6 >= target.kg
	}

	/** The points a session gives each muscle group: clean sets count fully, done sets a little, secondary muscles a bit. */
	fun pointsOf(session: Fields, library: Library): Map<Group, Int> {
		val out = HashMap<Group, Int>()
		for (entry in session["exercises"].list) {
			val exercise = library[entry["id"].str] ?: continue
			val primary = exercise.group ?: continue
			val target = Target.of(entry["target"])
			for (set in entry["sets"].list) {
				val o = set.obj()
				if (o["reps"].int() <= 0) continue
				val clean = clean(o, target)
				out.merge(primary, if (clean) CLEAN else DONE, Int::plus)
				if (clean) (exercise.groups - primary).forEach { out.merge(it, SECONDARY, Int::plus) }
			}
		}
		return out
	}

	private fun adjust(level: Int, points: Int): Int {
		var l = level
		while (l < MAX && points >= need(l + 1)) l++
		// down only when clearly below, so a few points either way do not flip it
		while (l > 1 && points < need(l) - 50) l--
		return l
	}

	/** A finished session: its points go to the groups; a new best level is an unlock. */
	fun award(levels: Levels, session: Fields, library: Library, day: String): Pair<Levels, List<LevelEvent>> {
		val points = pointsOf(session, library)
		var unlocks = levels.unlocks
		val events = ArrayList<LevelEvent>()
		val groups = levels.groups.toMutableMap()
		for ((group, gain) in points) {
			val old = levels.of(group)
			val total = old.points + gain
			val level = adjust(old.level, total)
			if (level > old.best) unlocks += level - old.best
			if (level > old.level) events += LevelEvent(group, old.level, level, tr("%1\$s level %2\$d", tr(group.label), level))
			groups[group] = GroupLevel(level, total, day, maxOf(old.best, level), old.fell?.takeIf { level < it })
		}
		return levels.copy(groups = groups, unlocks = unlocks) to events
	}

	/**
	 * Counts the days since the last settle up to yesterday: a planned group not
	 * trained loses points, unless that day was excused (ill, headache). A group
	 * of the plan not trained for more than two weeks loses a little every day.
	 */
	fun settle(
		levels: Levels,
		plan: Plan?,
		trained: Map<String, Set<Group>>,
		excused: Set<String>,
		today: LocalDate,
		enabled: Boolean,
	): Pair<Levels, List<LevelEvent>> {
		val yesterday = today.minusDays(1)
		val from = levels.settled?.let(::date)?.plusDays(1) ?: yesterday
		if (plan == null || !enabled || from.isAfter(yesterday)) return levels.copy(settled = yesterday.toString()) to emptyList()
		val groups = levels.groups.toMutableMap()
		val missed = HashMap<Group, Int>()
		val planned = plan.split.values.flatMap { it.groups() }.toSet()
		var day = maxOf(from, yesterday.minusDays(60))
		while (!day.isAfter(yesterday)) {
			val key = day.toString()
			if (key !in excused && !day.isBefore(date(plan.start) ?: day)) {
				val want = plan.split[weekday(day)]?.groups().orEmpty()
				val done = trained[key].orEmpty()
				for (g in want - done) {
					missed.merge(g, 1, Int::plus)
					groups[g] = groups.getOrDefault(g, GroupLevel()).let { it.copy(points = (it.points - MISSED).coerceAtLeast(0)) }
				}
				for (g in planned) {
					val v = groups.getOrDefault(g, GroupLevel())
					val last = v.last?.let(::date) ?: continue
					if (ChronoUnit.DAYS.between(last, day) > 14) groups[g] = v.copy(points = (v.points - 10).coerceAtLeast(0))
				}
			}
			day = day.plusDays(1)
		}
		val events = ArrayList<LevelEvent>()
		for ((g, v) in groups.toMap()) {
			val level = adjust(v.level, v.points)
			if (level < v.level) {
				val n = missed[g] ?: 0
				val why = if (n > 0) if (n == 1) tr("%1\$d %2\$s day skipped", n, g.lower) else tr("%1\$d %2\$s days skipped", n, g.lower) else tr("Not trained for over two weeks")
				events += LevelEvent(g, v.level, level, why)
				groups[g] = v.copy(level = level, fell = v.fell ?: v.level)
			}
		}
		return levels.copy(groups = groups, settled = yesterday.toString()) to events
	}

	/** About how many sessions win a fallen level back ("back with 2 sessions"). */
	fun sessionsBack(levels: Levels, group: Group, sessions: List<Fields>, library: Library): Int? {
		val g = levels.of(group)
		val target = g.fell ?: return null
		val gains = sessions.map { pointsOf(it, library)[group] ?: 0 }.filter { it > 0 }.takeLast(5)
		val per = if (gains.isEmpty()) 60.0 else gains.average()
		return Math.ceil((need(target) - g.points) / per).toInt().coerceAtLeast(1)
	}

	/** Points earned in the week of `today` (Monday on). */
	fun weekPoints(sessions: Map<String, Fields>, library: Library, today: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Int {
		val monday = today.minusDays((today.dayOfWeek.value - 1).toLong())
		return sessions.filter { (id, _) ->
			val ms = id.removePrefix("ses:").toLongOrNull() ?: return@filter false
			!Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().isBefore(monday)
		}.values.sumOf { pointsOf(it, library).values.sum() }
	}

	/** The days and the groups trained on them, from the sessions. */
	fun trainedDays(sessions: Map<String, Fields>, library: Library, zone: ZoneId = ZoneId.systemDefault()): Map<String, Set<Group>> {
		val out = HashMap<String, MutableSet<Group>>()
		for ((id, s) in sessions) {
			val ms = id.removePrefix("ses:").toLongOrNull() ?: s["start"].long
			if (ms <= 0) continue
			val day = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().toString()
			for (e in s["exercises"].list) {
				if (e["sets"].list.none { it["reps"].int() > 0 }) continue
				library[e["id"].str]?.group?.let { out.getOrPut(day) { HashSet() }.add(it) }
			}
		}
		return out
	}
}
