package dev.pshell.remote.input

import kotlin.math.hypot
import kotlin.math.max

/** What the pad makes of the fingers. */
sealed interface PadOut {
	/** the pointer, in pixels of the phone */
	data class Move(val dx: Float, val dy: Float) : PadOut

	/** two fingers' middle, in pixels of the phone, as the fingers went */
	data class Scroll(val dx: Float, val dy: Float) : PadOut

	/** 0 left, 1 right, 2 middle */
	data class Button(val index: Int, val down: Boolean) : PadOut
}

/**
 * [slop]: how far (px) a finger may wander and still tap; [tapMillis]: how
 * long a tap may last; [dragWindow]: after a tap, a finger down within this
 * holds the tap's button for a drag (the tap's click waits that long).
 */
data class GestureConfig(val slop: Float, val tapMillis: Long = 220, val dragWindow: Long = 170)

/**
 * The phone's glass as a laptop touchpad, read here: one finger moves, a tap
 * is a left click, a two-finger tap a right one (three: middle), two fingers
 * scroll, tap and then touch again to drag. Pure, so the JVM tests drive it;
 * times in ms. [tick] lets a waiting tap click when nothing follows it.
 */
class Gestures(private val config: GestureConfig, private val out: (PadOut) -> Unit) {
	private class Finger(var x: Float, var y: Float, val startX: Float, val startY: Float)

	private enum class Phase { Idle, Touch, Moving, Two, Scrolling, DragTouch, Dragging, Spent }

	private val fingers = LinkedHashMap<Long, Finger>()
	private var phase = Phase.Idle
	private var started = 0L
	private var most = 0
	private var moved = false
	private var baseX = 0f
	private var baseY = 0f
	private var lastX = 0f
	private var lastY = 0f
	private var tapAt = 0L
	private var tapWaiting = false

	/** true while a button is held by a drag */
	val dragging: Boolean get() = phase == Phase.DragTouch || phase == Phase.Dragging

	val touching: Boolean get() = fingers.isNotEmpty()

	fun down(id: Long, x: Float, y: Float, time: Long) {
		fingers[id] = Finger(x, y, x, y)
		val count = fingers.size
		if (count == 1) {
			started = time
			most = 1
			moved = false
			if (tapWaiting && time - tapAt <= config.dragWindow) {
				tapWaiting = false
				out(PadOut.Button(0, true))
				phase = Phase.DragTouch
			} else {
				tick(time)
				phase = Phase.Touch
			}
			return
		}
		most = max(most, count)
		when (phase) {
			Phase.Touch, Phase.Moving, Phase.Two, Phase.Scrolling -> {
				if (phase != Phase.Scrolling) phase = Phase.Two
				centre().let { (x0, y0) -> baseX = x0; baseY = y0; lastX = x0; lastY = y0 }
			}
			else -> Unit
		}
	}

	fun move(id: Long, x: Float, y: Float, time: Long) {
		val finger = fingers[id] ?: return
		val dx = x - finger.x
		val dy = y - finger.y
		if (dx == 0f && dy == 0f) return
		finger.x = x
		finger.y = y
		when (phase) {
			Phase.Touch, Phase.DragTouch -> if (hypot(x - finger.startX, y - finger.startY) > config.slop) {
				moved = true
				phase = if (phase == Phase.Touch) Phase.Moving else Phase.Dragging
				out(PadOut.Move(x - finger.startX, y - finger.startY))
			}
			Phase.Moving, Phase.Dragging -> out(PadOut.Move(dx, dy))
			Phase.Two -> {
				// one finger left of two: it waits for the others, it neither scrolls nor moves
				if (fingers.size < 2) return
				val (cx, cy) = centre()
				if (hypot(cx - baseX, cy - baseY) > config.slop) {
					moved = true
					phase = Phase.Scrolling
					out(PadOut.Scroll(cx - baseX, cy - baseY))
					lastX = cx
					lastY = cy
				}
			}
			Phase.Scrolling -> {
				val (cx, cy) = centre()
				out(PadOut.Scroll(cx - lastX, cy - lastY))
				lastX = cx
				lastY = cy
			}
			else -> Unit
		}
	}

	fun up(id: Long, time: Long) {
		if (fingers.remove(id) == null) return
		if (fingers.isNotEmpty()) {
			// fewer fingers: no pointer jump from the one that stays, no scroll with one
			when (phase) {
				Phase.Scrolling -> phase = Phase.Spent
				Phase.Two -> centre().let { (x0, y0) -> baseX = x0; baseY = y0 }
				else -> Unit
			}
			return
		}
		val quick = time - started <= config.tapMillis
		when (phase) {
			Phase.Touch -> if (quick) {
				tapWaiting = true
				tapAt = time
			}
			Phase.Two -> if (quick && !moved) click(if (most >= 3) 2 else 1)
			Phase.DragTouch -> {
				// a double tap: the first tap's click, then the second's
				out(PadOut.Button(0, false))
				if (quick) click(0)
			}
			Phase.Dragging -> out(PadOut.Button(0, false))
			else -> Unit
		}
		phase = Phase.Idle
	}

	/** A tap whose drag window ran out clicks now. */
	fun tick(time: Long) {
		if (tapWaiting && time - tapAt > config.dragWindow) {
			tapWaiting = false
			click(0)
		}
	}

	/** The pad went away: nothing stays held, a waiting tap is dropped. */
	fun cancel() {
		if (dragging) out(PadOut.Button(0, false))
		fingers.clear()
		tapWaiting = false
		phase = Phase.Idle
	}

	private fun click(index: Int) {
		out(PadOut.Button(index, true))
		out(PadOut.Button(index, false))
	}

	private fun centre(): Pair<Float, Float> {
		var x = 0f
		var y = 0f
		for (finger in fingers.values) {
			x += finger.x
			y += finger.y
		}
		val n = fingers.size.coerceAtLeast(1)
		return x / n to y / n
	}
}
