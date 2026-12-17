package dev.pshell.work.data

import dev.pshell.lib.ui.tr
import java.security.MessageDigest
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * qtrack-local's day logic (scripts/qtrack/qtrack-local), ported line by line:
 * the entries of a day grouped by project and description, the 15-minute
 * rounding with its running balance, the shifted times, what is booked in
 * Teamwork, what goes out when a day is sent – so the phone shows and sends
 * exactly what the PC would. Tested against qtrack-local's own results
 * (tools/qtrack_fixtures.py → qtrack_parity.json).
 *
 * Times are seconds; the zone is a fixed offset, as qtrack-local's
 * `LOCAL_TZ` (the offset when it starts).
 */
object Rounding {
	const val STEP_MINUTES = 15
	const val STEP = 900L

	fun roundHalfUp(value: Double): Long = kotlin.math.floor(value + 0.5).toLong()
	fun round(ts: Double): Long = roundHalfUp(ts / STEP) * STEP
	fun floor(ts: Double): Long = kotlin.math.floor(ts / STEP).toLong() * STEP
	fun ceil(ts: Double): Long = kotlin.math.ceil(ts / STEP).toLong() * STEP

	fun candidates(totalSeconds: Long): List<Int> {
		val raw = max(0L, totalSeconds)
		if (raw <= 0) return listOf(0)
		if (raw <= STEP) return listOf(0, STEP_MINUTES)
		val lower = max(STEP_MINUTES.toLong(), (raw / STEP) * STEP_MINUTES).toInt()
		val upper = kotlin.math.ceil(raw.toDouble() / STEP).toInt() * STEP_MINUTES
		return if (upper == lower) listOf(lower) else listOf(lower, upper)
	}

	fun balanced(totalSeconds: Long, balanceSeconds: Long): Int {
		val raw = max(0L, totalSeconds)
		return candidates(raw).minWith(
			compareBy<Int>({ abs(balanceSeconds + it * 60L - raw) }, { abs(it * 60L - raw) }, { it }),
		)
	}

	fun window(start: Long, end: Long, minutes: Int, floorAt: Long? = null): Range {
		val rawEnd = max(start, end)
		val duration = max(0, minutes) * 60L
		if (duration <= 0) {
			val point = round((start + rawEnd).toDouble() / 2)
			return Range(point, point)
		}
		val ideal = ((start + rawEnd) - duration).toDouble() / 2
		var rounded = round(ideal)
		if (floorAt != null && rounded < floorAt) rounded = ceil(floorAt.toDouble())
		return Range(rounded, rounded + duration)
	}

	class Part(val start: Long, val duration: Long, val running: Boolean)

	fun allocate(segments: List<Part>, totalMinutes: Int): List<Int> {
		val count = segments.size
		if (count == 0) return emptyList()
		val total = max(0, totalMinutes)
		if (total == 0) return List(count) { 0 }
		val totalDuration = segments.sumOf { max(0L, it.duration) }
		if (totalDuration <= 0) return List(count) { if (it == 0) total else 0 }
		class Meta(val index: Int, var base: Int, val remainder: Double, val duration: Long, val start: Long, val running: Boolean)
		var allocated = 0
		val meta = segments.mapIndexed { index, segment ->
			val duration = max(0L, segment.duration)
			val exact = (duration.toDouble() / totalDuration) * total
			val base = kotlin.math.floor(exact / STEP_MINUTES).toInt() * STEP_MINUTES
			allocated += base
			Meta(index, base, exact - base, duration, segment.start, segment.running)
		}
		var remaining = total - allocated
		val ordered = meta.sortedWith(compareByDescending<Meta> { it.remainder }.thenByDescending { it.duration }.thenBy { it.start }.thenBy { it.index })
		for (item in ordered) {
			if (remaining <= 0) break
			item.base += STEP_MINUTES
			remaining -= STEP_MINUTES
		}
		val allocations = IntArray(count)
		for (item in meta) allocations[item.index] = item.base
		for (item in meta) {
			if (!item.running || allocations[item.index] > 0) continue
			val donor = allocations.indices.maxByOrNull { allocations[it] } ?: -1
			if (donor >= 0 && donor != item.index && allocations[donor] > STEP_MINUTES) allocations[donor] -= STEP_MINUTES
			allocations[item.index] = STEP_MINUTES
		}
		return allocations.toList()
	}
}

