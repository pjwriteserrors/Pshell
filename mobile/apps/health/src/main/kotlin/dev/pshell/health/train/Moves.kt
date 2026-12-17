package dev.pshell.health.train

import kotlin.math.cos
import kotlin.math.sin

/** A point of a card's art (100 × 70, the floor at y 63, like the mockup's `pose` SVGs). */
data class Pt(val x: Float, val y: Float) {
	operator fun plus(o: Pt) = Pt(x + o.x, y + o.y)

	operator fun minus(o: Pt) = Pt(x - o.x, y - o.y)

	fun lerp(o: Pt, t: Float) = Pt(x + (o.x - x) * t, y + (o.y - y) * t)

	fun rotate(around: Pt, degrees: Float): Pt {
		val r = Math.toRadians(degrees.toDouble())
		val dx = x - around.x
		val dy = y - around.y
		return Pt((around.x + dx * cos(r) - dy * sin(r)).toFloat(), (around.y + dx * sin(r) + dy * cos(r)).toFloat())
	}
}

private fun p(x: Number, y: Number) = Pt(x.toFloat(), y.toFloat())

/** How a mark is coloured: the figure (the card's rarity colour), its far limbs, the props, the floor, motion. */
enum class Tone { FIGURE, FAR, PROP, GROUND, MOTION }

sealed interface Mark {
	data class Stroke(val points: List<Pt>, val tone: Tone, val width: Float = 4f, val dashed: Boolean = false) : Mark
	data class Dot(val c: Pt, val r: Float, val tone: Tone, val fill: Boolean = true) : Mark
	data class Box(val x: Float, val y: Float, val w: Float, val h: Float, val tone: Tone, val r: Float = 2f) : Mark
}

/** A stick figure: the near limbs drawn full, the far ones a little faded. */
data class Figure(
	val head: Pt, val neck: Pt, val hip: Pt,
	val elbowN: Pt, val handN: Pt, val elbowF: Pt, val handF: Pt,
	val kneeN: Pt, val footN: Pt, val kneeF: Pt, val footF: Pt,
) {
	fun map(f: (Pt) -> Pt) = Figure(f(head), f(neck), f(hip), f(elbowN), f(handN), f(elbowF), f(handF), f(kneeN), f(footN), f(kneeF), f(footF))

	/** the upper body (head, neck, arms) turned around the hip */
	fun tilt(degrees: Float) = copy(
		head = head.rotate(hip, degrees), neck = neck.rotate(hip, degrees), elbowN = elbowN.rotate(hip, degrees), handN = handN.rotate(hip, degrees),
		elbowF = elbowF.rotate(hip, degrees), handF = handF.rotate(hip, degrees),
	)
}

/** The movements with a hand-made pose. */
enum class Move(val lying: Boolean = false, val legs: Boolean = false) {
	STAND, PRESS, RAISE, FRONT_RAISE, CURL, CONCENTRATION, PREACHER, OVERHEAD_EXT, PUSHDOWN, SHRUG, UPRIGHT_ROW, REAR, CROSSOVER,
	BENT_ROW, SEATED_ROW, KICKBACK, HINGE, HINGE_STRAIGHT, GOOD_MORNING, GHR(legs = true), SQUAT(legs = true), LUNGE(legs = true), STEP_UP(legs = true),
	CALF(legs = true), BRIDGE(lying = true, legs = true), HIP_THRUST(legs = true), PLANK, PUSHUP, KNEE_PUSHUP, INCLINE_PUSHUP, DECLINE_PUSHUP, MOUNTAIN,
	BENCH_PRESS(lying = true), FLY(lying = true), PULLOVER(lying = true), SKULL(lying = true), PULLUP, CHIN_UP, HANG, HANG_RAISE, PULLDOWN, INVERTED_ROW,
	DIP, BENCH_DIP, CRUNCH(lying = true), SITUP, REVERSE_CRUNCH(lying = true), LEG_RAISE(lying = true), DEAD_BUG(lying = true), SIDE_PLANK, SUPERMAN(lying = true),
	HYPER, TWIST, WRIST, CARRY(legs = true), STRONG_PUSH(legs = true), SWING, JUMP(legs = true), PISTOL(legs = true), HANDSTAND, OVERHEAD_SQUAT(legs = true),
	FRONT_RACK(legs = true), LEG_EXT(legs = true), LEG_CURL(lying = true, legs = true), LEG_PRESS(legs = true), SIDE_LYING(lying = true, legs = true),
	QUAD(legs = true), ROLLOUT, THROW, NECK, GETUP,
}

/**
 * The art of an exercise card: a hand-made pose for the main movements,
 * picked by name, else by muscle group and force; then what changes it
 * (seated, kneeling, incline/decline, one arm, wide/close grip, one leg,
 * jumps) and the equipment in the hands (dumbbells, barbell, kettlebell,
 * cable, machine, band, balls), a bench, bar or box where the movement has
 * one, and an arrow of the motion.
 */
object Moves {
	private fun fig(vararg v: Number): Figure {
		val q = v.map { it.toFloat() }
		fun at(i: Int) = Pt(q[i * 2], q[i * 2 + 1])
		return Figure(at(0), at(1), at(2), at(3), at(4), at(5), at(6), at(7), at(8), at(9), at(10))
	}

	// head, neck, hip, elbowN, handN, elbowF, handF, kneeN, footN, kneeF, footF
	private val LEGS_STAND = floatArrayOf(51f, 51f, 52f, 63f, 49f, 51f, 47f, 63f)

	private fun standing(eN: Pt, hN: Pt, eF: Pt, hF: Pt, head: Pt = p(50, 13), neck: Pt = p(50, 20), hip: Pt = p(50, 40)): Figure {
		val l = LEGS_STAND
		return Figure(head, neck, hip, eN, hN, eF, hF, Pt(l[0], l[1]), Pt(l[2], l[3]), Pt(l[4], l[5]), Pt(l[6], l[7]))
	}

	private val BENT = fig(31, 28, 38, 32, 60, 38, 0, 0, 0, 0, 0, 0, 0, 0, 58, 51, 56, 63, 62, 51, 62, 63)

