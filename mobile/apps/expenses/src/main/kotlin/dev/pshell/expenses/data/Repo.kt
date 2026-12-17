package dev.pshell.expenses.data

import dev.pshell.lib.ui.tr
import android.content.Context
import android.content.SharedPreferences
import dev.pshell.lib.core.ApiError
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.io.File
import java.net.URLEncoder

/**
 * Everything the screens and widgets show: core's `GET /api/expenses`
 * (through the base app's CoreConnection), kept in a file for a cold start
 * and the widgets, fresh by core's `expenses` events while the app is in
 * front. Every change goes to core and the overview is fetched again.
 */
class Repo(private val context: Context, val core: CoreConnection) {
	val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
	val prefs: SharedPreferences = context.getSharedPreferences("expenses", Context.MODE_PRIVATE)
	private val file = File(context.filesDir, "cache/overview.json")

	val overview = MutableStateFlow(read()?.let { Overview.of(it).copy(loaded = false) } ?: Overview.Empty)
	val message = MutableStateFlow<String?>(null)
	val live = MutableStateFlow(false)
	val loading = MutableStateFlow(false)

	/** Kitchen's receipts (read from the household's `kitchen` collection) */
	val receipts = MutableStateFlow(runCatching { Receipt.list(readFile("receipts")) }.getOrDefault(emptyList()))

	/** what was debited this week before today (`/api/expenses/due`) */
	val debits = MutableStateFlow<List<Due>>(emptyList())

	/** the level of the reminders' source `expenses` (quiet: no notifications) */
	val level = MutableStateFlow(prefs.getString("level", "normal") ?: "normal")

	private fun readFile(name: String): JsonElement? =
		runCatching { File(context.filesDir, "cache/$name.json").takeIf { it.exists() }?.readText()?.let(::parseJson) }.getOrNull()?.takeUnless { it is JsonNull }

	private fun writeFile(name: String, json: JsonElement) {
		runCatching {
			val target = File(context.filesDir, "cache/$name.json")
			target.parentFile?.mkdirs()
			val temp = File(target.parentFile, target.name + ".tmp")
			temp.writeText(json.toString())
			temp.renameTo(target)
		}
	}

	private fun read(): JsonElement? = runCatching { file.takeIf { it.exists() }?.readText()?.let(::parseJson) }.getOrNull()?.takeUnless { it is JsonNull }

	private fun write(json: JsonElement) {
		runCatching {
			file.parentFile?.mkdirs()
			val temp = File(file.parentFile, file.name + ".tmp")
			temp.writeText(json.toString())
			temp.renameTo(file)
		}
	}

	// ── core ───────────────────────────────────────────────────────────────
	/** core, once the base app said where it is (up to 8 s) */
	private suspend fun call(method: String, path: String, body: JsonElement? = null): JsonElement {
		if (core.where.value.base == null) withTimeoutOrNull(8000) { core.where.first { it.base != null } }
		return core.api.call(method, path, body)
	}

	/** an action: its error said once in the snackbar; null on error */
	suspend fun <T> act(block: suspend () -> T): T? = try {
		block()
	} catch (error: ApiError) {
		say(when (error.status) {
			0 -> tr("Server not reachable")
			401 -> tr("Sign in to netcore")
			else -> error.message ?: tr("Failed")
		})
		null
	}

	fun say(text: String) {
		message.value = text
	}

	private val lock = Mutex()

	/** the overview again; false when core did not answer */
	suspend fun refresh(): Boolean = lock.withLock {
		loading.value = true
		try {
			val answer = call("GET", "/api/expenses")
			write(answer)
			overview.value = Overview.of(answer)
			runCatching { call("GET", "/api/reminders/levels")["levels"]["expenses"].str }.getOrNull()?.takeIf { it.isNotEmpty() }?.let {
				level.value = it
				prefs.edit().putString("level", it).apply()
			}
			true
		} catch (error: ApiError) {
			if (error.status != 0 && error.status != 401 && overview.value.loaded) say(error.message ?: tr("Failed"))
			false
		} finally {
			loading.value = false
		}
	}

	fun refreshSoon() = scope.launch { refresh() }

