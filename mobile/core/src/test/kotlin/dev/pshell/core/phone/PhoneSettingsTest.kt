package dev.pshell.core.phone

import dev.pshell.core.startValues
import dev.pshell.core.ui.Format
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

class PhoneSettingsTest {
	@Test fun countsEachNotificationOfAnApp() {
		var apps = PhoneSettings.counted(emptyMap(), "com.whatsapp", "WhatsApp", 1000)
		apps = PhoneSettings.counted(apps, "com.whatsapp", "", 2000)
		assertEquals(PhoneSettings.Seen("WhatsApp", 2, 2000), apps["com.whatsapp"])
	}

	@Test fun keepsTheMostRecentApps() {
		var apps = emptyMap<String, PhoneSettings.Seen>()
		for (index in 1..5) apps = PhoneSettings.counted(apps, "app.$index", "App $index", index.toLong(), limit = 3)
		assertEquals(setOf("app.3", "app.4", "app.5"), apps.keys)
	}

	@Test fun appsSurviveTheirText() {
		val apps = mapOf("com.paypal" to PhoneSettings.Seen("PayPal \"Pay\"", 3, 1765350000000))
		assertEquals(apps, PhoneSettings.decodeApps(PhoneSettings.encodeApps(apps)))
		assertEquals(emptyMap<String, PhoneSettings.Seen>(), PhoneSettings.decodeApps("not json"))
		assertEquals(emptyMap<String, PhoneSettings.Seen>(), PhoneSettings.decodeApps(null))
	}
}

class ClipHistoryTest {
	@Test fun theSameTextMovesToTheTop() {
		var list = ClipHistory.added(emptyList(), "one", "cogi", 1)
		list = ClipHistory.added(list, "two", "", 2)
		list = ClipHistory.added(list, "one", "iseeu", 3)
		assertEquals(listOf(ClipHistory.Entry("one", "iseeu", 3), ClipHistory.Entry("two", "", 2)), list)
	}

	@Test fun blankTextAndTheLimit() {
		assertEquals(emptyList<ClipHistory.Entry>(), ClipHistory.added(emptyList(), "  ", "", 1))
		var list = emptyList<ClipHistory.Entry>()
		for (index in 1..5) list = ClipHistory.added(list, "text $index", "", index.toLong(), limit = 3)
		assertEquals(listOf("text 5", "text 4", "text 3"), list.map { it.text })
	}

	@Test fun entriesSurviveTheFile() {
		val list = listOf(ClipHistory.Entry("Dr. Weber, Hauptstraße 12\n10115 Berlin", "iseeu", 5), ClipHistory.Entry("482913", "", 4))
		assertEquals(list, ClipHistory.decode(ClipHistory.encode(list)))
		assertEquals(emptyList<ClipHistory.Entry>(), ClipHistory.decode("{}"))
	}

	@Test fun search() {
		assertTrue(ClipHistory.matches("Packstation needs the post number", " POST "))
		assertTrue(ClipHistory.matches("anything", ""))
		assertFalse(ClipHistory.matches("482913", "abc"))
	}

	@Test fun commandsLookLikeCode() {
		assertTrue(ClipHistory.looksLikeCode("git rebase -i origin/main"))
		assertTrue(ClipHistory.looksLikeCode("cd mobile && ./build.sh"))
		assertFalse(ClipHistory.looksLikeCode("https://shop.example.de/checkout/address?step=2"))
		assertFalse(ClipHistory.looksLikeCode("Packstation needs the post number in the second line."))
		assertFalse(ClipHistory.looksLikeCode("482913"))
	}
}

class AskFormTest {
	private fun field(id: String, type: String, default: String? = null) =
		json("id" to id, "label" to id, "type" to type, "default" to default)

	@Test fun oneTextFieldIsAReplyMoreIsAForm() {
		assertTrue(Asks.isReply(listOf(field("MSG", "text"))))
		assertTrue(Asks.isReply(listOf(json("id" to "MSG"))))
		assertFalse(Asks.isReply(listOf(field("PUSH", "toggle"))))
		assertFalse(Asks.isReply(listOf(field("TAG", "text"), field("KIND", "choice"))))
		assertFalse(Asks.isReply(emptyList()))
	}

	@Test fun startValues() {
		val values = startValues(listOf(field("TAG", "text", "v2.4.0"), field("KIND", "choice"), field("PUSH", "toggle"), json("label" to "no id")))
		assertEquals(mapOf("TAG" to "v2.4.0", "KIND" to "", "PUSH" to "false"), values)
	}
}

class ClockTest {
	private val utc = ZoneId.of("UTC")

	@Test fun todayYesterdayAndBefore() {
		val now = 1765350000.0 // 2025-12-10 07:00 UTC
		assertEquals("6:38", Format.clock(now - 22 * 60, now, utc))
		assertEquals("yesterday", Format.clock(now - 86400, now, utc))
		assertEquals("Dec 8", Format.clock(now - 2 * 86400, now, utc))
		assertEquals("", Format.clock(0.0, now, utc))
	}
}
