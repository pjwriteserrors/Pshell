package dev.pshell.remote

import dev.pshell.lib.core.parseJson
import dev.pshell.lib.link.CoreConnection
import dev.pshell.remote.input.Pad
import dev.pshell.remote.input.Typing
import dev.pshell.remote.input.Typing.Companion.SENTINEL
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TypingTest {
	/** A PC's line as the keys build it. */
	private class Line {
		var text = ""
		fun apply(out: Typing.Out) {
			text = text.dropLast(out.backspaces) + out.text
		}
	}

	/** The keyboard puts [text] (without the sentinel) in the field, the cursor at its end. */
	private fun Typing.type(text: String): Typing.Out = change(SENTINEL + text)

	@Test
	fun `typing then deleting everything leaves the PC's line empty`() {
		val typing = Typing()
		val line = Line()
		for (word in listOf("h", "he", "hel", "hell", "hello")) line.apply(typing.type(word))
		assertEquals("hello", line.text)
		for (word in listOf("hell", "hel", "he", "h", "")) line.apply(typing.type(word))
		assertEquals("", line.text)
		assertEquals(SENTINEL.toString(), typing.next.text)
	}

	@Test
	fun `a BackSpace on a field that looks empty still reaches the PC`() {
		val typing = Typing()
		val line = Line().apply { text = "before" }
		// the keyboard deleted the sentinel
		val out = typing.change("")
		assertEquals(Typing.Out(1, ""), out)
		line.apply(out)
		assertEquals("befor", line.text)
		// the sentinel is back, the next BackSpace works the same
		assertEquals(SENTINEL.toString(), typing.next.text)
		assertEquals(1 to 1, typing.next.selectionStart to typing.next.selectionEnd)
		line.apply(typing.change(""))
		assertEquals("befo", line.text)
	}

	@Test
	fun `a word replaced by autocorrect is replaced on the PC`() {
		val typing = Typing()
		val line = Line()
		line.apply(typing.type("teh"))
		val out = typing.type("the ")
		assertEquals(Typing.Out(2, "he "), out)
		line.apply(out)
		assertEquals("the ", line.text)
	}

	@Test
	fun `a selection typed over is replaced`() {
		val typing = Typing()
		val line = Line()
		line.apply(typing.type("one two"))
		line.apply(typing.type("one 2"))
		assertEquals("one 2", line.text)
	}

	@Test
	fun `a keyboard that replaced the sentinel along with a word does not delete more`() {
		val typing = Typing()
		val line = Line().apply { text = "x " }
		line.apply(typing.type("helo"))
		// the composing region took the invisible character with it
		val out = typing.change("hello")
		line.apply(out)
		assertEquals("x hello", line.text)
		assertTrue(typing.next.text.startsWith(SENTINEL))
	}

	@Test
	fun `text typed before the sentinel goes in its place`() {
		val typing = Typing()
		val line = Line()
		line.apply(typing.type("ab"))
		// the cursor was put before the invisible character and x typed
		line.apply(typing.change("x" + SENTINEL + "ab", 1))
		assertEquals("xab", line.text)
		assertEquals(SENTINEL + "xab", typing.next.text)
		assertTrue(typing.next.selectionStart >= 1)
	}

	@Test
	fun `a long line keeps only its end, deleting it still works`() {
		val typing = Typing()
		val line = Line()
		val long = "a".repeat(210)
		line.apply(typing.type(long))
		assertEquals(Typing.KEEP, typing.typed.length)
		assertEquals(SENTINEL + "a".repeat(Typing.KEEP), typing.next.text)
		// what the field no longer has is deleted one BackSpace at a time past its start
		var field = typing.typed
		while (field.isNotEmpty()) {
			field = field.dropLast(1)
			line.apply(typing.type(field))
		}
		repeat(210 - Typing.KEEP) { line.apply(typing.change("")) }
		assertEquals("", line.text)
	}

	@Test
	fun `return starts a new line`() {
		val typing = Typing()
		typing.type("ls")
		typing.reset()
		assertEquals(SENTINEL.toString(), typing.next.text)
		assertEquals(Typing.Out(0, "cd"), typing.type("cd"))
	}
}

class PadTest {
	@Test
	fun `a daemon that says relative gets the gestures`() {
		val (mode, geometry) = Pad.modeFor(parseJson("""{"width":4000,"height":2600,"unitsPerMm":40,"slots":5,"relative":true}"""))
		assertEquals(Pad.Mode.Relative, mode)
		assertEquals(5, geometry!!.slots)
	}

	@Test
	fun `an older daemon gets the raw fingers on its pad`() {
		// iseeu's daemon before 0x04: the same answer without relative
		val (mode, geometry) = Pad.modeFor(parseJson("""{"width":4000,"height":2600,"unitsPerMm":40,"slots":5}"""))
		assertEquals(Pad.Mode.Raw, mode)
		assertEquals(Pad.Geometry(4000, 2600, 40, 5), geometry)
	}

	@Test
	fun `an answer without a pad is a failure, not silence`() {
		assertEquals(Pad.Mode.Failed, Pad.modeFor(parseJson("{}")).first)
		assertEquals(Pad.Mode.Failed, Pad.modeFor(null).first)
		assertEquals(Pad.Mode.Failed, Pad.modeFor(parseJson("""{"width":"wide"}""")).first)
	}

	@Test
	fun `frames that cannot reach the PC are said`() {
		assertNull(Pad.problem(CoreConnection.Delivery.Ok, "cogi"))
		assertEquals("cogi is not connected", Pad.problem(CoreConnection.Delivery.NotLinked, "cogi"))
		assertTrue(Pad.problem(CoreConnection.Delivery.OldCore, "cogi")!!.contains("netcore"))
		assertTrue(Pad.problem(CoreConnection.Delivery.NoCore, "")!!.isNotEmpty())
	}
}
