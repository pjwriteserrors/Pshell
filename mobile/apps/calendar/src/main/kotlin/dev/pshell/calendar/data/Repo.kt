package dev.pshell.calendar.data

import dev.pshell.lib.ui.Lang
import dev.pshell.lib.ui.trn
import dev.pshell.lib.ui.tr
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import dev.pshell.calendar.alarm.Alarms
import dev.pshell.calendar.sync.PhoneCalendar
import dev.pshell.calendar.sync.PhoneContacts
import dev.pshell.calendar.sync.PhoneEvents
import dev.pshell.lib.core.ApiError
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.isNull
import dev.pshell.lib.core.list
import dev.pshell.lib.core.num
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import dev.pshell.lib.link.CoreConnection
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth

/** The last answers as JSON files, so the app and the widgets start with them (offline too). */
class Cache(private val dir: File) {
	init {
		dir.mkdirs()
	}

	fun read(name: String): JsonElement? = runCatching { File(dir, "$name.json").takeIf { it.exists() }?.readText()?.let(::parseJson) }.getOrNull()?.takeUnless { it is JsonNull }

	fun write(name: String, json: JsonElement) {
		runCatching {
			val target = File(dir, "$name.json")
			val temp = File(dir, "$name.json.tmp")
			temp.writeText(json.toString())
			temp.renameTo(target)
		}
	}

	fun names(prefix: String): List<String> = dir.list().orEmpty().filter { it.startsWith(prefix) && it.endsWith(".json") }.map { it.removeSuffix(".json") }

	fun delete(name: String) = File(dir, "$name.json").delete()
}

/**
 * Everything the screens and widgets show, from core (through the base
 * app's CoreConnection), the PC's Microsoft calendar and the open weather
 * services; kept in [Cache], refreshed on demand, by core's events while the
 * app is in front and by [RefreshWorker].
 */
class Repo(private val context: Context, val core: CoreConnection) {
	val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
	private val cache = Cache(File(context.filesDir, "cache"))
	private val prefs = context.getSharedPreferences("calendar", Context.MODE_PRIVATE)

	val calendars = MutableStateFlow<List<CalendarInfo>>(emptyList())
	private val months = MutableStateFlow<Map<YearMonth, List<Event>>>(emptyMap())
	val microsoft = MutableStateFlow<List<Event>>(emptyList())
	val reminders = MutableStateFlow<List<Reminder>>(emptyList())
	val active = MutableStateFlow<Set<String>>(emptySet())
	val watches = MutableStateFlow<List<Watch>>(emptyList())
	val contacts = MutableStateFlow<List<Contact>>(emptyList())
	val weather = MutableStateFlow<Weather?>(null)
	val radar = MutableStateFlow<String?>(null)

	/** the calendar "Expenses": payments, notice days, term ends (data/Expenses.kt) */
	val expenses = MutableStateFlow<List<ExpenseDay>>(emptyList())

	/** core wants the Baikal password once */
	val needPassword = MutableStateFlow(false)

	/** the address book is there (core has contacts and the member a Baikal account) */
	val hasContacts = MutableStateFlow(false)

	/** core's event socket is open */
	val live = MutableStateFlow(false)

	/** counts up with every change of the data, for what is computed from it */
	val changes = MutableStateFlow(0)

	/** a message for the snackbar */
	val message = MutableStateFlow<String?>(null)

	/** calendars (`cal:<href>`) and sources (`src:<Source>`) not shown */
	val hidden = MutableStateFlow<Set<String>>(prefs.getStringSet("hidden", emptySet()).orEmpty().toSet())

	fun toggle(key: String) {
		hidden.value = if (key in hidden.value) hidden.value - key else hidden.value + key
		prefs.edit().putStringSet("hidden", hidden.value).apply()
		changed()
		if (key.startsWith("cal:")) PhoneCalendar.sync(context)
	}

	/** Baikal's calendars in the phone's calendar storage (`sync/`) */
	val phoneCalendar = MutableStateFlow(PhoneCalendar.enabled(context))

	/** the calendars left out of it because DAVx5 already brings them */
	val phoneSkipped = MutableStateFlow<List<String>>(emptyList())

	fun setPhoneCalendar(on: Boolean) {
		if (on) PhoneCalendar.enable(context) else PhoneCalendar.disable(context)
		phoneCalendar.value = PhoneCalendar.enabled(context)
		if (on) scope.launch {
			val davx5 = withContext(Dispatchers.IO) { PhoneCalendar.davx5(context) }
			val twice = calendars.value.filter { PhoneEvents.davx5Has(it.href, davx5) }
			if (twice.isNotEmpty()) message.value = tr("Already there through DAVx5: %s", twice.joinToString(", ") { it.name })
		}
	}

	/** Baikal's contacts in the phone's contacts storage (`sync/PhoneContacts`) */
	val phoneContacts = MutableStateFlow(PhoneContacts.enabled(context))

	/** DAVx5 already brings the address book, so the sync leaves it out */
	val contactsSkipped = MutableStateFlow(false)

