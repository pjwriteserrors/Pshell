package dev.pshell.health.train

import dev.pshell.lib.ui.tr
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.str
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Stretching with the training (docs/health-stretching.md): a dynamic
 * warm-up for the muscles of the day (never long holds before lifting), a
 * cool-down of static holds for the muscles just trained, and the extra
 * sessions the user booked. Items are plan exercises with `tag` "warm",
 * "ramp", "cool" or "extra"; holds count seconds in `reps`.
 */
object Stretch {
	private val UPPER = setOf(Group.CHEST, Group.BACK, Group.SHOULDERS, Group.BICEPS, Group.TRICEPS)

	/** the static stretch for a trained group */
	private val COOL = mapOf(
		Group.CHEST to listOf("PS_Doorway_Chest_Stretch"), Group.BACK to listOf("PS_Lat_Stretch"), Group.SHOULDERS to listOf("PS_Cross_Body_Shoulder"),
		Group.BICEPS to listOf("PS_Biceps_Wall_Stretch"), Group.TRICEPS to listOf("Triceps_Stretch"), Group.LEGS to listOf("Seated_Floor_Hamstring_Stretch", "Quad_Stretch"),
		Group.GLUTES to listOf("PS_Pigeon"), Group.CORE to listOf("Childs_Pose"),
	)
	private val SESSIONS = mapOf(
		"full" to listOf("Cat_Stretch", "Childs_Pose", "Seated_Floor_Hamstring_Stretch", "PS_Hip_Flexor_Glute", "PS_Doorway_Chest_Stretch", "PS_Lat_Stretch", "PS_Open_Book", "Standing_Gastrocnemius_Calf_Stretch", "Quad_Stretch", "PS_Pigeon"),
		"hips" to listOf("PS_Hip_Flexor_Glute", "PS_Couch_Stretch", "PS_Pigeon", "Seated_Floor_Hamstring_Stretch", "Quad_Stretch", "Standing_Gastrocnemius_Calf_Stretch"),
		"back" to listOf("Cat_Stretch", "Childs_Pose", "PS_Open_Book", "PS_Thoracic_Extension", "PS_Chin_Tuck", "PS_Upper_Trap_Stretch", "PS_Supine_Twist"),
		"chest" to listOf("PS_Doorway_Chest_Stretch", "PS_Lat_Stretch", "PS_Cross_Body_Shoulder", "Triceps_Stretch", "PS_Biceps_Wall_Stretch", "PS_Open_Book"),
		"wind" to listOf("Childs_Pose", "PS_Supine_Twist", "Seated_Floor_Hamstring_Stretch", "PS_Pigeon"),
	)
	private val POSTURE_SESSION = mapOf(
		Posture.LORDOSIS to listOf("PS_Hip_Flexor_Glute", "PS_Couch_Stretch", "Childs_Pose", "PS_Pigeon"),
		Posture.HEAD to listOf("PS_Chin_Tuck", "PS_Doorway_Chest_Stretch", "PS_Open_Book", "PS_Upper_Trap_Stretch"),
	)

	private fun item(library: Library, id: String, sets: Int, reps: Int, hold: Boolean, tag: String): PlanExercise? =
		library[id]?.let { PlanExercise(id, sets, reps, 0.0, it.group, if (hold) 10 else 0, hold, null, tag) }

	private fun upper(day: PlanDay): Boolean = day.exercises.count { it.group in UPPER } >= day.exercises.size / 2.0

	/** Moving, not holding: the day's joints, the posture drills, one light set of the first exercise. */
	fun warmup(day: PlanDay, profile: Profile, library: Library, longer: Boolean): List<PlanExercise> {
		if (!profile.features.warmup || day.exercises.isEmpty()) return emptyList()
		val up = upper(day)
		val out = ArrayList<PlanExercise?>()
		if (up) {
			out += item(library, "Arm_Circles", 1, 20, false, "warm")
			out += item(library, "Cat_Stretch", 1, 8, false, "warm")
			out += item(library, if (Equipment.BANDS in profile.have || Equipment.GYM in profile.have) "Band_Pull_Apart" else "PS_Wall_Slide", 1, 15, false, "warm")
		} else {
			out += item(library, "PS_Leg_Swings", 1, 20, false, "warm")
			out += item(library, "Standing_Hip_Circles", 1, 16, false, "warm")
			out += item(library, "Bodyweight_Squat", 1, 10, false, "warm")
		}
		val posture = profile.posture
		if (Posture.HEAD in posture && (up || posture.size == 1)) {
			out += item(library, "PS_Chin_Tuck", 1, 10, false, "warm")
			out += item(library, "PS_Wall_Slide", 1, 10, false, "warm")
		}
		if (Posture.LORDOSIS in posture && (!up || posture.size == 1)) {
			out += item(library, "PS_Posterior_Pelvic_Tilt", 1, 10, false, "warm")
			out += item(library, "Butt_Lift_Bridge", 1, 12, false, "warm")
		}
		if (longer) out += item(library, "Worlds_Greatest_Stretch", 1, 10, false, "warm")
		val first = day.exercises.first()
		out += first.copy(sets = 1, reps = if (first.hold) (first.reps / 2).coerceAtLeast(10) else 8, kg = Math.round(first.kg * 0.5 * 2) / 2.0, rest = 30, tag = "ramp", ladder = null)
		return out.filterNotNull().distinctBy { it.id + it.tag }
	}

