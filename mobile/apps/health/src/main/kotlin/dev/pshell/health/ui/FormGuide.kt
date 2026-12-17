package dev.pshell.health.ui

import dev.pshell.lib.ui.tr
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.health.App
import dev.pshell.health.train.Exercise
import dev.pshell.health.train.Form
import dev.pshell.health.train.FormGuide
import dev.pshell.health.train.FormPattern
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Segmented
import dev.pshell.lib.ui.Theme

// ── the figure ─────────────────────────────────────────────────────────────

/** the joints of the side-view figure; the second arm and leg are drawn behind; Mid bends the spine (default: straight) */
internal enum class J { Head, Shoulder, Elbow, Hand, Elbow2, Hand2, Hip, Knee, Ankle, Toe, Knee2, Ankle2, Toe2, Mid }

internal typealias Pose = Map<J, Offset>

internal fun o(x: Number, y: Number) = Offset(x.toFloat(), y.toFloat())

/** standing, facing right, in a 100 × 100 box; the floor at 92 */
private val STAND: Pose = mapOf(
	J.Head to o(50, 13), J.Shoulder to o(50, 25), J.Elbow to o(51, 39), J.Hand to o(52, 52),
	J.Hip to o(50, 53), J.Knee to o(51, 72), J.Ankle to o(50, 91), J.Toe to o(58, 92),
)

private fun pose(base: Pose = STAND, vararg joints: Pair<J, Offset>): Pose = base + joints

private fun Pose.shift(dx: Float, dy: Float, keep: Set<J> = emptySet()): Pose = mapValues { (j, p) -> if (j in keep) p else p + Offset(dx, dy) }

private val LYING: Pose = mapOf(
	J.Head to o(14, 84), J.Shoulder to o(24, 87), J.Elbow to o(32, 90), J.Hand to o(40, 90),
	J.Hip to o(50, 88), J.Knee to o(63, 73), J.Ankle to o(73, 90), J.Toe to o(80, 91),
)

private val BENCHED: Pose = mapOf(
	J.Head to o(16, 63), J.Shoulder to o(27, 66), J.Elbow to o(27, 52), J.Hand to o(27, 38),
	J.Hip to o(54, 67), J.Knee to o(70, 68), J.Ankle to o(74, 91), J.Toe to o(81, 92),
)

private val BENT: Pose = mapOf(
	J.Head to o(77, 37), J.Shoulder to o(68, 42), J.Elbow to o(68, 56), J.Hand to o(68, 69),
	J.Hip to o(42, 52), J.Knee to o(48, 72), J.Ankle to o(50, 91), J.Toe to o(58, 92),
)

/** on all fours, facing right */
private val QUAD: Pose = mapOf(
	J.Head to o(79, 62), J.Shoulder to o(68, 66), J.Elbow to o(68, 79), J.Hand to o(68, 91),
	J.Hip to o(40, 70), J.Knee to o(40, 89), J.Ankle to o(21, 90), J.Toe to o(17, 92),
)

/** half-kneeling, front (near) foot planted, back knee down */
private val KNEEL: Pose = mapOf(
	J.Head to o(48, 30), J.Shoulder to o(48, 42), J.Elbow to o(50, 56), J.Hand to o(58, 66),
	J.Hip to o(48, 70), J.Knee to o(66, 74), J.Ankle to o(66, 91), J.Toe to o(74, 92),
	J.Knee2 to o(43, 89), J.Ankle2 to o(24, 90), J.Toe2 to o(20, 92),
)

/** face down, arms forward beside the head */
private val PRONE: Pose = mapOf(
	J.Head to o(84, 85), J.Shoulder to o(72, 88), J.Elbow to o(84, 90), J.Hand to o(96, 91),
	J.Hip to o(44, 89), J.Knee to o(25, 90), J.Ankle to o(6, 91), J.Toe to o(2, 92),
)

internal enum class Prop { None, Bench, Bar, Bars, WallBehind, WallAhead, Roller }

/** a figure: start pose, the far end of the move, what is around (a prop, lines x1 y1 x2 y2 width), facing the viewer or not */
internal class Fig(val a: Pose, val b: Pose, val prop: Prop = Prop.None, val lines: List<FloatArray> = emptyList(), val front: Boolean = false) {
	fun reversed() = Fig(b, a, prop, lines, front)
}

