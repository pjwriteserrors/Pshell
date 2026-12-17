package dev.pshell.files.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.pshell.files.App
import dev.pshell.files.data.Entry
import dev.pshell.files.data.Format
import dev.pshell.files.data.Repo
import dev.pshell.lib.ui.BackHeader
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.EmptyState
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.PickSheet
import dev.pshell.lib.ui.SettingRow
import dev.pshell.lib.ui.SettingsGroup
import dev.pshell.lib.ui.SettingsPage
import dev.pshell.lib.ui.Theme
import dev.pshell.lib.ui.tr

/** Settings: the PC whose downloads and torrents Transfers shows, then the language. */
@Composable
fun SettingsScreen(app: App, nav: Nav) {
	val repo = app.repo
	val pcs by app.core.pcs.collectAsState()
	val transferPc by repo.transferPc.collectAsState()
	var picking by remember { mutableStateOf(false) }
	SettingsPage(nav::pop) {
		if (pcs.isNotEmpty()) SettingsGroup(label = tr("Transfers")) {
			SettingRow("magnet", tr("Torrents on"), value = Repo.choose(transferPc, pcs)?.name.orEmpty(), nav = true, onClick = { picking = true })
		}
	}
	if (picking) PickSheet(tr("Torrents on"), pcs, Repo.choose(transferPc, pcs), { it.name }, { repo.selectTransfers(it.id); picking = false }) { picking = false }
}

/** NAS files kept on the phone. */
@Composable
fun OfflineScreen(app: App, nav: Nav) {
	val pinned by app.repo.offline.pinned.collectAsState()
	Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
		BackHeader(tr("Offline"), nav::pop)
		if (pinned.isEmpty()) EmptyState("arrow_collapse_down", tr("No files"))
		else Card(tight = true) {
			for (pin in pinned.values.sortedBy { it.path.substringAfterLast('/').lowercase() }) {
				val entry = Entry(pin.path.substringAfterLast('/'), pin.path, false, pin.size, pin.mtime * 1000)
				EntryRow(app, Repo.NAS, entry, "${Format.size(pin.size)} · ${pin.path.substringBeforeLast('/').ifEmpty { "/" }}") { open(nav, Repo.NAS, entry) }
			}
		}
	}
}
