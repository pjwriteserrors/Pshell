package dev.pshell.health.train

import dev.pshell.lib.ui.tr

/** The kind of movement a slot of a training day asks for. */
enum class Pattern { PUSH_H, PUSH_V, PULL_V, PULL_H, FLY, RAISE, REAR, BICEPS, TRICEPS, FOREARMS, CORE, SQUAT, HINGE, LUNGE, GLUTE, CALF }

/** A variant on a ladder: from this level on it is the default. */
data class Rung(val level: Int, val id: String, val english: String? = null) {
	/** its own label in the language in use */
	val label: String? get() = english?.let { tr(it) }
}

/** Variants of one movement by level (push-ups: knee → … → diamond). */
data class Ladder(val key: String, private val english: String, val group: Group, val pattern: Pattern, val rungs: List<Rung>) {
	/** the name in the language in use */
	val name: String get() = tr(english)
}

/** What a muscle group's level means for one ladder: the default, the easier ones (a tap away), the harder ones still locked. */
data class Variants(val ladder: Ladder, val default: Rung, val easier: List<Rung>, val harder: List<Rung>)

/**
 * Limits of the profile ("knee-left", "shoulder", …): which exercises they
 * rule out, by name. The side does not matter for the choice.
 */
object Limits {
	private val RULES = mapOf(
		"knee" to Regex("lunge|split squat|pistol|jump|plyo|full squat|^barbell squat|hack squat|sissy|kneeling squat|step-up with knee|box squat"),
		"shoulder" to Regex("overhead|shoulder press|military|arnold|handstand|dips|upright row|behind the neck|snatch|jerk|push press"),
		"back" to Regex("deadlift|good morning|^barbell squat|full squat|bent over barbell row|hyperextension|clean|snatch"),
		"wrist" to Regex("wrist|push-?up|pushup|handstand|front squat|clean|plyo"),
		"elbow" to Regex("skull|triceps extension|dips|close-grip|tricep"),
		"hip" to Regex("pistol|lunge|split squat|full squat|sumo|jump"),
		"ankle" to Regex("jump|plyo|calf raise|lunge|skip|sprint"),
		"neck" to Regex("neck|shrug|headstand|handstand"),
	)

	fun base(limit: String): String = limit.lowercase().substringBefore('-').let { if (it == "lower") "back" else it }

	fun allows(exercise: Exercise, limits: List<String>): Boolean {
		val name = exercise.name.lowercase()
		return limits.none { RULES[base(it)]?.containsMatchIn(name) == true }
	}

	/** The limit that rules an exercise out, for a reason ("knee"). */
	fun blocking(exercise: Exercise, limits: List<String>): String? {
		val name = exercise.name.lowercase()
		return limits.firstOrNull { RULES[base(it)]?.containsMatchIn(name) == true }?.let(::base)
	}
}

