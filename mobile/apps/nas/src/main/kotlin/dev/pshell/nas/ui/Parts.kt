package dev.pshell.nas.ui

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.pshell.lib.ui.Ask
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.tr
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.pshell.lib.viewer.PendingImage
import dev.pshell.lib.ui.Bar
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Palette
import dev.pshell.lib.ui.Theme
import dev.pshell.nas.App
import dev.pshell.nas.data.Entry
import dev.pshell.nas.data.Kinds
import dev.pshell.nas.data.Paths

/** The colour of a kind of file (`.li .ic` in the mockup: pdf red, text blue, picture amber). */
fun kindColor(palette: Palette, type: String): Color = when (type) {
	"folder" -> palette.primary
	"pdf" -> palette.red
	"image" -> palette.amber
	"video" -> palette.cyan
	"audio" -> palette.green
	"archive" -> palette.pink
	else -> palette.blue
}

/** A placeholder's two colours by kind, like the mockup's gradients. */
fun placeholder(type: String): Pair<Color, Color> = when (type) {
	"pdf" -> Color(0xFF7A2F2F) to Color(0xFF2A1414)
	"video" -> Color(0xFF25465A) to Color(0xFF0E1A22)
	"image" -> Color(0xFF506A3A) to Color(0xFF1D2716)
	"audio" -> Color(0xFF3A5A3A) to Color(0xFF142214)
	else -> Color(0xFF4A4A6B) to Color(0xFF1A1A2A)
}

fun hasThumb(entry: Entry) = !entry.dir && (entry.thumb || entry.type in setOf("image", "video", "pdf"))

/** `.li .ic`: the kind's icon, or the thumbnail when there is one; folders in the primary colour. */
@Composable
fun EntryIcon(entry: Entry, size: Dp = 42.dp) {
	val app = App.instance
	val type = entry.type
	val folder = type == "folder"
	Box(
		Modifier.size(size).clip(RoundedCornerShape(14.dp)).background(if (folder) Theme.colors.primarySoft else Theme.colors.surface2),
		contentAlignment = Alignment.Center,
	) {
		Glyph(Kinds.icon(type, entry.favorite), 21f, kindColor(Theme.colors, type))
		if (hasThumb(entry) && entry.type == "image") PendingImage(app.nas.thumbUrl(entry.path), app.images, Modifier.fillMaxSize())
	}
}

/** `.li` for a NAS entry: icon, name, "2.4 MB · Mar 3", and what is at the end. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun EntryRow(entry: Entry, subtitle: String, onClick: () -> Unit, onLongClick: (() -> Unit)? = null, end: @Composable RowScope.() -> Unit = {}) {
	Row(
		Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).combinedClickable(onClick = onClick, onLongClick = onLongClick).padding(horizontal = 10.dp, vertical = 11.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		EntryIcon(entry)
		Column(Modifier.weight(1f)) {
			Text(entry.name, color = Theme.colors.fg, style = Theme.text(15f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
			if (subtitle.isNotEmpty()) Text(subtitle, Modifier.padding(top = 2.dp), color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		}
		end()
	}
}

/** `.crumbs`: NAS › … › **here**; a tap goes there. */
@Composable
fun Crumbs(path: String, onPick: (String) -> Unit) {
	val crumbs = Paths.crumbs(path)
	Row(
		Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, bottom = 12.dp).horizontalScroll(rememberScrollState(), reverseScrolling = true),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
	) {
		crumbs.forEachIndexed { index, (target, name) ->
			if (index == 0) Glyph("nas", 15f, Theme.colors.muted)
			else Glyph("chevron_right", 15f, Theme.colors.muted)
			val last = index == crumbs.lastIndex
			Text(name, Modifier.clickable(enabled = !last) { onPick(target) }, color = if (last) Theme.colors.fg else Theme.colors.muted, style = Theme.text(13f, if (last) 600 else 400), maxLines = 1)
		}
	}
}

