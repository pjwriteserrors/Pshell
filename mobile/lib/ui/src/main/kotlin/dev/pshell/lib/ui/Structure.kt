package dev.pshell.lib.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/*
 * The structure of every app (docs/mockups/redesign/structure-kit-netcore.html,
 * "Kit"): page header, back header, sheet, empty state, setting rows and the
 * settings page with Language as its last row. Chips and pills: KitChip,
 * ChipRow, KitPill (Kit.kt).
 */

// ── headers ─────────────────────────────────────────────────────────────

/** an icon of a header; [warn]: the amber dot (a config error behind the cog) */
data class HeaderAction(val icon: String, val warn: Boolean = false, val onClick: () -> Unit)

/** `.ib.sm` with an optional warning dot (`.wd`) */
@Composable
fun HeaderIcon(icon: String, onClick: () -> Unit, modifier: Modifier = Modifier, warn: Boolean = false, ghost: Boolean = false) {
	val c = Theme.colors
	Box(modifier.size(34.dp)) {
		Box(
			Modifier.size(34.dp).clip(CircleShape).background(if (ghost) androidx.compose.ui.graphics.Color.Transparent else c.surface2).clickable(onClick = onClick),
			contentAlignment = Alignment.Center,
		) { Glyph(icon, 18f) }
		if (warn) Box(
			Modifier.align(Alignment.TopEnd).offset(x = (-3).dp, y = 3.dp).size(13.dp).clip(CircleShape).background(c.surface2).padding(2.dp).clip(CircleShape).background(c.amber),
		)
	}
}

/**
 * `.ph`: the big title of a tab, at most two icons inline on the right
 * (search, add, the cog on the first tab). More than two are dropped.
 */
