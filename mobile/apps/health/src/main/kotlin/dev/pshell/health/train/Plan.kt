package dev.pshell.health.train

import dev.pshell.lib.ui.tr
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

/** Every feature of the planner on unless set false (`profile.features`). */
data class Features(val values: Map<String, Boolean> = emptyMap()) {
	operator fun get(key: String): Boolean = values[key] ?: true
	val levels get() = this["levels"]
	val loseLevels get() = this["lose_levels"] && levels
	val cycle get() = values["cycle"] ?: false
	val cards get() = this["cards"]
	val effects get() = this["effects"] && cards
	val streak get() = this["streak"]
	val review get() = this["review"]
	val watch get() = this["watch"]
	val coachPc get() = this["coach_pc"]
	/** off unless switched on (the mockup's default) */
	val playlist get() = values["playlist"] ?: false
	/** warm-up and cool-down with every workout, extra sessions (docs/health-stretching.md) */
	val stretch get() = this["stretch"]
	val warmup get() = this["warmup"] && stretch
	val cooldown get() = this["cooldown"] && stretch
}

/** A booked stretching session: every rest day, fixed weekdays (0 = Monday) or n per week. */
data class Extra(val id: Int, val `when`: String, val days: List<Int>, val per: Int, val focus: String, val minutes: Int, val time: String) {
	fun fields(): Map<String, Any?> = mapOf("id" to id, "when" to `when`, "days" to days, "per" to per, "focus" to focus, "min" to minutes, "time" to time.ifEmpty { null }).filterValues { it != null }

	companion object {
		val FOCUS = listOf("auto" to "Auto", "full" to "Full body", "hips" to "Hips & legs", "back" to "Back & neck", "chest" to "Chest & shoulders", "wind" to "Wind-down")

		fun of(o: Fields): Extra = Extra(
			o["id"].int(), o["when"].str.ifEmpty { "rest" }, o["days"].list.mapNotNull { it.num?.toInt() }.filter { it in 0..6 },
			o["per"].int(1).coerceIn(1, 6), o["focus"].str.ifEmpty { "auto" }, o["min"].int(15).coerceIn(5, 60), o["time"].str,
		)
	}
}

/** Optional cycle mode: the first day of the last period and the usual length. */
data class Cycle(val start: LocalDate, val length: Int = 28) {
	/** Day 1.. of the cycle on a day. */
	fun dayOf(day: LocalDate): Int = (Math.floorMod(ChronoUnit.DAYS.between(start, day), length.toLong()) + 1).toInt()
}

