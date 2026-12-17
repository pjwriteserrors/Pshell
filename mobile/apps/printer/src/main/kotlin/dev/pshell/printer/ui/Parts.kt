package dev.pshell.printer.ui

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
import dev.pshell.printer.data.Rgb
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
		Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(PaddingValues(start = 16.dp, end = 16.dp, top = 6.dp, bottom = dev.pshell.lib.ui.DockSpace + 12.dp)), content = content)
	}
	if (onRefresh == null) column() else PullToRefreshBox(refreshing, onRefresh = {
		refreshing = true
		scope.launch {
			runCatching { onRefresh() }
			refreshing = false
		}
	}, Modifier.fillMaxSize()) { column() }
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

/** A colour dot (`.cols .c`, `.colortest span`, `.inc .dotc`), ringed when on */
@Composable
fun Dot(colour: Color, size: Dp = 40.dp, on: Boolean = false, onClick: (() -> Unit)? = null) {
	Box(
		Modifier.size(size).clip(CircleShape).background(colour).then(if (on) Modifier.border(3.dp, Theme.colors.fg, CircleShape) else Modifier)
			.then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier),
	)
}

fun euros(value: Double?): String = value?.let { if (it >= 100) "${kotlin.math.round(it).toInt()} €" else "%.2f €".format(it).replace(".00 €", " €") } ?: "–"
