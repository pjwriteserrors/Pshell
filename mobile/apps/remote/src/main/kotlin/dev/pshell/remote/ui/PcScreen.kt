package dev.pshell.remote.ui

import dev.pshell.lib.ui.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.str
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Dot
import dev.pshell.lib.ui.DotState
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.ListRow
import dev.pshell.lib.ui.Theme
import dev.pshell.remote.App
import dev.pshell.remote.data.Media
import dev.pshell.remote.data.Pc
import kotlinx.coroutines.launch

/** Screen 1: the PC in front, streaming it, the ways to steer it, what plays. */
@Composable
fun PcScreen(app: App, shell: Shell, nav: Nav) {
	val remote = app.remote
	val pc by remote.pc.collectAsState()
	val where by app.core.where.collectAsState()
	val scope = rememberCoroutineScope()
	var powerSheet by remember { mutableStateOf(false) }
	// a picture of the PC's screen now and then while this tab is open
	var preview by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
	val current = pc
	LaunchedEffect(current?.id, current?.linked) {
		preview = null
		if (current == null || !current.linked || !current.on("screenshot")) return@LaunchedEffect
		val output = runCatching { remote.call("capture", "outputs")["outputs"].list.firstOrNull()?.get("name").str }.getOrNull().orEmpty()
		while (true) {
			runCatching {
				val url = remote.call("capture", "screen", kotlinx.serialization.json.JsonObject(mapOf("output" to kotlinx.serialization.json.JsonPrimitive(output))), 20)["url"].str
				app.core.blob(current.id, url)?.let { decodeImage(it, 900) }?.let { preview = it }
			}
			kotlinx.coroutines.delay(20_000)
		}
	}
	Body {
		PcTitle(app, listOfNotNull(
			dev.pshell.lib.ui.HeaderAction("power") { powerSheet = true }.takeIf { pc?.steer == true && pc?.awake == true },
			dev.pshell.lib.ui.HeaderAction("cog_outline") { nav.push(Page.Settings) },
		))
		if (pc != null && !pc!!.awake) {
			dev.pshell.lib.ui.EmptyState("power_sleep", if (pc!!.power?.waking == true) tr("Waking") else tr("Asleep"))
			if (pc!!.steer && pc!!.power?.waking != true) Btn(tr("Wake"), { scope.launch { remote.wake(pc!!.id) } }, Modifier.fillMaxWidth(), icon = "power")
			return@Body
		}
		// the screen first: the PC's picture with its state and the stream button on it
		Box(
			Modifier.fillMaxWidth().height(232.dp).clip(RoundedCornerShape(30.dp))
				.background(Brush.radialGradient(listOf(Theme.colors.primary.copy(alpha = 0.45f), Theme.colors.surface), androidx.compose.ui.geometry.Offset.Zero, 900f)),
		) {
			preview?.let { androidx.compose.foundation.Image(it, null, Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop) }
			Box(Modifier.fillMaxSize().background(Brush.verticalGradient(listOf(Color(0x33000000), Color(0x00000000), Color(0xB3000000)))))
			Row(Modifier.align(Alignment.TopStart).padding(16.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
				Dot(when {
					pc?.linked == true -> DotState.On
					pc?.awake == true || pc?.power?.waking == true -> DotState.Warn
					else -> DotState.Off
				})
				Text(status(pc, where.vpn), color = Color(0xCCFFFFFF), style = Theme.text(12.5f), maxLines = 1)
			}
			Btn(tr("Stream"), { nav.streaming = true }, Modifier.align(Alignment.BottomEnd).padding(16.dp), icon = "cast_connected", height = 48.dp, size = 15f, enabled = pc != null)
		}
		Spacer(Modifier.height(12.dp))
		val tiles = listOf(
			Triple(tr("Trackpad"), "gesture_tap", Theme.colors.blue) to { nav.typing = false; nav.go(Tab.Touchpad) },
			Triple(tr("Keyboard"), "keyboard_outline", Theme.colors.amber) to { nav.typing = true; nav.go(Tab.Touchpad) },
			Triple(tr("Present"), "presentation", Theme.colors.red) to { nav.push(Page.Present) },
			Triple(tr("Windows"), "application_outline", Theme.colors.green) to { nav.push(Page.Windows) },
		)
		Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
			for (row in tiles.chunked(2)) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
				for ((look, open) in row) {
					val (label, icon, color) = look
					Column(
						Modifier.weight(1f).clip(RoundedCornerShape(24.dp)).background(color.copy(alpha = 0.14f).compositeOver(Theme.colors.surface)).clickable(onClick = open).padding(horizontal = 14.dp, vertical = 16.dp),
						verticalArrangement = Arrangement.spacedBy(14.dp),
					) {
						Box(Modifier.size(38.dp).clip(RoundedCornerShape(13.dp)).background(color.copy(alpha = 0.22f)), contentAlignment = Alignment.Center) { Glyph(icon, 22f, color) }
						Text(label, color = Theme.colors.fg, style = Theme.text(13.5f, 650), maxLines = 1)
					}
				}
			}
		}
	}
	if (powerSheet && pc != null) PowerSheet(app, pc!!) { powerSheet = false }
}

private fun status(pc: Pc?, vpn: Boolean): String {
	pc ?: return tr("Not paired with a PC")
	val parts = mutableListOf<String>()
	when {
		pc.power?.waking == true -> parts += tr("Waking")
		pc.awake -> parts += tr("Awake")
		else -> parts += tr("Asleep")
	}
	pc.link?.locked?.let { parts += if (it) tr("locked") else tr("unlocked") }
	if (pc.linked) parts += if (vpn) "VPN" else "LAN"
	return parts.joinToString(" · ")
}

/** the album art while there is none: `.art` */
val Art = Brush.linearGradient(listOf(Color(0xFF8A4F9E), Color(0xFF2B1A3A)))

/** Restarting and switching off the PC in front (Lock and Sleep are Commands). */
@Composable
private fun PowerSheet(app: App, pc: Pc, onDismiss: () -> Unit) {
	val remote = app.remote
	val scope = rememberCoroutineScope()
	var asking by remember { mutableStateOf<String?>(null) }
	val action = asking
	if (action != null) {
		dev.pshell.lib.ui.ConfirmSheet(
			if (action == "reboot") tr("Restart %s?", pc.name) else tr("Shut down %s?", pc.name),
			if (action == "reboot") tr("Restart") else tr("Shut down"),
			onConfirm = { scope.launch { remote.powerCommand(pc.id, action) }; onDismiss() },
			onDismiss = onDismiss,
		)
		return
	}
	dev.pshell.lib.ui.KitSheet(onDismiss, pc.name) {
		ListRow("restart", tr("Restart"), onClick = { asking = "reboot" })
		ListRow("power", tr("Shut down"), iconColor = Theme.colors.red, onClick = { asking = "shutdown" })
	}
}
