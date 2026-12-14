package dev.pshell.calendar.data

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Texts made from times and numbers, English like the shell and the mockup. */
object Text {
	private fun pattern(p: String) = DateTimeFormatter.ofPattern(p, Locale.ENGLISH)

	/** "14:00" */
	fun time(at: LocalDateTime) = "%02d:%02d".format(at.hour, at.minute)

	/** "Tuesday, 8" (the Today screen's head) */
	fun head(day: LocalDate) = pattern("EEEE, d").format(day)

	/** "Mon" */
	fun weekdayShort(day: LocalDate) = pattern("EEE").format(day)

	/** "Tuesday, December 8" */
	fun long(day: LocalDate) = pattern("EEEE, MMMM d").format(day)

	/** "Tue, Dec 8" */
	fun day(day: LocalDate) = pattern("EEE, MMM d").format(day)

	/** "Dec 8" */
	fun short(day: LocalDate) = pattern("MMM d").format(day)

	/** "Tue 8" */
	fun dayNumber(day: LocalDate) = pattern("EEE d").format(day)

	/** "Wed" */
	fun weekday(day: LocalDate) = pattern("EEE").format(day)

	/** "December" or "December 2027" when not this year */
	fun month(month: java.time.YearMonth, today: LocalDate = LocalDate.now()) =
		pattern(if (month.year == today.year) "MMMM" else "MMMM yyyy").format(month.atDay(1))

	/** "December 2026" */
	fun monthYear(month: java.time.YearMonth) = pattern("MMMM yyyy").format(month.atDay(1))

	/** "Today", "Tomorrow", "Thu" within a week, else "Dec 15" */
	fun relative(day: LocalDate, today: LocalDate = LocalDate.now()): String = when (val diff = java.time.temporal.ChronoUnit.DAYS.between(today, day)) {
		0L -> "today"
		1L -> "tomorrow"
		-1L -> "yesterday"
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
			event.allDay && first == last -> day(first) + " · all day"
			event.allDay -> day(first) + " – " + day(last)
			first == event.end.toLocalDate() || event.end == event.start -> day(first) + " · " + time(event.start) + if (event.end != event.start) " – " + time(event.end) else ""
			else -> day(first) + " " + time(event.start) + " – " + day(event.end.toLocalDate()) + " " + time(event.end)
		}
	}

	/** "30 min before", "1 h before", "1 day before", "At the start" */
	fun reminder(minutes: Int) = when {
		minutes < 0 -> "None"
		minutes == 0 -> "At the start"
		minutes % 1440 == 0 -> "${minutes / 1440} day${if (minutes / 1440 > 1) "s" else ""} before"
		minutes % 60 == 0 -> "${minutes / 60} h before"
		else -> "$minutes min before"
	}

	/** "289 €", "19.99 €" */
	fun money(value: Double, currency: String = "EUR"): String {
		val sign = when (currency.uppercase()) {
			"", "EUR" -> "€"
			"USD" -> "$"
			"GBP" -> "£"
			else -> currency
		}
		val number = if (abs(value - value.roundToInt()) < 0.005) "${value.roundToInt()}" else String.format(Locale.ENGLISH, "%.2f", value)
		return "$number $sign"
	}

	/** "−30 €", "+5 €" */
	fun change(value: Double, currency: String) = (if (value < 0) "−" else "+") + money(abs(value), currency)

	/** "25 min", "1 h 10 min" */
	fun guests(count: Int) = if (count == 1) "1 guest" else "$count guests"

	fun guestStatus(status: String) = when (status) {
		"accepted" -> "Yes"
		"declined" -> "No"
		"tentative" -> "Maybe"
		"delegated" -> "Delegated"
		else -> "Invited"
	}

	fun minutes(total: Int) = if (total < 60) "$total min" else if (total % 60 == 0) "${total / 60} h" else "${total / 60} h ${total % 60} min"

	/** "in 18 min", "in 2 h", "now" */
	fun until(at: LocalDateTime, now: LocalDateTime = LocalDateTime.now()): String {
		val minutes = java.time.Duration.between(now, at).toMinutes()
		return when {
			minutes <= 0 -> "now"
			minutes < 60 -> "in $minutes min"
			minutes < 24 * 60 -> "in ${(minutes + 30) / 60} h"
			else -> relative(at.toLocalDate(), now.toLocalDate())
		}
	}
}