/** `.recent`: a card of the strip – a thumbnail or the kind on its colours, the name, a line. */
@Composable
fun RecentCard(entry: Entry, line: String, onClick: () -> Unit) {
	val app = App.instance
	val (c1, c2) = placeholder(entry.type)
	Column(Modifier.width(104.dp).clickable(onClick = onClick)) {
		Box(Modifier.fillMaxWidth().height(74.dp).clip(RoundedCornerShape(16.dp)).background(Brush.linearGradient(listOf(c1, c2))), contentAlignment = Alignment.Center) {
			Glyph(when (entry.type) { "video" -> "play"; "pdf" -> "file_pdf_box"; "image" -> "image_outline"; else -> Kinds.icon(entry.type) }, 28f, Color.White.copy(alpha = 0.85f))
			if (hasThumb(entry)) PendingImage(app.nas.thumbUrl(entry.path), app.images, Modifier.fillMaxSize())
		}
		Text(entry.name, Modifier.padding(top = 6.dp), color = Theme.colors.fg, style = Theme.text(12f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		Text(line, color = Theme.colors.muted, style = Theme.text(11f), maxLines = 1)
	}
}

/** `.fab` */
@Composable
fun Fab(icon: String, text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
	Row(
		modifier.height(56.dp).clip(RoundedCornerShape(20.dp)).background(Theme.colors.primary).clickable(onClick = onClick).padding(horizontal = 20.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
	) {
		Glyph(icon, 22f, Theme.colors.onPrimary)
		Text(text, color = Theme.colors.onPrimary, style = Theme.text(14.5f, 600))
	}
}

/** `.prog`: a bar and its number */
@Composable
fun Prog(fraction: Float, text: String, color: Color = Theme.colors.primary) {
	Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		Bar(fraction, Modifier.weight(1f), color)
		Text(text, Modifier.width(44.dp), color = Theme.colors.muted, style = Theme.text(11.5f), maxLines = 1, textAlign = androidx.compose.ui.text.style.TextAlign.End)
	}
}

/** `.li` with free content for the lines */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun Row2(icon: String, iconColor: Color, title: String, onClick: (() -> Unit)? = null, onLongClick: (() -> Unit)? = null, folder: Boolean = false, lines: @Composable ColumnScope.() -> Unit = {}, end: @Composable RowScope.() -> Unit = {}) {
	val click = if (onClick != null || onLongClick != null) Modifier.combinedClickable(onClick = onClick ?: {}, onLongClick = onLongClick) else Modifier
	Row(
		Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).then(click).padding(horizontal = 10.dp, vertical = 11.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Box(Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(if (folder) Theme.colors.primarySoft else Theme.colors.surface2), contentAlignment = Alignment.Center) {
			Glyph(icon, 21f, iconColor)
		}
		Column(Modifier.weight(1f)) {
			Text(title, color = Theme.colors.fg, style = Theme.text(15f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
			lines()
		}
		end()
	}
}

@Composable
fun Line2(text: String, color: Color = Theme.colors.muted) {
	Text(text, Modifier.padding(top = 2.dp), color = color, style = Theme.text(12.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** `.chip` / `.chip.on`, clickable */
@Composable
fun ToggleChip(text: String, icon: String? = null, on: Boolean = false, height: Dp = 28.dp, onClick: () -> Unit) {
	Row(
		Modifier.height(height).clip(CircleShape).background(if (on) Theme.colors.primarySoft else Theme.colors.surface2).clickable(onClick = onClick).padding(horizontal = 11.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
	) {
		if (icon != null) Glyph(icon, 15f, if (on) Theme.colors.primary else Theme.colors.fg)
		Text(text, color = if (on) Theme.colors.primary else Theme.colors.fg, style = Theme.text(12.5f, if (on) 600 else 400), maxLines = 1)
	}
}

/** A small round icon at a row's end. */
@Composable
fun EndIcon(icon: String, color: Color = Theme.colors.faint, size: Float = 20f, onClick: () -> Unit) {
	Box(Modifier.size(36.dp).clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) { Glyph(icon, size, color) }
}

/** `.ph`: a square photo tile from the NAS, the video marked. */
@Composable
fun PhotoTile(path: String, video: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
	val app = App.instance
	Box(modifier.aspectRatio(1f).clip(RoundedCornerShape(4.dp)).background(Brush.linearGradient(listOf(Color(0xFF5B4636), Color(0xFF2C2620)))).clickable(onClick = onClick)) {
		PendingImage(app.nas.thumbUrl(path), app.images, Modifier.fillMaxSize())
		if (video) Box(Modifier.align(Alignment.BottomEnd).padding(4.dp)) { Glyph("play", 14f, Color.White) }
	}
}

/** The NAS does not answer. */
@Composable
fun Unreachable(app: App) {
	val problem by app.nas.problem.collectAsState()
	Card {
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
			Glyph("nas", 22f, Theme.colors.muted)
			Text(problem.ifEmpty { tr("NAS not reachable") }, color = Theme.colors.fg, style = Theme.text(14f))
		}
	}
}

/** A name asked for: a new folder, a rename. */
@Composable
fun NameDialog(title: String, start: String, confirm: String, onDismiss: () -> Unit, onDone: (String) -> Unit) {
	var name by remember { mutableStateOf(start) }
	Ask(title, confirm, enabled = name.isNotBlank() && '/' !in name, onConfirm = { onDone(name.trim()) }, onDismiss = onDismiss) {
		Field(name, { name = it }, tr("Name"), onDone = { if (name.isNotBlank() && '/' !in name) onDone(name.trim()) })
	}
}
