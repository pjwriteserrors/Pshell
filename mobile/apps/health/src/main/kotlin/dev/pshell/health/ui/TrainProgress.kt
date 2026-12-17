package dev.pshell.health.ui

import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.trn
import dev.pshell.lib.ui.Lang
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.input.pointer.pointerInput
import dev.pshell.lib.ui.Segmented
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pshell.health.App
import dev.pshell.health.data.Format
import dev.pshell.health.train.Group
import dev.pshell.health.train.Trainer
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

// ── the anatomy figure (the mockup's SVG, viewBox 80 × 166) ────────────────

private sealed interface Shape {
	data class Oval(val cx: Float, val cy: Float, val rx: Float, val ry: Float) : Shape
	data class Box(val x: Float, val y: Float, val w: Float, val h: Float, val r: Float) : Shape
	data class Svg(val d: String) : Shape
}

private fun ovals(y: Float, rx: Float, ry: Float, vararg xs: Float) = xs.map { Shape.Oval(it, y, rx, ry) }

private val ABS = listOf(51f, 58.5f, 66f).flatMap { y -> listOf(Shape.Box(34.2f, y, 5.6f, 6.2f, 1.6f), Shape.Box(40.4f, y, 5.6f, 6.2f, 1.6f)) }

/** The silhouette; male or female. */
private fun body(female: Boolean): List<Pair<Shape, Boolean>> = if (!female) listOf(
	Shape.Oval(40f, 12f, 8.5f, 10f) to false,
	Shape.Box(35f, 20f, 10f, 7f, 3f) to false,
	Shape.Svg("M22 30 Q40 24 58 30 L56 84 Q40 92 24 84 Z") to false,
	Shape.Svg("M24 84 Q40 92 56 84 L54 160 L44 160 L41 100 L39 100 L36 160 L26 160 Z") to false,
	Shape.Svg("M16 32 L10 96 L16 97 L24 44 Z") to false,
	Shape.Svg("M64 32 L70 96 L64 97 L56 44 Z") to false,
) else listOf(
	Shape.Oval(40f, 12f, 8f, 9.5f) to false,
	Shape.Svg("M31 6 Q40 -2 49 6 L52 24 Q46 20 40 21 Q34 20 28 24 Z") to true,
	Shape.Box(36f, 20f, 8f, 7f, 3f) to false,
	Shape.Svg("M25 30 Q40 25 55 30 L52 58 Q49 66 53 80 Q40 90 27 80 Q31 66 28 58 Z") to false,
	Shape.Svg("M27 80 Q40 90 53 80 Q57 88 55 100 L52 160 L43 160 L41 104 L39 104 L37 160 L28 160 L25 100 Q23 88 27 80 Z") to false,
	Shape.Svg("M19 32 L13 94 L18 95 L26 44 Z") to false,
	Shape.Svg("M61 32 L67 94 L62 95 L54 44 Z") to false,
)

/** The muscles of the front, by free-exercise-db's names. */
private fun front(female: Boolean): List<Pair<String, Shape>> {
	val f = female
	val chest = if (!f) listOf("M27 33 Q33 30 39.3 33 L39.3 47 Q32 50 27 45 Z", "M53 33 Q47 30 40.7 33 L40.7 47 Q48 50 53 45 Z")
	else listOf("M29 35 Q34 33 39.3 36 L39.3 46 Q33 52 29 46 Z", "M51 35 Q46 33 40.7 36 L40.7 46 Q47 52 51 46 Z")
	return buildList {
		add("traps" to Shape.Svg("M33 27 L40 30 L47 27 L44 24 L36 24 Z"))
		ovals(36f, 6.5f, 7.5f, if (f) 25f else 22f, if (f) 55f else 58f).forEach { add("shoulders" to it) }
		chest.forEach { add("chest" to Shape.Svg(it)) }
		ovals(53f, 4.2f, 9.5f, if (f) 21f else 18f, if (f) 59f else 62f).forEach { add("biceps" to it) }
		(if (f) ovals(76f, 3.6f, 12f, 16.5f, 63.5f) else ovals(77f, 3.6f, 12f, 14f, 66f)).forEach { add("forearms" to it) }
		ABS.forEach { add("abdominals" to it) }
		add("abdominals" to Shape.Svg("M28 52 L33 54 L33 76 L29 74 Z"))
		add("abdominals" to Shape.Svg("M52 52 L47 54 L47 76 L51 74 Z"))
		(if (f) ovals(110f, 6.6f, 17f, 32f, 48f) else ovals(108f, 6f, 17f, 32.5f, 47.5f)).forEach { add("quadriceps" to it) }
		ovals(100f, 1.8f, 8f, 38f, 42f).forEach { add("adductors" to it) }
		ovals(143f, 3.6f, 12f, 31f, 49f).forEach { add("calves" to it) }
	}
}

