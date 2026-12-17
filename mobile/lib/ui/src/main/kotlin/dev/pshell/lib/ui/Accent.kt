package dev.pshell.lib.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp

/**
 * Each app's own accent (docs/mockups/redesign/kit.css, `--app`): either a
 * role of the shell's palette or a fixed colour, made legible on the
 * palette's background. [PshellTheme] puts it in as the palette's primary,
 * so everything an app draws in `primary` takes its accent.
 */
enum class AppAccent(private val role: ((Palette) -> Color)?, private val fixed: Long = 0) {
	Netcore({ it.primary }),
	Remote({ it.blue }),
	Streams({ it.red }),
	Calendar(null, 0xFF7EC8FF),
	Music({ it.pink }),
	Rhymes(null, 0xFFF2B880),
	Nas(null, 0xFF6CC4B8),
	Files({ it.amber }),
	Messages(null, 0xFF8FA8FF),
	Work(null, 0xFFC8D86A),
	SmartHome(null, 0xFFFFD166),
	Expenses(null, 0xFF46C9A6),
	System({ it.cyan }),
	Health(null, 0xFF9BE36B),
	Games(null, 0xFF8B7BFF),
	Words(null, 0xFFA0B4C8),
	Chat(null, 0xFFE8B98A),
	Mind(null, 0xFFC4A7FF),
	Skin(null, 0xFFF4A7B9),
	Kitchen(null, 0xFFFFA45C);

	/** the accent on [palette]: a fixed colour gets darker on a light background until it reads */
	fun color(palette: Palette): Color {
		val base = role?.invoke(palette) ?: Color(fixed)
		if (role != null) return base
		var out = base
		var step = 0
		while (step < 10 && Palette.contrast(out, palette.bg) < 3f) {
			out = if (palette.dark) lerp(out, Color.White, 0.12f) else lerp(out, Color.Black, 0.12f)
			step += 1
		}
		return out
	}

	/** what is written on the accent */
	fun on(palette: Palette): Color {
		val accent = color(palette)
		val dark = lerp(accent, Color.Black, 0.86f)
		val light = lerp(accent, Color.White, 0.92f)
		return if (Palette.contrast(accent, dark) >= Palette.contrast(accent, light)) dark else light
	}

	/** the palette with this accent as its primary */
	fun apply(palette: Palette): Palette = palette.copy(primary = color(palette), onPrimary = on(palette))

	/** the launcher tile: a dark tone of the accent (flat, like the redesign's icons) */
	fun tile(palette: Palette): Color = color(palette).copy(alpha = 0.2f).compositeOver(Color(0xFF15110F))
}