data class Range(var start: Long, var end: Long)

/** A segment of an entry, cut to the day. */
data class Seg(val start: Long, val end: Long, val duration: Long, val running: Boolean)

fun norm(text: String?): String = (text ?: "").trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")

/** `<h>` of qtrack_sync.py: sha1 of the parts joined by \x1f, 16 hex. */
fun digest(vararg parts: Any): String {
	val bytes = MessageDigest.getInstance("SHA-1").digest(parts.joinToString("\u001f") { it.toString() }.toByteArray(Charsets.UTF_8))
	return bytes.joinToString("") { "%02x".format(it) }.take(16)
}

object Fields {
	fun check(project: String, description: String) = "c_" + digest(norm(project), norm(description))
	fun offset(project: String, description: String) = "o_" + digest(norm(project), norm(description))
	fun sync(project: String, description: String, task: Long, start: Long, end: Long) =
		"t_" + digest(norm(project), norm(description), task, start, end)
}

data class Run(val state: String, val started: Long, val paused: Long?, val stopped: Long?, val segs: List<Pair<Long, Long?>>)

/** A session (`s:<uid>`). */
data class Session(
	val uid: String,
	val project: String,
	val description: String,
	val task: Long? = null,
	val taskProject: Long? = null,
	val taskName: String = "",
	val projectName: String = "",
	val taskUrl: String = "",
	val billable: Boolean = false,
	val created: Long,
	val updated: Long,
	val run: Run,
	/** the device it was started on */
	val by: String = "",
) {
	val state get() = run.state
	val open get() = run.state == "active" || run.state == "paused"
}

data class SyncRow(val project: String, val description: String, val task: Long, val start: Long, val end: Long, val log: Long?, val at: Long)

/** A day's record (`d:<day>`): checked entries, shifted times, bookings. */
data class DayBook(
	val checks: Map<Pair<String, String>, Long> = emptyMap(),
	val offsets: Map<Pair<String, String>, Pair<Int, Int>> = emptyMap(),
	val synced: List<SyncRow> = emptyList(),
)

/** One entry of a day (`day_entries`). */
class Entry(val project: String, val description: String) {
	var taskId: Long? = null
	var projectId: Long? = null
	var taskName = ""
	var projectName = ""
	var taskUrl = ""
	var billable = true
	var duration = 0L
	var segments: List<Seg> = emptyList()
	var firstStarted = 0L
	var lastEnded = 0L
	var lastCompletedEnded = 0L
	var running = false
	var checked = false
	var checkedTs = 0L
	var staleChecked = false
	var trackingMinutes = 0
	var ranges: List<Range> = emptyList()
	var startOffset = 0
	var endOffset = 0
	var syncedRanges = 0
	var totalRanges = 0
	var synced = false
	var pending = false
	var number = 0
	val key get() = norm(project) to norm(description)

	fun copy(): Entry = Entry(project, description).also {
		it.taskId = taskId; it.projectId = projectId; it.taskName = taskName; it.projectName = projectName; it.taskUrl = taskUrl
		it.billable = billable; it.duration = duration; it.segments = segments; it.firstStarted = firstStarted; it.lastEnded = lastEnded
		it.lastCompletedEnded = lastCompletedEnded; it.running = running; it.checked = checked; it.checkedTs = checkedTs
		it.staleChecked = staleChecked; it.trackingMinutes = trackingMinutes; it.ranges = ranges.map { r -> r.copy() }
		it.startOffset = startOffset; it.endOffset = endOffset; it.syncedRanges = syncedRanges; it.totalRanges = totalRanges
		it.synced = synced; it.pending = pending; it.number = number
	}

