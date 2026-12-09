package dev.pshell.work

import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import dev.pshell.work.data.Codec
import dev.pshell.work.data.Fields
import dev.pshell.work.data.Op
import dev.pshell.work.data.Rounding
import dev.pshell.work.data.Tracker
import dev.pshell.work.data.json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

/** The port of qtrack-local against qtrack-local's own results (tools/qtrack_fixtures.py). */
class ParityTest {
	private val data = parseJson(javaClass.getResource("/qtrack_parity.json")!!.readText())
	private val tracker = Tracker(ZoneOffset.ofTotalSeconds(data["offset_seconds"].long.toInt()))

	private fun optLong(value: JsonElement?): Long? = (value as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content?.toLongOrNull()

	@Test
	fun rounding() {
		for (case in data["rounding"].list) {
			val seconds = case["seconds"].long
			assertEquals(case["candidates"].list.map { it.long.toInt() }, Rounding.candidates(seconds))
			assertEquals(case["balanced"].long.toInt(), Rounding.balanced(seconds, case["balance"].long))
			val w = case["window"]
			val range = Rounding.window(w["start"].long, w["end"].long, w["minutes"].long.toInt(), optLong(w["floor"]))
			assertEquals(w["result"].list.map { it.long }, listOf(range.start, range.end))
			val a = case["allocate"]
			val parts = a["segments"].list.map { Rounding.Part(it["started_ts"].long, it["duration_seconds"].long, it["is_running"].bool) }
			assertEquals(a["result"].list.map { it.long.toInt() }, Rounding.allocate(parts, a["total"].long.toInt()))
			val r = case["round"].list.map { it.long }
			val start = w["start"].long
			val end = w["end"].long
			assertEquals(r[0], Rounding.round(start + 0.5 * (end - start)))
			assertEquals(r[1], Rounding.floor(end.toDouble()))
			assertEquals(r[2], Rounding.ceil(end.toDouble()))
		}
	}

	@Test
	fun fieldNames() {
		for (f in data["fields"].list) {
			assertEquals(f["check"].str, Fields.check(f["p"].str, f["d"].str))
			assertEquals(f["offset"].str, Fields.offset(f["p"].str, f["d"].str))
			assertEquals(f["sync"].str, Fields.sync(f["p"].str, f["d"].str, f["task"].long, f["rs"].long, f["re"].long))
		}
	}

	@Test
	fun days() {
		var checked = 0
		for ((index, case) in data["scenarios"].list.withIndex()) {
			val records = case["records"] as JsonObject
			val sessions = records.mapNotNull { (id, fields) -> Codec.session(id, fields as JsonObject) }
			val day = case["day"].str
			val now = case["now"].long
			val book = Codec.book(records["d:$day"] as? JsonObject)
			val result = tracker.day(day, sessions, book, now)
			val expected = case["entries"].list
			assertEquals("scenario $index: entries", expected.size, result.entries.size)
			assertEquals("scenario $index: total", case["total_seconds"].long, result.totalSeconds)
			for ((e, entry) in expected.zip(result.entries)) {
				val what = "scenario $index entry ${e["entry_number"].long}"
				assertEquals(what, e["project"].str, entry.project)
				assertEquals(what, e["description"].str, entry.description)
				assertEquals(what, e["entry_number"].long.toInt(), entry.number)
				assertEquals(what, e["duration_seconds"].long, entry.duration)
				assertEquals(what, e["tracking_minutes"].long.toInt(), entry.trackingMinutes)
				assertEquals(what, e["rounded_range_timestamps"].list.map { it["started_ts"].long to it["ended_ts"].long }, entry.ranges.map { it.start to it.end })
				assertEquals(what, e["checked"].bool, entry.checked)
				assertEquals(what, e["stale_checked"].bool, entry.staleChecked)
				assertEquals(what, e["teamwork_synced"].bool, entry.synced)
				assertEquals(what, e["teamwork_sync_pending"].bool, entry.pending)
				assertEquals(what, e["teamwork_synced_ranges"].long.toInt(), entry.syncedRanges)
				assertEquals(what, e["is_running"].bool, entry.running)
				assertEquals(what, e["teamwork_billable"].bool, entry.billable)
				assertEquals(what, optLong(e["teamwork_task_id"]), entry.taskId)
				checked += 1
			}
			// what goes out when the day is sent
			val ready = tracker.ready(result, book, now)
			assertEquals("scenario $index: ready", case["ready"].list.map { r -> r["ranges"].list.map { it["started_ts"].long to it["ended_ts"].long } },
				ready.map { e -> e.ranges.map { it.start to it.end } })
			val plan = tracker.plan(ready, book)
			val made = case["made"].list
			assertEquals("scenario $index: sends", made.size, plan.sends.size)
			for ((m, op) in made.zip(plan.sends)) {
				val what = "scenario $index send"
				assertEquals(what, m["kind"].str, if (op is Op.Update) "update" else "create")
				assertEquals(what, m["task_id"].long, op.entry.taskId)
				assertEquals(what, m["started_ts"].long, op.start)
				assertEquals(what, m["minutes"].long.toInt(), op.minutes)
				assertEquals(what, m["billable"].bool, op.entry.billable)
				if (op is Op.Update) assertEquals(what, m["timelog_id"].long, op.row.log)
				val payload = json(tracker.timelog(op.entry.projectId!!, op.entry.taskId!!, op.entry.description, op.start, op.minutes, op.entry.billable))
				assertEquals("scenario $index payload", m["payload"], payload)
			}
			assertEquals("scenario $index: error", case["error"].str, plan.error)
			// the day in the list of days
			case["days"].list.firstOrNull()?.let { d ->
				assertEquals("scenario $index: day minutes", d["tracking_minutes"].long.toInt(), result.trackingMinutes)
				assertEquals("scenario $index: queued", d["queued_count"].long.toInt(), result.queued)
				assertEquals("scenario $index: sent", d["sent_count"].long.toInt(), result.sent)
				assertEquals("scenario $index: projects", d["project_count"].long.toInt(), result.projects)
			}
		}
		assertTrue("entries compared: $checked", checked > 100)
	}
}
