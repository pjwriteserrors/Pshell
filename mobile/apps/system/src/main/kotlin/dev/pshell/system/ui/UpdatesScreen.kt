package dev.pshell.system.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pshell.lib.ui.Badge
import dev.pshell.lib.ui.Bar
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Theme
import dev.pshell.system.App
import dev.pshell.system.data.Format
import dev.pshell.system.data.Repo
import dev.pshell.system.data.obj

/** Mockup screen 4: each PC's updates, the Arch news first. */
@Composable
fun UpdatesScreen(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	val pcs by app.core.pcs.collectAsState()
	val selected by repo.selected.collectAsState()
	val all by repo.updates.collectAsState()
	val pc = repo.pc(pcs)
	val updates = pc?.let { all[it.id] }
	var expanded by remember(pc?.id) { mutableStateOf(false) }
	var source by remember(pc?.id) { mutableStateOf(0) }
	Screen {
		Head("Updates") {
			if (pc != null && pc.linked && updates?.running != true) IconBtn(if (updates?.checking == true) "timer_sand" else "refresh") { repo.act(pc.id, "updates", "check", done = "Checking on ${pc.name}") }
		}
		PcChips(pcs, if (selected == Repo.SERVER) "" else selected, label = { one -> all[one.id]?.let { "${one.name} · ${it.count}" } ?: one.name }, onSelect = repo::select)
		when {
			pc == null -> Empty("update", "No PC")
			!pc.linked && updates == null -> Empty(pcIcon(pc), "${pc.name} · ${Repo.offline(pc)}")
			updates == null -> Empty("update", "Asking ${pc.name}")
			else -> {
				dev.pshell.lib.ui.Hero(Modifier.padding(bottom = 12.dp)) {
					dev.pshell.lib.ui.BigNumber("${updates.count}", unit = if (updates.count == 1) "update" else "updates", size = 52f)
					Text(
						if (updates.checking) "Checking" else updates.lastCheck.takeIf { it > 0 }?.let { "Checked ${Format.clock(it)}" }.orEmpty(),
						color = Theme.colors.muted, style = Theme.text(13f),
					)
					if (updates.count > 0) {
						// one bar split by source
						Row(Modifier.padding(top = 14.dp).fillMaxWidth().height(10.dp).clip(RoundedCornerShape(5.dp)), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
							if (updates.repo > 0) androidx.compose.foundation.layout.Box(Modifier.weight(updates.repo.toFloat()).fillMaxSize().background(Theme.colors.primary))
							if (updates.aur > 0) androidx.compose.foundation.layout.Box(Modifier.weight(updates.aur.toFloat()).fillMaxSize().background(Theme.colors.pink))
						}
						Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
							Text("Repo ${updates.repo}", color = Theme.colors.primary, style = Theme.text(12.5f, 600))
							Text("AUR ${updates.aur}", color = Theme.colors.pink, style = Theme.text(12.5f, 600))
						}
					}
				}
				if (updates.news.isNotEmpty()) Column(
					Modifier.padding(bottom = 12.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(Theme.colors.amber.copy(alpha = 0.12f)).padding(14.dp),
				) {
					Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
						Glyph("newspaper_variant_outline", 17f, Theme.colors.amber)
						Text("Arch news", color = Theme.colors.amber, style = Theme.text(12.5f, 700))
					}
					for (item in updates.news) Text(
						item.title, Modifier.padding(top = 6.dp).then(if (item.link.isNotEmpty()) Modifier.clickable { shell.openUrl(item.link) } else Modifier),
						color = Theme.colors.fg, style = Theme.text(14f), maxLines = 3, overflow = TextOverflow.Ellipsis,
					)
					Row(Modifier.padding(top = 8.dp)) { Pill("Read") { repo.act(pc.id, "updates", "readNews") } }
				}
				if (updates.running) Card {
					Text("Updating", color = Theme.colors.fg, style = Theme.text(15f, 700))
					Muted(updates.progressLabel, Modifier.padding(top = 2.dp, bottom = 10.dp))
					Bar(updates.progress)
				}
				if (updates.rebootNeeded) AlertBox("restart", "Restart for the new kernel", "")
				if (updates.error.isNotEmpty()) AlertBox("alert_outline", updates.error, "", Theme.colors.red)
				if (updates.result.isNotEmpty() && !updates.running) Muted(updates.result, Modifier.padding(start = 4.dp, bottom = 10.dp))
				if (updates.packages.isEmpty()) {
					if (!updates.running) Empty("check", "Up to date")
				} else {
					if (updates.repo > 0 && updates.aur > 0) dev.pshell.lib.ui.Segmented(listOf("All", "Repo", "AUR"), source, { source = it }, Modifier.padding(bottom = 10.dp).fillMaxWidth())
				}
				if (updates.packages.isNotEmpty()) Card(tight = true) {
					val filtered = updates.packages.filter { source == 0 || (source == 2) == it.aur }
					val shown = if (expanded) filtered else filtered.take(6)
					for (item in shown) Row(
						Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable(enabled = !updates.running) {
							nav.choose(item.name, listOf(Choice("download", "Update ${item.name}", "${item.current} → ${item.next}") {
								repo.act(pc.id, "updates", "update", obj("name" to item.name), "${item.name} updates on ${pc.name}")
							}))
						}.padding(horizontal = 12.dp, vertical = 10.dp),
						verticalAlignment = Alignment.CenterVertically,
					) {
						Column(Modifier.weight(1f)) {
							Text(item.name, color = Theme.colors.fg, style = Theme.text(14.5f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
							Text("${item.current} → ${item.next}", color = Theme.colors.muted, style = Theme.text(12f), maxLines = 1, overflow = TextOverflow.Ellipsis)
						}
						if (item.name in updates.runningNames) Glyph("timer_sand", 16f, Theme.colors.muted)
						else if (item.aur) StatePillAur() else Badge("repo")
					}
					if (!expanded && filtered.size > 6) Text(
						"+ ${filtered.size - 6} more", Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).clickable { expanded = true }.padding(horizontal = 12.dp, vertical = 12.dp),
						color = Theme.colors.muted, style = Theme.text(14f),
					)
				}
				if (updates.packages.isNotEmpty() && !updates.running && pc.linked) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
					Btn("Update all", { repo.act(pc.id, "updates", "updateAll", done = "Updating on ${pc.name}") }, Modifier.weight(1f), icon = "download")
					if (pc.on("phone-terminal")) Btn("Terminal", { nav.push(Page.Terminal(pc.id, "Update", "cmd=" + android.net.Uri.encode("yay -Syu"))) }, primary = false, icon = "console")
				}
			}
		}
	}
}

@Composable
private fun StatePillAur() = dev.pshell.lib.ui.StatePill("AUR", Theme.colors.pink)
