package dev.pshell.remote.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.str
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Theme
import dev.pshell.remote.App
import dev.pshell.lib.stream.Moonlight
import dev.pshell.lib.stream.PairRow
import dev.pshell.lib.stream.StepRow
import dev.pshell.lib.stream.Stream
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Screen 2: streaming the PC through Moonlight. Sunshine is started (the PC
 * woken first when it sleeps), pairing is a PIN Moonlight shows and pcore
 * hands to the PC's Sunshine, then Moonlight takes over with host and app.
 */
@Composable
fun StreamSheet(app: App, shell: Shell, onDismiss: () -> Unit) {
	val remote = app.remote
	val context = LocalContext.current
	val scope = rememberCoroutineScope()
	val pc by remote.pc.collectAsState()
	val current = pc
	if (current == null) {
		LaunchedEffect(Unit) { onDismiss() }
		return
	}
	val stream = remember(current.id) {
		Stream(remote.powerClient, current.id, remote.prefs, { remote.pcs.value.firstOrNull { it.id == current.id }?.awake }, { current.name }, remote::say)
	}
	var pin by remember { mutableStateOf("") }
	var appName by remember { mutableStateOf<String?>(remote.prefs.getString("stream-app", Moonlight.DESKTOP)) }
	var mute by remember { mutableStateOf(remote.prefs.getBoolean("stream-mute", false)) }
	var preview by remember { mutableStateOf<ImageBitmap?>(null) }
	var previewAt by remember { mutableLongStateOf(0L) }
	var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
	val moonlight = remember { Moonlight.installed(context) }

	LaunchedEffect(current.id) { stream.prepare() }
	// the preview: a picture of the PC's main screen now and then, while it is linked
	LaunchedEffect(current.id, current.linked) {
		if (!current.linked || !current.on("screenshot")) return@LaunchedEffect
		val output = runCatching { remote.call("capture", "outputs")["outputs"].list.firstOrNull()?.get("name").str }.getOrNull().orEmpty()
		while (true) {
			runCatching {
				val url = remote.call("capture", "screen", JsonObject(mapOf("output" to JsonPrimitive(output))), 20)["url"].str
				app.core.blob(current.id, url)?.let(::decodeImage)?.let {
					preview = it
					previewAt = System.currentTimeMillis()
				}
			}
			delay(5_000)
		}
	}
	LaunchedEffect(Unit) {
		while (true) {
			now = System.currentTimeMillis()
			delay(1_000)
		}
	}

	Sheet(onDismiss) {
		SheetTitle(current.name)
		Box(
			Modifier.fillMaxWidth().height(210.dp).padding(bottom = 14.dp).clip(RoundedCornerShape(22.dp))
				.background(Brush.linearGradient(listOf(Color(0xFF263445), Color(0xFF121820), Color(0xFF2C2118)))),
		) {
			preview?.let { Image(it, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
			if (previewAt > 0) Text(
				"Preview · ${((now - previewAt) / 1000).coerceAtLeast(0)} s ago",
				Modifier.align(Alignment.BottomStart).padding(start = 12.dp, bottom = 10.dp).clip(RoundedCornerShape(8.dp)).background(Color(0x66000000)).padding(horizontal = 8.dp, vertical = 3.dp),
				color = Color(0xB3FFFFFF), style = Theme.text(11.5f),
			)
		}
		Column(Modifier.padding(start = 2.dp, end = 2.dp, top = 8.dp, bottom = 18.dp)) {
			if (stream.waking) StepRow("Waking", Stream.Phase.Current)
			StepRow("Sunshine", stream.sunshine, when (stream.sunshine) {
				Stream.Phase.Done -> "running"
				Stream.Phase.Current -> "starting"
				Stream.Phase.Failed -> "not running"
				Stream.Phase.Todo -> ""
			})
			StepRow("Paired", if (stream.paired) Stream.Phase.Done else Stream.Phase.Todo, onClick = { stream.forgetPairing() })
			if (!stream.paired) PairRow(pin, { pin = it }, { scope.launch { if (stream.pair(pin)) pin = "" } }, if (moonlight) ({ Moonlight.open(context)?.let(shell::start) }) else null)
			StepRow(if (moonlight) "Opening Moonlight" else "Moonlight", if (stream.opening) Stream.Phase.Current else Stream.Phase.Todo, icon = "open_in_new")
		}
		Row(Modifier.padding(bottom = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Pill("Desktop", appName == Moonlight.DESKTOP) { appName = Moonlight.DESKTOP; remote.prefs.edit().putString("stream-app", appName).apply() }
			Pill("Apps", appName == null) { appName = null; remote.prefs.edit().remove("stream-app").apply() }
			Pill("Mute PC", mute) { mute = !mute; remote.prefs.edit().putBoolean("stream-mute", mute).apply() }
		}
		Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			Btn("Cancel", onDismiss, Modifier.weight(1f), primary = false, height = 52.dp, size = 15f)
			if (moonlight) Btn("Connect", {
				scope.launch {
					if (mute) remote.attempt("sound", "mute", JsonObject(mapOf("on" to JsonPrimitive(true))))
					val launch = stream.connect(appName) ?: return@launch
					if (shell.start(Moonlight.intent(launch))) onDismiss() else remote.say("Moonlight did not open")
				}
			}, Modifier.weight(1f), icon = "cast_connected", height = 52.dp, size = 15f, enabled = stream.sunshine == Stream.Phase.Done && !stream.opening)
			else Btn("Install Moonlight", { shell.start(Moonlight.install(context)) }, Modifier.weight(1f), icon = "download", height = 52.dp, size = 15f)
		}
	}
}
