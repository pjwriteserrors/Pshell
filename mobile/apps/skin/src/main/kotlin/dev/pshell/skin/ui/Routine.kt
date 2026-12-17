package dev.pshell.skin.ui

import dev.pshell.lib.ui.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.RoundIcon
import dev.pshell.lib.ui.Section
import dev.pshell.lib.ui.Segmented
import dev.pshell.lib.ui.Theme
import dev.pshell.skin.App
import dev.pshell.skin.data.DAY_LETTERS
import dev.pshell.skin.data.DAY_NAMES
import dev.pshell.skin.data.Planner
import dev.pshell.skin.data.Slot
import dev.pshell.skin.data.Status

private val ROUTINE_SLOTS = listOf(Slot.Am, Slot.Pm, Slot.Sh)

@Composable
fun RoutineScreen(app: App, nav: Nav) {
	val repo = app.repo
	val products by repo.products.collectAsState()
	val routine by repo.routine.collectAsState()
	val settings by repo.settings.collectAsState()
	repo.days.collectAsState().value
	repo.sport.collectAsState().value
	var slot by remember { mutableStateOf(Slot.Pm) }
	var picker by remember { mutableStateOf(false) }
	val steps = routine[slot].filter { products[it.p]?.status == Status.Mine }
	val conflicts = repo.conflicts().filter { it.slot == slot }
	val c = Theme.colors
	val today = repo.today()
	Body {
		dev.pshell.lib.ui.PageHeader(tr("Routine"), Modifier.padding(top = 10.dp), actions = listOf(dev.pshell.lib.ui.HeaderAction("auto_fix") { nav.sheet = Sheet.Suggest }))
		Segmented(ROUTINE_SLOTS.map { if (it == Slot.Sh) tr("Shower") else it.label }, ROUTINE_SLOTS.indexOf(slot), { slot = ROUTINE_SLOTS[it] })
		Row(Modifier.padding(top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { picker = true }.padding(6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			Glyph(if (slot == Slot.Sh) "help_circle_outline" else "bell_outline", 17f, c.muted)
			Small(if (slot == Slot.Sh) tr("Ask “Shower today?” at") else tr("Reminder at"), Modifier.weight(1f))
			Text(settings.time(slot), color = c.fg, style = Theme.text(15f, 700))
		}
		if (slot == Slot.Sh) repo.showerPlan()?.let { plan ->
			val week = plan.days.filter { !it.isBefore(today) && it.isBefore(today.plusDays(7)) }.sorted()
			Row(
				Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.surface2).padding(horizontal = 14.dp, vertical = 12.dp),
				verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
			) {
				Glyph("calendar_check_outline", 20f, SH)
				Column(Modifier.weight(1f)) {
					Text(week.joinToString(" · ") { if (it == today) tr("Today") else DAY_NAMES[it.dayOfWeek.value - 1] }.ifEmpty { "–" }, color = c.fg, style = Theme.text(14f, 700))
					Small(tr("%d× a week", plan.per) + if (settings.per == 0) " · " + tr("auto") else "")
				}
			}
		}
		Gap(12.dp)
		for ((i, step) in steps.withIndex()) {
			val p = products[step.p] ?: continue
			val bad = conflicts.any { it.a.id == p.id || it.b.id == p.id }
			Row(
				Modifier.padding(bottom = 6.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(c.surface2).clickable { nav.sheet = Sheet.Days(slot, p.id) }.padding(10.dp),
				verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
			) {
				Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
					Box(Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)).clickable(enabled = i > 0) { repo.move(slot, p.id, -1) }, contentAlignment = Alignment.Center) { Glyph("chevron_up", 18f, if (i > 0) c.muted else c.surface3) }
					Box(Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)).clickable(enabled = i < steps.lastIndex) { repo.move(slot, p.id, 1) }, contentAlignment = Alignment.Center) { Glyph("chevron_down", 18f, if (i < steps.lastIndex) c.muted else c.surface3) }
				}
				ProductIcon(p)
				Column(Modifier.weight(1f)) {
					Text(p.name, color = c.fg, style = Theme.text(14.5f, 650), maxLines = 1, overflow = TextOverflow.Ellipsis)
					Text(Planner.daysText(step.days), color = if (bad) WARN else c.muted, style = Theme.text(12f))
				}
				Glyph("chevron_right", 18f, c.faint)
			}
		}
		Row(
			Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).border(1.5.dp, c.line, RoundedCornerShape(18.dp)).clickable { nav.sheet = Sheet.AddTo(slot) }.padding(10.dp),
			verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
		) {
			Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(c.primarySoft), contentAlignment = Alignment.Center) { Glyph("plus", 20f, c.primary) }
			Text(tr("Add"), color = c.fg, style = Theme.text(14.5f, 650))
		}
		if (steps.isNotEmpty()) {
			Section(tr("Week"))
			dev.pshell.lib.ui.KitCard(padding = 12.dp) {
				Row(verticalAlignment = Alignment.CenterVertically) {
					Box(Modifier.weight(1f))
					for (w in 0..6) Box(Modifier.size(30.dp), contentAlignment = Alignment.Center) {
						Text(DAY_LETTERS[w], color = if (w == today.dayOfWeek.value - 1) c.primary else c.faint, style = Theme.text(11f, 650))
					}
				}
				for (step in steps) {
					val p = products[step.p] ?: continue
					Row(Modifier.padding(top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
						Text(p.name, Modifier.weight(1f), color = c.fg, style = Theme.text(13f, 600), maxLines = 1, overflow = TextOverflow.Ellipsis)
						for (w in 0..6) {
							val on = w in step.days
							val bad = conflicts.any { it.day == w && (it.a.id == p.id || it.b.id == p.id) }
							Box(Modifier.size(30.dp).padding(2.dp).clip(RoundedCornerShape(9.dp))
								.background(if (on) (if (p.tags.isNotEmpty()) c.primary else c.primary.copy(alpha = 0.5f)) else c.surface2)
								.then(if (bad) Modifier.border(2.dp, WARN, RoundedCornerShape(9.dp)) else Modifier)
								.clickable { repo.setDays(slot, p.id, if (on) step.days - w else step.days + w) })
						}
					}
				}
			}
		}
		for (cf in conflicts) Warn(tr("%s: %s and %s together", DAY_NAMES[cf.day], cf.a.name, cf.b.name), tr("Fix")) { nav.sheet = Sheet.Suggest }
		val context = androidx.compose.ui.platform.LocalContext.current
		dev.pshell.lib.ui.SettingsGroup(Modifier.padding(top = 10.dp)) {
			dev.pshell.lib.ui.SettingRow("calendar_month", tr("Reminders & shower days"), value = tr("Calendar"), nav = true, onClick = { openApp(context, "dev.pshell.calendar", "today") })
		}
	}
	if (picker) TimePickerDialog(settings.time(slot), { picker = false }) { t ->
		picker = false
		repo.saveSettings(settings.copy(times = settings.times + (slot to t)))
	}
}

/** the platform's clock dialog */
@Composable
fun TimePickerDialog(time: String, onDismiss: () -> Unit, onPick: (String) -> Unit) {
	val context = androidx.compose.ui.platform.LocalContext.current
	val (h, m) = time.split(':').map { it.toIntOrNull() ?: 0 }.let { (it.getOrElse(0) { 8 }) to (it.getOrElse(1) { 0 }) }
	androidx.compose.runtime.DisposableEffect(time) {
		val dialog = android.app.TimePickerDialog(context, { _, hh, mm -> onPick("%02d:%02d".format(hh, mm)) }, h, m, true)
		dialog.setOnCancelListener { onDismiss() }
		dialog.show()
		onDispose { dialog.setOnCancelListener(null); dialog.dismiss() }
	}
}
