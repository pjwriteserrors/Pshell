package dev.pshell.rhymes.engine

import dev.pshell.rhymes.engine.Phonetics.Companion.base
import dev.pshell.rhymes.engine.Phonetics.Companion.coda
import dev.pshell.rhymes.engine.Phonetics.Companion.codaClass
import dev.pshell.rhymes.engine.Phonetics.Companion.stresses
import dev.pshell.rhymes.engine.Phonetics.Companion.syllables
import dev.pshell.rhymes.engine.Phonetics.Companion.tail
import dev.pshell.rhymes.engine.Phonetics.Companion.vowel
import dev.pshell.rhymes.engine.Phonetics.Companion.vowelsOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PhoneticsTest {
	private fun p(s: String): Pron = if (s.isEmpty()) emptyList() else s.split(" ")

	@Test
	fun pureFunctions() {
		val trucks = p("T R AH1 K S")
		assertTrue(vowel("AH1"))
		assertFalse(vowel("K"))
		assertEquals("AH", base("AH1"))
		assertEquals(listOf("AH1"), vowelsOf(trucks))
		assertEquals(1, syllables(trucks))
		assertEquals(4, syllables(p("AH0 M EH1 R IH0 K AH0")))
		assertEquals(listOf(0, 1, 0, 0), stresses(p("AH0 M EH1 R IH0 K AH0")))
		// from the last primary stress, stress left out
		assertEquals(listOf("AH", "K", "S"), tail(trucks))
		assertEquals(listOf("EH", "R", "IH", "K", "AH"), tail(p("AH0 M EH1 R IH0 K AH0")))
		// no primary: the last secondary; none of them: the last vowel; no vowels: the last two phones
		assertEquals(listOf("OW", "N"), tail(p("AH0 B AW2 T T AH0 W OW2 N")))
		assertEquals(listOf("AH", "N"), tail(p("B IH0 T AH0 N")))
		assertEquals(listOf("HH", "M"), tail(p("HH M")))
		assertEquals(listOf("K", "S"), coda(trucks))
		assertEquals(emptyList<String>(), coda(p("N OW1")))
		assertEquals(listOf("HH", "M"), coda(p("HH M")))
		assertEquals(listOf("stop", "sib"), codaClass(listOf("K", "S")))
		assertEquals(listOf("nasal", "X"), codaClass(listOf("NG", "X")))
	}

	@Test
	fun letters() {
		assertEquals("A", Engine.letters(0))
		assertEquals("Z", Engine.letters(25))
		assertEquals("AA", Engine.letters(26))
		assertEquals("AZ", Engine.letters(51))
		assertEquals("BA", Engine.letters(52))
	}

	@Test
	fun words() {
		val tokens = Phonetics.WORD.findAll("I’m goin' 'bout rock'n'roll, 2pac's 99 x-ray’").map { it.value }.toList()
		assertEquals(listOf("I’m", "goin'", "'bout", "rock'n'roll", "2pac's", "99", "x", "ray’"), tokens)
	}

	@Test
	fun rules() {
		val ph = Fixtures.ph
		assertEquals(p("M IH1 K S"), ph.pron("MIX"))
		// fixin' is not in the dictionary: fixing, said with an N
		assertEquals(p("F IH1 K S IH0 N"), ph.pron("fixin’"))
		assertEquals(p("F IH1 K S IH0 NG"), ph.pron("fixing"))
		assertEquals(p("K IH1 D Z"), ph.pron("kids'"))
		assertEquals(p("M IH1 K S AH0 Z"), ph.pron("mix's"))
		assertEquals(p("T R AH1 K S"), ph.pron("trucks'"))
		assertEquals(listOf(p("R EH1 D"), p("R IY1 D")), ph.prons("read"))
		assertEquals(emptyList<String>(), ph.pron("zorbleflax"))
		assertEquals(99999, ph.usage("zorbleflax"))
		assertEquals(0, ph.usage("you"))
		assertTrue(ph.known("Mix"))
		assertFalse(ph.known("mix's"))
		assertFalse(ph.known("fixin'"))
	}

	/** Prints how long the dictionary takes to load and how much heap it holds (the report reads it). */
	@Test
	fun loadTimeAndHeap() {
		val runtime = Runtime.getRuntime()
		fun used(): Long {
			repeat(4) { System.gc(); Thread.sleep(50) }
			return runtime.totalMemory() - runtime.freeMemory()
		}
		val before = used()
		var t = System.nanoTime()
		val ph = Phonetics.load(Fixtures.dict)
		val firstMs = (System.nanoTime() - t) / 1e6
		val loaded = used()
		t = System.nanoTime()
		repeat(5) { Phonetics.load(Fixtures.dict) }
		val warmMs = (System.nanoTime() - t) / 1e6 / 5
		val afterLoad = used()
		t = System.nanoTime()
		val engine = Engine(ph).apply { build(Fixtures.extras) }
		val buildMs = (System.nanoTime() - t) / 1e6
		val built = used()
		t = System.nanoTime()
		engine.around(listOf("trucks", "no", "more"))
		val aroundMs = (System.nanoTime() - t) / 1e6
		println(
			"RHYMES-STATS asset=${Fixtures.dict.length()} bytes, words=${ph.size}, load first=%.0f ms warm=%.0f ms, heap phonetics=%.1f MB, build=%.0f ms, heap engine=%.1f MB, around(3 words, cold)=%.0f ms"
				.format(firstMs, warmMs, (loaded - before) / 1e6, buildMs, (built - afterLoad) / 1e6, aroundMs),
		)
		assertTrue(ph.size > 130_000)
		assertTrue(engine.size > 30_000)
	}
}
