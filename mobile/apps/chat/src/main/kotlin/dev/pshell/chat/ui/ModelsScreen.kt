package dev.pshell.chat.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.background
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import dev.pshell.chat.App
import dev.pshell.chat.data.Names
import dev.pshell.chat.data.Ref
import dev.pshell.lib.ui.Ask
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.Bar
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.CardLook
import dev.pshell.lib.ui.KitCard
import dev.pshell.lib.ui.KitPill
import dev.pshell.lib.ui.LargeTitle
import dev.pshell.lib.ui.Tone
import dev.pshell.lib.ui.Theme

/** Screen 4: the default for other apps, and each PC's models: install, remove, space. */
@Composable
fun ModelsScreen(app: App, nav: Nav) {
	val repo = app.repo
	val pcs by repo.pcs.collectAsState()
	val setting by repo.setting.collectAsState()
	val pulls by repo.pulls.collectAsState()
	val tools = remember(pcs) { repo.tools() }
	var picked by rememberSaveable { mutableStateOf("") }
	var install by remember { mutableStateOf("") }
	var removing by remember { mutableStateOf("") }
	LaunchedEffect(Unit) { repo.refreshModels() }
	val known = pcs.filter { it.linked || it.models != null }
	val pc = known.firstOrNull { it.state.id == picked } ?: known.firstOrNull { it.linked } ?: known.firstOrNull()

	fun where(ref: Ref) = if (ref.isCli) Names.toolLabel(ref.provider) else ref.pc

	Body {
		LargeTitle("Models")
		KitCard(Modifier.padding(top = 10.dp, bottom = 14.dp).fillMaxWidth(), look = CardLook.Tint, padding = 8.dp) {
			Label("Default for other apps", Modifier.padding(start = 8.dp, top = 6.dp, bottom = 2.dp), icon = "star_four_points_outline")
			val first = setting.default
			ModelRow(
				first?.let { Names.model(it, tools) } ?: "Choose a model", onClick = { nav.push(Page.Picker(PickFor.Default)) },
				lead = { Glyph("star", 20f, Theme.colors.primary) }, end = { Glyph("chevron_right", 20f, Theme.colors.faint) },
			) { if (first != null) Small(where(first)) }
			val second = setting.fallback
			ModelRow(
				second?.let { Names.model(it, tools) } ?: "Fallback", onClick = { nav.push(Page.Picker(PickFor.Fallback)) },
				lead = { Glyph("star_outline", 20f, Theme.colors.muted) }, end = { Glyph("chevron_right", 20f, Theme.colors.faint) },
			) {
				if (second != null) Small(where(second) + (first?.takeIf { !it.isCli && it.pc.isNotEmpty() }?.let { " · when ${it.pc} is off" } ?: ""))
			}
			Text("Used by", Modifier.padding(start = 8.dp, top = 8.dp, bottom = 6.dp), color = Theme.colors.muted, style = Theme.text(12f, 600))
			Opt(Modifier.padding(start = 6.dp, bottom = 6.dp)) {
				for ((label, icon) in USERS) Pill(label, icon = icon)
			}
		}
		if (known.isNotEmpty()) Opt(Modifier.padding(bottom = 10.dp)) {
			for (each in known) Pill(each.name, on = each == pc, icon = each.icon) { picked = each.state.id }
		}
		if (pc == null) return@Body
		val models = pc.models
		if (!pc.linked) {
			PcCard(pc.icon, pc.name, "", off = true, end = { WakeButton { repo.wake(pc.host) } })
		}
		if (models != null) {
			Column(Modifier.padding(start = 2.dp, end = 2.dp, top = 2.dp, bottom = 12.dp)) {
				Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
					Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
						Glyph("harddisk", 13f, Theme.colors.muted)
						Text("Models · ${Names.gigabytes(models.used)}", color = Theme.colors.muted, style = Theme.text(12f))
					}
					Text("${Names.gigabytes(models.free)} free", color = Theme.colors.muted, style = Theme.text(12f))
				}
				val total = (models.used + models.free).coerceAtLeast(1)
				Bar(models.used.toFloat() / total, Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 4.dp).height(8.dp))
			}
		}
		if (pc.linked) {
			SearchField(install, { install = it }, "Install a model, e.g. gemma2:9b", icon = "download") {
				repo.pull(pc.state.id, install)
				install = ""
			}
			if (models != null && !models.ollama) Small("Ollama is not running on ${pc.name}")
		}
		for (pull in pulls[pc.state.id].orEmpty()) {
			Column(Modifier.padding(bottom = 10.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Theme.colors.surface).padding(14.dp, 12.dp)) {
				Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
					Text(Names.pretty(pull.model), Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(14f, 600), maxLines = 1)
					Text(if (pull.total > 0) "${(pull.fraction * 100).toInt()} %" else "", color = Theme.colors.muted, style = Theme.text(12.5f))
					RoundIcon("close", 26.dp, 15f) { repo.cancelPull(pc.state.id, pull.model) }
				}
				Bar(pull.fraction, Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 4.dp))
				Small(Names.pull(pull))
			}
		}
		val stale = models?.models.orEmpty().filter { !it.loaded && it.used in 1 until System.currentTimeMillis() - UNUSED_MS }
		if (stale.isNotEmpty() && pc.linked) Row(
			Modifier.padding(bottom = 10.dp).fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(Theme.colors.amber.copy(alpha = 0.12f)).padding(14.dp, 12.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
		) {
			Glyph("broom", 20f, Theme.colors.amber)
			Text("${stale.size} unused for 3 months · ${Names.gigabytes(stale.sumOf { it.size })} to free", Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(13.5f, 600))
		}
		val list = models?.models.orEmpty().sortedWith(compareByDescending<dev.pshell.chat.data.LocalModel> { it.loaded }.thenByDescending { it.used }.thenBy { it.name })
		if (list.isNotEmpty()) Card(tight = true) {
			for (model in list) ModelRow(
				Names.pretty(model.name),
				end = { if (pc.linked) RoundIcon("delete_outline", 34.dp, 20f) { removing = model.name } },
			) {
				Small(listOf(Names.bytes(model.size), if (model.loaded) "used now" else Names.lastUsed(model.used)).filter { it.isNotEmpty() }.joinToString(" · "))
				if (model in stale) KitPill("Unused", Tone.Warn)
			}
		}
		if (removing.isNotEmpty()) Ask("Remove ${Names.pretty(removing)}?", "Remove", onConfirm = {
			repo.remove(pc.state.id, removing)
			removing = ""
		}, onDismiss = { removing = "" })
	}
}

/** the apps that ask the default model (docs/mobile-apps.md › KI-Chat) */
private val USERS = listOf("Ask AI" to "creation", "Todo categories" to "format_list_checks", "Mail assistant" to "email_outline", "Stream recaps" to "television_play")

/** a model not used for this long is offered for removal */
private const val UNUSED_MS = 90L * 24 * 3600 * 1000
