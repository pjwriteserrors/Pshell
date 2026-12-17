package dev.pshell.chat.ui

import dev.pshell.lib.ui.tr
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.KitPill
import dev.pshell.lib.ui.Tone
import dev.pshell.lib.ui.Theme

// The pieces of docs/mockups/chat-app.html that :lib:ui does not have, one per CSS class.

/** `.body`: a scrolling column with the mockup's padding */
@Composable
fun Body(bottom: Dp = 24.dp, content: @Composable ColumnScope.() -> Unit) {
	Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = bottom)), content = content)
}

/** `.search` with a field */
@Composable
fun SearchField(value: String, onChange: (String) -> Unit, placeholder: String, icon: String = "magnify", focus: FocusRequester? = null, onDone: (() -> Unit)? = null) {
	Row(
		Modifier.padding(bottom = 14.dp).fillMaxWidth().height(48.dp).clip(CircleShape).background(Theme.colors.surface2).padding(horizontal = 16.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
	) {
		Glyph(icon, 20f, Theme.colors.muted)
		Box(Modifier.weight(1f)) {
			if (value.isEmpty()) Text(placeholder, color = Theme.colors.muted, style = Theme.text(15f), maxLines = 1)
			BasicTextField(
				value, onChange, Modifier.fillMaxWidth().then(if (focus != null) Modifier.focusRequester(focus) else Modifier), singleLine = true,
				textStyle = Theme.text(15f).copy(color = Theme.colors.fg), cursorBrush = SolidColor(Theme.colors.primary),
				keyboardOptions = KeyboardOptions(imeAction = if (onDone != null) ImeAction.Go else ImeAction.Search),
				keyboardActions = KeyboardActions(onGo = { onDone?.invoke() }, onSearch = { onDone?.invoke() }),
			)
		}
		if (value.isNotEmpty()) Box(Modifier.size(28.dp).clip(CircleShape).clickable { onChange("") }, contentAlignment = Alignment.Center) {
			Glyph("close", 17f, Theme.colors.muted)
		}
	}
}

/** `.chip` that can be on (`.chip.on`) */
@Composable
fun Pill(text: String, on: Boolean = false, icon: String? = null, onClick: (() -> Unit)? = null) {
	val fg = if (on) Theme.colors.primary else Theme.colors.fg
	Row(
		Modifier.height(28.dp).clip(CircleShape).background(if (on) Theme.colors.primarySoft else Theme.colors.surface2)
			.then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 11.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
	) {
		if (icon != null) Glyph(icon, 15f, fg)
		Text(text, color = fg, style = Theme.text(12.5f, if (on) 600 else 400), maxLines = 1)
	}
}

/** `.opt`: chips that wrap */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Opt(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
	FlowRow(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { content() }
}

/** `.crow`: a chat in the list */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatRow(icon: String, title: String, subtitle: String, whenText: String, onClick: () -> Unit, onLongClick: () -> Unit) {
	Row(
		Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).combinedClickable(onClick = onClick, onLongClick = onLongClick).padding(10.dp, 11.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Box(Modifier.size(40.dp).clip(RoundedCornerShape(14.dp)).background(Theme.colors.surface2), contentAlignment = Alignment.Center) {
			Glyph(icon, 20f, Theme.colors.muted)
		}
		Column(Modifier.weight(1f)) {
			Text(title, color = Theme.colors.fg, style = Theme.text(14.5f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
			Text(subtitle, Modifier.padding(top = 2.dp), color = Theme.colors.muted, style = Theme.text(12f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		}
		Text(whenText, Modifier.align(Alignment.Top).padding(top = 3.dp), color = Theme.colors.faint, style = Theme.text(11f))
	}
}

/** `.pc`: a PC (or Claude Code, Codex) with its models */
@Composable
fun PcCard(icon: String, title: String, detail: String, off: Boolean = false, awake: Boolean? = null, end: (@Composable RowScope.() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit = {}) {
	Column(Modifier.padding(bottom = 10.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Theme.colors.surface).padding(12.dp, 10.dp)) {
		Row(Modifier.fillMaxWidth().padding(2.dp, 2.dp, 2.dp, 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			Glyph(icon, 19f, Theme.colors.muted)
			Text(title, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14.5f, 600), maxLines = 1)
			if (end != null) end() else {
				if (detail.isNotEmpty()) Text(detail, color = Theme.colors.muted, style = Theme.text(12f), maxLines = 1)
				if (awake != null) KitPill(if (awake) tr("Awake") else tr("Asleep"), if (awake) Tone.Ok else Tone.Neutral)
			}
		}
		Column(Modifier.alpha(if (off) 0.5f else 1f)) { content() }
	}
}

/** `.mrow`: a model; [sel] marks the picked one */
@Composable
fun ModelRow(
	title: String, sel: Boolean = false, onClick: (() -> Unit)? = null, lead: (@Composable () -> Unit)? = null,
	end: (@Composable () -> Unit)? = null, sub: @Composable RowScope.() -> Unit = {},
) {
	Row(
		Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (sel) Theme.colors.primarySoft else Theme.colors.surface.copy(alpha = 0f))
			.then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(6.dp, 9.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
	) {
		lead?.invoke()
		Column(Modifier.weight(1f)) {
			Text(title, color = Theme.colors.fg, style = Theme.text(14f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
			Row(Modifier.padding(top = 1.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), content = sub)
		}
		end?.invoke()
	}
}

@Composable
fun Small(text: String) {
	Text(text, color = Theme.colors.muted, style = Theme.text(11.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** `.tag` */
@Composable
fun Tag(text: String, on: Boolean = false) {
	Text(
		text, Modifier.clip(RoundedCornerShape(5.dp)).background(if (on) Theme.colors.primary else Theme.colors.surface3).padding(horizontal = 6.dp, vertical = 1.dp),
		color = if (on) Theme.colors.onPrimary else Theme.colors.muted, style = Theme.text(10.5f, 700),
	)
}

/** `.wake` */
@Composable
fun WakeButton(onClick: () -> Unit) {
	Row(
		Modifier.height(30.dp).clip(CircleShape).background(Theme.colors.primary).clickable(onClick = onClick).padding(horizontal = 12.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
	) {
		Glyph("power", 15f, Theme.colors.onPrimary)
		Text(tr("Wake"), color = Theme.colors.onPrimary, style = Theme.text(12.5f, 700))
	}
}

/** a round button without a background (`.mact span`, `.input .b`) */
@Composable
fun RoundIcon(icon: String, size: Dp = 30.dp, glyph: Float = 16f, color: androidx.compose.ui.graphics.Color = Theme.colors.muted, background: androidx.compose.ui.graphics.Color? = null, onClick: () -> Unit) {
	Box(
		Modifier.size(size).clip(CircleShape).then(if (background != null) Modifier.background(background) else Modifier).clickable(onClick = onClick),
		contentAlignment = Alignment.Center,
	) { Glyph(icon, glyph, color) }
}
