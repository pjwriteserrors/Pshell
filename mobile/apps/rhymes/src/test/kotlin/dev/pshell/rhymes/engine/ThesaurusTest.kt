package dev.pshell.rhymes.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ThesaurusTest {
	@get:Rule
	val folder = TemporaryFolder()

	private val dat = """
		UTF-8
		cold|3
		(adj)|acold (similar term)|frigid (similar term)|icy (similar term)|cool (related term)|hot (antonym)
		(noun)|coldness|low temperature|frigidity|temperature (generic term)
		(noun)|common cold|Cold|respiratory disease (generic term)|disease (generic term)
		Cold|1
		(noun)|the Cold War (historical)
		fire|2
		(noun)|flame|flaming|blaze (similar term)|combustion (generic term)
		(verb)|dismiss|give notice|can|sack|terminate|hire (antonym)
		émigré|1
		(noun)|emigrant|outgoer|migrant (generic term)
		lonely|1
		(adj)|lonely
	""".trimIndent() + "\n"

	@Test
	fun lookup() {
		val file = folder.newFile("th.dat").apply { writeText(dat) }
		val index = java.io.File(folder.root, "index/th.idx")
		val th = Thesaurus(file, index)
		assertFalse(th.available)
		val cold = th.lookup("COLD")
		assertTrue(th.available)
		assertTrue(index.exists())
		assertEquals(
			listOf(
				Sense("adj", listOf("acold", "frigid", "icy", "cool"), emptyList()),
				Sense("noun", listOf("coldness", "low temperature", "frigidity"), listOf("temperature")),
				// the word itself is left out, whatever its case
				Sense("noun", listOf("common cold"), listOf("respiratory disease", "disease")),
			),
			cold,
		)
		assertEquals(listOf(Sense("verb", listOf("dismiss", "give notice", "can", "sack", "terminate"), emptyList())), th.lookup("fire").drop(1))
		assertEquals(listOf(Sense("noun", listOf("emigrant", "outgoer"), listOf("migrant"))), th.lookup("Émigré"))
		// a sense with nothing left is dropped
		assertEquals(emptyList<Sense>(), th.lookup("lonely"))
		assertEquals(emptyList<Sense>(), th.lookup("warm"))

		// the kept index is used next time
		val again = Thesaurus(file, index)
		assertEquals(cold, again.lookup("cold"))
		index.setLastModified(file.lastModified() - 10_000)
		assertEquals(cold, Thesaurus(file, index).lookup("cold"))
	}

	@Test
	fun synonyms() {
		val file = folder.newFile("th.dat").apply { writeText(dat) }
		val th = Thesaurus(file, folder.newFile("th.idx"))
		val found = th.synonyms("fire", "lack", Fixtures.ph)
		assertEquals(th.lookup("fire"), found.senses)
		assertEquals(listOf("sack"), found.rhyming)
		assertEquals(listOf("give notice"), th.synonyms("fire", "lotus", Fixtures.ph).rhyming)
		assertEquals(emptyList<String>(), th.synonyms("fire", "", Fixtures.ph).rhyming)
		assertEquals(emptyList<String>(), th.synonyms("fire", "zorbleflax", Fixtures.ph).rhyming)
	}

	@Test
	fun missing() {
		val th = Thesaurus(java.io.File(folder.root, "none.dat"), java.io.File(folder.root, "none.idx"))
		assertEquals(emptyList<Sense>(), th.lookup("cold"))
		assertFalse(th.available)
	}
}
