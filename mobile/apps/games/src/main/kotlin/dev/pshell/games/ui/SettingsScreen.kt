package dev.pshell.games.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.pshell.games.App
import dev.pshell.lib.ui.PickSheet
import dev.pshell.lib.ui.SettingRow
import dev.pshell.lib.ui.SettingToggle
import dev.pshell.lib.ui.SettingsGroup
import dev.pshell.lib.ui.SettingsPage
import dev.pshell.lib.ui.tr

/** The cog: the default PC, the deal notifications; Language last (SettingsPage). */
@Composable
fun SettingsScreen(app: App, nav: Nav) {
	val repo = app.repo
	val pcs by repo.pcs.collectAsState()
	val pc by repo.pc.collectAsState()
	var picking by remember { mutableStateOf(false) }
	var free by remember { mutableStateOf(repo.prefs.getBoolean("tell-free", true)) }
	var sale by remember { mutableStateOf(repo.prefs.getBoolean("tell-sale", true)) }
	SettingsPage(nav::pop) {
		SettingsGroup {
			SettingRow(pcIcon(pc?.kind.orEmpty()), tr("Default PC"), value = pc?.name ?: "–", nav = pcs.size > 1, enabled = pcs.size > 1, onClick = { picking = true })
			SettingToggle("gift_outline", tr("Free games"), free, {
				free = it
				repo.prefs.edit().putBoolean("tell-free", it).apply()
			})
			SettingToggle("tag_outline", tr("Wishlist discounts"), sale, {
				sale = it
				repo.prefs.edit().putBoolean("tell-sale", it).apply()
			})
		}
	}
	if (picking) PickSheet(tr("Default PC"), pcs.map { it.name }, pc?.name, { it }, repo::choose) { picking = false }
}
