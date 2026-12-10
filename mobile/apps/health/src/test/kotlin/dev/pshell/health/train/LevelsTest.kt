package dev.pshell.health.train

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class LevelsTest {
	private val lib = TestData.library
	private val today = LocalDate.parse("2026-12-10")

	@Test
	fun ranks() {
		assertEquals("Iron Athlete II", Leveling.rank(24))
		assertEquals("Bronze Mover III", Leveling.rank(9))
		assertEquals("Rookie I", Leveling.rank(1))
	}

	@Test
	fun variantFollowsTheLevel() {
		val pushUps = Ladders.byKey("push_ups")!!
		val v = Ladders.variants(pushUps, 6, lib, emptySet(), emptyList())!!
		assertEquals("Push-Up_Wide", v.default.id)
		assertEquals(listOf(1, 3), v.easier.map { it.level })
		assertEquals(listOf(7, 10), v.harder.map { it.level })
		assertEquals("Diamond push-ups", Ladders.label(v.harder.last(), lib))
	}

	@Test
	fun limitsRuleOutVariants() {
		val lunge = Ladders.byKey("lunge")!!
		val usable = Ladders.usable(lunge, lib, setOf(Equipment.DUMBBELLS), listOf("knee-left"))
		assertTrue(usable.none { "Lunge" in it.id || "Split" in it.id })
		assertTrue(usable.any { it.id == "Dumbbell_Step_Ups" })
	}

	@Test
	fun cleanSetsRaiseTheLevelAndGiveAnUnlock() {
		val levels = Levels(mapOf(Group.CHEST to GroupLevel(1, 80, best = 1)))
		val session = TestData.fields(mapOf("exercises" to listOf(mapOf(
			"id" to "Pushups", "target" to mapOf("sets" to 3, "reps" to 10, "kg" to 0),
			"sets" to listOf(mapOf("reps" to 10, "kg" to 0), mapOf("reps" to 10, "kg" to 0), mapOf("reps" to 7, "kg" to 0)),
		))))
		val points = Leveling.pointsOf(session, lib)
		assertEquals(23, points[Group.CHEST])
		val (next, events) = Leveling.award(levels, session, lib, today.toString())
		assertEquals(2, next.level(Group.CHEST))
		assertEquals(1, next.unlocks)
		assertEquals(1, events.size)
		assertEquals("2026-12-10", next.of(Group.CHEST).last)
	}

	@Test
	fun regainedLevelGivesNoNewUnlock() {
		val levels = Levels(mapOf(Group.CHEST to GroupLevel(1, 95, best = 3, fell = 3)))
		val session = TestData.fields(mapOf("exercises" to listOf(mapOf("id" to "Pushups", "sets" to listOf(mapOf("reps" to 10))))))
		val (next, _) = Leveling.award(levels, session, lib, today.toString())
		assertEquals(2, next.level(Group.CHEST))
		assertEquals(0, next.unlocks)
		assertEquals(3, next.of(Group.CHEST).fell)
	}

	private fun plan() = Plan("2026-11-01", 4, mapOf(
		"wed" to PlanDay("Legs", listOf(PlanExercise("Bodyweight_Squat", 3, 10, 0.0, Group.LEGS))),
	), "test")

	@Test
	fun skippedDaysCostLevels() {
		val levels = Levels(mapOf(Group.LEGS to GroupLevel(3, 300, "2026-11-30", 3)), settled = "2026-11-30")
		// Wednesdays 2 and 9 December skipped
		val (next, events) = Leveling.settle(levels, plan(), emptyMap(), emptySet(), today, true)
		assertEquals(220, next.of(Group.LEGS).points)
		assertEquals(2, next.level(Group.LEGS))
		assertEquals(3, next.of(Group.LEGS).fell)
		assertEquals("2 legs days skipped", events.single().why)
		assertEquals("2026-12-09", next.settled)
	}

	@Test
	fun illDaysDoNotCount() {
		val levels = Levels(mapOf(Group.LEGS to GroupLevel(3, 300, "2026-11-30", 3)), settled = "2026-11-30")
		val (next, events) = Leveling.settle(levels, plan(), emptyMap(), setOf("2026-12-02", "2026-12-09"), today, true)
		assertEquals(300, next.of(Group.LEGS).points)
		assertTrue(events.isEmpty())
		val (off, _) = Leveling.settle(levels, plan(), emptyMap(), emptySet(), today, false)
		assertEquals(300, off.of(Group.LEGS).points)
		assertNull(off.of(Group.LEGS).fell)
	}

	@Test
	fun levelsRoundTrip() {
		val levels = Levels(mapOf(Group.BACK to GroupLevel(4, 650, "2026-12-01", 5, 5)), 2, "2026-12-09")
		val back = Levels.of(TestData.fields(levels.fields()))
		assertEquals(levels.of(Group.BACK), back.of(Group.BACK))
		assertEquals(2, back.unlocks)
		assertEquals(4, back.total)
		assertFalse(back.progress(Group.BACK) > 1.0)
	}
}
