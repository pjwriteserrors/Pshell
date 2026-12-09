package dev.pshell.work

import dev.pshell.work.data.Changes
import dev.pshell.work.data.Codec
import dev.pshell.work.data.DayBook
import dev.pshell.work.data.Fields
import dev.pshell.work.data.Ops
import dev.pshell.work.data.Run
import dev.pshell.work.data.Session
import dev.pshell.work.data.SyncRow
import dev.pshell.work.data.TaskRef
import dev.pshell.work.data.Tracker
import dev.pshell.work.data.TrackerError
import dev.pshell.work.data.json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneOffset

/** The timer and the day's edits as records (qtrack-local's commands). */
class OpsTest {
	private val tracker = Tracker(ZoneOffset.ofHours(1))
	private val ops = Ops(tracker)
	private val day = "2026-12-09"
	private val t0 = tracker.bounds(day).first + 9 * 3600

	private fun apply(sessions: List<Session>, changes: Changes): List<Session> {
		val byId = sessions.associateBy { "s:${it.uid}" }.toMutableMap()
		for ((id, fields) in changes.records) if (id.startsWith("s:")) {
			Codec.session(id, json((byId[id]?.let(Codec::fields).orEmpty()) + fields) as JsonObject)?.let { byId[id] = it }
		}
		changes.deleted.forEach { byId.remove(it) }
		return byId.values.toList()
	}

	@Test
	fun timerAcrossTheDay() {
		val ticket = TaskRef(4812, 261, "Checkout: address validation", "Shop relaunch")
		var s = apply(emptyList(), ops.start(emptyList(), ticket.label, "Bugfix", ticket, t0, "a", "Pixel"))
		assertEquals("active", ops.current(s)!!.state)
		assertEquals("Shop relaunch / Checkout: address validation", s[0].project)
		assertThrows(TrackerError::class.java) { ops.start(s, "x", "y", null, t0 + 10, "b") }
		// a pause only sends the run and when: a rename made elsewhere meanwhile stays
		val pause = ops.pause(s, t0 + 1800)
		assertEquals(setOf("updated", "run"), pause.records.getValue("s:a").keys)
		s = apply(s, pause)
		assertEquals(t0 + 1800, s[0].run.paused)
		s = apply(s, ops.resume(s, t0 + 3600))
		assertEquals(listOf(t0 to t0 + 1800, (t0 + 3600) to null), s[0].run.segs)
		s = apply(s, ops.stop(s, t0 + 5400))
		assertEquals("stopped", s[0].state)
		assertEquals(t0 + 5400, s[0].run.stopped)
		assertNull(ops.current(s))
		// a paused one is stopped where it paused when another starts
		s = apply(s, ops.start(s, "Internal", "Mails", null, t0 + 6000, "b"))
		s = apply(s, ops.pause(s, t0 + 6600))
		s = apply(s, ops.start(s, "Internal", "Call", null, t0 + 7000, "c"))
		assertEquals(t0 + 6600, s.first { it.uid == "b" }.run.stopped)
		assertEquals("c", ops.current(s)!!.uid)
		// pausing in the past: never before the segment started
		val past = apply(s, ops.pause(s, t0 + 7200, at = t0 + 6000))
		assertEquals(t0 + 7000, past.first { it.uid == "c" }.run.paused)
	}

	@Test
	fun twoTimersFromTwoDevices() {
		val older = Session("pc1", "A", "a", created = t0, updated = t0 + 50, run = Run("active", t0, null, null, listOf(t0 to null)))
		val newer = Session("ph1", "B", "b", created = t0 + 600, updated = t0 + 600, run = Run("active", t0 + 600, null, null, listOf((t0 + 600) to null)))
		val paused = Session("pc0", "C", "c", created = t0 - 100, updated = t0 + 700, run = Run("paused", t0 - 100, t0 - 50, null, listOf((t0 - 100) to (t0 - 50))))
		val s = apply(listOf(older, newer, paused), ops.oneRunning(listOf(older, newer, paused)))
		assertEquals(listOf("ph1"), s.filter { it.open }.map { it.uid })
		assertEquals(t0 + 600, s.first { it.uid == "pc1" }.run.stopped)
		assertEquals(listOf(t0 to (t0 + 600)), s.first { it.uid == "pc1" }.run.segs)
		assertEquals(t0 - 50, s.first { it.uid == "pc0" }.run.stopped)
		assertTrue(ops.oneRunning(s).empty)
	}

