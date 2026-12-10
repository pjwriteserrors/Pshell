package dev.pshell.remote.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
	val media by remember { remote.topic("media") }.collectAsState(null)
	var powerSheet by remember { mutableStateOf(false) }
	Body {
		PcSwitch(app)
		Card {
			Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
				Box(Modifier.size(54.dp).clip(RoundedCornerShape(18.dp)).background(Theme.colors.surface2), contentAlignment = Alignment.Center) {
					Glyph(pcIcon(pc), 28f)
				}
				Column(Modifier.weight(1f)) {
					Text(pc?.name ?: "No PC", color = Theme.colors.fg, style = Theme.text(18f, 700), maxLines = 1, overflow = TextOverflow.Ellipsis)
					Row(Modifier.padding(top = 3.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
						Dot(when {
							pc?.linked == true -> DotState.On
							pc?.awake == true || pc?.power?.waking == true -> DotState.Warn
							else -> DotState.Off
						})
						Text(status(pc, where.vpn), color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1)
					}
				}
				if (pc?.steer == true) IconBtn("power") { powerSheet = true }
			}
			Btn("Stream screen", { nav.streaming = true }, Modifier.fillMaxWidth().padding(top = 14.dp), icon = "cast_connected", height = 54.dp, size = 15.5f, enabled = pc != null)
		}
		val tiles = listOf(
			Triple("Touchpad", "gesture_tap", Theme.colors.blue) to { nav.typing = false; nav.go(Tab.Touchpad) },
			Triple("Keyboard", "keyboard_outline", Theme.colors.amber) to { nav.typing = true; nav.go(Tab.Touchpad) },
			Triple("Media", "music", Theme.colors.pink) to { nav.go(Tab.Media) },
			Triple("Commands", "view_dashboard_outline", Theme.colors.green) to { nav.go(Tab.Commands) },
			Triple("Canvas", "monitor_multiple", Theme.colors.cyan) to { nav.push(Page.Canvas) },
			Triple("Present", "presentation", Theme.colors.red) to { nav.push(Page.Present) },
		)
		Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
			for (row in tiles.chunked(3)) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
				for ((look, open) in row) {
					val (label, icon, color) = look
					Column(
						Modifier.weight(1f).clip(RoundedCornerShape(22.dp)).background(Theme.colors.surface).clickable(onClick = open).padding(horizontal = 12.dp, vertical = 14.dp),
						verticalArrangement = Arrangement.spacedBy(10.dp),
					) {
						Glyph(icon, 24f, color)
						Text(label, color = Theme.colors.fg, style = Theme.text(13f, 600), maxLines = 1)
					}
				}
			}
		}
		Media.of(media)?.takeIf { it.has }?.let { playing ->
			Card(modifier = Modifier.padding(top = 12.dp).clickable { nav.go(Tab.Media) }) { MiniPlayer(app, playing) }
		}
	}
	if (powerSheet && pc != null) PowerSheet(app, pc!!) { powerSheet = false }
}

private fun status(pc: Pc?, vpn: Boolean): String {
	pc ?: return "Not paired with a PC"
	val parts = mutableListOf<String>()
	when {
		pc.power?.waking == true -> parts += "Waking"
		pc.awake -> parts += "Awake"
		else -> parts += "Asleep"
	}
	pc.link?.locked?.let { parts += if (it) "locked" else "unlocked" }
	if (pc.linked) parts += if (vpn) "VPN" else "LAN"
	return parts.joinToString(" · ")
}

/** `.mini-player` */
@Composable
fun MiniPlayer(app: App, media: Media) {
	val remote = app.remote
	Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
		BlobImage(app, media.art, Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(Art)) {}
		Column(Modifier.weight(1f)) {
			Text(media.title.ifEmpty { media.player }, color = Theme.colors.fg, style = Theme.text(14.5f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
			Text(listOf(media.artist, media.player).filter { it.isNotEmpty() }.joinToString(" · "), color = Theme.colors.muted, style = Theme.text(12f), maxLines = 1, overflow = TextOverflow.Ellipsis)
		}
		Round(if (media.playing) "pause" else "play", 40, 26f) { remote.fire("media", "playPause") }
		Round("skip_next", 40, 26f, enabled = media.canNext) { remote.fire("media", "next") }
	}
}

/** the album art while there is none: `.art` */
val Art = Brush.linearGradient(listOf(Color(0xFF8A4F9E), Color(0xFF2B1A3A)))

/** Waking, locking, sleeping and switching off the PC in front. */
@Composable
private fun PowerSheet(app: App, pc: Pc, onDismiss: () -> Unit) {
	val remote = app.remote
	val scope = rememberCoroutineScope()
	var asking by remember { mutableStateOf<String?>(null) }
	fun done(block: suspend () -> Unit) {
		scope.launch {
			block()
			onDismiss()
		}
	}
	Sheet(onDismiss) {
		SheetTitle(pc.name)
		if (!pc.awake) ListRow("power_plug", "Wake", onClick = { done { remote.wake(pc.id) } })
		if (pc.awake) {
			ListRow("lock_outline", "Lock", onClick = {
				done { if (pc.linked) remote.attempt("session", "lock") else remote.powerCommand(pc.id, "lock") }
			})
			if (pc.linked) ListRow("sleep", "Sleep", onClick = { done { remote.attempt("session", "suspend") } })
			ListRow("restart", "Restart", onClick = { asking = "reboot" })
			ListRow("power", "Shut down", iconColor = Theme.colors.red, onClick = { asking = "shutdown" })
		}
		asking?.let { action ->
			Btn(if (action == "reboot") "Restart ${pc.name}" else "Shut down ${pc.name}", {
				done { remote.powerCommand(pc.id, action) }
			}, Modifier.fillMaxWidth().padding(top = 12.dp).height(52.dp))
		}
	}
}
