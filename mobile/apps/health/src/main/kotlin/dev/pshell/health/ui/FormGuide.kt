package dev.pshell.health.ui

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

/** the joints of the side-view figure; the second arm and leg are drawn behind */
private enum class J { Head, Shoulder, Elbow, Hand, Elbow2, Hand2, Hip, Knee, Ankle, Toe, Knee2, Ankle2, Toe2 }

private typealias Pose = Map<J, Offset>

private fun o(x: Number, y: Number) = Offset(x.toFloat(), y.toFloat())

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

private enum class Prop { None, Bench, Bar, Bars }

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
	FormPattern.Raise -> Triple(pose(STAND, J.Elbow to o(52, 39), J.Hand to o(53, 53)), pose(STAND, J.Elbow to o(63, 28), J.Hand to o(76, 24)), Prop.None)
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
	FormPattern.Jump -> Triple(
		mapOf(J.Head to o(55, 30), J.Shoulder to o(52, 40), J.Elbow to o(44, 50), J.Hand to o(36, 56), J.Hip to o(40, 63), J.Knee to o(60, 68), J.Ankle to o(50, 91), J.Toe to o(58, 92)),
		pose(STAND, J.Elbow to o(54, 14), J.Hand to o(56, 2)).shift(0f, -6f),
		Prop.None,
	)
}

/** the order of a pattern's move: does it lower (eccentric) first? */
private fun lowersFirst(p: FormPattern) = p in setOf(FormPattern.Squat, FormPattern.Hinge, FormPattern.Lunge, FormPattern.PushUp, FormPattern.Bench, FormPattern.Dip, FormPattern.Fly, FormPattern.Stretch)

/**
 * The looping figure doing the move: from the start pose to the far end and
 * back, in the guide's tempo, a short rest between reps. A weight is drawn
 * in the hand when the exercise uses one.
 */
@Composable
fun FormFigure(guide: FormGuide, equipment: String, modifier: Modifier = Modifier, color: Color = Theme.colors.primary) {
	val (a, b, prop) = remember(guide.pattern) { poses(guide.pattern) }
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
		fun p(j: J): Offset {
			val from = a[j] ?: a[back(j)] ?: Offset.Zero
			val to = b[j] ?: b[back(j)] ?: from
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
			Prop.None -> Unit
		}
		val w = 5.2f * s
		// the limbs behind, then the body, then the limbs in front
		limb(lerpColor(line, 0.45f), w, p(J.Hip), p(J.Knee2), p(J.Ankle2), p(J.Toe2))
		limb(lerpColor(line, 0.45f), w, p(J.Shoulder), p(J.Elbow2), p(J.Hand2))
		drawLine(line, p(J.Shoulder), p(J.Hip), w * 1.25f, StrokeCap.Round)
		drawCircle(line, 7.2f * s, p(J.Head))
		limb(line, w, p(J.Hip), p(J.Knee), p(J.Ankle), p(J.Toe))
		limb(color, w, p(J.Shoulder), p(J.Elbow), p(J.Hand))
		if (weight) {
			val hand = p(J.Hand)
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

private fun muscleLine(guide: FormGuide): String = guide.primary.joinToString(", ") { it.replaceFirstChar(Char::uppercase) }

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
			dev.pshell.lib.ui.Label("Form", icon = "human_handsup", color = Theme.colors.primary)
			Text(guide.cue, color = Theme.colors.fg, style = Theme.text(15f, 650), maxLines = 2, overflow = TextOverflow.Ellipsis)
			Text(listOf(muscleLine(guide), "Tempo ${guide.tempo}").filter { it.isNotBlank() }.joinToString(" · "), color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		}
		Glyph("chevron_up", 22f, Theme.colors.faint)
	}
}

/** Workout › Form: the full sheet – big figure, tempo, cues, muscles on the body, mistakes, steps. */
@Composable
fun FormSheet(app: App, nav: Nav, id: String) {
	val found = remember(id) { guideOf(app, id) }
	if (found == null) {
		Empty("human_handsup", "No guide for this exercise")
		return
	}
	val (exercise, guide) = found
	var tab by remember { mutableIntStateOf(0) }
	val female = remember { runCatching { app.repo.train.trainer().profile.sex == "female" }.getOrDefault(false) }
	Column(Modifier.verticalScroll(rememberScrollState())) {
		dev.pshell.lib.ui.Kicker(guide.pattern.label)
		Text(exercise.name, Modifier.padding(top = 2.dp, bottom = 10.dp), color = Theme.colors.fg, style = Theme.text(24f, 750, (-0.6).sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
		Box(Modifier.fillMaxWidth().height(220.dp).clip(RoundedCornerShape(28.dp)).background(Theme.colors.surface2), contentAlignment = Alignment.Center) {
			FormFigure(guide, exercise.equipment, Modifier.size(200.dp))
		}
		Row(Modifier.padding(top = 10.dp, bottom = 14.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			val tempo = guide.tempo
			val parts = if (tempo.down == 0 && tempo.up == 0) listOf("Hold" to "${tempo.hold} s") else listOf("Down" to "${tempo.down} s", "Hold" to "${tempo.hold} s", "Up" to "${tempo.up} s")
			for ((k, v) in parts) Column(Modifier.weight(1f).clip(RoundedCornerShape(16.dp)).background(Theme.colors.surface2).padding(vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
				Text(v, color = Theme.colors.fg, style = Theme.text(17f, 750))
				Text(k, color = Theme.colors.muted, style = Theme.text(11.5f))
			}
		}
		Segmented(listOf("Cues", "Muscles", "Mistakes", "Steps"), tab, { tab = it }, Modifier.fillMaxWidth())
		Column(Modifier.padding(top = 14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
			when (tab) {
				0 -> guide.cues.forEachIndexed { i, cue -> Numbered(i + 1, cue, Theme.colors.primary) }
				1 -> {
					MuscleFigure(guide.primary, guide.secondary, female, Modifier.fillMaxWidth().padding(horizontal = 30.dp))
					Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
						Legend(Theme.colors.primary, "Main: " + guide.primary.joinToString(", "))
					}
					if (guide.secondary.isNotEmpty()) Legend(Theme.colors.primary.copy(alpha = 0.45f), "Also: " + guide.secondary.joinToString(", "))
				}
				2 -> guide.mistakes.forEach { Numbered(null, it, Theme.colors.red) }
				else -> if (guide.steps.isEmpty()) Muted("No steps for this exercise") else guide.steps.forEachIndexed { i, step -> Numbered(i + 1, step, Theme.colors.muted) }
			}
		}
		Button("Got it", modifier = Modifier.padding(top = 18.dp).fillMaxWidth()) { nav.sheet = null }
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