private fun back(female: Boolean): List<Pair<String, Shape>> {
	val f = female
	return buildList {
		add("traps" to Shape.Svg("M30 28 L40 24 L50 28 L44 50 L40 52 L36 50 Z"))
		ovals(36f, 6.5f, 7.5f, if (f) 25f else 22f, if (f) 55f else 58f).forEach { add("shoulders" to it) }
		add("lats" to Shape.Svg("M27 40 L35 50 L37 70 L29 66 Z"))
		add("lats" to Shape.Svg("M53 40 L45 50 L43 70 L51 66 Z"))
		ovals(53f, 4.2f, 9.5f, if (f) 21f else 18f, if (f) 59f else 62f).forEach { add("triceps" to it) }
		(if (f) ovals(76f, 3.6f, 12f, 16.5f, 63.5f) else ovals(77f, 3.6f, 12f, 14f, 66f)).forEach { add("forearms" to it) }
		add("lower back" to Shape.Box(36f, 64f, 8f, 18f, 3f))
		(if (f) ovals(94f, 8.2f, 9f, 33f, 47f) else ovals(94f, 7f, 8f, 34f, 46f)).forEach { add("glutes" to it) }
		ovals(118f, 5.6f, 14f, 32.5f, 47.5f).forEach { add("hamstrings" to it) }
		ovals(145f, 4.6f, 11f, 31.5f, 48.5f).forEach { add("calves" to it) }
	}
}

/** Fine muscles that share a shape with another. */
private val SAME = mapOf("middle back" to "lats", "neck" to "traps", "abductors" to "glutes")

private val paths = HashMap<String, Path>()

private fun DrawScope.shape(s: Shape, color: Color, alpha: Float = 1f) {
	when (s) {
		is Shape.Oval -> drawOval(color, Offset(s.cx - s.rx, s.cy - s.ry), Size(s.rx * 2, s.ry * 2), alpha)
		is Shape.Box -> drawRoundRect(color, Offset(s.x, s.y), Size(s.w, s.h), CornerRadius(s.r, s.r), alpha = alpha)
		is Shape.Svg -> drawPath(paths.getOrPut(s.d) { PathParser().parsePathString(s.d).toPath() }, color, alpha)
	}
}

/** Sets of this week per fine muscle: the primary muscles a full set, the secondary half. */
fun weekVolume(trainer: Trainer): Map<String, Double> {
	val zone = ZoneId.systemDefault()
	val monday = trainer.today.minusDays((trainer.today.dayOfWeek.value - 1).toLong())
	val out = HashMap<String, Double>()
	for ((id, s) in trainer.sessions) {
		val ms = id.removePrefix("ses:").toLongOrNull() ?: continue
		if (Instant.ofEpochMilli(ms).atZone(zone).toLocalDate().isBefore(monday)) continue
		for (e in s["exercises"].list) {
			val ex = trainer.library[e["id"].str] ?: continue
			val n = e["sets"].list.count { (it["reps"].num ?: 0.0) > 0 }
			if (n == 0) continue
			ex.primary.forEach { m -> (SAME[m] ?: m).let { out.merge(it, n.toDouble(), Double::plus) } }
			ex.secondary.forEach { m -> (SAME[m] ?: m).let { out.merge(it, n * 0.5, Double::plus) } }
		}
	}
	return out
}

private fun DrawScope.figure(female: Boolean, base: Color, none: Color, scaleTo: Float, color: (String) -> Color) {
	for ((i, muscles) in listOf(front(female), back(female)).withIndex()) {
		translate(left = i * 88f * scaleTo) {
			scale(scaleTo, scaleTo, pivot = Offset.Zero) {
				for ((sh, hair) in body(female)) shape(sh, if (hair) none else base, if (hair) 0.7f else 1f)
				for ((m, sh) in muscles) shape(sh, color(m))
			}
		}
	}
}

