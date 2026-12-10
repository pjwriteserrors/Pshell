package dev.pshell.health.train

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryTest {
	private val lib = TestData.library

	@Test
	fun everyExerciseIsBundled() {
		assertTrue(lib.exercises.size >= 800)
		val bench = lib["Barbell_Bench_Press_-_Medium_Grip"]!!
		assertEquals(Group.CHEST, bench.group)
		assertTrue(bench.how.isNotEmpty() && bench.how.length <= 300)
	}

	@Test
	fun everyMuscleHasAGroup() {
		val muscles = lib.exercises.flatMap { it.primary + it.secondary }.toSet()
		assertTrue(muscles.isNotEmpty())
		muscles.forEach { assertNotNull(it, Group.ofMuscle(it)) }
		assertEquals(Group.LEGS, Group.ofMuscle("hamstrings"))
		assertEquals(Group.BACK, Group.ofMuscle("lats"))
	}

	@Test
	fun everyLadderRungExists() {
		for (ladder in Ladders.CORE) for (rung in ladder.rungs) assertNotNull("${ladder.key}: ${rung.id}", lib[rung.id])
		for (ladder in Ladders.CORE) assertEquals(ladder.rungs.map { it.level }.sorted(), ladder.rungs.map { it.level })
	}

	@Test
	fun equipmentDecides() {
		assertTrue(lib["Pushups"]!!.fits(emptySet()))
		assertFalse(lib["Pullups"]!!.fits(emptySet()))
		assertTrue(lib["Pullups"]!!.fits(setOf(Equipment.PULLUP_BAR)))
		assertFalse(lib["Dumbbell_Bench_Press"]!!.fits(setOf(Equipment.DUMBBELLS)))
		assertTrue(lib["Dumbbell_Bench_Press"]!!.fits(setOf(Equipment.DUMBBELLS, Equipment.BENCH)))
		assertTrue(lib["Goblet_Squat"]!!.fits(setOf(Equipment.DUMBBELLS)))
		assertTrue(lib["Leg_Press"]?.fits(setOf(Equipment.GYM)) ?: true)
		assertEquals(24.0, Equipment.heaviest(listOf("dumbbells:2-24", "bench"), Equipment.DUMBBELLS))
		assertNull(Equipment.heaviest(listOf("dumbbells"), Equipment.DUMBBELLS))
	}

	@Test
	fun search() {
		assertTrue(lib.search("goblet").any { it.id == "Goblet_Squat" })
	}
}
