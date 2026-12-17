package dev.pshell.skin.ui

import dev.pshell.lib.ui.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import dev.pshell.lib.ui.ChipRow
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.KitChip
import dev.pshell.lib.ui.RoundIcon
import dev.pshell.lib.ui.Theme
import dev.pshell.skin.App
import dev.pshell.skin.data.DAY_NAMES
import dev.pshell.skin.data.Repeat
import dev.pshell.skin.data.Slot
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

private fun kicker() = DateTimeFormatter.ofPattern(if (dev.pshell.lib.ui.Lang.de) "EEE · d. MMM" else "EEE · d MMM", dev.pshell.lib.ui.Lang.locale)

fun whenText(day: LocalDate, today: LocalDate = LocalDate.now()): String {
	val diff = day.toEpochDay() - today.toEpochDay()
	return when {
		diff < 0 -> tr("overdue")
		diff == 0L -> tr("today")
		diff == 1L -> tr("tomorrow")
		diff < 7 -> DAY_NAMES[day.dayOfWeek.value - 1]
		else -> day.format(DateTimeFormatter.ofPattern(if (dev.pshell.lib.ui.Lang.de) "d. MMM" else "d MMM", dev.pshell.lib.ui.Lang.locale))
	}
}

@Composable
fun TodayScreen(app: App, nav: Nav) {
	val repo = app.repo
	// every flow the screen depends on, so it redraws with them
	val products by repo.products.collectAsState()
	val days by repo.days.collectAsState()
	repo.routine.collectAsState().value
	repo.settings.collectAsState().value
	repo.sport.collectAsState().value
	val reminders by repo.reminders.collectAsState()
	val today = repo.today()
	val log = days[today] ?: repo.day(today)
	val streak = repo.streak()
	val plan = repo.showerPlan()
	Body {
		val status by app.core.status.collectAsState()
		dev.pshell.lib.ui.Kicker(today.format(kicker()), Modifier.padding(top = 10.dp))
		dev.pshell.lib.ui.PageHeader(tr("Today"), actions = listOf(
			dev.pshell.lib.ui.HeaderAction("bell_plus_outline") { nav.sheet = Sheet.Reminder() },
			dev.pshell.lib.ui.HeaderAction("cog_outline", warn = status == dev.pshell.lib.link.CoreConnection.Status.Missing) { nav.push(Page.Settings) },
		))
		ChipRow {
			KitChip(tr("Shower day"), on = log.shower, icon = "shower_head") { repo.setShower(!log.shower) }
			if (plan != null && !log.shower) {
				if (plan.next == today) KitChip(tr("Planned"), icon = "calendar_check_outline", outline = true)
				else plan.next?.let { KitChip(tr("Next %s", whenText(it, today)), icon = "calendar_arrow_right", outline = true) }
			}
			if (streak > 0) KitChip("$streak ${if (streak == 1) "day" else "days"}", icon = "fire", outline = true)
		}
		for (slot in listOf(Slot.Am, Slot.Sh, Slot.Pm)) {
			if (slot == Slot.Sh && !log.shower) continue
			val state = repo.slot(slot, today)
			SlotHead(slot) {
				Text("${state.done} / ${state.total}", color = if (state.full) Theme.colors.primary else Theme.colors.muted, style = Theme.text(13f, 650))
				if (state.total > 0 && !state.full) Text(tr("All…"), Modifier.clip(CircleShape).clickable { nav.sheet = Sheet.NotAll(slot) }.padding(horizontal = 6.dp, vertical = 2.dp), color = Theme.colors.primary, style = Theme.text(13f, 700))
			}
			if (state.total == 0) Small(tr("Nothing planned"), Modifier.padding(start = 4.dp, bottom = 4.dp))
			for (id in state.ids) {
				val p = products[id] ?: continue
				val mark = state.marks[id]
				val sub = if (mark == "s") tr("skipped") + (log.why[slot]?.let { " · " + tr(it).lowercase() } ?: "") else p.brand
				StepRow(p, sub, mark, if (p.task) null else ({ nav.push(Page.Product(p.id)) })) { repo.tick(slot, id) }
			}
		}
		// own reminders
		val due = reminders.filter { !it.date.isAfter(today) }
		val upcoming = reminders.filter { it.date.isAfter(today) }
		if (reminders.isNotEmpty() || log.done.isNotEmpty()) {
			Row(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
				Box(Modifier.size(32.dp).clip(RoundedCornerShape(11.dp)).background(Theme.colors.primarySoft), contentAlignment = Alignment.Center) { Glyph("bell_outline", 18f, Theme.colors.primary) }
				Text(tr("Reminders"), Modifier.weight(1f), color = Theme.colors.fg, style = Theme.text(17f, 750))
			}
			for ((name, icon) in log.done) ReminderRow(icon, name, "", true, null) {}
			for (r in due) ReminderRow(r.icon, r.name, (if (r.date.isBefore(today)) tr("overdue") + " · " else "") + r.time + if (r.repeat != Repeat.Once) " · " + r.repeat.label.lowercase() else "", false, { nav.sheet = Sheet.Reminder(r.id) }) { repo.reminderDone(r.id) }
			if (upcoming.isNotEmpty()) ChipRow {
				for (r in upcoming.take(6)) KitChip("${r.name} · ${whenText(r.date, today)}", icon = r.icon, outline = true) { nav.sheet = Sheet.Reminder(r.id) }
			}
		}
		for (c in repo.conflicts().filter { it.day == today.dayOfWeek.value - 1 }) {
			Warn(if (c.slot == Slot.Pm) tr("%s and %s tonight", c.a.name, c.b.name) else tr("%s and %s this morning", c.a.name, c.b.name), tr("Fix")) { nav.sheet = Sheet.Suggest }
		}
	}
}

@Composable
private fun ReminderRow(icon: String, name: String, sub: String, done: Boolean, onOpen: (() -> Unit)?, onCheck: () -> Unit) {
	val c = Theme.colors
	Row(
		Modifier.padding(bottom = 6.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(if (done) c.primarySoft else c.surface2)
			.then(if (onOpen != null) Modifier.clickable(onClick = onOpen) else Modifier).padding(10.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Box(Modifier.size(38.dp).clip(RoundedCornerShape(12.dp)).background(c.primarySoft), contentAlignment = Alignment.Center) { Glyph(icon, 20f, c.primary) }
		Column(Modifier.weight(1f)) {
			Text(name, color = if (done) c.muted else c.fg, style = Theme.text(14.5f, 650), maxLines = 1)
			if (sub.isNotEmpty()) Text(sub, color = c.muted, style = Theme.text(12f), maxLines = 1)
		}
		Box(Modifier.size(34.dp).clip(CircleShape).background(if (done) c.primary else c.surface3.copy(alpha = 0.6f)).clickable(enabled = !done, onClick = onCheck), contentAlignment = Alignment.Center) {
			if (done) Glyph("check", 19f, c.onPrimary)
		}
	}
}
