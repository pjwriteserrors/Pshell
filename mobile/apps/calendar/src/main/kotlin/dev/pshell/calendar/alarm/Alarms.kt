package dev.pshell.calendar.alarm

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.pshell.calendar.App
import dev.pshell.calendar.data.Cache
import dev.pshell.lib.core.Addresses
import dev.pshell.lib.core.ApiError
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.isNull
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/**
 * Reminders that ring on the phone by themselves (docs/calendar-app.md
 * "Alarms"): exact alarms from the cached list, so they ring offline too;
 * one notification per reminder at its level; Done and Snooze go to core,
 * queued while it cannot be reached; `/active` and core's events take away
 * what was acknowledged elsewhere; arriving home and leaving it fire the
 * place reminders.
 */
object Alarms {
	val zone: ZoneId get() = ZoneId.systemDefault()

	private lateinit var app: App
	private lateinit var store: SharedPreferences
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
	private val lock = Any()
	private val flushing = Mutex()
	private val installed get() = ::app.isInitialized

	/** the reminders as the phone last knew them, with what was done here since */
	val entries = MutableStateFlow<List<Entry>>(emptyList())

	/** what the phone shows now, by reminder id */
	val showing = MutableStateFlow<Map<String, Dedupe.Shown>>(emptyMap())

	/** Done, Snooze, triggers that wait for core */
	val queued = MutableStateFlow(0)

	/** "id:occurrence" → when it was acknowledged here (ms), so a stale list does not bring it back */
	private val acked = HashMap<String, Long>()

	/** id → until (epoch s): snoozed here, not shown again before */
	private val snoozes = HashMap<String, Long>()

	/** the alarms set, by id */
	private val planned = HashMap<String, Schedule.Due>()

	fun now() = System.currentTimeMillis() / 1000
	private fun key(id: String, occurrence: Long) = "$id:$occurrence"

	fun install(app: App) {
		this.app = app
		store = app.getSharedPreferences("alarms", Context.MODE_PRIVATE)
		load()
		Notices.channels(app)
		reschedule()
		watchNetworks()
		scope.launch {
			// what waits from before, once the base app is there
			withTimeoutOrNull(20_000) { app.core.where.first { it.base != null } } ?: return@launch
			if (queued.value > 0) flush()
		}
	}

	// ── what is kept ───────────────────────────────────────────────────────
	private fun load() = synchronized(lock) {
		val own = store.getString("entries", null)?.let(::parseJson)
		// the first start after the update: the calendar's cache of core's answer
		entries.value = Entry.list(own ?: Cache(File(app.filesDir, "cache")).read("reminders"))
		showing.value = parseJson(store.getString("shown", "[]") ?: "[]").list.associate {
			it["id"].str to Dedupe.Shown(it["id"].str, it["o"].long, it["l"].str, it["e"].bool, it["a"].long)
		}
		(parseJson(store.getString("acked", "{}") ?: "{}") as? JsonObject)?.forEach { (k, v) -> acked[k] = v.long }
		(parseJson(store.getString("snoozes", "{}") ?: "{}") as? JsonObject)?.forEach { (k, v) -> snoozes[k] = v.long }
		parseJson(store.getString("planned", "[]") ?: "[]").list.forEach {
			planned[it["id"].str] = Schedule.Due(it["id"].str, it["o"].long, it["a"].long)
		}
		queued.value = outbox().size
	}

	private fun save() = synchronized(lock) {
		val cutoff = System.currentTimeMillis() - 3 * 86_400_000L
		acked.entries.removeAll { it.value < cutoff }
		snoozes.entries.removeAll { it.value < now() - 86_400 }
		store.edit()
			.putString("entries", Entry.listJson(entries.value).toString())
			.putString("shown", JsonArray(showing.value.values.map {
				JsonObject(mapOf("id" to JsonPrimitive(it.id), "o" to JsonPrimitive(it.occurrence), "l" to JsonPrimitive(it.level), "e" to JsonPrimitive(it.escalated), "a" to JsonPrimitive(it.at)))
			}).toString())
			.putString("acked", JsonObject(acked.mapValues { JsonPrimitive(it.value) }).toString())
			.putString("snoozes", JsonObject(snoozes.mapValues { JsonPrimitive(it.value) }).toString())
			.putString("planned", JsonArray(planned.values.map {
				JsonObject(mapOf("id" to JsonPrimitive(it.id), "o" to JsonPrimitive(it.occurrence), "a" to JsonPrimitive(it.at)))
			}).toString())
			.apply()
	}

