package dev.pshell.mind.ui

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
	0 -> "Immediately"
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
	Box(Modifier.fillMaxSize()) {
		Body {
			SubHead("Settings", onBack = { nav.pop() })
			Label("Privacy")
			Card(tight = true) {
				ListRow("fingerprint", "App lock", subtitle = { Sub("Fingerprint or PIN") }, padding = ROW)
				ListRow("lock_outline", "Lock after", subtitle = { Sub(lockLabel(lockAfter)) }, padding = ROW, onClick = {
					val next = listOf(0, 30, 300).let { it[(it.indexOf(lockAfter) + 1) % it.size] }
					repo.lockAfter = next
					lockAfter = next
				})
				ListRow("key_outline", "Recovery key", padding = ROW, onClick = {
					shell.authenticate("Recovery key") { ok -> if (ok) words = repo.recoveryWords() }
				}) { Chevron() }
			}
			Label("Check-ins")
			Card(tight = true) {
				androidx.compose.runtime.key(tick) {
					for (slot in Slot.entries) {
						val time = repo.reminder(slot)
						val on = repo.reminderOn(slot)
						ListRow(if (slot == Slot.Morning) "weather_sunny" else "weather_night", slot.name, subtitle = { Sub(time) }, padding = ROW, onClick = {
							val t = runCatching { LocalTime.parse(time) }.getOrDefault(LocalTime.of(8, 30))
							TimePickerDialog(context, { _, h, m ->
								repo.setReminder(slot, "%02d:%02d".format(h, m), on)
								Reminders.schedule(context)
								tick += 1
							}, t.hour, t.minute, true).show()
						}) {
							Switch(on) {
								repo.setReminder(slot, time, it)
								Reminders.schedule(context)
								tick += 1
							}
						}
					}
				}
			}
			Label("Insights")
			Card(tight = true) {
				val reading = listOf("watch" to "Watch", "health" to "Health", "calendar" to "Calendar").filter { (k, _) -> k !in prefs.off }.joinToString(", ") { it.second }
				ListRow("swap_horizontal", "Sources", subtitle = { Sub(reading.ifEmpty { "Off" }) }, padding = ROW, onClick = { nav.push(Page.Sources) }) { Chevron() }
			}
			Label("Data")
			Card(tight = true) {
				ListRow("download", "Export", padding = ROW, onClick = {
					scope.launch { repo.say(repo.export()?.let { "Saved to Downloads · $it" } ?: "Could not save") }
				})
				ListRow("trash_can_outline", "Delete everything", iconColor = Theme.colors.red, padding = ROW, onClick = { deleting = true })
			}
		}
		words?.let { list ->
			Sheet({ words = null }) {
				SheetHead("key_outline", "Recovery key", null)
				WordGrid(list, Modifier.padding(top = 20.dp, bottom = 22.dp))
				Btn("Done", { words = null }, Modifier.fillMaxWidth(), height = 52.dp, size = 15f)
			}
		}
		if (deleting) Sheet({ deleting = false }) {
			val checkIns = entries.count { it is dev.pshell.mind.data.CheckIn }
			SheetHead("trash_can_outline", "Delete everything?", "$checkIns check-ins · ${entries.size - checkIns} entries · all devices", red = true)
			Row(Modifier.padding(top = 22.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
				Btn("Cancel", { deleting = false }, Modifier.weight(1f), primary = false, height = 52.dp, size = 15f)
				Row(
					Modifier.weight(1f).height(52.dp).clip(RoundedCornerShape(999.dp)).background(Theme.colors.red).clickable {
						shell.authenticate("Delete everything") { ok ->
							if (ok) scope.launch {
								deleting = false
								nav.pages.clear()
								repo.deleteEverything()
								repo.say("Deleted")
							}
						}
					},
					verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
				) {
					Glyph("fingerprint", 18f, androidx.compose.ui.graphics.Color(0xFF1D0808))
					Text("Delete", color = androidx.compose.ui.graphics.Color(0xFF1D0808), style = Theme.text(15f, 600))
				}
			}
		}
	}
}

@Composable
private fun SheetHead(icon: String, title: String, meta: String?, red: Boolean = false) {
	Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
		Box(Modifier.size(52.dp).clip(RoundedCornerShape(18.dp)).background(Theme.colors.surface2), contentAlignment = Alignment.Center) {
			Glyph(icon, 26f, if (red) Theme.colors.red else Theme.colors.fg)
		}
		Column {
			Text(title, color = Theme.colors.fg, style = Theme.text(20f, 700))
			if (meta != null) Text(meta, Modifier.padding(top = 3.dp), color = Theme.colors.muted, style = Theme.text(12.5f))
		}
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
		SubHead("Sources", onBack = { nav.pop() })
		Label("Read")
		for ((source, items) in SOURCES) {
			val (key, name, icon) = source
			val on = key !in prefs.off
			Card {
				Row(Modifier.padding(bottom = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
					Glyph(icon, 19f, Theme.colors.muted)
					Text(name, Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(15f, 600))
					Switch(on) { set(prefs.copy(off = if (it) prefs.off - key else prefs.off + key)) }
				}
				FlowRow(Modifier.then(if (on) Modifier else Modifier.padding(0.dp)), horizontalArrangement = Arrangement.spacedBy(7.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
					for ((item, label) in items) {
						val full = "$key.$item"
						Pick(label, on && full !in prefs.off) {
							if (on) set(prefs.copy(off = if (full in prefs.off) prefs.off - full else prefs.off + full))
						}
					}
				}
			}
		}
		Label("Share")
		Card(tight = true) {
			ListRow("emoticon_outline", "Mood to Health", padding = ROW) {
				Switch(prefs.shareMood) { set(prefs.copy(shareMood = it)) }
			}
		}
	}
}
