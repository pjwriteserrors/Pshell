package dev.pshell.health.train

import dev.pshell.health.train.TestData.apply
import dev.pshell.health.train.TestData.fields
import dev.pshell.lib.core.num
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime

class BodyTest {
	private fun records(vararg days: Pair<String, Map<String, Any?>>): Map<String, Fields> =
		days.associate { (date, values) -> "measure:$date" to fields(values) }

	@Test
	fun measuresAreTheDesignedOnes() {
		assertEquals(19, Measures.ALL.size)
		assertEquals(15, Measures.STEPS.size)
		// a pair is one step, left first
		val biceps = Measures.STEPS.first { s -> s.any { it.key == "biceps_l" } }
		assertEquals(listOf("biceps_l", "biceps_r"), biceps.map { it.key })
		assertEquals(listOf("biceps_flexed"), Measures.STEPS.first { s -> s.any { it.key == "biceps_flexed" } }.map { it.key })
		assertEquals("Thigh right", Measures.label(Measures["thigh_r"]!!))
		assertEquals(35.5, Measures.round(Measures["biceps_l"]!!, 35.4), 1e-9)
		assertEquals(78.4, Measures.round(Measures["weight"]!!, 78.43), 1e-9)
	}

	@Test
	fun currentIsTheLatestAndChangeSinceTheFirst() {
		val body = Body(records(
			"2026-10-01" to mapOf("waist" to 87.0, "weight" to 76.3),
			"2026-11-02" to mapOf("waist" to 85.5),
			"2026-12-07" to mapOf("waist" to 84.0, "chest" to 101.0, "weight" to 78.4),
		))
		assertEquals(84.0, body.current("waist")!!, 1e-9)
		assertEquals(-3.0, body.change("waist")!!, 1e-9)
		assertEquals(2.1, body.change("weight")!!, 1e-9)
		// one measurement: no change yet
		assertNull(body.change("chest"))
		assertEquals("2026-12-07", body.last)
		assertEquals(3, body.count)
		// between two days: the latest value on or before each
		assertEquals(-1.5, body.change("waist", "2026-10-01", "2026-11-10")!!, 1e-9)
		assertEquals(listOf("waist" to -3.0), body.top(3).map { it.first.key to it.second })
	}

	@Test
	fun theProfileStandsInUntilMeasured() {
		val profile = mapOf("profile" to fields(mapOf("weight" to 80.0, "height" to 182.0, "measures" to mapOf("arm" to 34.0, "chest" to 99.0))))
		val body = Body(profile)
		assertEquals(80.0, body.current("weight")!!, 1e-9)
		assertEquals(34.0, body.current("biceps_l")!!, 1e-9)
		assertNull(body.change("weight"))
		assertNull(body.last)
		val measured = Body(profile + records("2026-12-01" to mapOf("weight" to 79.0)))
		assertEquals(79.0, measured.current("weight")!!, 1e-9)
	}

	@Test
	fun savingKeepsTheProfileInStep() {
		val start = mapOf("profile" to fields(mapOf("weight" to 80.0, "measures" to mapOf("chest" to 99.0))))
		val puts = Body.save(start, "2026-12-10", mapOf("weight" to 78.44, "biceps_l" to 35.5, "neck" to 39.0))
		assertEquals("measure:2026-12-10", puts[0].id)
		assertEquals(mapOf("weight" to 78.44, "biceps_l" to 35.5, "neck" to 39.0), puts[0].fields)
		val after = apply(start, puts)
		assertEquals(78.44, after.getValue("profile")["weight"].num!!, 1e-9)
		val measures = after.getValue("profile")["measures"] as kotlinx.serialization.json.JsonObject
		assertEquals(35.5, measures["arm"].num!!, 1e-9)
		assertEquals(99.0, measures["chest"].num!!, 1e-9)
		// the engine reads the new weight
		assertEquals(78.44, Profile.of(after["profile"]).weight!!, 1e-9)
		// a value for an earlier day than the latest leaves the profile alone
		val older = Body.save(after, "2026-12-01", mapOf("weight" to 81.0))
		assertEquals(1, older.size)
		// the same day again merges into its record
		val again = apply(after, Body.save(after, "2026-12-10", mapOf("waist" to 84.0)))
		assertEquals(4, again.getValue("measure:2026-12-10").size)
	}