/** the muscle under a point of the figure (front at 0, back at 88; figure units) */
private fun muscleAt(female: Boolean, x: Float, y: Float): String? {
	val (side, local) = if (x >= 88f) back(female) to x - 88f else front(female) to x
	for ((m, sh) in side.reversed()) {
		val hit = when (sh) {
			is Shape.Oval -> ((local - sh.cx) / sh.rx).let { it * it } + ((y - sh.cy) / sh.ry).let { it * it } <= 1.3f
			is Shape.Box -> local in sh.x..(sh.x + sh.w) && y in sh.y..(sh.y + sh.h)
			is Shape.Svg -> paths.getOrPut(sh.d) { PathParser().parsePathString(sh.d).toPath() }.getBounds().let { local in it.left..it.right && y in it.top..it.bottom }
		}
		if (hit) return m
	}
	return null
}

/**
 * The anatomy figure, front and back side by side, each muscle coloured by
 * [values] from none to [top] in [color]; [selected] stands out, a tap
 * names the muscle under the finger.
 */
@Composable
private fun Anatomy(
	values: Map<String, Double>,
	female: Boolean,
	modifier: Modifier,
	top: Double = 12.0,
	color: Color = Theme.colors.primary,
	selected: String? = null,
	onTap: ((String?) -> Unit)? = null,
) {
	val base = Theme.colors.surface2
	val none = Theme.colors.surface3
	val fg = Theme.colors.fg
	Canvas(
		modifier.aspectRatio(168f / 166f).then(
			if (onTap == null) Modifier else Modifier.pointerInput(female) {
				detectTapGestures { at -> onTap(muscleAt(female, at.x / (size.width / 168f), at.y / (size.width / 168f))) }
			},
		),
	) {
		val s = size.width / 168f
		figure(female, base, none, s) { m ->
			val v = values[m] ?: 0.0
			val c = if (v <= 0) none else lerp(none, color, (0.35 + 0.65 * (v / top).coerceAtMost(1.0)).toFloat())
			if (selected != null && m == selected) lerp(c, fg, 0.35f) else c
		}
	}
}

/** the muscles an exercise works: the main ones full, the others half (the Form sheet) */
@Composable
fun MuscleFigure(primary: List<String>, secondary: List<String>, female: Boolean, modifier: Modifier) {
	val values = remember(primary, secondary) {
		buildMap {
			secondary.forEach { put(SAME[it.lowercase()] ?: it.lowercase(), 5.0) }
			primary.forEach { put(SAME[it.lowercase()] ?: it.lowercase(), 12.0) }
		}
	}
	Anatomy(values, female, modifier)
}

/** Days since each fine muscle was last trained (primary or secondary). */
fun daysSinceTrained(trainer: Trainer): Map<String, Long> {
	val zone = ZoneId.systemDefault()
	val out = HashMap<String, LocalDate>()
	for ((id, s) in trainer.sessions) {
		val ms = id.removePrefix("ses:").toLongOrNull() ?: continue
		val day = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
		for (e in s["exercises"].list) {
			val ex = trainer.library[e["id"].str] ?: continue
			if (e["sets"].list.none { (it["reps"].num ?: 0.0) > 0 }) continue
			(ex.primary + ex.secondary).forEach { m -> (SAME[m] ?: m).let { k -> if (out[k]?.isBefore(day) != false) out[k] = day } }
		}
	}
	return out.mapValues { java.time.temporal.ChronoUnit.DAYS.between(it.value, trainer.today) }
}

private val FINE = listOf("chest", "shoulders", "biceps", "triceps", "forearms", "abdominals", "lats", "traps", "lower back", "glutes", "quadriceps", "hamstrings", "adductors", "calves")

