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
	fun `a hold has no up and down`() {
		val plank = library.exercises.first { Form.pattern(it) == FormPattern.Plank && it.static }
		assertEquals("hold", Form.guide(plank).tempo.toString())
	}

	@Test
	fun `the instructions split into sentences`() {
		assertEquals(listOf("Lie down.", "Lift the hips.", "Lower again."), Form.steps("Lie down. Lift the hips. Lower again."))
	}
}