	fun base(pose: Move): Figure = when (pose) {
		Move.STAND, Move.NECK -> standing(p(52, 30), p(53, 40), p(48, 30), p(47, 40))
		Move.PRESS -> standing(p(60, 20), p(59, 7), p(40, 20), p(41, 7))
		Move.RAISE -> standing(p(61, 23), p(72, 24), p(39, 23), p(28, 24))
		Move.FRONT_RAISE -> standing(p(59, 22), p(70, 21), p(58, 23), p(69, 22))
		Move.CURL -> standing(p(51, 31), p(60, 23), p(49, 31), p(58, 24))
		Move.CONCENTRATION -> fig(38, 22, 42, 29, 56, 46, 52, 44, 50, 34, 50, 45, 48, 35, 63, 48, 64, 63, 61, 50, 62, 63)
		Move.PREACHER -> fig(46, 18, 47, 26, 48, 46, 58, 36, 64, 26, 57, 37, 63, 27, 62, 46, 64, 63, 61, 47, 62, 63)
		Move.OVERHEAD_EXT -> standing(p(54, 6), p(43, 16), p(52, 7), p(41, 17))
		Move.PUSHDOWN -> standing(p(53, 31), p(58, 41), p(51, 31), p(56, 41))
		Move.SHRUG -> standing(p(53, 30), p(54, 41), p(47, 30), p(46, 41), neck = p(50, 18))
		Move.UPRIGHT_ROW -> standing(p(61, 22), p(53, 29), p(39, 22), p(47, 29))
		Move.REAR -> standing(p(62, 21), p(73, 18), p(38, 21), p(27, 18))
		Move.CROSSOVER -> standing(p(60, 28), p(53, 39), p(40, 28), p(47, 39))
		Move.BENT_ROW -> BENT.copy(elbowN = p(50, 26), handN = p(44, 38), elbowF = p(48, 27), handF = p(42, 39))
		Move.SEATED_ROW -> fig(40, 22, 42, 29, 46, 48, 52, 36, 62, 34, 51, 37, 61, 35, 62, 42, 76, 52, 61, 43, 75, 53)
		Move.KICKBACK -> BENT.copy(elbowN = p(46, 34), handN = p(60, 32), elbowF = p(44, 35), handF = p(40, 44))
		Move.HINGE -> fig(31, 36, 38, 38, 60, 36, 39, 47, 40, 56, 41, 47, 42, 56, 52, 49, 56, 63, 55, 50, 61, 63)
		Move.HINGE_STRAIGHT -> fig(30, 38, 37, 40, 60, 36, 38, 49, 39, 58, 40, 49, 41, 58, 59, 50, 58, 63, 61, 50, 61, 63)
		Move.GOOD_MORNING -> fig(30, 34, 37, 37, 60, 36, 36, 29, 31, 33, 38, 29, 33, 34, 59, 50, 58, 63, 61, 50, 61, 63)
		Move.GHR -> fig(24, 39, 31, 43, 58, 52, 32, 52, 38, 58, 34, 53, 40, 59, 64, 62, 82, 60, 66, 62, 84, 60)
		Move.SQUAT -> fig(44, 24, 46, 31, 58, 47, 50, 38, 38, 35, 49, 39, 37, 36, 44, 49, 50, 63, 46, 50, 53, 63)
		Move.LUNGE -> fig(50, 14, 50, 21, 50, 41, 52, 31, 53, 41, 48, 31, 47, 41, 63, 45, 64, 63, 40, 58, 30, 62)
		Move.STEP_UP -> fig(47, 12, 47, 19, 48, 38, 49, 29, 50, 39, 45, 29, 44, 39, 62, 38, 64, 48, 46, 51, 44, 63)
		Move.CALF -> standing(p(52, 30), p(53, 40), p(48, 30), p(47, 40), head = p(50, 10), neck = p(50, 17), hip = p(50, 37))
			.copy(kneeN = p(51, 48), footN = p(53, 59), kneeF = p(49, 48), footF = p(47, 59))
		Move.BRIDGE -> fig(16, 57, 24, 57, 50, 44, 34, 61, 44, 62, 33, 61, 43, 62, 64, 40, 70, 63, 62, 41, 68, 63)
		Move.HIP_THRUST -> fig(16, 40, 24, 43, 48, 42, 32, 47, 40, 49, 31, 47, 39, 49, 64, 40, 68, 63, 62, 41, 66, 63)
		Move.PLANK -> fig(16, 40, 23, 44, 56, 50, 24, 61, 36, 61, 26, 61, 38, 61, 72, 55, 90, 60, 72, 55, 90, 60)
		Move.PUSHUP -> fig(18, 32, 25, 37, 56, 47, 26, 50, 27, 62, 30, 50, 31, 62, 72, 52, 88, 58, 72, 52, 88, 58)
		Move.KNEE_PUSHUP -> fig(22, 34, 29, 39, 58, 50, 30, 51, 31, 62, 34, 51, 35, 62, 68, 62, 84, 56, 68, 62, 84, 56)
		Move.INCLINE_PUSHUP -> fig(22, 24, 28, 30, 56, 46, 27, 37, 26, 44, 30, 37, 29, 44, 72, 54, 86, 62, 72, 54, 86, 62)
		Move.DECLINE_PUSHUP -> fig(16, 46, 23, 48, 54, 44, 24, 55, 25, 62, 28, 55, 29, 62, 70, 42, 86, 42, 70, 42, 86, 42)
		Move.MOUNTAIN -> fig(18, 32, 25, 37, 56, 47, 26, 50, 27, 62, 30, 50, 31, 62, 44, 50, 52, 58, 72, 52, 88, 58)
		Move.BENCH_PRESS -> fig(26, 40, 32, 42, 66, 42, 44, 30, 45, 18, 42, 31, 43, 19, 80, 44, 88, 63, 78, 45, 84, 63)
		Move.FLY -> fig(26, 40, 32, 42, 66, 42, 36, 32, 26, 26, 52, 32, 62, 26, 80, 44, 88, 63, 78, 45, 84, 63)
		Move.PULLOVER -> fig(26, 40, 32, 42, 66, 42, 22, 34, 12, 32, 23, 35, 13, 33, 80, 44, 88, 63, 78, 45, 84, 63)
		Move.SKULL -> fig(26, 40, 32, 42, 66, 42, 42, 22, 32, 28, 40, 23, 30, 29, 80, 44, 88, 63, 78, 45, 84, 63)
		Move.PULLUP -> fig(50, 14, 50, 21, 50, 41, 37, 18, 40, 7, 63, 18, 60, 7, 52, 51, 46, 58, 48, 51, 44, 57)
		Move.CHIN_UP -> fig(46, 14, 48, 21, 50, 41, 58, 20, 52, 7, 57, 21, 53, 7, 54, 51, 48, 59, 52, 51, 46, 58)
		Move.HANG -> fig(50, 22, 50, 29, 50, 49, 45, 18, 42, 7, 55, 18, 58, 7, 51, 57, 52, 66, 49, 57, 48, 66)
		Move.HANG_RAISE -> fig(50, 16, 50, 22, 50, 42, 45, 14, 44, 7, 55, 14, 56, 7, 64, 42, 78, 42, 63, 43, 77, 43)
		Move.PULLDOWN -> fig(50, 22, 50, 29, 50, 48, 36, 24, 38, 12, 64, 24, 62, 12, 62, 48, 64, 63, 61, 49, 62, 63)
		Move.INVERTED_ROW -> fig(25, 40, 32, 42, 60, 50, 38, 34, 32, 28, 40, 35, 34, 28, 74, 56, 88, 62, 74, 56, 88, 62)
		Move.DIP -> fig(50, 18, 50, 24, 50, 46, 38, 29, 28, 30, 62, 29, 72, 30, 52, 54, 46, 60, 48, 54, 44, 59)
		Move.BENCH_DIP -> fig(40, 22, 40, 29, 42, 50, 32, 36, 30, 40, 33, 37, 31, 41, 60, 54, 80, 62, 60, 55, 80, 63)
		Move.CRUNCH -> fig(29, 47, 36, 52, 54, 60, 34, 44, 28, 47, 33, 45, 27, 48, 66, 44, 76, 62, 64, 45, 74, 62)
		Move.SITUP -> fig(38, 32, 42, 40, 54, 60, 52, 42, 60, 40, 51, 43, 59, 41, 66, 44, 76, 62, 64, 45, 74, 62)
		Move.REVERSE_CRUNCH -> fig(14, 58, 22, 59, 46, 56, 32, 61, 40, 62, 31, 61, 39, 62, 50, 40, 62, 38, 49, 41, 61, 39)
		Move.LEG_RAISE -> fig(14, 58, 22, 59, 48, 59, 32, 61, 40, 62, 31, 61, 39, 62, 54, 44, 58, 26, 53, 45, 57, 27)
		Move.DEAD_BUG -> fig(14, 57, 22, 58, 48, 58, 22, 46, 22, 34, 14, 60, 6, 60, 50, 42, 62, 42, 62, 54, 78, 56)
		Move.SIDE_PLANK -> fig(18, 34, 24, 40, 56, 50, 24, 61, 34, 61, 26, 28, 27, 16, 72, 55, 88, 60, 72, 54, 88, 59)
		Move.SUPERMAN -> fig(18, 50, 26, 54, 54, 58, 16, 52, 8, 46, 17, 53, 9, 47, 70, 57, 86, 52, 70, 58, 86, 53)
		Move.HYPER -> fig(16, 44, 24, 46, 52, 44, 20, 38, 24, 32, 21, 39, 25, 33, 68, 46, 86, 50, 68, 47, 86, 51)
		Move.TWIST -> fig(36, 33, 40, 40, 50, 58, 48, 46, 58, 46, 46, 47, 56, 47, 62, 46, 74, 52, 60, 47, 72, 53)
		Move.WRIST -> fig(45, 19, 46, 26, 48, 46, 54, 42, 66, 41, 53, 43, 65, 42, 62, 46, 64, 63, 61, 47, 62, 63)
		Move.CARRY -> standing(p(52, 31), p(53, 42), p(48, 31), p(47, 42)).copy(kneeN = p(55, 51), footN = p(60, 63), kneeF = p(46, 52), footF = p(40, 62))
		Move.STRONG_PUSH -> fig(33, 28, 40, 31, 58, 40, 32, 34, 24, 32, 33, 35, 25, 33, 52, 52, 48, 63, 66, 50, 74, 62)
		Move.SWING -> fig(44, 14, 46, 21, 52, 40, 58, 25, 68, 23, 57, 26, 67, 24, 53, 51, 52, 63, 51, 51, 49, 63)
		Move.JUMP -> standing(p(58, 14), p(60, 4), p(42, 14), p(40, 4)).map { it + p(0, -4) }.copy(kneeN = p(53, 46), footN = p(51, 57), kneeF = p(47, 46), footF = p(45, 57))
		Move.PISTOL -> fig(41, 21, 44, 28, 50, 46, 54, 32, 64, 32, 53, 33, 63, 33, 40, 50, 48, 63, 64, 44, 80, 42)
		Move.HANDSTAND -> fig(52, 55, 50, 48, 50, 26, 47, 56, 47, 63, 53, 56, 53, 63, 50, 16, 50, 6, 52, 16, 54, 6)
		Move.OVERHEAD_SQUAT -> fig(44, 24, 46, 31, 58, 47, 52, 20, 50, 9, 42, 21, 40, 10, 44, 49, 50, 63, 46, 50, 53, 63)
		Move.FRONT_RACK -> standing(p(59, 27), p(53, 21), p(58, 28), p(52, 22))
		Move.LEG_EXT -> fig(45, 19, 46, 26, 48, 46, 50, 36, 50, 46, 49, 37, 49, 47, 62, 46, 78, 40, 61, 47, 77, 41)
		Move.LEG_CURL -> fig(14, 52, 22, 54, 50, 54, 18, 58, 14, 60, 19, 59, 15, 61, 68, 54, 72, 38, 68, 55, 73, 39)
		Move.LEG_PRESS -> fig(24, 32, 30, 38, 44, 52, 38, 46, 46, 52, 39, 47, 47, 53, 56, 32, 70, 38, 55, 33, 69, 39)
		Move.SIDE_LYING -> fig(14, 52, 22, 56, 48, 58, 18, 50, 12, 46, 30, 60, 38, 61, 66, 60, 84, 61, 66, 50, 82, 42)
		Move.QUAD -> fig(20, 36, 28, 40, 60, 40, 28, 51, 28, 62, 30, 51, 30, 62, 60, 62, 78, 62, 76, 36, 90, 26)
		Move.ROLLOUT -> fig(29, 44, 36, 46, 58, 50, 28, 52, 20, 56, 29, 53, 21, 57, 60, 62, 78, 62, 61, 62, 79, 62)
		Move.THROW -> standing(p(57, 12), p(66, 8), p(56, 13), p(65, 9))
		Move.GETUP -> fig(50, 14, 50, 21, 50, 41, 50, 10, 50, 2, 46, 30, 44, 40, 63, 45, 64, 63, 40, 58, 30, 62)
	}

