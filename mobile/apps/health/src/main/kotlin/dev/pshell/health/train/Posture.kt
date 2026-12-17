package dev.pshell.health.train

import dev.pshell.lib.ui.tr
import dev.pshell.lib.core.get
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import java.time.Instant
import java.time.ZoneId

/**
 * Posture work inside the plan (docs/health-stretching.md "Posture"): swaps
 * that keep the muscle group and the sets, so muscle building loses nothing,
 * and a few small additions. `profile.posture`: "lordosis" (arched lower
 * back), "head" (forward head).
 */
object Posture {
	const val LORDOSIS = "lordosis"
	const val HEAD = "head"

	private val UPPER = setOf(Pattern.PUSH_H, Pattern.PUSH_V, Pattern.PULL_H, Pattern.PULL_V)
	private val PULLING = setOf(Pattern.PULL_H, Pattern.PULL_V)
	private val PUSHING = setOf(Pattern.PUSH_H, Pattern.PUSH_V)

	/** core slots that keep the pelvis neutral, one per day in turn */
	private val CORE = listOf("Dead_Bug", "PS_RKC_Plank", "PS_Bird_Dog")

	/** A cue on the big lifts while posture is corrected. */
	fun cue(e: Exercise): String? {
		val n = e.name.lowercase()
		return when {
			Regex("overhead|military|shoulder press|push press|arnold").containsMatchIn(n) -> tr("Ribs down, glutes tight – no arch")
			Regex("squat|leg press|lunge").containsMatchIn(n) -> tr("Brace, pelvis neutral at the bottom")
			Regex("deadlift|good morning|hip thrust|bridge|romanian").containsMatchIn(n) -> tr("Hinge at the hips, no arch at the top")
			else -> null
		}
	}

	private fun usable(id: String, profile: Profile, library: Library): Exercise? =
		library[id]?.takeIf { it.fits(profile.have) && Limits.allows(it, profile.limits) }

	private fun made(e: Exercise, sets: Int, reps: Int, hold: Boolean, rest: Int = 60): PlanExercise =
		PlanExercise(e.id, sets, reps, 0.0, e.group, rest, hold, null, "posture")

	/** One plan day with the posture swaps and additions. */
	fun apply(list: List<PlanExercise>, profile: Profile, library: Library, patterns: List<Pattern>, weekday: String = ""): List<PlanExercise> {
		val want = profile.posture
		if (want.isEmpty()) return list
		val out = list.toMutableList()
		val seed = WEEKDAYS.indexOf(weekday).coerceAtLeast(0)
		if (LORDOSIS in want) {
			val i = out.indexOfFirst { it.group == Group.CORE && it.tag != "posture" }
			if (i >= 0) {
				val core = (0 until CORE.size).map { CORE[(seed + it) % CORE.size] }.firstNotNullOfOrNull { usable(it, profile, library) }
				if (core != null && core.id != out[i].id) {
					val hold = core.id == "PS_RKC_Plank"
					out[i] = made(core, out[i].sets, if (hold) 20 else if (core.id == "PS_Bird_Dog") 8 else 10, hold, out[i].rest)
				}
			}
		}
		if (HEAD in want && patterns.any { it in UPPER }) {
			val raise = out.indexOfFirst { it.group == Group.SHOULDERS && library[it.id]?.compound == false && it.tag != "posture" && it.sets > 2 }
			if (raise >= 0) out[raise] = out[raise].copy(sets = out[raise].sets - 1, tag = "posture")
			val pull = listOf("Face_Pull", "Band_Pull_Apart", "PS_Prone_YTW").firstNotNullOfOrNull { usable(it, profile, library) }
			if (pull != null && out.none { it.id == pull.id }) out += made(pull, if (patterns.any { it in PUSHING }) 3 else 2, if (pull.id == "PS_Prone_YTW") 8 else 15, false)
			if (patterns.any { it in PULLING } && patterns.none { it in PUSHING }) usable("PS_Chin_Tuck_Head_Lift", profile, library)?.let { out += made(it, 2, 10, false, 45) }
		}
		return out
	}

	/** A monthly check (`pc:<ms>`): the back of the head to the wall in cm, the hip flexors (Thomas test). */
	data class Check(val at: Long, val wall: Double, val hipsFree: Boolean) {
		fun fields(): Map<String, Any?> = mapOf("wall" to wall, "hip" to if (hipsFree) "ok" else "tight")
	}

	fun checks(training: Map<String, Fields>): List<Check> = training.prefixed("pc:").mapNotNull { (id, o) ->
		val at = id.removePrefix("pc:").toLongOrNull() ?: return@mapNotNull null
		val wall = o["wall"].num ?: return@mapNotNull null
		Check(at, wall, o["hip"].str == "ok")
	}.sortedBy { it.at }

	/** How straight, 0 (the first check) … 1: the wall gap towards 2 cm, the hip flexors free. */
	fun straight(checks: List<Check>): Float {
		if (checks.isEmpty()) return 0f
		val first = checks.first().wall
		val last = checks.last().wall
		val goal = 2.0
		var q = if (first > goal) 0.8 * (first - last) / (first - goal) else 0.8
		if (last <= goal) q += 0.2
		if (checks.last().hipsFree) q += 0.2
		return q.toFloat().coerceIn(0f, 1f)
	}

	fun month(at: Long, zone: ZoneId = ZoneId.systemDefault()): String =
		Instant.ofEpochMilli(at).atZone(zone).month.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.ENGLISH)
}
