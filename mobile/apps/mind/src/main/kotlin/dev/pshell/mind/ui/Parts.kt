package dev.pshell.mind.ui

import dev.pshell.lib.ui.Lang
import dev.pshell.lib.ui.tr
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

// The pieces of docs/mockups/mind-app.html that :lib:ui does not have.

// one calm scale, no red/green judgement: indigo, blue, sand, sage, warm yellow (redesign)
private val MOOD_COLORS = listOf(Color(0xFF7F86C9), Color(0xFF8FB3D9), Color(0xFFC9C3AE), Color(0xFFB5D98C), Color(0xFFFFD27A))
private val INK = Color(0xFF1A120C)

fun moodColor(mood: Int): Color = MOOD_COLORS[(mood - 1).coerceIn(0, 4)]

/** `.face`: the mood as a face in its colour (1 awful … 5 great) */
@Composable
fun Face(mood: Int, size: Dp, modifier: Modifier = Modifier, alpha: Float = 1f) {
	Canvas(modifier.size(size)) {
		val u = this.size.width / 24f
		val m = mood.coerceIn(1, 5)
		drawCircle(moodColor(m).copy(alpha = alpha), radius = 11 * u, center = Offset(12 * u, 12 * u))
		drawCircle(INK.copy(alpha = alpha), radius = 1.35f * u, center = Offset(8.6f * u, 9.6f * u))
		drawCircle(INK.copy(alpha = alpha), radius = 1.35f * u, center = Offset(15.4f * u, 9.6f * u))
		val path = Path()
		when (m) {
			1 -> { path.moveTo(8 * u, 17.5f * u); path.quadraticTo(12 * u, 13 * u, 16 * u, 17.5f * u) }
			2 -> { path.moveTo(8.5f * u, 16.5f * u); path.quadraticTo(12 * u, 14.3f * u, 15.5f * u, 16.5f * u) }
			3 -> { path.moveTo(8.5f * u, 15.5f * u); path.lineTo(15.5f * u, 15.5f * u) }
			4 -> { path.moveTo(8.5f * u, 14.5f * u); path.quadraticTo(12 * u, 17.5f * u, 15.5f * u, 14.5f * u) }
			else -> { path.moveTo(7.5f * u, 13.8f * u); path.quadraticTo(12 * u, 19.5f * u, 16.5f * u, 13.8f * u); path.close() }
		}
		if (m == 5) drawPath(path, INK.copy(alpha = alpha), style = Fill)
		drawPath(path, INK.copy(alpha = alpha), style = Stroke(1.6f * u, cap = StrokeCap.Round))
	}
}

/** `.noface`: a day without a check-in */
@Composable
fun NoFace(size: Dp) {
	Canvas(Modifier.size(size)) {
		drawCircle(Color.Gray.copy(alpha = 0.35f), radius = this.size.width / 2 - 1.5f, style = Stroke(1.5.dp.toPx(), pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(6f, 6f))))
	}
}

/** `.body`: a scrolling column with the mockup's padding */
@Composable
fun Body(bottom: Dp = dev.pshell.lib.ui.DockSpace + 12.dp, content: @Composable ColumnScope.() -> Unit) {
	Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = bottom)), content = content)
}

/** the tab's title, large and editorial, with its buttons at the end */
@Composable
fun Head(title: String, trailing: @Composable RowScope.() -> Unit = {}) {
	Row(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
		dev.pshell.lib.ui.LargeTitle(title, Modifier.weight(1f))
		trailing()
	}
}

