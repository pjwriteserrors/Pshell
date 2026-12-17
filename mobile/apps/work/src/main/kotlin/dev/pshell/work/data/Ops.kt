package dev.pshell.work.data

import dev.pshell.lib.ui.tr
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.isNull
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlin.math.max
import kotlin.math.min

class TrackerError(message: String) : Exception(message)

/** The records of the collection `qtrack` as models and back (scripts/sync/qtrack_sync.py). */
object Codec {
	private fun optLong(value: JsonElement?): Long? = (value as? JsonPrimitive)?.takeIf { it !is JsonNull }?.let { it.longOrNull ?: it.content.toDoubleOrNull()?.toLong() }

	fun session(rid: String, fields: JsonObject): Session? {
		if (!rid.startsWith("s:")) return null
		val run = fields["run"] as? JsonObject ?: return null
		val state = run["state"].str
		if (state !in listOf("active", "paused", "stopped")) return null
		val project = norm(fields["p"].str)
		val description = norm(fields["d"].str)
		if (project.isEmpty() || description.isEmpty()) return null
		val segs = run["segs"].list.mapNotNull { seg ->
			val pair = seg.list
			val start = optLong(pair.getOrNull(0)) ?: return@mapNotNull null
			start to optLong(pair.getOrNull(1))
		}
		val created = optLong(fields["created"]) ?: return null
		return Session(
			uid = rid.removePrefix("s:"), project = project, description = description,
			task = optLong(fields["task"]), taskProject = optLong(fields["tproj"]),
			taskName = fields["tname"].str, projectName = fields["tpname"].str, taskUrl = fields["turl"].str,
			billable = fields["bill"].bool, created = created, updated = optLong(fields["updated"]) ?: created,
			run = Run(state, optLong(run["started"]) ?: segs.firstOrNull()?.first ?: created, optLong(run["paused"]), optLong(run["stopped"]), segs),
			by = fields["by"].str,
		)
	}

	fun fields(session: Session): Map<String, Any?> = mapOf(
		"p" to session.project, "d" to session.description,
		"task" to session.task, "tproj" to session.taskProject,
		"tname" to session.taskName, "tpname" to session.projectName, "turl" to session.taskUrl,
		"bill" to session.billable, "created" to session.created, "updated" to session.updated,
		"run" to run(session.run),
	) + (if (session.by.isNotEmpty()) mapOf("by" to session.by) else emptyMap())

	fun run(run: Run): Map<String, Any?> = mapOf(
		"state" to run.state, "started" to run.started, "paused" to run.paused, "stopped" to run.stopped,
		"segs" to run.segs.map { listOf(it.first, it.second) },
	)

	fun book(fields: JsonObject?): DayBook {
		if (fields == null) return DayBook()
		val checks = HashMap<Pair<String, String>, Long>()
		val offsets = HashMap<Pair<String, String>, Pair<Int, Int>>()
		val synced = ArrayList<SyncRow>()
		for ((name, value) in fields) {
			if (value.isNull || value !is JsonObject) continue
			val key = norm(value["p"].str) to norm(value["d"].str)
			if (key.first.isEmpty() || key.second.isEmpty()) continue
			when {
				name.startsWith("c_") -> checks[key] = value["at"].long
				name.startsWith("o_") -> offsets[key] = value["s"].long.toInt() to value["e"].long.toInt()
				name.startsWith("t_") -> {
					val task = optLong(value["task"]) ?: continue
					val start = optLong(value["rs"]) ?: continue
					val end = optLong(value["re"]) ?: continue
					synced += SyncRow(key.first, key.second, task, start, end, optLong(value["log"]), value["at"].long)
				}
			}
		}
		return DayBook(checks, offsets, synced)
	}

	fun syncValue(row: SyncRow): Map<String, Any?> =
		mapOf("p" to row.project, "d" to row.description, "task" to row.task, "rs" to row.start, "re" to row.end, "log" to row.log, "at" to row.at)
}

/** What an action changes: fields of records (null clears a field), and whole records gone. */
class Changes {
	val records = LinkedHashMap<String, MutableMap<String, Any?>>()
	val deleted = LinkedHashSet<String>()

	fun put(rid: String, fields: Map<String, Any?>) {
		records.getOrPut(rid) { LinkedHashMap() }.putAll(fields)
		deleted -= rid
	}

