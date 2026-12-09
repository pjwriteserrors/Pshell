package dev.pshell.calendar.data

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/**
 * The month view's layout like the Samsung calendar (mockup `month()`): weeks
 * from Monday, each entry a bar over the days it covers in that week, placed
 * in the first row free over all of them. Up to [MonthGrid.layout]'s `rows`
 * rows per week; what does not fit counts as "+n" under the day.
 */
object MonthGrid {
	data class Bar(
		val event: Event,
		/** the first and the last column (0 = Monday) in this week */
		val from: Int,
		val to: Int,
		val row: Int,
		/** goes on from the week before / into the next week */
		val before: Boolean,
		val after: Boolean,
	) {
		val span get() = to - from + 1
	}

	data class Week(val days: List<LocalDate>, val bars: List<Bar>, val more: List<Int>) {
		val first: LocalDate get() = days.first()
		val last: LocalDate get() = days.last()

		/** the rows in use */
		val used: Int get() = (bars.maxOfOrNull { it.row } ?: -1) + 1
	}

	/** the Mondays to Sundays that show [month]: 4 to 6 weeks, or always 6 with [six] */
	fun weeks(month: YearMonth, six: Boolean = false): List<List<LocalDate>> {
		val first = month.atDay(1).with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
		val last = month.atEndOfMonth().with(TemporalAdjusters.nextOrSame(DayOfWeek.SUNDAY))
		val count = if (six) 6 else (ChronoUnit.DAYS.between(first, last).toInt() + 1) / 7
		return (0 until count).map { w -> (0 until 7).map { first.plusDays((w * 7 + it).toLong()) } }
	}

	/** first and last day the month's grid shows (for loading its events) */
	fun span(month: YearMonth, six: Boolean = false): Pair<LocalDate, LocalDate> {
		val weeks = weeks(month, six)
		return weeks.first().first() to weeks.last().last()
	}

	/**
	 * The order entries take their rows in: the earlier first, then the
	 * longer, all day before timed, then by time and title (stable).
	 */
	val order: Comparator<Event> = compareBy<Event> { it.firstDay }
		.thenByDescending { it.days }
		.thenByDescending { it.allDay }
		.thenBy { it.start }
		.thenBy { it.title }

	fun layout(month: YearMonth, events: List<Event>, rows: Int, six: Boolean = false): List<Week> =
		weeks(month, six).map { week(it, events, rows) }

	fun week(days: List<LocalDate>, events: List<Event>, rows: Int): Week {
		val first = days.first()
		val last = days.last()
		val taken = ArrayList<BooleanArray>()
		val bars = ArrayList<Bar>()
		val more = IntArray(7)
		for (event in events.filter { !it.lastDay.isBefore(first) && !it.firstDay.isAfter(last) }.sortedWith(order)) {
			val from = maxOf(0, ChronoUnit.DAYS.between(first, event.firstDay).toInt())
			val to = minOf(6, ChronoUnit.DAYS.between(first, event.lastDay).toInt())
			var row = 0
			while (row < taken.size && (from..to).any { taken[row][it] }) row++
			if (row >= rows) {
				for (day in from..to) more[day]++
				continue
			}
			if (row == taken.size) taken += BooleanArray(7)
			for (day in from..to) taken[row][day] = true
			bars += Bar(event, from, to, row, event.firstDay.isBefore(first), event.lastDay.isAfter(last))
		}
		return Week(days, bars, more.toList())
	}

	/** the entries of one day in the order the day list shows them: all day first, then by time */
	fun dayList(day: LocalDate, events: List<Event>): List<Event> =
		events.filter { it.covers(day) }.sortedWith(compareByDescending<Event> { it.allDay || it.days > 1 }.thenBy { it.start }.thenBy { it.title })
}
