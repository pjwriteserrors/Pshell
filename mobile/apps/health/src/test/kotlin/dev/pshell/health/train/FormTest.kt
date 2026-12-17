package dev.pshell.health.train

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FormTest {
	private val library = TestData.library

	private fun of(name: String): FormPattern = Form.pattern(library.exercises.first { it.name.equals(name, ignoreCase = true) })

	@Test
	fun `every exercise has a guide with cues, mistakes and steps`() {
		for (e in library.exercises) {
			val g = Form.guide(e)
			assertTrue(e.name, g.cues.size >= 3)
			assertTrue(e.name, g.mistakes.size >= 2)
		}
		assertTrue(library.exercises.count { Form.guide(it).steps.isNotEmpty() } > library.exercises.size * 0.9)
	}

	@Test
	fun `well known moves get their pattern`() {
		val known = library.exercises.associate { it.name.lowercase() to Form.pattern(it) }
		fun check(part: String, pattern: FormPattern) {
			val hits = known.filterKeys { part in it }
			assertTrue("no exercise with $part", hits.isNotEmpty())
			assertTrue("$part: ${hits.filterValues { it != pattern }.keys.take(3)}", hits.values.count { it == pattern } * 2 > hits.size)
		}
		check("pushups", FormPattern.PushUp)
		check("pullups", FormPattern.PullUp)
		check("lunge", FormPattern.Lunge)
		check("bicep curl", FormPattern.Curl)
		check("calf raise", FormPattern.Calf)
		check("plank", FormPattern.Plank)
		check("lateral raise", FormPattern.Raise)
	}

	@Test
	fun `every exercise has its checked pattern`() {
		val names = FormPattern.entries.map { it.name }.toSet()
		for (e in library.exercises) assertTrue("${e.id}: ${e.form}", e.form in names)
		assertEquals(FormPattern.Superman, of("Superman"))
		assertEquals(FormPattern.Pushdown, of("Triceps Pushdown"))
		assertEquals(FormPattern.Kickback, of("Tricep Dumbbell Kickback"))
		assertEquals(FormPattern.Pulldown, of("Wide-Grip Lat Pulldown"))
		assertEquals(FormPattern.SeatedRow, of("Seated Cable Rows"))
		assertEquals(FormPattern.Run, of("Running, Treadmill"))
		assertEquals(FormPattern.FoamRoll, of("Hamstring-SMR"))
	}

	@Test
	fun `superman is reps with a short hold, not a 30 s stretch`() {
		val g = Form.guide(library.exercises.first { it.id == "Superman" })
		assertEquals(Tempo(1, 2, 1), g.tempo)
		assertTrue(g.steps.size >= 3)
		assertTrue(g.steps.any { "lower" in it.lowercase() })
	}

	@Test
	fun `a hold has no up and down`() {
		val plank = library.exercises.first { Form.pattern(it) == FormPattern.Plank && it.static }
		assertEquals("hold", Form.guide(plank).tempo.toString())
	}

	@Test
	fun `the instructions split into steps`() {
		assertEquals(listOf("Lie down.", "Lift the hips.", "Lower again."), Form.steps("Lie down. Lift the hips. Lower again."))
		assertEquals(listOf("Lie down. Knees bent.", "Lift the hips."), Form.steps("Lie down. Knees bent.\nLift the hips."))
	}
}