	private data class Rule(val pose: Move, val re: Regex, val group: Group? = null)

	private fun r(pose: Move, re: String, group: Group? = null) = Rule(pose, Regex(re), group)

	private val RULES = listOf(
		r(Move.HANDSTAND, "handstand"),
		r(Move.PISTOL, "pistol"),
		r(Move.MOUNTAIN, "mountain climber"),
		r(Move.INCLINE_PUSHUP, "incline push|push-?ups? .*incline"),
		r(Move.KNEE_PUSHUP, "(knee|kneeling).*push|push-?up.*knee"),
		r(Move.DECLINE_PUSHUP, "decline push|feet elevated|push-?ups? with feet"),
		r(Move.PUSHUP, "push-?ups?\\b|pushups|push up|drop push|clock push"),
		r(Move.SIDE_PLANK, "side (plank|bridge)|side-bridge"),
		r(Move.PLANK, "plank"),
		r(Move.HIP_THRUST, "hip thrust"),
		r(Move.GHR, "glute ham|glute-ham|natural glute"),
		r(Move.BRIDGE, "glute bridge|butt lift|hip lift|bridge|hip raise"),
		r(Move.HANG_RAISE, "hanging|knee raise|toes to bar|knee/hip raise"),
		r(Move.HANG, "scapular|dead hang|flexed arm hang"),
		r(Move.CHIN_UP, "chin-?ups?|chins"),
		r(Move.PULLUP, "pull-?ups?\\b|pullups|muscle up|rope climb"),
		r(Move.PULLDOWN, "pull-?down|pull down"),
		r(Move.INVERTED_ROW, "inverted row|suspended row|bodyweight row|body row"),
		r(Move.UPRIGHT_ROW, "upright row"),
		r(Move.SEATED_ROW, "seated.*row|cable row|row.*seated|machine row|rowing"),
		r(Move.BENT_ROW, "\\brows?\\b|t-bar|bent over.*row"),
		r(Move.BENCH_DIP, "bench dip"),
		r(Move.DIP, "\\bdips?\\b"),
		r(Move.PULLOVER, "pullover"),
		r(Move.CROSSOVER, "(?<!jump )crossover(?! reverse)|cable fly|standing.*fly"),
		r(Move.FLY, "\\bfly|flye|butterfly|pec deck"),
		r(Move.SKULL, "skull|lying triceps|lying .*extension|french press|tate press|jm press"),
		r(Move.BENCH_PRESS, "bench press|floor press|chest press|incline .*press|decline .*press|dumbbell press|close-grip .*bench|board press|pin press|guillotine"),
		r(Move.PUSHDOWN, "pushdown|push-down|pressdown"),
		r(Move.KICKBACK, "kickback", Group.TRICEPS),
		r(Move.QUAD, "kickback|donkey kick|bird dog|quadruped|hydrant|kick back"),
		r(Move.OVERHEAD_EXT, "triceps? extension|tricep extension|overhead extension|triceps press"),
		r(Move.LEG_CURL, "leg curl|hamstring curl|lying leg|ball leg curl"),
		r(Move.WRIST, "wrist|plate pinch|hand squeeze|wrist roller|finger"),
		r(Move.CONCENTRATION, "concentration"),
		r(Move.PREACHER, "preacher|spider curl"),
		r(Move.CURL, "curl"),
		r(Move.SWING, "swing"),
		r(Move.OVERHEAD_SQUAT, "snatch|overhead squat"),
		r(Move.FRONT_RACK, "clean|front squat|jerk|thruster"),
		r(Move.GETUP, "get-?up"),
		r(Move.PRESS, "shoulder press|overhead press|military|arnold|push press|bradford|press behind|landmine.*press|jammer|z press|\\bpress\\b", Group.SHOULDERS),
		r(Move.RAISE, "lateral(?! (bound|box|cone|hop))|side raise|\\by-raise|raise.*side"),
		r(Move.FRONT_RAISE, "front raise|front plate|plate raise|front.*raise"),
		r(Move.REAR, "rear delt|reverse fly|reverse flyes|back flyes|pull apart|face pull|external rotation|internal rotation|rotator|rear lateral"),
		r(Move.SHRUG, "shrug"),
		r(Move.GOOD_MORNING, "good morning"),
		r(Move.HINGE_STRAIGHT, "stiff|romanian|\\brdl|straight-leg|straight leg"),
		r(Move.HINGE, "deadlift|rack pull|pull through|dead lift"),
		r(Move.HYPER, "hyperextension|back extension|reverse hyper"),
		r(Move.SUPERMAN, "superman"),
		r(Move.CALF, "calf|calves|heel raise|donkey"),
		r(Move.LEG_PRESS, "leg press|sled press"),
		r(Move.LEG_EXT, "leg extension"),
		r(Move.LUNGE, "lunge|split squat|split jump|scissors jump|step back|lunges"),
		r(Move.STEP_UP, "step-?ups?|step ups"),
		r(Move.JUMP, "jump|bound|\\bhops?\\b|plyo|skip|depth|leap|burpee|tuck jump"),
		r(Move.SQUAT, "squat|wall sit|sit squat"),
		r(Move.SIDE_LYING, "adduct|abduct|clam|side leg|lateral leg|leg lift.*side|side lying"),
		r(Move.SITUP, "sit-?up|v-up|jackknife|toe touch|elbow to knee|tuck crunch"),
		r(Move.REVERSE_CRUNCH, "reverse crunch"),
		r(Move.CRUNCH, "crunch|oblique"),
		r(Move.DEAD_BUG, "dead bug"),
		r(Move.LEG_RAISE, "leg raise|leg lift|flutter|leg pull|scissor kick"),
		r(Move.ROLLOUT, "roll-?out|ab roll|wheel|ab roller|barbell ab"),
		r(Move.TWIST, "twist|russian|windmill|woodchop|wood chop|180|pallof|rotation|side bend|saxon|landmine"),
		r(Move.STRONG_PUSH, "sled|prowler|tire|drag|push car|car push"),
		r(Move.CARRY, "walk|carry|yoke|farmer|stone|log|keg|conan|running|jogging|treadmill|sprint|elliptical|stair|step mill|bicycl|(?<!air )bike|skating"),
		r(Move.THROW, "throw|pass|slam|toss|chest push"),
		r(Move.NECK, "neck"),
	)

