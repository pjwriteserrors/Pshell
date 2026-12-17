package dev.pshell.system.ui

import dev.pshell.lib.ui.tr
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.pshell.lib.link.LinkError
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Icons
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.Theme
import dev.pshell.system.App
import dev.pshell.system.data.Plugins
import dev.pshell.system.data.Repo
import dev.pshell.system.data.obj
import kotlinx.coroutines.launch

/**
 * Mockup screen 7: the plugins of a PC, switched right here; where another
 * PC has one the other way it says so. Each PC is asked through its own
 * link (`plugins list`), so a PC that is off has no list and no differences.
 */
@Composable
fun PluginsPage(app: App, nav: Nav) {
	val repo = app.repo
	val pcs by app.core.pcs.collectAsState()
	val selected by repo.selected.collectAsState()
	val pc = repo.pc(pcs)
	var lists by remember { mutableStateOf<Map<String, Plugins>>(emptyMap()) }
	var errors by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
	var searching by remember { mutableStateOf(false) }
	var query by remember { mutableStateOf("") }
	for (one in pcs.filter { it.linked }) key(one.id) {
		LaunchedEffect(one.id) {
			try {
				Plugins.of(repo.call(one.id, "plugins", "list"))?.let { lists = lists + (one.id to it) }
			} catch (failure: LinkError) {
				errors = errors + (one.id to repo.describe(failure))
			}
		}
	}
	fun set(id: String, on: Boolean) {
		val target = pc ?: return
		app.scope.launch {
			try {
				Plugins.of(repo.call(target.id, "plugins", "set", obj("id" to id, "on" to on)))?.let { lists = lists + (target.id to it) }
			} catch (failure: LinkError) {
				repo.say(if (failure.code == "not-here") tr("Not from the phone") else repo.describe(failure))
			}
		}
	}
	Screen {
		dev.pshell.lib.ui.BackHeader(tr("Plugins"), nav::pop, action = dev.pshell.lib.ui.HeaderAction(if (searching) "close" else "magnify") { searching = !searching; query = "" })
		PcChips(pcs, if (selected == Repo.SERVER) "" else selected, onSelect = repo::select)
		if (searching) Field(query, { query = it }, tr("Plugin"), Modifier.padding(bottom = 12.dp), icon = "magnify")
		val mine = pc?.let { lists[it.id] }
		when {
			pc == null -> Empty("puzzle", tr("No PC"))
			!pc.linked -> Empty(pcIcon(pc), "${pc.name} · ${Repo.offline(pc)}")
			mine == null -> Empty("puzzle", errors[pc.id] ?: tr("Asking %s", pc.name))
			else -> {
				// another PC's state where it differs: id → (its name, on there)
				val others = pcs.filter { it.id != pc.id }.mapNotNull { other -> lists[other.id]?.let { other.name to Plugins.differences(mine, it) } }
				for (category in mine.categories) {
					val rows = mine.ordered(category).filter { (plugin, _) -> query.isBlank() || plugin.name.contains(query.trim(), ignoreCase = true) }
					if (rows.isEmpty()) continue
					Label(category)
					Card(tight = true) {
						for ((plugin, sub) in rows) {
							val differs = others.mapNotNull { (name, diff) -> diff[plugin.id]?.let { (if (it) tr("on on %s", name) else tr("off on %s", name)) } }
							val line = when {
								plugin.missing.isNotEmpty() && plugin.wanted -> tr("Needs %s", plugin.missing.joinToString(", "))
								else -> differs.joinToString(" · ")
							}
							SwitchRow(
								plugin.name, plugin.wanted, icon = plugin.icon.takeIf { Icons.has(it) } ?: "puzzle", sub = sub, line = line,
								lineColor = if (plugin.missing.isNotEmpty() && plugin.wanted) Theme.colors.red else Theme.colors.amber,
							) { set(plugin.id, it) }
						}
					}
				}
			}
		}
	}
}
