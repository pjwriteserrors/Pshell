package dev.pshell.health.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme

/** the mockup's sleep colours: deep is its own violet, the rest the palette's */
val deepColor = Color(0xFF6A5ACD)
val sleepRing: Color @Composable get() = Metric.sleep

/**
 * One colour per metric, everywhere (docs/mockups/redesign/health.html):
 * rings, charts, chips and widgets. Darker on a light palette so it reads.
 */
object Metric {
	val steps: Color @Composable get() = Theme.colors.primary
	val sleep: Color @Composable get() = tone(0xFF8FA8FF, 0xFF4F66C9)
	val water: Color @Composable get() = tone(0xFF5EC8F0, 0xFF1E86B0)
	val heart: Color @Composable get() = tone(0xFFFF7A8A, 0xFFD0404F)
	val stress: Color @Composable get() = tone(0xFFFFC671, 0xFFB07A10)
	val kcal: Color @Composable get() = tone(0xFFFFA06B, 0xFFC8602A)
	val protein: Color @Composable get() = tone(0xFFE58BDC, 0xFFA8429E)
	val headache: Color @Composable get() = Theme.colors.pink
	val stretch: Color @Composable get() = tone(0xFFB49CFF, 0xFF6A4FD0)
	val posture: Color @Composable get() = tone(0xFF5FD4C4, 0xFF1C8F80)

	@Composable
	private fun tone(dark: Long, light: Long): Color = Color(if (Theme.colors.dark) dark else light)

	/** the same for widgets (no composition) */
	fun of(name: String, dark: Boolean): Color = when (name) {
		"sleep" -> Color(if (dark) 0xFF8FA8FF else 0xFF4F66C9)
		"water" -> Color(if (dark) 0xFF5EC8F0 else 0xFF1E86B0)
		"heart" -> Color(if (dark) 0xFFFF7A8A else 0xFFD0404F)
		"stress" -> Color(if (dark) 0xFFFFC671 else 0xFFB07A10)
		"kcal" -> Color(if (dark) 0xFFFFA06B else 0xFFC8602A)
		"protein" -> Color(if (dark) 0xFFE58BDC else 0xFFA8429E)
		else -> Color(if (dark) 0xFF9BE36B else 0xFF4E8F25)
	}
}

@Composable
fun stageColor(kind: String): Color = when (kind) {
	"deep" -> deepColor
	"rem" -> Theme.colors.pink
	"wake" -> Theme.colors.amber
	else -> Theme.colors.blue
}

/** A page's scrolling column with the mockup's gutter. */
@Composable
fun Screen(content: @Composable ColumnScope.() -> Unit) {
	Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 16.dp, end = 16.dp, bottom = 96.dp), content = content)
}

/** `.head`: the title, what is at the end */
@Composable
fun Head(title: String, back: (() -> Unit)? = null, trailing: @Composable RowScope.() -> Unit = {}) {
	Row(Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, top = if (back != null) 4.dp else 10.dp, bottom = if (back != null) 6.dp else 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
		// a page below a tab: the kit's back header
		if (back != null) dev.pshell.lib.ui.HeaderIcon("arrow_left", back, ghost = true)
		Text(
			title, Modifier.weight(1f), color = Theme.colors.fg, maxLines = 1, overflow = TextOverflow.Ellipsis,
			style = if (back != null) Theme.text(20f, 700, (-0.3).sp) else Theme.text(34f, 750, (-1.1).sp),
		)
		trailing()
	}
}

/** `.card` */
@Composable
fun Panel(tight: Boolean = false, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
	Column(
		modifier.padding(bottom = 10.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Theme.colors.surface)
			.then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
			.padding(horizontal = if (tight) 10.dp else 16.dp, vertical = if (tight) 6.dp else 14.dp),
		content = content,
	)
}

/** `.ctop`: a big number with its line, something at the end */
@Composable
fun CardTop(value: String, line: String, end: @Composable RowScope.() -> Unit = {}) {
	Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		Text(value, color = Theme.colors.fg, style = Theme.text(28f, 750, (-0.9).sp), maxLines = 1)
		Text(line, Modifier.weight(1f).padding(bottom = 3.dp), color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		end()
	}
}