	fun reminder(id: String) = entries.value.firstOrNull { it.id == id }

	private fun upsert(reminder: Entry) = synchronized(lock) {
		val list = entries.value
		entries.value = if (list.any { it.id == reminder.id }) list.map { if (it.id == reminder.id) reminder else it } else list + reminder
	}

	private fun seen(id: String, occurrence: Long) = key(id, occurrence) in acked || showing.value[id]?.occurrence == occurrence

	// ── the list from core ─────────────────────────────────────────────────
	/**
	 * A fresh `GET /api/reminders` (and `/active`, null when it failed): the
	 * alarms again; what fired meanwhile is shown, what no longer waits goes.
	 * Every change of the list comes through here (refresh, quick-add, level).
	 */
	fun listed(list: JsonElement?, active: JsonElement?) {
		if (!installed) return
		synchronized(lock) { entries.value = Entry.list(list) }
		if (active != null) active(active)
		reschedule()
	}

	/** `/active`: what was missed is shown, what is no longer there goes. */
	private fun active(data: JsonElement) {
		val fired = data["active"].list.mapNotNull { entry -> Entry.of(entry["reminder"])?.let { Triple(it, entry["occurrence"].long, entry["escalated"].bool) } }
		for ((reminder, occurrence, escalated) in fired) present(reminder, occurrence, escalated, fromServer = true)
		val pairs = fired.map { it.first.id to it.second }.toSet()
		val ids = fired.map { it.first.id }.toSet()
		val now = now()
		for (shown in showing.value.values) if (Dedupe.goneElsewhere(shown, pairs, ids, now)) {
			synchronized(lock) { acked[key(shown.id, shown.occurrence)] = System.currentTimeMillis() }
			hide(shown.id)
		}
		save()
	}

	// ── alarms ─────────────────────────────────────────────────────────────
	/** Sets the alarms for what comes next, shows what was missed. After every change, on boot, on a new time or time zone. */
	fun reschedule() {
		if (!installed) return
		val now = now()
		val missed = synchronized(lock) { Schedule.missed(planned.values.toList(), now, 6 * 3600, ::seen) }
		for (due in missed) reminder(due.id)?.let { if (it.open) present(it, due.occurrence, escalated = false, fromServer = false) }
		synchronized(lock) {
			val plan = Schedule.plan(entries.value, now, zone, ::seen)
			val ids = plan.map { it.id }.toSet()
			for (gone in planned.keys - ids) Notices.unsetAlarm(app, gone)
			planned.clear()
			for (due in plan) {
				planned[due.id] = due
				runCatching { Notices.setAlarm(app, due, reminder(due.id)?.level ?: "normal") }
			}
		}
		save()
	}

	/** The phone's own alarm went off. */
	fun alarm(id: String, occurrence: Long) {
		val reminder = reminder(id)
		synchronized(lock) { planned.remove(id) }
		if (reminder != null && reminder.open && (reminder.snoozedUntil ?: 0) <= now() + 5) present(reminder, occurrence, escalated = false, fromServer = false)
		reschedule()
		scope.launch { sync() }
	}

	/** The phone's escalation of an important one went off. */
	fun escalate(id: String, occurrence: Long) {
		val shown = showing.value[id] ?: return
		if (shown.occurrence != occurrence || shown.escalated) return
		reminder(id)?.let { present(it, occurrence, escalated = true, fromServer = false) }
	}

