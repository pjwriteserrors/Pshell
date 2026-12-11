package dev.pshell.work.data

import android.app.NotificationManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import dev.pshell.lib.core.ApiError
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.num
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.link.LinkError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.security.SecureRandom
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

/** The running focus session (`f:<id>`). */
data class Focus(val id: String, val start: Long, val minutes: Int, val project: String, val description: String, val dnd: Boolean) {
	val until get() = start + minutes * 60_000L
}

data class WorkState(
	val loaded: Boolean = false,
	val sessions: List<Session> = emptyList(),
	val current: Session? = null,
	val today: Day? = null,
	val days: List<Day> = emptyList(),
	val focus: Focus? = null,
	val focusWeek: Int = 0,
	val trackedWeek: Int = 0,
	val screenWeek: Long = 0,
	val now: Long = 0,
)

data class TodoState(
	val loaded: Boolean = false,
	val id: String = "",
	val text: String = "",
	val board: TodoText.Board = TodoText.Board(emptyList(), emptyList()),
)

/** A sticky note of the PC (notes.json; `pinned`: on its desktop). */
data class Note(val id: String, val title: String, val body: String, val pinned: Boolean, val order: Long) {
	/** as Notes.titleOf: the title, else the body's first line */
	val shownTitle: String
		get() = title.trim().ifEmpty { body.lineSequence().firstOrNull { it.isNotBlank() }?.replace(Regex("^#+\\s*"), "")?.trim() ?: "Note" }
}

data class NotesState(val loaded: Boolean = false, val notes: List<Note> = emptyList(), val syncedAt: Long = 0)

data class Agent(val pc: String, val pcName: String, val window: Int, val agent: String, val state: String, val topic: String, val question: String, val since: Long, val waitingSince: Long)

data class Breaks(val waterMl: Int = 0, val goalMl: Int = 0, val eyesLeft: Int = -1, val at: Long = 0) {
	val known get() = at > 0
}

data class Guess(val project: String, val description: String, val task: TaskRef?)

/**
 * The Work app's data: time tracking, todos, screen time, the PC's notes and
 * the fast reader's texts from pcore's sync (collections `qtrack`, `todo`,
 * `screentime`, `notes`, `progress`; docs/work-app.md), the
 * PCs' agents, breaks and "looks like" over their links, Teamwork with the
 * access from the vault. Works without a PC; sending a day needs pcore (its
 * lock) and Teamwork.
 */
@OptIn(FlowPreview::class)
class Repo(private val context: Context, val core: CoreConnection, val scope: CoroutineScope) {
	val prefs: SharedPreferences = context.getSharedPreferences("work-app", Context.MODE_PRIVATE)
	private val node: String = prefs.getString("node", null) ?: ("phone-" + hex(8)).also { prefs.edit().putString("node", it).apply() }
	val deviceName: String = (Build.MODEL ?: "Phone").ifBlank { "Phone" }
	val tracker = Tracker()
	val ops = Ops(tracker)
	private val dir = File(context.filesDir, "sync")
	val qtrack = Records(dir, CoreRemote(core.api, "qtrack"), node, "qtrack")
	val todo = Records(dir, CoreRemote(core.api, "todo"), node, "todo")
	val screen = Records(dir, CoreRemote(core.api, "screentime"), node, "screentime")
	val noteRecords = Records(dir, CoreRemote(core.api, "notes"), node, "notes")
	val progress = Records(dir, CoreRemote(core.api, "progress"), node, "progress")

	val work = MutableStateFlow(WorkState())
	val todos = MutableStateFlow(TodoState())
	val notes = MutableStateFlow(NotesState(syncedAt = prefs.getLong("notes-synced", 0)))
	val reading = MutableStateFlow<List<ReadText>>(emptyList())
	val agents = MutableStateFlow(cachedAgents())
	val breaks = MutableStateFlow(cachedBreaks())
	val guess = MutableStateFlow<Guess?>(null)
	val message = MutableStateFlow<String?>(null)
	val sending = MutableStateFlow(false)
	val tick = MutableStateFlow(System.currentTimeMillis())
	private val actions = Mutex()