	@Test
	fun settingsRoundTrip() {
		val d = BodySettings.of(null)
		assertEquals("weekly", d.photos)
		assertEquals(DayOfWeek.SUNDAY, d.day)
		assertEquals(4, d.measureWeeks)
		val s = BodySettings(photos = "monthly", day = DayOfWeek.MONDAY, time = LocalTime.of(7, 30), poses = listOf("front", "back"), timer = false, nas = false, measureWeeks = 2)
		assertEquals(s, BodySettings.of(fields(mapOf("body" to s.fields()))))
		// nonsense falls back
		assertEquals(d, BodySettings.of(fields(mapOf("body" to mapOf("photos" to "daily", "day" to "x", "time" to "25:00", "measure_weeks" to 3)))))
	}

	@Test
	fun photoDays() {
		val s = BodySettings(day = DayOfWeek.SUNDAY, time = LocalTime.of(9, 0))
		// Thu 2026-12-10 → Sun 13th
		val now = LocalDateTime.of(2026, 12, 10, 19, 0)
		assertEquals(LocalDateTime.of(2026, 12, 13, 9, 0), Schedule.nextPhoto(now, s, null))
		// Sunday after nine: the next week
		assertEquals(LocalDateTime.of(2026, 12, 20, 9, 0), Schedule.nextPhoto(LocalDateTime.of(2026, 12, 13, 9, 1), s, null))
		// taken on Saturday: not again the next morning
		assertEquals(LocalDateTime.of(2026, 12, 20, 9, 0), Schedule.nextPhoto(LocalDateTime.of(2026, 12, 12, 20, 0), s, LocalDate.of(2026, 12, 12)))
		// monthly: the first Sunday of a month
		val monthly = s.copy(photos = "monthly")
		assertEquals(LocalDateTime.of(2027, 1, 3, 9, 0), Schedule.nextPhoto(now, monthly, null))
		assertNull(Schedule.nextPhoto(now, s.copy(photos = "off"), null))
	}

	@Test
	fun measureReminders() {
		val s = BodySettings(day = DayOfWeek.SUNDAY, time = LocalTime.of(9, 0), measureWeeks = 4)
		val now = LocalDateTime.of(2026, 12, 10, 19, 0)
		// never measured: the next chosen day
		assertEquals(LocalDateTime.of(2026, 12, 13, 9, 0), Schedule.nextMeasure(now, s, null))
		// measured Sun Nov 29: four weeks on is Sun Dec 27
		assertEquals(LocalDateTime.of(2026, 12, 27, 9, 0), Schedule.nextMeasure(now, s, LocalDate.of(2026, 11, 29)))
		// every 2 weeks from Dec 6: Dec 20
		assertEquals(LocalDateTime.of(2026, 12, 20, 9, 0), Schedule.nextMeasure(now, s.copy(measureWeeks = 2), LocalDate.of(2026, 12, 6)))
		// overdue: the next chosen day
		assertEquals(LocalDateTime.of(2026, 12, 13, 9, 0), Schedule.nextMeasure(now, s, LocalDate.of(2026, 9, 1)))
	}

	@Test
	fun photoNamesAndTheNasFolder() {
		assertEquals("2026-12-07-front.jpg", PhotoNames.name("2026-12-07", "front"))
		assertEquals("2026-12-07" to "side", PhotoNames.parse("2026-12-07-side.jpg"))
		assertNull(PhotoNames.parse("2026-12-07-top.jpg"))
		assertNull(PhotoNames.parse("IMG_0001.jpg"))
		assertNull(PhotoNames.parse(".2026-12-07-front.jpg.part"))
		assertEquals("/Health/lu/Progress photos", PhotoNames.folder("lu"))
		assertEquals("/Health/lu/Progress photos/2026-12-07-back.jpg", PhotoNames.nasPath("lu", "2026-12-07", "back"))
		// one folder per account, whatever its name
		assertEquals("/Health/a_b/Progress photos", PhotoNames.folder("a/b"))
		assertTrue(PhotoNames.folder("..").startsWith("/Health/user/"))
	}
}
