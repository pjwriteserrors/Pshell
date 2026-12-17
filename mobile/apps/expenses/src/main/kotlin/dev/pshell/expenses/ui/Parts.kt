package dev.pshell.expenses.ui

import dev.pshell.lib.ui.tr
import android.app.DatePickerDialog
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.expenses.data.MonthSum
import dev.pshell.expenses.data.Say
import dev.pshell.expenses.data.Segment
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Palette
import dev.pshell.lib.ui.Theme
import kotlinx.coroutines.launch
import java.time.LocalDate

// The pieces of docs/mockups/expenses-app.html that :lib:ui does not have, one per CSS class.

/** a group's colour (`#rrggbb` of core), readable on the background; else one of the palette's by its place */
fun groupColor(hex: String, palette: Palette, index: Int = 0): Color {
	val own = Palette.parse(hex)
	if (own != null && Palette.contrast(own, palette.bg) >= 2.2f) return own
	val roles = listOf(palette.blue, palette.pink, palette.green, palette.amber, palette.cyan, palette.primary)
	return roles[((index % roles.size) + roles.size) % roles.size]
}

/** `.body`: a scrolling column with the mockup's padding, pulled down to refresh. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Body(onRefresh: (suspend () -> Unit)? = null, bottom: Dp = dev.pshell.lib.ui.DockSpace + 12.dp, content: @Composable ColumnScope.() -> Unit) {
	var refreshing by remember { mutableStateOf(false) }
	val scope = rememberCoroutineScope()
	val column = @Composable {
		Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = bottom)), content = content)
	}
	if (onRefresh == null) column() else PullToRefreshBox(refreshing, onRefresh = {
		refreshing = true
		scope.launch {
			runCatching { onRefresh() }
			refreshing = false
		}
	}, Modifier.fillMaxSize()) { column() }
}

/** `.head` of a page: back (or close), an h2 of 22, what is at the end. */
@Composable
fun PageHead(title: String, onBack: () -> Unit, icon: String = "arrow_left", trailing: @Composable RowScope.() -> Unit = {}) {
	// the kit's BackHeader, with room for more than one thing on the right
	Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(top = 4.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		dev.pshell.lib.ui.HeaderIcon(if (icon == "chevron_left") "arrow_left" else icon, onBack, ghost = true)
		Text(title, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(20f, 700, (-0.4).sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
		trailing()
	}
}

/** `.chip` that can be on (`.chip.on`), or red (Delete) */
@Composable
fun Pill(text: String, on: Boolean = false, icon: String? = null, color: Color? = null, modifier: Modifier = Modifier, onClick: () -> Unit) {
	val fg = color ?: if (on) Theme.colors.primary else Theme.colors.fg
	Row(
		modifier.height(28.dp).clip(CircleShape).background(if (on) Theme.colors.primarySoft else Theme.colors.surface2).clickable(onClick = onClick).padding(horizontal = 11.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
	) {
		if (icon != null) Glyph(icon, 15f, fg)
		if (text.isNotEmpty()) Text(text, color = fg, style = Theme.text(12.5f, if (on) 600 else 400), maxLines = 1)
	}
}

/** `.opt`: chips that wrap */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun Opt(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
	androidx.compose.foundation.layout.FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
}

/** `.sw` */
@Composable
fun Switch(on: Boolean, scale: Float = 0.8f, onChange: (Boolean) -> Unit) {
	Box(
		Modifier.size((46 * scale).dp, (28 * scale).dp).clip(CircleShape).background(if (on) Theme.colors.primary else Theme.colors.surface3)
			.clickable { onChange(!on) },
	) {
		Box(
			Modifier.padding(start = ((if (on) 22 else 4) * scale).dp, top = (4 * scale).dp).size((20 * scale).dp).clip(CircleShape)
				.background(if (on) Theme.colors.onPrimary else Theme.colors.faint),
		)
	}
}

/** `.card.mini`: compact rows, a line between them */
@Composable
fun Mini(content: @Composable ColumnScope.() -> Unit) {
	Column(Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Theme.colors.surface).padding(horizontal = 12.dp, vertical = 2.dp), content = content)
}

/** `.mini .m`: an icon, a key, its value or a control at the end; a line over all but the first */
@Composable
fun MiniRow(key: String, value: String? = null, icon: String? = null, first: Boolean = false, valueColor: Color? = null, onClick: (() -> Unit)? = null, end: @Composable RowScope.() -> Unit = {}) {
	Column {
		if (!first) Box(Modifier.fillMaxWidth().height(1.dp).background(Theme.colors.line))
		Row(
			Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(vertical = 9.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
		) {
			if (icon != null) Glyph(icon, 18f, Theme.colors.muted)
			Text(key, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(13.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
			if (value != null) Text(value, color = valueColor ?: Theme.colors.muted, style = Theme.text(13f, if (valueColor == Theme.colors.fg) 600 else 400), maxLines = 1)
			end()
		}
	}
}

/** `.grow .ic`: the icon tile, tinted in the group's colour (plain without one) */
@Composable
fun Tile(icon: String, color: Color? = null, size: Dp = 42.dp) {
	Box(
		Modifier.size(size).clip(RoundedCornerShape(14.dp)).background(color?.copy(alpha = 0.16f) ?: Theme.colors.surface2),
		contentAlignment = Alignment.Center,
	) { Glyph(icon, size.value / 2f, color ?: Theme.colors.fg) }
}

/** `.grow`: an icon, two lines, an amount (and what it is of) */
@Composable
fun GroupRow(
	icon: String, title: String, line: (@Composable RowScope.() -> Unit)?, amount: String, of: String? = null, color: Color? = null,
	dim: Boolean = false, onClick: (() -> Unit)? = null, end: (@Composable RowScope.() -> Unit)? = null,
) {
	Row(
		Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
			.alpha(if (dim) 0.55f else 1f).padding(horizontal = 10.dp, vertical = 11.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Tile(icon, color)
		Column(Modifier.weight(1f)) {
			Text(title, color = Theme.colors.fg, style = Theme.text(15f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
			if (line != null) Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), content = line)
		}
		if (end != null) end()
		else Column(horizontalAlignment = Alignment.End) {
			Text(amount, color = Theme.colors.fg, style = Theme.text(15f, 700), maxLines = 1)
			if (of != null) Text(tr("of %s", of), color = Theme.colors.muted, style = Theme.text(11.5f, 500), maxLines = 1)
		}
	}
}

/** `.grow .t2` text */
@Composable
fun Line(text: String) {
	Text(text, color = Theme.colors.muted, style = Theme.text(12f), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

enum class TagKind { Plain, Warn, Bad }

/** `.tag`, `.tag.warn`, `.tag.bad` */
@Composable
fun Tag(text: String, kind: TagKind = TagKind.Plain) {
	val (bg, fg) = when (kind) {
		TagKind.Warn -> Theme.colors.amber.copy(alpha = 0.16f) to Theme.colors.amber
		TagKind.Bad -> Theme.colors.red.copy(alpha = 0.16f) to Theme.colors.red
		TagKind.Plain -> Theme.colors.surface3 to Theme.colors.muted
	}
	Text(text, Modifier.clip(RoundedCornerShape(5.dp)).background(bg).padding(horizontal = 6.dp, vertical = 1.dp), color = fg, style = Theme.text(10.5f, 700), maxLines = 1)
}

/** `.stack`: parts in their colours, the rest empty */
@Composable
fun Stack(parts: List<Pair<Float, Color>>, modifier: Modifier = Modifier, height: Dp = 12.dp) {
	Row(modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(height / 2)), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
		val used = parts.sumOf { it.first.toDouble() }.toFloat().coerceAtMost(1f)
		for ((fraction, color) in parts) if (fraction > 0.002f) Box(Modifier.weight(fraction).fillMaxHeight().background(color))
		if (used < 0.999f) Box(Modifier.weight(1f - used).fillMaxHeight().background(Theme.colors.surface3))
	}
}

@Composable
fun stackOf(segments: List<Segment>): List<Pair<Float, Color>> {
	val palette = Theme.colors
	return segments.mapIndexed { index, s -> s.fraction to groupColor(s.color, palette, index) }
}

/** `.months`: twelve bars, this month in amber */
@Composable
fun Months(months: List<MonthSum>, heights: List<Float>) {
	Row(Modifier.fillMaxWidth().height(78.dp), horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.Bottom) {
		months.forEachIndexed { index, month ->
			val now = index == months.lastIndex
			Column(Modifier.weight(1f).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp, Alignment.Bottom)) {
				Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.BottomCenter) {
					Box(
						Modifier.fillMaxWidth().fillMaxHeight(heights.getOrElse(index) { 0f }.coerceIn(0.02f, 1f))
							.clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp, bottomStart = 2.dp, bottomEnd = 2.dp))
							.background(if (now) Theme.colors.amber else Theme.colors.primary.copy(alpha = 0.75f)),
					)
				}
				Text(Say.monthLetter(month.month), color = Theme.colors.faint, style = Theme.text(9.5f), maxLines = 1)
			}
		}
	}
}

/** `.field`: a small label over a bold value; tapped to change */
@Composable
fun FieldBox(label: String, value: String, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
	Column(
		modifier.padding(bottom = 8.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Theme.colors.surface)
			.then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 14.dp, vertical = 10.dp),
	) {
		Text(label, color = Theme.colors.muted, style = Theme.text(11f), maxLines = 1)
		Text(value.ifEmpty { "–" }, color = if (value.isEmpty()) Theme.colors.faint else Theme.colors.fg, style = Theme.text(16f, 700), maxLines = 1, overflow = TextOverflow.Ellipsis)
	}
}

/** `.field` to type in */
@Composable
fun FieldInput(label: String, value: String, onChange: (String) -> Unit, modifier: Modifier = Modifier, keyboard: KeyboardType = KeyboardType.Text, suffix: String? = null) {
	Column(modifier.padding(bottom = 8.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Theme.colors.surface).padding(horizontal = 14.dp, vertical = 10.dp)) {
		Text(label, color = Theme.colors.muted, style = Theme.text(11f), maxLines = 1)
		Row(verticalAlignment = Alignment.CenterVertically) {
			BasicTextField(
				value, onChange, Modifier.weight(1f), singleLine = true, textStyle = Theme.text(16f, 700).copy(color = Theme.colors.fg),
				cursorBrush = SolidColor(Theme.colors.primary), keyboardOptions = KeyboardOptions(keyboardType = keyboard, imeAction = ImeAction.Next),
			)
			if (suffix != null) Text(suffix, color = Theme.colors.muted, style = Theme.text(16f, 700))
		}
	}
}

/** `.two`: two fields side by side */
@Composable
fun Two(left: @Composable (Modifier) -> Unit, right: @Composable (Modifier) -> Unit) {
	Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		left(Modifier.weight(1f))
		right(Modifier.weight(1f))
	}
}

/** `.fab` */
@Composable
fun BoxScope.Fab(text: String, icon: String = "plus", onClick: () -> Unit) {
	Row(
		Modifier.align(Alignment.BottomEnd).padding(end = 18.dp, bottom = 18.dp).navigationBarsPadding().height(56.dp).clip(RoundedCornerShape(20.dp))
			.background(Theme.colors.primary).clickable(onClick = onClick).padding(horizontal = 20.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
	) {
		Glyph(icon, 22f, Theme.colors.onPrimary)
		Text(text, color = Theme.colors.onPrimary, style = Theme.text(14.5f, 600))
	}
}

/** `.mem .av`: a member's initials on a colour */
@Composable
fun Avatar(user: String, color: Color, size: Dp = 38.dp) {
	Box(Modifier.size(size).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
		Text(Say.initials(user), color = Color(0xFF1D0F08), style = Theme.text(14f, 700))
	}
}

/** a colour to pick, ringed when on */
@Composable
fun Swatch(color: Color, on: Boolean, onClick: () -> Unit) {
	Box(
		Modifier.size(34.dp).clip(CircleShape).then(if (on) Modifier.border(2.dp, Theme.colors.fg, CircleShape) else Modifier)
			.padding(if (on) 4.dp else 0.dp).clip(CircleShape).background(color).clickable(remember { MutableInteractionSource() }, null, onClick = onClick),
	)
}

/** One of a few (`.opt .chip`) in a dialog. */
@Composable
fun <T> Choose(title: String, options: List<T>, selected: T, label: (T) -> String, onDismiss: () -> Unit, onPick: (T) -> Unit) =
	dev.pshell.lib.ui.PickSheet(title, options, selected, label, onPick, onDismiss)

/** The app's dialogs as the one sheet: [title], [content], then [dismiss] | [confirm]. */
@Composable
fun Ask(
	title: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit, dismiss: String? = tr("Cancel"),
	enabled: Boolean = true, onDismissButton: (() -> Unit)? = null, content: (@Composable () -> Unit)? = null,
) {
	dev.pshell.lib.ui.KitSheet(onDismiss, title) {
		if (content != null) Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }
		Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			if (dismiss != null) Btn(dismiss, onDismissButton ?: onDismiss, Modifier.weight(1f), primary = false)
			Btn(confirm, onConfirm, Modifier.weight(1f), enabled = enabled)
		}
	}
}

