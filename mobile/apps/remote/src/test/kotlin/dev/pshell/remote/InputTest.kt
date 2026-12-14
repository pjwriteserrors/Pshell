package dev.pshell.remote

import dev.pshell.remote.input.AirMouse
import dev.pshell.remote.input.Batcher
import dev.pshell.remote.input.Frames
import dev.pshell.remote.input.GestureConfig
import dev.pshell.remote.input.Gestures
import dev.pshell.remote.input.PadOut
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GesturesTest {
	private val out = mutableListOf<PadOut>()
	private val pad = Gestures(GestureConfig(slop = 10f, tapMillis = 220, dragWindow = 170)) { out += it }

	private fun click(index: Int) = listOf(PadOut.Button(index, true), PadOut.Button(index, false))

	@Test
	fun `a tap clicks once its drag window ran out`() {
		pad.down(1, 100f, 100f, 0)
		pad.up(1, 80)
		pad.tick(200)
		assertTrue(out.isEmpty())
		pad.tick(260)
		assertEquals(click(0), out)
	}

	@Test
	fun `a finger that wanders a little still taps`() {
		pad.down(1, 100f, 100f, 0)
		pad.move(1, 106f, 104f, 30)
		pad.up(1, 90)
		pad.tick(400)
		assertEquals(click(0), out)
	}

	@Test
	fun `a long touch does not click`() {
		pad.down(1, 100f, 100f, 0)
		pad.up(1, 500)
		pad.tick(1000)
		assertTrue(out.isEmpty())
	}

	@Test
	fun `one finger moves the pointer, past the slop, without a click`() {
		pad.down(1, 100f, 100f, 0)
		pad.move(1, 105f, 100f, 10)
		assertTrue(out.isEmpty())
		pad.move(1, 120f, 100f, 20)
		pad.move(1, 125f, 103f, 30)
		pad.up(1, 60)
		pad.tick(500)
		assertEquals(listOf(PadOut.Move(20f, 0f), PadOut.Move(5f, 3f)), out)
	}

	@Test
	fun `two fingers tapped are a right click at once`() {
		pad.down(1, 100f, 100f, 0)
		pad.down(2, 160f, 100f, 20)
		pad.up(1, 90)
		pad.up(2, 100)
		assertEquals(click(1), out)
	}

	@Test
	fun `three fingers tapped are a middle click`() {
		pad.down(1, 100f, 100f, 0)
		pad.down(2, 160f, 100f, 10)
		pad.down(3, 220f, 100f, 20)
		pad.up(1, 80)
		pad.up(2, 85)
		pad.up(3, 90)
		assertEquals(click(2), out)
	}

	@Test
	fun `two fingers that move scroll by their middle and do not click`() {
		pad.down(1, 100f, 100f, 0)
		pad.down(2, 160f, 100f, 10)
		pad.move(1, 100f, 120f, 20)
		pad.move(2, 160f, 120f, 25)
		pad.move(1, 100f, 130f, 30)
		pad.up(1, 60)
		pad.up(2, 70)
		assertEquals(listOf(PadOut.Scroll(0f, 20f), PadOut.Scroll(0f, 5f)), out)
		assertTrue(out.none { it is PadOut.Button })
	}

	@Test
	fun `the finger left after a scroll neither scrolls nor moves`() {
		pad.down(1, 100f, 100f, 0)
		pad.down(2, 160f, 100f, 10)
		pad.move(1, 100f, 150f, 20)
		pad.move(2, 160f, 150f, 25)
		out.clear()
		pad.up(2, 30)
		pad.move(1, 100f, 250f, 40)
		pad.up(1, 50)
		assertTrue(out.isEmpty())
	}

	@Test
	fun `a slow two-finger touch is no right click`() {
		pad.down(1, 100f, 100f, 0)
		pad.down(2, 160f, 100f, 20)
		pad.up(1, 400)
		pad.up(2, 410)
		assertTrue(out.isEmpty())
	}

	@Test
	fun `tap and touch again drags with the left button held`() {
		pad.down(1, 100f, 100f, 0)
		pad.up(1, 80)
		pad.down(2, 100f, 100f, 180)
		assertEquals(listOf(PadOut.Button(0, true)), out)
		pad.move(2, 130f, 100f, 200)
		pad.move(2, 140f, 110f, 220)
		pad.up(2, 600)
		assertEquals(listOf(PadOut.Button(0, true), PadOut.Move(30f, 0f), PadOut.Move(10f, 10f), PadOut.Button(0, false)), out)
	}

	@Test
	fun `a double tap is two clicks`() {
		pad.down(1, 100f, 100f, 0)
		pad.up(1, 80)
		pad.down(2, 100f, 100f, 150)
		pad.up(2, 220)
		assertEquals(click(0) + click(0), out)
	}

	@Test
	fun `a touch after the drag window first lets the tap click`() {
		pad.down(1, 100f, 100f, 0)
		pad.up(1, 80)
		pad.down(2, 100f, 100f, 400)
		assertEquals(click(0), out)
	}

	@Test
	fun `cancel lets a held drag go`() {
		pad.down(1, 100f, 100f, 0)
		pad.up(1, 80)
		pad.down(2, 100f, 100f, 150)
		pad.cancel()
		assertEquals(listOf(PadOut.Button(0, true), PadOut.Button(0, false)), out)
	}
}

class RawGesturesTest {
	private val out = mutableListOf<PadOut>()
	private val pad = Gestures(GestureConfig(slop = 10f, tapMillis = 220, dragWindow = 170, rawMulti = true)) { out += it }

	private fun finger(id: Long, down: Boolean, x: Float, y: Float) = PadOut.Fingers(listOf(PadOut.Fingers.Contact(id, down, x, y)))

