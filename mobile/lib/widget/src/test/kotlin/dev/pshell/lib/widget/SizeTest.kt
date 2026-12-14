package dev.pshell.lib.widget

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class SizeTest {
	// the user's phone: 1080 px wide, 5 columns 950 px, a column pitch of 200 px, a row pitch of 266 px
	private fun cells(c: Int, r: Int, density: Float) = DpSize(((176f * c + 24f * (c - 1)) / density).dp, ((219f * r + 47f * (r - 1)) / density).dp)

	@Test
	fun `the cells of the phone's 5×6 grid map to their class at Samsung's densities`() {
		for (density in listOf(2.25f, 2.625f)) {
			assertEquals("$density", WSize.S11, WSize.of(cells(1, 1, density)))
			assertEquals("$density", WSize.S21, WSize.of(cells(2, 1, density)))
			assertEquals("$density", WSize.S31, WSize.of(cells(3, 1, density)))
			assertEquals("$density", WSize.S41, WSize.of(cells(5, 1, density)))
			assertEquals("$density", WSize.S22, WSize.of(cells(2, 2, density)))
			assertEquals("$density", WSize.S32, WSize.of(cells(3, 2, density)))
			assertEquals("$density", WSize.S42, WSize.of(cells(5, 2, density)))
			assertEquals("$density", WSize.S43, WSize.of(cells(5, 3, density)))
			assertEquals("$density", WSize.S44, WSize.of(cells(5, 4, density)))
			assertEquals("$density", WSize.S12, WSize.of(cells(1, 2, density)))
		}
	}

	@Test
	fun `each class's own minimum maps back to it`() {
		for (size in WSize.entries) assertEquals(size, WSize.of(size.dp))
	}
}
