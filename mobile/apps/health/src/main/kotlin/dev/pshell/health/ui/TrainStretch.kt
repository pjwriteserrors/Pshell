package dev.pshell.health.ui

import dev.pshell.lib.ui.tr
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.pshell.health.App
import dev.pshell.health.train.Extra
import dev.pshell.health.train.Group
import dev.pshell.health.train.Posture
import dev.pshell.health.train.Profile
import dev.pshell.health.train.Put
import dev.pshell.health.train.Stretch
import dev.pshell.health.train.TRAINING
import dev.pshell.health.train.Trainer
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme
import java.util.Locale

private val WEEK = listOf("M", "T", "W", "T", "F", "S", "S")
private val WHEN = listOf("rest" to "Rest days", "days" to "Days", "per" to "× a week")

private fun whenText(x: Extra): String = when (x.`when`) {
	"rest" -> tr("Rest days")
	"per" -> tr("%d× a week", x.per)
	else -> x.days.sorted().joinToString(", ") { tr(listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")[it]) }.ifEmpty { tr("No days") }
}

private fun saveStretch(app: App, goal: Int, extras: List<Extra>) {
	app.repo.training.put("profile", mapOf("stretch" to mapOf("goal" to goal, "extras" to extras.map { it.fields() })))
	app.repo.train.flushSoon()
}

/** Profile › Stretching: switches, extra sessions, weekly goal, posture checks. */
@Composable
fun StretchSettingsSection(app: App, nav: Nav, profile: Profile, set: (String, Boolean) -> Unit) {
	Label(tr("Stretching"))
	Panel(tight = true) {
		Line("yoga", tr("Stretching")) { Switch(profile.features.stretch) { set("stretch", it) } }
		if (profile.features.stretch) {
			Line("run_fast", tr("Warm-up")) { Switch(profile.features["warmup"]) { set("warmup", it) } }
			Line("weather_night", tr("Cool-down")) { Switch(profile.features["cooldown"]) { set("cooldown", it) } }
		}
	}
	if (!profile.features.stretch) return
	Label(tr("Extra sessions"))
	Panel(tight = true) {
		for (x in profile.extras) Line(if (x.`when` == "rest") "sofa_outline" else "calendar_check", whenText(x),
			tr("%s · %d min", tr(Extra.FOCUS.first { it.first == x.focus }.second), x.minutes) + (x.time.takeIf { it.isNotEmpty() }?.let { " · $it" } ?: ""),
			onClick = { nav.push(Page.StretchExtra(x.id)) }) { dev.pshell.lib.ui.Chevron() }
		Line("plus", tr("Add session"), onClick = { nav.push(Page.StretchExtra()) })
	}
	Panel(tight = true) {
		Line("target", tr("Weekly goal")) {
			Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				Round("minus") { saveStretch(app, (profile.stretchGoal - 10).coerceAtLeast(10), profile.extras) }
				Text(tr("%d min", profile.stretchGoal), Modifier.width(64.dp), color = Theme.colors.fg, style = Theme.text(14f, 700), textAlign = TextAlign.Center)
				Round("plus") { saveStretch(app, (profile.stretchGoal + 10).coerceAtMost(300), profile.extras) }
			}
		}
	}
	if (profile.posture.isNotEmpty()) Panel(tight = true) {
		Line("ruler", tr("Posture check"), onClick = { nav.push(Page.PostureCheck) }) { dev.pshell.lib.ui.Chevron() }
	}
}

@Composable
private fun Round(icon: String, onClick: () -> Unit) {
	Box(Modifier.size(32.dp).clip(CircleShape).background(Theme.colors.surface2).clickable(onClick = onClick), contentAlignment = Alignment.Center) { Glyph(icon, 18f) }
}

/** A booked extra session: when, focus, minutes, reminder time. */
@Composable
fun StretchExtraPage(app: App, nav: Nav, id: Int?) {
	val version by app.repo.version.collectAsState()
	val profile = remember(version) { Profile.of(app.repo.training.get("profile")) }
	val old = profile.extras.firstOrNull { it.id == id }
	var x by remember(id) { mutableStateOf(old ?: Extra((profile.extras.maxOfOrNull { it.id } ?: 0) + 1, "rest", emptyList(), 2, "auto", 15, "")) }
	Screen {
		SubHead(if (old == null) tr("Add session") else tr("Session"), nav)
		Label(tr("When"))
		Chips { for ((k, l) in WHEN) Pill(tr(l), x.`when` == k) { x = x.copy(`when` = k) } }
		if (x.`when` == "days") Chips {
			WEEK.forEachIndexed { i, l -> Pill(tr(l), i in x.days) { x = x.copy(days = if (i in x.days) x.days - i else (x.days + i).sorted()) } }
		}
		if (x.`when` == "per") Chips { for (n in 1..4) Pill(tr("%d×", n), x.per == n) { x = x.copy(per = n) } }
		Label(tr("Focus"))
		Chips { for ((k, l) in Extra.FOCUS) Pill(tr(l), x.focus == k) { x = x.copy(focus = k) } }
		Label(tr("Minutes"))
		Chips { for (n in listOf(5, 10, 15, 20, 30)) Pill("$n", x.minutes == n) { x = x.copy(minutes = n) } }
		Gap(16)
		Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			if (old != null) Btn(tr("Remove"), {
				saveStretch(app, profile.stretchGoal, profile.extras.filter { it.id != old.id })
				nav.pop()
			}, Modifier.weight(1f), primary = false, height = 50.dp)
			Btn(if (old == null) tr("Add") else tr("Save"), {
				saveStretch(app, profile.stretchGoal, profile.extras.filter { it.id != x.id } + x)
				nav.pop()
			}, Modifier.weight(1f), height = 50.dp, enabled = x.`when` != "days" || x.days.isNotEmpty())
		}
	}
}

