package dev.pshell.health

import dev.pshell.health.data.Facts
import dev.pshell.health.data.Format
import dev.pshell.health.data.Insights
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class InsightsTest {
	private val today = "2026-12-10"

	private fun days(n: Int, make: (Int, String) -> Facts): Map<String, Facts> =
		(0 until n).associate { back -> LocalDate.parse(today).minusDays(back.toLong()).toString().let { it to make(back, it) } }

	@Test
	fun shortNightsAreFound() {
		// every fifth day a headache, after a short night; the other nights are long
		val facts = days(30) { back, date -> Facts(date, headache = back % 5 == 0, sleep = if (back % 5 == 0) 350 else 440) }
		val result = Insights.compute(facts, today, 30)
		assertEquals(6, result.headaches)
		assertEquals("6 of 6 headaches came after less than 6 h 30 of sleep.", result.findings.single { it.title == "Short nights" }.text)
		val sleep = result.rows.single { it.key == "sleep" }
		assertEquals(350.0, sleep.headache!!, 0.01)
		assertEquals(440.0, sleep.other!!, 0.01)
	}

	@Test
	fun nothingIsMadeUpWithoutHeadaches() {
		val facts = days(30) { _, date -> Facts(date, headache = false, sleep = 300, water = 500) }
		val result = Insights.compute(facts, today, 30)
		assertEquals(0, result.headaches)
		assertTrue(result.findings.isEmpty())
		assertNull(result.rows.single { it.key == "sleep" }.headache)
	}

	@Test
	fun aShareAsCommonOnOtherDaysIsNoFinding() {
		// little water every day: nothing special about the headache days
		val facts = days(30) { back, date -> Facts(date, headache = back % 3 == 0, water = 600) }
		assertTrue(Insights.compute(facts, today, 30).findings.none { it.title == "Little water" })
	}

	@Test
	fun longScreenTheDayBeforeCounts() {
		// a long screen day on every fourth day, the headache comes the next day
		val facts = days(40) { back, date -> Facts(date, headache = back % 4 == 0, screen = if (back % 4 == 1) 9 * 3600L else 4 * 3600L) }
		val finding = Insights.compute(facts, today, 40).findings.single { it.title == "Long screen days" }
		assertTrue(finding.text, finding.text.startsWith("10 of 10 headaches came after over 7 h"))
	}

	@Test
	fun thePeriodCutsTheDays() {
		val facts = days(100) { back, date -> Facts(date, headache = back == 50 || back == 60, sleep = 300) }
		assertEquals(0, Insights.compute(facts, today, 30).headaches)
		assertEquals(2, Insights.compute(facts, today, 90).headaches)
	}

	@Test
	fun formats() {
		assertEquals("6 h 40", Format.hm(400))
		assertEquals("21 min", Format.hm(21))
		assertEquals("0.8 L", Format.litres(800))
		assertEquals("1.25 L", Format.litres(1250))
		assertEquals("7 240", Format.count(7240))
		assertEquals("Mon–Fri", Format.days(0x1f))
		assertEquals("Sat, Sun", Format.days(0x60))
		assertEquals("Once", Format.days(0))
		assertEquals("−4", Format.signed(-4.2))
	}
}