object Ladders {
	/** The hand-made ladders of the main movements; more come from the library (generated). */
	val CORE: List<Ladder> = listOf(
		Ladder("push_ups", "Push-ups", Group.CHEST, Pattern.PUSH_H, listOf(
			Rung(1, "Incline_Push-Up", "Incline push-ups"), Rung(3, "Pushups", "Push-ups"), Rung(5, "Push-Up_Wide", "Wide push-ups"),
			Rung(7, "Push-Ups_With_Feet_Elevated", "Decline push-ups"), Rung(10, "Push-Ups_-_Close_Triceps_Position", "Diamond push-ups"),
		)),
		Ladder("db_press", "Dumbbell press", Group.CHEST, Pattern.PUSH_H, listOf(
			Rung(1, "Dumbbell_Bench_Press"), Rung(4, "Incline_Dumbbell_Press"), Rung(6, "Decline_Dumbbell_Bench_Press"), Rung(8, "One_Arm_Dumbbell_Bench_Press"),
		)),
		Ladder("bench_press", "Bench press", Group.CHEST, Pattern.PUSH_H, listOf(
			Rung(2, "Barbell_Bench_Press_-_Medium_Grip"), Rung(5, "Barbell_Incline_Bench_Press_-_Medium_Grip"), Rung(8, "Wide-Grip_Barbell_Bench_Press"),
		)),
		Ladder("fly", "Flyes", Group.CHEST, Pattern.FLY, listOf(Rung(2, "Dumbbell_Flyes"), Rung(4, "Incline_Dumbbell_Flyes"), Rung(6, "Bent-Arm_Dumbbell_Pullover"))),
		Ladder("pull_ups", "Pull-ups", Group.BACK, Pattern.PULL_V, listOf(
			Rung(1, "Band_Assisted_Pull-Up"), Rung(2, "Scapular_Pull-Up"), Rung(4, "Chin-Up"), Rung(6, "Pullups"),
			Rung(8, "Wide-Grip_Rear_Pull-Up"), Rung(10, "One_Arm_Chin-Up"),
		)),
		Ladder("rows", "Rows", Group.BACK, Pattern.PULL_H, listOf(
			Rung(1, "Inverted_Row"), Rung(2, "One-Arm_Dumbbell_Row"), Rung(4, "Bent_Over_Two-Dumbbell_Row"), Rung(6, "Bent_Over_Barbell_Row"),
		)),
		Ladder("back_ext", "Back extensions", Group.BACK, Pattern.HINGE, listOf(
			Rung(1, "Superman"), Rung(4, "Hyperextensions_With_No_Hyperextension_Bench"),
		)),
		Ladder("shoulder_press", "Shoulder press", Group.SHOULDERS, Pattern.PUSH_V, listOf(
			Rung(1, "Shoulder_Press_-_With_Bands"), Rung(2, "Dumbbell_Shoulder_Press"), Rung(5, "Arnold_Dumbbell_Press"),
			Rung(6, "Barbell_Shoulder_Press"), Rung(10, "Handstand_Push-Ups", "Handstand push-ups"),
		)),
		Ladder("raises", "Lateral raises", Group.SHOULDERS, Pattern.RAISE, listOf(
			Rung(1, "Lateral_Raise_-_With_Bands"), Rung(2, "Side_Lateral_Raise"), Rung(5, "Seated_Side_Lateral_Raise"),
		)),
		Ladder("rear", "Rear delts", Group.SHOULDERS, Pattern.REAR, listOf(Rung(1, "Band_Pull_Apart"), Rung(3, "Reverse_Flyes"))),
		Ladder("curls", "Curls", Group.BICEPS, Pattern.BICEPS, listOf(
			Rung(1, "Dumbbell_Bicep_Curl"), Rung(2, "Hammer_Curls"), Rung(4, "Incline_Dumbbell_Curl"), Rung(6, "Standing_Concentration_Curl"),
			Rung(7, "Barbell_Curl"), Rung(8, "Zottman_Curl"),
		)),
		Ladder("chin_curls", "Chin-ups", Group.BICEPS, Pattern.BICEPS, listOf(Rung(3, "Chin-Up"))),
		Ladder("dips", "Dips", Group.TRICEPS, Pattern.TRICEPS, listOf(
			Rung(1, "Bench_Dips"), Rung(5, "Dips_-_Triceps_Version"), Rung(8, "Push-Ups_-_Close_Triceps_Position", "Diamond push-ups"),
		)),
		Ladder("triceps_db", "Triceps extensions", Group.TRICEPS, Pattern.TRICEPS, listOf(
			Rung(1, "Standing_Towel_Triceps_Extension"), Rung(2, "Tricep_Dumbbell_Kickback"), Rung(4, "Standing_One-Arm_Dumbbell_Triceps_Extension"),
			Rung(3, "Band_Skull_Crusher"),
		).sortedBy { it.level }),
		Ladder("wrist", "Wrist curls", Group.FOREARMS, Pattern.FOREARMS, listOf(
			Rung(1, "Seated_Dumbbell_Palms-Up_Wrist_Curl"), Rung(3, "Palms-Up_Dumbbell_Wrist_Curl_Over_A_Bench"), Rung(5, "Farmers_Walk"),
		)),
		Ladder("core", "Core", Group.CORE, Pattern.CORE, listOf(
			Rung(1, "Dead_Bug"), Rung(2, "Crunches"), Rung(3, "Plank"), Rung(5, "Side_Bridge"), Rung(6, "Reverse_Crunch"),
			Rung(8, "Flat_Bench_Lying_Leg_Raise"), Rung(10, "Hanging_Leg_Raise"),
		)),
		Ladder("squat", "Squats", Group.LEGS, Pattern.SQUAT, listOf(
			Rung(1, "Bodyweight_Squat"), Rung(2, "Squats_-_With_Bands"), Rung(3, "Goblet_Squat"), Rung(5, "Dumbbell_Squat"),
			Rung(6, "Barbell_Squat"), Rung(8, "Freehand_Jump_Squat", "Jump squats"), Rung(10, "Kettlebell_Pistol_Squat", "Pistol squats"),
		)),
		Ladder("lunge", "Lunges", Group.LEGS, Pattern.LUNGE, listOf(
			Rung(1, "Step-up_with_Knee_Raise", "Step-ups"), Rung(2, "Bodyweight_Walking_Lunge"), Rung(3, "Dumbbell_Step_Ups"),
			Rung(4, "Dumbbell_Lunges"), Rung(6, "Dumbbell_Rear_Lunge"), Rung(7, "Split_Squat_with_Dumbbells"),
		)),
		Ladder("hinge", "Deadlifts", Group.LEGS, Pattern.HINGE, listOf(
			Rung(1, "Band_Good_Morning"), Rung(2, "Stiff-Legged_Dumbbell_Deadlift"), Rung(4, "Romanian_Deadlift"),
			Rung(5, "Kettlebell_One-Legged_Deadlift"), Rung(6, "Barbell_Deadlift"), Rung(9, "Natural_Glute_Ham_Raise"),
		)),
		Ladder("calves", "Calf raises", Group.LEGS, Pattern.CALF, listOf(
			Rung(1, "Calf_Raises_-_With_Bands"), Rung(2, "Standing_Dumbbell_Calf_Raise"), Rung(4, "Dumbbell_Seated_One-Leg_Calf_Raise"),
			Rung(5, "Calf_Raise_On_A_Dumbbell"),
		)),
		Ladder("bridge", "Glute bridges", Group.GLUTES, Pattern.GLUTE, listOf(
			Rung(1, "Butt_Lift_Bridge"), Rung(3, "Glute_Kickback"), Rung(5, "Single_Leg_Glute_Bridge"), Rung(6, "Barbell_Glute_Bridge"),
			Rung(8, "Barbell_Hip_Thrust"),
		)),
	)