/** Progress' centrepiece: the body heatmap – sets this week, level or recovery; tap a muscle for its number. */
@Composable
private fun Heatmap(nav: Nav, trainer: Trainer) {
	var mode by remember { mutableIntStateOf(0) }
	var selected by remember { mutableStateOf<String?>(null) }
	val female = trainer.profile.sex == "female"
	val week = remember(trainer) { weekVolume(trainer) }
	val since = remember(trainer) { daysSinceTrained(trainer) }
	val levels = trainer.levels
	val level = remember(trainer) { FINE.associateWith { m -> Group.ofMuscle(m)?.let { levels.of(it).level.toDouble() } ?: 0.0 } }
	// recovery: just trained is hot, three days later fresh again
	val recovery = remember(trainer) { since.mapValues { (_, d) -> (3.0 - d).coerceAtLeast(0.0) } }
	val (values, top, color) = when (mode) {
		1 -> Triple(level, (level.values.maxOrNull() ?: 1.0).coerceAtLeast(1.0), Color(0xFFC58BFF))
		2 -> Triple(recovery, 3.0, Theme.colors.amber)
		else -> Triple(week, 12.0, Theme.colors.primary)
	}
	Column(Modifier.padding(bottom = 10.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Theme.colors.surface).padding(14.dp)) {
		Segmented(listOf(tr("This week"), tr("Level"), tr("Recovery")), mode, { mode = it }, Modifier.fillMaxWidth())
		Anatomy(values, female, Modifier.padding(top = 10.dp).fillMaxWidth(), top, color, selected) { selected = it }
		Row(Modifier.padding(top = 6.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			val m = selected
			if (m != null) {
				val line = when (mode) {
					1 -> tr("level %d", values[m]?.toInt() ?: 1)
					2 -> since[m]?.let { if (it == 0L) tr("trained today") else if (it == 1L) tr("trained 1 day ago") else tr("trained %d days ago", it) } ?: tr("not trained yet")
					else -> tr("%s sets this week", kg(values[m] ?: 0.0))
				}
				Column(Modifier.weight(1f).clickable { Group.ofMuscle(m)?.let { nav.push(Page.Levels(null, it.key)) } }) {
					Text(tr(m.replaceFirstChar(Char::uppercase)), color = Theme.colors.fg, style = Theme.text(17f, 700))
					Text(line, color = Theme.colors.muted, style = Theme.text(12.5f))
				}
			} else Text(
				when (mode) {
					1 -> tr("Level per muscle")
					2 -> tr("Hot: trained recently")
					else -> tr("%s sets this week", kg(week.values.sum()))
				},
				Modifier.weight(1f), color = Theme.colors.muted, style = Theme.text(12.5f),
			)
			Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
				for (mix in listOf(0f, 0.35f, 0.6f, 0.8f, 1f)) Box(Modifier.size(12.dp).clip(RoundedCornerShape(4.dp)).background(lerp(Theme.colors.surface3, color, mix)))
			}
		}
	}
}

// ── Progress ───────────────────────────────────────────────────────────────

private val HEX = GenericShape { size, _ ->
	moveTo(size.width / 2, 0f)
	lineTo(size.width, size.height * 0.25f)
	lineTo(size.width, size.height * 0.75f)
	lineTo(size.width / 2, size.height)
	lineTo(0f, size.height * 0.75f)
	lineTo(0f, size.height * 0.25f)
	close()
}

private fun tier(level: Int): List<Color> = when {
	level >= 6 -> listOf(Color(0xFFFFE39A), Color(0xFFE0A03C))
	level >= 4 -> listOf(Color(0xFFEEF0F4), Color(0xFF9AA3B0))
	else -> listOf(Color(0xFFF0B98A), Color(0xFFA8643A))
}

/** A personal record: the best set of an exercise so far (kg, then reps). */
data class Record(val id: String, val name: String, val kg: Double, val reps: Int, val day: LocalDate, val gain: Double?)

fun records(trainer: Trainer): List<Record> {
	val best = HashMap<String, Pair<Double, Int>>()
	val first = HashMap<String, Double>()
	val out = ArrayList<Record>()
	for ((id, s) in trainer.sessions.toList().sortedBy { it.first }) {
		val ms = id.removePrefix("ses:").toLongOrNull() ?: continue
		val day = dayOfMs(ms)
		for (e in s["exercises"].list) {
			val ex = e["id"].str
			val top = e["sets"].list.map { (it["kg"].num ?: 0.0) to (it["reps"].num?.toInt() ?: 0) }.filter { it.second > 0 }
				.maxWithOrNull(compareBy({ it.first }, { it.second })) ?: continue
			val old = best[ex]
			first.putIfAbsent(ex, top.first)
			if (old == null) {
				best[ex] = top
				continue
			}
			if (top.first > old.first || top.first == old.first && top.second > old.second) {
				best[ex] = top
				out += Record(ex, trainer.library[ex]?.name ?: ex, top.first, top.second, day, (top.first - (first[ex] ?: top.first)).takeIf { it > 0 })
			}
		}
	}
	return out
}

