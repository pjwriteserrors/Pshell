package dev.pshell.words.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme

// The pieces of docs/mockups/words-app.html that :lib:ui does not have, one per CSS class.

/** `.body`: a scrolling column with the mockup's padding */
@Composable
fun Body(bottom: Dp = dev.pshell.lib.ui.DockSpace + 12.dp, content: @Composable ColumnScope.() -> Unit) {
	Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = bottom)), content = content)
}

/** `.search`: the pill to type a word into */
@Composable
fun SearchField(value: String, onChange: (String) -> Unit, placeholder: String, focus: FocusRequester, onSearch: () -> Unit) {
	Row(
		Modifier.padding(bottom = 14.dp).fillMaxWidth().height(48.dp).clip(CircleShape).background(Theme.colors.surface2).padding(horizontal = 16.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
	) {
		Glyph("magnify", 20f, Theme.colors.muted)
		Box(Modifier.weight(1f)) {
			if (value.isEmpty()) Text(placeholder, color = Theme.colors.muted, style = Theme.text(15f), maxLines = 1)
			BasicTextField(
				value, onChange, Modifier.fillMaxWidth().focusRequester(focus), singleLine = true,
				textStyle = Theme.text(15f).copy(color = Theme.colors.fg), cursorBrush = SolidColor(Theme.colors.primary),
				keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = { onSearch() }),
			)
		}
		if (value.isNotEmpty()) Box(Modifier.size(28.dp).clip(CircleShape).clickable { onChange("") }, contentAlignment = Alignment.Center) {
			Glyph("close", 17f, Theme.colors.muted)
		}
	}
}

/** `.chip` that can be on (`.chip.on`) */
@Composable
fun Pill(text: String, on: Boolean = false, icon: String? = null, modifier: Modifier = Modifier, onClick: (() -> Unit)? = null) {
	val fg = if (on) Theme.colors.primary else Theme.colors.fg
	Row(
		modifier.height(28.dp).clip(CircleShape).background(if (on) Theme.colors.primarySoft else Theme.colors.surface2)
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

/** `.hrow`: a line of the history */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun HistoryRow(icon: String, title: String, subtitle: String, whenText: String, onClick: () -> Unit, onLongClick: (() -> Unit)? = null) {
	Row(
		Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).combinedClickable(onClick = onClick, onLongClick = onLongClick).padding(10.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Box(Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(Theme.colors.surface2), contentAlignment = Alignment.Center) {
			Glyph(icon, 18f, Theme.colors.muted)
		}
		Column(Modifier.weight(1f)) {
			Text(title, color = Theme.colors.fg, style = Theme.text(14.5f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
			if (subtitle.isNotEmpty()) Text(subtitle, Modifier.padding(top = 1.dp), color = Theme.colors.muted, style = Theme.text(12f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		}
		if (whenText.isNotEmpty()) Text(whenText, color = Theme.colors.faint, style = Theme.text(11f))
	}
}

/** `.pane .foot .b`: a round button in a pane's foot */
@Composable
fun FootButton(icon: String, background: Color = Theme.colors.surface2, color: Color = Theme.colors.fg, onClick: () -> Unit) {
	Box(Modifier.size(34.dp).clip(CircleShape).background(background).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
		Glyph(icon, 17f, color)
	}
}

/** `.dim` + `.sheet2`: a sheet from below over a dimmed screen */
@Composable
fun Sheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
	Box(Modifier.fillMaxSize()) {
		Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)).clickable(remember { MutableInteractionSource() }, null, onClick = onDismiss))
		Column(
			Modifier.align(Alignment.BottomCenter).fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(Theme.colors.surface)
				.clickable(remember { MutableInteractionSource() }, null) {}.padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 24.dp),
		) {
			Box(Modifier.align(Alignment.CenterHorizontally).padding(bottom = 12.dp).size(36.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(Theme.colors.surface3))
			content()
		}
	}
}

/** `.lgrid span`: one choice of the language sheet */
@Composable
fun GridChoice(text: String, on: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
	Box(
		modifier.height(42.dp).clip(RoundedCornerShape(14.dp)).background(if (on) Theme.colors.primarySoft else Theme.colors.surface2).clickable(onClick = onClick).padding(horizontal = 14.dp),
		contentAlignment = Alignment.CenterStart,
	) {
		Text(text, color = if (on) Theme.colors.primary else Theme.colors.fg, style = Theme.text(14f, if (on) 700 else 400), maxLines = 1)
	}
}

@Composable
fun Grow(modifier: Modifier = Modifier) = Spacer(modifier)