	/** The pose of an exercise: by its name, else by its group and force. */
	fun of(e: Exercise): Move {
		val name = e.name.lowercase()
		for (rule in RULES) if ((rule.group == null || e.group == rule.group) && rule.re.containsMatchIn(name)) return rule.pose
		val muscle = e.primary.firstOrNull().orEmpty()
		return when (e.group) {
			Group.CHEST -> if (e.force == "pull") Move.FLY else Move.BENCH_PRESS
			Group.BACK -> when {
				muscle == "lower back" -> Move.HINGE
				e.force == "static" -> Move.SUPERMAN
				else -> Move.BENT_ROW
			}
			Group.SHOULDERS -> if (e.force == "push") Move.PRESS else Move.RAISE
			Group.BICEPS -> Move.CURL
			Group.TRICEPS -> if (e.force == "pull") Move.PUSHDOWN else Move.OVERHEAD_EXT
			Group.FOREARMS -> Move.WRIST
			Group.CORE -> if (e.force == "static") Move.PLANK else Move.CRUNCH
			Group.GLUTES -> Move.BRIDGE
			Group.LEGS -> when (muscle) {
				"hamstrings" -> Move.HINGE
				"calves" -> Move.CALF
				"adductors", "abductors" -> Move.SIDE_LYING
				else -> Move.SQUAT
			}
			null -> Move.STAND
		}
	}