	internal fun refresh() {
		if (ranges.isEmpty()) return
		trackingMinutes = (ranges.sumOf { max(0L, it.end - it.start) } / 60).toInt()
	}
}

data class Day(val day: String, val totalSeconds: Long, val entries: List<Entry>, val projects: Int) {
	val checkedCount get() = entries.count { it.checked }
	val trackingMinutes get() = entries.sumOf { it.trackingMinutes }
	val queued get() = entries.count { it.checked && !it.synced }
	val sent get() = entries.count { it.synced }
}

/** What sending a day does in Teamwork, before it is done. */
sealed interface Op {
	val entry: Entry
	val start: Long
	val end: Long
	val minutes: Int

	data class Create(override val entry: Entry, override val start: Long, override val end: Long, override val minutes: Int) : Op
	data class Update(override val entry: Entry, override val start: Long, override val end: Long, override val minutes: Int, val row: SyncRow) : Op
	data class Skip(override val entry: Entry, override val start: Long, override val end: Long, override val minutes: Int) : Op
}

data class Plan(val ops: List<Op>, val errors: List<String>) {
	val error get() = if (errors.isEmpty()) "" else tr("Teamwork sync incomplete: %s", errors.joinToString(" | "))
	val sends get() = ops.filter { it !is Op.Skip }
}

class Tracker(val zone: ZoneOffset = ZoneOffset.systemDefault().rules.getOffset(Instant.now())) {
	fun bounds(day: String): Pair<Long, Long> {
		val start = LocalDate.parse(day.substringBefore('T')).atStartOfDay().toEpochSecond(zone)
		return start to start + 86_400
	}

	fun dateOf(ts: Long): LocalDate = Instant.ofEpochSecond(ts).atOffset(zone).toLocalDate()

	fun clock(ts: Long): String = Instant.ofEpochSecond(ts).atOffset(zone).format(HHMM)

	// ── day_entries ───────────────────────────────────────────────────────
	fun day(day: String, sessions: Collection<Session>, book: DayBook, now: Long): Day {
		val (dayStart, dayEnd) = bounds(day)
		class Row(val session: Session, val start: Long, val rawEnd: Long?, val order: Int)
		val rows = ArrayList<Row>()
		for (session in sessions.sortedWith(compareBy({ it.created }, { it.uid }))) {
			session.run.segs.forEachIndexed { index, (start, end) ->
				val ended = end ?: now
				if (start < dayEnd && ended > dayStart) rows += Row(session, start, end, index)
			}
		}
		rows.sortWith(compareBy({ it.start }, { it.session.created }, { it.order }))
		var total = 0L
		val grouped = LinkedHashMap<Pair<String, String>, Entry>()
		val segments = HashMap<Entry, MutableList<Seg>>()
		for (row in rows) {
			val clippedStart = max(dayStart, row.start)
			val clippedEnd = min(dayEnd, row.rawEnd ?: now)
			if (clippedEnd <= clippedStart) continue
			val duration = clippedEnd - clippedStart
			total += duration
			val s = row.session
			val entry = grouped.getOrPut(s.project to s.description) {
				Entry(s.project, s.description).also {
					it.taskId = s.task; it.projectId = s.taskProject; it.taskName = s.taskName; it.projectName = s.projectName
					it.taskUrl = s.taskUrl; it.billable = s.billable; it.firstStarted = clippedStart; it.lastEnded = clippedEnd
				}
			}
			entry.duration += duration
			if (entry.taskId == null) {
				entry.taskId = s.task; entry.projectId = s.taskProject; entry.taskName = s.taskName
				entry.projectName = s.projectName; entry.taskUrl = s.taskUrl
			}
			if (!s.billable) entry.billable = false
			val running = row.rawEnd == null && s.state == "active"
			segments.getOrPut(entry) { mutableListOf() } += Seg(clippedStart, clippedEnd, duration, running)
			entry.firstStarted = min(entry.firstStarted, clippedStart)
			entry.lastEnded = max(entry.lastEnded, clippedEnd)
			if (row.rawEnd != null) entry.lastCompletedEnded = max(entry.lastCompletedEnded, clippedEnd)
			if (running) entry.running = true
		}
		val entries = grouped.values.toList()
		for (entry in entries) {
			entry.segments = segments[entry].orEmpty()
			val checkedTs = book.checks[entry.key] ?: 0L
			val target = if (entry.lastCompletedEnded != 0L) entry.lastCompletedEnded else entry.lastEnded
			entry.checkedTs = checkedTs
			entry.checked = checkedTs >= target
			entry.staleChecked = checkedTs > 0 && !entry.checked
		}
		applyRounding(entries)
		applyOffsets(book, entries, now)
		applySynced(book, entries)
		val groups = projectGroups(entries)
		var number = 1
		val ordered = groups.flatMap { it.second }.onEach { it.number = number++ }
		return Day(LocalDate.parse(day.substringBefore('T')).toString(), total, ordered, groups.size)
	}

