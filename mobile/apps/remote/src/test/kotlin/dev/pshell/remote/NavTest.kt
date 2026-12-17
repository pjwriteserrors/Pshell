package dev.pshell.remote

import dev.pshell.remote.ui.Nav
import dev.pshell.remote.ui.Tab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NavTest {
	@Test
	fun `the trackpad widget opens the trackpad without the keyboard`() {
		val nav = Nav()
		nav.typing = true
		assertTrue(nav.open("touchpad"))
		assertEquals(Tab.Touchpad, nav.tab)
		assertFalse(nav.typing)
	}

	@Test
	fun `the keyboard key opens the trackpad with the keyboard`() {
		val nav = Nav()
		assertTrue(nav.open("keyboard"))
		assertEquals(Tab.Touchpad, nav.tab)
		assertTrue(nav.typing)
	}

	@Test
	fun `stream opens the PC tab with the sheet, unknown changes nothing`() {
		val nav = Nav()
		nav.open("media")
		assertFalse(nav.open("canvas"))
		assertEquals(Tab.Media, nav.tab)
		nav.open("stream")
		assertEquals(Tab.Pc, nav.tab)
		assertTrue(nav.streaming)
	}

	@Test
	fun `links open the windows page and the trackpad by either name`() {
		val nav = Nav()
		assertTrue(nav.open("windows"))
		assertEquals(Tab.Pc, nav.tab)
		assertEquals(dev.pshell.remote.ui.Page.Windows, nav.pages.last())
		assertTrue(nav.open("trackpad"))
		assertEquals(Tab.Touchpad, nav.tab)
		assertTrue(nav.pages.isEmpty())
	}
}
