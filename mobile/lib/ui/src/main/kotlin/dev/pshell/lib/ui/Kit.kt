package dev.pshell.lib.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.GenericShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * The redesign's pieces (docs/mockups/redesign/kit.css). Sizes are the
 * mockup's px as dp/sp. The app's accent is the palette's primary
 * (PshellTheme(palette, accent)), so `Theme.colors.primary` is `--app`.
 */

/** `--app-soft` */
val Palette.accentSoft: Color get() = primary.copy(alpha = 0.16f)

/** a colour mixed into the surface, like `color-mix(in oklab, c t%, surface)` */
fun Palette.tint(color: Color, amount: Float): Color = color.copy(alpha = amount).compositeOver(surface)

// ── shapes ──────────────────────────────────────────────────────────────

/** `.sh-squircle` */
val SquircleShape: Shape = RoundedCornerShape(36)

/** `.sh-cookie`: the twelve-scallop shape of the one main action */
val CookieShape: Shape = GenericShape { size, _ ->
	val points = listOf(
		50 to 0, 61 to 8, 75 to 4, 80 to 18, 94 to 22, 92 to 37, 100 to 50, 92 to 63, 94 to 78, 80 to 82, 75 to 96, 61 to 92,
		50 to 100, 39 to 92, 25 to 96, 20 to 82, 6 to 78, 8 to 63, 0 to 50, 8 to 37, 6 to 22, 20 to 18, 25 to 4, 39 to 8,
	)
	points.forEachIndexed { index, (x, y) ->
		val px = size.width * x / 100f
		val py = size.height * y / 100f
		if (index == 0) moveTo(px, py) else lineTo(px, py)
	}
	close()
}

// ── type ────────────────────────────────────────────────────────────────

/** `.large`: the screen's editorial title */
@Composable
fun LargeTitle(text: String, modifier: Modifier = Modifier) {
	Text(text, modifier.padding(start = 2.dp, top = 8.dp, bottom = 4.dp), color = Theme.colors.fg, style = Theme.text(34f, 750, (-1.1).sp).copy(lineHeight = 36.sp), maxLines = 2)
}

/** `.kicker`: a small accent line above a title */
@Composable
fun Kicker(text: String, modifier: Modifier = Modifier) {
	Text(text.uppercase(), modifier.padding(start = 2.dp, top = 4.dp), color = Theme.colors.primary, style = Theme.text(12.5f, 600, 0.3.sp), maxLines = 1)
}

/** `.sect`: a section head with an optional action on the right */
@Composable
fun Section(title: String, modifier: Modifier = Modifier, action: String? = null, onAction: (() -> Unit)? = null) {
	Row(modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 22.dp, bottom = 10.dp), verticalAlignment = Alignment.Bottom) {
		Text(title, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(17f, 700, (-0.3).sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
		if (action != null) Text(
			action, Modifier.clip(CircleShape).then(if (onAction != null) Modifier.clickable(onClick = onAction) else Modifier).padding(horizontal = 4.dp),
			color = Theme.colors.primary, style = Theme.text(13f, 600),
		)
	}
}

/** `.big` / `.mid`: the screen's most important number, with a small unit */
@Composable
fun BigNumber(value: String, modifier: Modifier = Modifier, unit: String? = null, size: Float = 40f, color: Color = Theme.colors.fg) {
	Row(modifier, verticalAlignment = Alignment.Bottom) {
		Text(value, color = color, style = Theme.text(size, 750, (-size * 0.035f).sp).copy(lineHeight = (size * 1.02f).sp), maxLines = 1)
		if (unit != null) Text(unit, Modifier.padding(start = 3.dp, bottom = (size * 0.1f).dp), color = Theme.colors.muted, style = Theme.text((size * 0.4f).coerceIn(11f, 16f), 600), maxLines = 1)
	}
}

/** `.card .lbl`: a small muted label with an optional icon */
@Composable
fun Label(text: String, modifier: Modifier = Modifier, icon: String? = null, color: Color = Theme.colors.muted) {
	Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
		if (icon != null) Glyph(icon, 16f, color)
		Text(text, color = color, style = Theme.text(12.5f, 550), maxLines = 1, overflow = TextOverflow.Ellipsis)
	}
}

