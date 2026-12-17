package dev.pshell.health.train

import dev.pshell.lib.ui.tr

/**
 * How to do an exercise right (redesign, "Workout › Form"): every exercise
 * of the library falls into one of a few movement patterns, each with its
 * looping figure (ui/FormGuide.kt), cues, common mistakes and a tempo. The
 * steps are the exercise's own text (free-exercise-db's instructions).
 */
enum class FormPattern(private val english: String) {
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
	Raise("Lateral raise"),
	Fly("Fly"),
	Crunch("Crunch"),
	LegRaise("Leg raise"),
	Plank("Plank"),
	Calf("Calf raise"),
	Carry("Carry"),
	Swing("Swing"),
	Jump("Jump"),
	Stretch("Stretch"),
	ChinTuck("Chin tuck"),
	HeadLift("Head lift"),
	WallSlide("Wall slide"),
	PelvicTilt("Pelvic tilt"),
	DeadBug("Dead bug"),
	BirdDog("Bird dog"),
	CatCow("Cat-cow"),
	HipFlexor("Hip flexor stretch"),
	Couch("Couch stretch"),
	ChildPose("Child's pose"),
	Doorway("Chest stretch"),
	BicepsWall("Biceps stretch"),
	QuadStretch("Quad stretch"),
	SeatedHamstring("Hamstring stretch"),
	Pigeon("Pigeon"),
	WallCalf("Calf stretch"),
	OverheadArm("Overhead stretch"),
	CrossBody("Cross-body stretch"),
	NeckTilt("Neck stretch"),
	LegSwing("Leg swing"),
	ArmCircle("Arm circles"),
	ProneYTW("Y-T-W"),
	Twist("Twist"),
	Thoracic("Thoracic extension"),
	FrontRaise("Front raise"),
	PullApart("Pull-apart"),
	Rotation("Shoulder rotation"),
	Crossover("Cable fly"),
	RearDelt("Reverse fly"),
	FacePull("Face pull"),
	UprightRow("Upright row"),
	Shrug("Shrug"),
	Pushdown("Pushdown"),
	Kickback("Kickback"),
	Skull("Skull crusher"),
	Pullover("Pullover"),
	WristCurl("Wrist curl"),
	Pulldown("Pulldown"),
	SeatedRow("Cable row"),
	Rower("Rowing machine"),
	InvertedRow("Inverted row"),
	Hang("Hang"),
	HangingRaise("Hanging leg raise"),
	LegExtension("Leg extension"),
	LegCurl("Leg curl"),
	SeatedLegCurl("Seated leg curl"),
	LegPress("Leg press"),
	StepUp("Step-up"),
	Abduction("Side leg raise"),
	HipMachine("Hip abduction"),
	HipAdduction("Hip adduction"),
	StandingAbduction("Standing abduction"),
	StandingAdduction("Standing adduction"),
	DonkeyKick("Donkey kick"),
	StandingKickback("Standing kickback"),
	KneeRaise("Knee raise"),
	Run("Run"),
	Walk("Walk"),
	Cycle("Cycling"),
	JumpingJack("Jumping jack"),
	Ropes("Battle ropes"),
	SledPush("Sled push"),
	MountainClimber("Mountain climber"),
	SitUp("Sit-up"),
	ReverseCrunch("Reverse crunch"),
	RussianTwist("Russian twist"),
	Rollout("Rollout"),
	KneelingCrunch("Cable crunch"),
	SideBend("Side bend"),
	WoodChop("Wood chop"),
	Windmill("Windmill"),
	SidePlank("Side plank"),
	HollowHold("Hollow hold"),
	BenchDip("Bench dip"),
	Handstand("Handstand push-up"),
	ChestPass("Chest pass"),
	Pallof("Pallof press"),
	Slam("Slam"),
	Throw("Throw"),
	Clean("Clean"),
	Snatch("Snatch"),
	PushPress("Push press"),
	Thruster("Thruster"),
	GetUp("Get-up"),
	Inchworm("Inchworm"),
	Superman("Superman"),
	BackExtension("Back extension"),
	GoodMorning("Good morning"),
	Nordic("Nordic curl"),
	FoamRoll("Foam roll"),
	SupineHamstring("Lying hamstring stretch"),
	KneeToChest("Knee to chest"),
	Figure4("Glute stretch"),
	LyingQuad("Lying quad stretch"),
	Butterfly("Butterfly stretch"),
	SeatedTwist("Seated twist"),
	SideStretch("Side stretch"),
	ArmsBack("Arms-back stretch"),
	ReachUp("Reach up"),
	ReachForward("Upper back stretch"),
	KneelingArch("Kneeling back stretch"),
	WristStretch("Wrist stretch"),
	AnkleCircle("Ankle circles"),
	KneeCircle("Knee circles"),
	Vacuum("Stomach vacuum"),
	StandingPelvicTilt("Standing pelvic tilt"),
	StraightArmPulldown("Straight-arm pulldown");

