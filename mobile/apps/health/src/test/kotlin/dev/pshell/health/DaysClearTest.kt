package dev.pshell.health

import dev.pshell.health.data.Headache
import dev.pshell.health.data.daysClear
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class DaysClearTest {
	private fun h(date: String) = Headache("h:$date", 0, date, "phone", 3, emptyList(), emptyList(), null, null, null, null, null)

	@Test
	fun `days since the last headache`() {
		val today = LocalDate.parse("2026-12-14")
		assertNull(daysClear(emptyList(), today))
		assertEquals(0, daysClear(listOf(h("2026-12-14")), today))
		assertEquals(3, daysClear(listOf(h("2026-12-01"), h("2026-12-11")), today))
	}
}