	/** a session changed: only the fields that differ go out (a pause here must not undo a rename elsewhere) */
	fun update(old: Session?, new: Session) {
		val now = Codec.fields(new)
		val before = old?.let(Codec::fields).orEmpty()
		val diff = now.filter { (name, value) -> old == null || before[name] != value }
		if (diff.isNotEmpty()) put("s:${new.uid}", diff)
	}

	fun delete(rid: String) {
		records -= rid
		deleted += rid
	}

	val empty get() = records.isEmpty() && deleted.isEmpty()
}

data class TaskRef(val taskId: Long, val projectId: Long, val taskName: String, val projectName: String, val url: String = "") {
	/** qtrack's project label of a ticket (QtrackTimer.projectLabelFromTeamworkTask) */
	val label get() = if (projectName.isNotBlank() && taskName.isNotBlank()) norm("$projectName / $taskName") else norm(taskName.ifBlank { projectName })
}

/**
 * qtrack-local's commands on the records: start, pause, resume, stop, and
 * the day's check, shift, description, ticket, billable and delete – with its
 * checks and messages.
 */
class Ops(private val tracker: Tracker) {
	fun current(sessions: Collection<Session>): Session? =
		sessions.filter { it.open }.maxWithOrNull(compareBy({ it.updated }, { it.created }, { it.uid }))

	fun start(sessions: Collection<Session>, project: String, description: String, task: TaskRef?, now: Long, uid: String, by: String = ""): Changes {
		val p = norm(project)
		val d = norm(description)
		if (p.isEmpty()) throw TrackerError(tr("Project is required."))
		if (d.isEmpty()) throw TrackerError(tr("Description is required."))
		val current = current(sessions)
		if (current != null && current.state == "active") throw TrackerError(tr("A timer is already running. Pause or stop it first."))
		val changes = Changes()
		if (current != null && current.state == "paused") {
			val at = current.run.paused ?: now
			changes.update(current, current.copy(updated = now, run = current.run.copy(state = "stopped", stopped = at, paused = null)))
		}
		changes.update(
			null,
			Session(
				uid = uid, project = p, description = d,
				task = task?.taskId, taskProject = task?.projectId, taskName = norm(task?.taskName), projectName = norm(task?.projectName),
				taskUrl = task?.url.orEmpty(), billable = false, created = now, updated = now,
				run = Run("active", now, null, null, listOf(now to null)), by = by,
			),
		)
		return changes
	}

	fun pause(sessions: Collection<Session>, now: Long, at: Long? = null): Changes {
		val current = current(sessions)?.takeIf { it.state == "active" } ?: throw TrackerError(tr("No active timer to pause."))
		val open = current.run.segs.indexOfLast { it.second == null }
		if (open < 0) throw TrackerError(tr("Tracker state is inconsistent: active session has no open segment."))
		val end = if (at != null) max(current.run.segs[open].first, min(at, now)) else now
		val segs = current.run.segs.toMutableList().also { it[open] = it[open].first to end }
		return Changes().apply { update(current, current.copy(updated = end, run = current.run.copy(state = "paused", paused = end, segs = segs))) }
	}

	fun resume(sessions: Collection<Session>, now: Long): Changes {
		val current = current(sessions)?.takeIf { it.state == "paused" } ?: throw TrackerError(tr("No paused timer to resume."))
		return Changes().apply { update(current, current.copy(updated = now, run = current.run.copy(state = "active", paused = null, segs = current.run.segs + (now to null)))) }
	}

	fun stop(sessions: Collection<Session>, now: Long): Changes {
		val current = current(sessions) ?: throw TrackerError(tr("No timer to stop."))
		val run = if (current.state == "active") {
			val open = current.run.segs.indexOfLast { it.second == null }
			if (open < 0) throw TrackerError(tr("Tracker state is inconsistent: active session has no open segment."))
			current.run.copy(state = "stopped", stopped = now, paused = null, segs = current.run.segs.toMutableList().also { it[open] = it[open].first to now })
		} else current.run.copy(state = "stopped", stopped = current.run.paused ?: now, paused = null)
		return Changes().apply { update(current, current.copy(updated = now, run = run)) }
	}