	// ── showing ────────────────────────────────────────────────────────────
	/** A fire of [reminder] (the phone's alarm, a core event, `/active`): shown once per occurrence, at its level. */
	fun present(reminder: Entry, occurrence: Long, escalated: Boolean, fromServer: Boolean) {
		val now = now()
		val shownNow: Dedupe.Shown
		val alert: Boolean
		synchronized(lock) {
			snoozes[reminder.id]?.let { until -> if (now < until - 5) return else snoozes.remove(reminder.id) }
			val current = showing.value[reminder.id]
			val wasAcked = key(reminder.id, occurrence) in acked
			when (Dedupe.decide(current, wasAcked, occurrence, escalated, now)) {
				Dedupe.Action.Ignore -> {
					// acknowledged here before core had fired it: once more, now that it has
					if (wasAcked && fromServer) reack(reminder.id, occurrence)
					return
				}
				Dedupe.Action.Adopt -> {
					// the same fire seen twice: core's occurrence is the one to acknowledge
					if (!fromServer || current!!.occurrence == occurrence) return
					shownNow = current.copy(occurrence = occurrence)
					alert = false
				}
				Dedupe.Action.Escalate -> {
					shownNow = Dedupe.Shown(reminder.id, occurrence, "fullscreen", true, current?.at ?: now)
					alert = true
				}
				Dedupe.Action.Show -> {
					shownNow = Dedupe.Shown(reminder.id, occurrence, Dedupe.level(reminder.level, escalated), escalated, now)
					alert = true
				}
			}
			showing.value = showing.value + (reminder.id to shownNow)
		}
		Notices.show(app, reminder, shownNow, alert)
		if (alert && !shownNow.escalated) Dedupe.escalateAt(reminder.level, reminder.escalateMin, occurrence, now)?.let { Notices.setEscalation(app, reminder.id, occurrence, it) }
		save()
		ShowingWork.start(app)
	}

	private fun reack(id: String, occurrence: Long) {
		val path = "/api/reminders/$id/ack"
		val waiting = synchronized(lock) { outbox().any { it["p"].str == path && it["b"]["occurrence"].long == occurrence } }
		if (!waiting) queue("POST", path, JsonObject(mapOf("occurrence" to JsonPrimitive(occurrence))))
	}

	private fun hide(id: String) {
		synchronized(lock) { showing.value = showing.value - id }
		Notices.cancel(app, id)
		Notices.unsetEscalation(app, id)
	}

	/** Another one that wants the whole screen, after one was closed there. */
	fun nextFullscreen(): Dedupe.Shown? = showing.value.values.filter { it.level == "fullscreen" }.minByOrNull { it.at }

	// ── Done, Snooze ───────────────────────────────────────────────────────
	/** Done: here at once, to core now or when it is back. [occurrence] null: whatever waits (the app's list). */
	fun ack(id: String, occurrence: Long?) {
		if (!installed) return
		val shown = showing.value[id]
		val occ = occurrence ?: shown?.occurrence
		val reminder = reminder(id)
		synchronized(lock) {
			if (occ != null) acked[key(id, occ)] = System.currentTimeMillis()
			else reminder?.pending?.forEach { acked[key(id, it)] = System.currentTimeMillis() }
		}
		hide(id)
		if (reminder != null) {
			val left = if (occ == null) emptyList() else reminder.pending - occ
			val oneOff = reminder.repeat == null && reminder.trigger == "time"
			upsert(reminder.copy(pending = left, snoozedUntil = null, state = if (oneOff && left.isEmpty()) "done" else reminder.state))
		}
		// an occurrence core does not know (a trigger the phone saw while offline) acknowledges all that is pending
		val known = occ != null && (reminder == null || reminder.trigger == "time" || occ in reminder.pending)
		queue("POST", "/api/reminders/$id/ack", if (known) JsonObject(mapOf("occurrence" to JsonPrimitive(occ))) else JsonObject(emptyMap()))
		reschedule()
	}

	fun until(snooze: Snooze, now: Long = now()): Long? = when (snooze) {
		Snooze.Minutes5 -> now + 300
		Snooze.Hour -> now + 3600
		Snooze.Tomorrow -> Schedule.tomorrow(now, zone)
		Snooze.Pc -> null
	}

	fun snooze(id: String, snooze: Snooze) = snoozeUntil(id, until(snooze))

