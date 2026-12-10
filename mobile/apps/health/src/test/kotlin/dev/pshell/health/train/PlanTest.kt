package dev.pshell.health.train

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class PlanTest {
	private val lib = TestData.library
	private val today = LocalDate.parse("2026-12-10")
	private val home = Profile(
		sex = "male", born = "1990-05-01", weight = 78.4, height = 182.0, equipment = listOf("dumbbells:2-24", "bench", "pullup_bar"),
		goal = "muscle", days = 4, minutes = 40,
	)
	private val levels = Leveling.start(home)

	@Test
	fun fourDaysAtHome() {
		val plan = PlanEngine.build(home, levels, lib, today)
		assertEquals(listOf("mon", "wed", "thu", "sat"), plan.split.keys.toList())
		assertEquals("Legs and core", plan.split["wed"]!!.name)
		for (day in plan.split.values) {
			assertTrue(day.exercises.size in 5..6)
			for (e in day.exercises) assertTrue(e.id, lib[e.id]!!.fits(home.have))
			assertEquals(day.exercises.size, day.exercises.map { it.id }.toSet().size)
		}
		val squat = plan.split["wed"]!!.exercises.first()
		assertEquals(Group.LEGS, squat.group)
		assertTrue(plan.split.values.flatMap { it.exercises }.all { it.kg <= 24.0 })
		val compound = plan.split["mon"]!!.exercises.first { lib[it.id]!!.compound && !lib[it.id]!!.bodyweight }
		assertEquals(4, compound.sets)
		assertEquals(10, compound.reps)
	}

	@Test
	fun recordShapeRoundTrips() {
		val plan = PlanEngine.build(home, levels, lib, today)
		val back = Plan.of(TestData.fields(plan.fields()), lib)!!
		assertEquals(plan, back)
		val first = TestData.fields(plan.fields())["split"]!!.obj()["mon"]!!.obj()["exercises"]!!.let { (it as kotlinx.serialization.json.JsonArray)[0].obj() }
		assertTrue(listOf("id", "sets", "reps", "kg").all { it in first })
	}

	@Test
	fun kneeLimitKeepsDeepLungesOut() {
		val plan = PlanEngine.build(home.copy(limits = listOf("knee-left")), levels, lib, today)
		val names = plan.split.values.flatMap { it.exercises }.map { lib[it.id]!!.name.lowercase() }
		assertTrue(names.none { "lunge" in it || "split squat" in it || "pistol" in it || "jump" in it })
	}

	@Test
	fun bodyWeightOnly() {
		val p = home.copy(equipment = emptyList(), days = 3, minutes = 30)
		val plan = PlanEngine.build(p, Leveling.start(p), lib, today)
		assertEquals(3, plan.split.size)
		for (e in plan.split.values.flatMap { it.exercises }) {
			assertTrue(e.id, lib[e.id]!!.fits(emptySet()))
			assertEquals(0.0, e.kg, 0.0)
		}
	}

	@Test
	fun targetsBySex() {
		val male = Targets.of(home, today)
		val female = Targets.of(home.copy(sex = "female", weight = 62.0, height = 168.0), today)
		assertNotNull(male.kcal)
		// BMR 10*78.4 + 6.25*182 - 5*36 + 5 = 1746.5; × 1.3 = 2270.5, + 4 × 40 min training a week
		// spread over the days (134.4), + 10 % for muscle (240.5) = 2645.4
		assertEquals(2650, male.kcal)
		assertEquals(140, male.protein)
		assertTrue(female.kcal!! < male.kcal!!)
		assertEquals(null, Targets.of(Profile(), today).kcal)
	}

	@Test
	fun startWeightsFollowSexAndCap() {
		val press = lib["Dumbbell_Bench_Press"]!!
		val m = StartWeights.kg(press, home, 1)
		val f = StartWeights.kg(press, home.copy(sex = "female", weight = 62.0), 1)
		assertTrue(m > f)
		assertEquals(0.0, m % 2.0, 0.0)
		assertTrue(StartWeights.kg(lib["Barbell_Squat"]!!, home, 10) > 30)
		assertEquals(0.0, StartWeights.kg(lib["Pushups"]!!, home, 5), 0.0)
	}

	@Test
	fun weightGoesUpAfterTwoCleanSessions() {
		val plan = PlanEngine.build(home, levels, lib, today)
		val day = plan.split["mon"]!!
		val weighted = day.exercises.first { it.kg > 0 }
		val one = mapOf("ses:1000" to TestData.fields(TestData.session(day)))
		assertTrue(Progression.steps(plan, one, lib, home).none { it.id == weighted.id })
		val two = one + ("ses:2000" to TestData.fields(TestData.session(day)))
		val step = Progression.steps(plan, two, lib, home).first { it.id == weighted.id }
		assertEquals(weighted.kg + 2.0, step.to.kg, 0.0)
		val next = Progression.apply(plan, listOf(step))
		// the old sessions do not count for the new weight
		assertTrue(Progression.steps(next, two, lib, home).none { it.id == weighted.id })
		val dirty = one + ("ses:2000" to TestData.fields(TestData.session(day, clean = false)))
		assertTrue(Progression.steps(plan, dirty, lib, home).isEmpty())
	}

	@Test
	fun atTheHeaviestDumbbellRepsGoUp() {
		val e = PlanExercise("Dumbbell_Bench_Press", 4, 10, 24.0, Group.CHEST)
		val next = Progression.next(e, lib, home)!!
		assertEquals(24.0, next.kg, 0.0)
		assertEquals(12, next.reps)
	}
}