	init {
		scope.launch { combine(qtrack.version, screen.version, tick) { _, _, _ -> }.debounce(120).collect { recompute() } }
		scope.launch { todo.version.debounce(120).collect { recomputeTodos() } }
		scope.launch { noteRecords.version.debounce(120).collect { recomputeNotes() } }
		scope.launch { progress.version.debounce(120).collect { recomputeReading() } }
		scope.launch {
			while (true) {
				delay(30_000)
				tick.value = System.currentTimeMillis()
			}
		}
	}

	fun say(text: String) {
		message.value = text
	}

	fun launch(block: suspend () -> Unit): Job = scope.launch { block() }

	// ── pcore ──────────────────────────────────────────────────────────────
	suspend fun refresh() {
		val where = withTimeoutOrNull(15_000) { core.where.first { it.base != null } } ?: return
		where.base ?: return
		for (records in listOf(qtrack, todo, screen, noteRecords, progress)) {
			runCatching { records.flush() }
			runCatching { records.pull() }
		}
		notesSynced()
		dropOldTexts()
		putScreenTime()
		val fix = ops.oneRunning(sessions())
		if (!fix.empty) qtrack.apply(fix)
	}

	fun refreshSoon() = launch { refresh() }

	fun sessions(): List<Session> = qtrack.all().mapNotNull { (id, fields) -> Codec.session(id, fields) }

	fun book(day: String): DayBook = Codec.book(qtrack.get("d:$day"))

	private fun recompute() {
		val nowMs = System.currentTimeMillis()
		val now = nowMs / 1000
		val all = sessions()
		val today = tracker.dateOf(now)
		val since = today.minusDays(35)
		val sinceTs = tracker.bounds(since.toString()).first
		val recent = all.filter { s -> s.open || s.run.segs.any { (it.second ?: now) >= sinceTs } }
		val days = tracker.days(recent, ::book, now, since)
		val week = today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
		val focus = qtrack.all().filterKeys { it.startsWith("f:") }
		val running = focus.mapNotNull { (id, f) ->
			val start = f["start"].long
			val minutes = f["minutes"].long.toInt()
			if (f["end"].long > 0 || minutes <= 0 || start + minutes * 60_000L <= nowMs) null
			else Focus(id, start, minutes, f["p"].str, f["d"].str, f["dnd"].str != "false")
		}.maxByOrNull { it.start }
		val weekStart = week.atStartOfDay(tracker.zone).toEpochSecond() * 1000
		val screenWeek = screen.all().values.filter { (runCatching { LocalDate.parse(it["day"].str) }.getOrNull() ?: LocalDate.MIN) >= week }.sumOf { it["seconds"].long }
		work.value = WorkState(
			loaded = true, sessions = all, current = ops.current(all), today = days.firstOrNull { it.day == today.toString() },
			days = days, focus = running, focusWeek = focus.values.count { it["start"].long >= weekStart },
			trackedWeek = days.filter { !LocalDate.parse(it.day).isBefore(week) }.sumOf { it.trackingMinutes },
			screenWeek = screenWeek, now = now,
		)
	}

	// ── the timer ──────────────────────────────────────────────────────────
	private suspend fun act(block: suspend (Long) -> Changes): Boolean = actions.withLock {
		try {
			val changes = block(System.currentTimeMillis() / 1000)
			if (!changes.empty) qtrack.apply(changes)
			withContext(Dispatchers.Default) { recompute() }
			true
		} catch (error: TrackerError) {
			say(error.message.orEmpty())
			false
		}
	}

	suspend fun start(project: String, description: String, task: TaskRef?) = act { now ->
		val all = sessions()
		val current = ops.current(all)
		if (current != null && current.state == "active") {
			// qtrack refuses to start over a running timer: it is paused first (QtrackTimer.switchTo)
			val paused = ops.pause(all, now)
			val after = applied(all, paused)
			merge(paused, ops.start(after, project, description, task, now, hex(8), deviceName))
		} else ops.start(all, project, description, task, now, hex(8), deviceName)
	}