/** A posture check: the wall gap and the Thomas test. */
@Composable
fun PostureCheckPage(app: App, nav: Nav) {
	val version by app.repo.version.collectAsState()
	val last = remember(version) { Posture.checks(app.repo.training.all()).lastOrNull() }
	var wall by remember { mutableStateOf(last?.wall ?: 6.0) }
	var free by remember { mutableStateOf(last?.hipsFree ?: false) }
	Screen {
		SubHead(tr("Posture check"), nav)
		Label(tr("Wall gap · back of head"))
		Text(tr("Heels, glutes and upper back on the wall, look straight ahead."), Modifier.padding(horizontal = 4.dp), color = Theme.colors.muted, style = Theme.text(12.5f))
		Row(Modifier.padding(vertical = 14.dp).fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
			Round("minus") { wall = (wall - 0.5).coerceAtLeast(0.0) }
			Text("${String.format(Locale.ROOT, "%.1f", wall)} cm", Modifier.width(120.dp), color = Theme.colors.fg, style = Theme.text(28f, 750), textAlign = TextAlign.Center)
			Round("plus") { wall += 0.5 }
		}
		Label(tr("Hip flexors"))
		Text(tr("On the back at the table edge, one knee to the chest: does the other thigh lift?"), Modifier.padding(horizontal = 4.dp), color = Theme.colors.muted, style = Theme.text(12.5f))
		Gap(8)
		Chips {
			Pill(tr("Stays down"), free) { free = true }
			Pill(tr("Lifts"), !free) { free = false }
		}
		Gap(12)
		Btn(tr("Save"), {
			app.repo.train.apply(Put(TRAINING, "pc:${System.currentTimeMillis()}", Posture.Check(0, wall, free).fields()))
			progressSeg = "posture"
			nav.pop()
		}, Modifier.fillMaxWidth(), height = 50.dp)
	}
}

/**
 * The figure at the wall, side view: [q] 0 = arched lower back and the head
 * forward (the first check), 1 = straight. The first check stays as a ghost.
 */
@Composable
fun PostureFigure(q: Float, modifier: Modifier, ghost: Boolean = true) {
	val anim = remember { Animatable((q - 0.25f).coerceAtLeast(0f)) }
	LaunchedEffect(q) { anim.animateTo(q, tween(1400)) }
	val fg = Theme.colors.fg
	val color = Metric.posture
	Canvas(modifier) {
		val s = minOf(size.width / 110f, size.height / 138f)
		val ox = (size.width - 110f * s) / 2f
		fun p(x: Float, y: Float) = Offset(ox + (x - 30f) * s, (y + 2f) * s)
		drawLine(fg.copy(alpha = 0.3f), p(60f, -2f), p(60f, 131f), 4f * s)
		drawLine(fg.copy(alpha = 0.2f), p(40f, 131.5f), p(140f, 131.5f), 2f * s)
		if (ghost) figure(0f, fg.copy(alpha = 0.35f), true, s, ::p)
		figure(anim.value, color, false, s, ::p)
	}
}