data class Profile(
	val sex: String = "none",
	val born: String = "",
	val weight: Double? = null,
	val height: Double? = null,
	val bodyfat: Double? = null,
	val equipment: List<String> = emptyList(),
	val goal: String = "fit",
	val days: Int = 3,
	val minutes: Int = 40,
	val limits: List<String> = emptyList(),
	val experience: String = "beginner",
	val cycle: Cycle? = null,
	val features: Features = Features(),
	/** training days picked by hand (mon..sun); empty: [days] and the engine's own days */
	val weekdays: List<String> = emptyList(),
	/** muscle groups built up more (legs, glutes, arms, chest, back, shoulders, core); empty = full body */
	val focus: List<String> = emptyList(),
	/** what to correct: "lordosis" (arched lower back), "head" (forward head) */
	val posture: List<String> = emptyList(),
	val extras: List<Extra> = emptyList(),
	/** stretching minutes a week */
	val stretchGoal: Int = 50,
	/** handles, bar and plates, or fixed pairs */
	val weights: Weights = Weights(),
) {
	val have: Set<String> get() = Equipment.ids(equipment)

	fun age(today: LocalDate): Int? {
		val year = born.take(4).toIntOrNull() ?: return null
		val birthday = date(born)
		return if (birthday != null) ChronoUnit.YEARS.between(birthday, today).toInt() else today.year - year
	}

	companion object {
		fun of(record: Fields?): Profile {
			if (record == null) return Profile()
			val f = record["features"].obj().mapNotNull { (k, v) -> (v.flag(true)).let { k to it } }.toMap()
			val cycle = record["cycle"].obj().let { c -> date(c["start"].str)?.let { Cycle(it, c["length"].int(28).coerceIn(20, 45)) } }
			return Profile(
				sex = record["sex"].str.ifEmpty { "none" },
				born = record["born"].str,
				weight = record["weight"].dbl(0.0).takeIf { it > 0 },
				height = record["height"].dbl(0.0).takeIf { it > 0 },
				bodyfat = record["bodyfat"].dbl(0.0).takeIf { it > 0 },
				equipment = record["equipment"].strings(),
				goal = record["goal"].str.ifEmpty { "fit" },
				days = record["days"].int(3).coerceIn(1, 6),
				minutes = record["minutes"].int(40).coerceIn(10, 120),
				limits = record["limits"].strings(),
				experience = record["experience"].str.ifEmpty { "beginner" },
				cycle = cycle,
				features = Features(f),
				weekdays = record["weekdays"].strings().filter { it in WEEKDAYS }.distinct().sortedBy { WEEKDAYS.indexOf(it) }.take(6),
				focus = record["focus"].strings().filter { it in PlanEngine.FOCUS }.distinct(),
				posture = record["posture"].strings().filter { it == "lordosis" || it == "head" }.distinct(),
				extras = record["stretch"].obj()["extras"].list.map { Extra.of(it.obj()) },
				stretchGoal = record["stretch"].obj()["goal"].int(50).coerceIn(10, 300),
				weights = Weights.of(record["weights"].obj()),
			)
		}
	}
}

/** What a set is meant to be. */
data class Target(val sets: Int, val reps: Int, val kg: Double) {
	companion object {
		fun of(e: kotlinx.serialization.json.JsonElement?): Target? {
			val o = e as? Fields ?: return null
			if (o["reps"] == null) return null
			return Target(o["sets"].int(1), o["reps"].int(), o["kg"].dbl())
		}
	}
}

/** One exercise of a plan day: reps are seconds when `hold`; `rest` in seconds. */
data class PlanExercise(
	val id: String,
	val sets: Int,
	val reps: Int,
	val kg: Double,
	val group: Group?,
	val rest: Int = 90,
	val hold: Boolean = false,
	val ladder: String? = null,
	/** why it is there or changed: "posture", "focus" (+1 set or added), "less" (−1 set for a focus elsewhere) */
	val tag: String? = null,
) {
	val target: Target get() = Target(sets, reps, kg)

	fun fields(): Map<String, Any?> = mapOf(
		"id" to id, "sets" to sets, "reps" to reps, "kg" to kg, "group" to group?.key, "rest" to rest,
		"hold" to hold.takeIf { it }, "ladder" to ladder, "tag" to tag,
	).filterValues { it != null }

	companion object {
		fun of(o: Fields, library: Library?): PlanExercise = PlanExercise(
			o["id"].str, o["sets"].int(3), o["reps"].int(10), o["kg"].dbl(),
			Group.of(o["group"].str) ?: library?.get(o["id"].str)?.group, o["rest"].int(90), o["hold"].flag(false), o["ladder"].str.ifEmpty { null },
			o["tag"].str.ifEmpty { null },
		)
	}
}

data class PlanDay(val name: String, val exercises: List<PlanExercise>) {
	fun groups(): Set<Group> = exercises.mapNotNull { it.group }.toSet()

	/** About how long it takes: sets with their rests and a warm-up. */
	val minutes: Int get() = 5 + exercises.sumOf { e -> e.sets * ((if (e.hold) e.reps else e.reps * 3) + e.rest) } / 60

	fun fields(): Map<String, Any?> = mapOf("name" to name, "exercises" to exercises.map { it.fields() })

	companion object {
		fun of(o: Fields, library: Library?): PlanDay = PlanDay(o["name"].str, o["exercises"].list.map { PlanExercise.of(it.obj(), library) })
	}
}