	/** an entry of today again: its paused session goes on, otherwise a new one with its ticket */
	suspend fun switchTo(entry: Entry) {
		val current = work.value.current
		if (current != null && current.project == norm(entry.project) && current.description == norm(entry.description)) {
			if (current.state == "paused") act { now -> ops.resume(sessions(), now) }
			return
		}
		val task = entry.taskId?.let { TaskRef(it, entry.projectId ?: 0, entry.taskName, entry.projectName, entry.taskUrl) }
		start(entry.project, entry.description, task)
	}

	suspend fun pause() = act { now -> ops.pause(sessions(), now) }
	suspend fun resume() = act { now -> ops.resume(sessions(), now) }
	suspend fun stop() = act { now -> ops.stop(sessions(), now) }

	private fun applied(sessions: List<Session>, changes: Changes): List<Session> {
		val byId = sessions.associateBy { "s:${it.uid}" }.toMutableMap()
		for ((id, fields) in changes.records) {
			if (!id.startsWith("s:")) continue
			val base = byId[id]?.let(Codec::fields).orEmpty()
			Codec.session(id, json(base + fields) as JsonObject)?.let { byId[id] = it }
		}
		changes.deleted.forEach { byId.remove(it) }
		return byId.values.toList()
	}

	private fun merge(first: Changes, second: Changes) = first.also { out ->
		second.records.forEach { (id, fields) -> out.put(id, fields) }
		second.deleted.forEach(out::delete)
	}

	// ── the day's entries ──────────────────────────────────────────────────
	suspend fun check(day: String, entry: Entry) = act { now -> ops.toggle(day, entry, now) }
	suspend fun shift(day: String, entry: Entry, minutes: Int, edge: String) = act { now -> ops.shift(day, entry, minutes, edge, book(day), now) }
	suspend fun describe(day: String, entry: Entry, text: String) = act { now -> ops.describe(day, entry, text, sessions(), book(day), now) }
	suspend fun assign(day: String, entry: Entry, ticket: Ticket) = act { now -> ops.assign(day, entry, ticket.ref, sessions(), book(day), now) }
	suspend fun billable(day: String, entry: Entry, on: Boolean) = act { now -> ops.billable(day, entry, on, sessions(), now) }
	suspend fun delete(day: String, entry: Entry) = act { now -> ops.delete(day, entry, sessions(), book(day), now) }

	// ── Teamwork ───────────────────────────────────────────────────────────
	@Volatile private var access: TeamworkAccess? = null

	/** the Teamwork access from the vault (through netcore), kept while the app runs */
	suspend fun teamwork(): Teamwork {
		access?.let { return Teamwork(it) }
		val fields = try {
			core.secret("teamwork")
		} catch (error: LinkError) {
			throw TeamworkError(
				when (error.code) {
					"missing" -> "No Teamwork access in the vault"
					"vault" -> "This phone is not in the vault"
					"offline" -> "pcore is not reachable"
					else -> error.message ?: "Vault refused"
				},
			)
		} ?: throw TeamworkError("netcore is too old for the vault")
		val found = TeamworkAccess.of(fields) ?: throw TeamworkError("No Teamwork access in the vault")
		access = found
		return Teamwork(found)
	}

	private val ticketCache = HashMap<String, List<Ticket>>()

	suspend fun tickets(query: String): List<Ticket> {
		val key = query.trim().lowercase()
		ticketCache[key]?.let { return it }
		val found = teamwork().tickets(query)
		ticketCache[key] = found
		return found
	}

