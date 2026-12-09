package dev.pshell.remote.data

import kotlin.math.max
import kotlin.math.min

/** A rectangle in any unit: left, top, width, height. */
data class Box(val x: Double, val y: Double, val w: Double, val h: Double) {
	fun contains(px: Double, py: Double) = px >= x && py >= y && px <= x + w && py <= y + h
}

/**
 * Where the monitors sit on the phone's map (mockup screen 6): as niri
 * arranges them when the `windows` topic says so, else side by side; all of
 * them scaled into [width]×[height] with [margin] around.
 */
object CanvasMap {
	fun monitors(outputs: List<CanvasState.Output>, placed: List<Windows.Output>, width: Double, height: Double, margin: Double): List<Box> {
		if (outputs.isEmpty()) return emptyList()
		var nextX = 0.0
		val world = outputs.map { output ->
			val known = placed.firstOrNull { it.name == output.name }
			val w = known?.width?.toDouble()?.takeIf { it > 0 } ?: output.viewW.coerceAtLeast(1.0)
			val h = known?.height?.toDouble()?.takeIf { it > 0 } ?: output.viewH.coerceAtLeast(1.0)
			val box = if (known != null) Box(known.x.toDouble(), known.y.toDouble(), w, h) else Box(nextX, 0.0, w, h)
			nextX = max(nextX, box.x + box.w) + 200
			box
		}
		val left = world.minOf { it.x }
		val top = world.minOf { it.y }
		val right = world.maxOf { it.x + it.w }
		val bottom = world.maxOf { it.y + it.h }
		val scale = min((width - 2 * margin) / (right - left), (height - 2 * margin) / (bottom - top))
		val offsetX = (width - (right - left) * scale) / 2
		val offsetY = (height - (bottom - top) * scale) / 2
		return world.map { Box(offsetX + (it.x - left) * scale, offsetY + (it.y - top) * scale, it.w * scale, it.h * scale) }
	}

	/** A canvas window on its monitor's map box, null when the camera does not see it. */
	fun window(output: CanvasState.Output, window: CanvasState.Win, on: Box): Box? {
		val sx = on.w / output.worldW
		val sy = on.h / output.worldH
		val x = (window.x - output.cameraX) * sx
		val y = (window.y - output.cameraY) * sy
		val w = window.w * sx
		val h = window.h * sy
		val clipLeft = max(0.0, x)
		val clipTop = max(0.0, y)
		val clipRight = min(on.w, x + w)
		val clipBottom = min(on.h, y + h)
		if (clipRight <= clipLeft || clipBottom <= clipTop) return null
		return Box(on.x + clipLeft, on.y + clipTop, clipRight - clipLeft, clipBottom - clipTop)
	}

	/** Where the camera goes to centre the world point under a tap at [px], [py] of the monitor's box. */
	fun cameraFor(output: CanvasState.Output, on: Box, px: Double, py: Double): Pair<Double, Double> {
		val worldX = output.cameraX + (px - on.x) / on.w * output.worldW
		val worldY = output.cameraY + (py - on.y) / on.h * output.worldH
		return worldX - output.worldW / 2 to worldY - output.worldH / 2
	}
}
