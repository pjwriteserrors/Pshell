package dev.pshell.work.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme
import dev.pshell.work.data.Entry
import dev.pshell.work.data.Session

object Say {
	/** "5 h 45" */
	fun hours(minutes: Int): String = "${minutes / 60} h %02d".format(minutes % 60)

	/** "1:15" */
	fun hm(minutes: Int): String = "${minutes / 60}:%02d".format(minutes % 60)

	/** "1:24:10" */
	fun clock(seconds: Long): String {
		val s = seconds.coerceAtLeast(0)
		return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s % 3600 / 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
	}

	fun litres(ml: Int): String = "%.1f l".format(ml / 1000.0)

	fun ticket(id: Long?) = if (id == null) "" else "#$id"

	/** the session's seconds so far (segments, the open one up to now) */
	fun elapsed(session: Session, now: Long): Long = session.run.segs.sumOf { (start, end) -> ((end ?: now) - start).coerceAtLeast(0) }
}

/** `.tag` / `.tag.ok` / `.tag.warn` */
@Composable
fun Tag(text: String, kind: String = "") {
	val (bg, fg) = when (kind) {
		"ok" -> Theme.colors.green.copy(alpha = 0.16f) to Theme.colors.green
		"warn" -> Theme.colors.amber.copy(alpha = 0.16f) to Theme.colors.amber
		else -> Theme.colors.surface3 to Theme.colors.muted
	}
	Text(text, Modifier.clip(RoundedCornerShape(5.dp)).background(bg).padding(horizontal = 6.dp, vertical = 1.dp), color = fg, style = Theme.text(10.5f, 700), maxLines = 1)
}

