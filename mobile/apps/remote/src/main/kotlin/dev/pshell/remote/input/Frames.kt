package dev.pshell.remote.input

import kotlin.math.abs

/**
 * The phone daemon's binary touchpad frames (scripts/phone/pshell_phone/
 * features/input.py), big-endian:
 *
 *     0x01 count {slot down x:u16 y:u16}×count   raw contacts (libinput reads them)
 *     0x02 button down                           0 left, 1 right, 2 middle
 *     0x03 modifier down                         0 super, 1 ctrl, 2 alt, 3 shift
 *     0x04 dx:i16 dy:i16 wheel:i16 hwheel:i16    relative motion, high-resolution wheels (120 a notch)
 */
object Frames {
	data class Contact(val slot: Int, val down: Boolean, val x: Int, val y: Int)

	fun contacts(list: List<Contact>): ByteArray {
		val out = ByteArray(2 + list.size * 6)
		out[0] = 1
		out[1] = list.size.toByte()
		list.forEachIndexed { index, contact ->
			val at = 2 + index * 6
			out[at] = contact.slot.toByte()
			out[at + 1] = if (contact.down) 1 else 0
			short(out, at + 2, contact.x.coerceIn(0, 65535))
			short(out, at + 4, contact.y.coerceIn(0, 65535))
		}
		return out
	}

	fun button(index: Int, down: Boolean) = byteArrayOf(2, index.toByte(), if (down) 1 else 0)

	fun modifier(index: Int, down: Boolean) = byteArrayOf(3, index.toByte(), if (down) 1 else 0)

	fun relative(dx: Int, dy: Int, wheel: Int, hwheel: Int): ByteArray {
		val out = ByteArray(9)
		out[0] = 4
		short(out, 1, dx)
		short(out, 3, dy)
		short(out, 5, wheel)
		short(out, 7, hwheel)
		return out
	}

	private fun short(out: ByteArray, at: Int, value: Int) {
		out[at] = (value shr 8).toByte()
		out[at + 1] = value.toByte()
	}
}

/**
 * Pointer motion and scrolling gathered over one frame of the display and
 * sent as one 0x04 frame: a finger reports far more often than the PC
 * needs, and a binder call per report would queue up. What does not make a
 * whole unit yet is kept for the next frame, so slow moves are not lost.
 * Buttons go at once, after what was gathered before them.
 *
 * [speed]: counts of the PC's mouse per pixel of the phone; [notchPx]: the
 * two fingers' travel in pixels for one wheel notch. Scrolling is natural
 * (the content follows the fingers).
 */
class Batcher(var speed: Float, var notchPx: Float, private val send: (ByteArray) -> Unit) {
	private var moveX = 0f
	private var moveY = 0f
	private var wheel = 0f
	private var hwheel = 0f

	val pending: Boolean get() = abs(moveX) >= 1f || abs(moveY) >= 1f || abs(wheel) >= 1f || abs(hwheel) >= 1f

	fun move(dx: Float, dy: Float) {
		moveX += dx * speed
		moveY += dy * speed
	}

	/** counts of the PC's mouse as they are (the air mouse) */
	fun moveCounts(dx: Float, dy: Float) {
		moveX += dx
		moveY += dy
	}

	fun scroll(dx: Float, dy: Float) {
		val perPx = 120f / notchPx
		wheel += dy * perPx
		hwheel -= dx * perPx
	}

	fun button(index: Int, down: Boolean) {
		flush()
		send(Frames.button(index, down))
	}

	fun take(out: PadOut) = when (out) {
		is PadOut.Move -> move(out.dx, out.dy)
		is PadOut.Scroll -> scroll(out.dx, out.dy)
		is PadOut.Button -> button(out.index, out.down)
		is PadOut.Fingers -> Unit // they go as 0x01 contacts (Pad.fingers), not through the mouse
	}

	/** Sends what made whole units, in frames of at most a short each; the rest waits. */
	fun flush() {
		while (pending) {
			val dx = whole(moveX)
			val dy = whole(moveY)
			val w = whole(wheel)
			val h = whole(hwheel)
			moveX -= dx
			moveY -= dy
			wheel -= w
			hwheel -= h
			send(Frames.relative(dx, dy, w, h))
		}
	}

	/** Forgets what was not sent (the pad was let go). */
	fun clear() {
		moveX = 0f
		moveY = 0f
		wheel = 0f
		hwheel = 0f
	}

	private fun whole(value: Float): Int = value.toInt().coerceIn(-MAX, MAX)

	companion object {
		const val MAX = 32_767
	}
}

/**
 * The gyroscope as a mouse in the air: the phone's top points at the screen;
 * turning it left and right (around the screen's normal) moves across,
 * tilting it up and down moves up and down. Rates below [dead] rad/s are a
 * resting hand. [gain]: counts per radian.
 */
class AirMouse(var gain: Float = 1400f, var dead: Float = 0.03f) {
	/** counts to move for these rates (rad/s, the sensor's x, y, z) over [seconds] */
	fun delta(x: Float, y: Float, z: Float, seconds: Float): Pair<Float, Float> {
		val across = if (abs(z) < dead) 0f else -z
		val down = if (abs(x) < dead) 0f else -x
		return across * gain * seconds to down * gain * seconds
	}
}
