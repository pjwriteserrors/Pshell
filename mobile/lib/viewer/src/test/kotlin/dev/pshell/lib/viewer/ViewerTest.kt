package dev.pshell.lib.viewer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitlesTest {
	@Test
	fun findsTheFilesBesideAVideo() {
		val names = listOf("S02E04.mkv", "S02E04.srt", "S02E04.de.srt", "S02E04.German.vtt", "S02E05.srt", "S02E04.nfo", "Other.de.srt", "S02E04.en.ass")
		val found = Subtitles.beside("/Videos/Severance/S02E04.mkv", names)
		assertEquals(listOf("S02E04.srt", "S02E04.de.srt", "S02E04.German.vtt"), found.map { it.name })
		assertEquals(listOf("", "de", "German"), found.map { it.language })
		assertEquals(listOf(Subtitles.SRT, Subtitles.SRT, Subtitles.VTT), found.map { it.mime })
	}

	@Test
	fun caseAndDotsInTheName() {
		val found = Subtitles.beside("My.Film.2024.mp4", listOf("my.film.2024.SRT", "My.Film.2024.en.vtt"))
		assertEquals(2, found.size)
		assertEquals("", found[0].language)
	}

	@Test
	fun labelsAndCodes() {
		assertEquals("German", Subtitles.label("de"))
		assertEquals("English", Subtitles.label("en"))
		assertEquals("German", Subtitles.label("German"))
		assertEquals("Forced", Subtitles.label("forced"))
		assertEquals("Subtitles", Subtitles.label(""))
		assertEquals("de", Subtitles.code("de"))
		assertEquals("de", Subtitles.code("German"))
		assertNull(Subtitles.code("forced"))
	}
}

class ClockTest {
	@Test
	fun times() {
		assertEquals("18:52", Clock.of(18 * 60_000L + 52_000))
		assertEquals("0:05", Clock.of(5_400))
		assertEquals("1:02:03", Clock.of(3_723_000))
		assertEquals("−30:11", Clock.left(18 * 60_000L + 52_000, 49 * 60_000L + 3_000))
		assertEquals("−0:00", Clock.left(10_000, 5_000))
		assertEquals(500L, Clock.at(0.5f, 1000))
		assertEquals(1000L, Clock.at(1.4f, 1000))
	}
}

class MarkTest {
	@Test
	fun aDragBecomesAMark() {
		val mark = Mark.of(2, 0.8f, 0.5f, 0.2f, 0.45f)!!
		assertEquals(Mark(2, 0.2f, 0.45f, 0.8f, 0.5f), mark)
		assertNull(Mark.of(0, 0.5f, 0.5f, 0.505f, 0.6f))
		assertEquals(1f, Mark.of(0, 0.5f, 0.5f, 1.3f, 0.6f)!!.right)
	}

	@Test
	fun keptAsJsonAndTakenAway() {
		val marks = listOf(Mark(0, 0.1f, 0.1f, 0.5f, 0.2f), Mark(1, 0.2f, 0.3f, 0.9f, 0.35f))
		assertEquals(marks, Mark.decode(Mark.encode(marks)))
		assertEquals(emptyList<Mark>(), Mark.decode("not json"))
		assertEquals(listOf(marks[0]), Mark.without(marks, 1, 0.5f, 0.32f))
		assertEquals(marks, Mark.without(marks, 1, 0.5f, 0.9f))
	}
}

class SpeechTest {
	@Test
	fun piecesEndAfterSentences() {
		val text = "Die monatliche Grundmiete beträgt 1.180,00 EUR. Daneben trägt der Mieter die Betriebs-\nkosten. Die Kündigung bedarf der Schriftform."
		assertEquals(listOf(text.replace("-\n", "").replace("\n", " ")), Speech.chunks(text))
		val long = (1..50).joinToString(" ") { "Sentence number $it is here." }
		val pieces = Speech.chunks(long, 200)
		assertTrue(pieces.all { it.length <= 200 })
		assertTrue(pieces.all { it.endsWith(".") })
		assertEquals(long, pieces.joinToString(" "))
		assertEquals(emptyList<String>(), Speech.chunks("  \n "))
	}
}
