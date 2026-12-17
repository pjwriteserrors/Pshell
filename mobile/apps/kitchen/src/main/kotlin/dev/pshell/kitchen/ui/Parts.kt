package dev.pshell.kitchen.ui

import dev.pshell.lib.ui.tr
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.kitchen.data.Reason
import dev.pshell.kitchen.data.Recipe
import dev.pshell.kitchen.data.Stock
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme
import dev.pshell.lib.ui.tint
import java.time.LocalDate
import java.time.temporal.ChronoUnit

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
	// the kit's BackHeader, with room for more than one icon on the right
	Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(top = 4.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		dev.pshell.lib.ui.HeaderIcon(icon, onBack, ghost = true)
		Text(title, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(20f, 700, (-0.4).sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
		trailing()
	}
}

@Composable
fun Ghost(icon: String, tint: Color = Theme.colors.fg, onClick: () -> Unit) {
	Box(Modifier.size(42.dp).clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) { Glyph(icon, 21f, tint) }
}

/** `.ah`: a small head with an icon and an action on the right */
@Composable
fun Ah(icon: String, title: String, action: String? = null, actionColor: Color = Theme.colors.primary, onAction: (() -> Unit)? = null) {
	Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, top = 20.dp, bottom = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		Glyph(icon, 17f, Theme.colors.primary)
		Text(title, Modifier.weight(1f), color = Theme.colors.muted, style = Theme.text(13f, 700), maxLines = 1, overflow = TextOverflow.Ellipsis)
		if (action != null) Text(action, Modifier.clip(CircleShape).then(if (onAction != null) Modifier.clickable(onClick = onAction) else Modifier).padding(horizontal = 4.dp, vertical = 2.dp), color = actionColor, style = Theme.text(12.5f, 650))
	}
}

@Composable
fun Small(text: String, modifier: Modifier = Modifier, color: Color = Theme.colors.muted, lines: Int = 3) {
	Text(text, modifier, color = color, style = Theme.text(12.5f), maxLines = lines, overflow = TextOverflow.Ellipsis)
}

@Composable
fun Strong(text: String, modifier: Modifier = Modifier, size: Float = 15f, color: Color = Theme.colors.fg, lines: Int = 1, strike: Boolean = false) {
	Text(text, modifier, color = color, style = Theme.text(size, 650).copy(textDecoration = if (strike) TextDecoration.LineThrough else null), maxLines = lines, overflow = TextOverflow.Ellipsis)
}

@Composable
fun Gap(h: Dp) = Box(Modifier.height(h).width(1.dp))

/** `.card` */
@Composable
fun Panel(modifier: Modifier = Modifier, padding: PaddingValues = PaddingValues(horizontal = 14.dp, vertical = 4.dp), flat: Boolean = false, onClick: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
	Column(
		modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(if (flat) Theme.colors.surface2 else Theme.colors.surface)
			.then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(padding),
		content = content,
	)
}

@Composable
fun Line() = Box(Modifier.fillMaxWidth().height(1.dp).background(Theme.colors.line))

/** a pill: tone ok / warn / bad / app / plain */
@Composable
fun Pill(text: String, icon: String? = null, tone: String = "plain", onClick: (() -> Unit)? = null) {
	val c = Theme.colors
	val (bg, fg) = when (tone) {
		"ok" -> c.green.copy(alpha = 0.18f) to c.green
		"warn" -> c.amber.copy(alpha = 0.2f) to c.amber
		"bad" -> c.red.copy(alpha = 0.2f) to c.red
		"app" -> c.primarySoft to c.primary
		else -> c.surface3 to c.muted
	}
	Row(
		Modifier.height(22.dp).clip(RoundedCornerShape(8.dp)).background(bg).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 7.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp),
	) {
		if (icon != null) Glyph(icon, 12f, fg)
		Text(text, color = fg, style = Theme.text(11f, 700), maxLines = 1)
	}
}

fun daysLeft(best: LocalDate?): Long? = best?.let { ChronoUnit.DAYS.between(LocalDate.now(), it) }

fun expText(d: Long): String = when {
	d < 0 -> tr("Expired")
	d == 0L -> tr("Today")
	d == 1L -> tr("Tomorrow")
	d < 14 -> tr("%d days", d)
	d < 60 -> tr("%d weeks", (d + 3) / 7)
	else -> tr("%d months", (d + 15) / 30)
}

