package dev.pshell.remote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import dev.pshell.lib.core.get
import dev.pshell.lib.core.str
import dev.pshell.lib.ui.Ask
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Head
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.ListRow
import dev.pshell.lib.ui.Sub
import dev.pshell.lib.ui.Theme
import dev.pshell.remote.App
import dev.pshell.remote.data.Quick
import dev.pshell.remote.data.Recording
import dev.pshell.remote.data.Tile
import dev.pshell.remote.data.Tiles
import dev.pshell.remote.data.UserCommand
import dev.pshell.remote.data.Windows
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Screen 5: the command tiles and the PC's windows. */
@Composable
fun CommandsScreen(app: App, nav: Nav) {
	val remote = app.remote
	val scope = rememberCoroutineScope()
	val quickJson by remember { remote.topic("quick") }.collectAsState(null)
	val recordingJson by remember { remote.topic("recording") }.collectAsState(null)
	val commandsJson by remember { remote.topic("commands") }.collectAsState(null)
	val windowsJson by remember { remote.topic("windows") }.collectAsState(null)
	val quick = remember(quickJson) { Quick.of(quickJson) }
	val recording = remember(recordingJson) { Recording.of(recordingJson) }
	val commands = remember(commandsJson) { UserCommand.list(commandsJson) }
	val windows = remember(windowsJson) { Windows.of(windowsJson) }
	val hidden by remote.hidden.collectAsState()
	var editing by remember { mutableStateOf(false) }
	var brightness by remember { mutableStateOf(false) }
	var asking by remember { mutableStateOf<UserCommand?>(null) }
	var output by remember { mutableStateOf<Pair<String, String>?>(null) }
	var moving by remember { mutableStateOf<Windows.Window?>(null) }

	// the widget shows what the app saw last
	androidx.compose.runtime.LaunchedEffect(quick, recording, commands) {
		if (commandsJson != null) app.cache.commands(commands.map(Tiles::of))
		if (quick == null) return@LaunchedEffect
		val lit = Tiles.all(commands).filter { Tiles.active(it.id, quick, recording, commands) == true }.map { it.id }.toSet()
		if (app.cache.lit(lit)) dev.pshell.remote.widget.Widgets.update(app)
	}

	fun tap(tile: Tile) {
		if (editing) {
			remote.setHidden(if (tile.id in hidden) hidden - tile.id else hidden + tile.id)
			return
		}
		val command = commands.firstOrNull { "cmd:${it.id}" == tile.id }
		when {
			tile.id == Tiles.BRIGHTNESS.id -> brightness = true
			command != null && (command.fields.isNotEmpty() || command.confirm) -> asking = command
			else -> scope.launch {
				val answer = remote.runTile(tile.id, quick, recording)
				if (command?.output == true) answer?.let { output = command.label to it["output"].str }
			}
		}
	}

	Body {
		Head("Commands") { IconBtn(if (editing) "check" else "pencil_outline") { editing = !editing } }
		val tiles = Tiles.all(commands).filter { editing || it.id !in hidden }
		Column(Modifier.padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
			for (row in tiles.chunked(4)) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				for (tile in row) {
					val on = !editing && Tiles.active(tile.id, quick, recording, commands) == true
					SquareTile(tile.label, tile.icon, on, Modifier.weight(1f).aspectRatio(1f), dim = editing && tile.id in hidden) { tap(tile) }
				}
				repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
			}
		}
		if (windows != null && windows.windows.isNotEmpty()) {
			Label("Windows")
			Card(tight = true) {
				for (window in windows.windows.sortedWith(compareBy({ windows.workspace(it.workspace)?.output }, { windows.workspace(it.workspace)?.idx }))) {
					val workspace = windows.workspace(window.workspace)
					ListRow(
						appGlyph(window.app), window.app.substringAfterLast('.').replaceFirstChar { it.uppercase() }.ifEmpty { window.title },
						iconColor = appColor(window.app),
						subtitle = { Sub(listOfNotNull(window.title.takeIf { it.isNotEmpty() }, workspace?.let { "Workspace ${it.name.ifEmpty { it.idx.toString() }}" }).joinToString(" · ")) },
						onClick = { remote.run("windows", "focus", JsonObject(mapOf("id" to JsonPrimitive(window.id)))) },
					) {
						SmallBtn("swap_horizontal") { moving = window }
						SmallBtn("close") { remote.run("windows", "close", JsonObject(mapOf("id" to JsonPrimitive(window.id)))) }
					}
				}
			}
		}
	}

	if (brightness) BrightnessSheet(app, quick) { brightness = false }
	asking?.let { command ->
		val values = remember(command.id) { mutableStateMapOf<String, String>() }
		Ask(command.label, "Run", onConfirm = {
			asking = null
			scope.launch {
				val answer = remote.runTile("cmd:${command.id}", quick, recording, values.toMap())
				if (command.output) answer?.let { output = command.label to it["output"].str }
			}
		}, onDismiss = { asking = null }) {
			for (field in command.fields) {
				if (field.options.isNotEmpty()) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
					for (option in field.options) Pill(option, values[field.id] == option) { values[field.id] = option }
				}
				else Field(values[field.id].orEmpty(), { values[field.id] = it }, field.label)
			}
		}
	}
	output?.let { (title, text) ->
		Ask(title, "Close", onConfirm = { output = null }, onDismiss = { output = null }, dismiss = null) {
			Text(text.ifEmpty { "–" }, Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState()), color = Theme.colors.fg, style = Theme.text(12.5f).copy(fontFamily = Theme.mono))
		}
	}
	moving?.let { window ->
		Sheet({ moving = null }) {
			SheetTitle(window.title.ifEmpty { window.app })
			for (workspace in windows?.workspaces.orEmpty()) ListRow(
				if (workspace.id == window.workspace) "check" else "monitor", "Workspace ${workspace.name.ifEmpty { workspace.idx.toString() }}",
				subtitle = { Sub(workspace.output) },
				onClick = {
					remote.run("windows", "move", JsonObject(mapOf("id" to JsonPrimitive(window.id), "workspace" to JsonPrimitive(workspace.id))))
					moving = null
				},
			)
		}
	}
}