	private val STANDING = setOf(Move.STAND, Move.PRESS, Move.RAISE, Move.FRONT_RAISE, Move.CURL, Move.OVERHEAD_EXT, Move.SHRUG, Move.REAR, Move.CALF, Move.UPRIGHT_ROW, Move.THROW, Move.NECK, Move.CROSSOVER, Move.PUSHDOWN)
	private val BENCHED = setOf(Move.BENCH_PRESS, Move.FLY, Move.PULLOVER, Move.SKULL)
	private val ONE_ARM = Regex("one[- ]arm|single[- ]arm|one arm|1-arm")
	private val ONE_LEG = Regex("one[- ]leg|single[- ]leg|one-legged|single leg|1-leg")
	private val WIDE = Regex("wide")
	private val CLOSE = Regex("close|narrow|diamond|triangle")
	private val BAND = Regex("\\bbands?\\b")
	private val JUMPY = Regex("jump|plyo|explosive|clap|speed|power|dynamic")

	/** The marks of an exercise's art. */
	fun marks(e: Exercise): List<Mark> {
		val pose = of(e)
		val name = e.name.lowercase()
		var f = base(pose)
		val out = ArrayList<Mark>()
		val ground = pose != Move.PULLUP && pose != Move.CHIN_UP && pose != Move.HANG && pose != Move.HANG_RAISE
		if (ground) out += Mark.Stroke(listOf(p(4, 63), p(96, 63)), Tone.GROUND, 1.5f, dashed = true)

		// what changes the pose
		val seated = "seated" in name && pose in STANDING
		val kneeling = "kneeling" in name && pose in STANDING
		if (seated) {
			f = f.map { if (it.y <= 41) it + p(0, 8) else it }.copy(kneeN = p(62, 48), footN = p(64, 63), kneeF = p(60, 49), footF = p(62, 63))
			out += Mark.Box(38f, 49f, 24f, 6f, Tone.PROP)
			out += Mark.Stroke(listOf(p(42, 55), p(42, 63)), Tone.PROP, 3f)
			out += Mark.Stroke(listOf(p(58, 55), p(58, 63)), Tone.PROP, 3f)
		} else if (kneeling) {
			f = f.map { if (it.y <= 41) it + p(0, 14) else it }.copy(kneeN = p(52, 62), footN = p(68, 62), kneeF = p(50, 62), footF = p(66, 62))
		}
		if (pose in BENCHED || pose == Move.CURL && "incline" in name) {
			val angle = when {
				"incline" in name -> if (pose == Move.CURL) -10f else 24f
				"decline" in name -> -14f
				else -> 0f
			}
			if (pose == Move.CURL) {
				f = f.map { if (it.y <= 41) it + p(0, 8) else it }.tilt(angle).copy(kneeN = p(62, 48), footN = p(64, 63), kneeF = p(60, 49), footF = p(62, 63))
				out += Mark.Stroke(listOf(f.hip + p(-6, 8), f.neck + p(-8, -2)), Tone.PROP, 5f)
				out += Mark.Stroke(listOf(f.hip + p(-2, 8), p(f.hip.x - 2, 63f)), Tone.PROP, 3f)
			} else {
				f = f.tilt(angle)
				out += Mark.Stroke(listOf(f.neck + (f.neck - f.hip).let { Pt(it.x * 0.2f, it.y * 0.2f) } + p(0, 6), f.hip + p(14, 6)), Tone.PROP, 6f)
				out += Mark.Stroke(listOf(f.hip + p(-24, 8), p(f.hip.x - 24, 63f)), Tone.PROP, 3f)
				out += Mark.Stroke(listOf(f.hip + p(8, 8), p(f.hip.x + 8, 63f)), Tone.PROP, 3f)
			}
		}
		val oneArm = ONE_ARM.containsMatchIn(name)
		val alternate = "alternat" in name
		if (oneArm) f = f.copy(elbowF = f.neck.lerp(f.hip, 0.45f) + p(-3, 0), handF = f.neck.lerp(f.hip, 0.9f) + p(-4, 0))
		else if (alternate) f = f.copy(elbowF = f.elbowF.lerp(f.neck.lerp(f.hip, 0.45f), 0.6f), handF = f.handF.lerp(f.neck.lerp(f.hip, 0.9f), 0.6f))
		if (WIDE.containsMatchIn(name)) {
			val d = if (f.handN.x <= f.handF.x) -7f else 7f
			f = f.copy(handN = f.handN + p(d, 0), elbowN = f.elbowN + p(d / 2, 0), handF = f.handF + p(-d + if (pose in setOf(Move.PUSHUP, Move.BENCH_PRESS)) 14 else 0, 0), elbowF = f.elbowF + p(-d / 2, 0))
		} else if (CLOSE.containsMatchIn(name) && !oneArm) {
			val mid = f.handN.lerp(f.handF, 0.5f)
			f = f.copy(handN = mid + p(-1, 0), handF = mid + p(1, 0), elbowN = f.elbowN + p(-3, 0), elbowF = f.elbowF + p(3, 0))
			if (Regex("diamond|triangle|close triceps").containsMatchIn(name)) out += Mark.Stroke(listOf(mid + p(-6, 0), mid + p(0, -4), mid + p(6, 0), mid + p(0, 4), mid + p(-6, 0)), Tone.MOTION, 2f)
		}
		if (ONE_LEG.containsMatchIn(name) && pose != Move.PISTOL) {
			f = when {
				pose.lying || pose == Move.HIP_THRUST -> f.copy(kneeF = f.hip + p(12, -10), footF = f.hip + p(24, -20))
				pose == Move.HINGE || pose == Move.HINGE_STRAIGHT -> f.copy(kneeF = f.hip + p(13, 1), footF = f.hip + p(27, -1))
				else -> f.copy(kneeF = f.hip + p(10, 4), footF = f.hip + p(9, 15))
			}
		}
		// a little of each exercise's own: the arms a few degrees apart, so two variants never look the same
		val turn = (Math.floorMod(e.id.hashCode(), 11) - 5).toFloat()
		if (turn != 0f) f = f.copy(elbowN = f.elbowN.rotate(f.neck, turn), handN = f.handN.rotate(f.neck, turn), elbowF = f.elbowF.rotate(f.neck, turn * 0.6f), handF = f.handF.rotate(f.neck, turn * 0.6f))
		val jumpy = pose != Move.JUMP && JUMPY.containsMatchIn(name)
		if (jumpy) f = f.map { it + p(0, -4) }

		// the scene the movement needs
		out += scene(pose, f, name)

		// the figure
		out += Mark.Stroke(listOf(f.neck, f.elbowF, f.handF), Tone.FAR)
		out += Mark.Stroke(listOf(f.hip, f.kneeF, f.footF), Tone.FAR)
		out += Mark.Stroke(listOf(f.neck, f.hip), Tone.FIGURE)
		out += Mark.Stroke(listOf(f.hip, f.kneeN, f.footN), Tone.FIGURE)
		out += Mark.Stroke(listOf(f.neck, f.elbowN, f.handN), Tone.FIGURE)
		out += Mark.Dot(f.head, 6f, Tone.FIGURE)

		// what is in the hands
		out += equipment(e, pose, f, name, oneArm)

		// the motion
		out += motion(pose, f, name, e.force)
		if (jumpy || pose == Move.JUMP) {
			val y = maxOf(f.footN.y, f.footF.y) + 3
			out += Mark.Stroke(listOf(p(f.footN.x - 8, y), p(f.footN.x - 3, y)), Tone.MOTION, 1.6f)
			out += Mark.Stroke(listOf(p(f.footN.x + 3, y + 2), p(f.footN.x + 8, y + 2)), Tone.MOTION, 1.6f)
		}
		if ("arnold" in name || "zottman" in name || "twist" in name && pose != Move.TWIST) out += arc(f.handN + p(6, -6), 5f)
		return out
	}

