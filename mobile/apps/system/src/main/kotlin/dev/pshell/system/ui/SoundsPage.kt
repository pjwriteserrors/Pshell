package dev.pshell.system.ui

import dev.pshell.lib.ui.tr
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Chevron
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.Theme
import dev.pshell.system.App
import dev.pshell.system.data.Sounds
import dev.pshell.system.data.obj

/** Mockup docs/mockups/old-app-rest.html, Studio › Sounds: the PC's own sounds (topic `sounds`). */
@Composable
fun SoundsPage(app: App, nav: Nav) {
	val repo = app.repo
	val pc = repo.pc()?.takeIf { it.linked }
	val sounds by repo.sounds.collectAsState()
	Screen {
		dev.pshell.lib.ui.BackHeader(tr("Sounds"), nav::pop)
		val state = sounds
		if (pc == null || state == null) {
			Empty("volume_high", if (pc == null) tr("No PC is connected") else tr("Asking %s", pc.name))
			return@Screen
		}
		fun act(action: String, vararg args: Pair<String, Any?>) = repo.act(pc.id, "sounds", action, obj(*args))
		// `.seg3`
		Row(Modifier.padding(bottom = 6.dp).fillMaxWidth().clip(CircleShape).background(Theme.colors.surface2).padding(3.dp)) {
			for ((mode, label) in Sounds.MODES) {
				val on = state.mode == mode
				Text(
					label, Modifier.weight(1f).clip(CircleShape).background(if (on) Theme.colors.surface3 else Color.Transparent)
						.clickable { if (!on) { repo.sounds.value = state.copy(mode = mode); act("mode", "mode" to mode) } }.padding(vertical = 8.dp),
					color = if (on) Theme.colors.fg else Theme.colors.muted, style = Theme.text(13f, if (on) 600 else 400), textAlign = TextAlign.Center,
				)
			}
		}
		Card(tight = true) {
			// `.vol`
			var shown by remember { mutableFloatStateOf(state.volume) }
			var dragging by remember { mutableStateOf(false) }
			LaunchedEffect(state.volume) { if (!dragging) shown = state.volume }
			Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
				Glyph(if (shown < 0.01f) "volume_off" else if (shown < 0.5f) "volume_medium" else "volume_high", 20f, Theme.colors.muted)
				Slider(
					shown, { shown = it; dragging = true }, Modifier.weight(1f).height(32.dp),
					onValueChangeFinished = { dragging = false; act("volume", "volume" to shown) },
					colors = SliderDefaults.colors(thumbColor = Theme.colors.primary, activeTrackColor = Theme.colors.primary, inactiveTrackColor = Theme.colors.surface3),
				)
				Text("${Math.round(shown * 100)} %", Modifier.width(40.dp), color = Theme.colors.muted, style = Theme.text(13f), textAlign = TextAlign.End)
			}
			// `.row3`
			Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
				Text(tr("Quiet during do not disturb"), Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14.5f))
				Switch(state.quietDnd) { on ->
					repo.sounds.value = state.copy(quietDnd = on)
					act("quietDnd", "on" to on)
				}
			}
			Row(
				Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).clickable { nav.push(Page.SingleSounds) }.padding(horizontal = 10.dp, vertical = 11.dp),
				verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
			) {
				Text(tr("Single sounds"), Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14.5f))
				Text("${state.on}", color = Theme.colors.muted, style = Theme.text(13f))
				Chevron()
			}
		}
		if (state.packs.isNotEmpty()) {
			Label(tr("Packs"))
			Card(tight = true) {
				for (pack in state.packs) {
					val on = pack.id == state.pack
					// `.pack`
					Row(
						Modifier.padding(bottom = 2.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(if (on) Theme.colors.surface2 else Color.Transparent)
							.clickable { if (!on) { repo.sounds.value = state.copy(pack = pack.id); act("pack", "id" to pack.id) } }.padding(10.dp),
						verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
					) {
						Play(36) { act("previewPack", "id" to pack.id) }
						Column(Modifier.weight(1f)) {
							Text(pack.name, color = Theme.colors.fg, style = Theme.text(14.5f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
							if (pack.line.isNotEmpty()) Text(pack.line, Modifier.padding(top = 2.dp), color = Theme.colors.muted, style = Theme.text(12f), maxLines = 1, overflow = TextOverflow.Ellipsis)
						}
						if (on) Glyph("check_circle", 20f, Theme.colors.primary)
					}
				}
			}
		}
	}
}

/** Single sounds: each moment played on the PC, the pack it comes from, on or off. */
@Composable
fun SingleSoundsPage(app: App, nav: Nav) {
	val repo = app.repo
	val pc = repo.pc()?.takeIf { it.linked }
	val sounds by repo.sounds.collectAsState()
	Screen {
		dev.pshell.lib.ui.BackHeader(tr("Single sounds"), nav::pop, action = if (pc != null && sounds?.modified == true) dev.pshell.lib.ui.HeaderAction("restore") { repo.act(pc.id, "sounds", "reset") } else null)
		val state = sounds
		if (pc == null || state == null) {
			Empty("volume_high", if (pc == null) tr("No PC is connected") else tr("Asking %s", pc.name))
			return@Screen
		}
		Card(tight = true) {
			for (moment in state.moments) {
				// `.mo`
				Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
					Play(32) { repo.act(pc.id, "sounds", "preview", obj("id" to moment.id)) }
					Column(Modifier.weight(1f)) {
						Text(moment.title, color = if (moment.on) Theme.colors.fg else Theme.colors.faint, style = Theme.text(14f), maxLines = 1, overflow = TextOverflow.Ellipsis)
						if (moment.pack.isNotEmpty()) Text(moment.pack, Modifier.padding(top = 1.dp), color = Theme.colors.muted, style = Theme.text(11.5f), maxLines = 1)
					}
					Switch(moment.on) { on ->
						repo.sounds.value = state.switched(moment.id, on)
						repo.act(pc.id, "sounds", "moment", obj("id" to moment.id, "on" to on))
					}
				}
			}
		}
	}
}

/** `.pl`: the round play button */
@Composable
private fun Play(size: Int, onClick: () -> Unit) {
	Box(Modifier.size(size.dp).clip(CircleShape).background(Theme.colors.surface3).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
		Glyph("play", if (size > 34) 19f else 17f)
	}
}
