package dev.pshell.skin.ui

import dev.pshell.lib.ui.tr
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.ui.BackHeader
import dev.pshell.lib.ui.KitChip
import dev.pshell.lib.ui.RoundIcon
import dev.pshell.lib.ui.Section
import dev.pshell.lib.ui.SettingRow
import dev.pshell.lib.ui.SettingToggle
import dev.pshell.lib.ui.SettingsGroup
import dev.pshell.lib.ui.SettingsPage
import dev.pshell.lib.ui.Theme
import dev.pshell.skin.App
import dev.pshell.skin.data.DAY_NAMES
import dev.pshell.skin.data.Inci
import dev.pshell.skin.data.Slot

/** The one settings page (the cog on Today): times, shower, routine, Language last. */
@Composable
fun SettingsScreen(app: App, shell: Shell, nav: Nav) {
	val repo = app.repo
	val s by repo.settings.collectAsState()
	val sport by repo.sport.collectAsState()
	val status by app.core.status.collectAsState()
	repo.days.collectAsState().value
	var picker by remember { mutableStateOf<Slot?>(null) }
	val c = Theme.colors
	SettingsPage(nav::pop) {
		if (status == CoreConnection.Status.Missing) SettingsGroup {
			SettingRow("link_variant", tr("netcore"), value = tr("netcore is missing"), warn = true, nav = true, onClick = shell::openCore)
		}
		SettingsGroup(label = tr("Times")) {
			for (slot in listOf(Slot.Am, Slot.Pm)) SettingRow(slot.icon, slot.label, value = s.time(slot), nav = true, onClick = { picker = slot })
			if (s.askShower) SettingRow(Slot.Sh.icon, tr("Ask at"), value = s.time(Slot.Sh), nav = true, onClick = { picker = Slot.Sh })
		}
		SettingsGroup(label = tr("Shower")) {
			SettingToggle("shower_head", tr("Ask about shower"), s.askShower, { repo.saveSettings(s.copy(askShower = it)) })
			SettingToggle("calendar_month", tr("Plan shower days"), s.plan, { repo.saveSettings(s.copy(plan = it)) })
			if (s.plan) {
				val plan = repo.showerPlan()
				SettingRow("counter", tr("Per week")) {
					RoundIcon("minus", size = 34.dp) { repo.saveSettings(s.copy(per = ((if (s.per == 0) plan?.per ?: 3 else s.per) - 1).coerceIn(1, 7))) }
					Text("${plan?.per ?: s.per}", Modifier.width(28.dp), color = c.fg, style = Theme.text(16f, 700), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
					RoundIcon("plus", size = 34.dp) { repo.saveSettings(s.copy(per = ((if (s.per == 0) plan?.per ?: 3 else s.per) + 1).coerceIn(1, 7))) }
				}
				SettingToggle("auto_fix", tr("Auto"), s.per == 0, { repo.saveSettings(s.copy(per = if (it) 0 else plan?.per ?: 3)) })
			}
		}
		SettingsGroup(label = tr("Routine")) {
			SettingToggle("bell_outline", tr("Routine reminders"), s.remind, { repo.saveSettings(s.copy(remind = it)) })
			SettingToggle(
				"dumbbell", tr("Training days from Health"), s.sportFromHealth, { repo.saveSettings(s.copy(sportFromHealth = it)) },
				sub = if (s.sportFromHealth) sport.sorted().joinToString(" · ") { DAY_NAMES[it] }.ifEmpty { tr("no training plan") } else null,
			)
			SettingRow("face_woman_shimmer_outline", tr("My skin"), nav = true, onClick = { nav.push(Page.MySkin) })
		}
	}
	picker?.let { slot ->
		TimePickerDialog(s.time(slot), { picker = null }) { t ->
			picker = null
			repo.saveSettings(s.copy(times = s.times + (slot to t)))
		}
	}
}

/** My skin: type, concerns, what to avoid (a row of Settings). */
@Composable
fun MySkinScreen(app: App, nav: Nav) {
	val repo = app.repo
	val profile by repo.profile.collectAsState()
	var avoidText by remember { mutableStateOf("") }
	Body(bottom = 30.dp) {
		BackHeader(tr("My skin"), nav::pop)
		Flow { for (t in Inci.TYPES) KitChip(tr(t), on = profile.type == t) { repo.saveProfile(profile.copy(type = if (profile.type == t) "" else t)) } }
		Section(tr("Concerns"))
		Flow {
			for (t in Inci.CONCERNS) KitChip(tr(t), on = t in profile.concerns) {
				repo.saveProfile(profile.copy(concerns = if (t in profile.concerns) profile.concerns - t else profile.concerns + t))
			}
		}
		Section(tr("Avoid"))
		if (profile.avoid.isEmpty()) Small("–")
		Flow { for (a in profile.avoid) KitChip(tr(a), icon = "cancel") { nav.sheet = Sheet.Ing(a) } }
		Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Box(Modifier.weight(1f)) { Input(avoidText, { avoidText = it }, tr("Ingredient or Fragrance, Alcohol, Essential oils")) }
			RoundIcon("plus") {
				val v = avoidText.trim()
				if (v.isNotEmpty()) {
					val name = Inci.FAMILIES.firstOrNull { it.equals(v, true) } ?: Inci.canonical(v)
					if (profile.avoid.none { it.equals(name, true) }) repo.saveProfile(profile.copy(avoid = profile.avoid + name))
					avoidText = ""
				}
			}
		}
		SettingsGroup(Modifier.padding(top = 10.dp)) {
			SettingToggle("baby_face_outline", tr("Pregnant or breastfeeding"), profile.preg, { repo.saveProfile(profile.copy(preg = it)) })
		}
	}
}
