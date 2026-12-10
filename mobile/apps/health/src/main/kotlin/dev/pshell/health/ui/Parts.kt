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
val sleepRing = Color(0xFF8F80E8)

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
	Row(Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, top = 10.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
		if (back != null) dev.pshell.lib.ui.IconBtn("chevron_left", back)
		Text(title, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(if (back != null) 22f else 26f, 700, (-0.4).sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
		trailing()
	}
}

/** `.card` */
@Composable
fun Panel(tight: Boolean = false, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
	Column(
		modifier.padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(Theme.colors.surface)
			.then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
			.padding(horizontal = if (tight) 10.dp else 16.dp, vertical = if (tight) 6.dp else 14.dp),
		content = content,
	)
}

/** `.ctop`: a big number with its line, something at the end */
@Composable
fun CardTop(value: String, line: String, end: @Composable RowScope.() -> Unit = {}) {
	Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		Text(value, color = Theme.colors.fg, style = Theme.text(22f, 700, (-0.4).sp), maxLines = 1)
		Text(line, Modifier.weight(1f).padding(bottom = 3.dp), color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		end()
	}
}

/** `.chip` that can be on; [pink] the headache's */
@Composable
fun Pill(text: String, on: Boolean = false, icon: String? = null, pink: Boolean = false, onClick: () -> Unit = {}) {
	val accent = if (pink) Theme.colors.pink else Theme.colors.primary
	Row(
		Modifier.height(34.dp).clip(CircleShape).background(if (on) accent.copy(alpha = 0.16f) else Theme.colors.surface2).clickable(onClick = onClick).padding(horizontal = 13.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
	) {
		if (icon != null) Glyph(icon, 16f, if (on) accent else Theme.colors.fg)
		if (text.isNotEmpty()) Text(text, color = if (on) accent else Theme.colors.fg, style = Theme.text(13f, if (on) 600 else 400), maxLines = 1)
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

/** `.sw` */
@Composable
fun Switch(on: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
	val track = if (on) Theme.colors.primary else Theme.colors.surface3
	Box(
		Modifier.size(44.dp, 26.dp).clip(CircleShape).background(track.copy(alpha = if (enabled) 1f else 0.45f))
			.clickable(enabled = enabled) { onChange(!on) }.padding(3.dp),
		contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart,
	) {
		Box(Modifier.size(20.dp).clip(CircleShape).background(if (on) Theme.colors.onPrimary else Theme.colors.muted))
	}
}

/** `.brk`: an icon, a line with a muted one under it, something at the end */
@Composable
fun Line(icon: String?, title: String, sub: String = "", onClick: (() -> Unit)? = null, end: @Composable RowScope.() -> Unit = {}) {
	Row(
		Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 6.dp, vertical = 9.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		if (icon != null) Glyph(icon, 19f, Theme.colors.muted)
		Column(Modifier.weight(1f)) {
			Text(title, color = Theme.colors.fg, style = Theme.text(14f), maxLines = 1, overflow = TextOverflow.Ellipsis)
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
		"tonal" -> Theme.colors.surface3 to Theme.colors.fg
		else -> Theme.colors.primary to Theme.colors.onPrimary
	}
	Row(
		modifier.height(height.dp).clip(RoundedCornerShape(18.dp)).background(bg).clickable(onClick = onClick).padding(horizontal = 16.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
	) {
		if (icon != null) {
			Glyph(icon, 19f, fg)
			Spacer(Modifier.width(8.dp))
		}
		Text(text, color = fg, style = Theme.text(14f, 600), maxLines = 1)
	}
}

/** `.facts`: numbers in a row, each with its small line */
@Composable
fun Facts(vararg facts: Pair<String, String>) {
	Row(Modifier.padding(bottom = 12.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		for ((value, label) in facts) {
			Column(Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).background(Theme.colors.surface).padding(horizontal = 12.dp, vertical = 10.dp)) {
				Text(value, color = Theme.colors.fg, style = Theme.text(17f, 700), maxLines = 1)
				Text(label, color = Theme.colors.muted, style = Theme.text(11f), maxLines = 1, overflow = TextOverflow.Ellipsis)
			}
		}
	}
}

/** a progress ring, 0…1 */
@Composable
fun RingArc(fill: Float, color: Color, modifier: Modifier = Modifier.size(70.dp), width: Float = 8f) {
	val track = Theme.colors.surface3
	Canvas(modifier) {
		val stroke = width.dp.toPx()
		val inset = stroke / 2
		val box = Size(size.width - stroke, size.height - stroke)
		drawArc(track, 0f, 360f, false, Offset(inset, inset), box, style = Stroke(stroke))
		val sweep = 360f * fill.coerceIn(0f, 1f)
		if (sweep > 0f) drawArc(color, -90f, sweep, false, Offset(inset, inset), box, style = Stroke(stroke, cap = StrokeCap.Round))
	}
}

/** `.ring`: a ring with its number and line */
@Composable
fun RingTile(modifier: Modifier, fill: Float, color: Color, value: String, line: String, onClick: (() -> Unit)? = null) {
	Column(
		modifier.clip(RoundedCornerShape(24.dp)).background(Theme.colors.surface).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
			.padding(top = 14.dp, bottom = 12.dp, start = 6.dp, end = 6.dp),
		horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp),
	) {
		RingArc(fill, color)
		Text(value, color = Theme.colors.fg, style = Theme.text(16f, 700), maxLines = 1)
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
			drawRoundRect(c, Offset(i * (w + gap), size.height - h), Size(w, h), CornerRadius(5.dp.toPx(), 5.dp.toPx()))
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
	Box(Modifier.padding(top = 8.dp).fillMaxWidth().height(6.dp).clip(CircleShape).background(Theme.colors.surface3)) {
		Box(Modifier.fillMaxWidth(fill.coerceIn(0f, 1f)).height(6.dp).clip(CircleShape).background(color))
	}
}

@Composable
fun Label(text: String) {
	Text(text, Modifier.padding(start = 6.dp, top = 4.dp, bottom = 8.dp), color = Theme.colors.muted, style = Theme.text(12.5f, 600))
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
