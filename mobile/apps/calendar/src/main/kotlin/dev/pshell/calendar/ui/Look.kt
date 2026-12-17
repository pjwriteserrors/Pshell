package dev.pshell.calendar.ui

import dev.pshell.lib.ui.tr
import androidx.compose.ui.graphics.Color
import dev.pshell.calendar.data.Event
import dev.pshell.calendar.data.Meetings
import dev.pshell.calendar.data.Reminder
import dev.pshell.calendar.data.Source
import dev.pshell.calendar.data.Text
import dev.pshell.calendar.data.Times
import dev.pshell.calendar.data.Tone
import dev.pshell.lib.ui.Palette
import java.time.LocalDate

/** The mockup's calendar roles (`--c-main` … `--c-remind`) on the palette, and the lines built from an entry. */
object Look {
	fun tone(palette: Palette, tone: Tone, own: String = ""): Color = when (tone) {
		Tone.Main -> palette.primary
		Tone.Work -> palette.blue
		Tone.Birthday -> palette.pink
		Tone.Parcel -> palette.amber
		Tone.Remind -> palette.green
		Tone.Expense -> palette.cyan
		Tone.Other -> Palette.parse(own)?.let { legible(it, palette) } ?: palette.cyan
	}

	fun tone(palette: Palette, event: Event) = tone(palette, event.tone, event.color)

	/** a calendar's own colour, made readable on the background like the palette's roles */
	private fun legible(color: Color, palette: Palette): Color =
		if (Palette.contrast(color, palette.bg) >= 2.5f) color else palette.cyan

	/** the agenda widget's second line: "10:00 · Teams", "14:00 · Hafenstraße 12", "All day" */
	fun agendaLine(event: Event): String {
		val time = if (event.allDay) tr("All day") else Text.time(event.start)
		val extra = when {
			event.join.isNotEmpty() -> Meetings.kindOf(event.join)
			event.location.isNotEmpty() -> event.location
			else -> ""
		}
		return if (extra.isEmpty()) time else "$time · $extra"
	}

	/** "12:00", "Tomorrow 9:00", "When home" */
	fun reminderWhen(reminder: Reminder, today: LocalDate = LocalDate.now()): String {
		Reminder.triggerText(reminder.trigger).takeIf { it.isNotEmpty() }?.let { return it }
		val at = reminder.next?.let(Times::ofEpoch) ?: return ""
		return if (at.toLocalDate() == today) (if (reminder.allDay) tr("Today") else Text.time(at))
		else Text.dayTime(at, reminder.allDay, today).replaceFirstChar { it.uppercase() }
	}

	fun sourceName(event: Event) = when (event.source) {
		Source.Microsoft -> "Microsoft 365"
		Source.Birthday -> tr("Birthdays")
		Source.Parcel -> tr("Parcels")
		Source.Reminder -> tr("Reminders")
		Source.Expense -> tr("Expenses")
		Source.Baikal -> event.calendarName.ifEmpty { tr("Calendar") } + " · Baikal"
	}
}
