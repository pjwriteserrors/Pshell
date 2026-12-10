package dev.pshell.work

import dev.pshell.work.data.Note
import dev.pshell.work.data.NoteGrid
import dev.pshell.work.data.ReadText
import dev.pshell.work.data.Reading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The reader's rules as core/services/Reader.qml has them (values checked against the QML). */
class ReadingTest {
	@Test
	fun words() {
		// a dash on its own stays with the word before it; soft hyphens go; any white space splits
		assertEquals(listOf("Grüße", "an", "alle –", "heute."), Reading.words("Grüße an alle – heute."))
		assertEquals(listOf("Rechts", "ab"), Reading.words("Rechts\u00A0ab\n\n  "))
		assertEquals(listOf("Silbentrennung"), Reading.words("Silben\u00ADtrennung"))
		assertEquals(emptyList<String>(), Reading.words("  \n "))
		assertEquals(listOf("—", "eins"), Reading.words("— eins"))
	}

	@Test
	fun pivot() {
		assertEquals(0, Reading.pivot("a"))
		assertEquals(1, Reading.pivot("word"))
		assertEquals(2, Reading.pivot("valuable"))
		assertEquals(3, Reading.pivot("increasingly"))
		assertEquals(4, Reading.pivot("concentrations"))
		// quotes and brackets around the word do not count
		assertEquals(2, Reading.pivot("\"word\""))
		assertEquals(0, Reading.pivot("…"))
	}

	@Test
	fun duration() {
		assertEquals(200, Reading.duration("word", 300))
		assertEquals(440, Reading.duration("end.", 300))
		assertEquals(440, Reading.duration("end?\"", 300))
		assertEquals(300, Reading.duration("clause,", 300))
		assertEquals(200, Reading.duration("clause,", 300, punctuation = false))
		// a long word: + 0.06 a letter over 9, at most 0.6
		assertEquals(Math.round(200 * 1.18).toLong(), Reading.duration("abcdefghijkl", 300))
		assertEquals(320, Reading.duration("abcdefghijklmnopqrstuvwxyz", 300))
		assertEquals(120, Reading.duration("word", 500))
	}

	@Test
	fun idAndTitle() {
		// Qt.md5 of the words joined by spaces (the same on the PC)
		assertEquals("r-dc4c890e49d23932feff", Reading.id(Reading.words("Grüße  an alle – heute.")))
		assertEquals("The ability to focus without distraction on a cognitively…",
			Reading.title("\n  The ability to focus without distraction on a cognitively demanding task, is rare\nmore"))
		assertEquals("Short title", Reading.title("Short   title\nbody"))
	}

	@Test
	fun timeAndNumbers() {
		assertEquals(4, Reading.minutesLeft(1240, 0, 300))
		assertEquals(3, Reading.minutesLeft(1240, 412, 300))
		assertEquals(1, Reading.minutesLeft(10, 10, 300))
		assertEquals("1\u00A0240", Reading.number(1240))
		assertEquals("412", Reading.number(412))
		assertEquals(0, Reading.back(4))
		assertEquals(402, Reading.back(412))
		val read = ReadText("r-1", "T", "a b", 1, 2, 300, 0)
		assertTrue(read.finished)
		assertFalse(read.copy(index = 0).finished)
	}

	@Test
	fun noteGrid() {
		fun note(id: String, body: String) = Note(id, id, body, true, 0)
		val long = "x".repeat(200)
		val rows = NoteGrid.rows(listOf(note("a", ""), note("b", ""), note("c", ""), note("d", long), note("e", "")))
		assertEquals(listOf(listOf("a", "b"), listOf("d"), listOf("c", "e")), rows.map { row -> row.notes.map { it.id } })
		assertEquals(listOf(false, true, false), rows.map { it.wide })
		assertEquals(listOf(listOf("a")), NoteGrid.rows(listOf(note("a", ""))).map { row -> row.notes.map { it.id } })
		assertEquals("Heading", Note("n", "", "\n# Heading\nmore", true, 0).shownTitle)
	}
}