	fun setPhoneContacts(on: Boolean) {
		if (on) PhoneContacts.enable(context) else PhoneContacts.disable(context)
		phoneContacts.value = PhoneContacts.enabled(context)
		if (on) scope.launch {
			val twice = withContext(Dispatchers.IO) { PhoneContacts.davx5Has(contacts.value, PhoneContacts.davx5Ids(context)) }
			contactsSkipped.value = twice
			if (twice) message.value = tr("Already there through DAVx5: %s", tr("Contacts"))
		}
	}

	init {
		load()
	}

	// ── the cache ──────────────────────────────────────────────────────────
	private fun load() {
		cache.read("calendars")?.let { calendars.value = CalendarInfo.list(it) }
		val now = YearMonth.now()
		val loaded = HashMap<YearMonth, List<Event>>()
		for (name in cache.names("events-")) {
			val month = runCatching { YearMonth.parse(name.removePrefix("events-")) }.getOrNull() ?: continue
			if (month.isBefore(now.minusMonths(3)) || month.isAfter(now.plusMonths(6))) {
				cache.delete(name)
				continue
			}
			cache.read(name)?.let { loaded[month] = Event.baikal(it) }
		}
		months.value = loaded
		cache.read("microsoft")?.let { microsoft.value = Event.microsoft(it) }
		cache.read("reminders")?.let { reminders.value = Reminder.list(it) }
		cache.read("active")?.let { active.value = Reminder.active(it) }
		cache.read("watches")?.let { watches.value = Watch.list(it) }
		cache.read("contacts")?.let {
			contacts.value = Contact.list(it)
			hasContacts.value = true
		}
		cache.read("weather")?.let { saved ->
			val place = placeOf(saved["place"]) ?: return@let
			weather.value = Weather.parse(saved["forecast"], place, saved["fetched"].num?.toLong() ?: 0)
				?.copy(alerts = Weather.alerts(saved["alerts"]))
		}
		radar.value = cache.read("radar")?.let { Radar.latest(it) }
		expenses.value = Expenses.due(cache.read("expenses-due")) + Expenses.terms(cache.read("expenses"))
		changed()
	}

	private fun changed() {
		changes.value += 1
		dev.pshell.calendar.widget.Widgets.update(context)
	}

	// ── calls ──────────────────────────────────────────────────────────────
	/** core, once the base app said where it is (up to 8 s) */
	private suspend fun call(method: String, path: String, body: JsonElement? = null): JsonElement {
		if (core.where.value.base == null) withTimeoutOrNull(8000) { core.where.first { it.base != null } }
		return core.api.call(method, path, body)
	}

	/** A refresh: quiet when core is not reachable. */
	private suspend fun <T> quiet(block: suspend () -> T): T? = try {
		block()
	} catch (error: ApiError) {
		if (error.status != 0 && error.status != 401 && error.status != 404) message.value = error.message
		null
	} catch (error: Exception) {
		null
	}

	/** An action: its error to the snackbar; true when it went through. */
	suspend fun act(block: suspend () -> Unit): Boolean = try {
		block()
		true
	} catch (error: ApiError) {
		message.value = when {
			error.status == 0 -> tr("Server not reachable")
			error.status == 401 -> tr("Sign in to netcore")
			else -> error.message
		}
		false
	}

	private var refreshed = 0L

	/** again when the last refresh is more than a minute ago (the app comes back to front) */
	fun refreshIfStale() {
		if (System.currentTimeMillis() - refreshed > 60_000) refreshAll()
	}

	fun refreshAll() {
		refreshed = System.currentTimeMillis()
		scope.launch {
			val now = YearMonth.now()
			quiet { refreshCalendar(now) }
			quiet { refreshCalendar(now.plusMonths(1)) }
		}
		scope.launch { quiet { refreshReminders() } }
		scope.launch { quiet { refreshWatches() } }
		scope.launch { refreshContacts() }
		scope.launch { refreshWeather() }
		scope.launch { quiet { refreshExpenses() } }
	}

	/** what the background job and a widget's tap refresh (no snackbar) */
	suspend fun refreshQuietly() {
		val now = YearMonth.now()
		runCatching { refreshCalendar(now) }
		runCatching { refreshCalendar(now.plusMonths(1)) }
		runCatching { refreshReminders() }
		runCatching { refreshWatches() }
		runCatching { refreshContacts() }
		runCatching { refreshWeather() }
		runCatching { refreshExpenses() }
	}

	// ── the calendar ───────────────────────────────────────────────────────
	/** the events of [month]'s grid from core */
	suspend fun refreshCalendar(month: YearMonth) {
		val (first, last) = MonthGrid.span(month, six = true)
		val answer = call("GET", "/api/calendar/events?from=$first&to=${last.plusDays(1)}")
		if (answer["need"].str == "password") {
			needPassword.value = true
			return
		}
		needPassword.value = false
		cache.write("events-$month", answer)
		calendars.value = CalendarInfo.list(answer).also { cache.write("calendars", JsonObject(mapOf("calendars" to (answer["calendars"] ?: JsonNull)))) }
		months.value = months.value + (month to Event.baikal(answer))
		changed()
	}

