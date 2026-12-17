package dev.pshell.remote.ui

import dev.pshell.lib.ui.tr
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.pshell.lib.ui.BackHeader
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.EmptyState
import dev.pshell.lib.ui.KitSheet
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.ListRow
import dev.pshell.lib.ui.Sub
import dev.pshell.remote.App
import dev.pshell.remote.data.Windows
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The PC's windows by workspace (topic `windows`): focus, move, close. */
@Composable
fun WindowsScreen(app: App, nav: Nav) {
	val remote = app.remote
	val pc by remote.pc.collectAsState()
	val windowsJson by remember { remote.topic("windows") }.collectAsState(null)
	val windows = remember(windowsJson) { Windows.of(windowsJson) }
	var moving by remember { mutableStateOf<Windows.Window?>(null) }
	Body {
		BackHeader(listOfNotNull(tr("Windows"), pc?.name).joinToString(" · "), nav::pop)
		if (windows == null || windows.windows.isEmpty()) EmptyState("application_outline", tr("No windows"))
		else {
			val groups = windows.windows.groupBy { it.workspace }.toList()
				.sortedWith(compareBy({ windows.workspace(it.first)?.output }, { windows.workspace(it.first)?.idx }))
			for ((id, list) in groups) {
				val workspace = windows.workspace(id)
				Label(tr("Workspace %s", workspace?.let { it.name.ifEmpty { it.idx.toString() } } ?: "–"))
				Card(tight = true) {
					for (window in list) ListRow(
						appGlyph(window.app), window.title.ifEmpty { window.app },
						iconColor = appColor(window.app),
						subtitle = { Sub(listOfNotNull(workspace?.output, if (window.focused) tr("focused") else null).joinToString(" · ")) },
						onClick = { remote.run("windows", "focus", JsonObject(mapOf("id" to JsonPrimitive(window.id)))) },
					) {
						SmallBtn("swap_horizontal") { moving = window }
						SmallBtn("close") { remote.run("windows", "close", JsonObject(mapOf("id" to JsonPrimitive(window.id)))) }
					}
				}
			}
		}
	}
	moving?.let { window ->
		KitSheet({ moving = null }, window.title.ifEmpty { window.app }) {
			for (workspace in windows?.workspaces.orEmpty()) ListRow(
				if (workspace.id == window.workspace) "check" else "monitor", tr("Workspace %s", workspace.name.ifEmpty { workspace.idx.toString() }),
				subtitle = { Sub(workspace.output) },
				onClick = {
					remote.run("windows", "move", JsonObject(mapOf("id" to JsonPrimitive(window.id), "workspace" to JsonPrimitive(workspace.id))))
					moving = null
				},
			)
		}
	}
}