	@Test
	fun `a second finger hands both to the PC's touchpad`() {
		pad.down(1, 100f, 100f, 0)
		pad.down(2, 160f, 100f, 20)
		assertEquals(listOf(PadOut.Fingers(listOf(PadOut.Fingers.Contact(1, true, 100f, 100f), PadOut.Fingers.Contact(2, true, 160f, 100f)))), out)
	}

	@Test
	fun `raw fingers move and lift as they go, no clicks of our own`() {
		pad.down(1, 100f, 100f, 0)
		pad.down(2, 160f, 100f, 20)
		out.clear()
		pad.move(1, 100f, 130f, 30)
		pad.up(1, 60)
		pad.up(2, 70)
		assertEquals(listOf(finger(1, true, 100f, 130f), finger(1, false, 100f, 130f), finger(2, false, 160f, 100f)), out)
		assertTrue(out.none { it is PadOut.Button || it is PadOut.Scroll })
	}

	@Test
	fun `three and four fingers stay raw until the last one lifts`() {
		pad.down(1, 100f, 100f, 0)
		pad.down(2, 160f, 100f, 5)
		pad.down(3, 220f, 100f, 10)
		pad.down(4, 280f, 100f, 15)
		pad.up(4, 40)
		pad.move(1, 140f, 100f, 50)
		assertEquals(finger(3, true, 220f, 100f), out[1])
		assertEquals(finger(1, true, 140f, 100f), out.last())
		pad.up(1, 60); pad.up(2, 60); pad.up(3, 60)
		out.clear()
		pad.down(5, 100f, 100f, 1000)
		pad.move(5, 130f, 100f, 1010)
		assertEquals(listOf(PadOut.Move(30f, 0f)), out)
	}

	@Test
	fun `a second finger during a drag does not let the button go`() {
		pad.down(1, 100f, 100f, 0)
		pad.up(1, 80)
		pad.down(2, 100f, 100f, 180)
		pad.move(2, 130f, 100f, 200)
		pad.down(3, 200f, 100f, 210)
		assertTrue(out.none { it is PadOut.Fingers })
		assertEquals(PadOut.Button(0, true), out.first())
	}

	@Test
	fun `cancel lifts raw fingers`() {
		pad.down(1, 100f, 100f, 0)
		pad.down(2, 160f, 100f, 20)
		out.clear()
		pad.cancel()
		assertEquals(listOf(PadOut.Fingers(listOf(PadOut.Fingers.Contact(1, false, 100f, 100f), PadOut.Fingers.Contact(2, false, 160f, 100f)))), out)
	}
}

class BatcherTest {
	private val sent = mutableListOf<ByteArray>()
	private val batcher = Batcher(speed = 1f, notchPx = 60f) { sent += it }

	@Test
	fun `moves of one frame go as one frame`() {
		batcher.move(3f, 1f)
		batcher.move(4f, 2f)
		batcher.move(0.5f, 0f)
		assertTrue(sent.isEmpty())
		batcher.flush()
		assertEquals(1, sent.size)
		assertArrayEquals(Frames.relative(7, 3, 0, 0), sent[0])
	}

	@Test
	fun `what makes no whole count waits for the next frame`() {
		batcher.move(0.6f, -0.6f)
		batcher.flush()
		assertTrue(sent.isEmpty())
		batcher.move(0.6f, -0.6f)
		batcher.flush()
		assertArrayEquals(Frames.relative(1, -1, 0, 0), sent.single())
	}

	@Test
	fun `scrolling is natural and in high-resolution units`() {
		batcher.scroll(0f, 30f)
		batcher.scroll(-15f, 0f)
		batcher.flush()
		// fingers down half a notch: the wheel turns up 60; fingers left: the content goes right
		assertArrayEquals(Frames.relative(0, 0, 60, 30), sent.single())
	}

	@Test
	fun `a button goes after what was gathered before it`() {
		batcher.move(5f, 0f)
		batcher.button(0, true)
		assertEquals(2, sent.size)
		assertArrayEquals(Frames.relative(5, 0, 0, 0), sent[0])
		assertArrayEquals(byteArrayOf(2, 0, 1), sent[1])
	}

	@Test
	fun `a move larger than a short is split`() {
		batcher.moveCounts(40_000f, 0f)
		batcher.flush()
		assertEquals(2, sent.size)
		assertArrayEquals(Frames.relative(32_767, 0, 0, 0), sent[0])
		assertArrayEquals(Frames.relative(7_233, 0, 0, 0), sent[1])
	}

	@Test
	fun `speed scales pixels to counts`() {
		batcher.speed = 2.5f
		batcher.move(4f, -2f)
		batcher.flush()
		assertArrayEquals(Frames.relative(10, -5, 0, 0), sent.single())
	}

	@Test
	fun `frames are big-endian as the daemon reads them`() {
		assertArrayEquals(byteArrayOf(4, 0, 7, -1, -2, 0, 120, 0, 0), Frames.relative(7, -2, 120, 0))
		assertArrayEquals(byteArrayOf(1, 1, 0, 1, 0x03, -24, 0, 10), Frames.contacts(listOf(Frames.Contact(0, true, 1000, 10))))
		assertArrayEquals(byteArrayOf(3, 1, 0), Frames.modifier(1, false))
	}
}

class AirMouseTest {
	@Test
	fun `turning left moves left, tilting up moves up, a still hand nothing`() {
		val air = AirMouse(gain = 1000f, dead = 0.05f)
		val (left, none) = air.delta(0.01f, 0f, 1f, 0.01f)
		assertEquals(-10f, left, 0.001f)
		assertEquals(0f, none, 0.001f)
		val (across, up) = air.delta(0.5f, 0f, 0.02f, 0.02f)
		assertEquals(0f, across, 0.001f)
		assertEquals(-10f, up, 0.001f)
	}
}