/** `.ent`: a line of entries (Today, Start, Day) */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun EntryLine(
	title: String, modifier: Modifier = Modifier, lead: (@Composable () -> Unit)? = null, onClick: (() -> Unit)? = null, onLongClick: (() -> Unit)? = null,
	selected: Boolean = false, sub: @Composable RowScope.() -> Unit = {}, end: @Composable RowScope.() -> Unit = {},
) {
	val click = if (onClick != null || onLongClick != null) Modifier.combinedClickable(onClick = onClick ?: {}, onLongClick = onLongClick) else Modifier
	Row(
		modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(if (selected) Theme.colors.surface2 else Color.Transparent).then(click).padding(10.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		lead?.invoke()
		Column(Modifier.weight(1f)) {
			Text(title, color = Theme.colors.fg, style = Theme.text(14.5f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
			Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), content = sub)
		}
		end()
	}
}

@Composable
fun Muted(text: String, size: Float = 12f) {
	Text(text, color = Theme.colors.muted, style = Theme.text(size), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** `.ent .d` */
@Composable
fun Duration(text: String) = Text(text, color = Theme.colors.fg, style = Theme.text(14.5f, 700))

/** `.ent .play` (primary: the filled one of "Looks like") */
@Composable
fun PlayButton(primary: Boolean = false, icon: String = "play", onClick: () -> Unit) {
	Box(
		Modifier.size(34.dp).clip(CircleShape).background(if (primary) Theme.colors.primary else Theme.colors.surface2).clickable(onClick = onClick),
		contentAlignment = Alignment.Center,
	) { Glyph(icon, 18f, if (primary) Theme.colors.onPrimary else Theme.colors.fg) }
}

/** `.card.mini` rows */
@Composable
fun Mini(content: @Composable () -> Unit) {
	Column(
		Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Theme.colors.surface).padding(horizontal = 12.dp, vertical = 2.dp),
	) { content() }
}

@Composable
fun MiniRow(icon: String, label: String, first: Boolean = false, onClick: (() -> Unit)? = null, end: @Composable RowScope.() -> Unit = {}) {
	if (!first) Box(Modifier.fillMaxWidth().height(1.dp).background(Theme.colors.line))
	Row(
		Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(vertical = 9.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
	) {
		Glyph(icon, 18f, Theme.colors.muted)
		Text(label, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(13.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		end()
	}
}

@Composable
fun MiniValue(text: String, strong: Boolean = false) =
	Text(text, color = if (strong) Theme.colors.fg else Theme.colors.muted, style = Theme.text(13f, if (strong) 600 else 400), maxLines = 1)

/** `.sw` */
@Composable
fun Switch(on: Boolean, onChange: (Boolean) -> Unit) {
	Box(
		Modifier.size(37.dp, 22.dp).clip(CircleShape).background(if (on) Theme.colors.primary else Theme.colors.surface3).clickable { onChange(!on) },
	) {
		Box(Modifier.offset(x = if (on) 18.dp else 3.dp, y = 3.dp).size(16.dp).clip(CircleShape).background(if (on) Theme.colors.onPrimary else Theme.colors.faint))
	}
}

/** `.chip` that does something (`.chip.on` when selected) */
@Composable
fun ActionChip(text: String, icon: String? = null, on: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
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

/** the second line of an entry: its ticket, or "no ticket" */
@Composable
fun RowScope.TicketLine(entry: Entry, missing: String = "no ticket") {
	if (entry.taskId == null) Tag(missing, "warn")
	else Muted(listOf(entry.projectName.ifEmpty { entry.project.substringBefore(" / ") }, Say.ticket(entry.taskId)).filter { it.isNotEmpty() }.joinToString(" · "))
}

/** `.task` */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun TaskLine(icon: String, iconColor: Color, text: String, sub: String, done: Boolean, priority: Int, onClick: () -> Unit, onLongClick: () -> Unit, onIcon: () -> Unit) {
	Row(
		Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).combinedClickable(onClick = onClick, onLongClick = onLongClick).padding(horizontal = 10.dp, vertical = 9.dp),
		verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(10.dp),
	) {
		Box(Modifier.clip(CircleShape).clickable(onClick = onIcon)) { Glyph(icon, 21f, iconColor) }
		Column(Modifier.weight(1f)) {
			Text(
				text, color = if (done) Theme.colors.faint else Theme.colors.fg, style = Theme.text(14f),
				textDecoration = if (done) TextDecoration.LineThrough else null,
			)
			if (sub.isNotEmpty()) Text(sub, Modifier.padding(top = 2.dp), color = Theme.colors.muted, style = Theme.text(11.5f), maxLines = 2, overflow = TextOverflow.Ellipsis)
		}
		if (priority >= 2) Glyph("arrow_up_bold", 15f, if (priority == 3) Theme.colors.red else Theme.colors.amber)
		else if (priority == 1) Glyph("arrow_down_bold", 15f, Theme.colors.muted)
	}
}

/** `.grp` */
@Composable
fun GroupHead(name: String, count: Int) {
	Row(Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, top = 12.dp, bottom = 4.dp)) {
		Text(name.uppercase(), Modifier.weight(1f), color = Theme.colors.faint, style = Theme.text(11f, 700, 0.4.sp), maxLines = 1)
		Text("$count", color = Theme.colors.faint, style = Theme.text(11f, 700, 0.4.sp))
	}
}

@Composable
fun Spaced(width: Int) = Box(Modifier.width(width.dp))

/** `.lnk`: one row to the app that owns a feature (Notes → Mind, Agents → System) */
@Composable
fun LinkRow(icon: String, title: String, to: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
	Row(
		modifier.padding(top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Theme.colors.surface).clickable(onClick = onClick)
			.padding(horizontal = 14.dp, vertical = 12.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Box(Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(Theme.colors.surface2), contentAlignment = Alignment.Center) { Glyph(icon, 19f, Theme.colors.muted) }
		Text(title, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14.5f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
		Text(to, color = Theme.colors.muted, style = Theme.text(12.5f, 600), maxLines = 1)
		Glyph("chevron_right", 18f, Theme.colors.faint)
	}
}

/** opens [intent] (another pshell app), or says it is not installed */
fun openOther(context: android.content.Context, intent: android.content.Intent?, say: (String) -> Unit) {
	if (intent == null || runCatching { context.startActivity(intent) }.isFailure) say(dev.pshell.lib.ui.tr("Not installed"))
}
