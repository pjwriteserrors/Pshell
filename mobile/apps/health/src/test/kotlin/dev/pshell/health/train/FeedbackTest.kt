package dev.pshell.health.train

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class FeedbackTest {
	private val lib = TestData.library
	// a Wednesday: legs
	private val today = LocalDate.parse("2026-12-09")
	private val profile = Profile(sex = "male", weight = 78.0, height = 182.0, born = "1990", equipment = listOf("dumbbells", "bench", "pullup_bar"), goal = "muscle", days = 4, minutes = 35)
	private val plan = PlanEngine.build(profile, Leveling.start(profile), lib, LocalDate.parse("2026-11-30"))

	private fun decide(tags: Set<String>, muscles: Set<String> = emptySet(), vitals: Vitals = Vitals(), history: List<Feeling> = emptyList(), headaches: Set<String> = emptySet()) =
		FeedbackRules.decide(tags, muscles, vitals, history, plan, today, headaches)

	@Test
	fun aHeadacheOnceKeepsThePlan() {
		val d = decide(setOf(Tags.HEADACHE))
		assertEquals("none", d.change)
		assertTrue(d.effect.warmup)
		assertTrue(d.why.startsWith("A headache once is fine."))
	}

	@Test
	fun aHeadacheAgainMakesTodayLighter() {
		val d = decide(setOf(Tags.HEADACHE), headaches = setOf("2026-12-07"))
		assertEquals("today", d.change)
		assertTrue(d.effect.kg < 1.0)
	}

	@Test
	fun soreLegsOnceAreNormal() {
		val d = decide(setOf(Tags.SORE), setOf("legs"))
		assertEquals("none", d.change)
	}

	@Test
	fun soreLegsThirdTimeWithLowHrvSwapsTheDay() {
		val history = listOf(Feeling("2026-12-05", setOf(Tags.SORE), setOf("legs")), Feeling("2026-12-07", setOf(Tags.SORE), setOf("legs", "glutes")))
		val d = decide(setOf(Tags.SORE), setOf("legs"), Vitals(sleep = 310, hrv = 38.0, hrvBase = 52.0, resting = 61.0, restingBase = 58.0, watch = true), history)
		assertEquals("today", d.change)
		assertEquals("thu", d.effect.swap)
		assertEquals("Pull today, legs and core on Thursday", d.what)
		assertTrue(d.why, d.why.startsWith("Legs sore for the third session in a row, short night and HRV is low."))
		val today = FeedbackRules.apply(plan.day(this.today), d.effect, plan, lib)!!
		assertEquals("Pull", today.name)
		assertTrue(today.groups().none { it == Group.LEGS })
	}

	@Test
	fun illMeansRest() {
		val d = decide(setOf(Tags.ILL, Tags.HEADACHE))
		assertEquals("today", d.change)
		assertTrue(d.effect.rest)
		assertEquals(null, FeedbackRules.apply(plan.day(today), d.effect, plan, lib))
	}

	@Test
	fun littleTimeShortensToday() {
		val d = decide(setOf(Tags.LITTLE_TIME))
		assertEquals("today", d.change)
		val short = FeedbackRules.apply(plan.day(today), d.effect, plan, lib)!!
		assertTrue(short.exercises.size < plan.day(today)!!.exercises.size)
		assertTrue(short.exercises.all { it.sets <= 2 })
	}

	@Test
	fun tiredOftenChangesTheBlock() {
		val history = listOf("2026-11-28", "2026-12-01", "2026-12-04", "2026-12-07").map { Feeling(it, setOf(Tags.TIRED), emptySet()) }
		val d = decide(setOf(Tags.TIRED, Tags.SLEPT_BADLY), vitals = Vitals(sleep = 320), history = history)
		assertEquals("block", d.change)
		assertEquals(0.9, d.effect.volume, 0.0)
	}

	@Test
	fun noWatchEnteredValuesCount() {
		val d = decide(setOf(Tags.TIRED), vitals = Vitals(sleep = 300, quality = "bad"))
		assertEquals("today", d.change)
	}

	@Test
	fun volumeTakesSetsFromTheBiggest() {
		val day = PlanDay("x", listOf(PlanExercise("Goblet_Squat", 4, 10, 16.0, Group.LEGS), PlanExercise("Plank", 3, 30, 0.0, Group.CORE, hold = true)))
		val lighter = FeedbackRules.apply(day, Effect(volume = 0.7), null, lib)!!
		assertEquals(listOf(2, 3), lighter.exercises.map { it.sets })
	}
}