	private val PATTERN_OF_GROUP = mapOf(
		Group.CHEST to Pattern.PUSH_H, Group.BACK to Pattern.PULL_H, Group.SHOULDERS to Pattern.RAISE, Group.BICEPS to Pattern.BICEPS,
		Group.TRICEPS to Pattern.TRICEPS, Group.FOREARMS to Pattern.FOREARMS, Group.CORE to Pattern.CORE, Group.GLUTES to Pattern.GLUTE,
		Group.LEGS to Pattern.SQUAT,
	)

	/** The level an exercise of the library stands for (beginner 1–3, intermediate 4–7, expert 8–10). */
	fun levelOf(exercise: Exercise): Int {
		val base = when (exercise.rank) {
			2 -> 8
			1 -> 4
			else -> 1
		}
		val bonus = (if (exercise.compound) 1 else 0) + (if (exercise.bodyweight && exercise.rank > 0) 1 else 0) +
			(if (exercise.category == "plyometrics") 1 else 0)
		return (base + bonus).coerceIn(1, 10)
	}

	/** Every strength exercise of a group as a ladder, by the level the library gives it. */
	fun generated(library: Library, group: Group): Ladder {
		val rungs = library.forGroup(group).filter { it.strength && it.category != "stretching" }
			.map { Rung(levelOf(it), it.id) }
			.sortedWith(compareBy<Rung>({ it.level }, { library[it.id]?.name?.length ?: 0 }, { it.id }))
		return Ladder("more_${group.key}", tr("More %s", group.lower), group, PATTERN_OF_GROUP.getValue(group), rungs)
	}

	fun byKey(key: String): Ladder? = CORE.firstOrNull { it.key == key }

	/** The hand-made ladder an exercise is on (the first, when it is on several). */
	fun ladderOf(id: String): Ladder? = CORE.firstOrNull { l -> l.rungs.any { it.id == id } }

	fun forPattern(pattern: Pattern): List<Ladder> = CORE.filter { it.pattern == pattern }

	/** The rungs that can be done with what there is and the limits allow. */
	fun usable(ladder: Ladder, library: Library, have: Set<String>, limits: List<String>): List<Rung> = ladder.rungs.filter { rung ->
		val exercise = library[rung.id] ?: return@filter false
		exercise.fits(have) && Limits.allows(exercise, limits)
	}

	/** The harder variant is the default for the level; the easier ones stay available; harder ones are locked. */
	fun variants(ladder: Ladder, level: Int, library: Library, have: Set<String>, limits: List<String>): Variants? {
		val usable = usable(ladder, library, have, limits)
		if (usable.isEmpty()) return null
		val reached = usable.filter { it.level <= level }
		val default = reached.lastOrNull() ?: usable.first()
		return Variants(ladder, default, reached.filter { it != default }, usable.filter { it.level > default.level })
	}

	/** A label for a rung: its own, or the exercise's name. */
	fun label(rung: Rung, library: Library): String = rung.label ?: library[rung.id]?.name ?: rung.id
}
