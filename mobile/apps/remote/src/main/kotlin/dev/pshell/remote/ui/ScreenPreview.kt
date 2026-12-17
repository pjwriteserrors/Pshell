package dev.pshell.remote.ui

import dev.pshell.lib.ui.tr
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme
import dev.pshell.remote.App
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** One monitor of the PC as `capture outputs` lists it. */
class ScreenOutput(val name: String, val x: Double, val width: Double, val pixelsHeight: Int) {
	val label get() = if (pixelsHeight > 0) "$pixelsHeight" + "p" else ""
}

/** The PC's monitors, left to right (an older daemon without positions keeps its order). */
suspend fun screenOutputs(app: App): List<ScreenOutput> = runCatching {
	app.remote.call("capture", "outputs")["outputs"].list.map {
		ScreenOutput(it["name"].str, it["x"].num ?: 0.0, it["width"].num ?: 0.0, (it["pixels_height"].num ?: it["height"].num ?: 0.0).toInt())
	}.sortedBy { it.x + it.width / 2 }
}.getOrDefault(emptyList())

/** The middle monitor, left to right: the rule Sunshine uses (`middle_output` in remote.py). */
fun middleOutput(outputs: List<ScreenOutput>): ScreenOutput? = outputs.getOrNull((outputs.size - 1) / 2)

/** A picture of one output now (`capture screen`, fetched with `blob`), null when it failed. */
suspend fun screenShot(app: App, pcId: String, output: String): ImageBitmap? = runCatching {
	val url = app.remote.call("capture", "screen", JsonObject(mapOf("output" to JsonPrimitive(output))), 20)["url"].str
	app.core.blob(pcId, url)?.let { decodeImage(it, 1600) }
}.getOrNull()

private val Placeholder = Brush.linearGradient(listOf(Color(0xFF263445), Color(0xFF121820), Color(0xFF2C2118)))

/**
 * `.pv`: the PC's screen above the pad, a chip per monitor below it. One
 * request at a time, every [every] ms while it is composed.
 */
@Composable
fun ScreenPreview(app: App, pcId: String, active: Boolean, every: Long = 1_800) {
	val prefs = app.remote.prefs
	var outputs by remember(pcId) { mutableStateOf<List<ScreenOutput>>(emptyList()) }
	var picked by remember(pcId) { mutableStateOf(prefs.getString("preview-output-$pcId", null)) }
	var image by remember(pcId) { mutableStateOf<ImageBitmap?>(null) }
	var at by remember(pcId) { mutableLongStateOf(0L) }
	var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
	var large by remember { mutableStateOf(false) }
	val shown = outputs.firstOrNull { it.name == picked } ?: middleOutput(outputs)

	fun pick(output: ScreenOutput) {
		if (output.name == shown?.name) return
		picked = output.name
		image = null
		at = 0
		prefs.edit().putString("preview-output-$pcId", output.name).apply()
	}

	LaunchedEffect(pcId, active) {
		if (!active) return@LaunchedEffect
		while (outputs.isEmpty()) {
			outputs = screenOutputs(app)
			if (outputs.isEmpty()) delay(3_000)
		}
	}
	LaunchedEffect(pcId, active, shown?.name) {
		val name = shown?.name ?: return@LaunchedEffect
		if (!active) return@LaunchedEffect
		while (true) {
			screenShot(app, pcId, name)?.let {
				image = it
				at = System.currentTimeMillis()
			}
			delay(every)
		}
	}
	LaunchedEffect(active) {
		while (active) {
			now = System.currentTimeMillis()
			delay(1_000)
		}
	}

	val age = if (at == 0L) "" else ((now - at) / 1000).coerceAtLeast(0).let { if (it < 3) tr("now") else tr("%d s ago", it) }
	Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
		Box(
			Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(22.dp)).background(Placeholder)
				.pointerInput(outputs, shown?.name) {
					var total = 0f
					detectHorizontalDragGestures(onDragStart = { total = 0f }, onDragEnd = {
						val index = outputs.indexOfFirst { it.name == shown?.name }
						if (kotlin.math.abs(total) > 40 && index >= 0) outputs.getOrNull(index + if (total < 0) 1 else -1)?.let(::pick)
					}) { _, delta -> total += delta }
				},
		) {
			image?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
			if (age.isNotEmpty()) Text(
				age, Modifier.align(Alignment.BottomEnd).padding(8.dp).clip(CircleShape).background(Color(0x73000000)).padding(horizontal = 8.dp, vertical = 3.dp),
				color = Color(0xD9FFFFFF), style = Theme.text(11f, 600),
			)
			Box(
				Modifier.align(Alignment.TopEnd).padding(8.dp).size(28.dp).clip(RoundedCornerShape(10.dp)).background(Color(0x66000000)).clickable { large = true },
				contentAlignment = Alignment.Center,
			) { Glyph("fullscreen", 17f, Color.White) }
		}
		if (outputs.size > 1) Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
			for (output in outputs) {
				val on = output.name == shown?.name
				Row(
					Modifier.weight(1f).size(width = 0.dp, height = 34.dp).clip(RoundedCornerShape(12.dp))
						.background(if (on) Theme.colors.primarySoft else Theme.colors.surface2).clickable { pick(output) },
					verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
				) {
					val color = if (on) Theme.colors.primary else Theme.colors.fg
					Text(output.name, color = color, style = Theme.text(12.5f, 650), maxLines = 1)
					Text(output.label, color = if (on) Theme.colors.primary.copy(alpha = 0.75f) else Theme.colors.muted, style = Theme.text(11f, 550), maxLines = 1)
				}
			}
		}
	}
	if (large) LargePreview(image, age) { large = false }
}

/** The picture large, turned to landscape on the portrait phone. */
@Composable
private fun LargePreview(image: ImageBitmap?, age: String, onClose: () -> Unit) {
	var turned by remember { mutableStateOf(true) }
	Dialog(onClose, DialogProperties(usePlatformDefaultWidth = false)) {
		Box(Modifier.fillMaxSize().background(Color(0xE0000000)).clickable { onClose() }) {
			Box(
				Modifier.align(Alignment.Center).then(if (turned) Modifier.turned() else Modifier.fillMaxWidth().padding(horizontal = 10.dp))
					.aspectRatio(16f / 9f).clip(RoundedCornerShape(14.dp)).background(Placeholder).clickable { turned = !turned },
			) {
				image?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
				if (age.isNotEmpty()) Text(
					age, Modifier.align(Alignment.BottomEnd).padding(8.dp).clip(CircleShape).background(Color(0x73000000)).padding(horizontal = 8.dp, vertical = 3.dp),
					color = Color(0xD9FFFFFF), style = Theme.text(11f, 600),
				)
			}
			Box(
				Modifier.align(Alignment.TopEnd).padding(top = 40.dp, end = 16.dp).size(40.dp).clip(CircleShape).background(Color(0x66FFFFFF)).clickable { onClose() },
				contentAlignment = Alignment.Center,
			) { Glyph("close", 20f, Color.White) }
		}
	}
}

/** Rotated 90 degrees, its long side along the screen's height. */
private fun Modifier.turned(): Modifier = this.layout { measurable, constraints ->
	val width = constraints.maxHeight - 100
	val placeable = measurable.measure(Constraints.fixed(width, (width * 9f / 16f).toInt()))
	layout(constraints.maxWidth, constraints.maxHeight) {
		placeable.place((constraints.maxWidth - placeable.width) / 2, (constraints.maxHeight - placeable.height) / 2)
	}
}.rotate(90f)