// ── cards ───────────────────────────────────────────────────────────────

enum class CardLook { Plain, Flat, Tint, Solid }

/** `.card` (Plain), `.card.flat`, `.card.tint` (accent wash), `.card.solid` (accent) */
@Composable
fun KitCard(
	modifier: Modifier = Modifier,
	look: CardLook = CardLook.Plain,
	accent: Color = Theme.colors.primary,
	padding: Dp = 16.dp,
	onClick: (() -> Unit)? = null,
	content: @Composable ColumnScope.() -> Unit,
) {
	val c = Theme.colors
	val background = when (look) {
		CardLook.Plain -> Modifier.background(c.surface)
		CardLook.Flat -> Modifier.background(c.surface2)
		CardLook.Tint -> Modifier.background(Brush.linearGradient(listOf(c.tint(accent, 0.26f), c.surface), Offset.Zero, Offset(600f, 900f)))
		CardLook.Solid -> Modifier.background(accent)
	}
	Column(
		modifier.clip(RoundedCornerShape(26.dp)).then(background).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(padding),
		content = content,
	)
}

/** `.hero`: the "now / continue" card at the top of a home tab, washed in the accent */
@Composable
fun Hero(modifier: Modifier = Modifier, accent: Color = Theme.colors.primary, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
	val c = Theme.colors
	Column(
		modifier.fillMaxWidth().clip(RoundedCornerShape(30.dp))
			.background(Brush.radialGradient(listOf(c.tint(accent, 0.45f), c.tint(accent, 0.12f), c.surface), Offset.Zero, 1100f))
			.then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(20.dp),
		content = content,
	)
}

// ── state ───────────────────────────────────────────────────────────────

enum class Tone { Neutral, Ok, Warn, Bad, Accent }