/** The `plan` record: the current block. */
data class Plan(val start: String, val weeks: Int, val split: Map<String, PlanDay>, val why: String, val version: Int = 1) {
	fun fields(): Map<String, Any?> = mapOf(
		"start" to start, "weeks" to weeks, "why" to why, "version" to version,
		"split" to WEEKDAYS.filter { it in split }.associateWith { split.getValue(it).fields() },
	)

	fun day(day: LocalDate): PlanDay? = split[weekday(day)]

	fun end(): LocalDate? = date(start)?.plusWeeks(weeks.toLong())

	/** Days since the block started. */
	fun age(today: LocalDate): Long = date(start)?.let { ChronoUnit.DAYS.between(it, today) } ?: 0

	fun map(change: (PlanExercise) -> PlanExercise): Plan = copy(split = split.mapValues { (_, d) -> d.copy(exercises = d.exercises.map(change)) })

	companion object {
		fun of(record: Fields?, library: Library? = null): Plan? {
			if (record == null || record["split"] == null) return null
			return Plan(
				record["start"].str, record["weeks"].int(4), record["split"].obj().mapValues { PlanDay.of(it.value.obj(), library) },
				record["why"].str, record["version"].int(1),
			)
		}
	}
}

/** Training's energy: everyday life as a multiple of BMR, a strength session above rest. */
object Energy {
	/** everyday life without training (physical activity level) */
	const val DAILY = 1.3

	/** strength training above rest: kcal per kg of body weight per hour (≈ 5.5 MET) */
	const val NET_PER_KG_HOUR = 4.5

	fun session(weight: Double, minutes: Int): Double = NET_PER_KG_HOUR * weight * minutes / 60.0

	/** What the goal adds to (or takes from) maintenance: a share of it, within sensible kcal. */
	fun goal(goal: String, maintenance: Double): Double = when (goal) {
		"muscle" -> (maintenance * 0.10).coerceIn(150.0, 400.0)
		"strength" -> (maintenance * 0.05).coerceIn(100.0, 250.0)
		"lose" -> -(maintenance * 0.20).coerceIn(300.0, 750.0)
		else -> 0.0
	}

	fun proteinPerKg(goal: String): Double = when (goal) {
		"muscle" -> 1.8
		"strength" -> 1.7
		"lose" -> 2.0
		else -> 1.4
	}

	/**
	 * The weight protein is counted on: lean mass when body fat is known (its
	 * rate a fifth higher), else with a BMI over 30 the weight at BMI 25 plus a
	 * quarter of the rest; otherwise the body weight.
	 */
	fun proteinBase(weight: Double, height: Double?, bodyfat: Double?): Pair<Double, Double> {
		if (bodyfat != null && bodyfat in 3.0..60.0) return weight * (1 - bodyfat / 100) to 1.2
		if (height != null && height > 100) {
			val m = height / 100
			val ideal = 25 * m * m
			if (weight / (m * m) > 30) return ideal + 0.25 * (weight - ideal) to 1.0
		}
		return weight to 1.0
	}
}

/**
 * Daily needs from the current body (Mifflin-St Jeor with the latest weight),
 * everyday life ([Energy.DAILY]), the day's training and the goal (a share of
 * maintenance). [burn]: today's session in kcal (0 on a rest day); null gives
 * the average day, the week's training spread over it (what the optimizer
 * compares with). [base] is maintenance without training, [goal] the surplus
 * or deficit, [training] the session's part.
 */
