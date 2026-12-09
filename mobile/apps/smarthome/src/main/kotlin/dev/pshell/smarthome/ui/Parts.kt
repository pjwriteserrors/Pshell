package dev.pshell.smarthome.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.lib.ui.Bar
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Theme
import dev.pshell.smarthome.data.Rgb
import kotlinx.coroutines.launch

// The pieces of docs/mockups/smarthome-app.html that :lib:ui does not have, one per CSS class.

fun Rgb.color() = Color(argb)

/** `.body`: a scrolling column with the mockup's padding, pulled down to refresh. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Body(onRefresh: (suspend () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
	var refreshing by remember { mutableStateOf(false) }
	val scope = rememberCoroutineScope()
	val column = @Composable {
		Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = 24.dp)), content = content)
	}
	if (onRefresh == null) column() else PullToRefreshBox(refreshing, onRefresh = {
		refreshing = true
		scope.launch {
			runCatching { onRefresh() }
			refreshing = false
		}
	}, Modifier.fillMaxSize()) { column() }
}

/** `.head` of a page: back, an h2 of 22, what is at the end. */
@Composable
fun PageHead(title: String, onBack: () -> Unit, size: Float = 22f, trailing: @Composable RowScope.() -> Unit = {}) {
	Row(Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, top = 8.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
		IconBtn("chevron_left", onBack)
		Text(title, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(size, 700, (-0.5).sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
		trailing()
	}
}

/** `.chip` that can be on (`.chip.on`) */
@Composable
fun Pill(text: String, on: Boolean = false, icon: String? = null, modifier: Modifier = Modifier, onClick: () -> Unit) {
	Row(
		modifier.height(28.dp).clip(CircleShape).background(if (on) Theme.colors.primarySoft else Theme.colors.surface2).clickable(onClick = onClick).padding(horizontal = 11.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
	) {
		if (icon != null) Glyph(icon, 15f, if (on) Theme.colors.primary else Theme.colors.fg)
		Text(text, color = if (on) Theme.colors.primary else Theme.colors.fg, style = Theme.text(12.5f, if (on) 600 else 400), maxLines = 1)
	}
}

/** `.sw`: the mockup's switch (plugs, follows, settings) */
@Composable
fun Switch(on: Boolean, scale: Float = 1f, onChange: (Boolean) -> Unit) {
	Box(
		Modifier.size((46 * scale).dp, (28 * scale).dp).clip(CircleShape).background(if (on) Theme.colors.primary else Theme.colors.surface3)
			.clickable { onChange(!on) },
	) {
		Box(
			Modifier.padding(start = ((if (on) 22 else 4) * scale).dp, top = (4 * scale).dp).size((20 * scale).dp).clip(CircleShape)
				.background(if (on) Theme.colors.onPrimary else Theme.colors.faint),
		)
	}
}

/** `.grp`: the small upper-case title over a compact card */
@Composable
fun Grp(text: String) {
	Text(text.uppercase(), Modifier.padding(start = 6.dp, end = 6.dp, top = 12.dp, bottom = 4.dp), color = Theme.colors.faint, style = Theme.text(11f, 700, 0.4.sp))
}

/** `.card.mini`: compact rows, a line between them */
@Composable
fun Mini(content: @Composable ColumnScope.() -> Unit) {
	Column(Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(Theme.colors.surface).padding(horizontal = 12.dp, vertical = 2.dp), content = content)
}

/** `.mini .m`: a key, its value or a control at the end; a line over all but the first */
@Composable
fun MiniRow(key: String, value: String? = null, icon: String? = null, first: Boolean = false, muted: Boolean = false, onClick: (() -> Unit)? = null, end: @Composable RowScope.() -> Unit = {}) {
	Column {
		if (!first) Box(Modifier.fillMaxWidth().height(1.dp).background(Theme.colors.line))
		Row(
			Modifier.fillMaxWidth().then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier).padding(vertical = 9.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
		) {
			if (icon != null) Glyph(icon, 18f, Theme.colors.muted)
			Text(key, Modifier.weight(1f), color = if (muted) Theme.colors.muted else Theme.colors.fg, style = Theme.text(13f), maxLines = 1, overflow = TextOverflow.Ellipsis)
			if (value != null) Text(value, color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1)
			end()
		}
	}
}

/** `.modeseg` / `.mode`: one of a few, the chosen one raised */
@Composable
fun Segmented(options: List<String>, selected: Int, modifier: Modifier = Modifier, icons: List<String>? = null, onSelect: (Int) -> Unit) {
	Row(modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(Theme.colors.surface2).padding(3.dp)) {
		options.forEachIndexed { index, label ->
			val on = index == selected
			Row(
				Modifier.weight(1f).clip(RoundedCornerShape(11.dp)).background(if (on) Theme.colors.surface3 else Color.Transparent)
					.clickable { onSelect(index) }.padding(vertical = 8.dp),
				horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically,
			) {
				icons?.getOrNull(index)?.let { Glyph(it, 14f, if (on) Theme.colors.fg else Theme.colors.muted) }
				Text(label, color = if (on) Theme.colors.fg else Theme.colors.muted, style = Theme.text(12.5f, 600), maxLines = 1)
			}
		}
	}
}

/**
 * `.kv`: a label, a bar that drags, the value. [onChange] while dragging
 * (0–1), [onDone] when the finger lets go.
 */
@Composable
fun KvSlider(label: String, value: Float, shown: String, onDone: (Float) -> Unit = {}, onChange: (Float) -> Unit) {
	var width by remember { mutableFloatStateOf(1f) }
	val change by rememberUpdatedState(onChange)
	val done by rememberUpdatedState(onDone)
	var live by remember { mutableFloatStateOf(-1f) }
	Row(Modifier.fillMaxWidth().padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
		Text(label, color = Theme.colors.muted, style = Theme.text(12.5f))
		Box(
			Modifier.weight(1f).height(22.dp).pointerInput(Unit) {
				width = size.width.toFloat()
				detectTapGestures { offset ->
					val f = (offset.x / size.width).coerceIn(0f, 1f)
					change(f)
					done(f)
				}
			}.pointerInput(Unit) {
				detectHorizontalDragGestures(
					onDragStart = { offset -> live = (offset.x / size.width).coerceIn(0f, 1f); change(live) },
					onDragEnd = { if (live >= 0) done(live); live = -1f },
					onDragCancel = { live = -1f },
				) { change2, _ ->
					live = (change2.position.x / size.width).coerceIn(0f, 1f)
					change(live)
				}
			},
			contentAlignment = Alignment.CenterStart,
		) { Bar(if (live >= 0) live else value, Modifier.fillMaxWidth()) }
		Text(shown, Modifier.width(30.dp), color = Theme.colors.fg, style = Theme.text(12.5f, 600), textAlign = TextAlign.End)
	}
}

/**
 * `.tile`: a light in its real colours. The fill's width is the brightness;
 * a tap toggles, a sideways drag sets the brightness, the small button opens
 * the details. [colours] empty = off look.
 */
@Composable
fun LightTile(
	name: String, icon: String?, value: String, colours: List<Color>, on: Boolean, brightness: Float,
	modifier: Modifier = Modifier, height: Dp = 118.dp, valueIcon: String? = null, dragHint: Boolean = false,
	onMore: (() -> Unit)? = null, onToggle: () -> Unit, onBrightness: ((Float, Boolean) -> Unit)? = null,
) {
	val toggle by rememberUpdatedState(onToggle)
	val bright by rememberUpdatedState(onBrightness)
	var drag by remember { mutableFloatStateOf(-1f) }
	val fill = if (drag >= 0) drag else brightness
	val lit = on && colours.isNotEmpty()
	Box(
		modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(24.dp)).background(Theme.colors.surface)
			.pointerInput(Unit) { detectTapGestures { toggle() } }
			.then(if (onBrightness == null) Modifier else Modifier.pointerInput(Unit) {
				var start = 0f
				detectHorizontalDragGestures(
					onDragStart = { start = if (drag >= 0) drag else -1f },
					onDragEnd = { if (drag >= 0) bright?.invoke(drag, true); drag = -1f },
					onDragCancel = { drag = -1f },
				) { change, amount ->
					val from = if (drag >= 0) drag else if (start >= 0) start else (change.position.x - amount) / size.width
					drag = (from + amount / size.width).coerceIn(0.01f, 1f)
					bright?.invoke(drag, false)
				}
			}),
	) {
		if (lit) {
			val brush = if (colours.size == 1) Brush.horizontalGradient(listOf(colours[0], colours[0])) else Brush.horizontalGradient(colours)
			Box(Modifier.fillMaxHeight().fillMaxWidth(fill.coerceIn(0f, 1f)).background(brush, alpha = 0.9f))
			Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0.3f to Color.Transparent, 1f to Color(0x59000000))))
		}
		val fg = if (lit) Color.White else Theme.colors.muted
		if (icon != null) Glyph(icon, 24f, fg, Modifier.padding(12.dp))
		if (onMore != null) Box(
			Modifier.align(Alignment.TopEnd).padding(8.dp).size(30.dp).clip(CircleShape).background(if (lit) Color(0x40000000) else Theme.colors.surface2)
				.clickable(onClick = onMore),
			contentAlignment = Alignment.Center,
		) { Glyph("tune_variant", 17f, if (lit) Color.White else Theme.colors.muted) }
		Column(Modifier.align(Alignment.BottomStart).padding(start = 12.dp, end = 12.dp, bottom = 9.dp)) {
			Text(name, color = fg, style = Theme.text(14.5f, 700), maxLines = 1, overflow = TextOverflow.Ellipsis)
			Row(Modifier.padding(top = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
				if (valueIcon != null) Glyph(valueIcon, 13f, if (lit) Color.White.copy(alpha = 0.85f) else Theme.colors.faint)
				Text(value, color = if (lit) Color.White.copy(alpha = 0.85f) else Theme.colors.faint, style = Theme.text(11.5f), maxLines = 1, overflow = TextOverflow.Ellipsis)
			}
		}
		if (dragHint && lit) Glyph("gesture_swipe_horizontal", 18f, Color.White.copy(alpha = 0.7f), Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 10.dp))
	}
}