	/**
	 * Sends the checked entries of [day] to Teamwork, as qtrack-local's
	 * sync-teamwork: the day's lock on pcore first (another device sending →
	 * refused), the day's bookings fresh from pcore with it, then create or
	 * update each range, the bookings back, the lock off.
	 */
	suspend fun send(day: String): Boolean {
		if (sending.value) return false
		sending.value = true
		try {
			val teamwork = teamwork()
			runCatching { qtrack.flush() }
			val rid = "d:$day"
			fun holder(fields: JsonObject): String {
				val lock = fields["lock"] as? JsonObject ?: return ""
				return if (lock["until"].long > System.currentTimeMillis() / 1000) lock["by"].str else ""
			}
			val probe = mapOf("lock" to null)
			val first = qtrack.pushNow(rid, probe, PROBE)
			holder(first).takeIf { it.isNotEmpty() && it != deviceName }?.let { throw TeamworkError("$it is sending this day to Teamwork right now") }
			qtrack.pushNow(rid, mapOf("lock" to mapOf("by" to deviceName, "until" to System.currentTimeMillis() / 1000 + 180)))
			delay(3_000)
			val fields = qtrack.pushNow(rid, probe, PROBE)
			holder(fields).takeIf { it != deviceName }?.let { throw TeamworkError("${it.ifEmpty { "Another device" }} is sending this day to Teamwork right now") }
			val booked = LinkedHashMap<String, Any?>()
			var error = ""
			var count = 0
			try {
				val now = System.currentTimeMillis() / 1000
				val book = Codec.book(fields)
				val entries = tracker.day(day, sessions(), book, now)
				val plan = tracker.plan(tracker.ready(entries, book, now), book)
				for (op in plan.sends) {
					val entry = op.entry
					val payload = tracker.timelog(entry.projectId!!, entry.taskId!!, entry.description, op.start, op.minutes, entry.billable)
					when (op) {
						is Op.Update -> {
							val log = teamwork.update(op.row.log!!, payload)
							booked[Fields.sync(op.row.project, op.row.description, op.row.task, op.row.start, op.row.end)] = null
							booked[Fields.sync(entry.project, entry.description, entry.taskId!!, op.start, op.end)] =
								Codec.syncValue(SyncRow(norm(entry.project), norm(entry.description), entry.taskId!!, op.start, op.end, log, now))
						}
						is Op.Create -> {
							val log = teamwork.create(entry.projectId!!, payload)
							booked[Fields.sync(entry.project, entry.description, entry.taskId!!, op.start, op.end)] =
								Codec.syncValue(SyncRow(norm(entry.project), norm(entry.description), entry.taskId!!, op.start, op.end, log, now))
						}
						is Op.Skip -> {}
					}
					count += 1
				}
				error = plan.error
			} catch (failure: TeamworkError) {
				error = failure.message.orEmpty()
			} finally {
				booked["lock"] = null
				runCatching { qtrack.pushNow(rid, booked) }.onFailure { qtrack.put(rid, booked) }
			}
			recompute()
			say(if (error.isNotEmpty()) error else if (count == 0) "Nothing new to send" else "Sent $count to Teamwork")
			return error.isEmpty()
		} catch (error: TeamworkError) {
			say(error.message.orEmpty())
		} catch (error: ApiError) {
			say(if (error.status == 0) "pcore is not reachable" else error.message.orEmpty())
		} finally {
			sending.value = false
		}
		return false
	}

	// ── "looks like" ───────────────────────────────────────────────────────
	/** The best guess for the search: the PC's (TimerGuard) without one, else recent entries by their words. */
	fun looksLike(query: String): Guess? {
		val words = query.lowercase().split(Regex("\\W+")).filter { it.length >= 3 }
		val now = System.currentTimeMillis() / 1000
		if (words.isEmpty()) return guess.value ?: work.value.today?.entries?.maxByOrNull { it.lastEnded }?.let(::guessOf)
		var best: Session? = null
		var score = 0.0
		for (session in work.value.sessions) {
			val text = "${session.project} ${session.description} ${session.taskName}".lowercase()
			val hits = words.count { it in text }
			if (hits == 0) continue
			val age = (now - (session.run.segs.lastOrNull()?.second ?: now)).coerceAtLeast(0) / 86_400.0
			val value = hits / (1 + age / 7)
			if (value > score) {
				score = value
				best = session
			}
		}
		return best?.let { Guess(it.project, it.description, it.task?.let { id -> TaskRef(id, it.taskProject ?: 0, it.taskName, it.projectName, it.taskUrl) }) }
	}

	private fun guessOf(entry: Entry) = Guess(entry.project, entry.description, entry.taskId?.let { TaskRef(it, entry.projectId ?: 0, entry.taskName, entry.projectName, entry.taskUrl) })