	private fun arc(c: Pt, r: Float): Mark.Stroke =
		Mark.Stroke((0..8).map { i -> val a = Math.toRadians(200.0 + i * 30.0); Pt(c.x + (r * cos(a)).toFloat(), c.y + (r * sin(a)).toFloat()) }, Tone.MOTION, 1.6f)

	private fun scene(pose: Move, f: Figure, name: String): List<Mark> {
		val out = ArrayList<Mark>()
		fun bar(y: Float, from: Float = 26f, to: Float = 74f) {
			out += Mark.Stroke(listOf(p(from, y), p(to, y)), Tone.PROP, 3f)
		}
		when (pose) {
			Move.PULLUP, Move.CHIN_UP, Move.HANG, Move.HANG_RAISE -> bar(6f)
			Move.PULLDOWN -> {
				out += Mark.Stroke(listOf(p(50, 12), p(50, 1)), Tone.PROP, 1.2f)
				out += Mark.Box(38f, 48f, 24f, 6f, Tone.PROP)
			}
			Move.INVERTED_ROW -> {
				bar(28f, 20f, 48f)
				out += Mark.Stroke(listOf(p(22, 28), p(22, 63)), Tone.PROP, 3f)
			}
			Move.DIP -> for (x in listOf(24f, 76f)) {
				out += Mark.Stroke(listOf(p(x, 30), p(x, 63)), Tone.PROP, 4f)
			}
			Move.BENCH_DIP -> {
				out += Mark.Box(8f, 41f, 26f, 6f, Tone.PROP)
				out += Mark.Stroke(listOf(p(12, 47), p(12, 63)), Tone.PROP, 3f)
			}
			Move.DECLINE_PUSHUP -> out += Mark.Box(74f, 45f, 20f, 18f, Tone.PROP)
			Move.INCLINE_PUSHUP -> out += Mark.Box(14f, 45f, 22f, 18f, Tone.PROP)
			Move.STEP_UP -> out += Mark.Box(56f, 49f, 24f, 14f, Tone.PROP)
			Move.HIP_THRUST -> out += Mark.Box(6f, 44f, 24f, 8f, Tone.PROP)
			Move.PREACHER -> {
				out += Mark.Stroke(listOf(p(56, 40), p(64, 30)), Tone.PROP, 5f)
				out += Mark.Box(40f, 47f, 20f, 5f, Tone.PROP)
			}
			Move.CONCENTRATION, Move.WRIST, Move.LEG_EXT -> {
				out += Mark.Box(38f, 47f, 22f, 6f, Tone.PROP)
				out += Mark.Stroke(listOf(p(42, 53), p(42, 63)), Tone.PROP, 3f)
				if (pose == Move.WRIST && "bench" in name) out += Mark.Box(60f, 44f, 16f, 5f, Tone.PROP)
			}
			Move.SEATED_ROW -> {
				out += Mark.Box(36f, 49f, 22f, 6f, Tone.PROP)
				out += Mark.Stroke(listOf(f.handN, p(96, f.handN.y)), Tone.PROP, 1.2f)
			}
			Move.LEG_CURL -> out += Mark.Box(12f, 59f, 60f, 4f, Tone.PROP)
			Move.LEG_PRESS -> {
				out += Mark.Stroke(listOf(p(16, 40), p(44, 58)), Tone.PROP, 5f)
				out += Mark.Stroke(listOf(p(70, 26), p(80, 50)), Tone.PROP, 4f)
			}
			Move.HYPER -> out += Mark.Box(42f, 48f, 18f, 6f, Tone.PROP)
			Move.HANDSTAND -> out += Mark.Stroke(listOf(p(60, 1), p(60, 63)), Tone.PROP, 2f)
			Move.ROLLOUT -> out += Mark.Dot(p(18, 58), 5f, Tone.PROP)
			Move.STRONG_PUSH -> out += Mark.Box(6f, 24f, 16f, 39f, Tone.PROP)
			Move.LEG_RAISE -> if ("bench" in name) out += Mark.Box(10f, 62f, 44f, 4f, Tone.PROP)
			Move.JUMP -> if ("box" in name) out += Mark.Box(66f, 47f, 22f, 16f, Tone.PROP)
			Move.CALF -> if ("on a dumbbell" in name || "step" in name || "block" in name) out += Mark.Box(44f, 59f, 14f, 4f, Tone.PROP)
			else -> Unit
		}
		return out
	}

	private fun dumbbell(h: Pt, vertical: Boolean): List<Mark> = if (vertical) listOf(
		Mark.Stroke(listOf(h + p(0, -4), h + p(0, 4)), Tone.PROP, 2f),
		Mark.Box(h.x - 3f, h.y - 6f, 6f, 2.5f, Tone.PROP, 1f),
		Mark.Box(h.x - 3f, h.y + 3.5f, 6f, 2.5f, Tone.PROP, 1f),
	) else listOf(
		Mark.Stroke(listOf(h + p(-4, 0), h + p(4, 0)), Tone.PROP, 2f),
		Mark.Box(h.x - 6f, h.y - 3f, 2.5f, 6f, Tone.PROP, 1f),
		Mark.Box(h.x + 3.5f, h.y - 3f, 2.5f, 6f, Tone.PROP, 1f),
	)

