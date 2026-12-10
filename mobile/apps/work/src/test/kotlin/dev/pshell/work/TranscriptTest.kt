package dev.pshell.work

import dev.pshell.lib.core.parseJson
import dev.pshell.work.data.Transcript
import dev.pshell.work.data.Transcript.Piece
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneId

class TranscriptTest {
	@Test
	fun turnsFromThePc() {
		val found = Transcript.of(parseJson("""{"title":"Smart Home app","cwd":"/home/lu/shell","file":"/f.jsonl","turns":[
			{"kind":"you","text":"Add the washer card","at":"2026-12-10T13:02:00Z"},
			{"kind":"tool","tool":"Read","text":"Read HomeScreen.kt, Washer.kt","at":"x"},
			{"kind":"agent","text":"First","at":"x"},
			{"kind":"agent","text":"Build passes.","at":"2026-12-10T13:19:00Z"},
			{"kind":"thinking","text":"no","at":"x"},
			{"kind":"you","text":"","at":"x"}]}"""))!!
		assertEquals(4, found.turns.size)
		assertEquals("Build passes.", found.lastAnswer)
		assertEquals("Read", found.turns[1].tool)
		assertEquals("file_document_outline", Transcript.icon("Read"))
		assertEquals("pencil_outline", Transcript.icon("Edit"))
		assertEquals("wrench_outline", Transcript.icon("Mystery"))
		assertEquals("14:02", Transcript.clock("2026-12-10T13:02:00.123Z", ZoneId.of("Europe/Berlin")))
		assertEquals("", Transcript.clock("x"))
		assertNull(Transcript.of(parseJson("null")))
	}

	@Test
	fun inlineCodeAndBlocks() {
		assertEquals(
			listOf(Piece("The card. "), Piece(":apps:smarthome", code = true), Piece(" builds.")),
			Transcript.pieces("The card. `:apps:smarthome` builds."),
		)
		assertEquals(
			listOf(Piece("Run:"), Piece("./build.sh\nls", code = true, block = true), Piece("Done "), Piece("x", code = true), Piece(".")),
			Transcript.pieces("Run:\n```sh\n./build.sh\nls\n```\nDone `x`."),
		)
		// an odd backtick stays as it is
		assertEquals(listOf(Piece("it's a ` tick")), Transcript.pieces("it's a ` tick"))
		assertEquals(listOf(Piece("open ```fence")), Transcript.pieces("open ```fence"))
	}
}
