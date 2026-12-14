package dev.pshell.health.train

/**
 * How to do an exercise right (redesign, "Workout › Form"): every exercise
 * of the library falls into one of a few movement patterns, each with its
 * looping figure (ui/FormGuide.kt), cues, common mistakes and a tempo. The
 * steps are the exercise's own text (free-exercise-db's instructions).
 */
enum class FormPattern(val label: String) {
	Squat("Squat"),
	Hinge("Hinge"),
	Lunge("Lunge"),
	Bridge("Bridge"),
	PushUp("Push-up"),
	Bench("Press"),
	Overhead("Overhead press"),
	Dip("Dip"),
	Row("Row"),
	PullUp("Pull-up"),
	Curl("Curl"),
	Extension("Extension"),
	Raise("Raise"),
	Fly("Fly"),
	Crunch("Crunch"),
	LegRaise("Leg raise"),
	Plank("Plank"),
	Calf("Calf raise"),
	Carry("Carry"),
	Swing("Swing"),
	Jump("Jump"),
	Stretch("Stretch"),
}

/** down (lowering) · hold · up (lifting), in seconds; a static hold only [hold] */
data class Tempo(val down: Int, val hold: Int, val up: Int) {
	override fun toString(): String = if (down == 0 && up == 0) "hold" else "$down · $hold · $up"
}

data class FormGuide(
	val pattern: FormPattern,
	val cues: List<String>,
	val mistakes: List<String>,
	val tempo: Tempo,
	val steps: List<String>,
	val primary: List<String>,
	val secondary: List<String>,
) {
	val cue: String get() = cues.first()
}

object Form {
	private fun has(name: String, vararg words: String) = words.any { it in name }

	/** the movement pattern of an exercise, from its name, force and muscles */
	fun pattern(e: Exercise): FormPattern {
		val n = e.name.lowercase()
		val muscle = e.primary.firstOrNull()?.lowercase().orEmpty()
		return when {
			e.category == "stretching" || has(n, "stretch", "smr", "foam roll") -> FormPattern.Stretch
			has(n, "plank", "hollow", "l-sit", "bridge hold", "wall sit") || e.static && muscle == "abdominals" -> FormPattern.Plank
			has(n, "farmer", "carry", "suitcase walk", "yoke") -> FormPattern.Carry
			has(n, "swing", "clean", "snatch") -> FormPattern.Swing
			has(n, "jump", "hop", "burpee", "bound", "skater") || e.category == "plyometrics" -> FormPattern.Jump
			has(n, "calf", "calves") || muscle == "calves" -> FormPattern.Calf
			has(n, "pull-up", "pullup", "chin-up", "chinup", "pulldown", "pull down", "muscle up") -> FormPattern.PullUp
			has(n, "dip") && !has(n, "hip") -> FormPattern.Dip
			has(n, "push-up", "pushup", "push up") -> FormPattern.PushUp
			has(n, "hip thrust", "glute bridge", "bridge", "hip lift") -> FormPattern.Bridge
			has(n, "lunge", "split squat", "step-up", "step up", "bulgarian") -> FormPattern.Lunge
			has(n, "squat", "leg press", "wall sit", "sissy") -> FormPattern.Squat
			has(n, "deadlift", "good morning", "romanian", "hyperextension", "back extension", "pull through", "rdl") -> FormPattern.Hinge
			has(n, "leg raise", "knee raise", "knee tuck", "flutter", "scissor") -> FormPattern.LegRaise
			has(n, "crunch", "sit-up", "situp", "sit up", "v-up", "russian twist", "ab roller", "rollout", "toe touch") || muscle == "abdominals" -> FormPattern.Crunch
			has(n, "curl") && muscle in setOf("biceps", "forearms") -> FormPattern.Curl
			has(n, "curl") -> FormPattern.Hinge.takeIf { muscle == "hamstrings" && has(n, "nordic", "glute ham") } ?: FormPattern.Curl
			has(n, "extension", "skullcrusher", "skull crusher", "kickback", "pushdown", "push down", "tricep") || muscle == "triceps" -> FormPattern.Extension
			has(n, "fly", "flye", "pec deck", "crossover") -> FormPattern.Fly
			has(n, "lateral raise", "front raise", "rear delt", "upright row", "raise", "face pull", "shrug") -> FormPattern.Raise
			has(n, "row") -> FormPattern.Row
			has(n, "overhead", "military", "shoulder press", "arnold", "push press", "jerk", "handstand", "pike") -> FormPattern.Overhead
			has(n, "bench", "press") && muscle == "shoulders" -> FormPattern.Overhead
			has(n, "bench", "press", "floor press") -> FormPattern.Bench
			muscle in setOf("quadriceps", "adductors", "abductors") -> FormPattern.Squat
			muscle in setOf("hamstrings", "lower back", "glutes") -> FormPattern.Hinge
			muscle in setOf("lats", "middle back", "traps") -> if (e.force == "push") FormPattern.Bench else FormPattern.Row
			muscle == "chest" -> FormPattern.Bench
			muscle == "shoulders" -> if (e.force == "pull") FormPattern.Raise else FormPattern.Overhead
			muscle == "biceps" || muscle == "forearms" -> FormPattern.Curl
			e.force == "pull" -> FormPattern.Row
			e.force == "push" -> FormPattern.Bench
			else -> FormPattern.Plank
		}
	}

