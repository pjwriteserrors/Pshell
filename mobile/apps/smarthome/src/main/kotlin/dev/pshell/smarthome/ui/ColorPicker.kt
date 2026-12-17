package dev.pshell.smarthome.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.Gap
import dev.pshell.smarthome.data.Colors
import dev.pshell.smarthome.data.Hsv
import dev.pshell.smarthome.data.Rgb
import dev.pshell.smarthome.data.Wheel

/**
 * The colour wheel: hue around, saturation outwards. Drawn and read through
 * [Wheel] alone, so the colour under the finger is the colour that is sent.
 * [onPick] while dragging (the caller throttles), [onDone] when let go.
 */
@Composable
fun ColourWheel(colour: Rgb, modifier: Modifier = Modifier, onDone: (Rgb) -> Unit = {}, onPick: (Rgb) -> Unit) {
	val hsv = remember(colour) { Colors.rgbToHsv(colour) }
	var mark by remember(colour) { mutableStateOf(hsv.h to hsv.s) }
	val pick by rememberUpdatedState(onPick)
	val done by rememberUpdatedState(onDone)
	val stops = remember { Wheel.stops(12).map { (_, rgb) -> rgb.color() } }
	fun at(offset: Offset, width: Float): Rgb {
		val radius = width / 2
		val dx = offset.x - radius
		val dy = offset.y - radius
		mark = Wheel.hueAt(dx, dy) to Wheel.saturationAt(dx, dy, radius)
		return Colors.hsvToRgb(Hsv(mark.first, mark.second, 1f))
	}
	Canvas(
		modifier.fillMaxWidth().aspectRatio(1f)
			.pointerInput(Unit) { detectTapGestures { val c = at(it, size.width.toFloat()); pick(c); done(c) } }
			.pointerInput(Unit) {
				var last: Rgb? = null
				detectDragGestures(onDragEnd = { last?.let(done) }) { change, _ ->
					last = at(change.position, size.width.toFloat())
					last?.let(pick)
				}
			},
	) {
		val radius = size.minDimension / 2
		val centre = Offset(size.width / 2, size.height / 2)
		drawCircle(Brush.sweepGradient(stops, centre), radius, centre)
		drawCircle(Brush.radialGradient(listOf(Color.White, Color.White.copy(alpha = 0f)), centre, radius), radius, centre)
		val (dx, dy) = Wheel.position(mark.first, mark.second, radius)
		val at = Offset(centre.x + dx, centre.y + dy)
		drawCircle(Colors.hsvToRgb(Hsv(mark.first, mark.second, 1f)).color(), 14.dp.toPx(), at)
		drawCircle(Color.White, 14.dp.toPx(), at, style = Stroke(3.dp.toPx()))
	}
}

/** The sheet behind `.cols .add`: wheel, hex, quick colours. */
@Composable
fun ColourSheet(title: String, colour: Rgb, quick: List<Rgb>, onDismiss: () -> Unit, onDone: (Rgb) -> Unit = {}, onPick: (Rgb) -> Unit) {
	var hex by remember(colour) { mutableStateOf(colour.hex) }
	dev.pshell.lib.ui.KitSheet(onDismiss, title) {
		Box(Modifier.fillMaxWidth().padding(horizontal = 24.dp), contentAlignment = Alignment.Center) {
			ColourWheel(colour, onDone = { hex = it.hex; onDone(it) }) { hex = it.hex; onPick(it) }
		}
		Gap(16.dp)
		LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			items(quick) { rgb -> Dot(rgb.color(), 36.dp, rgb == colour) { hex = rgb.hex; onPick(rgb); onDone(rgb) } }
		}
		Gap(14.dp)
		Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			Dot((Rgb.parse(hex) ?: colour).color(), 40.dp)
			Field(hex, { text ->
				hex = text
				Rgb.parse(text)?.let { onPick(it); onDone(it) }
			}, "#rrggbb", Modifier.weight(1f), icon = "pound", mono = true)
		}
	}
}
