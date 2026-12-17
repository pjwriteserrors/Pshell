package dev.pshell.words.ui

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import dev.pshell.lib.ui.PickSheet
import dev.pshell.lib.ui.SettingRow
import dev.pshell.lib.ui.SettingToggle
import dev.pshell.lib.ui.SettingsGroup
import dev.pshell.lib.ui.SettingsPage
import dev.pshell.lib.ui.tr
import dev.pshell.words.App
import dev.pshell.words.data.Languages

/** The cog's page: the text selection entries, the language to translate into, Language last. */
@Composable
fun SettingsScreen(app: App, nav: Nav) {
	val repo = app.repo
	val context = LocalContext.current
	val target by repo.target.collectAsState()
	var lookUp by remember { mutableStateOf(SelectionEntries.on(context)) }
	var pick by remember { mutableStateOf(false) }
	SettingsPage(nav::pop) {
		SettingsGroup {
			SettingToggle("cursor_text", tr("Look up from other apps"), lookUp, {
				SelectionEntries.set(context, it)
				lookUp = it
			})
			SettingRow("translate", tr("Translate into"), value = targetName(target), nav = true, onClick = { pick = true })
		}
	}
	if (pick) PickSheet(
		tr("Translate into"), Languages.all.map { it.code }, target, { targetName(it) },
		{ repo.setTarget(it); pick = false }, { pick = false },
	)
}

private fun targetName(code: String) = Languages.name(code)

/** "Look up" and "Translate" in the text selection menu of other apps (the manifest's two aliases). */
object SelectionEntries {
	private val names = listOf(".LookUp", ".Translate")

	private fun components(context: Context) = names.map { ComponentName(context.packageName, "dev.pshell.words$it") }

	fun on(context: Context): Boolean = components(context).any {
		context.packageManager.getComponentEnabledSetting(it) != PackageManager.COMPONENT_ENABLED_STATE_DISABLED
	}

	fun set(context: Context, on: Boolean) {
		val state = if (on) PackageManager.COMPONENT_ENABLED_STATE_DEFAULT else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
		for (component in components(context)) context.packageManager.setComponentEnabledSetting(component, state, PackageManager.DONT_KILL_APP)
	}
}
