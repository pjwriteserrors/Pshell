package dev.pshell.calendar

import dev.pshell.calendar.data.Event
import dev.pshell.calendar.data.MonthGrid
import dev.pshell.calendar.data.Source
import dev.pshell.calendar.data.Tone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth

class MonthGridTest {
	private val december = YearMonth.of(2026, 12)

	private fun allDay(title: String, day: Int, days: Int = 1, month: Int = 12): Event {
		val start = LocalDate.of(2026, month, day)
		return Event(title, Source.Baikal, title, start.atStartOfDay(), start.plusDays(days.toLong()).atStartOfDay(), true, Tone.Main)
	}

	private fun timed(title: String, day: Int, hour: Int, tone: Tone = Tone.Main): Event {
		val start = LocalDateTime.of(2026, 12, day, hour, 0)
		return Event(title, Source.Baikal, title, start, start.plusHours(1), false, tone)
	}

	@Test
	fun weeksFromMonday() {
		val weeks = MonthGrid.weeks(december)
		// the mockup's December: Nov 30 to Jan 3, five weeks
		assertEquals(5, weeks.size)
		assertEquals(LocalDate.of(2026, 11, 30), weeks.first().first())
		assertEquals(LocalDate.of(2027, 1, 3), weeks.last().last())
		assertEquals(6, MonthGrid.weeks(december, six = true).size)
		// February 2027 starts on a Monday: four weeks
		assertEquals(4, MonthGrid.weeks(YearMonth.of(2027, 2)).size)
		assertEquals(6, MonthGrid.weeks(YearMonth.of(2026, 8)).size)
	}

	@Test
	fun barAcrossTheWeekendIsCutPerWeek() {
		// "Christmas · family" Dec 24 (Thu) for four days: Thu–Sun this week, nothing next
		val christmas = allDay("Christmas", 24, 4)
		val trip = allDay("Holidays", 26, 5) // Sat Dec 26 to Wed Dec 30
		val weeks = MonthGrid.layout(december, listOf(christmas, trip), rows = 3)
		val week = weeks.first { LocalDate.of(2026, 12, 24) in it.days }
		val bar = week.bars.first { it.event.title == "Christmas" }
		assertEquals(3, bar.from)
		assertEquals(6, bar.to)
		assertFalse(bar.before)
		assertFalse(bar.after)
		val holidays = week.bars.first { it.event.title == "Holidays" }
		assertEquals(5, holidays.from)
		assertEquals(1, holidays.row)
		assertTrue(holidays.after)
		val next = weeks.first { LocalDate.of(2026, 12, 28) in it.days }.bars.first { it.event.title == "Holidays" }
		assertEquals(0, next.from)
		assertEquals(2, next.to)
		assertTrue(next.before)
		assertEquals(0, next.row)
	}

	@Test
	fun longerFirstThenAllDayThenTime() {
		val events = listOf(timed("Standup", 8, 10), allDay("Anna", 8), allDay("Conference", 7, 3), timed("Workshop", 8, 14))
		val week = MonthGrid.layout(december, events, rows = 3).first { LocalDate.of(2026, 12, 8) in it.days }
		val rows = week.bars.associate { it.event.title to it.row }
		assertEquals(0, rows["Conference"])
		assertEquals(1, rows["Anna"])
		assertEquals(2, rows["Standup"])
		// the fourth of Dec 8 does not fit in three rows: "+1" under the day
		assertFalse("Workshop" in rows)
		assertEquals(listOf(0, 1, 0, 0, 0, 0, 0), week.more)
	}

	@Test
	fun freeRowsAreReused() {
		val events = listOf(allDay("A", 7), allDay("B", 7), allDay("C", 9), allDay("D", 8, 3))
		val week = MonthGrid.layout(december, events, rows = 3).first { LocalDate.of(2026, 12, 7) in it.days }
		val rows = week.bars.associate { it.event.title to it.row }
		assertEquals(0, rows["A"])
		assertEquals(1, rows["B"])
		// D (Tue–Thu) is placed before C (Wed), as it starts earlier: row 0 is free from Tuesday
		assertEquals(0, rows["D"])
		assertEquals(1, rows["C"])
		assertEquals(2, week.used)
	}

	@Test
	fun overflowCountsEveryDayOfTheBar() {
		val events = listOf(allDay("A", 14, 3), allDay("B", 14, 3), allDay("C", 14, 3))
		val week = MonthGrid.layout(december, events, rows = 2).first { LocalDate.of(2026, 12, 14) in it.days }
		assertEquals(2, week.bars.size)
		assertEquals(listOf(1, 1, 1, 0, 0, 0, 0), week.more)
	}

	@Test
	fun timedUntilMidnightStaysOnItsDay() {
		val late = Event("x", Source.Baikal, "Party", LocalDateTime.of(2026, 12, 31, 20, 0), LocalDateTime.of(2027, 1, 1, 0, 0), false)
		assertEquals(LocalDate.of(2026, 12, 31), late.lastDay)
		assertFalse(late.solid)
		val night = Event("y", Source.Baikal, "Night", LocalDateTime.of(2026, 12, 31, 20, 0), LocalDateTime.of(2027, 1, 1, 2, 0), false)
		assertEquals(LocalDate.of(2027, 1, 1), night.lastDay)
		assertTrue(night.solid)
	}

	@Test
	fun dayListAllDayFirst() {
		val list = MonthGrid.dayList(LocalDate.of(2026, 12, 8), listOf(timed("Workshop", 8, 14), timed("Standup", 8, 10), allDay("Anna", 8), allDay("Other", 9)))
		assertEquals(listOf("Anna", "Standup", "Workshop"), list.map { it.title })
	}
}
