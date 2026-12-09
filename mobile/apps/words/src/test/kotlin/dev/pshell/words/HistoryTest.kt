package dev.pshell.words

import dev.pshell.words.data.History
import dev.pshell.words.data.Records
import dev.pshell.words.data.Remote
import dev.pshell.words.data.json
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.time.ZoneOffset

/** The history (collection `words`): the PC's ids, merging, the limit, what replaces what. */
class HistoryTest {
	private fun fields(vararg pairs: Pair<String, Any?>) = json(mapOf(*pairs)) as JsonObject

	@Test
	fun idsAreThePcs() {
		// scripts/sync/test_words.py has the same
		assertEquals("d:e45522728840c735", History.wordId("Fernweh"))
		assertEquals("d:e45522728840c735", History.wordId(" fernweh "))
		assertEquals("t:df00df929ce39712", History.translationId("Kündigungsfrist", "en"))
		assertFalse(History.translationId("Hallo", "en") == History.translationId("Hallo", "fr"))
	}

	@Test
	fun newestFirstOnePerWord() {
		val records = mapOf(
			"d:a" to fields("kind" to "d", "word" to "Kladde", "lang" to "de", "gloss" to "Notizbuch", "at" to 2000),
			"d:b" to fields("kind" to "d", "word" to "wanderlust", "lang" to "en", "at" to 3000),
			"d:c" to fields("kind" to "d", "word" to "kladde", "at" to 100),
			"d:d" to fields("kind" to "d", "word" to "", "at" to 5000),
			"t:a" to fields("kind" to "t", "text" to "Hallo", "result" to "Hello", "source" to "de", "target" to "en", "at" to 4000),
		)
		assertEquals(listOf("wanderlust", "Kladde"), History.items(records, "d").map { it.word })
		assertEquals(listOf("Hello"), History.items(records, "t").map { it.result })
	}

	@Test
	fun beyondTheLimit() {
		val records = (1..105).associate { "d:$it" to fields("kind" to "d", "word" to "w$it", "at" to it) } +
			(1..3).associate { "t:$it" to fields("kind" to "t", "text" to "t$it", "target" to "de", "at" to it) }
		assertEquals((1..5).map { "d:$it" }.toSet(), History.beyond(records).toSet())
	}

	@Test
	fun typedOnReplacesWhatCameBefore() {
		val now = 1_000_000L
		val records = mapOf(
			History.translationId("The meet", "de") to fields("kind" to "t", "text" to "The meet", "result" to "Das Treffen", "target" to "de", "at" to now - 5_000),
			History.translationId("The", "de") to fields("kind" to "t", "text" to "The", "result" to "Der", "target" to "de", "at" to now - 120_000),
		)
		val (item, gone) = History.translation(records, "The meeting moved.", "Das Treffen wurde verschoben.", "en", "de", now)
		assertEquals(History.translationId("The meeting moved.", "de"), item.id)
		// within the minute only
		assertEquals(listOf(History.translationId("The meet", "de")), gone)
		assertEquals(160, History.word("x", "de", "y".repeat(400), now).gloss.length)
	}

	@Test
	fun ago() {
		val now = 1_765_300_000_000L
		assertEquals("now", History.ago(now - 10_000, now))
		assertEquals("5 min", History.ago(now - 300_000, now))
		assertEquals("2 h", History.ago(now - 7_200_000, now))
		assertEquals("", History.ago(0, now))
		assertTrue(History.ago(now - 3 * 86_400_000L, now, ZoneOffset.UTC).length == 3)
	}

	/** pcore as a map: what the phone pushes and pulls */
	private class FakeCore : Remote {
		val stored = LinkedHashMap<String, JsonObject>()
		var seq = 0L
		val changed = LinkedHashMap<String, Long>()
		var down = false

		override suspend fun pull(since: Long): JsonElement {
			if (down) throw dev.pshell.lib.core.ApiError(0, "offline", "down")
			val records = changed.filter { it.value > since }.keys.map { mapOf("id" to it, "fields" to stored[it], "clocks" to emptyMap<String, String>()) }
			return json(mapOf("records" to records, "cursor" to seq, "more" to false))
		}

		override suspend fun push(records: List<Map<String, Any?>>): JsonElement {
			if (down) throw dev.pshell.lib.core.ApiError(0, "offline", "down")
			for (record in records) {
				val id = record["id"] as String
				stored[id] = JsonObject((stored[id] ?: JsonObject(emptyMap())) + (record["fields"] as JsonObject))
				changed[id] = ++seq
			}
			return json(mapOf("records" to records.map { mapOf("id" to it["id"], "fields" to stored[it["id"] as String]) }))
		}

		fun fromPc(id: String, vararg pairs: Pair<String, Any?>) {
			stored[id] = JsonObject((stored[id] ?: JsonObject(emptyMap())) + (json(mapOf(*pairs)) as JsonObject))
			changed[id] = ++seq
		}
	}

	@Test
	fun mergesWithThePc() = runBlocking {
		val core = FakeCore()
		val dir = Files.createTempDirectory("words-records").toFile()
		val records = Records(dir, core, "phone-1", "words")
		val looked = History.word("wanderlust", "en", "A strong desire to travel", 3000)
		records.put(looked.id, History.fields(looked))
		// offline: it waits
		core.down = true
		records.flush()
		assertEquals(1, records.waiting)
		core.down = false
		records.flush()
		assertEquals(0, records.waiting)
		assertEquals("wanderlust", core.stored[looked.id]!!["word"].toString().trim('"'))
		// the PC looked up Fernweh, and wanderlust again later
		core.fromPc(History.wordId("Fernweh"), "kind" to "d", "word" to "Fernweh", "lang" to "de", "gloss" to "Sehnsucht", "at" to 4000)
		core.fromPc(looked.id, "at" to 5000)
		assertTrue(records.pull())
		assertEquals(listOf("wanderlust", "Fernweh"), History.items(records.all(), "d").map { it.word })
		// gone on the PC: gone here
		core.fromPc(History.wordId("Fernweh"), "_deleted" to true)
		records.pull()
		assertEquals(listOf("wanderlust"), History.items(records.all(), "d").map { it.word })
		// kept in a file: a new start has it
		val again = Records(dir, core, "phone-1", "words")
		assertEquals(listOf("wanderlust"), History.items(again.all(), "d").map { it.word })
		// a change made here and not sent yet wins over an older one pulled
		again.put(looked.id, mapOf("gloss" to "mine"))
		core.down = true
		again.flush()
		core.down = false
		core.fromPc(looked.id, "gloss" to "theirs")
		again.pull()
		assertEquals("mine", History.items(again.all(), "d").first().gloss)
	}
}