private fun DrawScope.figure(q: Float, c: Color, dashed: Boolean, s: Float, p: (Float, Float) -> Offset) {
	fun l(a: Float, b: Float) = a + (b - a) * q
	val head = p(l(90f, 75f), l(21f, 18f))
	val neck = p(l(74f, 72f), 32f)
	val thor = p(l(65f, 64f), 46f)
	val hip = p(l(73f, 74f), 74f)
	val lum = p(l(91f, 79f), l(64f, 58f))
	val thor8 = p(l(65f, 64f), 54f)
	val effect = if (dashed) PathEffect.dashPathEffect(floatArrayOf(3f * s, 5f * s)) else null
	fun stroke(w: Float) = Stroke(w * s, cap = StrokeCap.Round, pathEffect = effect)
	val spine = Path().apply {
		moveTo(hip.x, hip.y)
		cubicTo(lum.x, lum.y, thor8.x, thor8.y, thor.x, thor.y)
		quadraticTo(thor.x + (neck.x - thor.x) * 0.3f, neck.y + 6f * s, neck.x, neck.y)
	}
	drawPath(spine, c, style = stroke(if (dashed) 2f else 14f))
	drawCircle(c, 8f * s, p(l(64f, 66f) + 5f, 80f), style = if (dashed) stroke(2f) else Fill)
	drawLine(c, neck, Offset(head.x - 2f * s, head.y + 6f * s), (if (dashed) 2f else 6f) * s, StrokeCap.Round, effect)
	drawCircle(c, 9.5f * s, head, style = if (dashed) stroke(2f) else Fill)
	val legs = Path().apply {
		moveTo(hip.x + 2f * s, hip.y)
		lineTo(p(l(78f, 76f), 102f).x, p(0f, 102f).y)
		lineTo(p(72f, 129f).x, p(0f, 129f).y)
		lineTo(p(94f, 130f).x, p(0f, 130f).y)
	}
	drawPath(legs, c, style = stroke(if (dashed) 2f else 9f))
	val arm = Path().apply {
		moveTo(neck.x + 2f * s, p(0f, 38f).y)
		lineTo(p(l(82f, 76f), 56f).x, p(0f, 56f).y)
		lineTo(p(l(86f, 78f), 76f).x, p(0f, 76f).y)
	}
	drawPath(arm, c, style = stroke(if (dashed) 2f else 7f))
	if (!dashed) {
		val gap = head.x - 9.5f * s - p(60f, 0f).x
		if (gap > 2f * s) drawLine(c.copy(alpha = 0.7f), Offset(p(61f, 0f).x, head.y), Offset(head.x - 10f * s, head.y), 1.5f * s, pathEffect = PathEffect.dashPathEffect(floatArrayOf(2f * s, 3f * s)))
	}
}