	/** the instructions as steps, one sentence each */
	fun steps(how: String): List<String> =
		how.split(Regex("(?<=[.!?])\\s+(?=[A-Z0-9])")).map { it.trim() }.filter { it.length > 3 }

	fun guide(e: Exercise): FormGuide {
		val pattern = pattern(e)
		val (cues, mistakes, tempo) = TIPS.getValue(pattern)
		return FormGuide(pattern, cues, mistakes, if (e.static && pattern != FormPattern.Stretch) Tempo(0, 30, 0) else tempo, steps(e.how), e.primary, e.secondary)
	}

	private val TIPS: Map<FormPattern, Triple<List<String>, List<String>, Tempo>> = mapOf(
		FormPattern.Squat to Triple(
			listOf("Feet shoulder-width, toes slightly out", "Knees track over your toes", "Sit back and down, chest up", "Drive up through the whole foot"),
			listOf("Knees caving in", "Heels lifting off the floor", "Rounding the lower back at the bottom"),
			Tempo(3, 1, 1),
		),
		FormPattern.Hinge to Triple(
			listOf("Push the hips back, not down", "Keep a long, flat back", "Weight close to the legs", "Squeeze the glutes to stand tall"),
			listOf("Rounding the back", "Turning it into a squat", "Leaning back at the top"),
			Tempo(3, 1, 1),
		),
		FormPattern.Lunge to Triple(
			listOf("Long step, torso upright", "Front knee over the ankle", "Back knee almost to the floor", "Push through the front heel"),
			listOf("Front knee drifting inward", "Steps too short", "Leaning far forward"),
			Tempo(2, 1, 1),
		),
		FormPattern.Bridge to Triple(
			listOf("Feet flat, close to the hips", "Ribs down, chin tucked", "Drive the hips up with the glutes", "Pause and squeeze at the top"),
			listOf("Arching the lower back", "Pushing through the toes", "Rushing the top"),
			Tempo(2, 2, 1),
		),
		FormPattern.PushUp to Triple(
			listOf("Hands under the shoulders", "Body in one straight line", "Elbows about 45° from the body", "Chest to just above the floor"),
			listOf("Hips sagging", "Elbows flaring out wide", "Half reps"),
			Tempo(2, 1, 1),
		),
		FormPattern.Bench to Triple(
			listOf("Shoulder blades back and down", "Wrists stacked over elbows", "Lower to the mid-chest", "Press up and slightly back"),
			listOf("Elbows flared to 90°", "Bouncing off the chest", "Lifting the hips"),
			Tempo(3, 1, 1),
		),
		FormPattern.Overhead to Triple(
			listOf("Brace the core, glutes tight", "Press straight up past the face", "Finish with arms by the ears", "Lower under control to the shoulders"),
			listOf("Arching the lower back", "Pressing forward instead of up", "Shrugging the shoulders"),
			Tempo(2, 0, 1),
		),
		FormPattern.Dip to Triple(
			listOf("Shoulders down, chest proud", "Lower until the upper arm is level", "Elbows pointing back", "Push up to straight arms"),
			listOf("Shoulders rolling forward", "Going too deep", "Swinging the legs"),
			Tempo(2, 1, 1),
		),
		FormPattern.Row to Triple(
			listOf("Flat back, brace the core", "Pull the elbow back to the hip", "Squeeze the shoulder blade", "Lower all the way"),
			listOf("Jerking the weight with the body", "Rounding the back", "Shrugging instead of pulling"),
			Tempo(2, 1, 1),
		),
		FormPattern.PullUp to Triple(
			listOf("Start from a dead hang", "Pull the shoulder blades down first", "Chest towards the bar", "Lower all the way down"),
			listOf("Kipping or swinging", "Half reps at the top", "Chin poking forward"),
			Tempo(3, 1, 1),
		),
		FormPattern.Curl to Triple(
			listOf("Elbows pinned to your sides", "Curl up without swinging", "Squeeze at the top", "Lower slowly to straight arms"),
			listOf("Swinging the body", "Elbows drifting forward", "Dropping the weight"),
			Tempo(3, 1, 1),
		),
		FormPattern.Extension to Triple(
			listOf("Upper arms stay still", "Move only at the elbow", "Lock out fully", "Lower slowly"),
			listOf("Elbows flaring out", "Moving the shoulders", "Cutting the range short"),
			Tempo(2, 1, 1),
		),
		FormPattern.Raise to Triple(
			listOf("Slight bend in the elbows", "Lead with the elbows", "Stop at shoulder height", "Lower slowly"),
			listOf("Shrugging the weight up", "Swinging the body", "Going too heavy"),
			Tempo(2, 1, 1),
		),
		FormPattern.Fly to Triple(
			listOf("Soft, fixed bend in the elbows", "Open wide with control", "Feel the stretch in the chest", "Bring the hands together in an arc"),
			listOf("Turning it into a press", "Going too deep", "Straight, locked elbows"),
			Tempo(3, 1, 1),
		),
		FormPattern.Crunch to Triple(
			listOf("Lower back stays down", "Curl the ribs towards the hips", "Breathe out on the way up", "Lower slowly"),
			listOf("Pulling on the neck", "Using momentum", "Holding the breath"),
			Tempo(2, 1, 1),
		),
		FormPattern.LegRaise to Triple(
			listOf("Press the lower back down", "Raise with straight legs", "Tilt the pelvis at the top", "Lower without touching the floor"),
			listOf("Arching the back", "Swinging the legs", "Dropping them fast"),
			Tempo(3, 1, 1),
		),
		FormPattern.Plank to Triple(
			listOf("Elbows under the shoulders", "One straight line, head to heels", "Squeeze glutes and abs", "Breathe steadily"),
			listOf("Hips sagging", "Hips too high", "Holding the breath"),
			Tempo(0, 30, 0),
		),
		FormPattern.Calf to Triple(
			listOf("Rise onto the balls of the feet", "Pause at the top", "Lower the heels fully", "Knees soft, not bent"),
			listOf("Bouncing", "Half range", "Rolling onto the outer foot"),
			Tempo(2, 2, 1),
		),
		FormPattern.Carry to Triple(
			listOf("Stand tall, shoulders back", "Brace the core", "Short, steady steps", "Grip hard"),
			listOf("Leaning to one side", "Shrugging the shoulders", "Rushing the steps"),
			Tempo(0, 30, 0),
		),
		FormPattern.Swing to Triple(
			listOf("Hinge, don't squat", "Snap the hips forward", "Arms are just ropes", "Let it float to chest height"),
			listOf("Lifting with the arms", "Rounding the back", "Leaning back at the top"),
			Tempo(1, 0, 1),
		),
		FormPattern.Jump to Triple(
			listOf("Load the hips, arms back", "Explode up", "Land softly on the forefoot", "Knees over the toes on landing"),
			listOf("Stiff, loud landings", "Knees caving in on landing", "No rest between hard reps"),
			Tempo(1, 0, 1),
		),
		FormPattern.Stretch to Triple(
			listOf("Move into the stretch slowly", "Breathe out as you go deeper", "Stretch, never pain", "Hold still"),
			listOf("Bouncing", "Holding the breath", "Forcing the range"),
			Tempo(0, 30, 0),
		),
	)
}