/** the patterns that share a figure (true: played backwards) */
private val SHARED = mapOf(
	FormPattern.SeatedLegCurl to ("LegExtension" to true),
	FormPattern.HipAdduction to ("HipMachine" to true),
	FormPattern.StandingAbduction to ("HipSideStanding" to false),
	FormPattern.StandingAdduction to ("HipSideStanding" to true),
	FormPattern.Throw to ("Slam" to true),
	FormPattern.StraightArmPulldown to ("FrontRaise" to true),
	FormPattern.Pallof to ("ChestPass" to false),
	FormPattern.Vacuum to ("StandTall" to false),
	FormPattern.StandingPelvicTilt to ("StandTall" to false),
)

internal fun figure(p: FormPattern): Fig {
	SHARED[p]?.let { (name, back) -> FIGURES.getValue(name).let { return if (back) it.reversed() else it } }
	FIGURES[p.name]?.let { return it }
	val (a, b, prop) = poses(p)
	return Fig(a, b, prop)
}

/** the two poses of a pattern (start, the far end of the move) and what is drawn around them */
private fun poses(p: FormPattern): Triple<Pose, Pose, Prop> = when (p) {
	FormPattern.Squat -> Triple(
		pose(STAND, J.Elbow to o(60, 31), J.Hand to o(71, 31)),
		mapOf(J.Head to o(56, 29), J.Shoulder to o(52, 39), J.Elbow to o(64, 41), J.Hand to o(75, 41), J.Hip to o(37, 64), J.Knee to o(62, 68), J.Ankle to o(50, 91), J.Toe to o(58, 92)),
		Prop.None,
	)
	FormPattern.Hinge, FormPattern.Stretch -> Triple(
		pose(STAND, J.Elbow to o(53, 39), J.Hand to o(55, 52)),
		mapOf(J.Head to o(79, 38), J.Shoulder to o(70, 41), J.Elbow to o(70, 54), J.Hand to o(70, 67), J.Hip to o(42, 52), J.Knee to o(48, 72), J.Ankle to o(50, 91), J.Toe to o(58, 92)),
		Prop.None,
	)
	FormPattern.Lunge -> Triple(
		pose(STAND, J.Knee2 to o(49, 72), J.Ankle2 to o(48, 91), J.Toe2 to o(56, 92)),
		mapOf(
			J.Head to o(50, 27), J.Shoulder to o(50, 39), J.Elbow to o(51, 53), J.Hand to o(52, 66), J.Hip to o(50, 67),
			J.Knee to o(66, 70), J.Ankle to o(66, 91), J.Toe to o(74, 92), J.Knee2 to o(40, 88), J.Ankle2 to o(26, 89), J.Toe2 to o(31, 92),
		),
		Prop.None,
	)
	FormPattern.Bridge -> Triple(LYING, pose(LYING, J.Hip to o(47, 71), J.Knee to o(64, 70)), Prop.None)
	FormPattern.PushUp -> Triple(
		mapOf(J.Head to o(81, 61), J.Shoulder to o(71, 66), J.Elbow to o(71, 79), J.Hand to o(71, 92), J.Hip to o(44, 74), J.Knee to o(29, 82), J.Ankle to o(14, 90), J.Toe to o(12, 92)),
		mapOf(J.Head to o(82, 80), J.Shoulder to o(71, 84), J.Elbow to o(61, 82), J.Hand to o(71, 92), J.Hip to o(44, 86), J.Knee to o(29, 88), J.Ankle to o(14, 90), J.Toe to o(12, 92)),
		Prop.None,
	)
	FormPattern.Bench -> Triple(BENCHED, pose(BENCHED, J.Elbow to o(19, 73), J.Hand to o(27, 58)), Prop.Bench)
	FormPattern.Fly -> Triple(BENCHED, pose(BENCHED, J.Elbow to o(14, 61), J.Hand to o(7, 72)), Prop.Bench)
	FormPattern.Overhead -> Triple(pose(STAND, J.Elbow to o(58, 36), J.Hand to o(56, 24)), pose(STAND, J.Elbow to o(53, 12), J.Hand to o(52, 1)), Prop.None)
	FormPattern.Dip -> Triple(
		mapOf(J.Head to o(52, 19), J.Shoulder to o(50, 30), J.Elbow to o(48, 44), J.Hand to o(47, 57), J.Hip to o(51, 58), J.Knee to o(56, 74), J.Ankle to o(49, 84), J.Toe to o(52, 89)),
		mapOf(J.Head to o(55, 33), J.Shoulder to o(51, 44), J.Elbow to o(37, 47), J.Hand to o(47, 57), J.Hip to o(51, 71), J.Knee to o(56, 86), J.Ankle to o(49, 92), J.Toe to o(52, 96)),
		Prop.Bars,
	)
	FormPattern.Row -> Triple(BENT, pose(BENT, J.Elbow to o(57, 41), J.Hand to o(63, 55)), Prop.None)
	FormPattern.PullUp -> Triple(
		mapOf(J.Head to o(54, 22), J.Shoulder to o(50, 31), J.Elbow to o(50, 18), J.Hand to o(50, 6), J.Hip to o(50, 58), J.Knee to o(47, 75), J.Ankle to o(40, 86), J.Toe to o(44, 92)),
		mapOf(J.Head to o(55, 5), J.Shoulder to o(50, 16), J.Elbow to o(38, 18), J.Hand to o(50, 6), J.Hip to o(50, 43), J.Knee to o(47, 60), J.Ankle to o(40, 71), J.Toe to o(44, 77)),
		Prop.Bar,
	)
	FormPattern.Curl -> Triple(pose(STAND, J.Elbow to o(50, 39), J.Hand to o(54, 53)), pose(STAND, J.Elbow to o(50, 39), J.Hand to o(60, 28)), Prop.None)
	FormPattern.Extension -> Triple(pose(STAND, J.Elbow to o(54, 9), J.Hand to o(44, 21)), pose(STAND, J.Elbow to o(54, 9), J.Hand to o(55, -2)), Prop.None)
	FormPattern.Crunch -> Triple(
		pose(LYING, J.Elbow to o(17, 79), J.Hand to o(12, 83)),
		pose(LYING, J.Head to o(27, 70), J.Shoulder to o(33, 78), J.Elbow to o(27, 69), J.Hand to o(22, 72)),
		Prop.None,
	)
	FormPattern.LegRaise -> Triple(
		pose(LYING, J.Hip to o(50, 88), J.Knee to o(68, 88), J.Ankle to o(86, 88), J.Toe to o(89, 84)),
		pose(LYING, J.Hip to o(50, 88), J.Knee to o(59, 72), J.Ankle to o(66, 56), J.Toe to o(71, 54)),
		Prop.None,
	)
	FormPattern.Plank -> {
		val plank = mapOf(J.Head to o(82, 70), J.Shoulder to o(72, 75), J.Elbow to o(72, 91), J.Hand to o(84, 91), J.Hip to o(46, 77), J.Knee to o(30, 82), J.Ankle to o(14, 88), J.Toe to o(12, 92))
		Triple(plank, plank.shift(0f, -1.2f, setOf(J.Elbow, J.Hand, J.Toe)), Prop.None)
	}
	FormPattern.Calf -> Triple(STAND, STAND.shift(0f, -6f, setOf(J.Toe)), Prop.None)
	FormPattern.Carry -> Triple(
		pose(STAND, J.Knee to o(55, 72), J.Ankle to o(59, 91), J.Toe to o(67, 92), J.Knee2 to o(46, 72), J.Ankle2 to o(41, 90), J.Toe2 to o(47, 92)),
		pose(STAND, J.Knee to o(46, 72), J.Ankle to o(41, 90), J.Toe to o(47, 92), J.Knee2 to o(55, 72), J.Ankle2 to o(59, 91), J.Toe2 to o(67, 92)),
		Prop.None,
	)
	FormPattern.Swing -> Triple(
		pose(BENT, J.Elbow to o(60, 56), J.Hand to o(52, 68)),
		pose(STAND, J.Elbow to o(62, 32), J.Hand to o(74, 30)),
		Prop.None,
	)
	FormPattern.ChinTuck -> Triple(pose(STAND, J.Head to o(54, 14)), STAND, Prop.None)
	FormPattern.HeadLift -> Triple(LYING, pose(LYING, J.Head to o(18, 79)), Prop.None)
	FormPattern.WallSlide -> {
		val wall = mapOf(J.Head to o(43, 13), J.Shoulder to o(42, 25), J.Hip to o(41, 53), J.Knee to o(42, 72), J.Ankle to o(42, 91), J.Toe to o(50, 92))
		Triple(pose(wall, J.Elbow to o(42, 26), J.Hand to o(43, 12)), pose(wall, J.Elbow to o(42, 11), J.Hand to o(43, -2)), Prop.WallBehind)
	}
	FormPattern.PelvicTilt -> Triple(pose(LYING, J.Mid to o(37, 84)), pose(LYING, J.Mid to o(37, 88.5)), Prop.None)
	FormPattern.DeadBug -> {
		val bug = pose(LYING, J.Elbow to o(25, 77), J.Hand to o(26, 64), J.Knee to o(51, 69), J.Ankle to o(70, 70), J.Toe to o(73, 66))
		Triple(
			bug,
			pose(bug, J.Elbow2 to o(11, 80), J.Hand2 to o(1, 83), J.Knee to o(68, 83), J.Ankle to o(86, 87), J.Toe to o(89, 83), J.Knee2 to o(51, 69), J.Ankle2 to o(70, 70), J.Toe2 to o(73, 66)),
			Prop.None,
		)
	}
	FormPattern.BirdDog -> Triple(
		QUAD,
		pose(QUAD, J.Elbow2 to o(82, 64), J.Hand2 to o(95, 62), J.Knee to o(21, 70), J.Ankle to o(2, 70), J.Toe to o(1, 74), J.Knee2 to o(40, 89), J.Ankle2 to o(21, 90), J.Toe2 to o(17, 92)),
		Prop.None,
	)
	FormPattern.CatCow -> Triple(
		pose(QUAD, J.Mid to o(54, 60), J.Head to o(75, 72)),
		pose(QUAD, J.Mid to o(54, 73), J.Head to o(79, 57)),
		Prop.None,
	)
	FormPattern.HipFlexor -> Triple(
		KNEEL,
		pose(KNEEL, J.Hip to o(51, 70), J.Shoulder to o(51, 42), J.Head to o(51, 30), J.Elbow to o(53, 56), J.Hand to o(60, 67), J.Knee to o(68, 75)),
		Prop.None,
	)
	FormPattern.Couch -> {
		val couch = pose(
			KNEEL, J.Hip to o(46, 72), J.Shoulder to o(47, 44), J.Head to o(48, 32), J.Elbow to o(55, 58), J.Hand to o(62, 72),
			J.Knee to o(63, 74), J.Ankle to o(64, 91), J.Toe to o(72, 92), J.Knee2 to o(40, 89), J.Ankle2 to o(40, 70), J.Toe2 to o(40, 62),
		)
		Triple(couch, pose(couch, J.Hip to o(48, 71), J.Shoulder to o(50, 43), J.Head to o(51, 31), J.Elbow to o(57, 58), J.Hand to o(63, 72)), Prop.WallBehind)
	}
	FormPattern.ChildPose -> {
		val child = mapOf(
			J.Head to o(76, 86), J.Shoulder to o(66, 84), J.Elbow to o(78, 90), J.Hand to o(91, 91), J.Mid to o(53, 79),
			J.Hip to o(40, 82), J.Knee to o(58, 89), J.Ankle to o(38, 90), J.Toe to o(34, 92),
		)
		Triple(child, pose(child, J.Mid to o(53, 77), J.Hip to o(40, 81)), Prop.None)
	}
	FormPattern.Doorway -> Triple(
		mapOf(
			J.Head to o(60, 13), J.Shoulder to o(60, 25), J.Elbow to o(73, 26), J.Hand to o(82, 13), J.Elbow2 to o(60, 39), J.Hand2 to o(61, 52),
			J.Hip to o(58, 53), J.Knee to o(63, 72), J.Ankle to o(66, 91), J.Toe to o(74, 92), J.Knee2 to o(54, 72), J.Ankle2 to o(52, 91), J.Toe2 to o(60, 92),
		),
		mapOf(
			J.Head to o(65, 14), J.Shoulder to o(63, 26), J.Elbow to o(73, 27), J.Hand to o(82, 13), J.Elbow2 to o(63, 40), J.Hand2 to o(64, 53),
			J.Hip to o(59, 53), J.Knee to o(64, 72), J.Ankle to o(66, 91), J.Toe to o(74, 92), J.Knee2 to o(54, 72), J.Ankle2 to o(52, 91), J.Toe2 to o(60, 92),
		),
		Prop.WallAhead,
	)
	FormPattern.BicepsWall -> {
		val body = mapOf(
			J.Head to o(60, 13), J.Shoulder to o(60, 25), J.Elbow to o(48, 31), J.Hand to o(37, 37), J.Elbow2 to o(61, 39), J.Hand2 to o(62, 52),
			J.Hip to o(60, 53), J.Knee to o(61, 72), J.Ankle to o(60, 91), J.Toe to o(68, 92),
		)
		Triple(body, pose(body, J.Head to o(63, 13), J.Shoulder to o(62, 25), J.Elbow to o(49, 31), J.Hip to o(61, 53), J.Elbow2 to o(63, 39), J.Hand2 to o(64, 52)), Prop.WallBehind)
	}
	FormPattern.QuadStretch -> Triple(
		pose(STAND, J.Elbow to o(47, 40), J.Hand to o(42, 56), J.Knee to o(51, 72), J.Ankle to o(42, 56), J.Toe to o(38, 62), J.Knee2 to o(51, 72), J.Ankle2 to o(50, 91), J.Toe2 to o(58, 92)),
		pose(STAND, J.Elbow to o(46, 41), J.Hand to o(41, 57), J.Knee to o(49, 73), J.Ankle to o(41, 57), J.Toe to o(37, 63), J.Knee2 to o(51, 72), J.Ankle2 to o(50, 91), J.Toe2 to o(58, 92)),
		Prop.None,
	)
	FormPattern.SeatedHamstring -> {
		val legs = mapOf(J.Hip to o(30, 88), J.Knee to o(49, 89), J.Ankle to o(68, 90), J.Toe to o(70, 83))
		Triple(
			legs + mapOf(J.Shoulder to o(45, 66), J.Head to o(52, 56), J.Elbow to o(55, 74), J.Hand to o(64, 83)),
			legs + mapOf(J.Shoulder to o(49, 69), J.Head to o(57, 60), J.Elbow to o(59, 77), J.Hand to o(68, 85)),
			Prop.None,
		)
	}
	FormPattern.Pigeon -> {
		val legs = mapOf(
			J.Hip to o(42, 82), J.Knee to o(60, 88), J.Ankle to o(44, 90), J.Toe to o(40, 91),
			J.Knee2 to o(24, 89), J.Ankle2 to o(5, 91), J.Toe2 to o(1, 92),
		)
		Triple(
			legs + mapOf(J.Shoulder to o(64, 66), J.Head to o(73, 59), J.Elbow to o(70, 78), J.Hand to o(76, 90)),
			legs + mapOf(J.Shoulder to o(67, 70), J.Head to o(77, 64), J.Elbow to o(74, 81), J.Hand to o(80, 91)),
			Prop.None,
		)
	}
	FormPattern.WallCalf -> {
		val lean = mapOf(
			J.Head to o(68, 21), J.Shoulder to o(62, 32), J.Elbow to o(72, 38), J.Hand to o(82, 34),
			J.Hip to o(48, 56), J.Knee to o(60, 71), J.Ankle to o(58, 91), J.Toe to o(66, 92),
			J.Knee2 to o(38, 73), J.Ankle2 to o(29, 90), J.Toe2 to o(37, 92),
		)
		Triple(lean, pose(lean, J.Head to o(70, 22), J.Shoulder to o(64, 33), J.Elbow to o(73, 38), J.Hip to o(50, 57), J.Knee2 to o(39, 74)), Prop.WallAhead)
	}
	FormPattern.OverheadArm -> Triple(
		pose(STAND, J.Elbow to o(52, 11), J.Hand to o(42, 20), J.Elbow2 to o(59, 17), J.Hand2 to o(53, 10)),
		pose(STAND, J.Elbow to o(51, 9), J.Hand to o(41, 21), J.Elbow2 to o(58, 16), J.Hand2 to o(52, 8)),
		Prop.None,
	)
	FormPattern.CrossBody -> Triple(
		pose(STAND, J.Elbow to o(58, 29), J.Hand to o(48, 28), J.Elbow2 to o(56, 38), J.Hand2 to o(59, 29)),
		pose(STAND, J.Elbow to o(57, 29), J.Hand to o(45, 28), J.Elbow2 to o(55, 38), J.Hand2 to o(58, 29)),
		Prop.None,
	)
	FormPattern.NeckTilt -> Triple(
		pose(STAND, J.Elbow to o(60, 15), J.Hand to o(52, 6), J.Elbow2 to o(50, 39), J.Hand2 to o(51, 53)),
		pose(STAND, J.Head to o(53, 16), J.Elbow to o(61, 17), J.Hand to o(54, 9), J.Elbow2 to o(50, 39), J.Hand2 to o(51, 54)),
		Prop.None,
	)
	FormPattern.LegSwing -> Triple(
		pose(STAND, J.Knee to o(65, 65), J.Ankle to o(80, 77), J.Toe to o(85, 71), J.Knee2 to o(51, 72), J.Ankle2 to o(50, 91), J.Toe2 to o(58, 92)),
		pose(STAND, J.Knee to o(41, 70), J.Ankle to o(32, 87), J.Toe to o(37, 91), J.Knee2 to o(51, 72), J.Ankle2 to o(50, 91), J.Toe2 to o(58, 92)),
		Prop.None,
	)
	FormPattern.ArmCircle -> Triple(pose(STAND, J.Elbow to o(64, 26), J.Hand to o(77, 25)), pose(STAND, J.Elbow to o(51, 11), J.Hand to o(52, -2)), Prop.None)
	FormPattern.ProneYTW -> Triple(PRONE, pose(PRONE, J.Elbow to o(84, 84), J.Hand to o(96, 79)), Prop.None)
	FormPattern.Twist -> Triple(
		pose(LYING, J.Knee to o(63, 79), J.Ankle to o(74, 90)),
		pose(LYING, J.Knee to o(63, 84), J.Ankle to o(75, 91)),
		Prop.None,
	)
	FormPattern.Thoracic -> {
		val roll = pose(LYING, J.Head to o(13, 77), J.Shoulder to o(23, 80), J.Mid to o(37, 79), J.Elbow to o(20, 70), J.Hand to o(14, 76))
		Triple(roll, pose(roll, J.Head to o(13, 86), J.Shoulder to o(24, 85), J.Elbow to o(20, 76), J.Hand to o(13, 83)), Prop.Roller)
	}
	FormPattern.Jump -> Triple(
		mapOf(J.Head to o(55, 30), J.Shoulder to o(52, 40), J.Elbow to o(44, 50), J.Hand to o(36, 56), J.Hip to o(40, 63), J.Knee to o(60, 68), J.Ankle to o(50, 91), J.Toe to o(58, 92)),
		pose(STAND, J.Elbow to o(54, 14), J.Hand to o(56, 2)).shift(0f, -6f),
		Prop.None,
	)
	// the others are in FIGURES (FormFigures.kt)
	else -> Triple(STAND, STAND, Prop.None)
}

