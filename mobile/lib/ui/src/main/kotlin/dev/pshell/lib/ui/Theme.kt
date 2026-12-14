package dev.pshell.lib.ui

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.text.selection.LocalTextSelectionColors
import androidx.compose.foundation.text.selection.TextSelectionColors
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

private val LocalPalette = staticCompositionLocalOf { Palette.Default }

/** Colours, type and motion of the mockup (docs/mockups/pcore-app.html). */
object Theme {
	val colors: Palette
		@Composable @ReadOnlyComposable get() = LocalPalette.current

	private fun sans(weight: Int) = Font(R.font.adwaita_sans, FontWeight(weight), variationSettings = FontVariation.Settings(FontVariation.weight(weight)))

	val sans = FontFamily(sans(300), sans(400), sans(500), sans(600), sans(700))
	val mono = FontFamily(Font(R.font.adwaita_mono))
	val symbols = FontFamily(Font(R.font.symbols))

	/** A text style at the mockup's px (= dp/sp) size and weight. */
	fun text(size: Float, weight: Int = 400, spacing: TextUnit = 0.sp) =
		TextStyle(fontFamily = sans, fontSize = size.sp, fontWeight = FontWeight(weight), letterSpacing = spacing, lineHeight = 1.25.em)

	object Motion {
		val standard = CubicBezierEasing(0.2f, 0.0f, 0.0f, 1.0f)
		const val medium = 250
		const val extraLong = 500
	}
}

/**
 * Provides the palette; a new one (a wallpaper palette later) fades in.
 * [accent]: the app's own colour, which becomes the palette's primary.
 */
@Composable
fun PshellTheme(palette: Palette, accent: AppAccent? = null, content: @Composable () -> Unit) {
	val target = accent?.apply(palette) ?: palette
	var shown by remember { mutableStateOf(target) }
	var from by remember { mutableStateOf(target) }
	val progress = remember { Animatable(1f) }
	LaunchedEffect(target) {
		if (target == shown) return@LaunchedEffect
		from = shown
		progress.snapTo(0f)
		progress.animateTo(1f, tween(Theme.Motion.extraLong, easing = Theme.Motion.standard)) { shown = from.mix(target, value) }
		shown = target
	}
	val palette = shown
	val scheme = (if (palette.dark) darkColorScheme() else lightColorScheme()).copy(
		primary = palette.primary, onPrimary = palette.onPrimary, primaryContainer = palette.primarySoft, onPrimaryContainer = palette.fg,
		secondary = palette.primary, background = palette.bg, onBackground = palette.fg,
		surface = palette.bg, onSurface = palette.fg, surfaceVariant = palette.surface2, onSurfaceVariant = palette.muted,
		surfaceContainer = palette.surface, surfaceContainerHigh = palette.surface, surfaceContainerHighest = palette.surface2,
		surfaceContainerLow = palette.surface, error = palette.red, outline = palette.faint, outlineVariant = palette.line,
		inverseSurface = palette.surface3, inverseOnSurface = palette.fg, inversePrimary = palette.primary,
	)
	MaterialTheme(colorScheme = scheme) {
		CompositionLocalProvider(
			LocalPalette provides palette,
			LocalTextSelectionColors provides TextSelectionColors(palette.primary, palette.primary.copy(alpha = 0.3f)),
			content = content,
		)
	}
}

/**
 * The shell's icons: Material Design glyphs of the symbols font, by the
 * names of style/theme/Icons.qml (assets/icons.json, generated at build time).
 */
object Icons {
	private var glyphs: Map<String, String> = emptyMap()

	fun load(context: Context) {
		if (glyphs.isNotEmpty()) return
		glyphs = runCatching {
			context.assets.open("icons.json").bufferedReader().use { Json.parseToJsonElement(it.readText()) }
				.jsonObject.mapValues { it.value.jsonPrimitive.content }
		}.getOrDefault(emptyMap())
	}

	fun has(name: String) = glyphs.containsKey(name)

	operator fun get(name: String): String = glyphs[name] ?: glyphs["help_circle_outline"] ?: "?"
}