/** `.head.sub`: back (or close), an `h3` and something at the end */
@Composable
fun SubHead(title: String, icon: String = "arrow_left", onBack: () -> Unit, trailing: @Composable RowScope.() -> Unit = {}) {
	Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
		Box(Modifier.size(38.dp).clip(CircleShape).background(Theme.colors.surface2).clickable(onClick = onBack), contentAlignment = Alignment.Center) { Glyph(icon, 19f) }
		Text(title, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(19f, 700, (-0.3).sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
		trailing()
	}
}

/** `.chip.t` that can be on */
@Composable
fun Pick(text: String, on: Boolean, icon: String? = null, onClick: () -> Unit) {
	val fg = if (on) Theme.colors.primary else Theme.colors.fg
	Row(
		Modifier.height(32.dp).clip(CircleShape).background(if (on) Theme.colors.primarySoft else Theme.colors.surface2).clickable(onClick = onClick).padding(horizontal = 13.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
	) {
		if (icon != null) Glyph(icon, 15f, fg)
		if (text.isNotEmpty()) Text(text, color = fg, style = Theme.text(13f, if (on) 600 else 400), maxLines = 1)
	}
}

/** `.sw` */
@Composable
fun Switch(on: Boolean, onChange: (Boolean) -> Unit) {
	Box(
		Modifier.size(44.dp, 26.dp).clip(CircleShape).background(if (on) Theme.colors.primary else Theme.colors.surface3)
			.clickable(remember { MutableInteractionSource() }, null) { onChange(!on) },
	) {
		Box(
			Modifier.padding(start = if (on) 21.dp else 3.dp, top = 3.dp).size(20.dp).clip(CircleShape)
				.background(if (on) Theme.colors.onPrimary else Theme.colors.muted),
		)
	}
}

/** `.scale .dots`: 1–5, 0 for not given */
@Composable
fun Dots(value: Int, onChange: (Int) -> Unit) {
	Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
		for (i in 1..5) Box(
			Modifier.size(22.dp).clip(CircleShape).background(if (i <= value) Theme.colors.primary else Theme.colors.surface3)
				.clickable { onChange(if (value == i) 0 else i) },
		)
	}
}

/** A text field without a frame, with a muted placeholder. */
@Composable
fun Area(
	value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier, size: Float = 15f,
	single: Boolean = false, minHeight: Dp = 0.dp,
) {
	Box(modifier.heightIn(min = minHeight)) {
		if (value.isEmpty()) Text(placeholder, color = Theme.colors.faint, style = Theme.text(size).copy(lineHeight = (size * 1.45f).sp))
		BasicTextField(
			value, onChange, Modifier.fillMaxWidth(), singleLine = single,
			textStyle = Theme.text(size).copy(color = Theme.colors.fg, lineHeight = (size * 1.45f).sp), cursorBrush = SolidColor(Theme.colors.primary),
			keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
		)
	}
}

/** A box on `surface` with the mockup's rounding */
@Composable
fun Tile(modifier: Modifier = Modifier, radius: Dp = 18.dp, padding: PaddingValues = PaddingValues(horizontal = 14.dp, vertical = 12.dp), content: @Composable ColumnScope.() -> Unit) {
	Column(modifier.fillMaxWidth().clip(RoundedCornerShape(radius)).background(Theme.colors.surface).padding(padding), content = content)
}

/** `.scrim` + `.sheet` over the screen */
@Composable
fun BoxScope.Sheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
	BackHandler(onBack = onDismiss)
	Box(Modifier.matchParentSize().background(Color.Black.copy(alpha = 0.55f)).clickable(remember { MutableInteractionSource() }, null, onClick = onDismiss))
	Column(
		Modifier.align(Alignment.BottomCenter).fillMaxWidth().clip(RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp)).background(Theme.colors.surface)
			.clickable(remember { MutableInteractionSource() }, null) {}.navigationBarsPadding().padding(start = 22.dp, end = 22.dp, top = 12.dp, bottom = 30.dp),
	) {
		Box(Modifier.align(Alignment.CenterHorizontally).padding(bottom = 18.dp).size(36.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(Theme.colors.line))
		content()
	}
}

/** `.label` without the top gap of the first one */
@Composable
fun Small(text: String, modifier: Modifier = Modifier) {
	Text(text, modifier, color = Theme.colors.muted, style = Theme.text(11.5f, 600))
}

@Composable
fun Spread() = Spacer(Modifier.width(1.dp))

private fun dayFormat() = DateTimeFormatter.ofPattern(if (Lang.de) "EEE, d. MMM" else "EEE d MMM", Lang.locale)
private fun longFormat() = DateTimeFormatter.ofPattern(if (Lang.de) "EEEE, d. MMMM" else "EEEE, d MMMM", Lang.locale)
private val CLOCK = DateTimeFormatter.ofPattern("HH:mm")

fun dayLabel(day: LocalDate, today: LocalDate = LocalDate.now()): String = when (day) {
	today -> tr("Today")
	today.minusDays(1) -> tr("Yesterday")
	else -> day.format(dayFormat())
}

fun shortDay(day: LocalDate): String = day.format(dayFormat())
fun longDay(day: LocalDate): String = day.format(longFormat())

/** the check-in slot as shown */
fun slotLabel(slot: dev.pshell.mind.data.Slot): String = if (slot == dev.pshell.mind.data.Slot.Morning) tr("Morning") else tr("Evening")

fun checkInTitle(slot: dev.pshell.mind.data.Slot): String = if (slot == dev.pshell.mind.data.Slot.Morning) tr("Morning check-in") else tr("Evening check-in")
fun clock(at: Long): String = java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()).format(CLOCK)