data class Targets(
	val kcal: Int?,
	val protein: Int?,
	val water: Int?,
	val carbs: Int? = null,
	val fat: Int? = null,
	val base: Int? = null,
	val goal: Int = 0,
	val training: Int = 0,
	val trainingDay: Boolean = false,
) {
	companion object {
		private fun round(value: Double, step: Int) = (value / step).roundToInt() * step

		fun of(profile: Profile, today: LocalDate, burn: Double? = null): Targets {
			val w = profile.weight
			val h = profile.height
			val age = profile.age(today)
			val sexTerm = when (profile.sex) {
				"male" -> 5.0
				"female" -> -161.0
				else -> -78.0
			}
			val trainingDay = (burn ?: 0.0) > 0
			val protein = w?.let { weight ->
				val (on, factor) = Energy.proteinBase(weight, h, profile.bodyfat)
				round(on * Energy.proteinPerKg(profile.goal) * factor, 5)
			}
			val water = w?.let { round(it * 35 + if (trainingDay) 500 else 0, 100) }
			if (w == null || h == null || age == null) return Targets(null, protein, water, trainingDay = trainingDay)
			val bmr = 10 * w + 6.25 * h - 5 * age + sexTerm
			val base = bmr * Energy.DAILY
			val average = Energy.session(w, profile.minutes) * profile.days / 7.0
			val goal = Energy.goal(profile.goal, base + average)
			val training = burn ?: average
			val kcal = round(base + training + goal, 50)
			val fat = round(kcal * 0.25 / 9, 5)
			val carbs = round(((kcal - (protein ?: 0) * 4 - fat * 9) / 4.0).coerceAtLeast(0.0), 5)
			return Targets(kcal, protein, water, carbs, fat, round(base, 10), round(goal, 10), round(training, 10), trainingDay)
		}
	}
}

/** Start weights from body weight, sex and level, in the steps the equipment has. */
object StartWeights {
	private val SHARES = listOf(
		Regex("deadlift|hip thrust|glute bridge") to 0.6,
		Regex("squat") to 0.5,
		Regex("bench press") to 0.45,
		Regex("row") to 0.35,
		Regex("shoulder press|military") to 0.3,
		Regex("curl") to 0.15,
		Regex("lunge|step") to 0.25,
		Regex("calf") to 0.4,
		Regex("swing") to 0.25,
		Regex("raise|fly|flye|kickback|extension|pullover") to 0.08,
		Regex("press") to 0.3,
	)

	fun step(exercise: Exercise): Double = when (exercise.equipment) {
		"barbell", "e-z curl bar" -> 2.5
		"kettlebells" -> 4.0
		"dumbbell" -> 2.0
		"cable", "machine" -> 5.0
		else -> 0.0
	}

	/** kg per dumbbell (each hand) or on the bar; 0 for body weight and bands. */
	fun kg(exercise: Exercise, profile: Profile, level: Int): Double {
		val step = step(exercise)
		if (step == 0.0) return 0.0
		val body = profile.weight ?: when (profile.sex) {
			"female" -> 65.0
			else -> 78.0
		}
		val name = exercise.name.lowercase()
		var share = SHARES.firstOrNull { it.first.containsMatchIn(name) }?.second ?: if (exercise.compound) 0.3 else 0.1
		if (exercise.equipment == "dumbbell" || exercise.equipment == "kettlebells") share /= if ("one-arm" in name || "goblet" in name || "swing" in name) 1.4 else 2.2
		share *= when (profile.sex) {
			"female" -> if (exercise.group in setOf(Group.LEGS, Group.GLUTES)) 0.75 else 0.6
			"male" -> 1.0
			else -> 0.8
		}
		share *= 0.55 + 0.07 * (level - 1).coerceIn(0, 9)
		options(exercise, profile)?.let { return Weights.nearest(it, body * share) }
		var kg = (body * share / step).roundToInt().coerceAtLeast(1) * step
		if (exercise.equipment == "barbell") kg = maxOf(kg, BAR)
		cap(exercise, profile)?.let { kg = minOf(kg, it) }
		return kg
	}

	/** a bar without its weight in the profile */
	const val BAR = 10.0

	/** the loads the weights at home allow (dumbbells per hand, the bar with plates); null when the profile does not say */
	fun options(exercise: Exercise, profile: Profile): List<Double>? = when (exercise.equipment) {
		"dumbbell" -> profile.weights.dumbbell()
		"barbell" -> profile.weights.barbell()
		else -> emptyList()
	}.ifEmpty { null }

	/** the heaviest dumbbell or kettlebell of an old profile ("dumbbells:24") */
	fun cap(exercise: Exercise, profile: Profile): Double? {
		if (exercise.equipment !in setOf("dumbbell", "kettlebells")) return null
		if (exercise.equipment == "dumbbell" && profile.weights.dumbbell().isNotEmpty()) return null
		return Equipment.heaviest(profile.equipment, if (exercise.equipment == "kettlebells") Equipment.KETTLEBELL else Equipment.DUMBBELLS)
	}

