package dev.pshell.work.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import dev.pshell.lib.ui.SettingRow
import dev.pshell.lib.ui.SettingToggle
import dev.pshell.lib.ui.SettingsGroup
import dev.pshell.lib.ui.SettingsPage
import dev.pshell.lib.ui.tr
import dev.pshell.work.App

/** The cog of Track: Teamwork, focus, screen time; Language last (SettingsPage). */
@Composable
fun SettingsScreen(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	val problem by repo.teamworkProblem.collectAsState()
	var checked by remember { mutableStateOf(false) }
	LaunchedEffect(Unit) {
		repo.checkTeamwork()
		checked = true
	}
	var dnd by remember { mutableStateOf(repo.prefs.getBoolean("focus-dnd", true)) }
	var rest by remember { mutableStateOf(repo.prefs.getInt("focus-break", 5)) }
	val usage = remember { repo.usageAllowed() }
	SettingsPage(nav::pop) {
		SettingsGroup(label = tr("Teamwork")) {
			SettingRow("account_circle_outline", tr("Access"), value = if (problem != null) problem else if (checked) tr("Connected") else "", warn = problem != null,
				onClick = { repo.launch { repo.checkTeamwork() } })
		}
		SettingsGroup(label = tr("Focus")) {
			SettingRow("eye_outline", tr("Break after"), value = tr("%d min", rest), nav = true, onClick = {
				rest = when (rest) { 5 -> 10; 10 -> 15; else -> 5 }
				repo.prefs.edit().putInt("focus-break", rest).apply()
			})
			SettingToggle("bell_sleep_outline", tr("Do not disturb · PC and phone"), dnd, { on ->
				if (on && !repo.canQuiet()) shell.askQuiet()
				dnd = on
				repo.launch { repo.focusDnd(on) }
			})
		}
		SettingsGroup(label = tr("Days")) {
			SettingRow("monitor_screenshot", tr("Phone screen time"), value = if (usage) tr("Allowed") else tr("Not allowed"), warn = !usage, nav = !usage,
				onClick = if (usage) null else shell::askUsage)
		}
	}
}