	private val loading = HashSet<YearMonth>()

	fun ensureMonth(month: YearMonth) {
		if (!loading.add(month)) return
		scope.launch {
			try {
				quiet { refreshCalendar(month) }
			} finally {
				loading.remove(month)
			}
		}
	}

	fun hasMonth(month: YearMonth) = months.value.containsKey(month)

	suspend fun givePassword(password: String): Boolean = act {
		call("POST", "/api/calendar/account", JsonObject(mapOf("password" to JsonPrimitive(password))))
		needPassword.value = false
		refreshCalendar(YearMonth.now())
	}

	/** Every entry from [from] to [to] (inclusive): Baikal, Microsoft 365, birthdays, parcels and reminders. */
	fun eventsIn(from: LocalDate, to: LocalDate): List<Event> {
		val seen = HashSet<String>()
		val out = ArrayList<Event>()
		val hide = hidden.value
		fun add(event: Event) {
			if (event.lastDay.isBefore(from) || event.firstDay.isAfter(to)) return
			if ("src:" + event.source.name in hide || (event.source == Source.Baikal && "cal:" + event.calendar in hide)) return
			if (seen.add(event.id)) out += event
		}
		months.value.values.forEach { list -> list.forEach(::add) }
		microsoft.value.forEach(::add)
		Birthdays.events(Birthdays.people(contacts.value, watches.value.filter { it.gift }), from, to).forEach(::add)
		watches.value.filter { it.parcel && !it.done }.forEach { parcel ->
			val day = parcel.expectedDay ?: return@forEach
			add(Event("parcel:${parcel.id}", Source.Parcel, parcel.name, day.atStartOfDay(), day.plusDays(1).atStartOfDay(), true, Tone.Parcel, readOnly = true, ref = parcel.id))
		}
		reminders.value.filter { it.open && it.trigger == "time" && it.next != null }.forEach { reminder ->
			val at = Times.ofEpoch(reminder.next!!)
			add(Event("reminder:${reminder.id}", Source.Reminder, reminder.title, at, at, false, Tone.Remind, readOnly = true, ref = reminder.id))
		}
		expenses.value.forEach { add(it.event()) }
		return out
	}

	fun event(id: String): Event? {
		months.value.values.forEach { list -> list.firstOrNull { it.id == id }?.let { return it } }
		microsoft.value.firstOrNull { it.id == id }?.let { return it }
		return null
	}

	/** where a new event goes: the last one used, else the first writable */
	fun defaultCalendar(): String {
		val writable = calendars.value.filter { !it.readOnly }
		val last = prefs.getString("last_calendar", null)
		return (writable.firstOrNull { it.href == last } ?: CalendarInfo.main(calendars.value))?.href.orEmpty()
	}

	/** The series of an event for the editor (`GET /api/calendar/event`). */
	suspend fun series(href: String): Pair<JsonElement?, String>? = quiet {
		val answer = call("GET", "/api/calendar/event?href=" + java.net.URLEncoder.encode(href, "UTF-8"))
		answer["event"] to answer["etag"].str
	}

	suspend fun saveEvent(fields: Map<String, JsonElement>, day: LocalDate): Boolean = act {
		call("POST", "/api/calendar/event", JsonObject(fields))
		fields["calendar"]?.str?.takeIf { it.isNotEmpty() }?.let { prefs.edit().putString("last_calendar", it).apply() }
		reloadAround(day)
	}

	suspend fun deleteEvent(event: Event): Boolean = act {
		val href = java.net.URLEncoder.encode(event.href, "UTF-8")
		val etag = java.net.URLEncoder.encode(event.etag, "UTF-8")
		call("DELETE", "/api/calendar/event?href=$href&etag=$etag")
		reloadAround(event.firstDay)
	}

	private suspend fun reloadAround(day: LocalDate) {
		val month = YearMonth.from(day)
		val wanted = (months.value.keys + month + YearMonth.now()).filter { !it.isBefore(month.minusMonths(1)) && !it.isAfter(month.plusMonths(1)) || it == YearMonth.now() }
		for (each in wanted.toSet()) runCatching { refreshCalendar(each) }
	}