	fun takeGuess(data: JsonElement?) {
		val g = data["guess"]
		if (g !is JsonObject) {
			guess.value = null
			return
		}
		val taskId = g["taskId"].long
		guess.value = Guess(g["project"].str, g["description"].str,
			if (taskId > 0) TaskRef(taskId, g["projectId"].long, g["taskName"].str, g["projectName"].str, g["url"].str) else null)
	}

	// ── focus ──────────────────────────────────────────────────────────────
	suspend fun startFocus(minutes: Int = 25, dnd: Boolean = prefs.getBoolean("focus-dnd", true)) {
		val current = work.value.current
		val id = "f:" + hex(8)
		qtrack.put(id, mapOf("start" to System.currentTimeMillis(), "minutes" to minutes, "end" to null, "uid" to (current?.uid ?: ""),
			"p" to (current?.project ?: ""), "d" to (current?.description ?: ""), "dnd" to dnd, "by" to deviceName))
		if (dnd) phoneQuiet(true)
		recompute()
	}

	suspend fun endFocus() {
		val focus = work.value.focus ?: return
		qtrack.put(focus.id, mapOf("end" to System.currentTimeMillis()))
		if (focus.dnd) phoneQuiet(false)
		recompute()
	}

	suspend fun focusDnd(on: Boolean) {
		prefs.edit().putBoolean("focus-dnd", on).apply()
		val focus = work.value.focus ?: return
		qtrack.put(focus.id, mapOf("dnd" to on))
		phoneQuiet(on)
		recompute()
	}

	fun canQuiet(): Boolean = context.getSystemService(NotificationManager::class.java)?.isNotificationPolicyAccessGranted == true