	/** [kg] as the weights at home can make it */
	fun fit(exercise: Exercise?, profile: Profile, kg: Double): Double {
		if (exercise == null || kg <= 0) return kg
		return options(exercise, profile)?.let { Weights.nearest(it, kg) } ?: kg
	}
}

/** Builds a block from the profile, the equipment, the goal, days, minutes, limits and levels. */
object PlanEngine {
	private val FULL_A = listOf(Pattern.SQUAT, Pattern.PUSH_H, Pattern.PULL_H, Pattern.CORE, Pattern.RAISE, Pattern.BICEPS, Pattern.GLUTE, Pattern.TRICEPS)
	private val FULL_B = listOf(Pattern.HINGE, Pattern.PULL_V, Pattern.PUSH_V, Pattern.LUNGE, Pattern.CORE, Pattern.TRICEPS, Pattern.REAR, Pattern.CALF)
	private val PUSH = listOf(Pattern.PUSH_H, Pattern.PUSH_V, Pattern.FLY, Pattern.RAISE, Pattern.TRICEPS, Pattern.CORE)
	private val PULL = listOf(Pattern.PULL_V, Pattern.PULL_H, Pattern.REAR, Pattern.BICEPS, Pattern.FOREARMS, Pattern.CORE)
	private val LEGS = listOf(Pattern.SQUAT, Pattern.HINGE, Pattern.LUNGE, Pattern.GLUTE, Pattern.CORE, Pattern.CALF)
	private val UPPER = listOf(Pattern.PUSH_H, Pattern.PULL_H, Pattern.PUSH_V, Pattern.PULL_V, Pattern.BICEPS, Pattern.TRICEPS, Pattern.RAISE)
	private val LOWER = listOf(Pattern.SQUAT, Pattern.HINGE, Pattern.LUNGE, Pattern.GLUTE, Pattern.CALF, Pattern.CORE)

	private val GROUP_OF = mapOf(
		Pattern.PUSH_H to Group.CHEST, Pattern.FLY to Group.CHEST, Pattern.PUSH_V to Group.SHOULDERS, Pattern.RAISE to Group.SHOULDERS,
		Pattern.REAR to Group.SHOULDERS, Pattern.PULL_V to Group.BACK, Pattern.PULL_H to Group.BACK, Pattern.BICEPS to Group.BICEPS,
		Pattern.TRICEPS to Group.TRICEPS, Pattern.FOREARMS to Group.FOREARMS, Pattern.CORE to Group.CORE, Pattern.SQUAT to Group.LEGS,
		Pattern.HINGE to Group.LEGS, Pattern.LUNGE to Group.LEGS, Pattern.CALF to Group.LEGS, Pattern.GLUTE to Group.GLUTES,
	)

	/** The training days of the week and what each is, by days per week (Mon Push, Wed Legs, Thu Pull, Sat Full for 4). */
	fun split(days: Int, levels: Levels): List<Triple<String, String, List<Pattern>>> = when (days.coerceIn(1, 6)) {
		1 -> listOf(Triple("wed", "Full body", FULL_A))
		2 -> listOf(Triple("mon", "Full body A", FULL_A), Triple("thu", "Full body B", FULL_B))
		3 -> if (Group.entries.map { levels.level(it) }.average() >= 4)
			listOf(Triple("mon", "Push", PUSH), Triple("wed", "Pull", PULL), Triple("fri", "Legs and core", LEGS))
		else listOf(Triple("mon", "Full body A", FULL_A), Triple("wed", "Full body B", FULL_B), Triple("fri", "Full body A", FULL_A))
		4 -> listOf(Triple("mon", "Push", PUSH), Triple("wed", "Legs and core", LEGS), Triple("thu", "Pull", PULL), Triple("sat", "Full body", FULL_A))
		5 -> listOf(Triple("mon", "Push", PUSH), Triple("tue", "Pull", PULL), Triple("wed", "Legs and core", LEGS), Triple("fri", "Upper body", UPPER), Triple("sat", "Lower body", LOWER))
		else -> listOf(
			Triple("mon", "Push", PUSH), Triple("tue", "Pull", PULL), Triple("wed", "Legs and core", LEGS),
			Triple("thu", "Push", PUSH), Triple("fri", "Pull", PULL), Triple("sat", "Legs and core", LEGS),
		)
	}