	private fun applyRounding(entries: List<Entry>) {
		var balance = 0L
		val ordered = entries.sortedWith(compareBy<Entry>({ it.lastEnded }, { it.firstStarted }, { it.project.lowercase() }, { it.description.lowercase() }))
		for (entry in ordered) {
			val duration = max(0L, entry.duration)
			val minutes = Rounding.balanced(duration, balance)
			balance += minutes * 60L - duration
			val ranges = roundedRanges(entry, minutes)
			entry.ranges = ranges
			entry.trackingMinutes = (ranges.sumOf { max(0L, it.end - it.start) } / 60).toInt()
		}
	}

	private fun roundedRanges(entry: Entry, minutes: Int): List<Range> {
		var raw = entry.segments.sortedWith(compareBy({ it.start }, { it.end }))
		if (raw.isEmpty()) raw = listOf(Seg(entry.firstStarted, entry.lastEnded, entry.duration, false))
		val allocations = Rounding.allocate(raw.map { Rounding.Part(it.start, it.duration, it.running) }, minutes)
		val rounded = ArrayList<Range>()
		var previousEnd: Long? = null
		for ((segment, segmentMinutes) in raw.zip(allocations)) {
			val floorAt = if (previousEnd != null && segment.start > previousEnd) segment.start else null
			previousEnd = max(previousEnd ?: segment.end, segment.end)
			if (segmentMinutes <= 0) continue
			rounded += Rounding.window(segment.start, segment.end, segmentMinutes, floorAt)
		}
		if (rounded.isEmpty()) return listOf(Rounding.window(entry.firstStarted, entry.lastEnded, 0))
		val merged = ArrayList<Range>()
		for (range in rounded.sortedWith(compareBy({ it.start }, { it.end }))) {
			val last = merged.lastOrNull()
			if (last == null || range.start > last.end) merged += range.copy() else last.end = max(last.end, range.end)
		}
		return merged
	}

	private fun applyOffsets(book: DayBook, entries: List<Entry>, now: Long?) {
		for (entry in entries) {
			val (start, end) = book.offsets[entry.key] ?: (0 to 0)
			entry.startOffset = start
			entry.endOffset = end
			if (start == 0 && end == 0) continue
			val ranges = entry.ranges.map { it.copy() }
			if (ranges.isEmpty()) continue
			ranges.first().start += start * 60L
			ranges.last().end += end * 60L
			entry.ranges = ranges
			entry.refresh()
		}
		class Ref(val entry: Entry, val entryIndex: Int, val rangeIndex: Int, var start: Long, var end: Long)
		val refs = ArrayList<Ref>()
		entries.forEachIndexed { entryIndex, entry ->
			entry.ranges.forEachIndexed { rangeIndex, range ->
				if (range.end > range.start) refs += Ref(entry, entryIndex, rangeIndex, range.start, range.end)
			}
		}
		refs.sortWith(compareBy({ it.start }, { it.end }, { it.entryIndex }, { it.rangeIndex }))
		var cursor: Long? = null
		for (ref in refs) {
			if (cursor != null && ref.start < cursor) {
				val duration = ref.end - ref.start
				ref.start = cursor
				ref.end = cursor + duration
			}
			cursor = ref.end
		}
		val byEntry = LinkedHashMap<Entry, MutableList<Range>>()
		for (ref in refs) byEntry.getOrPut(ref.entry) { mutableListOf() } += Range(ref.start, ref.end)
		for (entry in entries) {
			val ranges = byEntry[entry] ?: continue
			entry.ranges = ranges
			entry.refresh()
		}
		if (now != null) for (entry in entries) clampRunning(entry, now)
	}

