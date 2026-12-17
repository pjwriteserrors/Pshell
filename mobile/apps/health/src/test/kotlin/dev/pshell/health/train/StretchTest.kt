package dev.pshell.health.train

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

/** docs/health-stretching.md: picked days, focus, posture, warm-up and cool-down, extra sessions, checks. */
class StretchTest {
	private val lib = TestData.library
	private val today = LocalDate.parse("2026-12-10")
	private val gym = Profile(sex = "male", born = "1990-05-01", weight = 78.0, height = 182.0, equipment = listOf("gym"), goal = "muscle", days = 4, minutes = 45)
	private val levels = Leveling.start(gym).let { l -> l.copy(groups = Group.entries.associateWith { GroupLevel(level = 5) }) }

	@Test
	fun newExercisesAreInTheLibrary() {
		for (id in listOf("PS_Chin_Tuck", "PS_Wall_Slide", "PS_Prone_YTW", "PS_RKC_Plank", "PS_Hip_Flexor_Glute", "PS_Bird_Dog", "PS_Doorway_Chest_Stretch")) assertNotNull(id, lib[id])
	}

	@Test
	fun pickedDaysAvoidTheSameMusclesBackToBack() {
		val p = gym.copy(weekdays = listOf("mon", "tue", "wed"), days = 3)
		val week = PlanEngine.schedule(p, levels)
		assertEquals(listOf("mon", "tue", "wed"), week.map { it.first })
		assertEquals(3, week.map { it.second }.toSet().size)
		val plan = PlanEngine.build(p, levels, lib, today)
		assertEquals(setOf("mon", "tue", "wed"), plan.split.keys)
	}

	@Test
	fun focusAddsSetsAndAnExercise() {
		val plain = PlanEngine.build(gym, levels, lib, today)
		val legs = PlanEngine.build(gym.copy(focus = listOf("legs")), levels, lib, today)
		fun sets(plan: Plan, g: Group) = plan.split.values.flatMap { it.exercises }.filter { it.group == g }.sumOf { it.sets }
		assertTrue(sets(legs, Group.LEGS) > sets(plain, Group.LEGS) + 2)
		assertTrue(legs.split.values.flatMap { it.exercises }.any { it.tag == "focus" })
		// the big lifts of the other groups keep their sets
		val bench = plain.split.values.flatMap { it.exercises }.filter { it.group == Group.CHEST && lib[it.id]!!.compound }
		val bench2 = legs.split.values.flatMap { it.exercises }.filter { it.group == Group.CHEST && lib[it.id]!!.compound }
		assertEquals(bench.sumOf { it.sets }, bench2.sumOf { it.sets })
	}

	@Test
	fun manyFocusGroupsStaySessions() {
		val all = PlanEngine.build(gym.copy(focus = listOf("legs", "glutes", "arms", "chest", "back")), levels, lib, today)
		for (day in all.split.values) {
			assertTrue(day.exercises.count { it.tag == "focus" && gym.minutes > 0 } >= 1)
			assertTrue(day.exercises.size <= 8 + 2)
		}
	}

	@Test
	fun postureSwapsKeepTheGroup() {
		val plan = PlanEngine.build(gym.copy(posture = listOf("lordosis", "head")), levels, lib, today)
		val all = plan.split.values.flatMap { it.exercises }
		assertTrue(all.any { it.id in setOf("Dead_Bug", "PS_RKC_Plank", "PS_Bird_Dog") })
		assertTrue(all.any { it.id == "Face_Pull" && it.tag == "posture" })
		for (day in plan.split.values) assertEquals(day.exercises.size, day.exercises.map { it.id }.toSet().size)
	}

	@Test
	fun warmupMovesAndCooldownHolds() {
		val p = gym.copy(posture = listOf("head"))
		val day = PlanEngine.build(p, levels, lib, today).split.values.first()
		val warm = Stretch.warmup(day, p, lib, longer = false)
		assertTrue(warm.isNotEmpty())
		assertTrue(warm.none { it.hold })
		assertEquals("ramp", warm.last().tag)
		assertTrue(warm.any { it.id == "PS_Chin_Tuck" })
		val cool = Stretch.cooldown(day, p, lib)
		assertTrue(cool.isNotEmpty() && cool.all { it.hold && it.tag == "cool" })
		val off = p.copy(features = Features(mapOf("stretch" to false)))
		assertTrue(Stretch.warmup(day, off, lib, false).isEmpty())
		assertTrue(Stretch.cooldown(day, off, lib).isEmpty())
	}

	@Test
	fun extraSessionsOnRestDays() {
		val p = gym.copy(extras = listOf(Extra(1, "rest", emptyList(), 1, "auto", 15, "")), posture = listOf("lordosis"))
		val plan = PlanEngine.build(p, levels, lib, today)
		val rest = (0L..6L).map { today.plusDays(it) }.first { plan.day(it) == null }
		val training = (0L..6L).map { today.plusDays(it) }.first { plan.day(it) != null }
		assertNotNull(Stretch.extraOn(rest, p, plan))
		assertNull(Stretch.extraOn(training, p, plan))
		val items = Stretch.session(Stretch.extraOn(rest, p, plan)!!, p, lib, emptyMap())
		assertTrue(items.size >= 5)
		assertEquals("PS_Hip_Flexor_Glute", items.first().id)
	}

	@Test
	fun straightFromTheChecks() {
		val checks = listOf(Posture.Check(1, 7.5, false), Posture.Check(2, 6.0, false))
		val q = Posture.straight(checks)
		assertTrue(q > 0.15f && q < 0.3f)
		assertEquals(1f, Posture.straight(listOf(Posture.Check(1, 7.5, false), Posture.Check(2, 2.0, true))))
		assertFalse(Posture.straight(emptyList()) > 0f)
	}
}
