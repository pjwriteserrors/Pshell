package dev.pshell.smarthome.data

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** A colour as WLED and Home Assistant take it: 0–255 per channel. */
data class Rgb(val r: Int, val g: Int, val b: Int) {
	val hex: String get() = "#%02x%02x%02x".format(r, g, b)
	val argb: Int get() = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
	val black: Boolean get() = r == 0 && g == 0 && b == 0

	fun json() = JsonArray(listOf(JsonPrimitive(r), JsonPrimitive(g), JsonPrimitive(b)))

	fun scaled(factor: Float) = Rgb((r * factor).roundToInt().coerceIn(0, 255), (g * factor).roundToInt().coerceIn(0, 255), (b * factor).roundToInt().coerceIn(0, 255))

	companion object {
		val Black = Rgb(0, 0, 0)
		val White = Rgb(255, 255, 255)

		fun of(r: Int, g: Int, b: Int) = Rgb(r.coerceIn(0, 255), g.coerceIn(0, 255), b.coerceIn(0, 255))

		/** `#rrggbb`, `rrggbb` or `rgb`; null for anything else */
		fun parse(text: String): Rgb? {
			var digits = text.trim().removePrefix("#")
			if (digits.length == 3) digits = digits.map { "$it$it" }.joinToString("")
			if (digits.length != 6) return null
			val value = digits.toIntOrNull(16) ?: return null
			return Rgb((value shr 16) and 0xFF, (value shr 8) and 0xFF, value and 0xFF)
		}

		/** WLED's `[r, g, b(, w)]` or Home Assistant's `rgb_color`; a white channel is mixed in */
		fun of(json: JsonElement?): Rgb? {
			val parts = (json as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.intOrNull } ?: return (json as? JsonPrimitive)?.content?.let(::parse)
			if (parts.size < 3) return null
			val w = parts.getOrNull(3) ?: 0
			return of(parts[0] + w, parts[1] + w, parts[2] + w)
		}
	}
}

/** Hue, saturation, value: h 0–360, s and v 0–1. */
data class Hsv(val h: Float, val s: Float, val v: Float)

object Colors {
	fun hsvToRgb(hsv: Hsv): Rgb {
		val h = ((hsv.h % 360f) + 360f) % 360f
		val s = hsv.s.coerceIn(0f, 1f)
		val v = hsv.v.coerceIn(0f, 1f)
		val c = v * s
		val x = c * (1 - kotlin.math.abs((h / 60f) % 2f - 1))
		val m = v - c
		val (r, g, b) = when {
			h < 60 -> Triple(c, x, 0f)
			h < 120 -> Triple(x, c, 0f)
			h < 180 -> Triple(0f, c, x)
			h < 240 -> Triple(0f, x, c)
			h < 300 -> Triple(x, 0f, c)
			else -> Triple(c, 0f, x)
		}
		return Rgb(((r + m) * 255).roundToInt(), ((g + m) * 255).roundToInt(), ((b + m) * 255).roundToInt())
	}

	fun rgbToHsv(rgb: Rgb): Hsv {
		val r = rgb.r / 255f
		val g = rgb.g / 255f
		val b = rgb.b / 255f
		val max = maxOf(r, g, b)
		val min = minOf(r, g, b)
		val d = max - min
		val h = when {
			d == 0f -> 0f
			max == r -> 60f * (((g - b) / d) % 6f)
			max == g -> 60f * ((b - r) / d + 2f)
			else -> 60f * ((r - g) / d + 4f)
		}
		return Hsv((h + 360f) % 360f, if (max == 0f) 0f else d / max, max)
	}

	/** A colour temperature as light (Tanner Helland's fit), for swatches of white. */
	fun kelvin(kelvin: Int): Rgb {
		val t = kelvin.coerceIn(1000, 40000) / 100.0
		val r = if (t <= 66) 255.0 else 329.698727446 * (t - 60).pow(-0.1332047592)
		val g = if (t <= 66) 99.4708025861 * ln(t) - 161.1195681661 else 288.1221695283 * (t - 60).pow(-0.0755148492)
		val b = when {
			t >= 66 -> 255.0
			t <= 19 -> 0.0
			else -> 138.5177312231 * ln(t - 10) - 305.0447927307
		}
		return Rgb.of(r.roundToInt(), g.roundToInt(), b.roundToInt())
	}
}

/**
 * The colour wheel. Drawn as a sweep that starts at 3 o'clock and turns
 * clockwise on the screen (Compose's sweepGradient, y grows downwards), with
 * hue 0 there; touching it reads the hue back the same way. Both directions go
 * through these two functions, so what the wheel shows is what is sent (the
 * portal's wheel was mirrored: it showed blue where green went out).
 */
object Wheel {
	/** hue (0–360) under a point at (dx, dy) from the centre, screen coordinates */
	fun hueAt(dx: Float, dy: Float): Float {
		val degrees = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
		return (degrees + 360f) % 360f
	}

	/** saturation under a point: 0 in the middle, 1 at the rim */
	fun saturationAt(dx: Float, dy: Float, radius: Float): Float = (sqrt(dx * dx + dy * dy) / radius).coerceIn(0f, 1f)

	/** where a hue and saturation sit, as (dx, dy) for a wheel of [radius] */
	fun position(hue: Float, saturation: Float, radius: Float): Pair<Float, Float> {
		val angle = Math.toRadians(hue.toDouble())
		return (cos(angle) * radius * saturation).toFloat() to (sin(angle) * radius * saturation).toFloat()
	}

	/** the sweep's stops: colour at fraction i/n is hue 360·i/n */
	fun stops(steps: Int = 12): List<Pair<Float, Rgb>> = (0..steps).map { i -> i.toFloat() / steps to Colors.hsvToRgb(Hsv(360f * i / steps, 1f, 1f)) }
}

/**
 * WLED's colour order (`hw.led.ins[].order`): which byte of the wire carries
 * which channel. The colour check sends pure red, green and blue in turn and
 * the user says what the strip showed; that tells how the LEDs read the wire.
 */
object ColorOrder {
	/** by WLED's code: 0 GRB, 1 RGB, 2 BRG, 3 RBG, 4 BGR, 5 GBR */
	val NAMES = listOf("GRB", "RGB", "BRG", "RBG", "BGR", "GBR")

	fun name(code: Int?): String = NAMES.getOrNull(code ?: -1) ?: "–"

	/** the three steps of the check */
	val STEPS = listOf('R', 'G', 'B')

	/**
	 * The order that makes the strip right. [current] is the code it has now;
	 * [seen] what the strip showed for each of R, G, B sent ('R', 'G', 'B'; any
	 * other answer, or two the same, cannot be fixed by the order → null).
	 * Sent channel c goes on wire byte i where current[i] == c, the LED shows
	 * byte i as N[i] = seen(current[i]); the order to set is N.
	 */
	fun derive(current: Int, seen: Map<Char, Char>): Int? {
		val order = NAMES.getOrNull(current) ?: return null
		if (STEPS.any { seen[it] !in STEPS }) return null
		if (seen.values.toSet().size != 3) return null
		val native = order.map { seen.getValue(it) }.joinToString("")
		return NAMES.indexOf(native).takeIf { it >= 0 }
	}
}

/** A colour of a mockup swatch from a JSON hex or array (nulls for black/none). */
fun colours(json: JsonElement?): List<Rgb> = (json as? JsonArray)?.mapNotNull { Rgb.of(it) }.orEmpty()
