package dev.pshell.smarthome.ui

import dev.pshell.lib.ui.tr
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.pshell.lib.ui.SettingRow
import dev.pshell.lib.ui.SettingToggle
import dev.pshell.lib.ui.SettingsGroup
import dev.pshell.lib.ui.SettingsPage
import dev.pshell.smarthome.App
import dev.pshell.smarthome.widget.Notify

/** The cog on Home: the tariff, Home Assistant, adding a device, notifications; Language last (the kit). */
@Composable
fun SettingsScreen(app: App, nav: Nav) {
	val home by app.repo.home.collectAsState()
	val p = home.provider
	var provider by remember { mutableStateOf(false) }
	var adding by remember { mutableStateOf(false) }
	var washer by remember { mutableStateOf(Notify.enabled(app, Notify.WASHER)) }
	var vacuum by remember { mutableStateOf(Notify.enabled(app, Notify.VACUUM)) }
	SettingsPage(nav::pop) {
		SettingsGroup(label = tr("Electricity")) {
			SettingRow("cash", tr("Monthly payment"), value = p.monthly?.let { "%.0f €".format(it) } ?: tr("Not set"), warn = p.monthly == null, nav = true, onClick = { provider = true })
			SettingRow("lightning_bolt_outline", tr("Price"), value = p.price?.let { "%.1f ct/kWh".format(it) } ?: tr("Not set"), warn = p.price == null, nav = true, onClick = { provider = true })
		}
		SettingsGroup(label = tr("Devices")) {
			SettingRow("home_assistant", tr("Home Assistant"), value = if (home.haConnected) tr("Connected") else tr("Not connected"))
			SettingRow("plus", tr("Add device"), nav = true, onClick = { adding = true })
		}
		SettingsGroup(label = tr("Notifications")) {
			SettingToggle("washing_machine", tr("Washer done"), washer, { washer = it; Notify.enable(app, Notify.WASHER, it) })
			SettingToggle("robot_vacuum", tr("Vacuum notices"), vacuum, { vacuum = it; Notify.enable(app, Notify.VACUUM, it) })
		}
	}
	if (provider) TariffSheet(app, home.provider) { provider = false }
	if (adding) AddDeviceSheet(app, null) { adding = false }
}
