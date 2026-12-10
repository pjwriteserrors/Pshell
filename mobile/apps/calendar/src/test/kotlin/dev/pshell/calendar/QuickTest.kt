package dev.pshell.calendar

import dev.pshell.calendar.data.Quick
import dev.pshell.calendar.data.Reminder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDateTime
import java.time.LocalTime

class QuickTest {
	private val morning = LocalDateTime.of(2026, 12, 10, 8, 41, 30)
	private val late = LocalDateTime.of(2026, 12, 10, 21, 5)

	@Test fun picks() {
		assertEquals(LocalDateTime.of(2026, 12, 10, 9, 41), Quick.at(Quick.Pick.Hour, morning))
		assertEquals(LocalDateTime.of(2026, 12, 10, 20, 0), Quick.at(Quick.Pick.Tonight, morning))
		assertEquals(LocalDateTime.of(2026, 12, 11, 20, 0), Quick.at(Quick.Pick.Tonight, late))
		assertEquals(LocalDateTime.of(2026, 12, 11, 9, 0), Quick.at(Quick.Pick.Tomorrow, late))
		assertNull(Quick.at(Quick.Pick.Other, morning))
	}

	@Test fun pickedTime() {
		assertEquals(LocalDateTime.of(2026, 12, 10, 14, 0), Quick.next(LocalTime.of(14, 0), morning))
		assertEquals(LocalDateTime.of(2026, 12, 11, 7, 0), Quick.next(LocalTime.of(7, 0), morning))
	}

	@Test fun titleAndLevel() {
		assertEquals("Milch kaufen", Quick.title("  Milch   kaufen "))
		assertEquals("buy milk", Quick.title("Remind me to buy milk !"))
		assertEquals("Milch kaufen", Quick.title("erinnere mich an Milch kaufen"))
		assertEquals("important", Quick.level("Milch kaufen !"))
		assertEquals("fullscreen", Quick.level("!! Bin out"))
		assertEquals("quiet", Quick.level("water plants?"))
		assertNull(Quick.level("Milch kaufen"))
	}

	@Test fun upcoming() {
		fun r(id: String, next: Double?, trigger: String = "time", state: String = "open") =
			Reminder(id, id, "", next, false, next, trigger, "normal", state, "", false)
		val list = listOf(r("late", 300.0), r("home", null, "arrive_home"), r("soon", 100.0), r("done", 50.0, state = "done"), r("fired", 10.0))
		assertEquals(listOf("fired", "soon"), Quick.upcoming(list, setOf("fired"), 2).map { it.id })
		assertEquals(listOf("soon", "late", "home"), Quick.upcoming(list, emptySet(), 5).filter { it.id != "fired" }.map { it.id })
	}
}
