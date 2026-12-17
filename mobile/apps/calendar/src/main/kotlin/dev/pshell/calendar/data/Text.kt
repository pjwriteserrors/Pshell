package dev.pshell.calendar.data

import dev.pshell.lib.ui.Lang
import dev.pshell.lib.ui.trn
import dev.pshell.lib.ui.tr
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Texts made from times and numbers, English like the shell and the mockup. */
object Text {
	/** the pattern in English, [de] in German (where the day comes first) */
	private fun pattern(p: String, de: String = p) = DateTimeFormatter.ofPattern(if (Lang.de) de else p, Lang.locale)

	/** "14:00" */
	fun time(at: LocalDateTime) = "%02d:%02d".format(at.hour, at.minute)

	/** "Tuesday, 8" (the Today screen's head) */
	fun head(day: LocalDate) = pattern("EEEE, d").format(day)

	/** "Mon" */
	fun weekdayShort(day: LocalDate) = pattern("EEE").format(day)

	/** "Tuesday, December 8" */
	fun long(day: LocalDate) = pattern("EEEE, MMMM d", "EEEE, d. MMMM").format(day)

	/** "Tue, Dec 8" */
	fun day(day: LocalDate) = pattern("EEE, MMM d", "EEE, d. MMM").format(day)

	/** "Dec 8" */
	fun short(day: LocalDate) = pattern("MMM d", "d. MMM").format(day)

	/** "Tue 8" */
	fun dayNumber(day: LocalDate) = pattern("EEE d", "EEE d.").format(day)

	/** "Wed" */
	fun weekday(day: LocalDate) = pattern("EEE").format(day)

	/** "December" or "December 2027" when not this year */
	fun month(month: java.time.YearMonth, today: LocalDate = LocalDate.now()) =
		pattern(if (month.year == today.year) "MMMM" else "MMMM yyyy").format(month.atDay(1))

	/** "December 2026" */
	fun monthYear(month: java.time.YearMonth) = pattern("MMMM yyyy").format(month.atDay(1))

	/** "Today", "Tomorrow", "Thu" within a week, else "Dec 15" */
	fun relative(day: LocalDate, today: LocalDate = LocalDate.now()): String = when (val diff = java.time.temporal.ChronoUnit.DAYS.between(today, day)) {
		0L -> tr("today")
		1L -> tr("tomorrow")
		-1L -> tr("yesterday")
		in 2..6 -> weekday(day)
		else -> short(day)
	}

	/** "Fri 15:00", "today 15:00", "Dec 24" */
	fun dayTime(at: LocalDateTime, allDay: Boolean, today: LocalDate = LocalDate.now()) =
		relative(at.toLocalDate(), today).let { if (allDay) it else "$it ${time(at)}" }

	/** "Tue, Dec 8 · 14:00 – 15:30", "Thu, Dec 24 – Sun, Dec 27", "Fri, Dec 11 · all day" */
	fun span(event: Event): String {
		val first = event.firstDay
		val last = event.lastDay
		return when {
			event.allDay && first == last -> tr("%s · all day", day(first))
			event.allDay -> day(first) + " – " + day(last)
			first == event.end.toLocalDate() || event.end == event.start -> day(first) + " · " + time(event.start) + if (event.end != event.start) " – " + time(event.end) else ""
			else -> day(first) + " " + time(event.start) + " – " + day(event.end.toLocalDate()) + " " + time(event.end)
		}
	}

	/** "30 min before", "1 h before", "1 day before", "At the start" */
	fun reminder(minutes: Int) = when {
		minutes < 0 -> tr("None")
		minutes == 0 -> tr("At the start")
		minutes % 1440 == 0 -> trn(minutes / 1440, "%d day before", "%d days before")
		minutes % 60 == 0 -> tr("%d h before", minutes / 60)
		else -> tr("%d min before", minutes)
	}

	/** "289 €", "19.99 €" */
	fun money(value: Double, currency: String = "EUR"): String {
		val sign = when (currency.uppercase()) {
			"", "EUR" -> "€"
			"USD" -> "$"
			"GBP" -> "£"
			else -> currency
		}
		val number = if (abs(value - value.roundToInt()) < 0.005) "${value.roundToInt()}" else String.format(Lang.locale, "%.2f", value)
		return "$number $sign"
	}

	/** "−30 €", "+5 €" */
	fun change(value: Double, currency: String) = (if (value < 0) "−" else "+") + money(abs(value), currency)

	/** "25 min", "1 h 10 min" */
	fun guests(count: Int) = trn(count, "%d guest", "%d guests")

	fun guestStatus(status: String) = when (status) {
		"accepted" -> tr("Yes")
		"declined" -> tr("No")
		"tentative" -> tr("Maybe")
		"delegated" -> tr("Delegated")
		else -> tr("Invited")
	}

	fun minutes(total: Int) = if (total < 60) tr("%d min", total) else if (total % 60 == 0) tr("%d h", total / 60) else tr("%d h %d min", total / 60, total % 60)

	/** "in 18 min", "in 2 h", "now" */
	fun until(at: LocalDateTime, now: LocalDateTime = LocalDateTime.now()): String {
		val minutes = java.time.Duration.between(now, at).toMinutes()
		return when {
			minutes <= 0 -> tr("now")
			minutes < 60 -> tr("in %d min", minutes)
			minutes < 24 * 60 -> tr("in %d h", (minutes + 30) / 60)
			else -> relative(at.toLocalDate(), now.toLocalDate())
		}
	}
}
