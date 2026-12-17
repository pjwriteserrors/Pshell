package dev.pshell.mind.ui

import dev.pshell.lib.ui.Lang
import dev.pshell.lib.ui.tr
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.lib.ui.Btn
import dev.pshell.lib.ui.Card
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.IconBtn
import dev.pshell.lib.ui.Label
import dev.pshell.lib.ui.Theme
import dev.pshell.mind.App
import dev.pshell.mind.data.CheckIn
import dev.pshell.mind.data.Entry
import dev.pshell.mind.data.Patterns
import dev.pshell.mind.data.Slot
import dev.pshell.mind.data.dailyMood
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun TodayScreen(app: App, nav: Nav) {
	val entries by app.repo.entries.collectAsState()
	val facts by app.repo.facts.collectAsState()
	val today = LocalDate.now()
	val moods = remember(entries) { dailyMood(entries) }
	val hint = remember(entries, facts, Lang.code) {
		val patterns = Patterns.compute(moods, facts, tagsByDay(entries), today.minusDays(90))
		Patterns.hint(patterns, facts[today], Patterns.thresholds(facts))
	}
	val todays = entries.filter { it.day() == today }
	Body {
		dev.pshell.lib.ui.PageHeader(tr("Today"), actions = listOf(dev.pshell.lib.ui.HeaderAction("cog_outline") { nav.push(Page.Settings) }))
		// the check-in that is due now, as the one big card
		val due = Slot.entries.firstOrNull { slot ->
			(slot == Slot.Morning || LocalTime.now().hour >= 14) && todays.filterIsInstance<CheckIn>().none { it.slot == slot }
		}
		if (due != null) dev.pshell.lib.ui.Hero(Modifier.padding(bottom = 12.dp), onClick = { nav.push(Page.CheckIn(due)) }) {
			Row(verticalAlignment = Alignment.CenterVertically) {
				Column(Modifier.weight(1f)) {
					dev.pshell.lib.ui.Kicker(slotLabel(due))
					Text(tr("How are you?"), Modifier.padding(top = 4.dp), color = Theme.colors.fg, style = Theme.text(24f, 750, (-0.5).sp))
				}
				dev.pshell.lib.ui.CookieButton("emoticon_outline", { nav.push(Page.CheckIn(due)) }, size = 64.dp)
			}
		}
		Card(modifier = Modifier) {
			for ((i, slot) in Slot.entries.withIndex()) {
				if (i > 0) HorizontalDivider(color = Theme.colors.line, thickness = 1.dp)
				SlotRow(app, nav, slot, todays.filterIsInstance<CheckIn>().filter { it.slot == slot }.maxByOrNull { it.at })
			}
		}
		Week(moods, today)
		Row(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
			WriteTile("pencil_outline", tr("Write")) { nav.push(Page.Editor(Kind.Journal)) }
			WriteTile("head_flash_outline", tr("Headache")) { nav.headache = HeadacheEdit(null) }
		}
		if (todays.isNotEmpty()) {
			Label(tr("Today"))
			for (entry in todays) EntryRow(entry) { open(nav, entry) }
		}
		// on this day: what was written a month and a year ago
		val earlier = remember(entries, today) {
			listOf(today.minusYears(1) to true, today.minusMonths(1) to false).firstNotNullOfOrNull { (day, year) ->
				entries.filter { it !is CheckIn && it.day() == day }.maxByOrNull { it.at }?.let { year to it }
			}
		}
		earlier?.let { (year, entry) ->
			Label(if (year) tr("A year ago") else tr("A month ago"))
			JournalCard(entry) { open(nav, entry) }
		}
		hint?.let { (pattern, text) ->
			Row(
				Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(Theme.colors.surface)
					.clickable { nav.push(Page.Pattern(pattern.key, 90)) }.padding(horizontal = 12.dp, vertical = 11.dp),
				verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
			) {
				Glyph(pattern.factor.icon, 18f, Theme.colors.blue)
				Text(text, Modifier.weight(1f), color = Theme.colors.muted, style = Theme.text(12.5f))
				Glyph("chevron_right", 18f, Theme.colors.faint)
			}
		}
	}
}

@Composable
private fun SlotRow(app: App, nav: Nav, slot: Slot, done: CheckIn?) {
	val due = slot == Slot.Morning || LocalTime.now().hour >= 14
	Row(
		Modifier.fillMaxWidth().clickable(enabled = done != null) { nav.push(Page.Day(LocalDate.now())) }.padding(vertical = 9.dp),
		verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
	) {
		Box(Modifier.width(22.dp)) { Glyph(if (slot == Slot.Morning) "weather_sunny" else "weather_night", 20f, Theme.colors.muted) }
		Column(Modifier.weight(1f)) {
			Text(slotLabel(slot), color = Theme.colors.fg, style = Theme.text(15f, 600))
			val sub = when {
				done != null -> (listOf(clock(done.at)) + done.feelings.take(2).joinToString(", ") { tr(it) }.lowercase().ifEmpty { null }).filterNotNull().joinToString(" · ")
				due -> tr("due")
				else -> app.repo.reminder(slot)
			}
			Text(sub, color = Theme.colors.muted, style = Theme.text(12.5f), maxLines = 1)
		}
		when {
			done != null -> Face(done.mood, 34.dp)
			due -> Btn(tr("Check in"), { nav.push(Page.CheckIn(slot)) }, height = 34.dp, size = 13f, padding = 14.dp)
		}
	}
}

@Composable
private fun Week(moods: Map<LocalDate, Double>, today: LocalDate) {
	val monday = today.with(DayOfWeek.MONDAY)
	Card {
		Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
			for (i in 0..6) {
				val day = monday.plusDays(i.toLong())
				val on = day == today
				Column(
					Modifier.width(38.dp).clip(RoundedCornerShape(14.dp)).background(if (on) Theme.colors.surface2 else Theme.colors.surface).padding(vertical = 4.dp),
					horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(5.dp),
				) {
					val mood = moods[day]
					if (mood != null) Face(mood.roundToInt(), 30.dp) else NoFace(30.dp)
					Text(day.dayOfWeek.getDisplayName(TextStyle.SHORT, Lang.locale), color = if (on) Theme.colors.fg else Theme.colors.muted, style = Theme.text(11f, if (on) 600 else 400))
				}
			}
		}
	}
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.WriteTile(icon: String, label: String, onClick: () -> Unit) {
	Column(
		Modifier.weight(1f).clip(RoundedCornerShape(20.dp)).background(Theme.colors.surface).clickable(onClick = onClick).padding(top = 12.dp, bottom = 10.dp, start = 4.dp, end = 4.dp),
		horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(7.dp),
	) {
		Box(Modifier.size(40.dp).clip(RoundedCornerShape(14.dp)).background(Theme.colors.primarySoft), contentAlignment = Alignment.Center) {
			Glyph(icon, 21f, Theme.colors.primary)
		}
		Text(label, Modifier.height(28.dp), color = Theme.colors.fg, style = Theme.text(11.5f), textAlign = TextAlign.Center, maxLines = 2)
	}
}

/** The tags of each day's check-ins and journal entries. */
fun tagsByDay(entries: List<Entry>): Map<LocalDate, Set<String>> {
	val out = HashMap<LocalDate, MutableSet<String>>()
	for (e in entries) {
		val tags = when (e) {
			is CheckIn -> e.tags
			is dev.pshell.mind.data.Journal -> e.tags
			else -> continue
		}
		out.getOrPut(e.day()) { HashSet() }.addAll(tags)
	}
	return out
}