	/** The focus keys and the groups and patterns each builds up. */
	val FOCUS = listOf("legs", "glutes", "arms", "chest", "back", "shoulders", "core")
	private val FOCUS_GROUPS = mapOf(
		"legs" to setOf(Group.LEGS), "glutes" to setOf(Group.GLUTES), "arms" to setOf(Group.BICEPS, Group.TRICEPS), "chest" to setOf(Group.CHEST),
		"back" to setOf(Group.BACK), "shoulders" to setOf(Group.SHOULDERS), "core" to setOf(Group.CORE),
	)
	private val FOCUS_PATTERNS = mapOf(
		"legs" to listOf(Pattern.LUNGE, Pattern.SQUAT, Pattern.HINGE, Pattern.CALF), "glutes" to listOf(Pattern.GLUTE, Pattern.HINGE, Pattern.LUNGE),
		"arms" to listOf(Pattern.BICEPS, Pattern.TRICEPS), "chest" to listOf(Pattern.FLY, Pattern.PUSH_H), "back" to listOf(Pattern.PULL_H, Pattern.PULL_V),
		"shoulders" to listOf(Pattern.RAISE, Pattern.PUSH_V, Pattern.REAR), "core" to listOf(Pattern.CORE),
	)
	private val COMPOUND = setOf(Pattern.PUSH_H, Pattern.PUSH_V, Pattern.PULL_V, Pattern.PULL_H, Pattern.SQUAT, Pattern.HINGE, Pattern.LUNGE, Pattern.GLUTE)

	fun focusGroups(focus: List<String>): Set<Group> = focus.flatMap { FOCUS_GROUPS[it].orEmpty() }.toSet()

	/** The big groups a day loads (its compound patterns). */
	private fun loads(patterns: List<Pattern>): Set<Group> = patterns.filter { it in COMPOUND }.map { GROUP_OF.getValue(it) }.toSet()

	/**
	 * The week: [split] on the engine's days, or on the days picked by hand in
	 * the order with the least overlap of big groups on back-to-back days
	 * (Sunday → Monday counts too).
	 */
	fun schedule(profile: Profile, levels: Levels): List<Triple<String, String, List<Pattern>>> {
		val picked = profile.weekdays
		if (picked.isEmpty()) return split(profile.days, levels)
		val days = picked.sortedBy { WEEKDAYS.indexOf(it) }
		val templates = split(days.size, levels).map { it.second to it.third }
		fun perms(list: List<Int>): List<List<Int>> = if (list.size <= 1) listOf(list) else list.flatMap { x -> perms(list - x).map { listOf(x) + it } }
		val idx = days.map { WEEKDAYS.indexOf(it) }
		var best = templates.indices.toList()
		var score = Int.MAX_VALUE
		for (p in perms(templates.indices.toList())) {
			var s = 0
			for (i in p.indices) {
				val j = (i + 1) % p.size
				if (p.size > 1 && Math.floorMod(idx[j] - idx[i], 7) == 1) s += 10 * (loads(templates[p[i]].second) intersect loads(templates[p[j]].second)).size
			}
			s += p.withIndex().count { (i, v) -> i != v }
			if (s < score) { score = s; best = p }
		}
		return days.mapIndexed { i, d -> Triple(d, templates[best[i]].first, templates[best[i]].second) }
	}