	/**
	 * A line of text (`POST /api/reminders/parse`): an event in the default
	 * calendar, or a reminder when it names a trigger ("when I'm home") or
	 * begins with "remind me"/"erinnere mich" (at its time, level by `!`/`?`).
	 * Returns what was added, null when nothing.
	 */
	suspend fun quickAdd(text: String, level: String? = null): String? {
		var location = ""
		val line = Regex("\\s@\\s*([^@]+)$").find(" $text")?.let { m ->
			location = m.groupValues[1].trim()
			(" $text").removeRange(m.range).trim()
		} ?: text
		var result: String? = null
		act {
			val parsed = Parsed.of(call("POST", "/api/reminders/parse", JsonObject(mapOf("text" to JsonPrimitive(line)))))
			if (parsed.title.isBlank()) throw ApiError(400, "invalid", "No title")
			val chosen = level ?: parsed.level.ifEmpty { null }
			if (parsed.trigger.isNotEmpty() && parsed.trigger != "time") {
				call("POST", "/api/reminders", JsonObject(buildMap {
					put("title", JsonPrimitive(parsed.title))
					put("trigger", JsonPrimitive(parsed.trigger))
					chosen?.let { put("level", JsonPrimitive(it)) }
					parsed.putMembers(this)
				}))
				refreshReminders()
				result = parsed.title + " · " + Reminder.triggerText(parsed.trigger)
				return@act
			}
			val at = parsed.at ?: throw ApiError(400, "invalid", "When?")
			val start = Times.ofEpoch(at)
			if (parsed.asked) {
				val fields = buildMap<String, JsonElement> {
					put("title", JsonPrimitive(parsed.title))
					put("at", JsonPrimitive(at))
					put("all_day", JsonPrimitive(parsed.allDay))
					parsed.repeat?.let { put("repeat", it) }
					chosen?.let { put("level", JsonPrimitive(it)) }
					parsed.putMembers(this)
				}
				call("POST", "/api/reminders", JsonObject(fields))
				refreshReminders()
				result = parsed.title + " · " + Text.dayTime(start, parsed.allDay)
				return@act
			}
			val allDay = parsed.allDay
			val end = if (allDay) start.toLocalDate().plusDays(1).atStartOfDay() else start.plusHours(1)
			val repeat = parsed.repeat?.let { r ->
				if (r["n"].num?.toInt()?.let { it > 1 } == true || r["days"].list.isNotEmpty()) "" else when (r["every"].str) {
					"day" -> "daily"
					"week" -> "weekly"
					"month" -> "monthly"
					"year" -> "yearly"
					else -> ""
				}
			}.orEmpty()
			val fields = mapOf(
				"calendar" to JsonPrimitive(defaultCalendar()), "title" to JsonPrimitive(parsed.title), "allDay" to JsonPrimitive(allDay),
				"start" to JsonPrimitive(Times.wall(start, allDay)), "end" to JsonPrimitive(Times.wall(end, allDay)),
				"location" to JsonPrimitive(location), "notes" to JsonPrimitive(""), "repeat" to JsonPrimitive(repeat),
				"reminder" to JsonPrimitive(if (allDay) -1 else 10),
			)
			call("POST", "/api/calendar/event", JsonObject(fields))
			reloadAround(start.toLocalDate())
			result = parsed.title + " · " + Text.dayTime(start, allDay)
		}
		return result
	}

	// ── Microsoft 365 through the PC ───────────────────────────────────────
	private var pcJob: Job? = null

	/** While the app is in front: the PC's `calendar` (Microsoft 365) and, without a place of our own, its `weather` city. */
	fun followPc(on: Boolean) {
		pcJob?.cancel()
		pcJob = null
		if (!on) return
		pcJob = scope.launch {
			core.pcs.map { pcs -> pcs.filter { it.linked }.maxByOrNull { if (it.kind == "pc") 1 else 0 }?.id }.distinctUntilChanged().collectLatest { pc ->
				if (pc == null) return@collectLatest
				coroutineScope {
					launch {
						core.topic(pc, "calendar").collect { data ->
							if (data == null || data["events"] == null) return@collect
							cache.write("microsoft", data)
							microsoft.value = Event.microsoft(data)
							changed()
						}
					}
					if (place() == null) launch {
						val city = core.topic(pc, "weather").first { it != null && it["city"].str.isNotEmpty() }["city"].str
						if (place() == null) setCity(city)
					}
				}
			}
		}
	}

	/** Opens a link on the preferred PC (the Microsoft calendar's `open`). */
	suspend fun openOnPc(url: String): Boolean = try {
		core.call("", "calendar", "open", JsonObject(mapOf("url" to JsonPrimitive(url))))
		true
	} catch (error: Exception) {
		message.value = tr("No PC reachable")
		false
	}

	// ── reminders ──────────────────────────────────────────────────────────
	/** The list and what fired, after what waits to go out (Done, Snooze offline); then the phone's alarms (alarm/Alarms). */
	suspend fun refreshReminders() {
		Alarms.flush()
		val answer = call("GET", "/api/reminders")
		cache.write("reminders", answer)
		reminders.value = Reminder.list(answer)
		val fired = runCatching {
			call("GET", "/api/reminders/active").also {
				cache.write("active", it)
				active.value = Reminder.active(it)
			}
		}.getOrNull()
		Alarms.listed(answer, fired)
		changed()
	}

	/** Done, Snooze, At PC: here at once (the notification goes), to core now or when it is back. */
	private suspend fun afterReminder(id: String): Boolean {
		active.value = active.value - id
		changed()
		quiet { refreshReminders() }
		return true
	}

	suspend fun ackReminder(id: String): Boolean {
		Alarms.ack(id, null)
		return afterReminder(id)
	}

