package dev.pshell.lib.link

import dev.pshell.lib.core.str
import org.junit.Assert.assertEquals
import org.junit.Test

class CoreConnectionTest {
	private fun pc(id: String, linked: Boolean) = PcState(id, id, "pc", linked, null, emptyMap(), 0.0)

	@Test
	fun `input reaches only a linked PC of a base app that takes it`() {
		val pcs = listOf(pc("cogi", true), pc("iseeu", false))
		assertEquals(CoreConnection.Delivery.Ok, CoreConnection.delivery(true, 2, "cogi", pcs))
		assertEquals(CoreConnection.Delivery.NotLinked, CoreConnection.delivery(true, 2, "iseeu", pcs))
		assertEquals(CoreConnection.Delivery.NotLinked, CoreConnection.delivery(true, 2, "gone", pcs))
		// the preferred PC: the base app picks a linked one itself
		assertEquals(CoreConnection.Delivery.Ok, CoreConnection.delivery(true, 2, "", pcs))
	}

	@Test
	fun `an older or missing base app is said, not swallowed`() {
		val pcs = listOf(pc("cogi", true))
		assertEquals(CoreConnection.Delivery.OldCore, CoreConnection.delivery(true, 1, "cogi", pcs))
		assertEquals(CoreConnection.Delivery.NoCore, CoreConnection.delivery(false, 2, "cogi", pcs))
	}

	@Test
	fun `a crash goes with its app and version, cut to what the daemon keeps`() {
		val args = CrashReports.args("x".repeat(30_000), "1.0", CrashReports.appName("dev.pshell.remote"))
		assertEquals(CrashReports.MAX, args["trace"].str.length)
		assertEquals("1.0", args["version"].str)
		assertEquals("remote", args["app"].str)
	}
}