	/** Only one timer runs (qtrack_sync.one_running): the one started last; an older one ends where it began. */
	fun oneRunning(sessions: Collection<Session>): Changes {
		val open = sessions.filter { it.open }.sortedWith(compareByDescending<Session> { it.created }.thenByDescending { it.uid })
		val changes = Changes()
		if (open.size <= 1) return changes
		val cut = open.first().created
		for (session in open.drop(1)) {
			val run = if (session.state == "active") {
				val index = session.run.segs.indexOfLast { it.second == null }
				val end = if (index >= 0) max(session.run.segs[index].first, cut) else cut
				val segs = session.run.segs.toMutableList().also { if (index >= 0) it[index] = it[index].first to end }
				session.run.copy(state = "stopped", stopped = end, paused = null, segs = segs)
			} else session.run.copy(state = "stopped", stopped = session.run.paused ?: cut, paused = null)
			changes.update(session, session.copy(run = run))
		}
		return changes
	}

	// ── the day's entries ────────────────────────────────────────────────
	private fun matching(day: String, entry: Entry, sessions: Collection<Session>, now: Long): List<Session> {
		val (dayStart, dayEnd) = tracker.bounds(day)
		return sessions.filter { s ->
			s.project == norm(entry.project) && s.description == norm(entry.description) &&
				s.run.segs.any { (start, end) -> start < dayEnd && (end ?: now) > dayStart }
		}
	}

	private fun notSent(entry: Entry) {
		if (entry.syncedRanges > 0) throw TrackerError(tr("This entry has already been synced to Teamwork. Change the Teamwork timelog there first."))
	}

	fun check(day: String, entry: Entry, checked: Boolean, now: Long): Changes = Changes().apply {
		put("d:$day", mapOf(Fields.check(entry.project, entry.description) to if (checked) mapOf("p" to norm(entry.project), "d" to norm(entry.description), "at" to now) else null))
	}

	/** toggle: checked when its last completed end is covered */
	fun toggle(day: String, entry: Entry, now: Long): Changes = check(day, entry, !entry.checked, now)

	fun shift(day: String, entry: Entry, minutes: Int, edge: String, book: DayBook, now: Long): Changes {
		if (minutes == 0) throw TrackerError(tr("Shift minutes must not be 0."))
		if (minutes % Rounding.STEP_MINUTES != 0) throw TrackerError(tr("Shift minutes must be a multiple of %d.", Rounding.STEP_MINUTES))
		if (edge !in listOf("start", "end", "both")) throw TrackerError(tr("Time edge must be start, end or both."))
		val ranges = entry.ranges
		if (ranges.isEmpty()) throw TrackerError(tr("Entry has no rounded time range to shift."))
		if (edge != "end" && ranges.first().start + minutes * 60L >= ranges.first().end) throw TrackerError(tr("Start time must stay before the end of its time range."))
		if (edge != "start" && ranges.last().end + minutes * 60L <= ranges.last().start) throw TrackerError(tr("End time must stay after the start of its time range."))
		var (start, end) = book.offsets[entry.key] ?: (0 to 0)
		if (edge != "end") start += minutes
		if (edge != "start") end += minutes
		val value = if (start == 0 && end == 0) null else mapOf("p" to norm(entry.project), "d" to norm(entry.description), "s" to start, "e" to end, "at" to now)
		return Changes().apply { put("d:$day", mapOf(Fields.offset(entry.project, entry.description) to value)) }
	}

	/** the check and the shift of an entry go along when it is renamed */
	private fun move(changes: Changes, day: String, book: DayBook, from: Pair<String, String>, to: Pair<String, String>, now: Long) {
		val fields = LinkedHashMap<String, Any?>()
		fields[Fields.check(from.first, from.second)] = null
		fields[Fields.offset(from.first, from.second)] = null
		book.checks[from]?.let { at ->
			fields[Fields.check(to.first, to.second)] = mapOf("p" to to.first, "d" to to.second, "at" to max(at, book.checks[to] ?: 0L))
		}
		book.offsets[from]?.let { (s, e) ->
			fields[Fields.offset(to.first, to.second)] = mapOf("p" to to.first, "d" to to.second, "s" to s, "e" to e, "at" to now)
		}
		changes.put("d:$day", fields)
	}

