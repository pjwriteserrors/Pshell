package dev.pshell.messages.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme
import dev.pshell.messages.data.Threads

/** a colour of the palette for a name, the same every time */
@Composable
fun tint(name: String): Color {
	val colors = listOf(Theme.colors.blue, Theme.colors.amber, Theme.colors.pink, Theme.colors.green, Theme.colors.cyan)
	return colors[(name.lowercase().hashCode() and 0x7fffffff) % colors.size]
}

/** `.av`: initials on a colour */
@Composable
fun Avatar(name: String, size: Dp = 44.dp, color: Color? = null, muted: Boolean = false) {
	val back = if (muted) Theme.colors.surface3 else color ?: tint(name)
	Box(Modifier.size(size).clip(CircleShape).background(back), contentAlignment = Alignment.Center) {
		Text(
			Threads.initials(name), color = if (muted) Theme.colors.fg else Color(0xFF1D0F08),
			style = Theme.text(if (size < 40.dp) 12f else 15f, 700), maxLines = 1,
		)
	}
}

/** `.tag` */
@Composable
fun Tag(text: String) {
	Text(text, Modifier.clip(RoundedCornerShape(5.dp)).background(Theme.colors.surface3).padding(horizontal = 6.dp, vertical = 1.dp),
		color = Theme.colors.muted, style = Theme.text(10.5f, 700), maxLines = 1)
}

/** `.ch .n` */
@Composable
fun Count(n: Int) {
	Box(Modifier.heightIn(min = 20.dp).widthIn(min = 20.dp).clip(RoundedCornerShape(10.dp)).background(Theme.colors.primary).padding(horizontal = 5.dp),
		contentAlignment = Alignment.Center) {
		Text("$n", color = Theme.colors.onPrimary, style = Theme.text(11f, 700))
	}
}

/** `.ch`: a chat in a list */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun ChatLine(
	title: String, sub: String, time: String, unread: Int, modifier: Modifier = Modifier, avatar: @Composable () -> Unit,
	titleEnd: @Composable RowScope.() -> Unit = {}, onLongClick: (() -> Unit)? = null, onClick: () -> Unit,
) {
	val bold = unread > 0
	Row(
		modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).combinedClickable(onClick = onClick, onLongClick = onLongClick).padding(horizontal = 8.dp, vertical = 10.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		avatar()
		Column(Modifier.weight(1f)) {
			Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
				Text(title, Modifier.weight(1f, fill = false), color = Theme.colors.fg, style = Theme.text(15f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
				titleEnd()
			}
			Text(sub, Modifier.padding(top = 2.dp), color = if (bold) Theme.colors.fg else Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		}
		Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(5.dp)) {
			Text(time, color = Theme.colors.faint, style = Theme.text(11f))
			if (unread > 0) Count(unread)
		}
	}
}

/** `.chip` / `.chip.on` that does something */
@Composable
fun Pill(text: String, icon: String? = null, on: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
	Row(
		Modifier.height(28.dp).clip(CircleShape).background(if (on) Theme.colors.primarySoft else Theme.colors.surface2)
			.clickable(enabled = enabled, onClick = onClick).padding(horizontal = 11.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
	) {
		val color = if (on) Theme.colors.primary else if (enabled) Theme.colors.fg else Theme.colors.faint
		if (icon != null) Glyph(icon, 15f, color)
		Text(text, color = color, style = Theme.text(12.5f, if (on) 600 else 400), maxLines = 1)
	}
}

/** `.card.mini` */
@Composable
fun Mini(content: @Composable ColumnScope.() -> Unit) {
	Column(
		Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Theme.colors.surface).padding(horizontal = 12.dp, vertical = 2.dp),
		content = content,
	)
}

/** `.mini .m` */
@Composable
fun MiniRow(icon: String, label: String, first: Boolean, value: String = "", strong: Boolean = false, onClick: (() -> Unit)? = null) {
	if (!first) Box(Modifier.fillMaxWidth().height(1.dp).background(Theme.colors.line))
	Row(
		Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(vertical = 9.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
	) {
		Glyph(icon, 18f, Theme.colors.muted)
		Text(label, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(13.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		if (value.isNotEmpty()) Text(value, color = if (strong) Theme.colors.fg else Theme.colors.muted, style = Theme.text(13f), maxLines = 1)
	}
}

/** `.label` with an icon */
@Composable
fun IconLabel(icon: String?, text: String, top: Dp = 14.dp) {
	Row(Modifier.padding(start = 4.dp, end = 4.dp, top = top, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
		if (icon != null) Glyph(icon, 13f, Theme.colors.muted)
		Text(text, color = Theme.colors.muted, style = Theme.text(12f, 600))
	}
}

/** `.sn`: a line of a sheet */
@Composable
fun SheetLine(icon: String, text: String, end: String = "", onClick: () -> Unit) {
	Row(
		Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 12.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Glyph(icon, 20f, Theme.colors.muted)
		Text(text, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14.5f))
		if (end.isNotEmpty()) Text(end, color = Theme.colors.muted, style = Theme.text(12.5f))
	}
}

/** what a list says while it has nothing */
@Composable
fun Empty(text: String) {
	Text(text, Modifier.fillMaxWidth().padding(vertical = 28.dp), color = Theme.colors.faint, style = Theme.text(13.5f),
		textAlign = androidx.compose.ui.text.style.TextAlign.Center)
}