	@Test
	fun dayEdits() {
		val a = Session("a", "Shop / Ticket", "Import", task = 11, taskProject = 77, taskName = "Ticket", projectName = "Shop", created = t0, updated = t0,
			run = Run("stopped", t0, null, t0 + 3600, listOf(t0 to (t0 + 3600))))
		// over midnight: only the day's part goes
		val night = tracker.bounds(day).second
		val b = Session("b", "Late", "Deploy", created = night - 1800, updated = night, run = Run("stopped", night - 1800, null, night + 1800, listOf((night - 1800) to (night + 1800))))
		val sessions = listOf(a, b)
		val book = DayBook(checks = mapOf(("Shop / Ticket" to "Import") to t0 + 4000), offsets = mapOf(("Shop / Ticket" to "Import") to (0 to 15)))
		val today = tracker.day(day, sessions, book, t0 + 20000)
		val import = today.entries.first { it.description == "Import" }
		assertTrue(import.checked)
		// a new description carries the check and the shift along
		val renamed = ops.describe(day, import, "Import fix", sessions, book, t0 + 9000)
		val dayFields = renamed.records.getValue("d:$day")
		assertNull(dayFields[Fields.check("Shop / Ticket", "Import")])
		assertEquals(mapOf("p" to "Shop / Ticket", "d" to "Import fix", "at" to t0 + 4000), dayFields[Fields.check("Shop / Ticket", "Import fix")])
		assertEquals(15, (dayFields[Fields.offset("Shop / Ticket", "Import fix")] as Map<*, *>)["e"])
		// a ticket: the project follows it, old bookings go
		val booked = DayBook(synced = listOf(SyncRow("Late", "Deploy", 5, 1, 2, 9, 3)))
		val late = tracker.day(day, sessions, DayBook(), t0 + 20000).entries.first { it.description == "Deploy" }
		val assigned = ops.assign(day, late, TaskRef(99, 7, "Release", "Ops"), sessions, booked, t0 + 9000)
		assertEquals("Ops / Release", assigned.records.getValue("s:b")["p"])
		assertTrue(assigned.records.getValue("d:$day").containsKey(Fields.sync("Late", "Deploy", 5, 1, 2)))
		// a sent entry is not edited here any more
		val sent = tracker.day(day, sessions, DayBook(checks = book.checks, offsets = book.offsets, synced = import.ranges.map { SyncRow("Shop / Ticket", "Import", 11, it.start, it.end, 5, 0) }), t0 + 20000)
			.entries.first { it.description == "Import" }
		assertThrows(TrackerError::class.java) { ops.billable(day, sent, true, sessions, t0) }
		// shifting: steps of 15, the start stays before the end
		assertThrows(TrackerError::class.java) { ops.shift(day, import, 10, "both", book, t0) }
		assertThrows(TrackerError::class.java) { ops.shift(day, import, -90, "end", book, t0) }
		assertNull(ops.shift(day, import, -15, "end", book, t0).records.getValue("d:$day")[Fields.offset("Shop / Ticket", "Import")])
		// deleting the night's entry cuts the segment at midnight
		val deploy = today.entries.first { it.description == "Deploy" }
		val gone = apply(sessions, ops.delete(day, deploy, sessions, book, t0 + 20000)).first { it.uid == "b" }
		assertEquals(listOf(night to (night + 1800)), gone.run.segs)
		assertEquals(night, gone.run.started)
		val whole = apply(sessions, ops.delete(day, import, sessions, book, t0 + 20000))
		assertTrue(whole.none { it.uid == "a" })
	}
}
