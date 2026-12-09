package dev.pshell.words

import dev.pshell.lib.core.parseJson
import dev.pshell.words.data.Entry
import dev.pshell.words.data.Words
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * pcore's answers (made by pshell_core/words.py from the recorded pages of
 * pcore/server/tests/words_fixtures.json, the launcher's own parsing) as the
 * app reads them.
 */
class EntryTest {
	private fun resource(name: String) = parseJson(javaClass.classLoader!!.getResource(name)!!.readText())

	@Test
	fun german() {
		val entry = Entry.of(resource("lookup_Fernweh.json"))!!
		assertEquals("Fernweh", entry.word)
		assertEquals("de", entry.lang)
		assertEquals("noun · neuter · Fern·weh · [ˈfɛʁnˌveː]", entry.meta)
		assertEquals("noun · [ˈfɛʁnˌveː]", entry.short)
		assertEquals("Sehnsucht nach der Ferne, nach fernen Ländern", entry.gloss)
		assertTrue(entry.audio.startsWith("https://upload.wikimedia.org/"))
		assertEquals(listOf("Reisefieber", "Reiselust", "Wandertrieb", "Wanderlust"), entry.synonyms)
		assertEquals(6, entry.pictures.size)
		assertEquals("der Gedanke ans Meer kann das Fernweh wecken", entry.pictures[0].caption)
		assertEquals("de.wiktionary.org · Wikipedia · Commons · Openverse", entry.sources)
		assertTrue(entry.example.startsWith("Das beste Mittel"))
	}

	@Test
	fun english() {
		val entry = Entry.of(resource("lookup_serendipity.json"))!!
		assertEquals("en", entry.lang)
		assertTrue(entry.meta, entry.meta.startsWith("noun · /ˌsɛ.ɹən"))
		assertTrue(entry.senses.isNotEmpty() && entry.senses.all { it.text.isNotEmpty() })
		assertTrue(entry.summary.startsWith("Serendipity"))
	}

	@Test
	fun nothing() {
		assertNull(Entry.of(resource("lookup_xqzwv.json")))
		assertNull(Entry.of(parseJson("""{"type":"entry"}""")))
	}

	@Test
	fun wordClasses() {
		assertEquals("noun, proper noun", Words.pos("Substantiv, Eigenname"))
		assertEquals("verb", Words.pos("Verb"))
		assertEquals("noun, verb", Words.pos("noun, verb"))
		assertEquals("feminine", Words.gender("feminin"))
		assertEquals("", Words.gender(""))
	}
}
