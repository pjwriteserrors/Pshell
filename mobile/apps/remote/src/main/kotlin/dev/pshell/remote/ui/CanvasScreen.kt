package dev.pshell.remote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pshell.lib.ui.Ask
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.ListRow
import dev.pshell.lib.ui.Sub
import dev.pshell.lib.ui.Theme
import dev.pshell.remote.App
import dev.pshell.remote.data.CanvasMap
import dev.pshell.remote.data.CanvasState
import dev.pshell.remote.data.Windows
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.text.DateFormat
import java.util.Date

/** Screen 6: the PC's monitors as a map (pcore canvas), its scenes and history. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun CanvasScreen(app: App, nav: Nav) {
	val remote = app.remote
	val scope = rememberCoroutineScope()
	val pc by remote.pc.collectAsState()
	val state by remote.canvas.collectAsState()
	val windowsJson by remember { remote.topic("windows") }.collectAsState(null)
	val placed = remember(windowsJson) { Windows.of(windowsJson)?.outputs.orEmpty() }
	var history by remember { mutableStateOf(false) }
	var naming by remember { mutableStateOf(false) }
	var scene by remember(pc?.id) { mutableStateOf(remote.prefs.getString("scene:${pc?.id}", null)) }
	LaunchedEffect(Unit) {
		while (true) {
			remote.refreshCanvas()
			delay(2_000)
		}
	}
	val device = pc?.let { state?.device(it.id) }

	fun send(vararg args: Pair<String, JsonElement>) {
		val id = pc?.id ?: return
		scope.launch {
			if (remote.canvasCommand(id, mapOf(*args))) {
				delay(600)
				remote.refreshCanvas()
			}
		}
	}

	Body {
		PageHead("Canvas", nav::pop) { dev.pshell.lib.ui.IconBtn("history") { history = true } }
		BoxWithConstraints(
			Modifier.fillMaxWidth().height(300.dp).padding(bottom = 12.dp).clip(RoundedCornerShape(24.dp)).background(Theme.colors.surface).dotGrid(),
		) {
			val density = LocalDensity.current
			val width = with(density) { maxWidth.toPx() }.toDouble()
			val height = with(density) { maxHeight.toPx() }.toDouble()
			val outputs = device?.outputs.orEmpty()
			val boxes = remember(outputs, placed, width, height) { CanvasMap.monitors(outputs, placed, width, height, with(density) { 18.dp.toPx() }.toDouble()) }
			val selected = outputs.indexOfFirst { o -> o.windows.any { it.focused } }
			Box(Modifier.fillMaxSize().pointerInput(outputs, boxes) {
				detectTapGestures { tap ->
					val index = boxes.indexOfFirst { it.contains(tap.x.toDouble(), tap.y.toDouble()) }
					if (index < 0) return@detectTapGestures
					val output = outputs[index]
					val hit = output.windows.lastOrNull { w ->
						(if (output.canvas) CanvasMap.window(output, w, boxes[index]) else null)?.contains(tap.x.toDouble(), tap.y.toDouble()) == true
					}
					when {
						hit != null -> send("action" to JsonPrimitive("focus"), "target" to JsonPrimitive(hit.id))
						output.canvas -> {
							val (x, y) = CanvasMap.cameraFor(output, boxes[index], tap.x.toDouble(), tap.y.toDouble())
							send("action" to JsonPrimitive("camera"), "output" to JsonPrimitive(output.name), "x" to JsonPrimitive(x), "y" to JsonPrimitive(y))
						}
					}
				}
			}) {
				outputs.forEachIndexed { index, output ->
					val box = boxes.getOrNull(index) ?: return@forEachIndexed
					Monitor(output, box, index == selected)
				}
			}
			if (outputs.isEmpty()) Text(if (device == null) "–" else "${device.name} · off", Modifier.padding(18.dp), color = Theme.colors.muted, style = Theme.text(13f))
		}
		Label("Scenes")
		FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
			for (each in state?.scenes.orEmpty()) Pill(each.name, each.id == scene) {
				scene = each.id
				remote.prefs.edit().putString("scene:${pc?.id}", each.id).apply()
				send("action" to JsonPrimitive("scene"), "scene" to JsonPrimitive(each.id))
			}
			if (device?.outputs?.any { it.canvas } == true) Pill("Save", icon = "plus") { naming = true }
		}
	}

	if (history && device != null) Sheet({ history = false }) {
		SheetTitle("History")
		val format = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
		for (snap in device.history.sortedByDescending { it.at }.take(40)) ListRow(
			"history", format.format(Date((snap.at * 1000).toLong())), subtitle = { Sub("${snap.windows} windows") },
			onClick = {
				history = false
				send("action" to JsonPrimitive("restore"), "snapshot" to JsonPrimitive(snap.id))
			},
		)
	}
	if (naming && device != null) {
		var name by remember { mutableStateOf("") }
		Ask("Save scene", "Save", onConfirm = {
			naming = false
			scope.launch {
				val body = JsonObject(mapOf("name" to JsonPrimitive(name.trim()), "outputs" to (device.raw ?: JsonObject(emptyMap())), "from" to JsonPrimitive(device.name)))
				if (remote.powerApi("POST", "/api/canvas/scenes", body) != null) remote.refreshCanvas()
			}
		}, onDismiss = { naming = false }, enabled = name.isNotBlank()) {
			Field(name, { name = it }, "Name")
		}
	}
}

/** `.mon`: a monitor with what it shows */
@Composable
private fun Monitor(output: CanvasState.Output, box: dev.pshell.remote.data.Box, selected: Boolean) {
	val density = LocalDensity.current
	fun dp(px: Double) = with(density) { px.toFloat().toDp() }
	val colours = listOf(Theme.colors.primary, Theme.colors.green, Theme.colors.blue)
	Box(
		Modifier.offset(dp(box.x), dp(box.y)).size(dp(box.w), dp(box.h)).clip(RoundedCornerShape(10.dp))
			.background(Color.Black.copy(alpha = 0.25f)).border(2.dp, if (selected) Theme.colors.primary else Theme.colors.line, RoundedCornerShape(10.dp)),
	) {
		val windows = if (output.canvas) output.windows.mapNotNull { w -> CanvasMap.window(output, w, box)?.let { w to it } }
		else output.windows.mapIndexed { i, w ->
			// a tiling workspace: its windows side by side
			val n = output.windows.size
			w to dev.pshell.remote.data.Box(box.x + box.w * (0.04 + 0.92 * i / n), box.y + box.h * 0.24, box.w * 0.92 / n - 4, box.h * 0.62)
		}
		windows.forEachIndexed { i, (window, at) ->
			val colour = colours[i % colours.size]
			Text(
				window.app.substringAfterLast('.').ifEmpty { window.title },
				Modifier.offset(dp(at.x - box.x), dp(at.y - box.y)).size(dp(at.w), dp(at.h)).clip(RoundedCornerShape(4.dp))
					.background(colour.copy(alpha = 0.16f)).border(1.dp, colour.copy(alpha = 0.45f), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp, vertical = 2.dp),
				color = Theme.colors.fg, style = Theme.text(8.5f), maxLines = 1, overflow = TextOverflow.Clip,
			)
		}
		val size = if (output.viewW > 0) " · ${output.viewW.toInt()}×${output.viewH.toInt()}" else ""
		Text(output.name + if (output.canvas) size else output.workspace.takeIf { it.isNotEmpty() }?.let { " · $it" } ?: size,
			Modifier.padding(start = 8.dp, top = 5.dp), color = Theme.colors.muted, style = Theme.text(10.5f), maxLines = 1)
	}
}

private fun Modifier.dotGrid() = drawBehind {
	val step = 16.dp.toPx()
	var y = step / 2
	while (y < size.height) {
		var x = step / 2
		while (x < size.width) {
			drawCircle(Color.White.copy(alpha = 0.05f), 1.dp.toPx(), Offset(x, y))
			x += step
		}
		y += step
	}
}
