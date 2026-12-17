package dev.pshell.lib.stream

import dev.pshell.lib.core.parseJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MoonlightTest {
	private val uuid = "0f1e2d3c-4b5a-6978-8796-a5b4c3d2e1f0"

	@Test
	fun `the trampoline gets host and app as Moonlight's own shortcuts do`() {
		val launch = Moonlight.launch(Moonlight.Host(uuid, "iseeu"), "Desktop")
		assertEquals("com.limelight", launch.packageName)
		assertEquals("com.limelight.ShortcutTrampoline", launch.className)
		assertEquals(mapOf("UUID" to uuid, "Name" to "iseeu", "AppName" to "Desktop", "HDR" to false), launch.extras)
	}

	@Test
	fun `without an app Moonlight opens the host's list`() {
		val launch = Moonlight.launch(Moonlight.Host(uuid, "iseeu"), null)
		assertEquals(setOf("UUID", "Name"), launch.extras.keys)
	}

	@Test
	fun `a uniqueid that is no UUID is left out, the name finds the host`() {
		val launch = Moonlight.launch(Moonlight.Host("123456789ABCDEF", "iseeu"), "Desktop")
		assertFalse("UUID" in launch.extras)
		assertEquals("iseeu", launch.extras["Name"])
		assertNull(Moonlight.validUuid(""))
		assertEquals(uuid, Moonlight.validUuid(" $uuid "))
	}

	@Test
	fun `serverinfo names the host`() {
		val xml = """<?xml version="1.0" encoding="utf-8"?>
			<root status_code="200"><hostname>iseeu</hostname><appversion>7.1.431.-1</appversion>
			<uniqueid>$uuid</uniqueid><HttpsPort>47984</HttpsPort><PairStatus>0</PairStatus></root>"""
		assertEquals(Moonlight.Host(uuid, "iseeu"), Moonlight.serverInfo(xml))
		assertEquals("a&b", Moonlight.serverInfo("<root><hostname>a&amp;b</hostname></root>")?.name)
		assertNull(Moonlight.serverInfo("<root status_code=\"401\"></root>"))
	}
}

class PowerTest {
	@Test
	fun `power lists the PCs with their stream`() {
		val pcs = PowerPc.list(parseJson("""{"devices":[{"id":"d1","name":"iseeu","kind":"pc","ip":"192.168.178.30","online":true,
			"session":true,"stream":true,"host":"iseeu","waking":false}]}"""))
		assertTrue(pcs.single().stream)
		assertEquals("192.168.178.30", pcs.single().ip)
		assertEquals(emptyList<PowerPc>(), PowerPc.list(parseJson("{}")))
		assertEquals(emptyList<String>(), pcs.single().games)
		assertNull(pcs.single().gameError)
	}

	@Test
	fun `power says what runs on a PC and why a start failed`() {
		val pc = PowerPc.list(parseJson("""{"devices":[{"id":"d1","name":"iseeu","games":["steam:1245620"],
			"game_error":{"id":"custom:ab","error":"gone","at":1800000000.5}}]}""")).single()
		assertEquals(listOf("steam:1245620"), pc.games)
		assertEquals(PowerPc.GameError("custom:ab", "gone", 1800000000.5), pc.gameError)
		assertNull(PowerPc.list(parseJson("""{"devices":[{"id":"d1","game_error":null}]}""")).single().gameError)
	}
}
