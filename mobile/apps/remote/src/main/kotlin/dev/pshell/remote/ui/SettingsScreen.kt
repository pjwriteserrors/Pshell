package dev.pshell.remote.ui

import dev.pshell.lib.ui.tr
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.pshell.lib.ui.SettingToggle
import dev.pshell.lib.ui.SettingsGroup
import dev.pshell.lib.ui.SettingsPage
import dev.pshell.remote.App

/** The cog of the PC tab: what the app keeps on the phone; Language last (SettingsPage). */
@Composable
fun SettingsScreen(app: App, nav: Nav) {
	val prefs = app.remote.prefs
	var preview by remember { mutableStateOf(prefs.getBoolean("preview-on", true)) }
	SettingsPage(nav::pop) {
		SettingsGroup(label = tr("Trackpad")) {
			SettingToggle("monitor_eye", tr("Screen preview"), preview, {
				preview = it
				prefs.edit().putBoolean("preview-on", it).apply()
			})
		}
	}
}
