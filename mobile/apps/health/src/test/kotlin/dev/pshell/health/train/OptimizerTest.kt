package dev.pshell.health.train

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class OptimizerTest {
	private val lib = TestData.library
	private val today = LocalDate.parse("2026-12-10")
	private val now = today.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli() + 8 * 3_600_000L
	// target 2 650 kcal (the average day); 75 % = 1 987
	private val profile = Profile(sex = "male", born = "1990-05-01", weight = 78.4, height = 182.0, equipment = listOf("dumbbells", "bench", "pullup_bar"), goal = "muscle", days = 4, minutes = 40)
	private val levels = Leveling.start(profile)
	private val plan = PlanEngine.build(profile, levels, lib, LocalDate.parse("2026-12-01"))

	private fun days(n: Int, make: (Int) -> DayFacts): Map<String, DayFacts> = (1..n).associate { back ->
		val d = today.minusDays(back.toLong()).toString()
		d to make(back).copy(date = d)
	}

	private fun input(days: Map<String, DayFacts>, changes: List<Change> = emptyList(), plan: Plan? = this.plan, feelings: List<Feeling> = emptyList(), sessions: Map<String, Fields> = emptyMap(), t: LocalDate = today) =
		Optimizer.Input(t, profile, plan, levels, lib, changes, feelings, days, sessions, emptyMap(), emptySet(), now)

	@Test
	fun eatingTooLittleForSixDaysLowersVolume() {
		val review = Optimizer.review(input(days(7) { DayFacts("", kcal = 1700.0) }))
		val c = review.added.single { it.key == "food_low" }
		assertEquals("Volume −10 % for 2 weeks", c.what)
		assertEquals("Under 1900 kcal for 7 days in a row", c.why)
		assertEquals("2026-12-24", c.until)
		assertEquals(0.9, c.effect.volume, 0.0)
	}

	@Test
	fun fiveLowDaysAreNotEnough() {
		val review = Optimizer.review(input(days(7) { back -> DayFacts("", kcal = if (back == 6) 2800.0 else 1700.0) }))
		assertTrue(review.added.none { it.key == "food_low" })
	}

	@Test
	fun theChangeStaysUntilFoodIsClearlyBack() {
		val active = Change("chg:1", "food_low", "Volume −10 % for 2 weeks", "x", "block", "2026-12-20", effect = Effect(volume = 0.9))
		// 80 %: out of the low zone, but not clearly back
		val middle = Optimizer.review(input(days(7) { DayFacts("", kcal = 2120.0) }, listOf(active)))
		assertTrue(middle.ended.isEmpty())
		assertTrue(middle.added.none { it.key == "food_low" })
		val back = Optimizer.review(input(days(7) { DayFacts("", kcal = 2600.0) }, listOf(active)))
		assertEquals(setOf("chg:1"), back.ended.keys)
	}

	@Test
	fun anUndoneRuleRests() {
		val undone = Change("chg:${now - 2 * 86_400_000L}", "food_low", "Volume −10 % for 2 weeks", "x", "block", "2026-12-22", undone = true)
		val review = Optimizer.review(input(days(7) { DayFacts("", kcal = 1700.0) }, listOf(undone)))
		assertTrue(review.added.none { it.key == "food_low" })
	}

	@Test
	fun lowHrvHoldsProgression() {
		val facts = days(30) { back -> DayFacts("", hrv = if (back <= 7) 40.0 else 55.0) }
		val day = plan.split["mon"]!!
		val sessions = mapOf("ses:1" to TestData.fields(TestData.session(day)), "ses:2" to TestData.fields(TestData.session(day)))
		val review = Optimizer.review(input(facts, sessions = sessions))
		assertNotNull(review.added.single { it.key == "hrv_low" })
		assertTrue(review.added.none { it.key.startsWith("progress:") })
		assertNull(review.plan)
		val normal = Optimizer.review(input(days(30) { DayFacts("", hrv = 55.0) }, sessions = sessions))
		assertTrue(normal.added.any { it.key.startsWith("progress:") })
		assertEquals(plan.version + 1, normal.plan!!.version)
		assertNotNull(normal.added.first { it.key.startsWith("progress:") }.before)
	}

	@Test
	fun theSplitChangesOnlyAtTheEndOfABlock() {
		val early = Optimizer.review(input(emptyMap()))
		assertNull(early.plan)
		val later = today.plusWeeks(4)
		val end = Optimizer.review(input(emptyMap(), t = later))
		assertNotNull(end.plan)
		assertEquals(later.toString(), end.plan!!.start)
		assertEquals("block", end.added.single().key)
	}

	@Test
	fun skippedDaysMeanFewerDaysNextBlock() {
		val later = today.plusWeeks(4)
		val inp = input(emptyMap(), t = later).copy(trained = mapOf(later.minusDays(2).toString() to setOf(Group.CHEST)))
		val end = Optimizer.review(inp)
		assertEquals(3, end.plan!!.split.size)
		assertTrue(end.added.single().why.startsWith("3 days instead of 4"))
	}

	@Test
	fun warningSignsDoNotWaitForTheBlock() {
		val feelings = listOf("2026-12-07", "2026-12-08", "2026-12-09").map { Feeling(it, setOf(Tags.ILL), emptySet()) }
		val review = Optimizer.review(input(emptyMap(), feelings = feelings))
		val ill = review.added.single { it.key == "ill" }
		assertEquals("2026-12-17", ill.until)
		val effect = Optimizer.effect(listOf(ill), today)
		assertEquals(0.7, effect.volume, 0.0)
	}
}