/** `.pill` (.ok / .warn / .bad / .app) */
@Composable
fun KitPill(text: String, tone: Tone = Tone.Neutral, icon: String? = null, modifier: Modifier = Modifier) {
	val c = Theme.colors
	val color = when (tone) {
		Tone.Neutral -> c.muted
		Tone.Ok -> c.green
		Tone.Warn -> c.amber
		Tone.Bad -> c.red
		Tone.Accent -> c.primary
	}
	val background = if (tone == Tone.Neutral) c.surface3 else color.copy(alpha = 0.16f)
	Row(
		modifier.height(24.dp).clip(CircleShape).background(background).padding(horizontal = 10.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
	) {
		if (icon != null) Glyph(icon, 14f, color)
		Text(text, color = color, style = Theme.text(12f, 600), maxLines = 1)
	}
}

/** `.toggle`: the expressive switch (the knob grows when on) */
@Composable
fun KitToggle(on: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
	val c = Theme.colors
	val track by animateColorAsState(if (on) c.primary else c.surface3, tween(Theme.Motion.medium), label = "track")
	val knob by animateDpAsState(if (on) 24.dp else 16.dp, tween(Theme.Motion.medium), label = "knob")
	val x by animateDpAsState(if (on) 24.dp else 8.dp, tween(Theme.Motion.medium), label = "x")
	Box(
		modifier.size(52.dp, 32.dp).clip(CircleShape).background(track.copy(alpha = if (enabled) 1f else 0.5f))
			.clickable(enabled = enabled) { onChange(!on) },
	) {
		Box(Modifier.offset(x = x, y = (32.dp - knob) / 2).size(knob).clip(CircleShape).background(if (on) c.onPrimary else c.faint))
	}
}

/** `.bar` (8 dp, rounded) */
@Composable
fun KitBar(fill: Float, modifier: Modifier = Modifier, color: Color = Theme.colors.primary, height: Dp = 8.dp) {
	val shown by animateFloatAsState(fill.coerceIn(0f, 1f), tween(Theme.Motion.extraLong, easing = Theme.Motion.standard), label = "bar")
	Box(modifier.height(height).clip(RoundedCornerShape(height / 2)).background(Theme.colors.surface3)) {
		Box(Modifier.fillMaxWidth(shown).height(height).clip(RoundedCornerShape(height / 2)).background(color))
	}
}

/**
 * `.ring`: progress rings that fill when they appear (Fitbit). Several
 * [parts] nest from the outside in; [content] sits in the middle.
 */
@Composable
fun Ring(
	parts: List<Pair<Float, Color>>,
	modifier: Modifier = Modifier,
	size: Dp = 84.dp,
	stroke: Dp = 10.dp,
	gap: Dp = 4.dp,
	track: Color = Theme.colors.surface3,
	content: @Composable BoxScope.() -> Unit = {},
) {
	val shown = parts.mapIndexed { index, (value, _) ->
		animateFloatAsState(value.coerceIn(0f, 1f), tween(Theme.Motion.extraLong * 2, easing = Theme.Motion.standard), label = "ring$index").value
	}
	Box(modifier.size(size), contentAlignment = Alignment.Center) {
		Canvas(Modifier.size(size)) {
			val w = stroke.toPx()
			parts.forEachIndexed { index, (_, color) ->
				val inset = w / 2 + index * (w + gap.toPx())
				val arc = Size(this.size.width - inset * 2, this.size.height - inset * 2)
				if (arc.width <= 0f) return@forEachIndexed
				val topLeft = Offset(inset, inset)
				drawArc(track, 0f, 360f, false, topLeft, arc, style = Stroke(w))
				drawArc(color, -90f, 360f * shown[index], false, topLeft, arc, style = Stroke(w, cap = StrokeCap.Round))
			}
		}
		content()
	}
}

// ── controls ────────────────────────────────────────────────────────────

/** `.seg`: a segmented control */
@Composable
fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
	val c = Theme.colors
	Row(modifier.clip(CircleShape).background(c.surface2).padding(4.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
		options.forEachIndexed { index, option ->
			val on = index == selected
			Box(
				Modifier.weight(1f).clip(CircleShape).background(if (on) c.surface else Color.Transparent).clickable { onSelect(index) }.padding(vertical = 8.dp, horizontal = 10.dp),
				contentAlignment = Alignment.Center,
			) { Text(option, color = if (on) c.fg else c.muted, style = Theme.text(13.5f, 600), maxLines = 1) }
		}
	}
}

/** `.chip` / `.chip.on` / `.chip.line` */
@Composable
fun KitChip(text: String, on: Boolean = false, icon: String? = null, outline: Boolean = false, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
	val c = Theme.colors
	val fg = if (on) c.onPrimary else c.fg
	Row(
		modifier.height(34.dp).clip(RoundedCornerShape(12.dp))
			.then(if (outline && !on) Modifier.border(1.dp, c.line, RoundedCornerShape(12.dp)) else Modifier.background(if (on) c.primary else c.surface2))
			.then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 14.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
	) {
		if (icon != null) Glyph(icon, 16f, fg)
		Text(text, color = fg, style = Theme.text(13.5f, 550), maxLines = 1)
	}
}

/** a row of chips that scrolls sideways */
@Composable
fun ChipRow(modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
	Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

/** `.ib`: a round icon button ([filled]: in the accent) */
@Composable
fun RoundIcon(icon: String, modifier: Modifier = Modifier, filled: Boolean = false, ghost: Boolean = false, size: Dp = 42.dp, onClick: () -> Unit) {
	val c = Theme.colors
	Box(
		modifier.size(size).clip(CircleShape).background(when { filled -> c.primary; ghost -> Color.Transparent; else -> c.surface2 }).clickable(onClick = onClick),
		contentAlignment = Alignment.Center,
	) { Glyph(icon, size.value * 0.5f, if (filled) c.onPrimary else c.fg) }
}

/** `.fab`: the screen's one main action; [expanded] false shrinks it to the icon (on scroll) */
@Composable
fun Fab(icon: String, text: String, onClick: () -> Unit, modifier: Modifier = Modifier, expanded: Boolean = true) {
	val c = Theme.colors
	Row(
		modifier.height(58.dp).shadow(14.dp, RoundedCornerShape(20.dp), ambientColor = c.primary, spotColor = c.primary)
			.clip(RoundedCornerShape(20.dp)).background(c.primary).clickable(onClick = onClick).animateContentSize()
			.padding(start = if (expanded) 18.dp else 17.dp, end = if (expanded) 22.dp else 17.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
	) {
		Glyph(icon, 24f, c.onPrimary)
		if (expanded) Text(text, color = c.onPrimary, style = Theme.text(15f, 700), maxLines = 1)
	}
}

/** the one big action of a screen in the cookie shape (record, recognize, check in) */
@Composable
fun CookieButton(icon: String, onClick: () -> Unit, modifier: Modifier = Modifier, size: Dp = 104.dp) {
	val c = Theme.colors
	Box(modifier.size(size).clip(CookieShape).background(c.primary).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
		Glyph(icon, size.value * 0.44f, c.onPrimary)
	}
}

// ── navigation ──────────────────────────────────────────────────────────

data class DockItem(val icon: String, val label: String)

/** the height the floating dock takes at the bottom (content pads by it) */
val DockSpace: Dp = 104.dp

/**
 * `.dock`: the floating bottom bar; the selected tab grows into a pill
 * with its label. Put it in a Box over the content, aligned to the bottom.
 * [visible] false slides it away: on pages below a tab (`visible = page == null`).
 */
@Composable
fun Dock(items: List<DockItem>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier, visible: Boolean = true) {
	val c = Theme.colors
	AnimatedVisibility(
		visible, modifier,
		enter = slideInVertically(tween(Theme.Motion.medium, easing = Theme.Motion.standard)) { it } + fadeIn(tween(Theme.Motion.medium)),
		exit = slideOutVertically(tween(Theme.Motion.medium, easing = Theme.Motion.standard)) { it } + fadeOut(tween(Theme.Motion.medium)),
	) {
		Row(
			Modifier.navigationBarsPadding().padding(start = 14.dp, end = 14.dp, bottom = 14.dp).fillMaxWidth().height(66.dp)
				.shadow(18.dp, RoundedCornerShape(33.dp)).clip(RoundedCornerShape(33.dp))
				.background(c.surface2.copy(alpha = 0.94f).compositeOver(c.bg)).border(1.dp, c.line.copy(alpha = 0.5f), RoundedCornerShape(33.dp))
				.padding(horizontal = 8.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceAround,
		) {
			items.forEachIndexed { index, item ->
				val on = index == selected
				val background by animateColorAsState(if (on) c.accentSoft else Color.Transparent, tween(Theme.Motion.medium), label = "dock")
				Row(
					Modifier.height(46.dp).clip(CircleShape).background(background).clickable { onSelect(index) }.animateContentSize(tween(Theme.Motion.medium, easing = Theme.Motion.standard))
						.padding(horizontal = if (on) 16.dp else 13.dp),
					verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
				) {
					Glyph(item.icon, 23f, if (on) c.primary else c.muted)
					if (on) Text(item.label, color = c.primary, style = Theme.text(13.5f, 650), maxLines = 1)
				}
			}
		}
	}
}

/** `.mini`: the strip above the dock (mini player, running timer); [dock] false (dock hidden on a page) moves it down to the edge */
@Composable
fun AboveDock(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, dock: Boolean = true, content: @Composable RowScope.() -> Unit) {
	val c = Theme.colors
	val bottom by animateDpAsState(if (dock) 92.dp else 14.dp, tween(Theme.Motion.medium, easing = Theme.Motion.standard), label = "mini")
	Row(
		modifier.navigationBarsPadding().padding(start = 14.dp, end = 14.dp, bottom = bottom).fillMaxWidth().height(62.dp)
			.shadow(12.dp, RoundedCornerShape(22.dp)).clip(RoundedCornerShape(22.dp)).background(c.surface2.copy(alpha = 0.96f).compositeOver(c.bg))
			.then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 10.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), content = content,
	)
}

/** the padding a scrolling screen needs so the dock (and [aboveDock]) never cover its end; [dock] false: a page below a tab */
fun dockPadding(aboveDock: Boolean = false, horizontal: Dp = 18.dp, dock: Boolean = true) =
	PaddingValues(start = horizontal, end = horizontal, bottom = (if (dock) DockSpace else 24.dp) + if (aboveDock) 70.dp else 0.dp)

/** a fixed-width spacer for rows of the kit */
@Composable
fun KitGap(width: Dp) = Box(Modifier.width(width))
