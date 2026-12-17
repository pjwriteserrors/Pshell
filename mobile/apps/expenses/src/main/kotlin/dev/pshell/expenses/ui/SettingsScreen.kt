package dev.pshell.expenses.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import dev.pshell.expenses.App
import dev.pshell.expenses.data.Say
import dev.pshell.lib.ui.PickSheet
import dev.pshell.lib.ui.SettingRow
import dev.pshell.lib.ui.SettingsGroup
import dev.pshell.lib.ui.SettingsPage
import dev.pshell.lib.ui.tr
import kotlinx.coroutines.launch

private val levels = listOf("quiet", "normal", "important")

private fun levelName(level: String) = when (level) {
	"quiet" -> tr("Quiet")
	"important", "fullscreen" -> tr("Important")
	else -> tr("Normal")
}

/** The one settings page (cog on Overview): income, how due payments remind, where receipts come from; Language last. */
@Composable
fun SettingsScreen(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	val overview by repo.overview.collectAsState()
	val level by repo.level.collectAsState()
	val scope = rememberCoroutineScope()
	var income by remember { mutableStateOf(false) }
	var picking by remember { mutableStateOf(false) }

	SettingsPage(nav::pop) {
		SettingsGroup(label = tr("Money")) {
			SettingRow("cash_multiple", tr("Net income a month"), value = overview.income?.let(Say::euro) ?: tr("Not set"), nav = true, onClick = { income = true })
		}
		SettingsGroup(label = tr("Reminders")) {
			SettingRow("bell_outline", tr("Due payments"), value = levelName(level), nav = true, onClick = { picking = true })
		}
		SettingsGroup(label = tr("Sources")) {
			SettingRow("cart_outline", tr("Kitchen receipts"), value = "Kitchen", nav = true, onClick = { shell.openApp("dev.pshell.kitchen", "open", "shop") })
		}
	}
	if (income) AskNumber(tr("Net income a month"), overview.income, "€", { income = false }, allowEmpty = true) { value ->
		scope.launch { repo.setIncome(value) }
	}
	if (picking) PickSheet(tr("Due payments"), levels, level.takeIf { it in levels } ?: "important", ::levelName, { chosen ->
		scope.launch { repo.setLevel(chosen) }
	}, { picking = false })
}