/** `.lk`: the one row into the app that owns a feature */
@Composable
fun LinkRow(icon: String, text: String, app: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
	Row(
		modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Theme.colors.surface).clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 13.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
	) {
		Glyph(icon, 19f, Theme.colors.primary)
		Text(text, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14.5f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
		Text(app, color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1)
		Glyph("chevron_right", 18f, Theme.colors.faint)
	}
}

/** A number in a dialog ("Net income a month", a member's share). */
@Composable
fun AskNumber(title: String, value: Double?, suffix: String, onDismiss: () -> Unit, allowEmpty: Boolean = false, onDone: (Double?) -> Unit) {
	var text by remember { mutableStateOf(value?.let(Say::plain).orEmpty()) }
	val number = text.trim().replace(',', '.').toDoubleOrNull()
	Ask(title, tr("Save"), {
		if (number != null || (allowEmpty && text.isBlank())) {
			onDone(number)
			onDismiss()
		}
	}, onDismiss, enabled = number != null || (allowEmpty && text.isBlank())) {
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Field(text, { text = it }, "0", Modifier.weight(1f), keyboard = KeyboardType.Decimal)
			Text(suffix, color = Theme.colors.muted, style = Theme.text(16f, 600))
		}
	}
}

fun pickDate(context: Context, of: LocalDate?, set: (LocalDate) -> Unit) {
	val day = of ?: LocalDate.now()
	DatePickerDialog(context, { _, y, m, d -> set(LocalDate.of(y, m + 1, d)) }, day.year, day.monthValue - 1, day.dayOfMonth).show()
}

@Composable
fun Gap(height: Dp) = Spacer(Modifier.height(height))

@Composable
fun HGap(width: Dp) = Spacer(Modifier.width(width))