/** the order of a pattern's move: does it lower (eccentric) first? */
private fun lowersFirst(p: FormPattern) = p in setOf(
	FormPattern.Squat, FormPattern.Hinge, FormPattern.Lunge, FormPattern.PushUp, FormPattern.Bench, FormPattern.Dip, FormPattern.Fly, FormPattern.Stretch,
	FormPattern.GoodMorning, FormPattern.Skull, FormPattern.Nordic, FormPattern.BenchDip, FormPattern.Handstand,
)

/**
 * The looping figure doing the move: from the start pose to the far end and
 * back, in the guide's tempo, a short rest between reps. A weight is drawn
 * in the hand when the exercise uses one.
 */
@Composable
fun FormFigure(guide: FormGuide, equipment: String, modifier: Modifier = Modifier, color: Color = Theme.colors.primary) {
	val fig = remember(guide.pattern) { figure(guide.pattern) }
	val a = fig.a
	val b = fig.b
	val prop = fig.prop
	val tempo = guide.tempo
	val hold = tempo.down == 0 && tempo.up == 0
	val first = (if (hold) 1.5f else (if (lowersFirst(guide.pattern)) tempo.down else tempo.up).coerceAtLeast(1).toFloat())
	val second = (if (hold) 1.5f else (if (lowersFirst(guide.pattern)) tempo.up else tempo.down).coerceAtLeast(1).toFloat())
	val pause = if (hold) 0f else (tempo.hold.coerceAtMost(2)).toFloat()
	val total = first + pause + second + if (hold) 0f else 0.6f
	val transition = rememberInfiniteTransition(label = "form")
	val clock by transition.animateFloat(0f, total, infiniteRepeatable(tween((total * 1000).toInt(), easing = LinearEasing), RepeatMode.Restart), label = "clock")
	val t = when {
		clock < first -> ease(clock / first)
		clock < first + pause -> 1f
		clock < first + pause + second -> 1f - ease((clock - first - pause) / second)
		else -> 0f
	}
	val line = Theme.colors.fg
	val faint = Theme.colors.faint
	val weight = equipment in setOf("dumbbell", "barbell", "kettlebells", "e-z curl bar", "medicine ball")
	Canvas(modifier.aspectRatio(1f)) {
		val s = size.minDimension / 100f
		fun at(pose: Pose, j: J): Offset? = pose[j] ?: if (j == J.Mid) pose[J.Shoulder]?.let { sh -> pose[J.Hip]?.let { hip -> (sh + hip) / 2f } } else pose[back(j)]
		fun p(j: J): Offset {
			val from = at(a, j) ?: Offset.Zero
			val to = at(b, j) ?: from
			return lerp(from, to, t) * s
		}
		// what is around
		drawLine(faint, Offset(4 * s, 93.5f * s), Offset(96 * s, 93.5f * s), 1.5f * s, StrokeCap.Round)
		when (prop) {
			Prop.Bench -> {
				drawLine(faint, Offset(10 * s, 71 * s), Offset(60 * s, 71 * s), 4f * s, StrokeCap.Round)
				drawLine(faint, Offset(20 * s, 71 * s), Offset(20 * s, 92 * s), 2f * s)
				drawLine(faint, Offset(52 * s, 71 * s), Offset(52 * s, 92 * s), 2f * s)
			}
			Prop.Bar -> drawLine(faint, Offset(22 * s, 6 * s), Offset(78 * s, 6 * s), 2.6f * s, StrokeCap.Round)
			Prop.Bars -> drawLine(faint, Offset(30 * s, 58 * s), Offset(66 * s, 58 * s), 2.6f * s, StrokeCap.Round)
			Prop.WallBehind -> drawLine(faint, Offset(36 * s, 2 * s), Offset(36 * s, 92 * s), 2.6f * s, StrokeCap.Round)
			Prop.WallAhead -> drawLine(faint, Offset(85 * s, 2 * s), Offset(85 * s, 92 * s), 2.6f * s, StrokeCap.Round)
			Prop.Roller -> drawCircle(faint, 5f * s, Offset(37 * s, 87 * s))
			Prop.None -> Unit
		}
		for (l in fig.lines) drawLine(faint, Offset(l[0] * s, l[1] * s), Offset(l[2] * s, l[3] * s), l[4] * s, StrokeCap.Round)
		val w = 5.2f * s
		// facing the viewer: shoulders and hips get their width, both sides drawn full
		val front = fig.front
		val shoulders = if (front) Offset(7f * s, 0f) else Offset.Zero
		val hips = if (front) Offset(5f * s, 0f) else Offset.Zero
		// the limbs behind, then the body, then the limbs in front
		limb(if (front) line else lerpColor(line, 0.45f), w, p(J.Hip) - hips, p(J.Knee2), p(J.Ankle2), p(J.Toe2))
		limb(if (front) color else lerpColor(line, 0.45f), w, p(J.Shoulder) - shoulders, p(J.Elbow2), p(J.Hand2))
		drawLine(line, p(J.Shoulder), p(J.Mid), w * 1.25f, StrokeCap.Round)
		drawLine(line, p(J.Mid), p(J.Hip), w * 1.25f, StrokeCap.Round)
		if (front) {
			drawLine(line, p(J.Shoulder) - shoulders, p(J.Shoulder) + shoulders, w * 1.25f, StrokeCap.Round)
			drawLine(line, p(J.Hip) - hips, p(J.Hip) + hips, w * 1.25f, StrokeCap.Round)
		}
		drawCircle(line, 7.2f * s, p(J.Head))
		limb(line, w, p(J.Hip) + hips, p(J.Knee), p(J.Ankle), p(J.Toe))
		limb(color, w, p(J.Shoulder) + shoulders, p(J.Elbow), p(J.Hand))
		if (weight) for (j in if (front) listOf(J.Hand, J.Hand2) else listOf(J.Hand)) {
			val hand = p(j)
			drawRoundRect(color, hand - Offset(5f * s, 2.4f * s), Size(10f * s, 4.8f * s), androidx.compose.ui.geometry.CornerRadius(2f * s))
		}
	}
}