/** `.win-row .end span` */
@Composable
private fun SmallBtn(icon: String, onClick: () -> Unit) {
	Box(Modifier.size(32.dp).clip(RoundedCornerShape(11.dp)).background(Theme.colors.surface2).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
		Glyph(icon, 16f)
	}
}

/** The screen's light: the laptop's backlight and every monitor over DDC. */
@Composable
private fun BrightnessSheet(app: App, quick: Quick?, onDismiss: () -> Unit) {
	val remote = app.remote
	Sheet(onDismiss) {
		SheetTitle("Brightness")
		if (quick?.backlight == null && quick?.monitors.isNullOrEmpty()) Text("–", color = Theme.colors.muted, style = Theme.text(14f))
		quick?.backlight?.let { value ->
			LevelRow("brightness_6", "Screen", value) { remote.fire("quick", "backlight", JsonObject(mapOf("value" to JsonPrimitive(it)))) }
		}
		for (monitor in quick?.monitors.orEmpty()) LevelRow("monitor", monitor.label, monitor.value) {
			remote.fire("quick", "monitor", JsonObject(mapOf("bus" to (monitor.bus ?: JsonPrimitive(0)), "value" to JsonPrimitive(it))))
		}
	}
}

@Composable
private fun LevelRow(icon: String, name: String, value: Double, onChange: (Float) -> Unit) {
	Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
		Glyph(icon, 20f, Theme.colors.muted)
		Text(name, Modifier.weight(0.35f), color = Theme.colors.fg, style = Theme.text(13.5f), maxLines = 1)
		Column(Modifier.weight(0.65f)) { Level(value.toFloat().coerceIn(0f, 1f), Modifier.fillMaxWidth(), onChange = onChange) }
	}
}
