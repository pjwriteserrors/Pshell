package dev.pshell.messages

import dev.pshell.messages.data.Chat
import dev.pshell.messages.data.Customer
import dev.pshell.messages.data.Draft
import dev.pshell.messages.data.Identity
import dev.pshell.messages.data.Notify
import dev.pshell.messages.data.Person
import dev.pshell.messages.data.Shared
import dev.pshell.messages.data.json
import dev.pshell.lib.core.parseJson
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncTest {
	@Test
	fun idsLikeTheAdapters() {
		// scripts/sync/test_mail.py: adapters.short_id("z", "demo|relaunch")
		assertEquals("z:13d3757425efef139f8b", Shared.id("z", "demo|relaunch"))
		assertEquals("c:1733-42", Shared.customerId("1733-42"))
		assertTrue(Shared.customerId("a|b").startsWith("c:") && Shared.customerId("a|b").length == 22)
	}

	@Test
	fun recordsBothWays() {
		val records = mapOf(
			Shared.id("z", "outlook|x") to json(Shared.snoozeFields("outlook|x", 1765000000000)) as JsonObject,
			Shared.id("d", "new") to json(Shared.draftFields(Draft("new", "gmail-1", listOf("anna@example.org"), "Flat", "Hi Anna", 5))) as JsonObject,
			Shared.id("n", "outlook") to json(Shared.levelFields("outlook", "never")) as JsonObject,
			"z:gone" to json(mapOf("kind" to "snooze", "chat" to "a|b", "until" to 1, "_deleted" to true)) as JsonObject,
		)
		assertEquals(mapOf("outlook|x" to 1765000000000L), Shared.snoozed(records))
		assertEquals(Draft("new", "gmail-1", listOf("anna@example.org"), "Flat", "Hi Anna", 5), Shared.drafts(records)["new"])
		assertEquals(mapOf("outlook" to "never"), Shared.levels(records))
		val customers = Shared.customers(mapOf("c:1" to json(Shared.customerFields(Customer("1", "Maschinenringe", "outlook", listOf("Lisa@MR.example"), emptyList()))) as JsonObject))
		assertEquals(listOf("lisa@mr.example"), customers.single().people)
	}

	private fun chat(id: String, account: String, unread: Int, important: Boolean, from: String = "x@y.example", date: Long = 100, mine: Boolean = false) =
		Chat(id, account, "", listOf(Person("", from)), false, date, "", "", mine, unread, 1, false, false, false, 0, listOf("inbox"), important, "", from)

	@Test
	fun notifyLevels() {
		assertTrue(Notify.notifies(Notify.IMPORTANT, true))
		assertFalse(Notify.notifies(Notify.IMPORTANT, false))
		assertTrue(Notify.notifies(Notify.ALL, false))
		assertFalse(Notify.notifies(Notify.NEVER, true))
		assertTrue(Notify.notifies("", true))
		assertEquals("Important only", Notify.label(Notify.IMPORTANT))
	}

	@Test
	fun whatTells() {
		val chats = listOf(
			chat("w|1", "outlook", 1, true),
			chat("w|2", "outlook", 1, false),
			chat("w|3", "outlook", 1, false, from = "lisa@mr.example"),
			chat("p|1", "gmail", 1, false),
			chat("p|2", "gmail", 0, true),
			chat("p|3", "gmail", 1, true, mine = true),
			chat("o|1", "box", 1, true),
			chat("w|4", "outlook", 1, true),
		)
		val customers = listOf(Customer("c1", "MR", "outlook", listOf("lisa@mr.example"), emptyList()))
		val levels = mapOf("gmail" to Notify.ALL, "box" to Notify.NEVER)
		val snoozed = mapOf("w|4" to 2_000L)
		val due = Notify.due(chats, levels, snoozed, customers, setOf(Notify.key(chats[0]).replace("|100", "|99")), 1_000L)
		assertEquals(listOf("w|1", "w|3", "p|1"), due.map { it.id })
		// told once: not again until a newer mail
		assertEquals(listOf("w|3", "p|1"), Notify.due(chats, levels, snoozed, customers, setOf(Notify.key(chats[0])), 1_000L).map { it.id })
		// the snooze is over
		assertEquals(listOf("w|1", "w|3", "p|1", "w|4"), Notify.due(chats, levels, snoozed, customers, emptySet(), 3_000L).map { it.id })
	}

	@Test
	fun identitiesFromTheVault() {
		val fields = parseJson("""{"i_jm": {"id": "jm", "title": "Forum sign-up", "created": 2, "first": "Jonas", "last": "Meier", "birthday": "1982-03-14", "city": "Leipzig",
			"mail": {"address": "jonas.meier82@mail.tm", "password": "x", "gone": false}, "phone": {"number": "+447700900123", "gone": false}},
			"i_al": {"id": "al", "title": "Shop trial", "created": 1, "first": "Anna", "last": "Lorenz", "mail": {"address": "a@mail.tm", "gone": true}, "phone": null},
			"i_old": {"id": "old", "removed": true}}""") as JsonObject
		val list = Identity.all(fields)
		assertEquals(listOf("jm", "al"), list.map { it.id })
		assertEquals("Jonas Meier", list[0].name)
		assertEquals("+447700900123", list[0].phone)
		assertTrue(list[1].mailGone)
		assertEquals("", list[1].phone)
	}
}