private fun back(j: J): J = when (j) {
	J.Elbow2 -> J.Elbow
	J.Hand2 -> J.Hand
	J.Knee2 -> J.Knee
	J.Ankle2 -> J.Ankle
	J.Toe2 -> J.Toe
	else -> j
}

private fun ease(x: Float): Float {
	val c = x.coerceIn(0f, 1f)
	return c * c * (3 - 2 * c)
}

private fun lerpColor(c: Color, alpha: Float) = c.copy(alpha = c.alpha * alpha)

private fun DrawScope.limb(color: Color, width: Float, a: Offset, b: Offset, c: Offset, d: Offset? = null) {
	val points = listOfNotNull(a, b, c, d)
	for (i in 0 until points.size - 1) drawLine(color, points[i], points[i + 1], width, StrokeCap.Round)
}

// ── in the workout ─────────────────────────────────────────────────────────

/** the guide of a library exercise, or null for one the library does not know */
fun guideOf(app: App, id: String): Pair<Exercise, FormGuide>? = app.repo.train.library[id]?.let { it to Form.guide(it) }

private fun muscleLine(guide: FormGuide): String = guide.primary.joinToString(", ") { tr(it.replaceFirstChar(Char::uppercase)) }

/** Workout: the collapsed Form card – the looping figure, the main cue, the muscle, the tempo; tap for the sheet. */
@Composable
fun FormCard(app: App, id: String, onOpen: () -> Unit, modifier: Modifier = Modifier) {
	val (exercise, guide) = remember(id) { guideOf(app, id) } ?: return
	Row(
		modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Theme.colors.surface).clickable(onClick = onOpen).padding(10.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
	) {
		Box(Modifier.size(92.dp).clip(RoundedCornerShape(20.dp)).background(Theme.colors.surface2).padding(6.dp)) {
			FormFigure(guide, exercise.equipment, Modifier.fillMaxWidth())
		}
		Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
			dev.pshell.lib.ui.Label(tr("Form"), icon = "human_handsup", color = Theme.colors.primary)
			Text(guide.cue, color = Theme.colors.fg, style = Theme.text(15f, 650), maxLines = 2, overflow = TextOverflow.Ellipsis)
			Text(listOf(muscleLine(guide), (if (guide.tempo.down == 0 && guide.tempo.up == 0) tr("Tempo hold") else tr("Tempo %s", guide.tempo.toString()))).filter { it.isNotBlank() }.joinToString(" · "), color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		}
		Glyph("chevron_up", 22f, Theme.colors.faint)
	}
}

