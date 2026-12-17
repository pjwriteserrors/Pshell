package dev.pshell.printer.data

import dev.pshell.lib.ui.tr
import android.content.Context
import android.content.SharedPreferences
import dev.pshell.lib.core.ApiError
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.isNull
import dev.pshell.lib.core.list
import dev.pshell.lib.core.num
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.link.LinkError
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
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
import java.net.URLEncoder

/** The printer's plug as Smart Home keeps it (switched only there). */
data class PrinterPlug(val id: String, val name: String, val online: Boolean, val on: Boolean?, val watts: Double?) {
	companion object {
		fun of(json: JsonElement?): PrinterPlug? = if (json.isNull || json["id"].str.isEmpty()) null else PrinterPlug(
			json["id"].str, json["name"].str.ifEmpty { json["host"].str }, json["online"].bool,
			json["on"].takeUnless { it.isNull }?.bool, json["reading"]["power"].num,
		)
	}
}

/** A notice of core (`smarthome_notice`); the printer's kinds are shown here. */
data class Notice(val id: String, val at: Double, val kind: String, val title: String, val text: String, val node: String) {
	companion object {
		val KINDS = setOf("print_done", "print_failed", "spool_swap_soon", "spool_swap", "filament_low")

		fun of(json: JsonElement?) = Notice(json["id"].str, json["at"].num ?: 0.0, json["kind"].str, json["title"].str, json["text"].str, json["node"].str)
	}
}

/**
 * The printer from core (through the base app's CoreConnection): its state,
 * the spools, the plug it hangs on; kept in files for the widget and a cold
 * start, kept fresh by core's events while the app is in front.
 */
class Repo(private val context: Context, val core: CoreConnection) {
	val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
	val prefs: SharedPreferences = context.getSharedPreferences("printer", Context.MODE_PRIVATE)
	private val dir = File(context.filesDir, "cache").also { it.mkdirs() }

	/** the printer as core keeps it (`GET /api/smarthome/printer`, event `printer`) */
	val printerServer = MutableStateFlow(PrinterState.of(read("printer")))
	/** the spools and the running plan (`GET /api/smarthome/filament`, event `filament`) */
	val filament = MutableStateFlow(FilamentState.of(read("filament")))
	/** the plugs of `GET /api/smarthome` (only to show the printer's) */
	private val plugs = MutableStateFlow<List<PrinterPlug>>(read("plugs").list.mapNotNull(PrinterPlug::of))
	/** Smart Home's power price in ct/kWh (`provider.price`), the one Filament counts with */
	val price = MutableStateFlow(prefs.getFloat("price", -1f).takeIf { it >= 0 }?.toDouble())
	val message = MutableStateFlow<String?>(null)
	val live = MutableStateFlow(false)

	/** for the camera: a stream that runs as long as it is watched */
	val cameraHttp by lazy { core.api.http.newBuilder().readTimeout(30, java.util.concurrent.TimeUnit.SECONDS).callTimeout(0, java.util.concurrent.TimeUnit.SECONDS).build() }

	/** the plug the printer hangs on (Filament's setting), null when none is set or known */
	fun plug(list: List<PrinterPlug> = plugs.value, settings: FilamentSettings? = filament.value?.settings): PrinterPlug? =
		settings?.plug?.takeIf { it.isNotEmpty() }?.let { id -> list.firstOrNull { it.id == id } }

	val plugFlow get() = plugs

	// ── files ──────────────────────────────────────────────────────────────
	private fun read(name: String): JsonElement? = runCatching { File(dir, "$name.json").takeIf { it.exists() }?.readText()?.let(::parseJson) }.getOrNull()?.takeUnless { it is JsonNull }

	private fun write(name: String, json: JsonElement) {
		runCatching {
			val temp = File(dir, "$name.json.tmp")
			temp.writeText(json.toString())
			temp.renameTo(File(dir, "$name.json"))
		}
	}

	// ── core ───────────────────────────────────────────────────────────────
	suspend fun call(method: String, path: String, body: JsonElement? = null): JsonElement = core.api.call(method, path, body)