/** `.chip` that can be on; [pink] the headache's */
@Composable
fun Pill(text: String, on: Boolean = false, icon: String? = null, pink: Boolean = false, onClick: () -> Unit = {}) {
	val accent = if (pink) Theme.colors.pink else Theme.colors.primary
	Row(
		Modifier.height(34.dp).clip(RoundedCornerShape(12.dp)).background(if (on) accent else Theme.colors.surface2).clickable(onClick = onClick).padding(horizontal = 14.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
	) {
		val fg = if (on) (if (pink) Color(0xFF2A0A22) else Theme.colors.onPrimary) else Theme.colors.fg
		if (icon != null) Glyph(icon, 16f, fg)
		if (text.isNotEmpty()) Text(text, color = fg, style = Theme.text(13.5f, if (on) 600 else 500), maxLines = 1)
	}
}

@Composable
fun ChipRow(bottom: Int = 12, content: @Composable RowScope.() -> Unit) {
	Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = bottom.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Chips(bottom: Int = 12, content: @Composable () -> Unit) {
	FlowRow(Modifier.fillMaxWidth().padding(bottom = bottom.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}

/** `.toggle` of the redesign */
@Composable
fun Switch(on: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) = dev.pshell.lib.ui.KitToggle(on, onChange, enabled = enabled)

/** `.brk`: an icon, a line with a muted one under it, something at the end */
@Composable
fun Line(icon: String?, title: String, sub: String = "", onClick: (() -> Unit)? = null, end: @Composable RowScope.() -> Unit = {}) {
	Row(
		Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 6.dp, vertical = 9.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		if (icon != null) Box(Modifier.size(40.dp).clip(RoundedCornerShape(14.dp)).background(Theme.colors.surface2), contentAlignment = Alignment.Center) { Glyph(icon, 20f, Theme.colors.fg) }
		Column(Modifier.weight(1f)) {
			Text(title, color = Theme.colors.fg, style = Theme.text(15f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
			if (sub.isNotEmpty()) Text(sub, color = Theme.colors.muted, style = Theme.text(12f), maxLines = 2, overflow = TextOverflow.Ellipsis)
		}
		end()
	}
}

/** a small round-ended button at the end of a line (`.brk .chip`) */
@Composable
fun SmallChip(text: String, onClick: () -> Unit) {
	Box(Modifier.height(30.dp).clip(CircleShape).background(Theme.colors.surface3).clickable(onClick = onClick).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
		Text(text, color = Theme.colors.fg, style = Theme.text(12.5f, 600))
	}
}

/** `.btn`: primary, tonal, or the headache's pink */
@Composable
fun Button(text: String, icon: String? = null, modifier: Modifier = Modifier, kind: String = "primary", height: Int = 50, onClick: () -> Unit) {
	val (bg, fg) = when (kind) {
		"pink" -> Theme.colors.pink.copy(alpha = 0.16f) to Theme.colors.pink
		"tonal" -> Theme.colors.primary.copy(alpha = 0.16f) to Theme.colors.primary
		"quiet" -> Theme.colors.surface2 to Theme.colors.fg
		else -> Theme.colors.primary to Theme.colors.onPrimary
	}
	Row(
		modifier.height(height.dp).clip(CircleShape).background(bg).clickable(onClick = onClick).padding(horizontal = 16.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
	) {
		if (icon != null) {
			Glyph(icon, 19f, fg)
			Spacer(Modifier.width(8.dp))
		}
		Text(text, color = fg, style = Theme.text(15f, 650), maxLines = 1)
	}
}

/** `.facts`: numbers in a row, each with its small line */
@Composable
fun Facts(vararg facts: Pair<String, String>) {
	Row(Modifier.padding(bottom = 12.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		for ((value, label) in facts) {
			Column(Modifier.weight(1f).clip(RoundedCornerShape(20.dp)).background(Theme.colors.surface).padding(horizontal = 12.dp, vertical = 11.dp)) {
				Text(value, color = Theme.colors.fg, style = Theme.text(21f, 750, (-0.6).sp), maxLines = 1)
				Text(label, color = Theme.colors.muted, style = Theme.text(11.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
			}
		}
	}
}

/** a progress ring, 0…1 */
@Composable
fun RingArc(fill: Float, color: Color, modifier: Modifier = Modifier.size(70.dp), width: Float = 8f) {
	val track = Theme.colors.surface3
	// the rings fill when they appear
	var target by androidx.compose.runtime.remember { androidx.compose.runtime.mutableFloatStateOf(0f) }
	androidx.compose.runtime.LaunchedEffect(fill) { target = fill }
	val shown by androidx.compose.animation.core.animateFloatAsState(target, androidx.compose.animation.core.tween(900, easing = Theme.Motion.standard), label = "ring")
	Canvas(modifier) {
		val stroke = width.dp.toPx()
		val inset = stroke / 2
		val box = Size(size.width - stroke, size.height - stroke)
		drawArc(track, 0f, 360f, false, Offset(inset, inset), box, style = Stroke(stroke))
		val sweep = 360f * shown.coerceIn(0f, 1f)
		if (sweep > 0f) drawArc(color, -90f, sweep, false, Offset(inset, inset), box, style = Stroke(stroke, cap = StrokeCap.Round))
	}
}

/** `.ring`: a ring with its number and line */
@Composable
fun RingTile(modifier: Modifier, fill: Float, color: Color, value: String, line: String, onClick: (() -> Unit)? = null) {
	Column(
		modifier.clip(RoundedCornerShape(26.dp)).background(Theme.colors.surface).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
			.padding(top = 14.dp, bottom = 12.dp, start = 6.dp, end = 6.dp),
		horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
	) {
		RingArc(fill, color, width = 9f)
		Text(value, color = Theme.colors.fg, style = Theme.text(19f, 750, (-0.5).sp), maxLines = 1)
		Text(line, color = Theme.colors.muted, style = Theme.text(11f), maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
	}
}

/** One bar of [Bars]: its height 0…1, marked (a headache) or low. */
data class BarValue(val fill: Float, val mark: Boolean = false, val low: Boolean = false)

/** `.bars` with the days' letters under them */
@Composable
fun Bars(values: List<BarValue>, letters: List<String>, height: Int = 70, color: Color = Theme.colors.primary) {
	val pink = Theme.colors.pink
	val low = Theme.colors.surface3
	Canvas(Modifier.padding(top = 10.dp).fillMaxWidth().height(height.dp)) {
		if (values.isEmpty()) return@Canvas
		val gap = 5.dp.toPx()
		val w = (size.width - gap * (values.size - 1)) / values.size
		values.forEachIndexed { i, v ->
			val h = maxOf(3.dp.toPx(), size.height * v.fill.coerceIn(0f, 1f))
			val c = when {
				v.mark -> pink
				v.low -> low
				else -> color.copy(alpha = 0.85f)
			}
			drawRoundRect(c, Offset(i * (w + gap), size.height - h), Size(w, h), CornerRadius(minOf(w, h) / 2, minOf(w, h) / 2))
		}
	}
	Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
		for (l in letters) Text(l, Modifier.weight(1f), color = Theme.colors.faint, style = Theme.text(10.5f), textAlign = TextAlign.Center, maxLines = 1)
	}
}

/** a line through the day; 0 is no value and breaks the line */
@Composable
fun Chart(values: List<Double>, color: Color, height: Int = 64, low: Double? = null) {
	Canvas(Modifier.padding(top = 8.dp).fillMaxWidth().height(height.dp)) {
		val shown = values.filter { it > 0 }
		if (shown.isEmpty() || values.size < 2) return@Canvas
		val lo = low ?: (shown.min() - 2)
		val hi = shown.max() + 2
		val path = Path()
		var started = false
		values.forEachIndexed { i, v ->
			if (v <= 0) {
				started = false
				return@forEachIndexed
			}
			val x = i / (values.size - 1f) * size.width
			val y = size.height - ((v - lo) / (hi - lo)).toFloat().coerceIn(0f, 1f) * size.height
			if (!started) path.moveTo(x, y) else path.lineTo(x, y)
			started = true
		}
		drawPath(path, color, style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round))
	}
}

/** `.bar` */
@Composable
fun Meter(fill: Float, color: Color) {
	dev.pshell.lib.ui.KitBar(fill, Modifier.padding(top = 8.dp).fillMaxWidth(), color)
}

@Composable
fun Label(text: String) {
	Text(text, Modifier.padding(start = 4.dp, top = 12.dp, bottom = 10.dp), color = Theme.colors.fg, style = Theme.text(17f, 700, (-0.3).sp))
}

@Composable
fun Muted(text: String, modifier: Modifier = Modifier) {
	Text(text, modifier, color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 3, overflow = TextOverflow.Ellipsis)
}

/** Nothing to show: an icon and a line in the middle. */
@Composable
fun Empty(icon: String, text: String, action: (@Composable () -> Unit)? = null) {
	Column(Modifier.fillMaxWidth().padding(vertical = 36.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
		Glyph(icon, 40f, Theme.colors.faint)
		Text(text, color = Theme.colors.muted, style = Theme.text(14f), textAlign = TextAlign.Center)
		action?.invoke()
	}
}

/** `.sl`: a small heading in a sheet */
@Composable
fun SheetLabel(text: String) {
	Text(text, Modifier.padding(top = 4.dp, bottom = 8.dp), color = Theme.colors.muted, style = Theme.text(12.5f, 600))
}
