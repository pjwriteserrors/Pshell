package dev.pshell.lib.link

import dev.pshell.lib.core.Account
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WireTest {
	@Test
	fun account() {
		val account = Account("pj", "admin", true)
		assertEquals(account, Wire.accountOf(Wire.account(account)))
		assertNull(Wire.account(null))
		assertNull(Wire.accountOf(null))
		assertNull(Wire.accountOf("null"))
		assertNull(Wire.accountOf("{}"))
	}

	@Test
	fun where() {
		assertEquals(Where("http://10.8.0.1:8097", true), Wire.whereOf(Wire.where(Where("http://10.8.0.1:8097", true))))
		assertEquals(Where.None, Wire.whereOf(Wire.where(Where.None)))
		assertEquals(Where.None, Wire.whereOf(null))
	}

	@Test
	fun pcs() {
		val list = listOf(
			PcState("d1", "cogi", "pc", true, false, mapOf("phone-clipboard" to true, "phone-files" to false), 1700000000.5),
			PcState("d2", "lapi", "laptop", false, null, emptyMap(), 0.0),
		)
		val back = Wire.pcsOf(Wire.pcs(list))
		assertEquals(list, back)
		assertTrue(back[0].on("phone-clipboard"))
		assertFalse(back[0].on("phone-files"))
		assertFalse(back[1].on("phone-clipboard"))
		assertEquals(emptyList<PcState>(), Wire.pcsOf("""[{"name": "no id"}]"""))
		assertEquals(emptyList<PcState>(), Wire.pcsOf("garbage"))
	}

	@Test
	fun pluginsAndData() {
		val plugins = Wire.plugins(Wire.data("""{"a": true, "b": false, "c": "true"}"""))
		assertEquals(mapOf("a" to true, "b" to false, "c" to true), plugins)
		assertNull(Wire.data(null))
		assertNull(Wire.data("null"))
		assertEquals(JsonPrimitive(1), Wire.data("""{"x": 1}""")!!.jsonObject["x"])
	}

	@Test
	fun topicsAreCounted() {
		val topics = Topics()
		assertEquals(listOf("calendar", "weather"), topics.add("pc", listOf("calendar", "weather", "calendar")))
		assertEquals(emptyList<String>(), topics.add("pc", listOf("calendar")))
		assertEquals(setOf("calendar", "weather"), topics.of("pc"))
		// calendar is wanted twice: the first release keeps it
		assertEquals(listOf("weather"), topics.remove("pc", listOf("calendar", "weather")))
		assertEquals(listOf("calendar"), topics.remove("pc", listOf("calendar")))
		assertEquals(emptyList<String>(), topics.remove("pc", listOf("calendar")))
		assertEquals(emptyMap<String, Set<String>>(), topics.all())
		topics.add("a", listOf("x"))
		topics.add("b", listOf("y"))
		assertEquals(mapOf("a" to setOf("x"), "b" to setOf("y")), topics.all())
	}

	@Test
	fun query() {
		assertEquals("", Wire.query(emptyMap()))
		assertEquals("ticket=ab%26c", Wire.query(mapOf("ticket" to "ab&c")))
		assertEquals(mapOf("ticket" to "ab&c", "shelf" to "new"), Wire.queryOf(Wire.query(mapOf("ticket" to "ab&c", "shelf" to "new"))))
		assertEquals(emptyMap<String, String>(), Wire.queryOf(""))
	}

	@Test
	fun receive() {
		assertEquals("/blob/abc123", Receive.blobOf("https://0123456789abcdef.pc.pshell/blob/abc123"))
		assertNull(Receive.blobOf("https://x.pc.pshell/upload/abc"))
		assertNull(Receive.blobOf("https://x.pc.pshell/blob/../etc"))
		assertNull(Receive.blobOf("not a url"))
	}

	@Test
	fun strings() {
		assertEquals("[\"a.b\",\"c.d\"]", Wire.strings(setOf("c.d", "a.b")))
		assertEquals(setOf("a.b", "c.d"), Wire.strings(Wire.strings(setOf("c.d", "a.b"))))
		assertEquals(emptySet<String>(), Wire.strings("[]"))
		assertNull(Wire.strings(null as String?))
		assertNull(Wire.strings("{}"))
	}
}