	/** a call whose error is said once in the snackbar; null on error */
	suspend fun <T> act(block: suspend () -> T): T? = try {
		block()
	} catch (error: ApiError) {
		say(if (error.status == 0) tr("Server not reachable") else error.message ?: tr("Failed"))
		null
	} catch (error: LinkError) {
		say(error.message?.ifEmpty { null } ?: tr("PC not reachable"))
		null
	}

	fun say(text: String) {
		message.value = text
	}

	fun launch(block: suspend () -> Unit) = scope.launch { block() }

	suspend fun refresh() {
		try {
			val home = call("GET", "/api/smarthome") as? JsonObject
			if (home != null) {
				setPrinter(home["printer"])
				setPlugs(home["devices"])
				home["provider"]["price"].num?.let { price.value = it; prefs.edit().putFloat("price", it.toFloat()).apply() }
			}
		} catch (_: ApiError) {
		}
		refreshFilament()
		syncPrice()
	}

	/** Filament counts the printer's power with Smart Home's price: set it there when they differ */
	private suspend fun syncPrice() {
		val ct = price.value ?: return
		val f = filament.value ?: return
		if (kotlin.math.abs(f.settings.kwh * 100 - ct) > 0.05) runCatching { setFilamentSettings("kwh" to ct / 100) }
	}

	fun refreshSoon() = scope.launch { refresh() }

	private fun setPrinter(json: JsonElement?) {
		val state = json as? JsonObject ?: return
		printerServer.value = PrinterState.of(state)
		write("printer", state)
	}

	private fun setPlugs(json: JsonElement?) {
		val list = json as? kotlinx.serialization.json.JsonArray ?: return
		plugs.value = list.mapNotNull(PrinterPlug::of)
		write("plugs", list)
	}

	fun setFilament(json: JsonObject) {
		filament.value = FilamentState.of(json) ?: return
		write("filament", json)
	}

	// ── core's events ──────────────────────────────────────────────────────
	private var watcher: Job? = null
	private var socket: WebSocket? = null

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
							val event = parseJson(text) as? JsonObject ?: return
							scope.launch { onEvent(event) }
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

	private fun onEvent(event: JsonObject) {
		when (event["type"].str) {
			"hello" -> refreshSoon()
			"smarthome" -> event["devices"]?.let(::setPlugs)
			"printer" -> setPrinter(JsonObject(event - "type" - "at"))
			"filament" -> setFilament(JsonObject(event - "type" - "at"))
			"smarthome_notice" -> Notice.of(event["notice"]).takeIf { it.kind in Notice.KINDS }?.let { notices.tryEmit(it) }
		}
	}

	/** the printer's notices that came while the app listened */
	val notices = MutableSharedFlow<Notice>(extraBufferCapacity = 16)

	// ── the PC with the jobs ───────────────────────────────────────────────
	suspend fun pcCall(pc: String, topic: String, action: String, args: JsonObject = JsonObject(emptyMap())): JsonElement? = act { core.call(pc, topic, action, args) }

	fun printerPc() = core.pcs.value.firstOrNull { it.linked && it.on("printer") }

	// ── notices ────────────────────────────────────────────────────────────
	suspend fun fetchNotices(): List<Notice> {
		val since = prefs.getLong("notices-since", 0L).takeIf { it > 0 } ?: (System.currentTimeMillis() / 1000 - 3600)
		val list = runCatching { call("GET", "/api/smarthome/notices?since=$since")["notices"].list.map(Notice::of) }.getOrDefault(emptyList())
		list.maxOfOrNull { it.at }?.let { prefs.edit().putLong("notices-since", it.toLong() + 1).apply() }
		return list.filter { it.kind in Notice.KINDS }
	}

	companion object {
		fun enc(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
	}
}

fun jsonOf(vararg pairs: Pair<String, Any?>): JsonObject = JsonObject(pairs.associate { (key, value) -> key to json(value) })

fun json(value: Any?): JsonElement = when (value) {
	null -> JsonNull
	is JsonElement -> value
	is Boolean -> JsonPrimitive(value)
	is Number -> JsonPrimitive(value)
	is String -> JsonPrimitive(value)
	is Rgb -> value.json()
	is Map<*, *> -> JsonObject(value.entries.associate { it.key.toString() to json(it.value) })
	is Iterable<*> -> kotlinx.serialization.json.JsonArray(value.map(::json))
	else -> JsonPrimitive(value.toString())
}
