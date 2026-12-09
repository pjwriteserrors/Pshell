package dev.pshell.rhymes.engine

import dev.pshell.rhymes.engine.Fixtures.int
import dev.pshell.rhymes.engine.Fixtures.string
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Kotlin engine against what the Python engine answered for the same inputs. */
class EngineFixturesTest {
	private fun assertFound(what: String, expected: Found, actual: Found) {
		assertEquals("$what: kinds", expected.groups.map { it.kind }, actual.groups.map { it.kind })
		for ((e, a) in expected.groups.zip(actual.groups)) {
			assertEquals("$what: ${e.kind}", e.items.map { it.text }, a.items.map { it.text })
		}
		assertEquals(what, expected, actual)
	}

	@Test
	fun prons() {
		for (p in Fixtures.json["prons"]!!.jsonArray) {
			val word = p.jsonObject.string("word")
			val expected = p.jsonObject["prons"]!!.jsonArray.map(Fixtures::strings)
			assertEquals(word, expected, Fixtures.ph.prons(word))
		}
	}

	@Test
	fun usage() {
		for (u in Fixtures.json["usage"]!!.jsonArray) {
			val word = u.jsonObject.string("word")
			assertEquals(word, u.jsonObject.int("rank"), Fixtures.ph.usage(word))
		}
	}

	@Test
	fun rhymes() {
		val cases = Fixtures.json["rhymes"]!!.jsonArray
		assertTrue(cases.size > 20)
		for (c in cases) {
			val words = Fixtures.strings(c.jsonObject["words"]!!)
			val limit = c.jsonObject.int("limit")
			assertFound("$words/$limit", Fixtures.found(c.jsonObject["found"]!!), Fixtures.engine.rhymes(words, limit))
		}
	}

	@Test
	fun learned() {
		for (c in Fixtures.json["learned"]!!.jsonArray) {
			val words = Fixtures.strings(c.jsonObject["words"]!!)
			val expected = Fixtures.found(c.jsonObject["found"]!!)
			assertFound("$words", expected, Fixtures.learned.rhymes(words, c.jsonObject.int("limit")))
		}
		assertTrue(Fixtures.learned.rhymes(listOf("the", "mix")).groups.any { it.kind == "yours" })
	}

	@Test
	fun around() {
		for (c in Fixtures.json["around"]!!.jsonArray) {
			val words = Fixtures.strings(c.jsonObject["words"]!!)
			val expected = Fixtures.around(c.jsonObject["result"]!!)
			val actual = Fixtures.engine.around(words)
			assertEquals("$words: splits", expected.splits, actual.splits)
			for ((e, a) in expected.spans.zip(actual.spans)) assertFound("$words ${e.from}-${e.to}", e.found, a.found)
			assertEquals("$words", expected, actual)
		}
	}

	@Test
	fun analyze() {
		for (c in Fixtures.json["analyze"]!!.jsonArray) {
			val text = c.jsonObject.string("text")
			val window = c.jsonObject.int("window")
			val expected = Fixtures.analysis(c.jsonObject["result"]!!)
			val actual = Fixtures.engine.analyze(text, window)
			assertEquals("sections", expected.sections, actual.sections)
			for ((i, line) in expected.lines.withIndex()) assertEquals("line $i (window $window)", line, actual.lines[i])
			assertEquals(expected, actual)
		}
	}

	@Test
	fun offsetsAreUtf16() {
		val line = "🎤🎤 got the flame"
		val words = Fixtures.engine.analyze(line).lines[0].words
		assertEquals("got", line.substring(words[0].s, words[0].e))
		assertEquals("flame", line.substring(words[2].s, words[2].e))
	}
}