/** best-before as a small badge; "≈" when it is an estimate */
@Composable
fun ExpBadge(s: Stock, prefix: String = "") {
	val d = daysLeft(s.best) ?: return
	if (s.out) return
	Pill(prefix + (if (s.bestFrom == "est") "≈ " else "") + expText(d), tone = if (d <= 1) "bad" else if (d <= 4) "warn" else "plain")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Flow(gap: Dp = 6.dp, content: @Composable () -> Unit) {
	FlowRow(horizontalArrangement = Arrangement.spacedBy(gap), verticalArrangement = Arrangement.spacedBy(gap)) { content() }
}

@Composable
fun FitChips(why: List<Reason>, max: Int = 3) {
	for (r in why.take(max)) Pill(r.text, r.icon, if (r.ok) "ok" else "warn")
}

/** − value + */
@Composable
fun Stepper(value: String, onMinus: () -> Unit, onPlus: () -> Unit, small: Boolean = false) {
	val s = if (small) 30.dp else 34.dp
	Row(Modifier.clip(RoundedCornerShape(50)).background(Theme.colors.surface2).padding(3.dp), verticalAlignment = Alignment.CenterVertically) {
		Box(Modifier.size(s).clip(CircleShape).clickable(onClick = onMinus), contentAlignment = Alignment.Center) { Glyph("minus", 17f) }
		Text(value, Modifier.width(56.dp), color = Theme.colors.fg, style = Theme.text(if (small) 12.5f else 13.5f, 700), maxLines = 1, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
		Box(Modifier.size(s).clip(CircleShape).clickable(onClick = onPlus), contentAlignment = Alignment.Center) { Glyph("plus", 17f) }
	}
}


/** the recipe's colour as a gradient */
fun recipeBrush(r: Recipe): Brush {
	val c = Color(r.color)
	return Brush.linearGradient(listOf(c, androidx.compose.ui.graphics.lerp(c, Color.Black, 0.65f)))
}

/** the dish's picture ([dev.pshell.kitchen.data.Pictures]), or null */
@Composable
fun rememberPicture(key: String): androidx.compose.ui.graphics.ImageBitmap? {
	val v = dev.pshell.kitchen.data.Pictures.version
	return remember(key, v) { dev.pshell.kitchen.data.Pictures.get(key) }
}

/** the recipe's picture filling its box, else its colour and glyph */
@Composable
fun RecipeFace(r: Recipe, modifier: Modifier, glyph: Float) {
	val pic = rememberPicture(r.image)
	Box(modifier.background(recipeBrush(r)), contentAlignment = Alignment.Center) {
		if (pic != null) androidx.compose.foundation.Image(pic, r.label, Modifier.matchParentSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
		else Glyph(r.icon, glyph, Color.White.copy(alpha = 0.92f))
	}
}

@Composable
fun RecipeIcon(r: Recipe, size: Dp = 44.dp) {
	RecipeFace(r, Modifier.size(size).clip(RoundedCornerShape(size * 0.32f)), size.value * 0.5f)
}

/** `.rc`: a recipe in the grid */
@Composable
fun RecipeTile(r: Recipe, missing: Int, kcal: Int?, protein: Int?, modifier: Modifier = Modifier, onClick: () -> Unit) {
	val c = Theme.colors
	Column(modifier.clip(RoundedCornerShape(24.dp)).background(c.surface).clickable(onClick = onClick).padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
		Box(Modifier.fillMaxWidth().height(if (r.image.isNotEmpty()) 96.dp else 74.dp).clip(RoundedCornerShape(16.dp))) {
			RecipeFace(r, Modifier.matchParentSize(), 32f)
			val tag = when (r.from) { "health" -> tr("Health") to "heart_pulse"; "web" -> tr("Web") to "web"; "video" -> tr("Video") to "play_box_outline"; "photo" -> tr("Photo") to "image_outline"; "claude" -> "Claude" to "creation"; else -> null }
			if (tag != null) Row(
				Modifier.align(Alignment.TopStart).padding(7.dp).height(22.dp).clip(RoundedCornerShape(8.dp)).background(Color.Black.copy(alpha = 0.35f)).padding(horizontal = 7.dp),
				verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp),
			) {
				Glyph(tag.second, 12f, Color.White)
				Text(tag.first, color = Color.White, style = Theme.text(10.5f, 700))
			}
		}
		Strong(r.label, Modifier.padding(top = 4.dp), size = 14.5f, lines = 2)
		Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			if (r.minutes > 0) Small(tr("%d min", r.minutes), lines = 1)
			if (kcal != null) Small("$kcal kcal", lines = 1)
			if (protein != null) Small("$protein g P", lines = 1)
		}
		Small(if (missing > 0) tr("%d missing", missing) else tr("All there"), color = if (missing > 0) c.amber else c.green, lines = 1)
	}
}

@Composable
fun SheetTitle(text: String) {
	Text(text, Modifier.padding(bottom = 10.dp), color = Theme.colors.fg, style = Theme.text(20f, 700, (-0.3).sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
}

/** a row of a choice in a sheet: icon, text, sub */
@Composable
fun PickRow(icon: String, text: String, sub: String? = null, iconBg: Color = Theme.colors.surface3, iconFg: Color = Theme.colors.fg, trailing: @Composable RowScope.() -> Unit = {}, onClick: () -> Unit) {
	Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(vertical = 10.dp, horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
		Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(iconBg), contentAlignment = Alignment.Center) { Glyph(icon, 20f, iconFg) }
		Column(Modifier.weight(1f)) {
			Strong(text, size = 15f, lines = 2)
			if (!sub.isNullOrEmpty()) Small(sub, lines = 2)
		}
		trailing()
	}
}

@Composable
fun Toggle(on: Boolean, onChange: (Boolean) -> Unit) = dev.pshell.lib.ui.KitToggle(on, onChange)

/** a toggle or value row inside a sheet */
@Composable
fun OptionRow(label: String, icon: String? = null, sub: String? = null, onClick: (() -> Unit)? = null, trailing: @Composable RowScope.() -> Unit = {}) {
	Row(
		Modifier.fillMaxWidth().heightIn(min = 54.dp).clip(RoundedCornerShape(16.dp)).then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 6.dp, vertical = 6.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		if (icon != null) Glyph(icon, 20f, Theme.colors.muted)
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
	number: Boolean = false, minHeight: Dp = 0.dp, focus: FocusRequester? = null, round: Boolean = false, leading: String? = null, onDone: (() -> Unit)? = null,
) {
	Row(
		modifier.fillMaxWidth().heightIn(min = maxOf(minHeight, 48.dp)).clip(RoundedCornerShape(if (round) 24.dp else 16.dp)).background(Theme.colors.surface2)
			.padding(start = if (leading != null) 14.dp else 16.dp, end = 16.dp, top = 13.dp, bottom = 13.dp),
		verticalAlignment = if (single) Alignment.CenterVertically else Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp),
	) {
		if (leading != null) Glyph(leading, 21f, Theme.colors.primary)
		Box(Modifier.weight(1f)) {
			if (value.isEmpty()) Text(placeholder, color = Theme.colors.faint, style = Theme.text(15f))
			BasicTextField(
				value, onChange, Modifier.fillMaxWidth().then(if (focus != null) Modifier.focusRequester(focus) else Modifier), singleLine = single,
				textStyle = Theme.text(15f).copy(color = Theme.colors.fg, lineHeight = 21.sp), cursorBrush = SolidColor(Theme.colors.primary),
				keyboardOptions = KeyboardOptions(
					capitalization = if (number) KeyboardCapitalization.None else KeyboardCapitalization.Sentences,
					keyboardType = if (number) KeyboardType.Number else KeyboardType.Text, imeAction = if (onDone != null) ImeAction.Done else ImeAction.Default,
				),
				keyboardActions = KeyboardActions(onDone = { onDone?.invoke() }),
			)
		}
	}
}

/** `.btn` and its tones */
@Composable
fun Button(text: String, icon: String? = null, modifier: Modifier = Modifier, tone: String = "app", enabled: Boolean = true, onClick: () -> Unit) {
	val c = Theme.colors
	val (bg, fg) = when (tone) {
		"quiet" -> c.surface2 to c.fg
		"tonal" -> c.primarySoft to c.primary
		else -> c.primary to c.onPrimary
	}
	Row(
		modifier.height(50.dp).clip(RoundedCornerShape(50)).background(if (enabled) bg else c.surface2).then(if (enabled) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 20.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
	) {
		if (icon != null) Glyph(icon, 19f, if (enabled) fg else c.faint)
		Text(text, color = if (enabled) fg else c.faint, style = Theme.text(15f, 650), maxLines = 1)
	}
}

/** the cart's button above the dock */
@Composable
fun BoxScope.DoneBar(count: Int, onClick: () -> Unit) {
	Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(start = 14.dp, end = 14.dp, bottom = 96.dp)) {
		Button(tr("Done shopping · %d", count), "basket_check_outline", Modifier.fillMaxWidth().height(54.dp), onClick = onClick)
	}
}

@Composable
fun Empty(icon: String, text: String) = dev.pshell.lib.ui.EmptyState(icon, text)

@Composable
fun Tinted(color: Color, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
	Row(
		modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Theme.colors.tint(color, 0.14f)).padding(horizontal = 12.dp, vertical = 10.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp), content = content,
	)
}

@Composable
fun Outlined(modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
	Box(modifier.clip(RoundedCornerShape(22.dp)).border(1.5.dp, Theme.colors.line, RoundedCornerShape(22.dp)), content = content)
}
