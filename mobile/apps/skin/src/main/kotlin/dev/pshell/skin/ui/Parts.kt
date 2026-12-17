package dev.pshell.skin.ui

import dev.pshell.lib.ui.tr
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme
import dev.pshell.lib.ui.tint
import dev.pshell.skin.data.Check
import dev.pshell.skin.data.Fit
import dev.pshell.skin.data.Flag
import dev.pshell.skin.data.Inci
import dev.pshell.skin.data.Product
import dev.pshell.skin.data.Safety
import dev.pshell.skin.data.Slot

// the colours of the mockup that are not roles of the palette
val AM = Color(0xFFFFC671)
val PM = Color(0xFFA9A4FF)
val SH = Color(0xFF5EC8F0)
val STAR = Color(0xFFFFC671)
val WARN = Color(0xFFFFB36B)
val BAD = Color(0xFFFF6B7A)
val OK = Color(0xFF7FD99A)

fun Slot.color(): Color = when (this) {
	Slot.Am -> AM
	Slot.Pm -> PM
	Slot.Sh -> SH
}

/** a scrolling column with the mockup's padding */
@Composable
fun Body(bottom: Dp = dev.pshell.lib.ui.DockSpace + 12.dp, content: @Composable ColumnScope.() -> Unit) {
	Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = bottom)), content = content)
}

@Composable
fun Head(title: String, trailing: @Composable RowScope.() -> Unit = {}) {
	Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		dev.pshell.lib.ui.LargeTitle(title, Modifier.weight(1f))
		trailing()
	}
}