	private fun equipment(e: Exercise, pose: Move, f: Figure, name: String, oneArm: Boolean): List<Mark> {
		val out = ArrayList<Mark>()
		val hands = if (oneArm) listOf(f.handN) else listOf(f.handN, f.handF)
		val mid = f.handN.lerp(f.handF, 0.5f)
		when {
			"on a dumbbell" in name -> out += dumbbell(p(50, 61), false)
			e.equipment == "dumbbell" -> hands.forEach { out += dumbbell(it, "hammer" in name) }
			e.equipment == "kettlebells" -> hands.forEach { h ->
				out += Mark.Dot(h + p(0, 5), 4f, Tone.PROP)
				out += Mark.Stroke(listOf(h + p(-2.5f, 2), h, h + p(2.5f, 2)), Tone.PROP, 1.5f)
			}
			e.equipment == "barbell" || e.equipment == "e-z curl bar" -> {
				val at = when (pose) {
					Move.SQUAT, Move.LUNGE, Move.CALF, Move.GOOD_MORNING, Move.STEP_UP -> f.neck + p(0, 1)
					Move.BRIDGE, Move.HIP_THRUST -> f.hip + p(0, -5)
					else -> mid
				}
				val half = maxOf(14f, Math.abs(f.handN.x - f.handF.x) / 2 + 9f)
				out += Mark.Stroke(listOf(at + p(-half, 0), at + p(half, 0)), Tone.PROP, 2.2f)
				out += Mark.Box(at.x - half - 1, at.y - 6, 3f, 12f, Tone.PROP, 1f)
				out += Mark.Box(at.x + half - 2, at.y - 6, 3f, 12f, Tone.PROP, 1f)
				if (e.equipment == "e-z curl bar") out += Mark.Stroke(listOf(at + p(-4, 0), at + p(-2, -2), at + p(2, 2), at + p(4, 0)), Tone.PROP, 2.2f)
			}
			e.equipment == "cable" -> {
				val top = pose in setOf(Move.PUSHDOWN, Move.CROSSOVER, Move.PULLDOWN, Move.OVERHEAD_EXT) || "high" in name
				val low = "low" in name || pose in setOf(Move.CURL, Move.RAISE, Move.FRONT_RAISE, Move.UPRIGHT_ROW, Move.SHRUG)
				for (h in hands) {
					val anchor = when {
						pose == Move.CROSSOVER -> p(if (h.x < 50) 6 else 94, 4)
						pose == Move.PULLDOWN || pose == Move.SEATED_ROW -> null
						top -> p(h.x, 2)
						low -> p(h.x + 6, 62)
						e.force == "push" -> p(4, h.y)
						else -> p(96, h.y)
					}
					if (anchor != null) {
						out += Mark.Stroke(listOf(h, anchor), Tone.PROP, 1.2f)
						out += Mark.Dot(anchor, 2.5f, Tone.PROP)
					}
				}
			}
			e.equipment == "machine" && !pose.legs && pose !in setOf(Move.LEG_CURL, Move.PULLDOWN, Move.SEATED_ROW) -> {
				out += Mark.Box(86f, 10f, 7f, 53f, Tone.PROP)
				out += Mark.Stroke(listOf(f.handN, p(86, f.handN.y.coerceIn(12f, 60f))), Tone.PROP, 2f)
			}
			e.equipment == "machine" && pose.legs -> out += Mark.Box(84f, 14f, 8f, 49f, Tone.PROP)
			e.equipment == "bands" || BAND.containsMatchIn(name) -> {
				val foot = if (pose.lying || pose in setOf(Move.PUSHUP, Move.PLANK)) f.footN else p(f.footN.x, 62f)
				for (h in hands) out += Mark.Stroke(listOf(h, h.lerp(foot, 0.33f) + p(3, 0), h.lerp(foot, 0.66f) + p(-3, 0), foot), Tone.MOTION, 1.5f, dashed = true)
			}
			e.equipment == "medicine ball" -> out += Mark.Dot(mid + p(0, -2), 5.5f, Tone.PROP)
			e.equipment == "exercise ball" -> {
				val c = when {
					pose in setOf(Move.PUSHUP, Move.PLANK, Move.MOUNTAIN, Move.KNEE_PUSHUP) -> p(f.footN.x - 2, 52)
					pose.lying || pose in setOf(Move.CRUNCH, Move.SITUP, Move.HYPER, Move.SUPERMAN) -> f.neck.lerp(f.hip, 0.5f).let { p(it.x, 52) }
					else -> p(f.hip.x - 2, 52)
				}
				out += Mark.Dot(c, 11f, Tone.PROP)
			}
			e.equipment == "foam roll" -> out += Mark.Dot(f.neck.lerp(f.hip, 0.5f).let { p(it.x, 59) }, 4.5f, Tone.PROP)
			"plate" in name -> out += Mark.Dot(mid, 6f, Tone.PROP, fill = false)
			"towel" in name || "rope" in name && pose != Move.PULLUP -> out += Mark.Stroke(listOf(f.handN, mid + p(0, 4), f.handF), Tone.PROP, 2f)
			"chain" in name -> out += Mark.Stroke(listOf(mid + p(-12, 0), mid + p(-12, 12)), Tone.PROP, 2f, dashed = true)
			"sandbag" in name -> out += Mark.Box(mid.x - 7, mid.y - 4, 14f, 8f, Tone.PROP, 3f)
		}
		return out
	}