	/** the phone's do-not-disturb (priority only) while focusing; only what this app switched on is switched off again */
	fun phoneQuiet(on: Boolean) {
		val manager = context.getSystemService(NotificationManager::class.java) ?: return
		if (!manager.isNotificationPolicyAccessGranted) return
		if (on) {
			if (manager.currentInterruptionFilter == NotificationManager.INTERRUPTION_FILTER_ALL) {
				manager.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_PRIORITY)
				prefs.edit().putBoolean("quieted", true).apply()
			}
		} else if (prefs.getBoolean("quieted", false)) {
			manager.setInterruptionFilter(NotificationManager.INTERRUPTION_FILTER_ALL)
			prefs.edit().putBoolean("quieted", false).apply()
		}
	}

	// ── todos (Tasks.md of the `todo` collection) ──────────────────────────
	private fun tasksId(): String = todo.all().entries.firstOrNull { it.value["path"].str == "Tasks.md" }?.key
		?: ("f-" + java.security.MessageDigest.getInstance("SHA-1").digest("Tasks.md".toByteArray()).joinToString("") { "%02x".format(it) }.take(24))

	private suspend fun recomputeTodos() {
		val id = tasksId()
		if (todo.get(id) != null && !todo.hasDoc(id)) runCatching { todo.ensureText(id) }
		val text = todo.text(id) ?: ""
		todos.value = TodoState(loaded = true, id = id, text = text, board = TodoText.board(text))
	}

	/** An edit of Tasks.md (TodoText), kept at once and synced; a task that changed meanwhile is left alone. */
	suspend fun editTodo(change: (String) -> String) {
		val state = todos.value
		val next = change(state.text)
		if (next == state.text) return
		if (todo.get(state.id) == null) todo.put(state.id, mapOf("path" to "Tasks.md", "_text" to true), send = false)
		todo.setText(state.id, next)
		runCatching { todo.flush() }
		recomputeTodos()
	}

	/** A new task; with a PC linked it goes in there, so the shell's model sorts it into a category. */
	suspend fun addTodo(group: String, text: String) {
		val pc = core.pcs.value.firstOrNull { it.linked && it.plugins["todos"] != false }
		if (pc != null) {
			try {
				core.call(pc.id, "todos", "add", JsonObject(mapOf("group" to kotlinx.serialization.json.JsonPrimitive(group), "text" to kotlinx.serialization.json.JsonPrimitive(text))))
				delay(2_000)
				runCatching { todo.pull() }
				return
			} catch (error: LinkError) {
				// the PC went: written here, without a category
			}
		}
		editTodo { TodoText.addTask(it, group, text).first }
	}

	// ── the PC's notes (`notes`: title, pinned, order; the body as text) ───
	private suspend fun recomputeNotes() {
		val all = noteRecords.all()
		for ((id, fields) in all) if (fields["_text"].bool && !noteRecords.hasDoc(id)) runCatching { noteRecords.ensureText(id) }
		val list = all.map { (id, fields) -> Note(id, fields["title"].str, noteRecords.text(id) ?: "", fields["pinned"].str != "false", fields["order"].long) }
			.sortedWith(compareBy({ !it.pinned }, { it.order }, { it.id }))
		notes.value = notes.value.copy(loaded = true, notes = list)
	}

	fun note(id: String): Note? = notes.value.notes.firstOrNull { it.id == id }

	private fun notesSynced() {
		if (!noteRecords.online.value || noteRecords.waiting > 0) return
		val now = System.currentTimeMillis()
		prefs.edit().putLong("notes-synced", now).apply()
		notes.value = notes.value.copy(syncedAt = now)
	}

	/** what the shell's notes have of pcore now (while they are shown) */
	suspend fun pullNotes() {
		runCatching { noteRecords.flush() }
		runCatching { noteRecords.pull() }
		notesSynced()
	}

	fun newNoteId(): String = "${System.currentTimeMillis()}-${random.nextInt(100_000)}"

	/** A note's title and body as typed; a new one goes to the end, on the PC's desktop like the ones made there. */
	suspend fun saveNote(id: String, title: String, body: String) {
		val old = noteRecords.get(id)
		if (old == null) {
			if (title.isBlank() && body.isBlank()) return
			val order = (noteRecords.all().values.maxOfOrNull { it["order"].long } ?: -1) + 1
			noteRecords.put(id, mapOf("title" to title.trim(), "pinned" to true, "order" to order, "_text" to true), send = false)
		} else if (old["title"].str != title.trim()) noteRecords.put(id, mapOf("title" to title.trim()), send = false)
		if (old != null && old["_text"].bool && !noteRecords.hasDoc(id)) runCatching { noteRecords.ensureText(id) }
		// the body only onto its document (one made here anew would double it when they meet)
		if (old == null || !old["_text"].bool || noteRecords.hasDoc(id)) {
			if ((noteRecords.text(id) ?: "") != body || old == null) noteRecords.setText(id, body)
			if (old != null && !old["_text"].bool) noteRecords.put(id, mapOf("_text" to true), send = false)
		}
		runCatching { noteRecords.flush() }
		notesSynced()
		recomputeNotes()
	}

	suspend fun pinNote(id: String, on: Boolean) {
		if (noteRecords.get(id) == null) return
		noteRecords.put(id, mapOf("pinned" to on))
		notesSynced()
		recomputeNotes()
	}

	suspend fun deleteNote(id: String) {
		if (noteRecords.get(id) == null) return
		noteRecords.delete(id)
		notesSynced()
		recomputeNotes()
	}

	// ── the fast reader (`progress`, kind `read`: where a text stood, the text as document) ──
	private suspend fun recomputeReading() {
		val list = progress.all().filter { it.value["kind"].str == "read" && !it.value["_deleted"].bool }.mapNotNull { (id, fields) ->
			if (!progress.hasDoc(id)) runCatching { progress.ensureText(id) }
			val text = progress.text(id)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
			ReadText(id, fields["title"].str.ifEmpty { Reading.title(text) }, text, fields["index"].long.toInt(), fields["count"].long.toInt(),
				fields["wpm"].long.toInt(), fields["at"].long)
		}.sortedByDescending { it.at }
		reading.value = list
	}

	/** where a text stands, kept at once; with [send] it goes to pcore too */
	suspend fun keepReading(read: ReadText, send: Boolean) {
		val fields = mapOf("index" to read.index, "count" to read.count, "wpm" to read.wpm, "at" to read.at)
		val known = progress.get(read.id) != null
		// a text known elsewhere keeps its document (written again here it would be there twice)
		if (known && !progress.hasDoc(read.id)) runCatching { progress.ensureText(read.id) }
		if (!known) {
			progress.put(read.id, fields + mapOf("kind" to "read", "title" to read.title, "_text" to true), send = false)
			progress.setText(read.id, read.text)
		} else progress.put(read.id, fields, send = false)
		if (send) runCatching { progress.flush() }
		recomputeReading()
	}

	/** pcore keeps every text read; the newest 30 are enough here and on the PCs */
	private suspend fun dropOldTexts() {
		val old = progress.all().filter { it.value["kind"].str == "read" }.entries.sortedByDescending { it.value["at"].long }.drop(30)
		if (old.isEmpty()) return
		for ((id, _) in old) progress.delete(id, send = false)
		runCatching { progress.flush() }
	}

	fun readerPc() = core.pcs.value.firstOrNull { it.linked && it.plugins["fast-reader"] != false }

	/** The text on the PC's reader, from [index] on. */
	suspend fun readOnPc(read: ReadText): Boolean {
		val pc = readerPc() ?: run {
			say("No PC linked")
			return false
		}
		keepReading(read, send = true)
		return try {
			core.call(pc.id, "reader", "read", json(mapOf("text" to read.text, "id" to read.id, "title" to read.title, "index" to read.index)) as JsonObject)
			true
		} catch (error: LinkError) {
			say(error.message ?: "The PC is not reachable")
			false
		}
	}

	// ── the PCs: agents, breaks, the guess ─────────────────────────────────
	fun takeAgents(pc: String, name: String, data: JsonElement?) {
		val now = System.currentTimeMillis()
		val others = agents.value.filter { it.pc != pc }
		val before = agents.value.filter { it.pc == pc }
		val live = data["agents"].list.map {
			Agent(pc, it["host"].str.ifEmpty { name }, it["window"].long.toInt(), it["agent"].str.ifEmpty { "Agent" }, it["state"].str, it["topic"].str,
				it["question"].str, it["since"].long, it["waitingSince"].long)
		}
		// one that went from the list is done; shown for an hour
		val done = before.filter { old -> live.none { it.window == old.window } }
			.map { if (it.state == "done") it else it.copy(state = "done", since = now, question = "", waitingSince = 0) }
			.filter { now - it.since < 3_600_000 }
		val mine = live + done
		saveAgents(others + mine)
	}

	/** Pushed by a PC: [agent] waits now (lib/link AgentPush). */
	fun pushed(agent: Agent) = saveAgents(Pushed.take(agents.value, agent))

	/** Pushed by a PC: its [window] no longer waits. */
	fun resolved(pc: String, window: Int) = saveAgents(Pushed.resolve(agents.value, pc, window))

	private fun saveAgents(list: List<Agent>) {
		agents.value = list.sortedWith(compareBy({ it.state != "waiting" }, { it.state != "busy" }, { -maxOf(it.since, it.waitingSince) }))
		prefs.edit().putString("agents", json(agents.value.map { mapOf("pc" to it.pc, "pcName" to it.pcName, "window" to it.window, "agent" to it.agent,
			"state" to it.state, "topic" to it.topic, "question" to it.question, "since" to it.since, "waitingSince" to it.waitingSince) }).toString()).apply()
	}

	fun dropAgents(pc: String) {
		agents.value = agents.value.filter { it.pc != pc }
	}

	private fun cachedAgents(): List<Agent> = runCatching {
		parseJson(context.getSharedPreferences("work-app", Context.MODE_PRIVATE).getString("agents", "[]") ?: "[]").list.map {
			Agent(it["pc"].str, it["pcName"].str, it["window"].long.toInt(), it["agent"].str, it["state"].str, it["topic"].str, it["question"].str,
				it["since"].long, it["waitingSince"].long)
		}
	}.getOrDefault(emptyList())

	suspend fun reply(agent: Agent, text: String): Boolean = try {
		core.call(agent.pc, "agents", "reply", JsonObject(mapOf("window" to kotlinx.serialization.json.JsonPrimitive(agent.window), "text" to kotlinx.serialization.json.JsonPrimitive(text))))
		agents.value = agents.value.map { if (it == agent) it.copy(state = "busy", question = "", waitingSince = 0) else it }
		true
	} catch (error: LinkError) {
		say(error.message ?: "The PC is not reachable")
		false
	}

	/** The agent's recent turns from its session on the PC; [file] once known keeps to that session. Throws [LinkError]. */
	suspend fun transcript(agent: Agent, file: String): Transcript? = Transcript.of(
		core.call(agent.pc, "transcript", "turns", JsonObject(mapOf(
			"topic" to kotlinx.serialization.json.JsonPrimitive(agent.topic), "agent" to kotlinx.serialization.json.JsonPrimitive(agent.agent),
			"file" to kotlinx.serialization.json.JsonPrimitive(file),
		)), 30),
	)

	/** The agent's window to the front on its PC. */
	fun showOnPc(agent: Agent) = launch {
		try {
			core.call(agent.pc, "agents", "focus", JsonObject(mapOf("window" to kotlinx.serialization.json.JsonPrimitive(agent.window))))
		} catch (error: LinkError) {
			say(error.message ?: "The PC is not reachable")
		}
	}

	fun takeBreaks(data: JsonElement?) {
		data ?: return
		val water = data["water"]
		val eyes = data["eyes"]
		val next = Breaks(
			waterMl = water["ml"].long.toInt(), goalMl = water["goal"].long.toInt(),
			eyesLeft = if (eyes is JsonObject) ((eyes["every"].long - eyes["since"].long) / 60).toInt().coerceAtLeast(0) else -1,
			at = System.currentTimeMillis(),
		)
		breaks.value = next
		prefs.edit().putString("breaks", "${next.waterMl},${next.goalMl},${next.eyesLeft},${next.at}").apply()
	}

	private fun cachedBreaks(): Breaks = runCatching {
		val parts = context.getSharedPreferences("work-app", Context.MODE_PRIVATE).getString("breaks", "")!!.split(",").map { it.toLong() }
		Breaks(parts[0].toInt(), parts[1].toInt(), parts[2].toInt(), parts[3])
	}.getOrDefault(Breaks())

	suspend fun drink() {
		val pc = core.pcs.value.firstOrNull { it.linked } ?: return say("No PC linked")
		try {
			core.call(pc.id, "breaks", "glass")
		} catch (error: LinkError) {
			say(error.message ?: "The PC is not reachable")
		}
	}

	// ── screen time ────────────────────────────────────────────────────────
	fun usageAllowed(): Boolean {
		val ops = context.getSystemService(android.app.AppOpsManager::class.java) ?: return false
		val mode = ops.unsafeCheckOpNoThrow(android.app.AppOpsManager.OPSTR_GET_USAGE_STATS, android.os.Process.myUid(), context.packageName)
		return mode == android.app.AppOpsManager.MODE_ALLOWED
	}

	/** this phone's screen time of the last week as `st:<node>:<day>` (with the PCs' it makes "all devices") */
	private suspend fun putScreenTime() {
		if (!usageAllowed()) return
		val manager = context.getSystemService(UsageStatsManager::class.java) ?: return
		val today = LocalDate.now()
		for (back in 0..6) {
			val day = today.minusDays(back.toLong())
			val start = day.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
			val end = minOf(System.currentTimeMillis(), day.plusDays(1).atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli())
			val seconds = withContext(Dispatchers.IO) {
				runCatching { manager.queryAndAggregateUsageStats(start, end).values.sumOf { it.totalTimeInForeground } / 1000 }.getOrDefault(0L)
			}
			val rounded = seconds / 300 * 300
			val id = "st:$node:$day"
			if (screen.get(id)?.get("seconds")?.long == rounded) continue
			screen.put(id, mapOf("device" to deviceName, "kind" to "phone", "day" to day.toString(), "seconds" to rounded), send = false)
		}
		runCatching { screen.flush() }
	}

	companion object {
		const val PROBE = "000000000000000-0000-probe"
		private val random = SecureRandom()
		fun hex(bytes: Int) = ByteArray(bytes).also(random::nextBytes).joinToString("") { "%02x".format(it) }
	}
}