	private fun clampRunning(entry: Entry, now: Long) {
		if (!entry.running || entry.ranges.isEmpty()) return
		val latestEnd = Rounding.floor(now.toDouble())
		if (latestEnd <= 0) return
		val latest = entry.ranges.last()
		val preview = max(Rounding.STEP, ceil((latest.end - latest.start).toDouble() / Rounding.STEP).toLong() * Rounding.STEP)
		latest.start = latestEnd - preview
		latest.end = latestEnd
		entry.refresh()
	}

	private fun clampToLatestStep(entry: Entry, now: Long) {
		if (entry.ranges.isEmpty()) return
		val latestEnd = Rounding.floor(now.toDouble())
		if (latestEnd <= 0) return
		val lastEnded = entry.ranges.maxOf { it.end }
		if (lastEnded <= latestEnd) return
		val delta = latestEnd - lastEnded
		entry.ranges = entry.ranges.map { Range(it.start + delta, it.end + delta) }
		entry.refresh()
	}

	private fun applySynced(book: DayBook, entries: List<Entry>) {
		val synced = book.synced.map { listOf(norm(it.project), norm(it.description), it.task, it.start, it.end) }.toSet()
		for (entry in entries) {
			val task = entry.taskId
			var count = 0
			if (task != null) for (range in entry.ranges)
				if (listOf(norm(entry.project), norm(entry.description), task, range.start, range.end) in synced) count += 1
			entry.syncedRanges = count
			entry.totalRanges = entry.ranges.size
			val nothingToSend = entry.checked && !entry.running && entry.trackingMinutes <= 0
			entry.synced = nothingToSend || (entry.ranges.isNotEmpty() && count == entry.ranges.size)
			entry.pending = entry.checked && !entry.synced
		}
	}

	private fun projectGroups(entries: List<Entry>): List<Pair<String, List<Entry>>> {
		class Group(val project: String, var duration: Long, var lastEnded: Long, val entries: MutableList<Entry>)
		val grouped = LinkedHashMap<String, Group>()
		for (entry in entries) {
			val group = grouped.getOrPut(entry.project) { Group(entry.project, 0, entry.lastEnded, mutableListOf()) }
			group.duration += entry.duration
			group.lastEnded = max(group.lastEnded, entry.lastEnded)
			group.entries += entry
		}
		return grouped.values
			.map { group ->
				group to group.entries.sortedWith(compareBy<Entry>({ -it.duration }, { -it.lastEnded }, { it.project.lowercase() }, { it.description.lowercase() }))
			}
			.sortedWith(compareBy({ -it.first.duration }, { -it.first.lastEnded }, { it.first.project.lowercase() }))
			.map { it.first.project to it.second }
	}

	// ── sending a day (sync_ready_entries, sync_checked_teamwork_entries) ──
	fun ready(day: Day, book: DayBook, now: Long): List<Entry> {
		val out = ArrayList<Entry>()
		val skip = HashSet<Entry>()
		val preserve = HashSet<Entry>()
		for (entry in day.entries) {
			if (!entry.checked) continue
			val segments = entry.segments.filter { !it.running }
			val copy = entry.copy()
			if (segments.isEmpty()) {
				copy.duration = 0
				copy.running = false
				copy.ranges = emptyList()
				skip += copy
				out += copy
				continue
			}
			copy.segments = segments
			copy.duration = segments.sumOf { max(0L, it.duration) }
			copy.firstStarted = segments.minOf { it.start }
			copy.lastEnded = segments.maxOf { it.end }
			copy.running = false
			if (segments.size == entry.segments.size) {
				copy.ranges = entry.ranges.map { it.copy() }
				preserve += copy
			}
			out += copy
		}
		val roundable = out.filter { it !in skip && it !in preserve }
		applyRounding(roundable)
		applyOffsets(book, roundable, null)
		for (entry in out) {
			if (entry in skip) {
				entry.ranges = emptyList()
				entry.trackingMinutes = 0
				continue
			}
			clampToLatestStep(entry, now)
			entry.ranges = entry.ranges.filter { it.end > it.start }
			if (entry.ranges.isNotEmpty()) entry.refresh() else entry.trackingMinutes = 0
		}
		return out
	}

