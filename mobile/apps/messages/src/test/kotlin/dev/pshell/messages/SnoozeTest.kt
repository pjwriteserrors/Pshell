package dev.pshell.messages

import dev.pshell.messages.data.Snooze
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class SnoozeTest {
	private val zone = ZoneId.of("Europe/Berlin")
	private fun at(text: String) = ZonedDateTime.of(java.time.LocalDateTime.parse(text), zone)
	private fun said(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).toLocalDateTime().toString()

	@Test
	fun afternoon() {
		// Wednesday, December 9 2026, 14:30 (the mockup's day)
		val choices = Snooze.choices(at("2026-12-09T14:30"))
		assertEquals(listOf("Later today", "Tomorrow", "Next week"), choices.map { it.name })
		assertEquals(listOf("2026-12-09T18:00", "2026-12-10T09:00", "2026-12-14T09:00"), choices.map { said(it.until) })
		assertEquals(listOf("18:00", "Thu 09:00", "Mon 09:00"), choices.map { it.said })
	}

	@Test
	fun evening() {
		val choices = Snooze.choices(at("2026-12-09T17:20"))
		assertEquals("2026-12-09T21:00", said(choices.first().until))
		assertEquals(listOf("Tomorrow", "Next week"), Snooze.choices(at("2026-12-09T21:30")).map { it.name })
		// three hours on would be tomorrow
		assertEquals("Tomorrow", Snooze.choices(at("2026-12-09T20:59")).first().name)
	}

	@Test
	fun nextWeekFromMonday() {
		assertEquals(LocalDate.parse("2026-12-14"), Snooze.nextWeek(LocalDate.parse("2026-12-07")))
		assertEquals(LocalDate.parse("2026-12-14"), Snooze.nextWeek(LocalDate.parse("2026-12-13")))
	}

	@Test
	fun pickedDay() {
		val now = at("2026-12-09T14:30")
		assertEquals("2026-12-24T09:00", said(Snooze.onDay(LocalDate.parse("2026-12-24"), now)))
		// today: the evening
		assertEquals("2026-12-09T18:00", said(Snooze.onDay(LocalDate.parse("2026-12-09"), now)))
	}

	@Test
	fun untilSaid() {
		val now = at("2026-12-09T14:30")
		assertEquals("Snoozed until 18:00", Snooze.until(at("2026-12-09T18:00").toInstant().toEpochMilli(), now))
		assertEquals("Snoozed until Fri 09:00", Snooze.until(at("2026-12-11T09:00").toInstant().toEpochMilli(), now))
		assertEquals("Snoozed until Dec 24", Snooze.until(at("2026-12-24T09:00").toInstant().toEpochMilli(), now))
	}
}