	suspend fun snoozeReminder(id: String, minutes: Int): Boolean {
		Alarms.snoozeUntil(id, Alarms.now() + minutes * 60L)
		return afterReminder(id)
	}

	/** What the line would be (no message when it says nothing yet), for the quick-add's preview. */
	suspend fun parse(text: String): Parsed? = try {
		Parsed.of(call("POST", "/api/reminders/parse", JsonObject(mapOf("text" to JsonPrimitive(text)))))
	} catch (error: Exception) {
		if (error is kotlinx.coroutines.CancellationException) throw error
		null
	}

	// ── the quick reminder (widget, quick/QuickActivity) ───────────────────
	/** The sheet's preview: what core reads in the line, that it found no time, or that it is not reachable. */
	suspend fun quickPreview(text: String): Quick.Preview {
		if (text.isBlank()) return Quick.Preview.Empty
		return try {
			Quick.Preview.Found(Parsed.of(call("POST", "/api/reminders/parse", JsonObject(mapOf("text" to JsonPrimitive(text.trim()))))))
		} catch (error: ApiError) {
			when {
				error.status == 400 && error.message == "When?" -> Quick.Preview.NoTime(Quick.title(text))
				error.status == 400 -> Quick.Preview.NoTitle
				else -> Quick.Preview.Offline
			}
		} catch (error: kotlinx.coroutines.CancellationException) {
			throw error
		} catch (error: Exception) {
			Quick.Preview.Offline
		}
	}

	/** What the quick sheet added: core's id, or the outbox's key while offline. */
	data class QuickAdded(val id: String?, val key: String?, val title: String, val shown: String)

	/**
	 * A reminder of the line, always one (not an event as on Today): core
	 * parses it like the quick-add; [at] is a time picked under it. Offline
	 * it waits in the outbox (Alarms) and is parsed when core is back.
	 * Null and [message] when core refused it.
	 */
	suspend fun quickReminder(text: String, at: LocalDateTime?, level: String?): QuickAdded? {
		val body = Quick.body(text, at, level, System.currentTimeMillis() / 1000)
		return try {
			val made = sendQuick(body)
			quiet { refreshReminders() }
			changed()
			QuickAdded(made["id"].str, null, made["title"].str, quickShown(made["at"].num, made["all_day"].bool, made["trigger"].str))
		} catch (error: ApiError) {
			if (error.status == 0 || error.status >= 500) {
				val key = Alarms.queueQuick(body)
				changed()
				QuickAdded(null, key, Quick.title(text), at?.let { Text.dayTime(it, false) } ?: tr("Sent when online"))
			} else {
				message.value = if (error.status == 401) tr("Sign in to netcore") else error.message
				null
			}
		}
	}

	private fun quickShown(at: Double?, allDay: Boolean, trigger: String): String =
		Reminder.triggerText(trigger).ifEmpty { at?.let { Text.dayTime(Times.ofEpoch(it), allDay).replaceFirstChar { c -> c.uppercase() } }.orEmpty() }

	/**
	 * `{text, at?, level?, made}` → `POST /api/reminders` (also from the
	 * outbox): core parses the line; a picked time wins; a line core finds
	 * no time in after all comes an hour after it was written.
	 */
	suspend fun sendQuick(body: JsonElement): JsonElement {
		val text = body["text"].str
		val picked = body["at"].num
		val parsed = try {
			Parsed.of(call("POST", "/api/reminders/parse", JsonObject(mapOf("text" to JsonPrimitive(text)))))
		} catch (error: ApiError) {
			if (error.status != 400) throw error
			null
		}
		val level = body["level"].str.ifEmpty { null } ?: parsed?.level?.ifEmpty { null } ?: Quick.level(text)
		val fields = buildMap<String, JsonElement> {
			put("title", JsonPrimitive(parsed?.title ?: Quick.title(text).ifEmpty { text.trim() }))
			level?.let { put("level", JsonPrimitive(it)) }
			parsed?.putMembers(this)
			when {
				picked != null -> put("at", JsonPrimitive(picked.toLong()))
				parsed != null && parsed.trigger.isNotEmpty() && parsed.trigger != "time" -> put("trigger", JsonPrimitive(parsed.trigger))
				parsed?.at != null -> {
					put("at", JsonPrimitive(parsed.at))
					put("all_day", JsonPrimitive(parsed.allDay))
					parsed.repeat?.let { put("repeat", it) }
				}
				else -> put("at", JsonPrimitive((body["made"].num?.toLong() ?: (System.currentTimeMillis() / 1000)) + 3600))
			}
		}
		return call("POST", "/api/reminders", JsonObject(fields))
	}

	/** Undo of the quick sheet: the reminder goes again (or never leaves the outbox). */
	suspend fun undoQuick(added: QuickAdded) {
		added.key?.let { if (Alarms.unqueue(it)) return }
		val id = added.id ?: return
		try {
			call("DELETE", "/api/reminders/$id")
		} catch (error: ApiError) {
			if (error.status == 0 || error.status >= 500) Alarms.queueCall("DELETE", "/api/reminders/$id")
		}
		reminders.value = reminders.value.filter { it.id != id }
		changed()
		quiet { refreshReminders() }
	}