	/** What goes to Teamwork for the checked entries (create, update, already there), nothing done yet. */
	fun plan(ready: List<Entry>, book: DayBook): Plan {
		val ops = ArrayList<Op>()
		val errors = ArrayList<String>()
		for (entry in ready) {
			if (entry.ranges.none { it.end > it.start }) continue
			val task = entry.taskId
			if (task == null || entry.projectId == null) {
				errors += tr("Entry %d has no Teamwork task/project mapping.", entry.number)
				continue
			}
			val existing = book.synced
				.filter { norm(it.project) == norm(entry.project) && norm(it.description) == norm(entry.description) && it.task == task }
				.sortedWith(compareBy({ it.start }, { it.end }, { it.at }))
			val used = HashSet<Int>()
			val tracked = entry.ranges.sortedWith(compareBy({ it.start }, { it.end }))
				.filter { it.end > it.start }.map { it.start to it.end }.distinct()
			for ((index, range) in tracked.withIndex()) {
				val (start, end) = range
				val minutes = max(0L, (end - start) / 60).toInt()
				if (minutes <= 0) continue
				val exact = existing.indices.firstOrNull { it !in used && existing[it].start == start && existing[it].end == end }
				if (exact != null) {
					used += exact
					ops += Op.Skip(entry, start, end, minutes)
					continue
				}
				var update: Int? = if (index < existing.size) index else null
				if (update != null && update in used) update = existing.indices.firstOrNull { it !in used }
				val row = update?.let { existing[it] }
				if (row != null && row.log != null) {
					used += update
					ops += Op.Update(entry, start, end, minutes, row)
					continue
				}
				ops += Op.Create(entry, start, end, minutes)
			}
		}
		return Plan(ops, errors)
	}

	/** Teamwork's timelog for a range (TeamworkClient.timelog_payload). */
	fun timelog(projectId: Long, taskId: Long, description: String, start: Long, minutes: Int, billable: Boolean): Map<String, Any?> {
		val at = Instant.ofEpochSecond(start).atOffset(zone)
		return mapOf(
			"tags" to emptyList<Any>(),
			"timelog" to mapOf(
				"projectId" to projectId,
				"taskId" to taskId,
				"description" to description,
				"date" to at.format(DATE),
				"time" to at.format(TIME),
				"hours" to max(0, minutes) / 60,
				"minutes" to max(0, minutes) % 60,
				"hasStartTime" to true,
				"isBillable" to billable,
				"isUtc" to false,
			),
			"timelogOptions" to emptyMap<String, Any>(),
		)
	}

	/** The days with tracked work, newest first, back to [since] (`tracked_days`); today always. */
	fun days(sessions: Collection<Session>, books: (String) -> DayBook, now: Long, since: LocalDate): List<Day> {
		val today = dateOf(now)
		val found = sortedSetOf(today)
		for (session in sessions) for ((start, end) in session.run.segs) {
			var current = dateOf(start)
			val last = dateOf(max(start, (end ?: now) - 1))
			while (!current.isAfter(last)) {
				if (!current.isBefore(since)) found += current
				current = current.plusDays(1)
			}
		}
		return found.descendingSet().mapNotNull { date ->
			val day = day(date.toString(), sessions, books(date.toString()), now)
			if (day.entries.isEmpty() && date != today) null else day
		}
	}

	companion object {
		val HHMM: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
		val DATE: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd")
		val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss")
	}
}