@Composable
fun ProgressTab(app: App, nav: Nav, trainer: Trainer) {
	val segs = listOfNotNull(
		"strength" to tr("Strength"), ("flex" to tr("Flexibility")).takeIf { trainer.profile.features.stretch },
		("posture" to tr("Posture")).takeIf { trainer.profile.posture.isNotEmpty() }, ("cards" to tr("Cards")).takeIf { trainer.profile.features.cards },
	)
	if (segs.none { it.first == progressSeg }) progressSeg = "strength"
	if (segs.size > 1) dev.pshell.lib.ui.ChipRow(Modifier.padding(bottom = 12.dp)) {
		for ((key, label) in segs) dev.pshell.lib.ui.KitChip(label, on = key == progressSeg) { progressSeg = key }
	}
	when (progressSeg) {
		"cards" -> AlbumTab(app, nav, trainer)
		"flex" -> FlexibilitySection(app, nav, trainer)
		"posture" -> PostureSection(app, nav, trainer)
		else -> StrengthProgress(app, nav, trainer)
	}
}

/** Progress › Strength, Flexibility, Posture, Cards (kept while the app runs) */
var progressSeg by androidx.compose.runtime.mutableStateOf("strength")

@Composable
private fun StrengthProgress(app: App, nav: Nav, trainer: Trainer) {
	val levels = trainer.levels
	val on = trainer.profile.features.levels
	Heatmap(nav, trainer)
	if (on) {
		Row(
			Modifier.padding(bottom = 10.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp))
				.background(Brush.linearGradient(listOf(Theme.colors.primary.copy(alpha = 0.22f), Theme.colors.surface), Offset.Zero, Offset(700f, 500f))).padding(16.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
		) {
			Box(Modifier.size(86.dp), contentAlignment = Alignment.Center) {
				RingArc(1f, Theme.colors.primary, Modifier.size(86.dp), 7f)
				Column(horizontalAlignment = Alignment.CenterHorizontally) {
					Text("${levels.total}", color = Theme.colors.fg, style = Theme.text(30f, 800))
					Text(tr("LEVEL"), color = Theme.colors.muted, style = Theme.text(10f))
				}
			}
			Column(Modifier.weight(1f)) {
				Text(tr(levels.rank), color = Theme.colors.fg, style = Theme.text(17f, 700))
				val week = remember(trainer) { trainer.weekPoints() }
				Text(tr("+%d points this week", week), Modifier.padding(top = 2.dp, bottom = 8.dp), color = Theme.colors.muted, style = Theme.text(12.5f))
				val cards = trainer.profile.features.cards
				if (levels.unlocks > 0) Row(
					Modifier.clip(CircleShape).background(Color(0xFFC58BFF).copy(alpha = 0.14f)).then(if (cards) Modifier.clickable { nav.push(CardsPage.Unlocks) } else Modifier)
						.padding(horizontal = 10.dp, vertical = 5.dp),
					verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
				) {
					Glyph("cards_outline", 15f, Color(0xFFC58BFF))
					Text(trn(levels.unlocks, "%d unlock ready", "%d unlocks ready"), color = Color(0xFFC58BFF), style = Theme.text(12.5f, 600))
					if (cards) Text(tr("Open"), color = Theme.colors.fg, style = Theme.text(12.5f, 700))
				}
			}
		}
	}
	WeekRow(app, nav, trainer)
	BodyCard(app, nav)
	if (on) {
		val groups = Group.entries
		for (row in groups.chunked(5)) Row(Modifier.padding(bottom = 8.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
			for (g in row) {
				val v = levels.of(g)
				Column(Modifier.weight(1f).clickable { nav.push(Page.Levels(null, g.key)) }, horizontalAlignment = Alignment.CenterHorizontally) {
					Box(Modifier.size(46.dp, 50.dp)) {
						Box(Modifier.size(46.dp, 50.dp).clip(HEX).background(Brush.linearGradient(tier(v.level))), contentAlignment = Alignment.Center) {
							Text("${v.level}", color = Color(0xFF1A1210), style = Theme.text(18f, 800))
						}
						if (v.fell != null) Text("↓", Modifier.align(Alignment.TopEnd), color = Theme.colors.red, style = Theme.text(13f, 700))
					}
					Text(tr(g.label), Modifier.padding(top = 3.dp), color = Theme.colors.muted, style = Theme.text(10.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
				}
			}
			repeat(5 - row.size) { Box(Modifier.weight(1f)) }
		}
	}
	val records = remember(trainer, Lang.code) { records(trainer) }
	records.lastOrNull()?.let { r ->
		val year = records.count { it.day.year == trainer.today.year }
		Row(
			Modifier.padding(top = 4.dp, bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp))
				.background(Brush.linearGradient(listOf(Theme.colors.amber.copy(alpha = 0.18f), Theme.colors.primary.copy(alpha = 0.1f)))).padding(horizontal = 16.dp, vertical = 14.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
		) {
			Glyph("trophy_outline", 30f, Theme.colors.amber)
			Column {
				Text(tr("Record: %s %s", r.name.lowercase().replaceFirstChar { it.uppercase() }, if (r.kg > 0) "${kg(r.kg)} kg × ${r.reps}" else trn(r.reps, "%d rep", "%d reps")), color = Theme.colors.fg, style = Theme.text(15f, 700))
				val parts = listOfNotNull(
					if (r.day == trainer.today) tr("Today") else Format.weekday(r.day.toString()).take(3) + " " + r.day.dayOfMonth,
					r.gain?.let { tr("+%s kg since the start", kg(it)) },
					trn(year, "%d record this year", "%d records this year"),
				)
				Text(parts.joinToString(" · "), color = Theme.colors.muted, style = Theme.text(12.5f))
			}
		}
	}
	Numbers(app, trainer, records)
	Month(app, trainer, records)
	Workouts(app, trainer)
}

/** `.nums`: what moved since the start (the best kg gain, resting HR, VO₂max), only the known ones. */
@Composable
private fun Numbers(app: App, trainer: Trainer, records: List<Record>) {
	val items = remember(trainer, Lang.code) {
		buildList {
			records.filter { it.gain != null }.maxByOrNull { it.gain!! }?.let { add("+${kg(it.gain!!)} kg" to it.name.lowercase()) }
			val days = app.repo.days().sortedBy { it.date }
			val recent = days.takeLast(30).map { it.resting }.filter { it > 0 }
			val before = days.dropLast(30).takeLast(30).map { it.resting }.filter { it > 0 }
			if (recent.size >= 7 && before.size >= 7) {
				val d = Math.round(recent.average() - before.average()).toInt()
				add((if (d > 0) "+$d" else if (d < 0) "−${-d}" else "±0") to tr("resting HR"))
			}
			app.repo.store.workouts.values.lastOrNull { it.has("vo2max") }?.optInt("vo2max")?.let { add("$it" to tr("VO₂max")) }
		}
	}
	if (items.isEmpty()) return
	Row(Modifier.padding(bottom = 12.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		for ((value, label) in items) Column(Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).background(Theme.colors.surface).padding(horizontal = 12.dp, vertical = 11.dp)) {
			Text(value, color = Theme.colors.green, style = Theme.text(17f, 700), maxLines = 1)
			Text(tr(label), color = Theme.colors.muted, style = Theme.text(11.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		}
		repeat(3 - items.size) { Box(Modifier.weight(1f)) }
	}
}

@Composable
private fun Month(app: App, trainer: Trainer, records: List<Record>) {
	val today = trainer.today
	val trained = remember(trainer) { trainedDates(app, trainer) }
	val first = today.withDayOfMonth(1)
	val days = (0 until today.lengthOfMonth()).map { first.plusDays(it.toLong()) }
	val count = days.count { it.toString() in trained }
	val recordDays = records.map { it.day }.toSet()
	Column(Modifier.padding(bottom = 4.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Theme.colors.surface).padding(horizontal = 14.dp, vertical = 12.dp)) {
		Row(Modifier.padding(bottom = 8.dp).fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
			Text(today.month.getDisplayName(TextStyle.FULL, Lang.locale), Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14f, 700))
			Text(trn(count, "%d session", "%d sessions"), color = Theme.colors.green, style = Theme.text(11.5f))
		}
		for (row in days.chunked(16)) Row(Modifier.padding(bottom = 3.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
			for (d in row) {
				val color = when {
					d in recordDays -> Theme.colors.amber
					d.toString() in trained -> Theme.colors.primary
					else -> Theme.colors.surface3
				}
				Box(Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(4.dp)).background(color))
			}
			repeat(16 - row.size) { Box(Modifier.weight(1f)) }
		}
	}
}

private data class Workout(val at: Long, val title: String, val line: String, val icon: String, val source: String)

private fun pretty(kind: String): String = kind.replace('_', ' ').replaceFirstChar { it.uppercase() }

@Composable
private fun Workouts(app: App, trainer: Trainer) {
	val list = remember(trainer, Lang.code) {
		val zone = ZoneId.systemDefault()
		fun day(ms: Long): String {
			val d = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
			return if (d == trainer.today) tr("Today") else if (d == trainer.today.minusDays(1)) tr("Yesterday") else d.dayOfWeek.getDisplayName(TextStyle.SHORT, Lang.locale) + " " + d.dayOfMonth
		}
		val plan = trainer.sessions.mapNotNull { (id, s) ->
			val start = id.removePrefix("ses:").toLongOrNull() ?: return@mapNotNull null
			val parts = listOfNotNull(day(start), dev.pshell.health.train.activeMinutes(start, s).takeIf { it > 0 }?.let { tr("%d min", it) }, s["kcal"].num?.let { "${Math.round(it)} kcal" }, s["hr_avg"].num?.let { tr("avg %d", Math.round(it)) })
			Workout(start, s["name"].str.ifEmpty { tr("Workout") }, parts.joinToString(" · "), "weight_lifter", tr("Plan"))
		}
		val watch = app.repo.store.workouts.values.mapNotNull { w ->
			val raw = w.optLong("start").takeIf { it > 0 } ?: w.optLong("t").takeIf { it > 0 } ?: return@mapNotNull null
			val start = if (raw < 10_000_000_000L) raw * 1000 else raw
			val kind = w.optString("kind")
			val km = w.optInt("distance", 0).takeIf { it > 0 }?.let { it / 1000.0 }
			val secs = w.optInt("duration", 0)
			val parts = listOfNotNull(
				day(start), km?.let { "%.1f km".format(Locale.ROOT, it) },
				if (km != null && km > 0.3 && secs > 0) (secs / km).toInt().let { "%d:%02d /km".format(it / 60, it % 60) } else secs.takeIf { it > 0 }?.let { tr("%d min", it / 60) },
				w.optInt("calories", 0).takeIf { it > 0 }?.let { "$it kcal" },
			)
			val icon = when {
				"run" in kind || kind == "treadmill" -> "run"
				"walk" in kind || kind == "hiking" -> "walk"
				"cycl" in kind -> "bike"
				"swim" in kind -> "swim"
				else -> "weight_lifter"
			}
			Workout(start, tr(pretty(kind.ifEmpty { "workout" })), parts.joinToString(" · "), icon, tr("Watch"))
		}
		(plan + watch).sortedByDescending { it.at }.take(20)
	}
	if (list.isEmpty()) return
	Label(tr("Workouts"))
	Panel(tight = true) {
		for (w in list) Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
			Box(Modifier.size(40.dp).clip(RoundedCornerShape(13.dp)).background(Theme.colors.surface2), contentAlignment = Alignment.Center) { Glyph(w.icon, 20f) }
			Column(Modifier.weight(1f)) {
				Text(w.title, color = Theme.colors.fg, style = Theme.text(14.5f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
				Text(w.line, color = Theme.colors.muted, style = Theme.text(12f), maxLines = 1, overflow = TextOverflow.Ellipsis)
			}
			Text(w.source, color = Theme.colors.faint, style = Theme.text(10.5f), textAlign = TextAlign.End)
		}
	}
}

/** The streak and the way to the week in review. */
@Composable
private fun WeekRow(app: App, nav: Nav, trainer: Trainer) {
	val features = trainer.profile.features
	if (!features.streak && !features.review) return
	val streak = remember(trainer) { if (features.streak) trainer.streak(trainedDates(app, trainer), app.repo.train.headaches()) else 0 }
	if (!features.review && streak == 0) return
	Row(
		Modifier.padding(bottom = 10.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Theme.colors.surface)
			.then(if (features.review) Modifier.clickable { nav.push(CardsPage.Week) } else Modifier).padding(horizontal = 14.dp, vertical = 12.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Glyph(if (streak > 0) "fire" else "calendar_today", 20f, if (streak > 0) Theme.colors.amber else Theme.colors.muted)
		Text(if (streak > 0) trn(streak, "%d week in a row", "%d weeks in a row") else tr("Your week"), Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14f, 600))
		if (features.review) Glyph("chevron_right", 18f, Theme.colors.muted)
	}
}
