package dev.pshell.chat

import dev.pshell.chat.data.Attachment
import dev.pshell.chat.data.Chats
import dev.pshell.chat.data.Message
import dev.pshell.chat.data.Records
import dev.pshell.chat.data.Remote
import dev.pshell.chat.data.json
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class ChatsTest {
	private fun obj(vararg pairs: Pair<String, Any?>) = json(mapOf(*pairs)) as JsonObject

	private val records = mapOf(
		"c:chat-1-1" to obj("kind" to "chat", "title" to "Cache warmup", "provider" to "ollama", "model" to "qwen2.5-coder:14b", "pc" to "iseeu", "created" to 10, "updated" to 50),
		// the launcher's: no ids of its own (`i<seq>`), no time (0)
		"m:chat-1-1:i1" to obj("kind" to "msg", "chat" to "chat-1-1", "seq" to 1, "role" to "assistant", "content" to "Run it.", "model" to "qwen2.5-coder:14b", "at" to 0),
		"m:chat-1-1:i0" to obj("kind" to "msg", "chat" to "chat-1-1", "seq" to 0, "role" to "user", "content" to "How?", "at" to 0,
			"attachments" to listOf(mapOf("name" to "log.txt", "kind" to "text", "content" to "line"))),
		"c:chat-2-2" to obj("kind" to "chat", "title" to "Plant", "provider" to "claude", "model" to "sonnet", "pc" to "cogi", "created" to 60, "updated" to 70),
		"m:chat-2-2:user-60-1" to obj("kind" to "msg", "chat" to "chat-2-2", "seq" to 0, "role" to "user", "content" to "What plant?", "at" to 60,
			"attachments" to listOf(mapOf("name" to "p.jpg", "kind" to "image", "content" to ""))),
		"c:chat-3-3" to obj("kind" to "chat", "_deleted" to true),
		"default" to obj("kind" to "default", "provider" to "ollama", "model" to "x", "pc" to "iseeu"),
	)

	@Test
	fun chatsFromRecordsNewestFirstMessagesInOrder() {
		val chats = Chats.of(records)
		assertEquals(listOf("chat-2-2", "chat-1-1"), chats.map { it.id })
		val first = chats[1]
		assertEquals(listOf("i0", "i1"), first.messages.map { it.id })
		assertEquals(listOf(50L, 50L), first.messages.map { it.at })
		assertEquals("ollama", first.messages[1].provider)
		assertEquals("file_document_outline", first.icon)
		assertEquals("image_outline", chats[0].icon)
		assertEquals("claude", chats[0].messages[0].provider)
	}

	@Test
	fun editDropsWhatCameAfterAndDeleteTakesAll() {
		val chat = Chats.of(records).first { it.id == "chat-1-1" }
		assertEquals(listOf("m:chat-1-1:i1"), Chats.after(chat, 0))
		assertEquals(listOf("c:chat-1-1", "m:chat-1-1:i0", "m:chat-1-1:i1"), Chats.all(chat))
	}

	@Test
	fun requestAsTheLauncherSendsIt() {
		val chat = Chats.of(records).first { it.id == "chat-1-1" }
		val request = Chats.request(chat.messages) { listOf("BASE64") }
		assertEquals("How?\n\n<attached_file name=\"log.txt\">\nline\n</attached_file>", request[0]["content"])
		assertEquals(listOf("BASE64"), request[0]["images"])
		assertEquals(null, request[1]["images"])
	}

	@Test
	fun idsAndTitles() {
		val fixed = object : kotlin.random.Random() {
			override fun nextBits(bitCount: Int) = 0
			override fun nextInt(until: Int) = 42
		}
		assertEquals("chat-1765300000000-42", Chats.makeId("chat", 1765300000000, fixed))
		assertEquals("How do I warm up the cache?", Chats.title("How do I\n warm up   the cache?"))
		assertEquals(54, Chats.title("x".repeat(80)).length)
		assertTrue(Chats.title("x".repeat(80)).endsWith("..."))
	}

	@Test
	fun longMessagesAreCut() {
		val long = Message("user-1-1", 0, "user", "a".repeat(40_000), thinking = "t".repeat(9_000),
			attachments = listOf(Attachment("a.txt", "text", "b".repeat(20_000)), Attachment("b.txt", "text", "c".repeat(20_000)), Attachment("p.jpg", "image", "zzz")))
		val fields = Chats.messageFields("chat-1-1", long)
		val content = fields["content"] as String
		assertTrue(content.length < 30_000)
		assertTrue(content.endsWith("…"))
		assertEquals(8_000, (fields["thinking"] as String).length)
		@Suppress("UNCHECKED_CAST") val attachments = fields["attachments"] as List<Map<String, Any?>>
		assertEquals(20_000, (attachments[0]["content"] as String).length)
		// the attachments together at most 30 000
		assertEquals(10_000, (attachments[1]["content"] as String).length)
		assertEquals("", attachments[2]["content"])
		assertTrue(Chats.size(fields) <= Chats.MAX_RECORD)
	}

	@Test
	fun nonAsciiCountsAsPcoreCountsIt() {
		assertEquals(8, Chats.size("ä"))
		assertEquals(14, Chats.size("😀"))
		assertEquals(6, Chats.size("\n\""))
		val fields = Chats.messageFields("chat-1-1", Message("user-1-1", 0, "user", "ä".repeat(40_000)))
		val content = fields["content"] as String
		assertTrue(Chats.size(fields) <= Chats.MAX_RECORD)
		assertTrue(content.length in 1..10_000)
		assertTrue(content.endsWith("…"))
	}

	/** pcore as a map: what is pushed is there for the next pull */
	private class FakeCore : Remote {
		val stored = LinkedHashMap<String, JsonObject>()
		var seq = 0L
		var offline = false

		override suspend fun pull(since: Long): JsonElement {
			if (offline) throw dev.pshell.lib.core.ApiError(0, "offline", "offline")
			return json(mapOf("records" to stored.map { mapOf("id" to it.key, "fields" to it.value, "clocks" to emptyMap<String, String>()) }, "cursor" to ++seq, "more" to false))
		}

		override suspend fun push(records: List<Map<String, Any?>>): JsonElement {
			if (offline) throw dev.pshell.lib.core.ApiError(0, "offline", "offline")
			for (record in records) stored[record["id"] as String] = JsonObject(((stored[record["id"]] ?: JsonObject(emptyMap())) + (record["fields"] as JsonObject)))
			return json(mapOf("records" to emptyList<Any>()))
		}
	}

	@Test
	fun phoneAndPcMergeOfflineAndBack() = runBlocking {
		val core = FakeCore()
		core.stored["c:chat-9-9"] = obj("kind" to "chat", "title" to "From the PC", "model" to "llama3.1:8b", "pc" to "iseeu", "updated" to 5)
		val dir = Files.createTempDirectory("chats").toFile()
		val phone = Records(dir, core, "phone-x", "chats")
		phone.pull()
		assertEquals(listOf("From the PC"), Chats.of(phone.all()).map { it.title })
		core.offline = true
		phone.put("m:chat-9-9:user-1-1", Chats.messageFields("chat-9-9", Message("user-1-1", 0, "user", "Hi", at = 6)))
		phone.flush()
		assertEquals(1, phone.waiting)
		core.offline = false
		phone.flush()
		assertEquals(0, phone.waiting)
		assertEquals("Hi", Chats.of(Records(dir, core, "phone-x", "chats").also { it.pull() }.all())[0].messages[0].content)
	}
}
