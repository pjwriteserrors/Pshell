package dev.pshell.printer.ui

import dev.pshell.lib.ui.tr
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.KitSheet
import dev.pshell.lib.ui.PickSheet
import dev.pshell.lib.ui.SettingRow
import dev.pshell.lib.ui.SettingToggle
import dev.pshell.lib.ui.SettingsGroup
import dev.pshell.lib.ui.SettingsPage
import dev.pshell.printer.App
import dev.pshell.printer.data.Filament
import dev.pshell.printer.data.printer
import dev.pshell.printer.data.setFilamentSettings
import dev.pshell.printer.widget.Notify
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** a number of Filament's settings being edited */
private data class Value(val key: String, val title: String, val unit: String, val value: Double)

@Composable
fun SettingsScreen(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	val scope = rememberCoroutineScope()
	val flow = remember { repo.printer() }
	val printer by flow.collectAsState(null)
	val filament by repo.filament.collectAsState()
	val plugs by repo.plugFlow.collectAsState()
	val price by repo.price.collectAsState()
	val s = filament?.settings
	val plug = repo.plug(plugs, s)
	var editing by remember { mutableStateOf<Value?>(null) }
	var pickPlug by remember { mutableStateOf(false) }
	var done by remember { mutableStateOf(Notify.enabled(app, Notify.DONE)) }
	var swap by remember { mutableStateOf(Notify.enabled(app, Notify.SWAP)) }
	fun n(value: Double) = if (value % 1.0 == 0.0) value.roundToInt().toString() else value.toString()

	SettingsPage(nav::pop) {
		val p = printer
		SettingsGroup(label = tr("Printer")) {
			SettingRow(
				"printer_3d", tr("Printer"), value = when {
					p == null || !p.configured -> tr("Not set up")
					!p.online -> tr("Offline")
					else -> p.name.ifEmpty { tr("Online") }
				}, warn = p != null && !p.configured,
			)
		}
		if (s != null) SettingsGroup(label = tr("Filament")) {
			SettingRow("alert_outline", tr("Low below"), value = "${n(s.low)} g", nav = true, onClick = { editing = Value("low", tr("Low below"), "g", s.low) })
			SettingRow("swap_horizontal", tr("Swap buffer"), value = "${n(s.buffer)} g", nav = true, onClick = { editing = Value("buffer", tr("Swap buffer"), "g", s.buffer) })
			SettingRow("bell_outline", tr("Warn before a swap"), value = "${n(s.warn)} min", nav = true, onClick = { editing = Value("warn", tr("Warn before a swap"), "min", s.warn) })
			SettingRow("fan", tr("Dry again after"), value = tr("%d days", s.dryDays), nav = true, onClick = { editing = Value("dryDays", tr("Dry again after"), tr("days"), s.dryDays.toDouble()) })
		}
		if (s != null) SettingsGroup(label = tr("Power")) {
			SettingRow("power_socket_eu", tr("Plug"), value = plug?.name ?: tr("Not set"), warn = plug == null, nav = true, onClick = { pickPlug = true })
			SettingRow("cash", tr("Price"), value = price?.let { "%.1f ct/kWh".format(it) } ?: "${n(s.kwh * 100)} ct/kWh", nav = true, onClick = { shell.openSmartHome(null, settings = true) })
		}
		SettingsGroup(label = tr("Notifications")) {
			SettingToggle("check", tr("Print done"), done, { done = it; Notify.enable(app, Notify.DONE, it) })
			SettingToggle("swap_horizontal", tr("Swap ahead"), swap, { swap = it; Notify.enable(app, Notify.SWAP, it) })
		}
	}

	editing?.let { v ->
		var text by remember(v) { mutableStateOf(n(v.value)) }
		KitSheet({ editing = null }, v.title) {
			Field(text, { text = it }, v.unit, keyboard = KeyboardType.Decimal)
			Btn(tr("Save"), {
				val number = Filament.number(text) ?: return@Btn
				editing = null
				scope.launch { repo.setFilamentSettings(v.key to (if (v.key == "dryDays") number.roundToInt() else number)) }
			}, Modifier.fillMaxWidth().padding(top = 16.dp), enabled = Filament.number(text) != null)
		}
	}
	if (pickPlug) PickSheet(tr("Plug"), listOf<dev.pshell.printer.data.PrinterPlug?>(null) + plugs, plug, { it?.name ?: tr("None") }, { picked ->
		pickPlug = false
		scope.launch { repo.setFilamentSettings("plug" to (picked?.id ?: "")) }
	}) { pickPlug = false }
}
