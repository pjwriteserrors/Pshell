package dev.pshell.health.train

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoachingTest {
	private val squat = Coaching.Step("squat", "Goblet squat", 3, 10, 12.0, false, 60, listOf(10 to 12.0, 10 to 12.0, 10 to 12.0))
	private val rdl = Coaching.Step("rdl", "Romanian deadlift", 4, 10, 16.0, false, 90, listOf(10 to 16.0, 10 to 16.0))
	private val lunge = Coaching.Step("lunge", "Walking lunges", 3, 12, 0.0, false, 60, emptyList())
	private val plank = Coaching.Step("plank", "Plank", 3, 45, 0.0, true, 45, emptyList())

	private fun view(index: Int = 1, restLeft: Long = 0, hr: Int? = 128, restTotal: Int = 0) =
		Coaching.View("1796900000000", "Legs and core", 1796900000000, listOf(squat, rdl, lunge, plank), index, 10, 16.0, restLeft, hr, true, restTotal)

	@Test
	fun thePayloadTheShellShows() {
		val p = view(restLeft = 52_000).payload()
		assertEquals("Romanian deadlift", p["name"])
		assertEquals(1, p["index"])
		assertEquals(4, p["total"])
		assertEquals(2, p["set"])
		assertEquals(4, p["sets"])
		assertEquals(52_000L, p["rest_ms"])
		assertEquals(90, p["rest_total"])
		assertEquals(128, p["hr"])
		assertEquals(5, p["done_sets"])
		assertEquals(13, p["total_sets"])
		assertEquals(mapOf("name" to "Walking lunges", "sets" to 3, "reps" to 12, "kg" to 0.0, "hold" to false), p["next"])
		assertEquals(listOf(mapOf("reps" to 10, "kg" to 16.0), mapOf("reps" to 10, "kg" to 16.0)), p["logged"])
		assertEquals(true, p["playlist"])
	}

	@Test
	fun noHeartRateIsLeftOutAndPlusThirtyCounts() {
		val p = view(hr = null, restTotal = 120).payload()
		assertFalse("hr" in p)
		assertEquals(120, p["rest_total"])
	}

	@Test
	fun nextSkipsWhatIsDoneAndWrapsAround() {
		assertEquals("Walking lunges", view(index = 1).next?.name)
		assertEquals("Romanian deadlift", view(index = 3).next?.name)
		val allDone = Coaching.View("1", "", 0, listOf(squat), 0, 10, 0.0, 0, null, false)
		assertNull(allDone.next)
		assertNull(allDone.payload()["next"])
	}

	@Test
	fun theWatchLine() {
		val resting = view(restLeft = 52_000).watchLine()!!
		assertTrue(resting.playing)
		assertEquals("Rest · Romanian deadlift 3/4", resting.title)
		assertEquals("128 bpm", resting.artist)
		assertEquals(90, resting.duration)
		assertEquals(38, resting.position)
		val working = view(hr = null).watchLine()!!
		assertFalse(working.playing)
		assertEquals("Romanian deadlift 3/4 · 10 · 16 kg", working.title)
		assertEquals("Legs and core", working.artist)
		assertEquals(0, working.duration)
		// a rest longer than planned (+30 s) still fits its bar
		assertEquals(110, view(restLeft = 110_000).watchLine()!!.duration)
		assertNull(Coaching.View("1", "", 0, emptyList(), 0, 0, 0.0, 0, null, false).watchLine())
	}

	@Test
	fun holdsAndShortNames() {
		assertEquals("45 s", Coaching.amount(45, 0.0, true))
		assertEquals("8 · 22.5 kg", Coaching.amount(8, 22.5, false))
		assertEquals("Romanian deadlift", Coaching.short("Romanian deadlift"))
		assertEquals("Single-leg Romanian", Coaching.short("Single-leg Romanian deadlift", 20))
		assertEquals("Supercalifragilisti…", Coaching.short("Supercalifragilisticexpialidocious", 20))
	}

	@Test
	fun theWatchButtonsAndThePcsActions() {
		assertTrue(Coaching.button("play"))
		assertTrue(Coaching.button("pause"))
		assertTrue(Coaching.button("next"))
		assertFalse(Coaching.button("previous"))
		assertFalse(Coaching.button("volup"))
		assertEquals(Coaching.Action.MORE, Coaching.Action.of("more"))
		assertNull(Coaching.Action.of("dance"))
	}

	@Test
	fun aPauseHoldsTheRestAndTellsTheCoaches() {
		val v = Coaching.View("1", "Legs and core", 0, listOf(squat, rdl), 1, 10, 16.0, 52_000, 120, false, 90, paused = true, pausedFor = 30_000)
		val p = v.payload()
		assertEquals(true, p["paused"])
		assertEquals(30_000L, p["paused_ms"])
		assertEquals(52_000L, p["rest_ms"])
		val line = v.watchLine()!!
		assertFalse(line.playing)
		assertEquals("Paused · Romanian deadlift 3/4", line.title)
		assertFalse("paused" in view().payload())
		assertEquals(Coaching.Action.PAUSE, Coaching.Action.of("pause"))
		assertEquals(Coaching.Action.RESUME, Coaching.Action.of("resume"))
	}

	@Test
	fun theTimeTrainedLeavesThePausesOut() {
		val start = 1_796_900_000_000L
		assertEquals(45, activeMinutes(start, TestData.fields(mapOf("end" to start + 60 * 60_000L, "paused_ms" to 15 * 60_000L))))
		assertEquals(60, activeMinutes(start, TestData.fields(mapOf("end" to start + 60 * 60_000L))))
		assertEquals(0, activeMinutes(start, TestData.fields(emptyMap())))
	}
}
