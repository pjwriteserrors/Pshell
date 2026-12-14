package dev.pshell.chat.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.chat.App
import dev.pshell.chat.data.Names
import dev.pshell.chat.data.Ref
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.KitPill
import dev.pshell.lib.ui.Theme

/** Screen 3: every PC's models, Claude Code and Codex in one list; a PC that is off can be woken. */
@Composable
fun PickerScreen(app: App, nav: Nav, page: Page.Picker) {
	val repo = app.repo
	val pcs by repo.pcs.collectAsState()
	val setting by repo.setting.collectAsState()
	val chats by repo.chats.collectAsState()
	val drafts by repo.drafts.collectAsState()
	LaunchedEffect(Unit) { repo.refreshModels() }
	val tools = remember(pcs) { repo.tools() }
	val current: Ref? = when (page.mode) {
		PickFor.Chat -> remember(chats, drafts) { repo.refOf(page.chat) }
		PickFor.Default -> setting.default
		PickFor.Fallback -> setting.fallback
	}

	fun same(a: Ref?, b: Ref) = a != null && a.provider == b.provider && a.model == b.model && a.pc.equals(b.pc, ignoreCase = true)
	fun isDefault(ref: Ref) = same(setting.default, ref)
	fun pick(ref: Ref?) {
		when (page.mode) {
			PickFor.Chat -> if (ref != null) repo.setRef(page.chat, ref)
			PickFor.Default -> if (ref != null) repo.setDefault(ref)
			PickFor.Fallback -> repo.setFallback(ref)
		}
		nav.pop()
	}

	Body {
		Row(Modifier.fillMaxWidth().padding(start = 2.dp, end = 2.dp, top = 8.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
			IconBtn("chevron_left") { nav.pop() }
			Text(
				when (page.mode) {
					PickFor.Chat -> "Model"
					PickFor.Default -> "Default"
					PickFor.Fallback -> "Fallback"
				},
				color = Theme.colors.fg, style = Theme.text(28f, 750, (-0.9).sp),
			)
		}
		if (page.mode == PickFor.Fallback && setting.fallback != null) PcCard("close", "None", "") {
			ModelRow("No fallback", onClick = { pick(null) })
		}
		val ordered = pcs.sortedWith(compareByDescending<dev.pshell.chat.data.Pc> { it.linked }.thenBy { it.name.lowercase() })
		for (pc in ordered) {
			val models = pc.models
			if (!pc.linked) {
				PcCard(pc.icon, pc.name, "", off = true, end = {
					KitPill("Asleep")
					WakeButton { repo.wake(pc.host) }
				})
				continue
			}
			if (models == null || models.models.isEmpty()) {
				PcCard(pc.icon, pc.name, models?.gpu.orEmpty(), awake = true) {
					if (models != null && !models.ollama) Row(Modifier.padding(6.dp)) { Small("Ollama is not running") }
				}
				continue
			}
			PcCard(pc.icon, pc.name, models.gpu, awake = true) {
				for (model in models.models.sortedBy { it.name }) {
					val ref = Ref(Ref.OLLAMA, model.name, pc.host)
					val sel = same(current, ref)
					ModelRow(
						Names.pretty(model.name), sel = sel, onClick = { pick(ref) },
						end = if (sel) ({ Glyph("check_circle_outline", 20f, Theme.colors.primary) }) else null,
					) {
						Small(listOf(Names.bytes(model.size), if (model.loaded) "loaded" else "").filter { it.isNotEmpty() }.joinToString(" · "))
						if (isDefault(ref) && page.mode != PickFor.Default) Tag("Default", on = true)
						if (model.vision) Glyph("eye_outline", 14f, Theme.colors.muted)
						if (model.thinking) Glyph("brain", 14f, Theme.colors.muted)
						if (model.size in 1 until FAST_BYTES) Glyph("lightning_bolt_outline", 14f, Theme.colors.muted)
					}
				}
			}
		}
		for (provider in listOf(Ref.CLAUDE, Ref.CODEX)) {
			val hosts = pcs.filter { pc -> pc.linked && pc.models?.tool(provider) != null }
			if (hosts.isEmpty()) continue
			val tool = hosts.first().models!!.tool(provider)!!
			PcCard("console", tool.label, hosts.joinToString(", ") { it.host }) {
				for (model in tool.models) for (host in hosts) {
					val ref = Ref(provider, model.id, host.host)
					val sel = same(current, ref)
					ModelRow(
						model.name.ifEmpty { Names.toolModel(ref, tools) }, sel = sel, onClick = { pick(ref) },
						end = if (sel) ({ Glyph("check_circle_outline", 20f, Theme.colors.primary) }) else null,
					) {
						Small(listOf(model.note, host.host).filter { it.isNotEmpty() }.joinToString(" · "))
						if (isDefault(ref) && page.mode != PickFor.Default) Tag("Default", on = true)
					}
				}
			}
		}
	}
}

/** a model under this size answers quickly on any of the PCs (the lightning icon) */
private const val FAST_BYTES = 5_000_000_000L
