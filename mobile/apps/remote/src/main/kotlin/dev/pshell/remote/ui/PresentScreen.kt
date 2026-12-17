package dev.pshell.remote.ui

import dev.pshell.lib.ui.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Theme
import dev.pshell.remote.App
import dev.pshell.remote.data.Session
import dev.pshell.remote.input.Frames
import dev.pshell.remote.input.Pad
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlin.math.roundToInt

/**
 * Screen 7: presenting. Holding the pad turns the shell's laser pointer on
 * (session `laser`, core/services/Laser.qml) and the phone steers it, tilted
 * like a pointer or with the finger; the slides go on with key presses (the
 * buttons or the phone's volume keys); a timer since the screen opened.
 */
@Composable
fun PresentScreen(app: App, shell: Shell, nav: Nav) {
	val remote = app.remote
	val context = LocalContext.current
	val metrics = context.resources.displayMetrics
	val pc by remote.pc.collectAsState()
	val pcId = pc?.id.orEmpty()
	val sessionJson by remember { remote.topic("session") }.collectAsState(null)
	val session = remember(sessionJson) { Session.of(sessionJson) }
	val pad = remember { Pad(remote, metrics.density, metrics.xdpi, metrics.ydpi) }
	var started by remember { mutableLongStateOf(System.currentTimeMillis()) }
	var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
	var pointing by remember { mutableStateOf<Offset?>(null) }

	fun key(name: String) = remote.fire("keyboard", "key", JsonObject(mapOf("key" to JsonPrimitive(name), "mods" to JsonArray(emptyList<JsonElement>()))))
	fun laser(on: Boolean) = remote.fire("session", "laser", JsonObject(mapOf("on" to JsonPrimitive(on))))

	LaunchedEffect(pcId, pc?.linked) { if (pcId.isNotEmpty() && pc?.linked == true) pad.open(pcId, pc?.name.orEmpty()) else pad.waiting(pcId, pc?.name.orEmpty()) }
	DisposableEffect(pcId) {
		shell.keepScreenOn(true)
		shell.volumeKeys = { up ->
			key(if (up) "Left" else "Right")
			true
		}
		onDispose {
			shell.volumeKeys = null
			pad.airMouse(context, false)
			pad.close()
			shell.keepScreenOn(false)
		}
	}
	LaunchedEffect(pad) { while (true) withFrameNanos { pad.frame() } }
	LaunchedEffect(Unit) {
		while (true) {
			now = System.currentTimeMillis()
			delay(1_000)
		}
	}

	Column(Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = 6.dp)) {
		Row(Modifier.fillMaxWidth().padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			IconBtn("close", nav::pop)
			Text(session?.slides?.title ?: pc?.name.orEmpty(), Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(15f, 700), maxLines = 1, overflow = TextOverflow.Ellipsis)
			Text(time((now - started) / 1000.0), Modifier.clickable { started = System.currentTimeMillis(); now = started },
				color = Theme.colors.fg, style = Theme.text(28f, 300, (-1).sp))
		}
		Box(
			Modifier.weight(1f).fillMaxWidth().padding(bottom = 12.dp).clip(RoundedCornerShape(30.dp)).background(Theme.colors.surface)
				.pointerInput(pad.mode) {
					awaitEachGesture {
						val down = awaitFirstDown()
						down.consume()
						pad.touched()
						// a daemon before 0x04 gets one raw finger (libinput moves the pointer with it)
						val raw = pad.mode == Pad.Mode.Raw
						fun finger(at: Offset, on: Boolean) {
							val (x, y) = pad.raw(at.x, at.y, size.width, size.height)
							pad.send(Frames.contacts(listOf(Frames.Contact(0, on, x, y))))
						}
						if (raw) finger(down.position, true)
						if (session?.canLaser != false) laser(true)
						pad.airMouse(context, true)
						pointing = down.position
						var last = down.position
						while (true) {
							val event = awaitPointerEvent()
							val change = event.changes.firstOrNull { it.id == down.id } ?: break
							if (!change.pressed) break
							if (raw) finger(change.position, true) else pad.batcher.move(change.position.x - last.x, change.position.y - last.y)
							last = change.position
							pointing = change.position
							change.consume()
						}
						if (raw) finger(last, false)
						pad.airMouse(context, false)
						pointing = null
						laser(false)
					}
				},
			contentAlignment = Alignment.Center,
		) {
			if (pad.mode == Pad.Mode.Failed || pad.error.isNotEmpty()) Text(pad.error, Modifier.padding(24.dp), color = Theme.colors.muted, style = Theme.text(13f), textAlign = TextAlign.Center)
			else if (pointing == null) Text(tr("Hold to point"), color = Theme.colors.muted, style = Theme.text(13f))
			pointing?.let { at ->
				val half = with(LocalDensity.current) { 9.dp.toPx() }
				Box(
					Modifier.align(Alignment.TopStart).offset { IntOffset((at.x - half).roundToInt(), (at.y - half).roundToInt()) }.size(18.dp)
						.shadow(18.dp, CircleShape, ambientColor = Color(0xFFFF3B3B), spotColor = Color(0xFFFF3B3B)).clip(CircleShape).background(Color(0xFFFF3B3B)),
				)
			}
		}
		session?.slides?.let { Text(tr("Slide %d / %d", it.page, it.pages), Modifier.fillMaxWidth().padding(bottom = 10.dp), color = Theme.colors.muted, style = Theme.text(13f), textAlign = TextAlign.Center) }
		Row(Modifier.fillMaxWidth().padding(bottom = 18.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			Box(Modifier.weight(1f).height(96.dp).clip(RoundedCornerShape(26.dp)).background(Theme.colors.surface2).clickable { key("Left") }, contentAlignment = Alignment.Center) {
				Glyph("chevron_left", 34f)
			}
			Box(Modifier.weight(2f).height(96.dp).clip(RoundedCornerShape(26.dp)).background(Theme.colors.primary).clickable { key("Right") }, contentAlignment = Alignment.Center) {
				Glyph("chevron_right", 34f, Theme.colors.onPrimary)
			}
		}
	}
}