/** Progress › Posture: the figure, the wall gap over the checks, the hip flexors. */
@Composable
fun PostureSection(app: App, nav: Nav, trainer: Trainer) {
	val checks = remember(trainer) { Posture.checks(app.repo.training.all()) }
	val q = Posture.straight(checks)
	Panel {
		PostureFigure(q, Modifier.fillMaxWidth().height(240.dp), ghost = checks.size > 1)
		if (checks.isNotEmpty()) {
			Row(Modifier.padding(top = 8.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
				Text(Posture.month(checks.first().at), color = Theme.colors.muted, style = Theme.text(12f))
				Text("${Math.round(q * 100)} %", color = Metric.posture, style = Theme.text(14f, 700))
				Text(tr("Now"), color = Theme.colors.muted, style = Theme.text(12f))
			}
			Box(Modifier.padding(top = 8.dp).fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(Theme.colors.surface3)) {
				Box(Modifier.fillMaxWidth(q).height(8.dp).clip(RoundedCornerShape(4.dp)).background(Metric.posture))
			}
		}
	}
	if (checks.isNotEmpty()) {
		Label(tr("Wall gap · back of head"))
		Panel {
			val shown = checks.takeLast(8)
			val max = maxOf(8.0, shown.maxOf { it.wall })
			Row(Modifier.fillMaxWidth().height(96.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
				shown.forEachIndexed { i, c ->
					Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
						Text(String.format(Locale.ROOT, "%.1f", c.wall), color = Theme.colors.muted, style = Theme.text(10.5f))
						Box(Modifier.padding(top = 2.dp).fillMaxWidth().height((70 * c.wall / max).dp.coerceAtLeast(4.dp)).clip(RoundedCornerShape(6.dp, 6.dp, 3.dp, 3.dp))
							.background(if (i == shown.lastIndex) Metric.posture else Metric.posture.copy(alpha = 0.45f)))
						Text(Posture.month(c.at), Modifier.padding(top = 3.dp), color = Theme.colors.faint, style = Theme.text(10f))
					}
				}
			}
		}
		Panel(tight = true) {
			Line("human_handsdown", tr("Hip flexors"), tr("Thomas test")) { Text(if (checks.last().hipsFree) tr("Free") else tr("Tight"), color = Theme.colors.fg, style = Theme.text(14f, 700)) }
		}
	}
	Btn(tr("New check"), { nav.push(Page.PostureCheck) }, Modifier.padding(top = 6.dp).fillMaxWidth(), icon = "ruler", height = 50.dp)
}

/** Progress › Flexibility: this week against the goal, the last weeks, minutes per region. */
@Composable
fun FlexibilitySection(app: App, nav: Nav, trainer: Trainer) {
	val goal = trainer.profile.stretchGoal
	val weeks = remember(trainer) { (7 downTo 0).map { trainer.stretchWeek(trainer.today.minusWeeks(it.toLong())) } }
	val now = weeks.last()
	Panel {
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Glyph("yoga", 18f, Metric.stretch)
			Text(tr("This week"), color = Theme.colors.muted, style = Theme.text(12.5f))
		}
		Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.Bottom) {
			Text("${now.minutes}", color = Theme.colors.fg, style = Theme.text(28f, 750))
			Text(tr(" / %d min", goal), Modifier.padding(bottom = 4.dp), color = Theme.colors.muted, style = Theme.text(13f))
		}
		Box(Modifier.padding(top = 8.dp).fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)).background(Theme.colors.surface3)) {
			Box(Modifier.fillMaxWidth((now.minutes.toFloat() / goal).coerceIn(0f, 1f)).height(10.dp).clip(RoundedCornerShape(5.dp)).background(Metric.stretch))
		}
	}
	Label(tr("Weeks"))
	Panel {
		val max = maxOf(goal, weeks.maxOf { it.minutes }).toFloat()
		Row(Modifier.fillMaxWidth().height(90.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.Bottom) {
			for (w in weeks) Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
				Text("${w.minutes}", color = Theme.colors.muted, style = Theme.text(10.5f))
				Box(Modifier.padding(top = 2.dp).fillMaxWidth().height((70 * w.minutes / max).dp.coerceAtLeast(3.dp)).clip(RoundedCornerShape(6.dp, 6.dp, 3.dp, 3.dp))
					.background(if (w.minutes >= goal) Metric.stretch else Metric.stretch.copy(alpha = 0.4f)))
			}
		}
	}
	if (now.byGroup.isNotEmpty()) {
		Label(tr("By region · this week"))
		Panel {
			for (g in Group.entries) {
				val secs = now.byGroup[g] ?: continue
				Row(Modifier.padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					Text(tr(g.label), Modifier.width(80.dp), color = Theme.colors.muted, style = Theme.text(12.5f))
					val most = now.byGroup.values.max().toFloat()
					Box(Modifier.weight(1f).height(6.dp).clip(RoundedCornerShape(3.dp)).background(Theme.colors.surface3)) {
						Box(Modifier.fillMaxWidth(secs / most).height(6.dp).clip(RoundedCornerShape(3.dp)).background(Metric.stretch))
					}
					Text(tr("%d min", Math.round(secs / 60.0).toInt()), Modifier.width(52.dp), color = Theme.colors.fg, style = Theme.text(12.5f, 600), textAlign = TextAlign.End)
				}
			}
		}
	}
}