	/** +1 set (max 5) on the focus groups, −1 (min 2) on the isolation exercises of the others. */
	private fun focusSets(list: List<PlanExercise>, focus: Set<Group>, library: Library): List<PlanExercise> {
		if (focus.isEmpty()) return list
		return list.map { e ->
			val compound = library[e.id]?.compound ?: false
			when {
				e.tag == "focus" -> e
				e.group in focus -> e.copy(sets = (e.sets + 1).coerceAtMost(5), tag = "focus")
				!compound && e.sets > 2 -> e.copy(sets = e.sets - 1, tag = "less")
				else -> e
			}
		}
	}

	/** Sets, reps and rest for the goal. */
	fun dose(goal: String, compound: Boolean): Triple<Int, Int, Int> = when (goal) {
		"strength" -> if (compound) Triple(5, 5, 150) else Triple(3, 8, 90)
		"muscle" -> if (compound) Triple(4, 10, 90) else Triple(3, 12, 60)
		"lose" -> if (compound) Triple(3, 12, 45) else Triple(3, 15, 45)
		else -> if (compound) Triple(3, 10, 60) else Triple(3, 12, 60)
	}

	/** The best variant for a slot: the hand-made ladders first (the one whose default is closest to the level), then the library. */
	fun pick(pattern: Pattern, profile: Profile, levels: Levels, library: Library, taken: Set<String>): Pair<Rung, Ladder>? {
		val have = profile.have
		val candidates = Ladders.forPattern(pattern).mapNotNull { ladder ->
			Ladders.variants(ladder, levels.level(ladder.group), library, have, profile.limits)?.takeIf { it.default.id !in taken }
		}
		candidates.maxByOrNull { it.default.level - (if (it.default.level > levels.level(it.ladder.group)) 100 else 0) }?.let { return it.default to it.ladder }
		val group = GROUP_OF.getValue(pattern)
		val more = Ladders.generated(library, group)
		val level = levels.level(group)
		val usable = Ladders.usable(more, library, have, profile.limits).filter { it.id !in taken }
		val rung = usable.lastOrNull { it.level <= level } ?: usable.firstOrNull() ?: return null
		return rung to more
	}

	fun exercise(rung: Rung, ladder: Ladder, profile: Profile, levels: Levels, library: Library, extra: Set<Group>): PlanExercise? {
		val e = library[rung.id] ?: return null
		val group = e.group ?: ladder.group
		val level = levels.level(group)
		val (sets, reps, rest) = dose(profile.goal, e.compound)
		val hold = e.static
		return PlanExercise(
			e.id, sets + if (group in extra) 1 else 0,
			if (hold) (20 + 5 * level).coerceAtMost(90) else reps,
			StartWeights.kg(e, profile, level), group, rest, hold, ladder.key,
		)
	}

