package dev.pshell.lib.ui

import androidx.compose.ui.graphics.Color
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test

class PaletteTest {
	private val wallust = Json.parseToJsonElement(
		"""{"background": "#f4efe6", "foreground": "#2a2420", "colors": ["#2a2420", "#b0413e", "#4f7a3a", "#a8741a", "#2f5d8c", "#7d4f9e", "#2d7f7f", "#cccccc"]}""",
	)

	@Test
	fun defaultSurvivesTheWire() {
		assertEquals(Palette.Default, Palette.decode(Palette.Default.encode()))
	}

	@Test
	fun derivedSurvivesTheWire() {
		val light = Palette.fromTheme(wallust)!!
		assertFalse(light.dark)
		val back = Palette.decode(light.encode())!!
		assertEquals(light, back)
		assertEquals(Color(0xFFF4EFE6), back.bg)
	}

	@Test
	fun decodeRefusesWhatIsNoPalette() {
		assertNull(Palette.decode(null))
		assertNull(Palette.decode("nonsense"))
		assertNull(Palette.decode("""{"argb": [1, 2, 3]}"""))
		assertNull(Palette.decode("""{"argb": ["a", 2, 3, 4, 5, 6, 7, 8, 9, 10, 11, 12, 13, 14, 15, 16]}"""))
	}

	@Test
	fun fromThemeNeedsBackgroundAndForeground() {
		assertNull(Palette.fromTheme(Json.parseToJsonElement("""{"foreground": "#ffffff"}""")))
		assertNull(Palette.fromTheme(null))
	}
}