/** Workout › Form: the full sheet – big figure, tempo, cues, muscles on the body, mistakes, steps. */
@Composable
fun FormSheet(app: App, nav: Nav, id: String) {
	val found = remember(id) { guideOf(app, id) }
	if (found == null) {
		Empty("human_handsup", tr("No guide for this exercise"))
		return
	}
	val (exercise, guide) = found
	var tab by remember { mutableIntStateOf(0) }
	val female = remember { runCatching { app.repo.train.trainer().profile.sex == "female" }.getOrDefault(false) }
	Column(Modifier.verticalScroll(rememberScrollState())) {
		dev.pshell.lib.ui.Kicker(tr(guide.pattern.label))
		Text(exercise.name, Modifier.padding(top = 2.dp, bottom = 10.dp), color = Theme.colors.fg, style = Theme.text(24f, 750, (-0.6).sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
		Box(Modifier.fillMaxWidth().height(220.dp).clip(RoundedCornerShape(28.dp)).background(Theme.colors.surface2), contentAlignment = Alignment.Center) {
			FormFigure(guide, exercise.equipment, Modifier.size(200.dp))
		}
		Row(Modifier.padding(top = 10.dp, bottom = 14.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			val tempo = guide.tempo
			val parts = if (tempo.down == 0 && tempo.up == 0) listOf(tr("Hold") to "${tempo.hold} s") else listOf(tr("Down") to "${tempo.down} s", tr("Hold") to "${tempo.hold} s", tr("Up") to "${tempo.up} s")
			for ((k, v) in parts) Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(Theme.colors.surface2).padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
				Text(v, color = Theme.colors.fg, style = Theme.text(17f, 750))
				Text(k, color = Theme.colors.muted, style = Theme.text(11.5f))
			}
		}
		Segmented(listOf(tr("Cues"), tr("Muscles"), tr("Mistakes"), tr("Steps")), tab, { tab = it }, Modifier.fillMaxWidth())
		Column(Modifier.padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
			when (tab) {
				0 -> guide.cues.forEachIndexed { i, cue -> Numbered(i + 1, tr(cue), Theme.colors.primary) }
				1 -> {
					MuscleFigure(guide.primary, guide.secondary, female, Modifier.fillMaxWidth().padding(horizontal = 30.dp))
					Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
						Legend(Theme.colors.primary, tr("Main: %s", guide.primary.joinToString(", ") { tr(it.replaceFirstChar(Char::uppercase)) }))
					}
					if (guide.secondary.isNotEmpty()) Legend(Theme.colors.primary.copy(alpha = 0.45f), tr("Also: %s", guide.secondary.joinToString(", ") { tr(it.replaceFirstChar(Char::uppercase)) }))
				}
				2 -> guide.mistakes.forEach { Numbered(null, tr(it), Theme.colors.red) }
				else -> if (guide.steps.isEmpty()) Muted(tr("No steps for this exercise")) else guide.steps.forEachIndexed { i, step -> Numbered(i + 1, step, Theme.colors.muted) }
			}
		}
		Button(tr("Got it"), modifier = Modifier.padding(top = 18.dp).fillMaxWidth()) { nav.sheet = null }
	}
}

@Composable
private fun Numbered(n: Int?, text: String, color: Color) {
	Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
		Box(Modifier.size(26.dp).clip(CircleShape).background(color.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
			if (n != null) Text("$n", color = color, style = Theme.text(12.5f, 700)) else Glyph("close", 15f, color)
		}
		Text(text, Modifier.weight(1f).padding(top = 3.dp), color = Theme.colors.fg, style = Theme.text(14.5f).copy(lineHeight = 20.sp))
	}
}

@Composable
private fun Legend(color: Color, text: String) {
	Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		Box(Modifier.size(12.dp).clip(RoundedCornerShape(4.dp)).background(color))
		Text(text.replaceFirstChar(Char::uppercase), color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 2)
	}
}
