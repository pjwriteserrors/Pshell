package dev.pshell.mind.ui

import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.trn
import dev.pshell.lib.ui.ConfirmSheet
import dev.pshell.lib.ui.KitSheet
import dev.pshell.lib.ui.SettingRow
import dev.pshell.lib.ui.SettingToggle
import dev.pshell.lib.ui.SettingsGroup
import dev.pshell.lib.ui.SettingsPage
import android.app.TimePickerDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Chevron
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.ListRow
import dev.pshell.lib.ui.Sub
import dev.pshell.lib.ui.Theme
import dev.pshell.lib.ui.WordGrid
import dev.pshell.mind.App
import dev.pshell.mind.data.MindPrefs
import dev.pshell.mind.data.Slot
import dev.pshell.mind.widget.Reminders
import kotlinx.coroutines.launch
import java.time.LocalTime

private val ROW = PaddingValues(horizontal = 10.dp, vertical = 9.dp)

private fun lockLabel(seconds: Int) = when (seconds) {
	0 -> tr("Immediately")
	in 1..59 -> "$seconds s"
	else -> "${seconds / 60} min"
}

@Composable
fun SettingsScreen(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	val context = LocalContext.current
	val scope = rememberCoroutineScope()
	var lockAfter by remember { mutableIntStateOf(repo.lockAfter) }
	var tick by remember { mutableIntStateOf(0) }
	var words by remember { mutableStateOf<List<String>?>(null) }
	var deleting by remember { mutableStateOf(false) }
	val entries by repo.entries.collectAsState()
	val prefs by repo.mindPrefs.collectAsState()
	SettingsPage(nav::pop) {
		SettingsGroup(label = tr("Privacy")) {
			SettingRow("fingerprint", tr("App lock"), value = tr("Fingerprint or PIN"))
			SettingRow("lock_outline", tr("Lock after"), value = lockLabel(lockAfter), onClick = {
				val next = listOf(0, 30, 300).let { it[(it.indexOf(lockAfter) + 1) % it.size] }
				repo.lockAfter = next
				lockAfter = next
			})
			SettingRow("key_outline", tr("Recovery key"), nav = true, onClick = {
				shell.authenticate(tr("Recovery key")) { ok -> if (ok) words = repo.recoveryWords() }
			})
		}
		SettingsGroup(label = tr("Check-ins")) {
			androidx.compose.runtime.key(tick) {
				for (slot in Slot.entries) {
					val time = repo.reminder(slot)
					val on = repo.reminderOn(slot)
					SettingRow(if (slot == Slot.Morning) "weather_sunny" else "weather_night", slotLabel(slot), value = time, onClick = {
						val t = runCatching { LocalTime.parse(time) }.getOrDefault(LocalTime.of(8, 30))
						TimePickerDialog(context, { _, h, m ->
							repo.setReminder(slot, "%02d:%02d".format(h, m), on)
							Reminders.schedule(context)
							tick += 1
						}, t.hour, t.minute, true).show()
					}) {
						dev.pshell.lib.ui.KitToggle(on, {
							repo.setReminder(slot, time, it)
							Reminders.schedule(context)
							tick += 1
						})
					}
				}
			}
		}
		SettingsGroup(label = tr("Data")) {
			val reading = listOf("watch" to tr("Watch"), "health" to tr("Health"), "calendar" to tr("Calendar")).filter { (k, _) -> k !in prefs.off }.joinToString(", ") { it.second }
			SettingRow("link_variant", tr("Sources"), value = reading.ifEmpty { tr("Off") }, nav = true, onClick = { nav.push(Page.Sources) })
			SettingToggle("heart_pulse", tr("Mood to Health"), prefs.shareMood, { repo.savePrefs(prefs.copy(shareMood = it)) })
			SettingRow("download", tr("Export"), onClick = {
				scope.launch { repo.say(repo.export()?.let { tr("Saved to Downloads · %s", it) } ?: tr("Could not save")) }
			})
			SettingRow("trash_can_outline", tr("Delete everything"), danger = true, onClick = { deleting = true })
		}
	}
	words?.let { list ->
		KitSheet({ words = null }, tr("Recovery key")) {
			WordGrid(list, Modifier.padding(top = 8.dp, bottom = 22.dp))
			Btn(tr("Done"), { words = null }, Modifier.fillMaxWidth(), height = 52.dp, size = 15f)
		}
	}
	if (deleting) ConfirmSheet(tr("Delete everything?"), tr("Delete"), onConfirm = {
		shell.authenticate(tr("Delete everything")) { ok ->
			if (ok) scope.launch {
				deleting = false
				nav.pages.clear()
				repo.deleteEverything()
				repo.say(tr("Deleted"))
			}
		}
	}, onDismiss = { deleting = false }) {
		val checkIns = entries.count { it is dev.pshell.mind.data.CheckIn }
		Text(tr("%1\$s · %2\$s · all devices", trn(checkIns, "%d check-in", "%d check-ins"), trn(entries.size - checkIns, "%d entry", "%d entries")), color = Theme.colors.muted, style = Theme.text(13.5f))
	}
}

private val SOURCES = listOf(
	Triple("watch", "Watch", "heart_pulse") to listOf("sleep" to "Sleep", "hrv" to "HRV", "stress" to "Stress", "steps" to "Steps"),
	Triple("health", "Health", "dumbbell") to listOf("headaches" to "Headaches", "screen" to "Screen time", "training" to "Training", "food" to "Food"),
	Triple("calendar", "Calendar", "calendar") to listOf("events" to "Events per day"),
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SourcesScreen(app: App, nav: Nav) {
	val prefs by app.repo.mindPrefs.collectAsState()
	fun set(next: MindPrefs) = app.repo.savePrefs(next)
	Body {
		dev.pshell.lib.ui.BackHeader(tr("Sources"), nav::pop)
		Label(tr("Read"))
		for ((source, items) in SOURCES) {
			val (key, name, icon) = source
			val on = key !in prefs.off
			Card {
				Row(Modifier.padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
					Glyph(icon, 19f, Theme.colors.muted)
					Text(tr(name), Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(15f, 600))
					Switch(on) { set(prefs.copy(off = if (it) prefs.off - key else prefs.off + key)) }
				}
				FlowRow(Modifier.then(if (on) Modifier else Modifier.padding(0.dp)), horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
					for ((item, label) in items) {
						val full = "$key.$item"
						Pick(tr(label), on && full !in prefs.off) {
							if (on) set(prefs.copy(off = if (full in prefs.off) prefs.off - full else prefs.off + full))
						}
					}
				}
			}
		}
	}
}