@Composable
fun SubHead(title: String, icon: String = "arrow_left", onBack: () -> Unit, trailing: @Composable RowScope.() -> Unit = {}) {
	Row(Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
		Box(Modifier.size(38.dp).clip(CircleShape).background(Theme.colors.surface2).clickable(onClick = onBack), contentAlignment = Alignment.Center) { Glyph(icon, 19f) }
		Text(title, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(19f, 700, (-0.3).sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
		trailing()
	}
}

@Composable
fun Small(text: String, modifier: Modifier = Modifier, color: Color = Theme.colors.muted) {
	Text(text, modifier, color = color, style = Theme.text(12.5f), maxLines = 3)
}

@Composable
fun Title(text: String, sub: String? = null) {
	Column(Modifier.fillMaxWidth()) {
		Text(text, color = Theme.colors.fg, style = Theme.text(21f, 750, (-0.5).sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
		if (!sub.isNullOrEmpty()) Small(sub)
	}
}

/** the slot's head: coloured icon, name, something at the end */
@Composable
fun SlotHead(slot: Slot, trailing: @Composable RowScope.() -> Unit = {}) {
	Row(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
		Box(Modifier.size(32.dp).clip(RoundedCornerShape(11.dp)).background(slot.color().copy(alpha = 0.2f)), contentAlignment = Alignment.Center) { Glyph(slot.icon, 18f, slot.color()) }
		Text(slot.label, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(17f, 750, (-0.3).sp))
		trailing()
	}
}

/** the product's icon tile */
@Composable
fun ProductIcon(p: Product, size: Dp = 38.dp) {
	val c = Theme.colors
	val (bg, fg) = when {
		p.task -> c.surface3 to c.fg
		p.tags.isNotEmpty() -> c.primarySoft to c.primary
		p.cat == "spf" -> AM.copy(alpha = 0.18f) to AM
		p.cat == "hair" -> SH.copy(alpha = 0.16f) to SH
		else -> c.surface3 to c.fg
	}
	Box(Modifier.size(size).clip(RoundedCornerShape(size * 0.32f)).background(bg), contentAlignment = Alignment.Center) { Glyph(p.glyph, size.value * 0.52f, fg) }
}

/** `.step`: a row of a slot with its round check at the end */
@Composable
fun StepRow(p: Product, sub: String, mark: String?, onOpen: (() -> Unit)?, onCheck: () -> Unit) {
	val c = Theme.colors
	val done = mark == "d"
	val skip = mark == "s"
	Row(
		Modifier.padding(bottom = 6.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(if (done) c.primarySoft else c.surface2)
			.then(if (onOpen != null) Modifier.clickable(onClick = onOpen) else Modifier).padding(start = 10.dp, end = 10.dp, top = 9.dp, bottom = 9.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Box(Modifier.then(if (skip) Modifier.background(Color.Transparent) else Modifier)) { ProductIcon(p) }
		Column(Modifier.weight(1f)) {
			Text(p.name, color = if (done || skip) c.muted else c.fg, style = Theme.text(14.5f, 650), maxLines = 1, overflow = TextOverflow.Ellipsis)
			if (sub.isNotEmpty()) Text(sub, color = c.muted, style = Theme.text(12f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		}
		Box(
			Modifier.size(34.dp).clip(CircleShape).background(if (done) c.primary else Color.Transparent)
				.then(if (!done) Modifier.background(c.surface3.copy(alpha = 0.6f)) else Modifier).clickable(onClick = onCheck),
			contentAlignment = Alignment.Center,
		) {
			if (done) Glyph("check", 19f, c.onPrimary) else if (skip) Glyph("close", 18f, c.muted)
		}
	}
}

/** five stars; [onSet] makes them tappable (the same star again clears) */
@Composable
fun Stars(value: Double, size: Float = 15f, onSet: ((Int) -> Unit)? = null) {
	Row(horizontalArrangement = Arrangement.spacedBy(if (onSet != null) 4.dp else 1.dp)) {
		for (i in 1..5) {
			val full = value >= i
			val half = !full && value >= i - 0.5
			Box(Modifier.then(if (onSet != null) Modifier.clip(CircleShape).clickable { onSet(i) } else Modifier)) {
				Glyph(if (half) "star_half_full" else "star", size, if (full || half) STAR else Theme.colors.surface3)
			}
		}
	}
}

@Composable
fun Toggle(on: Boolean, onChange: (Boolean) -> Unit) = dev.pshell.lib.ui.KitToggle(on, onChange)

/** a row of a sheet: a label and something at the end */
@Composable
fun SheetRow(label: String, sub: String? = null, onClick: (() -> Unit)? = null, trailing: @Composable RowScope.() -> Unit = {}) {
	Row(
		Modifier.fillMaxWidth().heightIn(min = 54.dp).clip(RoundedCornerShape(16.dp)).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 6.dp, vertical = 6.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
	) {
		Column(Modifier.weight(1f)) {
			Text(label, color = Theme.colors.fg, style = Theme.text(15f, 600))
			if (!sub.isNullOrEmpty()) Small(sub)
		}
		trailing()
	}
}

/** a text field without a frame on surface2 */
@Composable
fun Input(
	value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier, single: Boolean = true,
	number: Boolean = false, minHeight: Dp = 0.dp,
) {
	Box(modifier.fillMaxWidth().heightIn(min = maxOf(minHeight, 46.dp)).clip(RoundedCornerShape(16.dp)).background(Theme.colors.surface2).padding(horizontal = 16.dp, vertical = 13.dp)) {
		if (value.isEmpty()) Text(placeholder, color = Theme.colors.faint, style = Theme.text(15f))
		BasicTextField(
			value, onChange, Modifier.fillMaxWidth(), singleLine = single,
			textStyle = Theme.text(15f).copy(color = Theme.colors.fg, lineHeight = 21.sp), cursorBrush = SolidColor(Theme.colors.primary),
			keyboardOptions = KeyboardOptions(capitalization = if (number) KeyboardCapitalization.None else KeyboardCapitalization.Sentences, keyboardType = if (number) KeyboardType.Decimal else KeyboardType.Text),
		)
	}
}

/** the days of the week to tick */
@Composable
fun DayPick(days: Set<Int>, onToggle: (Int) -> Unit) {
	Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
		for (i in 0..6) {
			val on = i in days
			Box(
				Modifier.weight(1f).height(42.dp).clip(RoundedCornerShape(14.dp)).background(if (on) Theme.colors.primary else Theme.colors.surface2).clickable { onToggle(i) },
				contentAlignment = Alignment.Center,
			) { Text(dev.pshell.skin.data.DAY_LETTERS[i], color = if (on) Theme.colors.onPrimary else Theme.colors.muted, style = Theme.text(13f, 700)) }
		}
	}
}

/** an ingredient chip; tapping it opens the ingredient */
@Composable
fun IngChip(name: String, avoided: Boolean, onClick: () -> Unit) {
	val ing = Inci.find(name)
	val c = Theme.colors
	val (bg, fg) = when {
		avoided -> BAD.copy(alpha = 0.2f) to BAD
		ing == null -> c.surface3 to c.muted
		ing.flag == Flag.Avoid || ing.flag == Flag.Caution -> WARN.copy(alpha = 0.18f) to WARN
		ing.fx.isNotEmpty() -> c.primarySoft to c.primary
		else -> c.surface3 to c.fg
	}
	Row(
		Modifier.height(28.dp).clip(RoundedCornerShape(9.dp)).background(bg).clickable(onClick = onClick).padding(horizontal = 10.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
	) {
		if (avoided) Glyph("cancel", 13f, fg)
		Text(name, color = fg, style = Theme.text(12f, 650), maxLines = 1)
	}
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Flow(content: @Composable () -> Unit) {
	FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
}

/** Safety · For you · Does, from the table and her profile (no AI) */
@Composable
fun CheckCard(check: Check) {
	val c = Theme.colors
	@Composable
	fun Line(tone: Color, icon: String, head: String, value: String, lines: List<String>, extra: @Composable () -> Unit = {}) {
		Row(Modifier.fillMaxWidth().padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
			Box(Modifier.size(34.dp).clip(RoundedCornerShape(12.dp)).background(tone.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) { Glyph(icon, 19f, tone) }
			Column(Modifier.weight(1f)) {
				Text(head, color = c.muted, style = Theme.text(12f, 600))
				if (value.isNotEmpty()) Text(value, color = c.fg, style = Theme.text(15f, 750))
				for (l in lines) Text(l, color = c.muted, style = Theme.text(12.5f).copy(lineHeight = 18.sp))
				extra()
			}
		}
	}
	Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(c.surface).padding(horizontal = 14.dp, vertical = 4.dp)) {
		val (st, si, sv) = when (check.safety) {
			Safety.Safe -> Triple(OK, "shield_check_outline", tr("Safe"))
			Safety.Caution -> Triple(WARN, "alert_outline", tr("Caution"))
			Safety.Avoid -> Triple(BAD, "close_octagon_outline", tr("Avoid"))
		}
		Line(st, si, tr("Safety"), sv, check.notes)
		Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
		val (ft, fi, fv) = when (check.fit) {
			Fit.Yes -> Triple(OK, "thumb_up_outline", tr("Worth it"))
			Fit.Maybe -> Triple(WARN, "scale_balance", tr("Maybe"))
			Fit.No -> Triple(BAD, "thumb_down_outline", tr("Skip"))
		}
		Line(ft, fi, tr("For you"), fv, check.why)
		if (check.does.isNotEmpty()) {
			Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
			Line(c.primary, "auto_fix", tr("Does"), "", emptyList()) {
				Box(Modifier.padding(top = 4.dp)) {
					Flow { for (f in check.does) Box(Modifier.clip(RoundedCornerShape(9.dp)).background(c.primarySoft).padding(horizontal = 10.dp, vertical = 5.dp)) { Text(f, color = c.primary, style = Theme.text(12f, 650)) } }
				}
			}
		}
		if (check.unknown.isNotEmpty()) {
			Box(Modifier.fillMaxWidth().height(1.dp).background(c.line))
			Text(tr("Unknown: ") + check.unknown.take(6).joinToString(", ") + if (check.unknown.size > 6) " …" else "", Modifier.padding(vertical = 10.dp), color = c.faint, style = Theme.text(12f))
		}
	}
}

/** a warning line with an action */
@Composable
fun Warn(text: String, action: String? = null, onAction: (() -> Unit)? = null) {
	Row(
		Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Theme.colors.tint(WARN, 0.13f)).padding(horizontal = 14.dp, vertical = 12.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(11.dp),
	) {
		Glyph("alert_outline", 20f, WARN)
		Text(text, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(13f))
		if (action != null && onAction != null) Text(action, Modifier.clip(CircleShape).clickable(onClick = onAction).padding(4.dp), color = Theme.colors.primary, style = Theme.text(13f, 700))
	}
}

@Composable
fun Gap(h: Dp) = Box(Modifier.height(h).width(1.dp))
