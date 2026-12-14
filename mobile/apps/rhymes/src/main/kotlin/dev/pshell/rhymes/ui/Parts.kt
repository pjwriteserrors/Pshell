package dev.pshell.rhymes.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme
import dev.pshell.rhymes.audio.Metronome
import dev.pshell.rhymes.audio.Wave

/** The rhyme colours of the mockup (`--r-a` … `--r-e`): one per rhyme group, by its number. */
@Composable
@ReadOnlyComposable
fun rhymeColor(group: Int): Color {
	val c = Theme.colors
	val list = listOf(c.primary, c.blue, c.green, c.pink, c.amber, c.cyan, c.red)
	return list[Math.floorMod(group, list.size)]
}

/** A scheme letter's colour: the colour of the rhyme the line ends on, else by the letter. */
@Composable
@ReadOnlyComposable
fun schemeColor(letter: String, group: Int?): Color = rhymeColor(group ?: letter.fold(0) { acc, ch -> acc * 26 + (ch - 'A') })

/** `.head` of a page over the tabs: back, the title, what is at the end. */
@Composable
fun TabHead(title: String, trailing: @Composable RowScope.() -> Unit = {}) {
	Column {
		Row(Modifier.fillMaxWidth().padding(top = 6.dp).height(40.dp), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically, content = trailing)
		dev.pshell.lib.ui.LargeTitle(title, Modifier.padding(bottom = 10.dp))
	}
}

/** the colours of a song's sections (verse, hook …) in order, for the strip on its card */
fun sectionStrip(text: String?): List<String> = (text ?: "").split("\n").mapNotNull { line ->
	dev.pshell.rhymes.data.Lyrics.HEADING.matchEntire(line)?.groupValues?.get(1)?.trim()?.lowercase()?.replace(Regex("\\s*\\d+$"), "")
}

@Composable
fun PageHead(title: String, onBack: () -> Unit, trailing: @Composable RowScope.() -> Unit = {}) {
	Row(Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, top = 8.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
		dev.pshell.lib.ui.IconBtn("chevron_left", onBack)
		if (title.isNotEmpty()) Text(title, color = Theme.colors.fg, style = Theme.text(20f, 700, (-0.5).sp))
		Box(Modifier.weight(1f))
		trailing()
	}
}

