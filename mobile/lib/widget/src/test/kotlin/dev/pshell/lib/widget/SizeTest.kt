package dev.pshell.lib.widget

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import org.junit.Assert.assertEquals
import org.junit.Test

class SizeTest {
	@Test
	fun `a size maps to the cells it covers`() {
		assertEquals(WSize.S11, WSize.of(DpSize(70.dp, 70.dp)))
		assertEquals(WSize.S21, WSize.of(DpSize(150.dp, 70.dp)))
		assertEquals(WSize.S22, WSize.of(DpSize(150.dp, 150.dp)))
		assertEquals(WSize.S41, WSize.of(DpSize(320.dp, 80.dp)))
		assertEquals(WSize.S42, WSize.of(DpSize(320.dp, 160.dp)))
		assertEquals(WSize.S43, WSize.of(DpSize(320.dp, 200.dp)))
		assertEquals(WSize.S44, WSize.of(DpSize(320.dp, 320.dp)))
		assertEquals(WSize.S12, WSize.of(DpSize(70.dp, 150.dp)))
	}

	@Test
	fun `each class's own minimum maps back to it`() {
		for (size in WSize.entries) assertEquals(size, WSize.of(size.dp))
	}
}