	suspend fun setReminderLevel(id: String, level: String) = act {
		call("PATCH", "/api/reminders/$id", JsonObject(mapOf("level" to JsonPrimitive(level))))
		refreshReminders()
	}

	suspend fun reminderToPc(id: String): Boolean {
		Alarms.snoozeUntil(id, null)
		return afterReminder(id)
	}

	// ── expenses ───────────────────────────────────────────────────────────
	/** what core's expenses say is due around now, and the terms (a core without expenses: none) */
	suspend fun refreshExpenses() {
		val (from, to) = Expenses.range(LocalDate.now())
		val due = try {
			call("GET", "/api/expenses/due?from=$from&to=$to")
		} catch (error: ApiError) {
			if (error.status == 404) {
				expenses.value = emptyList()
				changed()
			}
			throw error
		}
		val overview = call("GET", "/api/expenses")
		cache.write("expenses-due", due)
		cache.write("expenses", overview)
		expenses.value = Expenses.due(due) + Expenses.terms(overview)
		changed()
	}

	// ── watches ────────────────────────────────────────────────────────────
	suspend fun refreshWatches() {
		val answer = call("GET", "/api/watches")
		cache.write("watches", answer)
		watches.value = Watch.list(answer)
		changed()
	}

	/** `{carrier, name, page}` for a number */
	suspend fun detect(number: String, hint: String = ""): JsonElement? = quiet {
		call("POST", "/api/watches/detect", JsonObject(mapOf("number" to JsonPrimitive(number), "hint" to JsonPrimitive(hint))))
	}

	suspend fun addWatch(fields: Map<String, JsonElement>): Boolean = act {
		call("POST", "/api/watches", JsonObject(fields))
		refreshWatches()
	}

	/**
	 * A gift idea for a person: `for: {contact}` when picked from the address
	 * book (core fills in name and birthday); a core without contacts gets
	 * `{name, birthday}` instead.
	 */
	suspend fun saveGift(id: String?, fields: Map<String, JsonElement>, person: Person?): Boolean = act {
		suspend fun send(who: JsonElement) {
			val body = JsonObject(fields + ("for" to who) + if (id == null) mapOf("kind" to JsonPrimitive("product")) else emptyMap())
			if (id == null) call("POST", "/api/watches", body) else call("PATCH", "/api/watches/$id", body)
		}
		val plain = person?.let { JsonObject(mapOf("name" to JsonPrimitive(it.name), "birthday" to JsonPrimitive(it.birthday))) } ?: JsonNull
		if (person != null && person.contact.isNotEmpty()) {
			try {
				send(JsonObject(mapOf("contact" to JsonPrimitive(person.contact))))
			} catch (error: ApiError) {
				if (error.status != 400) throw error
				send(plain)
			}
		} else send(plain)
		refreshWatches()
	}

	suspend fun changeWatch(id: String, fields: Map<String, JsonElement>): Boolean = act {
		call("PATCH", "/api/watches/$id", JsonObject(fields))
		refreshWatches()
	}

	suspend fun deleteWatch(id: String): Boolean = act {
		call("DELETE", "/api/watches/$id")
		refreshWatches()
	}

	suspend fun checkWatch(id: String): Boolean = act {
		call("POST", "/api/watches/$id/check")
		refreshWatches()
	}

	/** Picked up: core stops looking (paused) and, once it knows the field, marks it delivered. */
	suspend fun pickedUp(id: String) = changeWatch(id, mapOf("paused" to JsonPrimitive(true), "state" to JsonPrimitive("delivered")))

	// ── contacts ──────────────────────────────────────────────────────────
	suspend fun refreshContacts() {
		try {
			val answer = call("GET", "/api/contacts")
			cache.write("contacts", answer)
			contacts.value = Contact.list(answer)
			hasContacts.value = true
		} catch (error: ApiError) {
			// 404: core without contacts yet; 409 no_account: no Baikal account
			if (error.status == 404 || error.code == "no_account") {
				hasContacts.value = false
				contacts.value = emptyList()
				cache.delete("contacts")
			}
		} catch (error: Exception) {
			return
		}
		changed()
	}

	/** One contact with its gift ideas and etag (`GET /api/contacts/<uid>`); null offline. */
	suspend fun contact(uid: String): Pair<Contact, List<Watch>>? = quiet {
		val answer = call("GET", "/api/contacts/" + enc(uid))
		Contact.of(answer) to answer["gifts"].list.map(Watch::of)
	}

	/** a new contact; its uid, null when it did not go through */
	suspend fun createContact(form: ContactForm): String? {
		var uid: String? = null
		act {
			uid = call("POST", "/api/contacts", form.json())["uid"].str
			afterContacts()
		}
		return uid
	}