@Composable
fun PageHeader(title: String, modifier: Modifier = Modifier, actions: List<HeaderAction> = emptyList()) {
	Row(modifier.fillMaxWidth().padding(top = 6.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		LargeTitle(title, Modifier.weight(1f))
		actions.take(2).forEach { HeaderIcon(it.icon, it.onClick, warn = it.warn) }
	}
}

/** `.bh`: back, the page's title, at most one icon on the right */
@Composable
fun BackHeader(title: String, onBack: () -> Unit, modifier: Modifier = Modifier, action: HeaderAction? = null) {
	Row(
		modifier.fillMaxWidth().heightIn(min = 52.dp).padding(top = 4.dp, bottom = 6.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
	) {
		HeaderIcon("arrow_left", onBack, ghost = true)
		Text(title, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(20f, 700, (-0.4).sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
		if (action != null) HeaderIcon(action.icon, action.onClick, warn = action.warn)
	}
}

// ── sheet ───────────────────────────────────────────────────────────────

/**
 * `.sheet`: the one sheet of the apps. Grab bar, [title], content; tapping
 * outside or back closes it ([onDismiss]). Pickers, confirms, quick edits.
 * [scroll] false when the content scrolls itself (a LazyColumn).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun KitSheet(onDismiss: () -> Unit, title: String? = null, scroll: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
	val c = Theme.colors
	ModalBottomSheet(
		onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = c.surface,
		shape = RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp),
		dragHandle = { Box(Modifier.padding(top = 10.dp, bottom = 14.dp).size(36.dp, 5.dp).clip(RoundedCornerShape(3.dp)).background(c.surface3)) },
	) {
		Column(
			Modifier.fillMaxWidth().then(if (scroll) Modifier.verticalScroll(rememberScrollState()) else Modifier)
				.padding(start = 20.dp, end = 20.dp, bottom = 30.dp).navigationBarsPadding().imePadding(),
		) {
			if (title != null) Text(title, Modifier.padding(start = 2.dp, end = 2.dp, bottom = 12.dp), color = c.fg, style = Theme.text(20f, 700, (-0.3).sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
			content()
		}
	}
}

/** `.opt`: one choice of a picker sheet, a radio mark at the end */
@Composable
fun SheetOption(text: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier, first: Boolean = false) {
	val c = Theme.colors
	Column(modifier.fillMaxWidth()) {
		if (!first) Box(Modifier.padding(horizontal = 6.dp).fillMaxWidth().height(1.dp).background(c.line))
		Row(
			Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 13.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
		) {
			Text(text, Modifier.weight(1f), color = c.fg, style = Theme.text(15f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
			Glyph(if (selected) "radiobox_marked" else "radiobox_blank", 22f, if (selected) c.primary else c.faint)
		}
	}
}

/** a picker sheet: [options] as [SheetOption]s; picking one closes it */
@Composable
fun <T> PickSheet(title: String, options: List<T>, selected: T?, label: (T) -> String, onPick: (T) -> Unit, onDismiss: () -> Unit) {
	KitSheet(onDismiss, title) {
		options.forEachIndexed { index, option -> SheetOption(label(option), option == selected, { onPick(option); onDismiss() }, first = index == 0) }
	}
}

/** a confirm sheet: [title] and Cancel | [confirm] */
@Composable
fun ConfirmSheet(title: String, confirm: String, onConfirm: () -> Unit, onDismiss: () -> Unit, content: (@Composable ColumnScope.() -> Unit)? = null) {
	KitSheet(onDismiss, title) {
		content?.invoke(this)
		Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			Btn(tr("Cancel"), onDismiss, Modifier.weight(1f), primary = false)
			Btn(confirm, onConfirm, Modifier.weight(1f))
		}
	}
}

// ── empty state ─────────────────────────────────────────────────────────

/** `.empty`: an icon and 1–3 words, centred; nothing else */
@Composable
fun EmptyState(icon: String, text: String, modifier: Modifier = Modifier) {
	val c = Theme.colors
	Column(modifier.fillMaxWidth().padding(vertical = 46.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
		Glyph(icon, 44f, c.muted, Modifier.alpha(0.45f))
		Text(text, color = c.muted, style = Theme.text(15f, 650), maxLines = 1)
	}
}

// ── settings ────────────────────────────────────────────────────────────

/** `.wdot`: the amber dot of a config error */
@Composable
fun WarnDot(modifier: Modifier = Modifier) = Box(modifier.size(9.dp).clip(CircleShape).background(Theme.colors.amber))

/**
 * `.gl` + `.list`: a group of [SettingRow]s on one surface, lines between
 * the rows; [label] above it.
 */
@Composable
fun SettingsGroup(modifier: Modifier = Modifier, label: String? = null, content: @Composable ColumnScope.() -> Unit) {
	val c = Theme.colors
	Column(modifier.fillMaxWidth()) {
		if (label != null) Text(label, Modifier.padding(start = 10.dp, end = 10.dp, top = 20.dp, bottom = 8.dp), color = c.muted, style = Theme.text(13f, 650), maxLines = 1)
		else Box(Modifier.size(1.dp, 6.dp))
		Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(c.surface).padding(6.dp)) {
			Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(c.line), verticalArrangement = Arrangement.spacedBy(1.dp), content = content)
		}
	}
}

/**
 * `.li.plain`: icon · label · end. The end, in this order: [warn] dot,
 * [value], [end] (a toggle, [SettingSteps], anything), chevron ([nav]).
 * [danger]: red label and icon (Sign out). Put it in a [SettingsGroup].
 */
@Composable
fun SettingRow(
	icon: String,
	label: String,
	modifier: Modifier = Modifier,
	sub: String? = null,
	value: String? = null,
	warn: Boolean = false,
	nav: Boolean = false,
	danger: Boolean = false,
	enabled: Boolean = true,
	onClick: (() -> Unit)? = null,
	end: @Composable RowScope.() -> Unit = {},
) {
	val c = Theme.colors
	val tone = if (danger) c.red else c.fg
	Row(
		modifier.fillMaxWidth().heightIn(min = 52.dp).background(c.surface)
			.then(if (onClick != null) Modifier.clickable(enabled = enabled, onClick = onClick) else Modifier)
			.alpha(if (enabled) 1f else 0.5f).padding(10.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(13.dp),
	) {
		Box(Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(c.surface2), contentAlignment = Alignment.Center) { Glyph(icon, 21f, tone) }
		Column(Modifier.weight(1f)) {
			Text(label, color = tone, style = Theme.text(15f, 620), maxLines = 1, overflow = TextOverflow.Ellipsis)
			if (!sub.isNullOrEmpty()) Text(sub, Modifier.padding(top = 2.dp), color = c.muted, style = Theme.text(12.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		}
		if (warn) WarnDot()
		if (value != null) Text(value, color = c.muted, style = Theme.text(13.5f), maxLines = 1)
		end()
		if (nav) Glyph("chevron_right", 20f, c.faint)
	}
}

/** a [SettingRow] with a toggle at the end; the whole row toggles */
@Composable
fun SettingToggle(icon: String, label: String, on: Boolean, onChange: (Boolean) -> Unit, modifier: Modifier = Modifier, sub: String? = null, warn: Boolean = false, enabled: Boolean = true) {
	SettingRow(icon, label, modifier, sub = sub, warn = warn, enabled = enabled, onClick = { onChange(!on) }) { KitToggle(on, onChange, enabled = enabled) }
}

/** `.steps`: a few values to tap through, the end of a [SettingRow] */
@Composable
fun SettingSteps(options: List<String>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
	val c = Theme.colors
	Row(modifier.clip(CircleShape).background(c.surface2).padding(3.dp), horizontalArrangement = Arrangement.spacedBy(2.dp)) {
		options.forEachIndexed { index, option ->
			val on = index == selected
			Box(Modifier.clip(CircleShape).background(if (on) c.surface else androidx.compose.ui.graphics.Color.Transparent).clickable { onSelect(index) }.padding(horizontal = 10.dp, vertical = 6.dp)) {
				Text(option, color = if (on) c.fg else c.muted, style = Theme.text(12.5f, 650), maxLines = 1)
			}
		}
	}
}

/** the choices of [LanguageRow]: "" (follow netcore) only for an app's own choice */
internal fun languageOptions(follow: Boolean): List<String> = (if (follow) listOf("") else emptyList()) + Lang.CODES

/** how a language choice is shown: netcore, English, Deutsch */
internal fun languageLabel(code: String): String = when (code) { "" -> "netcore"; "de" -> "Deutsch"; else -> "English" }

/**
 * The Language row, the last row of every settings page, with its picker
 * sheet. Apps: netcore | English | Deutsch ("netcore" follows netcore's
 * language, [Lang.choose]). netcore itself: [follow] false, English |
 * Deutsch through [onCore].
 */
@Composable
fun LanguageRow(follow: Boolean = true, onCore: (String) -> Unit = Lang::chooseCore) {
	var open by remember { mutableStateOf(false) }
	val current = if (follow) Lang.override else Lang.core
	SettingRow("translate", tr("Language"), value = languageLabel(current), nav = true, onClick = { open = true })
	if (open) PickSheet(tr("Language"), languageOptions(follow), current, ::languageLabel, { if (follow) Lang.choose(it) else onCore(it) }, { open = false })
}

/**
 * An app's one settings page (opened by the cog of its first tab): the
 * back header "Settings", the app's [SettingsGroup]s, and Language as the
 * last row ([language] false: netcore, which puts its own LanguageRow last).
 * Fills the screen and scrolls; the app hides its dock meanwhile.
 */
@Composable
fun SettingsPage(
	onBack: () -> Unit,
	modifier: Modifier = Modifier,
	title: String = tr("Settings"),
	language: Boolean = true,
	padding: PaddingValues = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp),
	content: @Composable ColumnScope.() -> Unit = {},
) {
	Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(padding)) {
		BackHeader(title, onBack)
		content()
		if (language) SettingsGroup { LanguageRow() }
	}
}