	/** Later, until [until] (epoch s); null: at the PC (`{pc: true}`, the next unlock there). */
	fun snoozeUntil(id: String, until: Long?) {
		if (!installed) return
		synchronized(lock) { snoozes[id] = until ?: (now() + 120) }
		hide(id)
		reminder(id)?.let { upsert(if (until != null) it.copy(snoozedUntil = until) else it.copy(snoozedUntil = null, trigger = "unlock")) }
		queue("POST", "/api/reminders/$id/snooze", if (until != null) JsonObject(mapOf("until" to JsonPrimitive(until))) else JsonObject(mapOf("pc" to JsonPrimitive(true))))
		reschedule()
	}

	// ── what waits for core ────────────────────────────────────────────────
	private fun outbox(): List<JsonElement> = parseJson(store.getString("outbox", "[]") ?: "[]").list

	private fun queue(method: String, path: String, body: JsonObject) {
		synchronized(lock) {
			val list = outbox() + JsonObject(mapOf("m" to JsonPrimitive(method), "p" to JsonPrimitive(path), "b" to body))
			store.edit().putString("outbox", JsonArray(list).toString()).commit()
			queued.value = list.size
		}
		scope.launch { flush() }
	}

	/** A call that waits for core like Done and Snooze (the quick sheet's Undo). */
	fun queueCall(method: String, path: String) {
		if (installed) queue(method, path, JsonObject(emptyMap()))
	}

	/** The quick sheet's line while core is not reachable (Repo.sendQuick when it is back); its key for Undo. */
	fun queueQuick(body: JsonObject): String {
		val key = "quick:" + System.nanoTime()
		queue(QUICK, key, body)
		return key
	}

	/** Undo of a line that has not left yet; false when it has. */
	fun unqueue(key: String): Boolean = synchronized(lock) {
		val list = outbox()
		val rest = list.filterNot { it["m"].str == QUICK && it["p"].str == key }
		if (rest.size == list.size) return@synchronized false
		store.edit().putString("outbox", JsonArray(rest).toString()).commit()
		queued.value = rest.size
		true
	}

	private const val QUICK = "QUICK"

	/** core, once the base app said where it is (up to 8 s) */
	private suspend fun call(method: String, path: String, body: JsonElement? = null): JsonElement {
		val core = app.core
		if (core.where.value.base == null) withTimeoutOrNull(8000) { core.where.first { it.base != null } }
		return core.api.call(method, path, body)
	}

	/** Sends what waits, in order; stops at the first that cannot get through and lets WorkManager try again. */
	suspend fun flush(): Boolean {
		if (!installed) return true
		return flushing.withLock {
			while (true) {
				val first = synchronized(lock) { outbox().firstOrNull() } ?: break
				val drop = try {
					if (first["m"].str == QUICK) app.repo.sendQuick(first["b"] ?: JsonObject(emptyMap()))
					else call(first["m"].str, first["p"].str, first["b"] as? JsonObject)
					true
				} catch (error: ApiError) {
					// refused for good (gone, done, invalid) or worth another try
					error.status in 400..499 && error.status !in listOf(401, 408, 429)
				} catch (error: kotlinx.coroutines.CancellationException) {
					throw error
				} catch (error: Exception) {
					false
				}
				if (!drop) {
					retryLater()
					return@withLock false
				}
				synchronized(lock) {
					val rest = outbox().drop(1)
					store.edit().putString("outbox", JsonArray(rest).toString()).commit()
					queued.value = rest.size
				}
			}
			true
		}
	}