	/** only what changed in the form; a card changed elsewhere meanwhile is reloaded and said so */
	suspend fun changeContact(contact: Contact, form: ContactForm): Boolean {
		val fields = form.json(ContactForm.of(contact))
		if (fields.isEmpty()) return true
		return act {
			try {
				call("PATCH", "/api/contacts/" + enc(contact.uid), JsonObject(fields + ("etag" to JsonPrimitive(contact.etag))))
			} catch (error: ApiError) {
				if (error.code == "changed") afterContacts()
				throw error
			}
			afterContacts()
		}
	}

	suspend fun deleteContact(contact: Contact): Boolean = act {
		call("DELETE", "/api/contacts/" + enc(contact.uid) + "?etag=" + enc(contact.etag))
		afterContacts()
	}

	private suspend fun afterContacts() {
		refreshContacts()
		PhoneContacts.sync(context)
	}

	/** the phone's own contacts that are not in Baikal yet (name and a number) */
	suspend fun phoneOnly(): List<ContactForm> = withContext(Dispatchers.IO) {
		PhoneContacts.local(context).filter { !People.known(it, contacts.value) }.distinctBy { People.fold(it.displayName) + it.phones.joinToString { p -> People.phoneKey(p.first) } }
	}

	/** copies them to Baikal (the phone keeps its own); how many went */
	suspend fun moveToBaikal(forms: List<ContactForm>): Int {
		var done = 0
		act {
			for (form in forms) {
				call("POST", "/api/contacts", form.json())
				done++
			}
		}
		if (done > 0) afterContacts()
		return done
	}

	private fun enc(text: String) = java.net.URLEncoder.encode(text, "UTF-8").replace("+", "%20")

	// ── weather ────────────────────────────────────────────────────────────
	private fun placeOf(json: JsonElement?): Place? {
		if (json.isNull) return null
		return Place(json["name"].str, json["lat"].num ?: return null, json["lon"].num ?: return null)
	}

	/** the place set for the weather; null: none yet */
	fun place(): Place? {
		val name = prefs.getString("place_name", null) ?: return null
		return Place(name, prefs.getFloat("place_lat", 0f).toDouble(), prefs.getFloat("place_lon", 0f).toDouble())
	}

	val here: Boolean get() = prefs.getBoolean("place_here", false)

	suspend fun setCity(city: String): Boolean {
		val place = Weather.place(Web.json(Weather.geocodeUrl(city.trim())))
		if (place == null) {
			message.value = tr("Not found")
			return false
		}
		prefs.edit().putString("place_name", place.name).putFloat("place_lat", place.lat.toFloat()).putFloat("place_lon", place.lon.toFloat())
			.putBoolean("place_here", false).apply()
		refreshWeather()
		return true
	}

	suspend fun useHere(): Boolean {
		val here = location() ?: run {
			message.value = tr("No location")
			return false
		}
		val name = Web.json("https://photon.komoot.io/reverse?lat=${here.lat}&lon=${here.lon}")
			?.let { it["features"].list.firstOrNull()["properties"].let { p -> p["city"].str.ifEmpty { p["name"].str } } }.orEmpty()
		prefs.edit().putString("place_name", name.ifEmpty { tr("Here") }).putFloat("place_lat", here.lat.toFloat()).putFloat("place_lon", here.lon.toFloat())
			.putBoolean("place_here", true).apply()
		refreshWeather()
		return true
	}

	suspend fun refreshWeather() {
		var place = place() ?: return
		if (here) location()?.let { place = place.copy(lat = it.lat, lon = it.lon) }
		val forecast = Web.json(Weather.url(place.lat, place.lon)) ?: return
		val alerts = Web.json(Weather.alertsUrl(place.lat, place.lon))
		val now = System.currentTimeMillis()
		val parsed = Weather.parse(forecast, place, now) ?: return
		weather.value = parsed.copy(alerts = Weather.alerts(alerts))
		cache.write("weather", JsonObject(mapOf(
			"place" to JsonObject(mapOf("name" to JsonPrimitive(place.name), "lat" to JsonPrimitive(place.lat), "lon" to JsonPrimitive(place.lon))),
			"forecast" to forecast, "alerts" to (alerts ?: JsonNull), "fetched" to JsonPrimitive(now),
		)))
		Web.json(Radar.URL)?.let { frames ->
			cache.write("radar", frames)
			radar.value = Radar.latest(frames)
		}
		changed()
	}

	/** The weather at a place and time (an event's), from Open-Meteo; cached per place for an hour. */
	private val placeWeather = HashMap<String, Pair<Long, Weather>>()

	suspend fun weatherAt(place: Place): Weather? {
		val key = "%.3f,%.3f".format(java.util.Locale.ENGLISH, place.lat, place.lon)
		placeWeather[key]?.takeIf { System.currentTimeMillis() - it.first < 3_600_000 }?.let { return it.second }
		val parsed = Weather.parse(Web.json(Weather.url(place.lat, place.lon)), place) ?: return null
		placeWeather[key] = System.currentTimeMillis() to parsed
		return parsed
	}

