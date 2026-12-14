package dev.pshell.system.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.lib.link.PcState
import dev.pshell.lib.ui.BigNumber
import dev.pshell.lib.ui.DockSpace
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.KitToggle
import dev.pshell.lib.ui.LargeTitle
import dev.pshell.lib.ui.Icons
import dev.pshell.lib.ui.Theme
import dev.pshell.system.App
import dev.pshell.system.data.Repo
import dev.pshell.system.data.Task
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** `.chip` that can be on, with an optional leading icon and a live dot. */
@Composable
fun Pill(text: String, on: Boolean = false, icon: String? = null, live: Boolean? = null, onClick: () -> Unit = {}) {
	val fg = if (on) Theme.colors.onPrimary else Theme.colors.fg
	Row(
		Modifier.height(36.dp).clip(RoundedCornerShape(12.dp)).background(if (on) Theme.colors.primary else Theme.colors.surface2).clickable(onClick = onClick).padding(horizontal = 14.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp),
	) {
		if (icon != null) Glyph(icon, 16f, fg)
		Text(text, color = fg, style = Theme.text(13.5f, if (on) 650 else 550), maxLines = 1)
		if (live != null) Box(Modifier.size(7.dp).clip(CircleShape).background(if (live) (if (on) Theme.colors.onPrimary else Theme.colors.green) else Theme.colors.faint))
	}
}

@Composable
fun ChipRow(bottom: Int = 14, content: @Composable RowScope.() -> Unit) {
	Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = bottom.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), content = content)
}

fun pcIcon(pc: PcState): String = if (pc.kind == "laptop") "laptop" else "monitor"

/** `.pcsel`: the member's PCs (and the server on Monitor); [label] adds to a PC's name ("cogi · 23"). */
@Composable
fun PcChips(pcs: List<PcState>, selected: String, server: Boolean = false, label: (PcState) -> String = { it.name }, onSelect: (String) -> Unit) {
	val shown = if (server && selected == Repo.SERVER) Repo.SERVER else Repo.choose(selected, pcs)?.id
	if (pcs.size <= 1 && !server) return
	ChipRow {
		for (pc in pcs) Pill(label(pc), on = pc.id == shown, icon = pcIcon(pc), live = pc.linked) { onSelect(pc.id) }
		if (server) Pill("Server", on = shown == Repo.SERVER, icon = "server") { onSelect(Repo.SERVER) }
	}
}

/** `.sw` */
@Composable
fun Switch(on: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) = KitToggle(on, onChange, enabled = enabled)