	/** Holds for the muscles trained (most sets first), and the posture stretches. */
	fun cooldown(day: PlanDay, profile: Profile, library: Library): List<PlanExercise> {
		if (!profile.features.cooldown || day.exercises.isEmpty()) return emptyList()
		val trained = day.exercises.filter { it.group != null }.groupBy { it.group!! }.mapValues { (_, l) -> l.sumOf { it.sets } }
			.entries.sortedByDescending { it.value }.map { it.key }.take(4)
		val ids = trained.flatMap { COOL[it].orEmpty() }.toMutableList()
		if (Posture.HEAD in profile.posture) ids += listOf("PS_Upper_Trap_Stretch", "PS_Suboccipital_Release")
		if (Posture.LORDOSIS in profile.posture) ids += listOf("PS_Hip_Flexor_Glute", "Childs_Pose")
		return ids.distinct().mapNotNull { item(library, it, 2, if (it == "PS_Hip_Flexor_Glute") 45 else 30, true, "cool") }
	}

	/** The extra session booked for a day, if any (rest days, fixed days, or n a week on the days with the least load). */
	fun extraOn(day: LocalDate, profile: Profile, plan: Plan?): Extra? {
		if (!profile.features.stretch) return null
		val wd = day.dayOfWeek.value - 1
		fun training(i: Int) = plan?.split?.containsKey(WEEKDAYS[i]) == true
		return profile.extras.firstOrNull { x ->
			when (x.`when`) {
				"rest" -> !training(wd)
				"days" -> wd in x.days
				else -> {
					val order = listOf(6, 3, 1, 5, 0, 2, 4)
					(order.filter { !training(it) } + order.filter { training(it) }).take(x.per).contains(wd)
				}
			}
		}
	}

	fun name(extra: Extra, profile: Profile): String = if (extra.focus != "auto") tr(Extra.FOCUS.first { it.first == extra.focus }.second)
	else when {
		Posture.LORDOSIS in profile.posture && Posture.HEAD in profile.posture -> tr("Hips & neck")
		Posture.LORDOSIS in profile.posture -> tr("Hips & lower back")
		Posture.HEAD in profile.posture -> tr("Neck & chest")
		else -> tr("Full body")
	}

	/** An extra session's holds: about one stretch per 2 minutes; auto = posture first, then the groups stretched least this week. */
	fun session(extra: Extra, profile: Profile, library: Library, week: Map<Group, Int>): List<PlanExercise> {
		val count = (extra.minutes / 2).coerceIn(3, 12)
		val ids = if (extra.focus != "auto") SESSIONS[extra.focus].orEmpty()
		else (profile.posture.flatMap { POSTURE_SESSION[it].orEmpty() } + SESSIONS.getValue("full").sortedBy { id -> library[id]?.group?.let { week[it] } ?: 0 }).distinct()
		val usable = ids.filter { library[it] != null }.ifEmpty { return emptyList() }
		return (0 until count).map { usable[it % usable.size] }.distinct().mapNotNull { item(library, it, 2, 30, true, "extra") }
	}

	/** Seconds held per item and a few for moving into it. */
	fun seconds(e: PlanExercise): Int = if (e.hold) e.sets * (e.reps + 10) else e.sets * e.reps * 3

	fun minutes(items: List<PlanExercise>): Int = Math.round(items.sumOf { seconds(it) } / 60.0).toInt()

	/** Stretching minutes and seconds per group in a week (Monday … Sunday) from the sessions' `stretch` lists. */
	data class Week(val minutes: Int, val byGroup: Map<Group, Int>)

	fun week(sessions: Map<String, Fields>, library: Library, monday: LocalDate, zone: ZoneId = ZoneId.systemDefault()): Week {
		var secs = 0
		val by = HashMap<Group, Int>()
		for ((id, s) in sessions) {
			val start = id.removePrefix("ses:").toLongOrNull() ?: continue
			val d = Instant.ofEpochMilli(start).atZone(zone).toLocalDate()
			if (d.isBefore(monday) || !d.isBefore(monday.plusDays(7))) continue
			for (e in s["stretch"].list) {
				if (e["phase"].str == "ramp") continue
				val n = e["sets"].list.sumOf { set -> if (e["hold"].flag(false)) set["reps"].int() + 10 else set["reps"].int() * 3 }
				secs += n
				library[e["id"].str]?.group?.let { by.merge(it, n, Int::plus) }
			}
		}
		return Week(Math.round(secs / 60.0).toInt(), by)
	}

	fun monday(day: LocalDate): LocalDate = day.minusDays((day.dayOfWeek.value - 1).toLong())
}