	/**
	 * A new block. `old` keeps the weights already reached; `extra` groups get
	 * one more set (a group behind the rest).
	 */
	fun build(
		profile: Profile,
		levels: Levels,
		library: Library,
		start: LocalDate,
		version: Int = 1,
		why: String = tr("New block"),
		old: Plan? = null,
		extra: Set<Group> = emptySet(),
		weeks: Int = 4,
	): Plan {
		val count = (profile.minutes / 7.0).roundToInt().coerceIn(3, 8)
		val reached = old?.split?.values?.flatMap { it.exercises }?.associateBy { it.id }.orEmpty()
		val week = schedule(profile, levels)
		val focus = profile.focus
		val focusGroups = focusGroups(focus)
		// each focus group gets one more exercise on up to two days that already train it
		val extraOn = HashMap<String, MutableList<Pattern>>()
		for (f in focus) {
			val pats = FOCUS_PATTERNS.getValue(f)
			val hits = week.filter { (_, _, p) -> p.any { GROUP_OF.getValue(it) in FOCUS_GROUPS.getValue(f) } }.ifEmpty { week }
			// at most two added exercises a day, so a session with many focus groups stays a session
			hits.filter { (extraOn[it.first]?.size ?: 0) < 2 }.ifEmpty { hits }.take(2).forEachIndexed { n, (d, _, p) ->
				val list = extraOn.getOrPut(d) { ArrayList() }
				(pats.firstOrNull { it !in p && it !in list } ?: pats[n % pats.size]).takeIf { it !in list && list.size < 2 }?.let { list += it }
			}
		}
		val days = week.associate { (weekday, name, base) ->
			// the glutes slot stays when the lower back is to be corrected, even past the time limit
			val glutes = Posture.LORDOSIS in profile.posture && base.indexOf(Pattern.GLUTE) >= count
			val patterns = base.filter { !glutes || it != Pattern.GLUTE }.take(count) + (if (glutes) listOf(Pattern.GLUTE) else emptyList()) +
				base.drop(count).filter { it != Pattern.GLUTE || !glutes } + extraOn[weekday].orEmpty()
			val limit = count + (if (glutes) 1 else 0) + (extraOn[weekday]?.size ?: 0)
			val taken = HashSet<String>()
			val list = ArrayList<PlanExercise>()
			for (pattern in patterns) {
				if (list.size >= limit) break
				val (rung, ladder) = pick(pattern, profile, levels, library, taken) ?: continue
				var made = exercise(rung, ladder, profile, levels, library, extra) ?: continue
				val before = reached[made.id]
				if (before != null) made = made.copy(kg = StartWeights.fit(library[made.id], profile, maxOf(made.kg, before.kg)), reps = if (made.hold) maxOf(made.reps, before.reps) else made.reps)
				if (pattern in extraOn[weekday].orEmpty() && pattern !in base) made = made.copy(tag = "focus")
				list += made
				taken += rung.id
			}
			weekday to PlanDay(name, Posture.apply(focusSets(list, focusGroups, library), profile, library, patterns, weekday))
		}
		return Plan(start.toString(), weeks, days, why, version)
	}
}

/** +kg after all sets were clean twice; body weight: more reps (the ladder makes it harder later). */
object Progression {
	data class Step(val id: String, val from: PlanExercise, val to: PlanExercise, val why: String)

	fun cleanSession(entry: Fields, target: Target): Boolean {
		val sets = entry["sets"].list.map { it.obj() }
		return sets.size >= target.sets && sets.take(target.sets).all { Leveling.clean(it, target) }
	}

	/** The next step of every plan exercise whose last two sessions were clean at the current target. */
	fun steps(plan: Plan, sessions: Map<String, Fields>, library: Library, profile: Profile): List<Step> {
		val ordered = sessions.toList().sortedBy { it.first.removePrefix("ses:").toLongOrNull() ?: 0 }.map { it.second }
		val seen = HashSet<String>()
		val out = ArrayList<Step>()
		for (e in plan.split.values.flatMap { it.exercises }) {
			if (!seen.add(e.id)) continue
			val last = ordered.mapNotNull { s -> s["exercises"].list.map { it.obj() }.lastOrNull { it["id"].str == e.id } }.takeLast(2)
			if (last.size < 2 || !last.all { cleanSession(it, e.target) }) continue
			val next = next(e, library, profile) ?: continue
			val why = tr("All sets clean twice")
			out += Step(e.id, e, next, why)
		}
		return out
	}

	fun next(e: PlanExercise, library: Library, profile: Profile): PlanExercise? {
		val exercise = library[e.id]
		val step = exercise?.let(StartWeights::step) ?: 0.0
		if (e.hold) return e.copy(reps = (e.reps + 10).coerceAtMost(120)).takeIf { it.reps != e.reps }
		if (e.kg > 0 && step > 0 && exercise != null) {
			val options = StartWeights.options(exercise, profile)
			if (options != null) Weights.heavier(options, e.kg)?.let { return e.copy(kg = it) }
			else {
				val cap = StartWeights.cap(exercise, profile)
				val kg = e.kg + step
				if (cap == null || kg <= cap) return e.copy(kg = kg)
			}
		}
		return e.copy(reps = (e.reps + 2).coerceAtMost(20)).takeIf { it.reps != e.reps }
	}

	fun apply(plan: Plan, steps: List<Step>): Plan {
		val by = steps.associateBy { it.id }
		return plan.map { e -> by[e.id]?.to?.copy(sets = e.sets, rest = e.rest, group = e.group, ladder = e.ladder) ?: e }
	}
}