/** `.large` with what sits at its end (the tab's title) */
@Composable
fun Head(title: String, trailing: @Composable RowScope.() -> Unit = {}) {
	Row(Modifier.fillMaxWidth().padding(top = 10.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
		LargeTitle(title, Modifier.weight(1f))
		trailing()
	}
}

/** `.pl`: an icon, a name with a muted line, a switch. [sub]: indented under the one before, without an icon. */
@Composable
fun SwitchRow(title: String, on: Boolean, icon: String? = null, sub: Boolean = false, line: String = "", lineColor: Color = Theme.colors.muted, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
	Row(
		Modifier.fillMaxWidth().padding(start = if (sub) 56.dp else 10.dp, end = 10.dp, top = 9.dp, bottom = 9.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		if (icon != null && !sub) Box(Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(Theme.colors.surface2), contentAlignment = Alignment.Center) { Glyph(icon, 19f) }
		Column(Modifier.weight(1f)) {
			Text(title, color = Theme.colors.fg, style = Theme.text(if (sub) 14f else 15f, if (sub) 400 else 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
			if (line.isNotEmpty()) Text(line, color = lineColor, style = Theme.text(12f), maxLines = 2, overflow = TextOverflow.Ellipsis)
		}
		Switch(on, enabled, onChange)
	}
}

/** `.head` of a page: back, the title, what is at the end. */
@Composable
fun PageHead(title: String, back: () -> Unit, trailing: @Composable RowScope.() -> Unit = {}) {
	Row(Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, top = 8.dp, bottom = 14.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
		dev.pshell.lib.ui.IconBtn("chevron_left", back)
		Text(title, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(22f, 700, (-0.4).sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
		trailing()
	}
}

/** A page's scrolling column with the mockup's gutter. */
@Composable
fun Screen(content: @Composable ColumnScope.() -> Unit) {
	Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 18.dp, end = 18.dp)) {
		content()
		// room for the floating dock
		Spacer(Modifier.navigationBarsPadding().height(DockSpace + 12.dp))
	}
}

/** `.alert`: amber card with an icon, a bold line, a muted one, and something at the end. */
@Composable
fun AlertBox(icon: String, title: String, text: String, color: Color = Theme.colors.amber, onClick: (() -> Unit)? = null, end: @Composable RowScope.() -> Unit = {}) {
	Row(
		Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(color.copy(alpha = 0.13f))
			.then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(horizontal = 14.dp, vertical = 12.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Glyph(icon, 22f, color)
		Column(Modifier.weight(1f)) {
			Text(title, color = Theme.colors.fg, style = Theme.text(14f, 700), maxLines = 2, overflow = TextOverflow.Ellipsis)
			if (text.isNotEmpty()) Text(text, color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 3, overflow = TextOverflow.Ellipsis)
		}
		end()
	}
}

/** `.facts`: big numbers in a row, each with its small line. */
@Composable
fun Facts(vararg facts: Triple<String, String, Color?>) {
	Row(Modifier.padding(bottom = 12.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
		for ((value, label, color) in facts) {
			Column(Modifier.weight(1f).clip(RoundedCornerShape(22.dp)).background(color?.copy(alpha = 0.14f) ?: Theme.colors.surface).padding(horizontal = 14.dp, vertical = 12.dp)) {
				Text(value, color = color ?: Theme.colors.fg, style = Theme.text(20f, 750, (-0.5).sp), maxLines = 1)
				Text(label, Modifier.padding(top = 2.dp), color = Theme.colors.muted, style = Theme.text(11.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
			}
		}
	}
}

/** A line of values over time, 0…1. */
@Composable
fun Sparkline(values: List<Float>, color: Color, modifier: Modifier = Modifier, fill: Boolean = false) {
	Canvas(modifier) {
		if (values.size < 2) return@Canvas
		val step = size.width / (values.size - 1)
		val path = Path()
		values.forEachIndexed { index, value ->
			val point = Offset(index * step, size.height * (1f - value.coerceIn(0f, 1f)) * 0.92f + size.height * 0.04f)
			if (index == 0) path.moveTo(point.x, point.y) else path.lineTo(point.x, point.y)
		}
		if (fill) {
			val area = Path().apply { addPath(path); lineTo(size.width, size.height); lineTo(0f, size.height); close() }
			drawPath(area, androidx.compose.ui.graphics.Brush.verticalGradient(listOf(color.copy(alpha = 0.32f), color.copy(alpha = 0f))))
		}
		drawPath(path, color, style = Stroke(width = 2.5.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
	}
}

/** `.meter`: a tile with a key, the value, a small line and its graph. */
@Composable
fun Meter(modifier: Modifier, icon: String, key: String, value: String, small: String, history: List<Float>, color: Color) {
	Column(modifier.clip(RoundedCornerShape(26.dp)).background(Theme.colors.surface).padding(16.dp)) {
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
			Glyph(icon, 16f, Theme.colors.muted)
			Text(key, color = Theme.colors.muted, style = Theme.text(12.5f, 550))
		}
		BigNumber(value, Modifier.padding(top = 8.dp), size = 26f)
		Text(small, color = Theme.colors.muted, style = Theme.text(11.5f), maxLines = 1)
		Sparkline(history, color, Modifier.padding(top = 10.dp).fillMaxWidth().height(36.dp), fill = true)
	}
}

@Composable
fun Muted(text: String, modifier: Modifier = Modifier) {
	Text(text, modifier, color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 2, overflow = TextOverflow.Ellipsis)
}

/** Nothing to show: an icon and a line in the middle. */
@Composable
fun Empty(icon: String, text: String, action: (@Composable () -> Unit)? = null) {
	Column(Modifier.fillMaxWidth().padding(vertical = 40.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
		Glyph(icon, 40f, Theme.colors.faint)
		Text(text, color = Theme.colors.muted, style = Theme.text(14f))
		action?.invoke()
	}
}

/** A round button at the end of a row (`.bt span`, `.p` the primary one). */
@Composable
fun Ctl(icon: String, primary: Boolean = false, color: Color = Theme.colors.fg, onClick: () -> Unit) {
	Box(
		Modifier.size(36.dp).clip(CircleShape).background(if (primary) Theme.colors.primary else Theme.colors.surface2).clickable(onClick = onClick),
		contentAlignment = Alignment.Center,
	) { Glyph(icon, 18f, if (primary) Theme.colors.onPrimary else color) }
}

/** A task's glyph: its own icon when the shell's font has it, else by kind. */
fun taskIcon(task: Task): String = when {
	task.paused -> "pause"
	task.icon.isNotEmpty() && Icons.has(task.icon) -> task.icon
	task.icon.isNotEmpty() && Icons.has(task.icon.lowercase()) -> task.icon.lowercase()
	task.kind == "service" -> "application_cog_outline"
	task.kind == "app" -> "application_outline"
	else -> "console"
}

/** A picture of a PC (`/blob/…`) as it loads; null while it does or when there is none. */
@Composable
fun blobImage(app: App, pc: String, path: String, width: Int = 720): ImageBitmap? {
	var image by remember(pc, path) { mutableStateOf<ImageBitmap?>(null) }
	LaunchedEffect(pc, path) {
		if (path.isEmpty() || pc.isEmpty()) return@LaunchedEffect
		image = withContext(Dispatchers.IO) {
			val bytes = app.core.blob(pc, path) ?: return@withContext null
			val bounds = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
			android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
			var sample = 1
			while (bounds.outWidth / (sample * 2) >= width) sample *= 2
			android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
		}
	}
	return image
}

@Composable
fun Picture(image: ImageBitmap?, modifier: Modifier, fallback: Color = Theme.colors.surface2) {
	Box(modifier.background(fallback)) {
		if (image != null) Image(image, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
	}
}

/** The sheets over everything: a task's, or a list to choose from. */
@Composable
fun Sheets(app: App, nav: Nav) {
	val sheet = nav.sheet
	AnimatedVisibility(sheet != null, enter = fadeIn(), exit = fadeOut()) {
		Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)).clickable(remember { MutableInteractionSource() }, null) { nav.sheet = null })
	}
	AnimatedVisibility(sheet != null, Modifier.fillMaxSize(), enter = slideInVertically { it }, exit = slideOutVertically { it }) {
		Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
			// what was shown stays while the sheet slides out
			var last by remember { mutableStateOf(sheet) }
			if (sheet != null) last = sheet
			Column(
				Modifier.fillMaxWidth().heightIn(max = 640.dp).clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(Theme.colors.surface)
					.clickable(remember { MutableInteractionSource() }, null) {}.navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 20.dp),
			) {
				Box(Modifier.align(Alignment.CenterHorizontally).padding(bottom = 12.dp).size(36.dp, 4.dp).clip(RoundedCornerShape(2.dp)).background(Theme.colors.surface3))
				when (val shown = last) {
					is Sheet.Task -> TaskSheet(app, nav, shown.pc, shown.task)
					is Sheet.Choose -> ChooseSheet(nav, shown)
					null -> Unit
				}
			}
		}
	}
}

@Composable
private fun ChooseSheet(nav: Nav, sheet: Sheet.Choose) {
	if (sheet.title.isNotEmpty()) Text(sheet.title, Modifier.padding(start = 6.dp, end = 6.dp, bottom = 6.dp), color = Theme.colors.fg, style = Theme.text(16f, 700))
	Column(Modifier.verticalScroll(rememberScrollState())) {
		for (choice in sheet.choices) {
			Row(
				Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable { nav.sheet = null; choice.run() }.padding(horizontal = 8.dp, vertical = 12.dp),
				verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
			) {
				Glyph(choice.icon, 22f, if (choice.danger) Theme.colors.red else Theme.colors.muted)
				Column(Modifier.weight(1f)) {
					Text(choice.label, color = if (choice.danger) Theme.colors.red else Theme.colors.fg, style = Theme.text(15f), maxLines = 1, overflow = TextOverflow.Ellipsis)
					if (choice.sub.isNotEmpty()) Muted(choice.sub)
				}
			}
		}
	}
}

@Composable
fun HSpace(width: Int) = Spacer(Modifier.width(width.dp))