/** `.chip` that does something; `on` as `.rtabs .chip.on`. */
@Composable
fun TapChip(text: String, on: Boolean = false, icon: String? = null, key: String? = null, height: Int = 28, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
	Row(
		Modifier.height(height.dp).clip(CircleShape).background(if (on) Theme.colors.primarySoft else Theme.colors.surface2)
			.combinedClickable(onClick = onClick, onLongClick = onLongClick).padding(horizontal = 11.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
	) {
		if (icon != null) Glyph(icon, 15f, if (on) Theme.colors.primary else Theme.colors.fg)
		if (key != null) Text(key, color = Theme.colors.muted, style = Theme.text(9.5f, 700))
		Text(text, color = if (on) Theme.colors.primary else Theme.colors.fg, style = Theme.text(if (height > 28) 13f else 12.5f, if (on) 600 else 400), maxLines = 1)
	}
}

/** The `dots_vertical` button with its menu. */
@Composable
fun Menu(items: List<Pair<String, () -> Unit>>) {
	var open by remember { mutableStateOf(false) }
	Box {
		dev.pshell.lib.ui.IconBtn("dots_vertical") { open = true }
		DropdownMenu(open, { open = false }, containerColor = Theme.colors.surface2, shape = RoundedCornerShape(16.dp)) {
			for ((label, action) in items) DropdownMenuItem({ Text(label, color = Theme.colors.fg, style = Theme.text(14f)) }, {
				open = false
				action()
			})
		}
	}
}

/**
 * `.wave`: the beat's wave with the bars and their numbers, each timed line
 * as a mark, the loop and where the beat is. Tap: there; hold and drag: a loop.
 */
@Composable
fun WaveView(
	wave: Wave, position: Double, bpm: Double, offset: Double, bar: Int, marks: List<Double>, loop: Pair<Double, Double>?,
	onSeek: (Double) -> Unit, onLoop: (Pair<Double, Double>?) -> Unit, modifier: Modifier = Modifier,
) {
	val c = Theme.colors
	val measurer: TextMeasurer = rememberTextMeasurer()
	val duration = wave.duration
	var dragFrom by remember { mutableStateOf<Double?>(null) }
	var dragTo by remember { mutableStateOf<Double?>(null) }
	Canvas(
		modifier.fillMaxWidth().height(120.dp).clip(RoundedCornerShape(20.dp)).background(c.surface)
			.pointerInput(duration) {
				detectTapGestures(onTap = { if (duration > 0) onSeek(it.x / size.width * duration) })
			}
			.pointerInput(duration) {
				detectDragGesturesAfterLongPress(
					onDragStart = { if (duration > 0) { dragFrom = it.x / size.width * duration; dragTo = dragFrom } },
					onDrag = { change, _ -> if (duration > 0) dragTo = (change.position.x / size.width * duration).coerceIn(0.0, duration) },
					onDragEnd = {
						val a = dragFrom
						val b = dragTo
						if (a != null && b != null) onLoop(if (kotlin.math.abs(b - a) < 0.25) null else minOf(a, b) to maxOf(a, b))
						dragFrom = null
						dragTo = null
					},
					onDragCancel = { dragFrom = null; dragTo = null },
				)
			},
	) {
		val w = size.width
		val h = size.height
		fun x(t: Double) = if (duration > 0) (t / duration * w).toFloat() else 0f
		// the wave: slim rounded bars
		val pad = 8.dp.toPx()
		val count = 70
		val step = (w - 2 * pad) / count
		for (i in 0 until count) {
			val peak = if (wave.peaks.isEmpty()) 0.08f else {
				val from = i * wave.peaks.size / count
				val to = ((i + 1) * wave.peaks.size / count).coerceAtLeast(from + 1)
				(from until to).maxOf { wave.peaks[it] }
			}
			val height = (h * (0.12f + 0.78f * peak)).coerceAtMost(h * 0.9f)
			drawRoundRect(c.muted.copy(alpha = 0.45f), Offset(pad + i * step + 1f, (h - height) / 2), Size(step - 2f, height), CornerRadius(2.dp.toPx()))
		}
		// the bars and their numbers
		val bars = Metronome.bars(duration, bpm, offset, bar)
		val every = maxOf(1, bars.size / 12)
		bars.forEachIndexed { index, at ->
			if (index % every != 0) return@forEachIndexed
			drawLine(c.line, Offset(x(at), 0f), Offset(x(at), h), 1f)
			drawText(measurer, "${index + 1}", Offset(x(at) + 3.dp.toPx(), 4.dp.toPx()), style = Theme.text(9f).copy(color = c.faint))
		}
		// the lines' starts
		for (at in marks) drawRoundRect(c.primary, Offset(x(at) - 1.dp.toPx(), h - 22.dp.toPx()), Size(2.dp.toPx(), 22.dp.toPx()), CornerRadius(1.dp.toPx()))
		// the loop (or the one being drawn)
		val shown = dragFrom?.let { a -> dragTo?.let { b -> minOf(a, b) to maxOf(a, b) } } ?: loop
		if (shown != null && duration > 0) {
			val a = x(shown.first)
			val b = x(shown.second)
			drawRect(c.blue.copy(alpha = 0.12f), Offset(a, 0f), Size(b - a, h))
			drawLine(c.blue, Offset(a, 0f), Offset(a, h), 2.dp.toPx())
			drawLine(c.blue, Offset(b, 0f), Offset(b, h), 2.dp.toPx())
		}
		if (duration > 0) drawLine(c.fg, Offset(x(position), 0f), Offset(x(position), h), 2.dp.toPx())
	}
}

/** `.btools div`: a number on top, what it is below; `on` tinted. */
@Composable
fun Tool(value: @Composable BoxScope.() -> Unit, label: String, on: Boolean, modifier: Modifier = Modifier, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
	androidx.compose.foundation.layout.Column(
		modifier.clip(RoundedCornerShape(18.dp)).background(if (on) Theme.colors.primarySoft else Theme.colors.surface)
			.combinedClickable(onClick = onClick, onLongClick = onLongClick).padding(vertical = 10.dp, horizontal = 6.dp),
		horizontalAlignment = Alignment.CenterHorizontally,
	) {
		Box(Modifier.height(22.dp), contentAlignment = Alignment.Center, content = value)
		Text(label, color = Theme.colors.muted, style = Theme.text(11f), maxLines = 1)
	}
}

/** A round button of the transport. */
@Composable
fun RoundIcon(icon: String, size: Float = 26f, color: Color = Theme.colors.fg, onClick: () -> Unit) {
	Box(Modifier.size(44.dp).clip(CircleShape).clickable(onClick = onClick), contentAlignment = Alignment.Center) { Glyph(icon, size, color) }
}