	/** this week's debits before today; empty on a Monday */
	suspend fun refreshDebits() {
		val today = java.time.LocalDate.now()
		val monday = today.with(java.time.temporal.TemporalAdjusters.previousOrSame(java.time.DayOfWeek.MONDAY))
		if (!monday.isBefore(today)) {
			debits.value = emptyList()
			return
		}
		runCatching { call("GET", "/api/expenses/due?from=$monday&to=${today.minusDays(1)}") }.getOrNull()?.let { json ->
			debits.value = json["due"].list.mapNotNull(Due::of).filter { it.date.isBefore(today) }.sortedByDescending { it.date }
		}
	}

	/** Kitchen's receipts: the `bon:` records of the household's kitchen collection */
	suspend fun refreshReceipts() {
		val records = HashMap<String, JsonObject>()
		var cursor = 0L
		var pages = 0
		try {
			while (pages < 40) {
				val page = call("GET", "/api/sync/kitchen?since=$cursor&limit=500&scope=household")
				Receipt.merge(records, page)
				cursor = page["cursor"].long.takeIf { it > 0 } ?: cursor
				pages += 1
				if (!page["more"].bool) break
			}
		} catch (error: ApiError) {
			return
		}
		val list = Receipt.fromSync(records)
		receipts.value = list
		writeFile("receipts", Receipt.save(list))
	}

	// ── groups ─────────────────────────────────────────────────────────────
	/** a new group; its id */
	suspend fun addGroup(name: String, icon: String, color: String): String? = act {
		val id = call("POST", "/api/expenses/groups", jsonOf("name" to name, "icon" to icon, "color" to color))["group"]["id"].str
		refresh()
		id
	}

	suspend fun changeGroup(id: String, name: String, icon: String, color: String): Boolean = done {
		call("PATCH", "/api/expenses/groups/${enc(id)}", jsonOf("name" to name, "icon" to icon, "color" to color))
	}

	suspend fun deleteGroup(id: String): Boolean = done { call("DELETE", "/api/expenses/groups/${enc(id)}") }

	suspend fun leaveGroup(id: String): Boolean = done { call("POST", "/api/expenses/groups/${enc(id)}/leave") }

	/** who sees the group ({user: read|write}) and who carries what ({user: %}) */
	suspend fun share(id: String, members: Map<String, String>, split: Map<String, Double>): Boolean = done {
		call("PUT", "/api/expenses/groups/${enc(id)}/members", jsonOf("members" to members, "split" to split.filterValues { it > 0 }))
	}

	/** the level of the reminders' source `expenses` (quiet, normal, important) */
	suspend fun setLevel(value: String): Boolean = act {
		call("PUT", "/api/reminders/levels", jsonOf("expenses" to value))
		level.value = value
		prefs.edit().putString("level", value).apply()
		true
	} ?: false

	suspend fun setIncome(amount: Double?): Boolean = done { call("PUT", "/api/expenses/income", jsonOf("amount" to amount)) }

	// ── entries ────────────────────────────────────────────────────────────
	/** a new entry; its id */
	suspend fun addItem(group: String, body: JsonObject): String? = act {
		val id = call("POST", "/api/expenses/groups/${enc(group)}/items", body)["item"]["id"].str
		refresh()
		id
	}

	suspend fun changeItem(group: String, item: String, body: JsonObject): Boolean = done {
		call("PATCH", "/api/expenses/groups/${enc(group)}/items/${enc(item)}", body)
	}

	suspend fun deleteItem(group: String, item: String): Boolean = done { call("DELETE", "/api/expenses/groups/${enc(group)}/items/${enc(item)}") }

	/** paused from today on, or going again */
	suspend fun pause(group: String, item: Item): Boolean = changeItem(group, item.id, jsonOf("paused" to (item.paused == null)))

	private suspend fun done(block: suspend () -> Unit): Boolean = act {
		block()
		refresh()
		true
	} ?: false

	// ── core's events while the app is in front ────────────────────────────
	private var watcher: Job? = null
	private var socket: WebSocket? = null
	private var soon: Job? = null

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
		when (parseJson(text)["type"].str) {
			// a burst of changes (another phone, the portal) is fetched once
			"hello", "expenses" -> {
				soon?.cancel()
				soon = scope.launch {
					delay(300)
					refresh()
				}
			}
		}
	}

	companion object {
		fun enc(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
	}
}
