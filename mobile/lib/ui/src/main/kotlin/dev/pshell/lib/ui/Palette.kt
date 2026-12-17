package dev.pshell.lib.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * The colour roles of docs/mockups/pcore-app.html (`--bg` … `--red`). They
 * are derived from a background, a foreground and the 16 terminal colours
 * like the shell does (style/theme/Theme.qml): surfaces are the foreground
 * tinted over the background, the accent is the most vivid colour that
 * still reads. [Default] is the mockup's "Standard"; a wallpaper palette
 * from the PC replaces it at runtime through [PshellTheme].
 */
data class Palette(
	val bg: Color,
	val fg: Color,
	val surface: Color,
	val surface2: Color,
	val surface3: Color,
	val line: Color,
	val muted: Color,
	val faint: Color,
	val primary: Color,
	val onPrimary: Color,
	val blue: Color,
	val green: Color,
	val amber: Color,
	val pink: Color,
	val cyan: Color,
	val red: Color,
	val dark: Boolean = true,
	/** how opaque the home screen widgets' backgrounds are, 0…1 (netcore's setting, the same for every app) */
	val widgetAlpha: Float = 1f,
	/** netcore's language for every app ("en", "de"), an app may override it (Lang) */
	val lang: String = "en",
) {
	val primarySoft: Color get() = primary.copy(alpha = 0.15f)

	/** a home screen widget's background */
	val widget: Color get() = surface.copy(alpha = 0.88f)

	fun mix(other: Palette, t: Float) = Palette(
		lerp(bg, other.bg, t), lerp(fg, other.fg, t), lerp(surface, other.surface, t), lerp(surface2, other.surface2, t),
		lerp(surface3, other.surface3, t), lerp(line, other.line, t), lerp(muted, other.muted, t), lerp(faint, other.faint, t),
		lerp(primary, other.primary, t), lerp(onPrimary, other.onPrimary, t), lerp(blue, other.blue, t), lerp(green, other.green, t),
		lerp(amber, other.amber, t), lerp(pink, other.pink, t), lerp(cyan, other.cyan, t), lerp(red, other.red, t),
		if (t < 0.5f) dark else other.dark, other.widgetAlpha, other.lang,
	)

	/**
	 * The roles as JSON (`{argb: [16 ints], dark}`): how the base app hands its
	 * palette to the feature apps (docs/core.md › App, "Feature apps").
	 */
	fun encode(): String = JsonObject(mapOf(
		"argb" to JsonArray(listOf(bg, fg, surface, surface2, surface3, line, muted, faint, primary, onPrimary, blue, green, amber, pink, cyan, red)
			.map { JsonPrimitive(it.toArgb()) }),
		"dark" to JsonPrimitive(dark),
		"widgetAlpha" to JsonPrimitive(widgetAlpha),
		"lang" to JsonPrimitive(lang),
	)).toString()

	companion object {
		/** The mockup's "Standard": the shell's own palette without a wallpaper. */
		val Default = Palette(
			bg = Color(0xFF151312), fg = Color(0xFFEAE3D9),
			surface = Color(0xFF1E1B19), surface2 = Color(0xFF272321), surface3 = Color(0xFF312C29), line = Color(0xFF3D3733),
			muted = Color(0xFFA59D94), faint = Color(0xFF6C655F),
			primary = Color(0xFF6F9FD8), onPrimary = Color(0xFF0B1422),
			blue = Color(0xFF6F9FD8), green = Color(0xFF8FB573), amber = Color(0xFFE0A458), pink = Color(0xFFB58BD6),
			cyan = Color(0xFF5FB3B3), red = Color(0xFFE07A5F),
		)

		/** `#rrggbb` or `#aarrggbb`; null for anything else. */
		fun parse(hex: String): Color? {
			val digits = hex.trim().removePrefix("#")
			val value = digits.toLongOrNull(16) ?: return null
			return when (digits.length) {
				6 -> Color(0xFF000000L or value)
				8 -> Color(value)
				else -> null
			}
		}

		/**
		 * The phone daemon's `theme` topic (wallust: `{background, foreground,
		 * colors: [color0 … color15], wallpaper}`); null when it says nothing usable.
		 */
		fun fromTheme(json: JsonElement?): Palette? {
			val theme = json as? JsonObject ?: return null
			fun text(value: JsonElement?) = (value as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content.orEmpty()
			val bg = parse(text(theme["background"])) ?: return null
			val fg = parse(text(theme["foreground"])) ?: return null
			val colors = (theme["colors"] as? JsonArray).orEmpty().map { parse(text(it)) ?: fg }
			return derive(bg, fg, colors)
		}

		/**
		 * The phone's own colours: Android's dynamic colours (Material You),
		 * which One UI derives from the phone's wallpaper. Dark or light as the
		 * phone is set. The role colours (blue, green, …) keep their hue but
		 * lean a little towards the wallpaper's accent so they sit with it.
		 * Null before Android 12.
		 */
		fun fromSystem(context: android.content.Context): Palette? {
			if (android.os.Build.VERSION.SDK_INT < 31) return null
			fun c(id: Int) = Color(context.resources.getColor(id, context.theme))
			val night = (context.resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) != android.content.res.Configuration.UI_MODE_NIGHT_NO
			val bg = if (night) c(android.R.color.system_neutral1_900) else c(android.R.color.system_neutral1_50)
			val fg = if (night) c(android.R.color.system_neutral1_100) else c(android.R.color.system_neutral1_900)
			val accent = if (night) c(android.R.color.system_accent1_200) else c(android.R.color.system_accent1_600)
			fun lean(role: Color) = harmonize(role, accent)
			val base = derive(bg, fg, listOf(Default.bg, lean(Default.red), lean(Default.green), lean(Default.amber), lean(Default.blue), lean(Default.pink), lean(Default.cyan)))
			val onAccent = if (night) c(android.R.color.system_accent1_800) else c(android.R.color.system_accent1_0)
			return base.copy(primary = accent, onPrimary = onAccent)
		}

		/** [color] with its hue turned up to 15° towards [towards] (Material's harmonisation) */
		fun harmonize(color: Color, towards: Color): Color {
			val a = hsv(color)
			val b = hsv(towards)
			if (b[1] < 0.08f) return color
			var d = b[0] - a[0]
			if (d > 180f) d -= 360f
			if (d < -180f) d += 360f
			a[0] = (a[0] + d.coerceIn(-15f, 15f) * 0.5f + 360f) % 360f
			return fromHsv(a)
		}

		/** [encode]'s text back; null for anything else. */
		fun decode(text: String?): Palette? {
			val roles = runCatching { Json.parseToJsonElement(text ?: return null) }.getOrNull() as? JsonObject ?: return null
			val argb = (roles["argb"] as? JsonArray)?.map { (it as? JsonPrimitive)?.longOrNull ?: return null } ?: return null
			if (argb.size != 16) return null
			val c = argb.map { Color(it.toInt()) }
			return Palette(c[0], c[1], c[2], c[3], c[4], c[5], c[6], c[7], c[8], c[9], c[10], c[11], c[12], c[13], c[14], c[15],
				dark = (roles["dark"] as? JsonPrimitive)?.content != "false",
				widgetAlpha = (roles["widgetAlpha"] as? JsonPrimitive)?.content?.toFloatOrNull()?.coerceIn(0f, 1f) ?: 1f,
				lang = (roles["lang"] as? JsonPrimitive)?.content?.takeIf { it in Lang.CODES } ?: "en")
		}

		/** [colors] are wallust's color0…color15; 1…6 are red, green, yellow, blue, magenta, cyan. */
		fun derive(bg: Color, fg: Color, colors: List<Color>): Palette {
			val dark = bg.luminance() < 0.35f
			fun tint(alpha: Float) = fg.copy(alpha = alpha).compositeOver(bg)
			fun legible(color: Color, minimum: Float): Color {
				var out = color
				var step = 0
				while (step < 12 && contrast(out, bg) < minimum) {
					out = if (dark) lighter(out, 1.12f) else darker(out, 1.12f)
					step += 1
				}
				return out
			}
			fun slot(index: Int, fallback: Color) = legible(colors.getOrNull(index) ?: fallback, 3.0f)
			val primary = legible(
				(1..6).mapNotNull { colors.getOrNull(it) }.ifEmpty { listOf(fg) }
					.maxBy { saturation(it) * 1.1f + ((contrast(it, bg) - 1.6f) / 4.5f).coerceIn(0f, 1f) * 1.3f },
				3.2f,
			)
			return Palette(
				bg = bg, fg = fg,
				surface = tint(0.045f), surface2 = tint(0.085f), surface3 = tint(0.13f), line = tint(0.17f),
				muted = tint(0.68f), faint = tint(0.41f),
				primary = primary, onPrimary = if (contrast(primary, bg) >= contrast(primary, fg)) bg else fg,
				red = slot(1, Default.red), green = slot(2, Default.green), amber = slot(3, Default.amber),
				blue = slot(4, Default.blue), pink = slot(5, Default.pink), cyan = slot(6, Default.cyan),
				dark = dark,
			)
		}

		fun contrast(a: Color, b: Color): Float {
			val la = a.luminance()
			val lb = b.luminance()
			return (max(la, lb) + 0.05f) / (min(la, lb) + 0.05f)
		}

		/** hue 0…360, saturation and value 0…1, like android.graphics.Color.colorToHSV (pure, for the JVM tests) */
		private fun hsv(color: Color): FloatArray {
			val r = color.red
			val g = color.green
			val b = color.blue
			val high = max(r, max(g, b))
			val low = min(r, min(g, b))
			val delta = high - low
			val hue = when {
				delta == 0f -> 0f
				high == r -> 60f * (((g - b) / delta) % 6f)
				high == g -> 60f * ((b - r) / delta + 2f)
				else -> 60f * ((r - g) / delta + 4f)
			}.let { if (it < 0f) it + 360f else it }
			return floatArrayOf(hue, if (high == 0f) 0f else delta / high, high)
		}

		private fun fromHsv(value: FloatArray): Color {
			val (h, s, v) = Triple(value[0], value[1].coerceIn(0f, 1f), value[2].coerceIn(0f, 1f))
			val c = v * s
			val x = c * (1f - abs((h / 60f) % 2f - 1f))
			val m = v - c
			val (r, g, b) = when ((h / 60f).toInt().coerceIn(0, 5)) {
				0 -> Triple(c, x, 0f)
				1 -> Triple(x, c, 0f)
				2 -> Triple(0f, c, x)
				3 -> Triple(0f, x, c)
				4 -> Triple(x, 0f, c)
				else -> Triple(c, 0f, x)
			}
			return Color(r + m, g + m, b + m)
		}

		private fun saturation(color: Color) = hsv(color)[1]

		private fun lighter(color: Color, factor: Float): Color {
			val value = hsv(color)
			value[2] *= factor
			if (value[2] > 1f) {
				value[1] = (value[1] - (value[2] - 1f)).coerceAtLeast(0f)
				value[2] = 1f
			}
			return fromHsv(value)
		}

		private fun darker(color: Color, factor: Float): Color {
			val value = hsv(color)
			value[2] /= factor
			return fromHsv(value)
		}
	}
}