	private fun retryLater() {
		val work = OneTimeWorkRequestBuilder<FlushWork>()
			.setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
			.setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS).build()
		WorkManager.getInstance(app).enqueueUniqueWork("alarms-outbox", ExistingWorkPolicy.KEEP, work)
	}

	/** The list and what is active, from core (Repo.refreshReminders comes back through [listed]). */
	suspend fun sync(): Boolean = runCatching { app.repo.refreshReminders() }.isSuccess

	class FlushWork(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
		override suspend fun doWork(): Result = if (flush()) Result.success().also { sync() } else Result.retry()
	}

	/** While something is shown: `/active` every few minutes, so a Done on the PC takes it away here too. */
	class ShowingWork(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
		override suspend fun doWork(): Result {
			withTimeoutOrNull(60_000) { sync() }
			if (showing.value.isNotEmpty()) enqueue(applicationContext, ExistingWorkPolicy.APPEND_OR_REPLACE)
			return Result.success()
		}

		companion object {
			private fun enqueue(context: Context, policy: ExistingWorkPolicy) {
				val work = OneTimeWorkRequestBuilder<ShowingWork>()
					.setInitialDelay(4, TimeUnit.MINUTES)
					.setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
				WorkManager.getInstance(context).enqueueUniqueWork("alarms-showing", policy, work)
			}

			fun start(context: Context) = enqueue(context, ExistingWorkPolicy.KEEP)
		}
	}

	// ── core's events (while the app is in front) ──────────────────────────
	fun event(data: JsonElement) {
		if (!installed) return
		when (data["type"].str) {
			"reminder" -> Entry.of(data["reminder"])?.let { reminder ->
				upsert(reminder)
				present(reminder, data["occurrence"].long, data["escalated"].bool, fromServer = true)
			}
			"reminder_ack" -> {
				val id = data["id"].str
				val occurrence = data["occurrence"].takeUnless { it.isNull }?.long
				val shown = showing.value[id]
				if (shown != null && (occurrence == null || occurrence == shown.occurrence)) {
					synchronized(lock) { acked[key(id, shown.occurrence)] = System.currentTimeMillis() }
					hide(id)
					save()
				}
			}
			"reminder_snooze" -> {
				val id = data["id"].str
				val until = data["until"].takeUnless { it.isNull }?.long
				synchronized(lock) { snoozes[id] = until ?: (now() + 120) }
				hide(id)
				save()
			}
		}
	}

	// ── arriving home, leaving it ──────────────────────────────────────────
	private var check: Job? = null

	private fun watchNetworks() {
		val connectivity = app.getSystemService(ConnectivityManager::class.java)
		val request = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build()
		// while the process lives: every change, also a network that goes
		runCatching {
			connectivity.registerNetworkCallback(request, object : ConnectivityManager.NetworkCallback() {
				override fun onAvailable(network: Network) = later()
				override fun onLost(network: Network) = later()
				override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) = later()
			})
		}
		// when it does not: a network that comes wakes the receiver
		runCatching { connectivity.registerNetworkCallback(request, Notices.networkPending(app)) }
		later()
	}

	private fun later() {
		check?.cancel()
		check = scope.launch { networks(settle = 8_000) }
	}

	/** Home or not, after [settle] ms (a switch comes as several callbacks, and Wi-Fi takes a moment); a change fires the place reminders. */
	suspend fun networks(settle: Long = 0) {
		if (!installed) return
		if (settle > 0) delay(settle)
		val home = atHome()
		val trigger = synchronized(lock) {
			val before = if (store.contains("home")) store.getBoolean("home", false) else null
			store.edit().putBoolean("home", home).apply()
			Home.trigger(before, home)
		}
		if (trigger != null) triggered(trigger)
		else if (queued.value > 0) flush()
	}

	@Suppress("DEPRECATION")
	private fun atHome(): Boolean {
		val connectivity = app.getSystemService(ConnectivityManager::class.java)
		val gateways = connectivity.allNetworks.flatMap { network ->
			val capabilities = connectivity.getNetworkCapabilities(network) ?: return@flatMap emptyList()
			if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) return@flatMap emptyList()
			val properties = connectivity.getLinkProperties(network) ?: return@flatMap emptyList()
			properties.routes.filter { it.isDefaultRoute }.mapNotNull { it.gateway?.hostAddress }
		}
		return Home.at(Home.prefix(Addresses.HOME), gateways)
	}

	/** A trigger the phone saw: shown here at once (armed ones: `at` passed), and told to core, which fires it for every device. */
	fun triggered(trigger: String) {
		val now = now()
		for (reminder in entries.value) {
			if (!reminder.open || reminder.trigger != trigger) continue
			if ((reminder.snoozedUntil ?: 0) > now || (reminder.at ?: 0) > now) continue
			present(reminder, now, escalated = false, fromServer = false)
		}
		queue("POST", "/api/reminders/trigger", JsonObject(mapOf("trigger" to JsonPrimitive(trigger))))
	}
}