	/** An arrow where the movement goes: up and away for a push, toward the body for a pull; a hold has none. */
	private fun motion(pose: Move, f: Figure, name: String, force: String): List<Mark> {
		fun arrow(from: Pt, to: Pt): List<Mark> {
			val d = to - from
			val len = Math.hypot(d.x.toDouble(), d.y.toDouble()).toFloat().coerceAtLeast(0.01f)
			val u = Pt(d.x / len, d.y / len)
			val n = Pt(-u.y, u.x)
			val back = to - Pt(u.x * 4, u.y * 4)
			return listOf(
				Mark.Stroke(listOf(from, to), Tone.MOTION, 1.8f),
				Mark.Stroke(listOf(back + Pt(n.x * 3.5f, n.y * 3.5f), to, back - Pt(n.x * 3.5f, n.y * 3.5f)), Tone.MOTION, 1.8f),
			)
		}
		val up = when (pose) {
			Move.PUSHUP, Move.KNEE_PUSHUP, Move.DECLINE_PUSHUP, Move.INCLINE_PUSHUP -> arrow(f.neck.lerp(f.hip, 0.8f) + p(0, -10), f.neck.lerp(f.hip, 0.8f) + p(0, -20))
			Move.PRESS, Move.OVERHEAD_SQUAT -> arrow(p(76, 22), p(76, 8))
			Move.BENCH_PRESS -> arrow(f.handN + p(10, 8), f.handN + p(10, -4))
			Move.PULLUP, Move.CHIN_UP -> arrow(p(76, 36), p(76, 20))
			Move.PULLDOWN -> arrow(p(76, 12), p(76, 26))
			Move.SQUAT, Move.PISTOL, Move.FRONT_RACK -> arrow(p(74, 52), p(74, 36))
			Move.LUNGE -> when {
				"rear" in name || "reverse" in name -> arrow(p(28, 46), p(16, 46))
				"split squat" in name || "bulgarian" in name -> arrow(p(78, 36), p(78, 52))
				else -> arrow(p(64, 26), p(78, 26))
			}
			Move.STEP_UP -> arrow(p(84, 44), p(84, 30))
			Move.CALF -> arrow(p(64, 60), p(64, 50))
			Move.SHRUG -> arrow(p(62, 22), p(62, 12))
			Move.BRIDGE, Move.HIP_THRUST -> arrow(f.hip + p(0, 12), f.hip + p(0, 2)).takeIf { pose == Move.BRIDGE } ?: arrow(f.hip + p(-4, -6), f.hip + p(-4, -16))
			Move.BENT_ROW, Move.INVERTED_ROW -> arrow(f.handN + p(-6, 8), f.handN + p(-6, -4))
			Move.SEATED_ROW -> arrow(p(80, 26), p(68, 26))
			Move.CURL, Move.PREACHER, Move.CONCENTRATION -> listOf(arc(f.handN + p(4, 4), 8f))
			Move.RAISE, Move.REAR -> listOf(Mark.Stroke(listOf(f.handN + p(-4, 14), f.handN + p(2, 6), f.handN + p(2, -4)), Tone.MOTION, 1.6f, dashed = true))
			Move.FLY, Move.CROSSOVER -> listOf(Mark.Stroke(listOf(f.handN, f.handN.lerp(f.handF, 0.5f) + p(0, -14), f.handF), Tone.MOTION, 1.6f, dashed = true))
			Move.HINGE, Move.HINGE_STRAIGHT, Move.GOOD_MORNING -> arrow(p(74, 34), p(74, 20))
			Move.CRUNCH, Move.SITUP -> listOf(arc(f.neck + p(4, -10), 7f))
			Move.LEG_RAISE, Move.HANG_RAISE, Move.REVERSE_CRUNCH -> listOf(arc(f.footN + p(-8, 10), 9f))
			Move.KICKBACK, Move.QUAD -> arrow(f.handN + p(-2, -8), f.handN + p(10, -8)).takeIf { pose == Move.KICKBACK } ?: arrow(f.footF + p(-12, 10), f.footF + p(-4, 2))
			Move.OVERHEAD_EXT, Move.SKULL, Move.PUSHDOWN -> arrow(f.handN + p(8, 6), f.handN + p(8, -6)).takeIf { pose != Move.PUSHDOWN } ?: arrow(f.handN + p(8, -10), f.handN + p(8, 2))
			Move.DIP, Move.BENCH_DIP -> arrow(p(84, 50), p(84, 36))
			Move.LEG_EXT, Move.LEG_CURL, Move.LEG_PRESS -> listOf(arc(f.footN + p(4, -4), 7f))
			Move.SWING, Move.THROW -> listOf(Mark.Stroke(listOf(p(54, 56), p(70, 44), f.handN + p(2, -2)), Tone.MOTION, 1.6f, dashed = true))
			Move.TWIST -> listOf(arc(f.handN + p(-6, -4), 9f))
			Move.SIDE_LYING -> listOf(arc(f.footF + p(2, 8), 7f))
			Move.HYPER, Move.SUPERMAN -> arrow(f.head + p(0, 2), f.head + p(-4, -10))
			Move.WRIST -> listOf(arc(f.handN + p(4, -2), 5f))
			Move.CARRY -> arrow(p(70, 30), p(86, 30))
			Move.STRONG_PUSH -> arrow(p(30, 50), p(14, 50))
			Move.HANDSTAND -> arrow(p(70, 50), p(70, 36))
			Move.GHR -> listOf(arc(f.head + p(2, 6), 9f))
			Move.ROLLOUT -> arrow(p(30, 36), p(14, 36))
			Move.UPRIGHT_ROW -> arrow(p(72, 40), p(72, 26))
			Move.FRONT_RAISE -> listOf(arc(f.handN + p(-4, 10), 9f))
			Move.MOUNTAIN -> arrow(f.kneeN + p(10, 10), f.kneeN + p(-2, 10))
			Move.GETUP -> arrow(p(80, 50), p(80, 30))
			Move.DEAD_BUG -> listOf(Mark.Stroke(listOf(f.footF, f.footF + p(-6, -12)), Tone.MOTION, 1.6f, dashed = true))
			Move.PULLOVER -> listOf(arc(f.handN + p(8, 0), 9f))
			Move.NECK -> listOf(arc(f.head + p(0, 0), 10f))
			Move.JUMP -> arrow(p(76, 50), p(76, 34))
			Move.HANG, Move.PLANK, Move.SIDE_PLANK, Move.STAND -> emptyList()
		}
		return if (force == "static" && pose !in setOf(Move.PLANK, Move.SIDE_PLANK, Move.HANG)) listOf(
			Mark.Stroke(listOf(p(82, 14), p(92, 14)), Tone.MOTION, 1.8f), Mark.Stroke(listOf(p(82, 19), p(92, 19)), Tone.MOTION, 1.8f),
		) else up
	}

	/** A text of the marks, to tell two arts apart. */
	fun signature(e: Exercise): String = marks(e).joinToString(";") { m ->
		when (m) {
			is Mark.Stroke -> "s" + m.points.joinToString(",") { "${Math.round(it.x)}/${Math.round(it.y)}" } + m.tone + m.dashed
			is Mark.Dot -> "d${Math.round(m.c.x)}/${Math.round(m.c.y)}/${m.r}${m.tone}"
			is Mark.Box -> "b${Math.round(m.x)}/${Math.round(m.y)}/${m.w}/${m.h}"
		}
	}
}
