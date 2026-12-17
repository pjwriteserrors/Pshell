package dev.pshell.core.ui

import dev.pshell.lib.ui.*
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.pshell.core.App
import dev.pshell.lib.core.Addresses
import kotlinx.coroutines.launch

/** netcore's one settings page (Home's cog): the app store, widgets, the account, Language last. */
@Composable
fun NetcoreSettings(app: App, onBack: () -> Unit) {
	val store = app.appStore
	val scope = rememberCoroutineScope()
	val base by app.core.base.collectAsState()
	val vpn by app.core.vpn.collectAsState()
	var auto by remember { mutableStateOf(store.auto) }
	var wifi by remember { mutableStateOf(store.wifiOnly) }
	var notify by remember { mutableStateOf(store.notifyAfter) }
	var alpha by remember { mutableStateOf(app.widgetAlpha) }
	var server by remember { mutableStateOf(false) }
	var signOut by remember { mutableStateOf(false) }

	SettingsPage(onBack, language = false, modifier = Modifier.padding(bottom = 0.dp)) {
		SettingsGroup(label = tr("App store")) {
			SettingToggle("update", tr("Auto-update"), auto, { auto = it; store.auto = it })
			SettingToggle("wifi", tr("Only on Wi‑Fi"), wifi, { wifi = it; store.wifiOnly = it })
			SettingToggle("bell_outline", tr("Notify after updates"), notify, { notify = it; store.notifyAfter = it })
		}
		SettingsGroup(label = tr("Widgets")) {
			Column(Modifier.fillMaxWidth().background(Theme.colors.surface).padding(horizontal = 14.dp, vertical = 10.dp)) {
				Row(verticalAlignment = Alignment.CenterVertically) {
					Text(tr("Background"), Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(15f, 620))
					Text("${(alpha * 100).toInt()} %", color = Theme.colors.muted, style = Theme.text(13.5f))
				}
				Slider(
					alpha, { alpha = it }, onValueChangeFinished = { app.widgetAlpha = alpha }, valueRange = 0f..1f, steps = 9,
					colors = SliderDefaults.colors(thumbColor = Theme.colors.primary, activeTrackColor = Theme.colors.primary, inactiveTrackColor = Theme.colors.surface3),
				)
			}
		}
		SettingsGroup(label = tr("Account")) {
			val where = when (Addresses.where(base, vpn)) {
				Addresses.Where.Home -> if (Lang.de) "Zuhause" else "Home"
				Addresses.Where.Vpn -> "VPN"
				else -> base?.removePrefix("http://")?.removePrefix("https://").orEmpty()
			}
			SettingRow("server_network", tr("Server"), value = where, nav = true, onClick = { server = true })
			SettingRow("logout", tr("Sign out"), danger = true, onClick = { signOut = true })
		}
		SettingsGroup { LanguageRow(follow = false) { app.language = it } }
	}

	if (server) {
		val searching by app.core.searching.collectAsState()
		var address by remember { mutableStateOf(base ?: app.core.fixedAddress ?: Addresses.HOME) }
		KitSheet({ server = false }, tr("Server")) {
			Field(address, { address = it }, Addresses.HOME, keyboard = KeyboardType.Uri)
			Btn(tr("Connect"), {
				app.core.useAddress(Addresses.normalize(address))
				scope.launch { app.core.find() }
				server = false
			}, Modifier.fillMaxWidth().padding(top = 16.dp), enabled = !searching && address.isNotBlank())
			Btn(tr("Search again"), {
				app.core.useAddress(null)
				scope.launch { app.core.find() }
				server = false
			}, Modifier.fillMaxWidth().padding(top = 10.dp), primary = false, enabled = !searching)
		}
	}
	if (signOut) ConfirmSheet(tr("Sign out?"), tr("Sign out"), onConfirm = {
		signOut = false
		scope.launch { app.core.logout() }
	}, onDismiss = { signOut = false })
}