	fun describe(day: String, entry: Entry, newDescription: String, sessions: Collection<Session>, book: DayBook, now: Long): Changes {
		val next = norm(newDescription)
		if (next.isEmpty()) throw TrackerError(tr("New description is required."))
		notSent(entry)
		val changes = Changes()
		if (next == norm(entry.description)) return changes
		val found = matching(day, entry, sessions, now)
		if (found.isEmpty()) throw TrackerError(tr("No matching sessions found for this day entry."))
		found.forEach { changes.update(it, it.copy(description = next, updated = now)) }
		move(changes, day, book, entry.key, norm(entry.project) to next, now)
		return changes
	}

	fun assign(day: String, entry: Entry, task: TaskRef, sessions: Collection<Session>, book: DayBook, now: Long): Changes {
		notSent(entry)
		val (project, description) = entry.key
		val newProject = if (task.projectName.isNotBlank() && task.taskName.isNotBlank()) norm("${task.projectName} / ${task.taskName}") else project
		val found = matching(day, entry, sessions, now)
		if (found.isEmpty()) throw TrackerError(tr("No matching sessions found for this day entry."))
		val changes = Changes()
		found.forEach {
			changes.update(it, it.copy(project = newProject, task = task.taskId, taskProject = task.projectId, taskName = norm(task.taskName),
				projectName = norm(task.projectName), taskUrl = task.url, updated = now))
		}
		val gone = book.synced.filter { norm(it.project) == project && norm(it.description) == description }
			.associate { Fields.sync(it.project, it.description, it.task, it.start, it.end) to null }
		if (gone.isNotEmpty()) changes.put("d:$day", gone)
		if (newProject != project) move(changes, day, book, project to description, newProject to description, now)
		return changes
	}

	fun billable(day: String, entry: Entry, billable: Boolean, sessions: Collection<Session>, now: Long): Changes {
		notSent(entry)
		val found = matching(day, entry, sessions, now)
		if (found.isEmpty()) throw TrackerError(tr("No matching sessions found for this day entry."))
		return Changes().apply { found.forEach { update(it, it.copy(billable = billable, updated = now)) } }
	}

	/** delete_day_entry: the entry's time of that day goes (segments cut at the day's edges), its check, shift and bookings too. */
	fun delete(day: String, entry: Entry, sessions: Collection<Session>, book: DayBook, now: Long): Changes {
		val (dayStart, dayEnd) = tracker.bounds(day)
		val (project, description) = entry.key
		val found = sessions.filter { it.project == project && it.description == description }
		val touching = found.filter { s -> s.run.segs.any { (start, end) -> start < dayEnd && (end ?: now) > dayStart } }
		if (touching.isEmpty()) throw TrackerError(tr("No matching tracked time found to delete."))
		if (touching.all { s -> s.run.segs.filter { (start, end) -> start < dayEnd && (end ?: now) > dayStart }.all { it.second == null } })
			throw TrackerError(tr("Stop the matching timer before deleting it."))
		val changes = Changes()
		for (session in touching) {
			if (session.run.segs.none { (start, end) -> end != null && start < dayEnd && end > dayStart }) continue
			val segs = ArrayList<Pair<Long, Long?>>()
			for ((start, end) in session.run.segs) {
				if (end == null || !(start < dayEnd && end > dayStart)) {
					segs += start to end
					continue
				}
				when {
					start >= dayStart && end <= dayEnd -> {}
					start < dayStart && end > dayEnd -> {
						segs += start to dayStart
						segs += dayEnd to end
					}
					start < dayStart -> segs += start to dayStart
					else -> segs += dayEnd to end
				}
			}
			if (segs.isEmpty()) {
				changes.delete("s:${session.uid}")
				continue
			}
			val first = segs.minOf { it.first }
			val last = segs.mapNotNull { it.second }.maxOrNull()
			val run = when {
				segs.any { it.second == null } -> session.run.copy(started = first, segs = segs)
				session.state == "paused" -> session.run.copy(started = first, paused = last, segs = segs)
				else -> session.run.copy(started = first, stopped = last, segs = segs)
			}
			changes.update(session, session.copy(updated = now, run = run))
		}
		val fields = LinkedHashMap<String, Any?>()
		fields[Fields.check(project, description)] = null
		fields[Fields.offset(project, description)] = null
		book.synced.filter { norm(it.project) == project && norm(it.description) == description }
			.forEach { fields[Fields.sync(it.project, it.description, it.task, it.start, it.end)] = null }
		changes.put("d:$day", fields)
		return changes
	}
}