/** `.scenes .scn`: a scene as a small tile, lit while it is on */
@Composable
fun SceneTile(name: String, icon: String, on: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
	Column(
		modifier.clip(RoundedCornerShape(20.dp)).background(if (on) Theme.colors.primarySoft else Theme.colors.surface).clickable(onClick = onClick)
			.padding(start = 4.dp, end = 4.dp, top = 12.dp, bottom = 10.dp),
		horizontalAlignment = Alignment.CenterHorizontally,
	) {
		Glyph(icon, 24f, if (on) Theme.colors.primary else Theme.colors.fg)
		Text(name, Modifier.padding(top = 4.dp), color = if (on) Theme.colors.primary else Theme.colors.fg, style = Theme.text(11.5f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
	}
}

/** `.run`: something that is running, with its progress */
@Composable
fun RunRow(icon: String, title: String, left: String, sub: String, progress: Float?, onClick: () -> Unit) {
	Row(
		Modifier.padding(bottom = 8.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Theme.colors.surface).clickable(onClick = onClick).padding(12.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Box(Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(Theme.colors.primarySoft), contentAlignment = Alignment.Center) { Glyph(icon, 21f, Theme.colors.primary) }
		Column(Modifier.weight(1f)) {
			Row {
				Text(title, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14.5f, 600), maxLines = 1)
				Text(left, color = Theme.colors.muted, style = Theme.text(12.5f, 500))
			}
			Text(sub, Modifier.padding(top = 2.dp, bottom = 7.dp), color = Theme.colors.muted, style = Theme.text(12f), maxLines = 1, overflow = TextOverflow.Ellipsis)
			if (progress != null) Bar(progress)
		}
	}
}

/** `.ring`: a ring of progress with something in the middle */
@Composable
fun Ring(progress: Float, modifier: Modifier = Modifier, size: Dp = 170.dp, content: @Composable BoxScope.() -> Unit) {
	val track = Theme.colors.surface3
	val fill = Theme.colors.primary
	Box(modifier.size(size), contentAlignment = Alignment.Center) {
		Canvas(Modifier.fillMaxSize()) {
			val stroke = 12.dp.toPx()
			val inset = stroke / 2
			val arc = Size(this.size.width - stroke, this.size.height - stroke)
			drawArc(track, 0f, 360f, false, Offset(inset, inset), arc, style = Stroke(stroke))
			drawArc(fill, -90f, 360f * progress.coerceIn(0f, 1f), false, Offset(inset, inset), arc, style = Stroke(stroke))
		}
		content()
	}
}

/** `.sec`: a small title with an icon inside a card */
@Composable
fun Sec(text: String, icon: String? = null) {
	Row(Modifier.padding(start = 4.dp, end = 4.dp, top = 12.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
		if (icon != null) Glyph(icon, 15f, Theme.colors.muted)
		Text(text, color = Theme.colors.muted, style = Theme.text(11.5f, 700))
	}
}

/** `.now div`, `.trio div`, `.pick div`, `.station div`: a small figure with its caption */
@Composable
fun Figure(value: String, caption: String, modifier: Modifier = Modifier, unit: String? = null, size: Float = 26f, radius: Dp = 22.dp, padding: Dp = 14.dp, captionFirst: Boolean = false, extra: @Composable ColumnScope.() -> Unit = {}) {
	Column(modifier.clip(RoundedCornerShape(radius)).background(Theme.colors.surface).padding(padding)) {
		if (captionFirst) Text(caption, color = Theme.colors.muted, style = Theme.text(11f), maxLines = 1)
		Row(verticalAlignment = Alignment.Bottom) {
			Text(value, color = Theme.colors.fg, style = Theme.text(size, 700, (-0.6).sp), maxLines = 1)
			if (unit != null) Text(" $unit", Modifier.padding(bottom = (size * 0.12f).dp), color = Theme.colors.muted, style = Theme.text(14f, 600))
		}
		if (!captionFirst) Text(caption, color = Theme.colors.muted, style = Theme.text(12f), maxLines = 1)
		extra()
	}
}

/** Empty space with one quiet word. */
@Composable
fun Quiet(text: String) {
	Text(text, Modifier.fillMaxWidth().padding(vertical = 24.dp), color = Theme.colors.faint, style = Theme.text(13f), textAlign = TextAlign.Center)
}

/** A sheet from below in the app's colours (`.sheet`). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Sheet(onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
	ModalBottomSheet(
		onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = Theme.colors.surface,
		shape = RoundedCornerShape(topStart = 30.dp, topEnd = 30.dp),
	) {
		Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(start = 22.dp, end = 22.dp, bottom = 30.dp).navigationBarsPadding(), content = content)
	}
}

@Composable
fun SheetTitle(text: String) {
	Text(text, Modifier.padding(bottom = 10.dp), color = Theme.colors.fg, style = Theme.text(20f, 700, (-0.3).sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
}

/** A colour dot (`.cols .c`, `.colortest span`, `.inc .dotc`), ringed when on */
@Composable
fun Dot(colour: Color, size: Dp = 40.dp, on: Boolean = false, onClick: (() -> Unit)? = null) {
	Box(
		Modifier.size(size).clip(CircleShape).background(colour).then(if (on) Modifier.border(3.dp, Theme.colors.fg, CircleShape) else Modifier)
			.then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
	)
}

/** a thin bar of colours (`.fxc i.p`, `.pal`, `.swatch`) */
@Composable
fun Swatch(colours: List<Color>, modifier: Modifier = Modifier, height: Dp = 6.dp) {
	val list = colours.ifEmpty { listOf(Theme.colors.surface3) }
	Box(modifier.height(height).clip(RoundedCornerShape(height / 2)).background(if (list.size == 1) Brush.horizontalGradient(listOf(list[0], list[0])) else Brush.horizontalGradient(list)))
}

/** `.nav` */
@Composable
fun NavBar(selected: TabId, onSelect: (TabId) -> Unit) {
	Box(Modifier.fillMaxWidth().background(Theme.colors.surface).navigationBarsPadding()) {
		Row(Modifier.fillMaxWidth().height(74.dp).padding(bottom = 8.dp), horizontalArrangement = Arrangement.SpaceAround, verticalAlignment = Alignment.CenterVertically) {
			for (tab in TabId.entries) {
				val on = tab == selected
				Column(
					Modifier.width(70.dp).clickable(remember { MutableInteractionSource() }, null) { onSelect(tab) },
					horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp),
				) {
					Box(Modifier.size(56.dp, 30.dp).clip(CircleShape).background(if (on) Theme.colors.primarySoft else Theme.colors.surface), contentAlignment = Alignment.Center) {
						Glyph(tab.icon, 21f, if (on) Theme.colors.primary else Theme.colors.muted)
					}
					Text(tab.label, color = if (on) Theme.colors.fg else Theme.colors.muted, style = Theme.text(11.5f, if (on) 600 else 400))
				}
			}
		}
	}
}

/** two of a kind next to each other (`.tiles`, `.now`, `.plugs`) */
@Composable
fun <T> Grid(items: List<T>, columns: Int = 2, gap: Dp = 8.dp, wide: (T) -> Boolean = { false }, cell: @Composable (T, Modifier) -> Unit) {
	Column(verticalArrangement = Arrangement.spacedBy(gap)) {
		val rows = ArrayList<List<T>>()
		var row = ArrayList<T>()
		for (item in items) {
			if (wide(item)) {
				if (row.isNotEmpty()) rows += row.also { row = ArrayList() }
				rows += listOf(item)
				continue
			}
			row += item
			if (row.size == columns) rows += row.also { row = ArrayList() }
		}
		if (row.isNotEmpty()) rows += row
		for (line in rows) {
			Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
				for (item in line) cell(item, Modifier.weight(1f))
				if (line.size < columns && !(line.size == 1 && wide(line[0]))) repeat(columns - line.size) { Spacer(Modifier.weight(1f)) }
			}
		}
	}
}

/** a rounded rectangle canvas helper for charts */
fun roundRect(radius: Float) = CornerRadius(radius, radius)
