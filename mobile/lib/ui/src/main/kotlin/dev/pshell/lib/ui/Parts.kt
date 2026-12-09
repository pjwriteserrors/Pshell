package dev.pshell.lib.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// The pieces of docs/mockups/pcore-app.html, one composable per CSS class.

@Composable
fun Glyph(name: String, size: Float, color: Color = Theme.colors.fg, modifier: Modifier = Modifier) {
	Text(Icons[name], modifier, color = color, style = Theme.text(size).copy(fontFamily = Theme.symbols, lineHeight = size.sp))
}

enum class DotState { On, Off, Warn }

/** `.dot` */
@Composable
fun Dot(state: DotState) {
	val color = when (state) {
		DotState.On -> Theme.colors.green
		DotState.Off -> Theme.colors.faint
		DotState.Warn -> Theme.colors.amber
	}
	Box(Modifier.size(8.dp).clip(CircleShape).background(color))
}

/** `.card` / `.card.tight` */
@Composable
fun Card(tight: Boolean = false, modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
	Column(
		modifier.padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Theme.colors.surface).padding(if (tight) 6.dp else 16.dp),
		verticalArrangement = Arrangement.spacedBy(if (tight) 2.dp else 0.dp),
		content = content,
	)
}

/** `.label` */
@Composable
fun Label(text: String) {
	Text(text, Modifier.padding(start = 4.dp, end = 4.dp, top = 14.dp, bottom = 8.dp), color = Theme.colors.muted, style = Theme.text(12f, 600, 0.3.sp))
}

/** `.head` with an `h2` */
@Composable
fun Head(title: String, trailing: @Composable RowScope.() -> Unit = {}) {
	Row(Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, top = 8.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
		Text(title, color = Theme.colors.fg, style = Theme.text(26f, 700, (-0.5).sp))
		Spacer(Modifier.weight(1f))
		trailing()
	}
}

/** `.iconbtn` */
@Composable
fun IconBtn(icon: String, onClick: () -> Unit) {
	Box(Modifier.size(38.dp).clip(CircleShape).background(Theme.colors.surface2).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
		Glyph(icon, 19f)
	}
}

/** `.chip` */
@Composable
fun Chip(text: String, icon: String? = null, iconColor: Color = Theme.colors.fg) {
	Row(
		Modifier.height(28.dp).clip(CircleShape).background(Theme.colors.surface2).padding(horizontal = 11.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
	) {
		if (icon != null) Glyph(icon, 15f, iconColor)
		Text(text, color = Theme.colors.fg, style = Theme.text(12.5f), maxLines = 1)
	}
}

/** `.btn.primary` / `.btn.tonal` */
@Composable
fun Btn(
	text: String, onClick: () -> Unit, modifier: Modifier = Modifier, primary: Boolean = true, icon: String? = null,
	height: Dp = 44.dp, size: Float = 14.5f, padding: Dp = 20.dp, enabled: Boolean = true,
) {
	// dimmed through the colours, not a graphics layer: a layer whose alpha
	// went from 0.5 back to 1 seemed to leave the enabled button undrawn on
	// the phone (calendar Save, 2026-12-09)
	val dim = if (enabled) 1f else 0.5f
	val background = (if (primary) Theme.colors.primary else Theme.colors.surface3).let { it.copy(alpha = it.alpha * dim) }
	val foreground = (if (primary) Theme.colors.onPrimary else Theme.colors.fg).let { it.copy(alpha = it.alpha * dim) }
	Row(
		modifier.height(height).clip(CircleShape).background(background).clickable(enabled = enabled, onClick = onClick)
			.padding(horizontal = padding),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
	) {
		if (icon != null) Glyph(icon, 18f, foreground)
		Text(text, color = foreground, style = Theme.text(size, 600), maxLines = 1)
	}
}

/** `.bar` */
@Composable
fun Bar(fill: Float, modifier: Modifier = Modifier, color: Color = Theme.colors.primary) {
	Box(modifier.height(6.dp).clip(RoundedCornerShape(3.dp)).background(Theme.colors.surface3)) {
		Box(Modifier.fillMaxHeight().fillMaxWidth(fill.coerceIn(0f, 1f)).clip(RoundedCornerShape(3.dp)).background(color))
	}
}

/** `.li`: an icon tile, two lines and something at the end. */
@Composable
fun ListRow(
	icon: String,
	title: String,
	modifier: Modifier = Modifier,
	iconColor: Color = Theme.colors.fg,
	subtitle: (@Composable RowScope.() -> Unit)? = null,
	onClick: (() -> Unit)? = null,
	onLongClick: (() -> Unit)? = null,
	padding: PaddingValues = PaddingValues(horizontal = 10.dp, vertical = 11.dp),
	end: @Composable RowScope.() -> Unit = {},
) {
	val click = if (onClick != null || onLongClick != null) Modifier.combinedClickable(onClick = onClick ?: {}, onLongClick = onLongClick) else Modifier
	Row(
		modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).then(click).padding(padding),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Box(Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(Theme.colors.surface2), contentAlignment = Alignment.Center) {
			Glyph(icon, 21f, iconColor)
		}
		Column(Modifier.weight(1f)) {
			Text(title, color = Theme.colors.fg, style = Theme.text(15f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
			if (subtitle != null) Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), content = subtitle)
		}
		end()
	}
}

/** The muted second line of a `.li`. */
@Composable
fun Sub(text: String) {
	Text(text, color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** `.li .end`: a chevron */
@Composable
fun Chevron() = Glyph("chevron_right", 20f, Theme.colors.faint)

/** `.dev .badge` */
@Composable
fun Badge(text: String) {
	Text(
		text, Modifier.clip(CircleShape).background(Theme.colors.surface3).padding(horizontal = 8.dp, vertical = 2.dp),
		color = Theme.colors.muted, style = Theme.text(11f),
	)
}

/** `.state.up` / `.state.warn` (and a red one for down) */
@Composable
fun StatePill(text: String, color: Color) {
	Text(
		text, Modifier.clip(CircleShape).background(color.copy(alpha = 0.14f)).padding(horizontal = 9.dp, vertical = 3.dp),
		color = color, style = Theme.text(11.5f),
	)
}

/** `.words`: the six words of a device key, three a row */
@Composable
fun WordGrid(words: List<String>, modifier: Modifier = Modifier) {
	Column(modifier, verticalArrangement = Arrangement.spacedBy(8.dp)) {
		words.chunked(3).forEach { row ->
			Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				row.forEach { word ->
					Box(Modifier.weight(1f).clip(RoundedCornerShape(14.dp)).background(Theme.colors.surface2).padding(vertical = 11.dp), contentAlignment = Alignment.Center) {
						Text(word, color = Theme.colors.fg, style = Theme.text(15f, 600, 0.5.sp).copy(fontFamily = Theme.mono))
					}
				}
			}
		}
	}
}

@Composable
fun Gap(height: Dp) = Spacer(Modifier.height(height))

@Composable
fun HGap(width: Dp) = Spacer(Modifier.width(width))
