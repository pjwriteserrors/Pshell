package dev.pshell.calendar.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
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
import dev.pshell.calendar.App
import dev.pshell.calendar.data.ContactForm
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.ConfirmSheet
import dev.pshell.lib.ui.Field
import dev.pshell.lib.ui.KitSheet
import dev.pshell.lib.ui.SettingRow
import dev.pshell.lib.ui.SettingToggle
import dev.pshell.lib.ui.SettingsGroup
import dev.pshell.lib.ui.SettingsPage
import dev.pshell.lib.ui.Theme
import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.trn
import kotlinx.coroutines.launch

/** The one settings page (cog on Today): accounts, weather place, which apps' reminders show; Language last. */
@Composable
fun SettingsScreen(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	val needPassword by repo.needPassword.collectAsState()
	val phone by repo.phoneCalendar.collectAsState()
	val phoneContacts by repo.phoneContacts.collectAsState()
	val hidden by repo.hidden.collectAsState()
	val weather by repo.weather.collectAsState()
	val scope = rememberCoroutineScope()
	var baikal by remember { mutableStateOf(false) }
	var placing by remember { mutableStateOf(false) }
	var moving by remember { mutableStateOf<List<ContactForm>?>(null) }

	SettingsPage(nav::pop) {
		SettingsGroup(label = tr("Accounts")) {
			SettingRow(
				"calendar_month", "Baikal", value = if (needPassword) tr("Password") else null, warn = needPassword, nav = needPassword,
				onClick = if (needPassword) ({ baikal = true }) else null,
			)
			SettingToggle("calendar_sync_outline", tr("Show in phone calendar"), phone, { on ->
				if (!on) repo.setPhoneCalendar(false) else shell.calendarAccess { granted -> if (granted) repo.setPhoneCalendar(true) }
			})
			SettingToggle("account_multiple_outline", tr("Sync contacts to phone"), phoneContacts, { on ->
				if (!on) repo.setPhoneContacts(false) else shell.contactsAccess { granted -> if (granted) repo.setPhoneContacts(true) }
			})
			SettingRow("account_arrow_right_outline", tr("Move phone contacts to Baikal"), onClick = {
				shell.contactsAccess { granted -> if (granted) scope.launch { moving = repo.phoneOnly() } }
			})
		}
		SettingsGroup(label = tr("Weather")) {
			SettingRow("map_marker_outline", tr("Location"), value = weather?.place?.name ?: repo.place()?.name, nav = true, onClick = { placing = true })
		}
		SettingsGroup(label = tr("Reminders from")) {
			for (source in Reminders.sources) {
				val from = Reminders.app(source) ?: continue
				SettingToggle(from.icon, from.label, Reminders.key(source) !in hidden, { repo.toggle(Reminders.key(source)) })
			}
		}
	}

	if (baikal) {
		var password by remember { mutableStateOf("") }
		val save = {
			scope.launch { if (repo.givePassword(password)) baikal = false }
			Unit
		}
		KitSheet({ baikal = false }, "Baikal") {
			Field(password, { password = it }, tr("Password"), password = true, keyboard = KeyboardType.Password, onDone = save)
			Btn(tr("Save"), save, Modifier.fillMaxWidth().padding(top = 16.dp), enabled = password.isNotEmpty())
		}
	}
	if (placing) KitSheet({ placing = false }, tr("Location")) { PlaceForm(app, shell) { placing = false } }
	moving?.let { forms ->
		if (forms.isEmpty()) KitSheet({ moving = null }, tr("Move phone contacts to Baikal")) {
			Text(tr("Nothing to move"), color = Theme.colors.muted, style = Theme.text(13.5f))
		} else ConfirmSheet(trn(forms.size, "Move %d phone contact to Baikal?", "Move %d phone contacts to Baikal?"), tr("Move"), onConfirm = {
			moving = null
			scope.launch {
				val done = repo.moveToBaikal(forms)
				if (done > 0) repo.message.value = tr("%d moved to Baikal", done)
			}
		}, onDismiss = { moving = null })
	}
}
