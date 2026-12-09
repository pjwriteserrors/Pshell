package dev.pshell.messages

import dev.pshell.messages.data.Chat
import dev.pshell.messages.data.Customer
import dev.pshell.messages.data.Line
import dev.pshell.messages.data.Mail
import dev.pshell.messages.data.Person
import dev.pshell.messages.data.Snapshot
import dev.pshell.messages.data.Threads
import dev.pshell.lib.core.parseJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class ThreadsTest {
	private val zone = ZoneId.of("Europe/Berlin")
	private fun s(text: String) = ZonedDateTime.of(java.time.LocalDateTime.parse(text), zone).toEpochSecond()

	private fun mail(id: String, at: String, mine: Boolean = false) =
		Mail(id, Person("Lisa", "lisa@mr.example"), emptyList(), emptyList(), s(at), mine, true, false, "", "text $id", emptyList())

	private fun chat(id: String, account: String, at: String, folders: List<String> = listOf("inbox"), unread: Int = 0, people: List<String> = listOf("lisa@mr.example")) =
		Chat(id, account, "Subject $id", people.map { Person(it.substringBefore('@'), it) }, people.size > 1, s(at), "preview $id", "", false, unread, 1, false, false,
			false, 0, folders, false, "", people.first())

	@Test
	fun daysBetweenMails() {
		val today = LocalDate.parse("2026-12-09")
		val lines = Threads.lines(listOf(mail("b", "2026-12-09T12:40"), mail("a", "2026-12-07T09:00"), mail("c", "2026-12-09T13:00", mine = true)), zone, today)
		assertEquals(listOf("Monday", "a", "Today", "b", "c"), lines.map { if (it is Line.Day) it.text else (it as Line.One).mail.id })
		assertEquals("Yesterday", Threads.dayName(LocalDate.parse("2026-12-08"), today))
		assertEquals("Dec 2", Threads.dayName(LocalDate.parse("2026-12-02"), today))
		assertEquals("Dec 2, 2025", Threads.dayName(LocalDate.parse("2025-12-02"), today))
	}

	@Test
	fun shortTimes() {
		val now = ZonedDateTime.of(java.time.LocalDateTime.parse("2026-12-09T20:30"), zone).toInstant()
		assertEquals("14:02", Threads.short(s("2026-12-09T14:02"), zone, now))
		assertEquals("Mon", Threads.short(s("2026-12-07T09:00"), zone, now))
		assertEquals("Dec 2", Threads.short(s("2026-12-02T09:00"), zone, now))
		assertEquals("Dec 2025", Threads.short(s("2025-12-02T09:00"), zone, now))
	}

	@Test
	fun chatsByMailboxAndFolder() {
		val chats = listOf(
			chat("w1", "outlook", "2026-12-09T14:02", unread = 2),
			chat("p1", "gmail", "2026-12-09T12:40", unread = 1),
			chat("w2", "outlook", "2026-12-07T09:00", listOf("sent")),
			chat("p2", "gmail", "2026-12-06T09:00", listOf("inbox", "archive")),
			chat("o1", "gmail", "2026-12-05T09:00", listOf("other")),
		)
		val archived = listOf(chat("a1", "gmail", "2026-12-01T09:00", listOf("archive")).copy(archived = true))
		assertEquals(listOf("w1", "p1", "w2", "p2", "o1"), Threads.shown(chats, archived, "", "").map { it.id })
		assertEquals(listOf("w1", "w2"), Threads.shown(chats, archived, "outlook", "").map { it.id })
		assertEquals(listOf("p1", "p2"), Threads.shown(chats, archived, "gmail", "inbox").map { it.id })
		assertEquals(listOf("w2"), Threads.shown(chats, archived, "", "sent").map { it.id })
		assertEquals(listOf("p2", "a1"), Threads.shown(chats, archived, "gmail", "archive").map { it.id })
		assertEquals(listOf("o1"), Threads.shown(chats, archived, "", "other").map { it.id })
		assertEquals(listOf("p1"), Threads.shown(chats, archived, "", "", "preview p1").map { it.id })
		assertEquals(mapOf("outlook" to 2, "gmail" to 1), Threads.unreadBy(chats, emptyMap(), 0))
		assertEquals(listOf("inbox" to 2, "sent" to 0), Threads.folders(chats, archived, "outlook").map { it.first.id to it.second })
		assertEquals(listOf("inbox", "archive", "other"), Threads.folders(chats, archived, "gmail").map { it.first.id })
	}

	@Test
	fun customerHistory() {
		val chats = listOf(
			chat("w1", "outlook", "2026-12-09T14:02", people = listOf("lisa@mr.example")),
			chat("w2", "outlook", "2026-12-07T09:00", people = listOf("marcus@mr.example", "lisa@mr.example")),
			chat("w3", "outlook", "2026-12-06T09:00", people = listOf("tom@else.example")),
			chat("p1", "gmail", "2026-12-08T09:00", people = listOf("lisa@mr.example")),
		)
		val customer = Customer("c1", "Maschinenringe", "outlook", listOf("lisa@mr.example", "marcus@mr.example"), emptyList())
		assertEquals(listOf("w1", "w2"), Threads.ofCustomer(chats, customer).map { it.id })
		assertEquals(listOf("lisa@mr.example" to "w1", "marcus@mr.example" to "w2"), Threads.recentPeople(chats, customer).map { it.first.email to it.second.id })
		assertEquals("BB", Threads.initials("Bezahlbare Blumen"))
		assertEquals("TK", Threads.initials("Techniker Krankenkasse"))
		assertEquals("DH", Threads.initials("DHL"))
	}

	@Test
	fun snapshotOfTheTopic() {
		val json = parseJson("""{"known": true, "running": true, "accounts": [{"id": "outlook", "kind": "outlook", "address": "pj@codegiganten.de", "own": ["pj@codegiganten.de", "philipp@codegiganten.de"], "notify": "all"}],
			"chats": [{"id": "outlook|x", "account": "outlook", "people": [{"name": "Lisa", "email": "Lisa@MR.example"}], "date": 1765285320, "unread": 2, "folders": ["inbox"], "important": true, "from": "lisa@mr.example"}],
			"archived": [{"id": "outlook|y", "account": "outlook", "date": 1, "folders": ["archive"]}],
			"open": {"id": "outlook|x", "loading": false, "messages": [{"id": "m1", "from": {"name": "Lisa", "email": "lisa@mr.example"}, "date": 1765285320, "text": "Hi",
				"attachments": [{"id": "a1", "name": "Delivery note.pdf", "size": 1200, "type": "application/pdf"}]}]}, "assistant": true}""")
		val snapshot = Snapshot.of(json)!!
		assertEquals("Work", snapshot.accounts.single().title)
		assertEquals(listOf("pj@codegiganten.de", "philipp@codegiganten.de"), snapshot.accounts.single().from)
		assertEquals("lisa@mr.example", snapshot.chats.single().people.single().email)
		assertTrue(snapshot.chats.single().important)
		assertTrue(snapshot.archived.single().archived)
		assertEquals("Delivery note.pdf", snapshot.open!!.mails.single().attachments.single().name)
		assertEquals(2, snapshot.unread)
		assertEquals(null, Snapshot.of(null))
		assertEquals(Instant.ofEpochSecond(1765285320), Instant.ofEpochSecond(snapshot.chats.single().date))
	}
}