	// ── places and travel ──────────────────────────────────────────────────
	fun canLocate(): Boolean =
		context.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
			context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED

	/** the phone's last known place, null without the permission */
	@Suppress("MissingPermission")
	fun location(): Place? {
		if (!canLocate()) return null
		val manager = context.getSystemService(LocationManager::class.java) ?: return null
		val best = listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
			.mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }
			.maxByOrNull { it.time } ?: return null
		return Place(tr("Here"), best.latitude, best.longitude)
	}

	private val places = HashMap<String, Place?>()

	/** An address or a place's name on the map (Photon), kept on disk; null when it is not found. */
	suspend fun geocode(text: String): Place? {
		val key = text.trim().lowercase()
		if (key.isEmpty() || Meetings.linkOf(text).isNotEmpty() || key.startsWith("http")) return null
		if (places.isEmpty()) cache.read("places")?.let { saved ->
			(saved as? JsonObject)?.forEach { (k, v) -> places[k] = placeOf(v) }
		}
		if (places.containsKey(key)) return places[key]
		val found = Geo.photon(Web.json(Geo.photonUrl(text.trim()))) ?: return null
		places[key] = found
		cache.write("places", JsonObject(places.mapValues { (_, p) ->
			p?.let { JsonObject(mapOf("name" to JsonPrimitive(it.name), "lat" to JsonPrimitive(it.lat), "lon" to JsonPrimitive(it.lon))) } ?: JsonNull
		}))
		return found
	}

	private val routes = HashMap<String, Pair<Long, Int>>()

	/** minutes by car from here to [to]; null without the phone's place or a route */
	suspend fun drive(to: Place): Int? {
		val from = location() ?: return null
		val key = "%.3f,%.3f>%.4f,%.4f".format(java.util.Locale.ENGLISH, from.lat, from.lon, to.lat, to.lon)
		routes[key]?.takeIf { System.currentTimeMillis() - it.first < 20 * 60_000 }?.let { return it.second }
		val minutes = Geo.osrmMinutes(Web.json(Geo.osrmUrl(from, to))) ?: return null
		routes[key] = System.currentTimeMillis() to minutes
		return minutes
	}

	// ── core's events while the app is in front ────────────────────────────
	private var socket: WebSocket? = null
	private var watcher: Job? = null

	fun startEvents() {
		if (watcher?.isActive == true) return
		watcher = scope.launch {
			var wait = 1000L
			while (true) {
				val base = core.where.value.base
				val token = withContext(Dispatchers.IO) { core.deviceToken() }
				if (base != null && token != null) {
					val closed = CompletableDeferred<Unit>()
					val request = Request.Builder().url(base.replaceFirst("http", "ws") + "/api/events")
						.header("Authorization", "Bearer $token").header("X-Pshell", "1").build()
					socket = core.api.http.newWebSocket(request, object : WebSocketListener() {
						override fun onOpen(webSocket: WebSocket, response: Response) {
							live.value = true
						}

						override fun onMessage(webSocket: WebSocket, text: String) {
							scope.launch { onEvent(text) }
						}

						override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
							webSocket.close(1000, null)
						}

						override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
							closed.complete(Unit)
						}

						override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
							closed.complete(Unit)
						}
					})
					closed.await()
					if (live.value) wait = 1000L
					live.value = false
				} else withTimeoutOrNull(wait) { core.where.first { it.base != null && it.base != base } }
				delay(wait)
				wait = (wait * 2).coerceAtMost(30_000L)
			}
		}
	}

	fun stopEvents() {
		watcher?.cancel()
		watcher = null
		socket?.close(1000, null)
		socket = null
		live.value = false
	}

	private fun onEvent(text: String) {
		val json = parseJson(text)
		Alarms.event(json)
		when (json["type"].str) {
			"reminders", "reminder", "reminder_ack", "reminder_snooze" -> scope.launch { quiet { refreshReminders() } }
			"watches" -> scope.launch { quiet { refreshWatches() } }
			"expenses" -> scope.launch { quiet { refreshExpenses() } }
			"contacts" -> {
				scope.launch { refreshContacts() }
				PhoneContacts.sync(context)
			}
			"calendar" -> calendarChanged()
		}
	}

	private var reload: Job? = null

	/**
	 * core says a Baikal calendar changed (core, DAVx5 or the shell wrote): the
	 * loaded months around now and the phone's calendar storage again, once
	 * for a burst of events.
	 */
	private fun calendarChanged() {
		reload?.cancel()
		reload = scope.launch {
			delay(1500)
			val now = YearMonth.now()
			val wanted = (months.value.keys.filter { !it.isBefore(now.minusMonths(1)) && !it.isAfter(now.plusMonths(3)) } + now + now.plusMonths(1)).toSet()
			for (month in wanted.sorted()) quiet { refreshCalendar(month) }
			PhoneCalendar.sync(context)
		}
	}

	companion object {
		fun today(): LocalDate = LocalDate.now()

		fun now(): LocalDateTime = LocalDateTime.now()
	}
}
