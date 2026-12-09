package dev.pshell.work

import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.str
import dev.pshell.work.data.Records
import dev.pshell.work.data.Remote
import dev.pshell.work.data.Teamwork
import dev.pshell.work.data.TeamworkAccess
import dev.pshell.work.data.json
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

/** pcore's merge (the higher clock wins each field) in memory, for the phone's records. */
class FakeCore : Remote {
	val fields = HashMap<String, MutableMap<String, JsonElement>>()
	val clocks = HashMap<String, MutableMap<String, String>>()
	private val log = ArrayList<String>()
	var down = false

	fun write(id: String, values: Map<String, Any?>, stamp: String) {
		val f = fields.getOrPut(id) { HashMap() }
		val c = clocks.getOrPut(id) { HashMap() }
		for ((name, value) in values) if (c[name] == null || stamp > c[name]!!) {
			f[name] = json(value)
			c[name] = stamp
		}
		log += id
	}

	override suspend fun pull(since: Long): JsonElement {
		if (down) throw dev.pshell.lib.core.ApiError(0, "offline", "down")
		val records = log.drop(since.toInt()).distinct().map { mapOf("id" to it, "fields" to fields[it], "clocks" to clocks[it]) }
		return json(mapOf("records" to records, "changes" to emptyList<Any>(), "cursor" to log.size, "more" to false))
	}

	override suspend fun push(records: List<Map<String, Any?>>, changes: List<Map<String, Any?>>): JsonElement {
		if (down) throw dev.pshell.lib.core.ApiError(0, "offline", "down")
		for (record in records) {
			val id = record["id"] as String
			@Suppress("UNCHECKED_CAST") val stamps = record["clocks"] as Map<String, String>
			val values = (record["fields"] as JsonObject)
			for ((name, value) in values) write(id, mapOf(name to value), stamps.getValue(name))
		}
		return json(mapOf("records" to records.map { mapOf("id" to it["id"], "fields" to fields[it["id"]], "clocks" to clocks[it["id"]]) }))
	}

	override suspend fun document(id: String): JsonElement? = null
}

class SyncTest {
	private fun records(core: FakeCore, node: String) = Records(Files.createTempDirectory("work-test").toFile(), core, node, "qtrack")

	@Test
	fun timerFieldsMergeByTheirOwnClocks() = runBlocking {
		val core = FakeCore()
		val phone = records(core, "phone")
		// the PC started a timer
		core.write("s:a", mapOf("p" to "Shop", "d" to "Import", "run" to mapOf("state" to "active")), "000000000001000-0000-pc")
		phone.pull()
		// the phone pauses offline …
		core.down = true
		phone.put("s:a", mapOf("run" to mapOf("state" to "paused")))
		// … while the PC renames it later
		core.write("s:a", mapOf("d" to "Import fix"), "999999999999999-0000-pc")
		core.down = false
		phone.flush()
		phone.pull()
		val merged = phone.get("s:a")!!
		assertEquals("paused", merged["run"]["state"].str)
		assertEquals("Import fix", merged["d"].str)
		assertEquals(0, phone.waiting)
	}

	@Test
	fun anOfflineEditLosesToALaterOneElsewhere() = runBlocking {
		val core = FakeCore()
		val phone = records(core, "phone")
		core.write("s:a", mapOf("run" to mapOf("state" to "active")), "000000000001000-0000-pc")
		phone.pull()
		core.down = true
		phone.put("s:a", mapOf("run" to mapOf("state" to "paused")))
		// the PC stopped it after the phone's pause (a later clock)
		core.write("s:a", mapOf("run" to mapOf("state" to "stopped")), "999999999999999-0000-pc")
		core.down = false
		phone.flush()
		assertEquals("stopped", phone.get("s:a")!!["run"]["state"].str)
	}

	@Test
	fun theSendLockAnswersWithPcoresRecord() = runBlocking {
		val core = FakeCore()
		val phone = records(core, "phone")
		core.write("d:2026-12-09", mapOf("lock" to mapOf("by" to "cogi", "until" to 9_999_999_999L), "t_x" to mapOf("task" to 1)), "000000000005000-0000-pc")
		val probe = phone.pushNow("d:2026-12-09", mapOf("lock" to null), "000000000000000-0000-probe")
		assertEquals("cogi", probe["lock"]["by"].str)
		assertTrue(probe.containsKey("t_x"))
		val mine = phone.pushNow("d:2026-12-09", mapOf("lock" to mapOf("by" to "Pixel")))
		assertEquals("Pixel", mine["lock"]["by"].str)
	}

	@Test
	fun teamworkTickets() {
		val payload = dev.pshell.lib.core.parseJson(
			"""{"tasks":[{"id":4812,"name":"Checkout:  address validation","tasklistId":5,"dueDate":"2026-12-11"},{"id":7,"name":"Loose","projectId":9}],
			"included":{"projects":{"261":{"id":261,"name":"Shop relaunch"}},"tasklists":{"5":{"id":5,"name":"Sprint","projectId":261}}}}""",
		)
		val tickets = Teamwork.normalize(payload, "https://x.teamwork.com")
		assertEquals(4812L, tickets[0].taskId)
		assertEquals(261L, tickets[0].projectId)
		assertEquals("Checkout: address validation", tickets[0].taskName)
		assertEquals("Shop relaunch", tickets[0].projectName)
		assertEquals("https://x.teamwork.com/app/tasks/4812", tickets[0].url)
		assertEquals("Teamwork", tickets[1].projectName)
		assertEquals("Shop relaunch / Checkout: address validation", tickets[0].ref.label)
		assertEquals(55L, Teamwork.timelogId(dev.pshell.lib.core.parseJson("""{"timelog":{"id":55}}""")))
		val access = TeamworkAccess.of(dev.pshell.lib.core.parseJson("""{"base_url":"https://x.teamwork.com/","api_key":"k"}""") as JsonObject)!!
		assertEquals("Basic " + java.util.Base64.getEncoder().encodeToString("k:x".toByteArray()), access.auth())
		assertNull(TeamworkAccess.of(dev.pshell.lib.core.parseJson("""{"base_url":"https://x"}""") as JsonObject))
		assertTrue(payload["tasks"].list.size == 2)
	}
}