	val label: String get() = tr(english)
}

/** down (lowering) · hold · up (lifting), in seconds; a static hold only [hold] */
data class Tempo(val down: Int, val hold: Int, val up: Int) {
	override fun toString(): String = if (down == 0 && up == 0) tr("hold") else "$down · $hold · $up"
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

	private val BY_NAME = FormPattern.entries.associateBy { it.name }

	/** the movement pattern of an exercise: the library's own (`form`, checked by hand), else from its name, force and muscles */
	fun pattern(e: Exercise): FormPattern = BY_NAME[e.form] ?: guess(e)

	private fun guess(e: Exercise): FormPattern {
		val n = e.name.lowercase()
		val muscle = e.primary.firstOrNull()?.lowercase().orEmpty()
		val stretching = e.category == "stretching"
		return when {
			has(n, "head lift") -> FormPattern.HeadLift
			has(n, "chin tuck", "suboccipital") -> FormPattern.ChinTuck
			has(n, "wall slide", "wall angel") -> FormPattern.WallSlide
			has(n, "pelvic tilt") && !has(n, "standing") -> FormPattern.PelvicTilt
			has(n, "dead bug") -> FormPattern.DeadBug
			has(n, "bird dog") -> FormPattern.BirdDog
			has(n, "cat stretch", "cat-cow", "cat cow") -> FormPattern.CatCow
			has(n, "couch stretch") -> FormPattern.Couch
			has(n, "hip flexor") -> FormPattern.HipFlexor
			has(n, "child's pose", "childs pose", "child pose") -> FormPattern.ChildPose
			has(n, "doorway") -> FormPattern.Doorway
			has(n, "biceps wall") -> FormPattern.BicepsWall
			has(n, "quad stretch") && !has(n, "all fours", "side", "back") -> FormPattern.QuadStretch
			has(n, "pigeon") -> FormPattern.Pigeon
			has(n, "seated floor hamstring", "seated hamstring") -> FormPattern.SeatedHamstring
			has(n, "calf stretch") && !has(n, "seated", "hamstring") -> FormPattern.WallCalf
			stretching && has(n, "tricep", "overhead lat", "lat stretch") -> FormPattern.OverheadArm
			stretching && has(n, "cross-body", "cross body") -> FormPattern.CrossBody
			has(n, "upper trap", "side neck", "neck tilt") -> FormPattern.NeckTilt
			has(n, "leg swing", "standing hip circle") || stretching && has(n, "front leg raise") -> FormPattern.LegSwing
			has(n, "arm circle") -> FormPattern.ArmCircle
			has(n, "y-t-w", "ytw") -> FormPattern.ProneYTW
			has(n, "open book", "supine twist", "spinal twist") -> FormPattern.Twist
			has(n, "thoracic extension") -> FormPattern.Thoracic
			stretching || has(n, "stretch", "smr", "foam roll") -> FormPattern.Stretch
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

	/** the instructions as steps: one per line, or one sentence each when the text has no lines */
	fun steps(how: String): List<String> =
		(if ('\n' in how) how.split('\n') else how.split(Regex("(?<=[.!?])\\s+(?=[A-Z0-9])"))).map { it.trim() }.filter { it.length > 3 }

	fun guide(e: Exercise): FormGuide {
		val pattern = pattern(e)
		val (cues, mistakes, tempo) = TIPS.getValue(pattern)
		return FormGuide(pattern, cues.map { tr(it) }, mistakes.map { tr(it) }, if (e.static && pattern != FormPattern.Stretch) Tempo(0, 30, 0) else tempo, steps(e.how), e.primary, e.secondary)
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
		FormPattern.ChinTuck to Triple(
			listOf("Stand tall, eyes level", "Glide the head straight back: a double chin", "Hold 5 s, then release"),
			listOf("Tilting the head down", "Lifting the shoulders"),
			Tempo(1, 5, 1),
		),
		FormPattern.HeadLift to Triple(
			listOf("Lie on your back, tuck the chin first", "Lift the head 2 cm, keep the tuck", "Lower slowly"),
			listOf("Chin poking forward", "Lifting too high"),
			Tempo(2, 3, 2),
		),
		FormPattern.WallSlide to Triple(
			listOf("Head, upper back and glutes on the wall", "Ribs down, lower back towards the wall", "Slide the arms up while the back stays flat"),
			listOf("Lower back arching off the wall", "Head poking forward"),
			Tempo(2, 1, 2),
		),
		FormPattern.PelvicTilt to Triple(
			listOf("Knees bent, feet flat", "Tilt the pelvis back, lower back onto the floor", "Breathe out, hold 5 s"),
			listOf("Lifting the hips", "Holding the breath"),
			Tempo(1, 5, 1),
		),
		FormPattern.DeadBug to Triple(
			listOf("Lower back stays on the floor", "Reach the opposite arm and leg away", "Breathe out as you reach"),
			listOf("Lower back lifting", "Moving too fast"),
			Tempo(2, 1, 2),
		),
		FormPattern.BirdDog to Triple(
			listOf("Hands under shoulders, knees under hips", "Reach one arm and the opposite leg long", "Back flat like a table"),
			listOf("Lifting the leg too high", "Rotating the hips"),
			Tempo(2, 2, 2),
		),
		FormPattern.CatCow to Triple(
			listOf("Round the back up, breathe out", "Let the belly sink, chest forward, breathe in", "Move slowly, segment by segment"),
			listOf("Only moving the head", "Rushing"),
			Tempo(3, 1, 3),
		),
		FormPattern.HipFlexor to Triple(
			listOf("Half-kneel, tuck the pelvis under", "Squeeze the back glute", "Shift forward a little"),
			listOf("Arching the lower back", "Leaning far forward"),
			Tempo(0, 30, 0),
		),
		FormPattern.Couch to Triple(
			listOf("Back knee at the wall, shin up the wall", "Tuck the pelvis, glute tight", "Torso upright as far as it goes"),
			listOf("Arching the back", "Forcing the range"),
			Tempo(0, 30, 0),
		),
		FormPattern.ChildPose to Triple(
			listOf("Sit back onto the heels", "Arms long, forehead down", "Breathe into the lower back"),
			listOf("Holding the breath", "Forcing the hips down"),
			Tempo(0, 30, 0),
		),
		FormPattern.Doorway to Triple(
			listOf("Forearm on the frame, elbow at shoulder height", "Step through until you feel the chest", "Shoulder stays down"),
			listOf("Shoulder rolling forward", "Arching the back"),
			Tempo(0, 30, 0),
		),
		FormPattern.BicepsWall to Triple(
			listOf("Hand on the wall behind you, arm straight", "Turn the body away slowly", "Shoulder stays down"),
			listOf("Bending the elbow", "Turning too far, too fast"),
			Tempo(0, 30, 0),
		),
		FormPattern.QuadStretch to Triple(
			listOf("Heel to the glute", "Knees together, pelvis tucked", "Stand tall"),
			listOf("Arching the back", "Knee drifting out"),
			Tempo(0, 30, 0),
		),
		FormPattern.SeatedHamstring to Triple(
			listOf("Legs long, toes up", "Hinge from the hips, chest forward", "Reach towards the toes"),
			listOf("Rounding only the upper back", "Bending the knees"),
			Tempo(0, 30, 0),
		),
		FormPattern.Pigeon to Triple(
			listOf("Front shin across, back leg long", "Hips square to the floor", "Fold forward over the front leg"),
			listOf("Rolling onto one hip", "Pain in the front knee"),
			Tempo(0, 30, 0),
		),
		FormPattern.WallCalf to Triple(
			listOf("Hands on the wall, back leg straight", "Back heel stays down", "Lean in"),
			listOf("Heel lifting", "Foot turned out"),
			Tempo(0, 30, 0),
		),
		FormPattern.OverheadArm to Triple(
			listOf("Elbow up, hand down the back", "Other hand pulls the elbow gently", "Ribs down"),
			listOf("Arching the back", "Pulling hard"),
			Tempo(0, 30, 0),
		),
		FormPattern.CrossBody to Triple(
			listOf("Arm across the chest", "Pull it in at the elbow", "Shoulder stays down"),
			listOf("Shrugging", "Turning the torso"),
			Tempo(0, 30, 0),
		),
		FormPattern.NeckTilt to Triple(
			listOf("Ear towards the shoulder", "Other shoulder pulled down", "Hand rests on the head, no pull"),
			listOf("Pulling hard", "Turning the head"),
			Tempo(0, 30, 0),
		),
		FormPattern.LegSwing to Triple(
			listOf("Hold on to something", "Swing loose, a bit higher each time", "Torso stays still"),
			listOf("Leaning with the swing", "Forcing the height"),
			Tempo(1, 0, 1),
		),
		FormPattern.ArmCircle to Triple(
			listOf("Big, slow circles", "Ribs stay down", "Both directions"),
			listOf("Shrugging", "Arching the back"),
			Tempo(1, 0, 1),
		),
		FormPattern.ProneYTW to Triple(
			listOf("Face down, forehead on a towel", "Thumbs up, lift the arms: Y, T, then W", "Shoulder blades back and down"),
			listOf("Lifting the head", "Shrugging"),
			Tempo(2, 2, 2),
		),
		FormPattern.Twist to Triple(
			listOf("Knees drop to one side", "Both shoulders stay down", "Breathe slowly"),
			listOf("Shoulder lifting off", "Forcing the knees down"),
			Tempo(0, 30, 0),
		),
		FormPattern.Thoracic to Triple(
			listOf("Roller under the upper back, hips down", "Hands behind the head, elbows in", "Extend back over the roller, breathe out"),
			listOf("Arching the lower back", "Pulling on the neck"),
			Tempo(2, 3, 2),
		),
		FormPattern.FrontRaise to Triple(
			listOf("Slight bend in the elbows", "Raise to shoulder height in front", "Torso stays still", "Lower slowly"),
			listOf("Swinging the body", "Raising above the head", "Arching the back"),
			Tempo(2, 1, 1),
		),
		FormPattern.PullApart to Triple(
			listOf("Arms straight at shoulder height", "Pull the hands apart to the sides", "Squeeze the shoulder blades", "Return slowly"),
			listOf("Shrugging", "Bending the elbows", "Arching the back"),
			Tempo(2, 1, 1),
		),
		FormPattern.Rotation to Triple(
			listOf("Elbow pinned to the side, bent 90°", "Turn the forearm like a door", "Shoulder stays down", "Slow and light"),
			listOf("Elbow drifting from the body", "Going heavy", "Twisting the torso"),
			Tempo(2, 1, 2),
		),
		FormPattern.Crossover to Triple(
			listOf("Soft bend in the elbows", "Bring the hands together in an arc", "Squeeze the chest", "Open slowly"),
			listOf("Turning it into a press", "Leaning forward too much", "Locked elbows"),
			Tempo(2, 1, 1),
		),
		FormPattern.RearDelt to Triple(
			listOf("Hinge forward, flat back", "Arms out to the sides, elbows soft", "Lead with the elbows", "Lower slowly"),
			listOf("Swinging the torso up", "Shrugging", "Going too heavy"),
			Tempo(2, 1, 1),
		),
		FormPattern.FacePull to Triple(
			listOf("Pull towards the face", "Elbows high and wide", "Turn the hands back at the end", "Return slowly"),
			listOf("Pulling to the chest", "Leaning back", "Shrugging"),
			Tempo(2, 1, 1),
		),
		FormPattern.UprightRow to Triple(
			listOf("Bar close to the body", "Lead with the elbows", "Stop at chest height", "Lower slowly"),
			listOf("Pulling too high", "Narrow grip with pain", "Swinging"),
			Tempo(2, 1, 1),
		),
		FormPattern.Shrug to Triple(
			listOf("Arms long and loose", "Shoulders straight up to the ears", "Pause at the top", "Lower fully"),
			listOf("Rolling the shoulders", "Bending the elbows", "Bouncing"),
			Tempo(1, 2, 2),
		),
		FormPattern.Pushdown to Triple(
			listOf("Elbows pinned to the sides", "Push down to straight arms", "Only the forearms move", "Return to 90°"),
			listOf("Elbows drifting forward", "Leaning over the bar", "Using the body"),
			Tempo(2, 1, 1),
		),
		FormPattern.Kickback to Triple(
			listOf("Hinge forward, flat back", "Upper arm along the body", "Straighten the elbow back", "Lower slowly"),
			listOf("Swinging the weight", "Upper arm dropping", "Rounding the back"),
			Tempo(2, 1, 1),
		),
		FormPattern.Skull to Triple(
			listOf("Upper arms vertical and still", "Lower towards the forehead", "Elbows pointing up", "Press back up"),
			listOf("Elbows flaring out", "Moving the shoulders", "Dropping too fast"),
			Tempo(3, 0, 1),
		),
		FormPattern.Pullover to Triple(
			listOf("Lie across or along the bench", "Arms long, elbows soft", "Lower behind the head under control", "Pull back over the chest"),
			listOf("Bending the elbows a lot", "Arching the lower back", "Going too deep"),
			Tempo(2, 1, 2),
		),
		FormPattern.WristCurl to Triple(
			listOf("Forearms resting, wrists free", "Move only the hands", "Full range, slowly", "Light weight"),
			listOf("Lifting the forearms", "Bouncing", "Going too heavy"),
			Tempo(2, 1, 1),
		),
		FormPattern.Pulldown to Triple(
			listOf("Chest up, lean back a little", "Pull the elbows down to the sides", "Bar to the upper chest", "Let it rise slowly"),
			listOf("Pulling behind the neck", "Swinging back", "Arms only"),
			Tempo(2, 1, 1),
		),
		FormPattern.SeatedRow to Triple(
			listOf("Sit tall, knees soft", "Pull the handles to the belly", "Squeeze the shoulder blades", "Arms long again slowly"),
			listOf("Rocking the torso", "Rounding the back", "Shrugging"),
			Tempo(2, 1, 1),
		),
		FormPattern.Rower to Triple(
			listOf("Legs push first", "Then lean back, then pull the arms", "Return in reverse order", "Steady rhythm"),
			listOf("Pulling with the arms first", "Rounding the back", "Rushing the return"),
			Tempo(1, 0, 2),
		),
		FormPattern.InvertedRow to Triple(
			listOf("Body straight like a plank", "Pull the chest to the bar", "Squeeze the shoulder blades", "Lower all the way"),
			listOf("Hips sagging", "Chin poking forward", "Half reps"),
			Tempo(2, 1, 1),
		),
		FormPattern.Hang to Triple(
			listOf("Grip the bar, arms straight", "Shoulders active, not shrugged", "Breathe steadily", "Legs quiet"),
			listOf("Swinging", "Shoulders up at the ears", "Holding the breath"),
			Tempo(0, 30, 0),
		),
		FormPattern.HangingRaise to Triple(
			listOf("Hang still, shoulders active", "Raise the knees or legs without swinging", "Tilt the pelvis at the top", "Lower slowly"),
			listOf("Swinging", "Using momentum", "Dropping the legs"),
			Tempo(2, 1, 2),
		),
		FormPattern.LegExtension to Triple(
			listOf("Back against the pad", "Straighten the knees fully", "Pause at the top", "Lower slowly"),
			listOf("Kicking the weight", "Hips lifting off the seat", "Dropping fast"),
			Tempo(2, 1, 1),
		),
		FormPattern.LegCurl to Triple(
			listOf("Hips stay down", "Curl the heels to the glutes", "Pause at the top", "Lower slowly"),
			listOf("Hips lifting", "Kicking", "Half reps"),
			Tempo(2, 1, 1),
		),
		FormPattern.SeatedLegCurl to Triple(
			listOf("Back against the pad", "Pull the heels down and under", "Pause at the end", "Return slowly"),
			listOf("Hips lifting", "Jerking the weight", "Half reps"),
			Tempo(2, 1, 1),
		),
		FormPattern.LegPress to Triple(
			listOf("Lower back stays on the pad", "Knees track over the toes", "Lower until the knees are at 90°", "Push through the whole foot"),
			listOf("Locking the knees hard", "Lower back rounding off the pad", "Heels lifting"),
			Tempo(3, 1, 1),
		),
		FormPattern.StepUp to Triple(
			listOf("Whole foot on the box", "Push through the front heel", "Stand tall on top", "Step down under control"),
			listOf("Pushing off the back foot", "Knee caving in", "Leaning forward"),
			Tempo(2, 1, 1),
		),
		FormPattern.Abduction to Triple(
			listOf("Lie on your side, body in one line", "Lift the top leg, toes forward", "Hips stay stacked", "Lower slowly"),
			listOf("Rolling back", "Leg drifting forward", "Swinging"),
			Tempo(2, 1, 2),
		),
		FormPattern.HipMachine to Triple(
			listOf("Sit tall against the pad", "Push the knees out", "Pause wide", "Return slowly"),
			listOf("Leaning forward", "Letting the weight slam", "Using momentum"),
			Tempo(2, 1, 2),
		),
		FormPattern.HipAdduction to Triple(
			listOf("Sit or stand tall", "Squeeze the legs together", "Pause", "Open slowly"),
			listOf("Using momentum", "Leaning", "Letting the weight slam"),
			Tempo(2, 1, 2),
		),
		FormPattern.StandingAbduction to Triple(
			listOf("Stand tall, hold on", "Lift the leg out to the side", "Toes forward", "Return slowly"),
			listOf("Leaning the torso", "Turning the foot out", "Swinging"),
			Tempo(2, 1, 2),
		),
		FormPattern.StandingAdduction to Triple(
			listOf("Stand tall, hold on", "Pull the leg across the standing leg", "Hips stay square", "Return slowly"),
			listOf("Leaning", "Swinging", "Turning the hips"),
			Tempo(2, 1, 2),
		),
		FormPattern.DonkeyKick to Triple(
			listOf("Hands under shoulders, knees under hips", "Kick the heel up, knee bent", "Back stays flat", "Lower slowly"),
			listOf("Arching the lower back", "Rotating the hips", "Swinging"),
			Tempo(2, 1, 1),
		),
		FormPattern.StandingKickback to Triple(
			listOf("Stand tall, hold on", "Push the leg straight back", "Squeeze the glute", "Return slowly"),
			listOf("Arching the back", "Leaning forward", "Swinging"),
			Tempo(2, 1, 1),
		),
		FormPattern.KneeRaise to Triple(
			listOf("Stand tall", "Lift the knee to hip height", "Pause", "Lower slowly"),
			listOf("Leaning back", "Swinging", "Rounding the back"),
			Tempo(1, 1, 2),
		),
		FormPattern.Run to Triple(
			listOf("Tall posture, slight lean", "Land under the hips", "Arms swing front to back", "Relaxed shoulders"),
			listOf("Overstriding", "Heavy heel strikes", "Arms crossing the body"),
			Tempo(1, 0, 1),
		),
		FormPattern.Walk to Triple(
			listOf("Stand tall", "Heel to toe", "Arms swing naturally", "Steady pace"),
			listOf("Hunching", "Shuffling", "Looking down"),
			Tempo(1, 0, 1),
		),
		FormPattern.Cycle to Triple(
			listOf("Seat at hip height", "Knees track straight", "Smooth, round strokes", "Relaxed upper body"),
			listOf("Seat too low", "Knees falling in", "Rocking the hips"),
			Tempo(1, 0, 1),
		),
		FormPattern.JumpingJack to Triple(
			listOf("Jump the feet out, arms up", "Land softly", "Jump back in", "Steady rhythm"),
			listOf("Landing flat and loud", "Bent arms", "Knees caving in"),
			Tempo(1, 0, 1),
		),
		FormPattern.Ropes to Triple(
			listOf("Half squat, chest up", "Fast waves from the shoulders", "Core tight", "Breathe"),
			listOf("Standing straight up", "Arms only, no rhythm", "Holding the breath"),
			Tempo(1, 0, 1),
		),
		FormPattern.SledPush to Triple(
			listOf("Lean in, arms long", "Drive with short, powerful steps", "Back flat", "Push through the balls of the feet"),
			listOf("Rounding the back", "Long, slow steps", "Standing too upright"),
			Tempo(1, 0, 1),
		),
		FormPattern.MountainClimber to Triple(
			listOf("Hands under the shoulders", "Drive one knee to the chest", "Hips stay low", "Switch fast"),
			listOf("Hips high", "Bouncing the hips", "Hands too far forward"),
			Tempo(1, 0, 1),
		),
		FormPattern.SitUp to Triple(
			listOf("Feet flat, knees bent", "Roll up vertebra by vertebra", "Breathe out on the way up", "Lower slowly"),
			listOf("Pulling on the neck", "Jerking up", "Dropping back"),
			Tempo(2, 1, 1),
		),
		FormPattern.ReverseCrunch to Triple(
			listOf("Lie on your back, knees bent", "Curl the hips off the floor", "Knees towards the chest", "Lower slowly"),
			listOf("Swinging the legs", "Using the arms", "Dropping fast"),
			Tempo(2, 1, 2),
		),
		FormPattern.RussianTwist to Triple(
			listOf("Lean back, chest up", "Turn the shoulders, not only the arms", "Touch beside the hip", "Feet down for an easier version"),
			listOf("Rounding the back", "Only moving the arms", "Rushing"),
			Tempo(1, 0, 1),
		),
		FormPattern.Rollout to Triple(
			listOf("Brace, ribs down", "Roll out as far as the back stays flat", "Hips follow the shoulders", "Pull back with the abs"),
			listOf("Lower back sagging", "Hips staying back", "Going too far"),
			Tempo(3, 0, 2),
		),
		FormPattern.KneelingCrunch to Triple(
			listOf("Hips stay still", "Curl the ribs to the pelvis", "Elbows towards the knees", "Return slowly"),
			listOf("Pulling with the arms", "Sitting back on the heels", "Moving the hips"),
			Tempo(2, 1, 2),
		),
		FormPattern.SideBend to Triple(
			listOf("Stand tall, feet hip-wide", "Bend straight to the side", "No leaning forward or back", "Come up with the obliques"),
			listOf("Twisting", "Going too heavy", "Leaning forward"),
			Tempo(2, 1, 1),
		),
		FormPattern.WoodChop to Triple(
			listOf("Feet wide, knees soft", "Turn from the hips and torso", "Arms stay long", "Control the way back"),
			listOf("Only moving the arms", "Rounding the back", "Jerking"),
			Tempo(2, 0, 2),
		),
		FormPattern.Windmill to Triple(
			listOf("Top arm locked out above you", "Eyes on the top hand", "Push the hip out, reach down the leg", "Come up slowly"),
			listOf("Bending the top arm", "Rounding the back", "Looking down"),
			Tempo(3, 1, 2),
		),
		FormPattern.SidePlank to Triple(
			listOf("Elbow under the shoulder", "Body in one line", "Hips up, not sagging", "Breathe steadily"),
			listOf("Hips dropping", "Rolling forward", "Shoulder up at the ear"),
			Tempo(2, 2, 2),
		),
		FormPattern.HollowHold to Triple(
			listOf("Lower back pressed down", "Arms and legs long", "Shoulders off the floor", "Breathe steadily"),
			listOf("Lower back arching", "Legs too low", "Chin jutting"),
			Tempo(0, 30, 0),
		),
		FormPattern.BenchDip to Triple(
			listOf("Hands on the bench behind you", "Shoulders down and back", "Lower until the elbows are at 90°", "Press back up"),
			listOf("Going too deep", "Shoulders rolling forward", "Elbows flaring"),
			Tempo(2, 1, 1),
		),
		FormPattern.Handstand to Triple(
			listOf("Hands shoulder-wide by the wall", "Body tight and straight", "Lower the head under control", "Press back up"),
			listOf("Arching the back", "Elbows flaring", "Dropping on the head"),
			Tempo(3, 0, 1),
		),
		FormPattern.ChestPass to Triple(
			listOf("Ball at the chest", "Step and push explosively", "Arms finish straight", "Catch soft"),
			listOf("Pushing with the arms only", "Rounding the back", "Slow push"),
			Tempo(1, 0, 1),
		),
		FormPattern.Pallof to Triple(
			listOf("Stand side-on to the anchor", "Press the hands straight out", "Do not let it turn you", "Bring back slowly"),
			listOf("Rotating", "Leaning away", "Holding the breath"),
			Tempo(1, 2, 1),
		),
		FormPattern.Slam to Triple(
			listOf("Ball overhead, arms long", "Slam down with the whole body", "Hinge at the hips", "Catch and repeat"),
			listOf("Only using the arms", "Rounding the back", "Slamming with straight legs"),
			Tempo(1, 0, 1),
		),
		FormPattern.Throw to Triple(
			listOf("Load the hips, ball low", "Drive with the legs", "Release high", "Reset each rep"),
			listOf("Throwing with the arms only", "Rounding the back", "No leg drive"),
			Tempo(1, 0, 1),
		),
		FormPattern.Clean to Triple(
			listOf("Bar close to the legs", "Explode with the hips", "Pull under the bar", "Catch on the shoulders, elbows high"),
			listOf("Curling the bar", "Bar swinging out", "Rounding the back"),
			Tempo(1, 0, 2),
		),
		FormPattern.Snatch to Triple(
			listOf("Wide grip, bar close", "Explode with the hips", "Pull under the bar", "Catch overhead, arms locked"),
			listOf("Pressing out", "Bar looping away", "Soft arms overhead"),
			Tempo(1, 0, 2),
		),
		FormPattern.PushPress to Triple(
			listOf("Bar on the shoulders", "Dip with the knees, torso upright", "Drive up and press", "Lock out overhead"),
			listOf("Dipping forward", "Pressing too early", "Soft elbows at the top"),
			Tempo(1, 0, 2),
		),
		FormPattern.Thruster to Triple(
			listOf("Front squat down", "Drive up hard", "Press overhead in one move", "Lower back to the shoulders"),
			listOf("Knees caving in", "Stopping between squat and press", "Heels lifting"),
			Tempo(2, 0, 1),
		),
		FormPattern.GetUp to Triple(
			listOf("Arm locked, eyes on the weight", "Roll to the elbow, then the hand", "Bridge, sweep the leg, stand", "Reverse slowly"),
			listOf("Bent arm", "Rushing", "Weight drifting"),
			Tempo(3, 1, 3),
		),
		FormPattern.Inchworm to Triple(
			listOf("Fold forward, hands to the floor", "Walk the hands out to a plank", "Walk the feet in", "Legs as straight as you can"),
			listOf("Hips sagging in the plank", "Bending the knees a lot", "Rushing"),
			Tempo(2, 1, 2),
		),
		FormPattern.Superman to Triple(
			listOf("Lie face down, arms forward", "Lift arms, chest and legs together", "Hold 2 s at the top", "Lower slowly"),
			listOf("Jerking up", "Craning the neck", "Holding the breath"),
			Tempo(1, 2, 1),
		),
		FormPattern.BackExtension to Triple(
			listOf("Hips on the pad", "Lower with a long back", "Rise to a straight line", "No arching past straight"),
			listOf("Overarching at the top", "Rounding the back", "Swinging"),
			Tempo(2, 1, 2),
		),
		FormPattern.GoodMorning to Triple(
			listOf("Bar on the upper back", "Push the hips back, knees soft", "Flat back, chest forward", "Stand up with the glutes"),
			listOf("Rounding the back", "Bending the knees too much", "Going too heavy"),
			Tempo(3, 1, 1),
		),
		FormPattern.Nordic to Triple(
			listOf("Knees on a pad, feet anchored", "Body straight from knees to head", "Lower as slowly as you can", "Use the hands to catch"),
			listOf("Bending at the hips", "Dropping fast", "Arching the back"),
			Tempo(4, 0, 1),
		),
		FormPattern.FoamRoll to Triple(
			listOf("Roll slowly over the muscle", "Pause on tender spots", "Breathe", "Not over joints or bones"),
			listOf("Rolling fast", "Rolling the lower spine hard", "Holding the breath"),
			Tempo(2, 0, 2),
		),
		FormPattern.SupineHamstring to Triple(
			listOf("Lie on your back", "Raise one leg, knee soft", "Pull gently with hands or a band", "Other leg stays down"),
			listOf("Lifting the hips", "Locking the knee hard", "Pulling hard"),
			Tempo(0, 30, 0),
		),
		FormPattern.KneeToChest to Triple(
			listOf("Lie on your back", "Pull the knee to the chest", "Shoulders and head relaxed", "Breathe into the lower back"),
			listOf("Lifting the head", "Pulling hard", "Holding the breath"),
			Tempo(0, 30, 0),
		),
		FormPattern.Figure4 to Triple(
			listOf("Ankle over the other knee", "Pull the legs in or lean forward", "Keep the back long", "Breathe slowly"),
			listOf("Rounding the back", "Forcing the knee", "Twisting the hips"),
			Tempo(0, 30, 0),
		),
		FormPattern.LyingQuad to Triple(
			listOf("Lie down, hold the ankle", "Heel towards the glute", "Hips pressed down", "Knees close"),
			listOf("Arching the back", "Knee drifting out", "Pulling hard"),
			Tempo(0, 30, 0),
		),
		FormPattern.Butterfly to Triple(
			listOf("Soles together, knees out", "Sit tall", "Lean forward from the hips", "Let the knees sink"),
			listOf("Rounding the back", "Pushing the knees down hard", "Bouncing"),
			Tempo(0, 30, 0),
		),
		FormPattern.SeatedTwist to Triple(
			listOf("Sit tall", "Turn from the middle of the back", "Look over the shoulder", "Breathe and turn a bit more"),
			listOf("Slumping", "Forcing it with the arms", "Holding the breath"),
			Tempo(0, 30, 0),
		),
		FormPattern.SideStretch to Triple(
			listOf("Reach the arm up and over", "Bend straight to the side", "Both feet grounded", "Breathe into the side"),
			listOf("Leaning forward", "Twisting", "Collapsing the hip"),
			Tempo(0, 30, 0),
		),
		FormPattern.ArmsBack to Triple(
			listOf("Stand tall", "Reach the arms back", "Open the chest", "Shoulders down"),
			listOf("Arching the lower back", "Shrugging", "Forcing it"),
			Tempo(0, 30, 0),
		),
		FormPattern.ReachUp to Triple(
			listOf("Arms straight overhead", "Grow tall", "Ribs down", "Breathe"),
			listOf("Arching the back", "Shrugging", "Holding the breath"),
			Tempo(0, 30, 0),
		),
		FormPattern.ReachForward to Triple(
			listOf("Clasp the hands in front", "Round the upper back", "Push the hands away", "Let the head drop a little"),
			listOf("Shrugging", "Rounding only the neck", "Holding the breath"),
			Tempo(0, 30, 0),
		),
		FormPattern.KneelingArch to Triple(
			listOf("Kneel tall", "Hands to the heels", "Hips forward", "Look up gently"),
			listOf("Collapsing in the lower back", "Sitting back", "Forcing the neck"),
			Tempo(0, 30, 0),
		),
		FormPattern.WristStretch to Triple(
			listOf("Hands flat, fingers back", "Shift the weight back slowly", "Arms straight", "Stop at a gentle stretch"),
			listOf("Too much weight", "Bending the elbows", "Bouncing"),
			Tempo(0, 30, 0),
		),
		FormPattern.AnkleCircle to Triple(
			listOf("Lift one foot", "Draw slow, big circles", "Both directions", "Hold on if you need"),
			listOf("Moving the whole leg", "Rushing", "Tiny circles"),
			Tempo(1, 0, 1),
		),
		FormPattern.KneeCircle to Triple(
			listOf("Feet together, hands on the knees", "Slow circles with the knees", "Both directions", "Small range"),
			listOf("Forcing the range", "Rushing", "Heels lifting"),
			Tempo(1, 0, 1),
		),
		FormPattern.Vacuum to Triple(
			listOf("Stand tall, hands on the hips", "Breathe out fully", "Pull the belly button in", "Hold without breathing in"),
			listOf("Holding while dizzy", "Rounding the back", "Sucking air in"),
			Tempo(1, 10, 1),
		),
		FormPattern.StandingPelvicTilt to Triple(
			listOf("Knees soft", "Tilt the pelvis forward and back", "Upper body still", "Hold the tuck"),
			listOf("Moving the shoulders", "Locking the knees", "Rushing"),
			Tempo(2, 5, 2),
		),
		FormPattern.StraightArmPulldown to Triple(
			listOf("Arms long, elbows soft", "Pull the bar down to the thighs", "Torso still", "Let it rise slowly"),
			listOf("Bending the elbows", "Leaning in", "Shrugging"),
			Tempo(2, 1, 1),
		),
	)
}
