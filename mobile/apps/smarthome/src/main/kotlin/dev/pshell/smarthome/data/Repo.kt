package dev.pshell.smarthome.data

import android.content.Context
import android.content.SharedPreferences
import dev.pshell.lib.core.Addresses
import dev.pshell.lib.core.ApiError
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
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
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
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

/**
 * Everything the screens and widgets show, from core (through the base app's
 * CoreConnection): plugs, nodes, the provider, scenes, the strips'
 * states, notices; kept in files for the widgets and a cold start, kept fresh
 * by core's events while the app is in front. Strips are driven straight on
 * the LAN at home ([StripLink]), through core elsewhere.
 */
class Repo(private val context: Context, val core: CoreConnection) {
	val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
	val prefs: SharedPreferences = context.getSharedPreferences("smarthome", Context.MODE_PRIVATE)
	private val dir = File(context.filesDir, "cache").also { it.mkdirs() }

	/** the raw `GET /api/smarthome` (the events change parts of it) */
	private var raw: JsonObject = read("home") as? JsonObject ?: JsonObject(emptyMap())
	val home = MutableStateFlow(if (raw.isEmpty()) Home.Empty else Home.of(raw).copy(loaded = false))
	/** the printer as core keeps it (`printer` of `GET /api/smarthome`, event `printer`); null from an older core */
	val printerServer = MutableStateFlow(PrinterState.of(raw["printer"]))
	/** the spools and the running plan (`GET /api/smarthome/filament`, event `filament`); null from an older core */
	val filament = MutableStateFlow(FilamentState.of(read("filament")))
	val scenes = MutableStateFlow(Scenes.of(read("scenes")))
	val message = MutableStateFlow<String?>(null)
	val live = MutableStateFlow(false)
	val loading = MutableStateFlow(false)

	/** node id → the strip's raw state (merged with what was sent), and parsed */
	private val rawStates = HashMap<String, JsonObject>()
	val strips = MutableStateFlow<Map<String, StripState>>(emptyMap())
	val details = MutableStateFlow<Map<String, StripDetail>>(emptyMap())

	/** for the printer's camera: a stream that runs as long as it is watched */
	val cameraHttp by lazy { core.api.http.newBuilder().readTimeout(30, java.util.concurrent.TimeUnit.SECONDS).callTimeout(0, java.util.concurrent.TimeUnit.SECONDS).build() }

	/** every event of core as it came (the washer and vacuum pages follow theirs) */
	val events = MutableSharedFlow<JsonObject>(extraBufferCapacity = 64)

	val series = Records(File(dir, "streams.json"), core.api, "streams")
	val games = Records(File(dir, "games.json"), core.api, "games")

	init {
		(read("strips") as? JsonObject)?.forEach { (id, state) -> (state as? JsonObject)?.let { rawStates[id] = it } }
		publishStrips()
	}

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
	/** The strips' LAN is reachable: at home, and through the VPN too (it routes the home LAN). */
	val atHome: Boolean
		get() = core.where.value.let { Addresses.where(it.base, it.vpn) }.let { it == Addresses.Where.Home || it == Addresses.Where.Vpn }

	suspend fun call(method: String, path: String, body: JsonElement? = null): JsonElement = core.api.call(method, path, body)

	/** a call whose error is said once in the snackbar; null on error */
	suspend fun <T> act(block: suspend () -> T): T? = try {
		block()
	} catch (error: ApiError) {
		say(if (error.status == 0) "Server not reachable" else error.message ?: "Failed")
		null
	} catch (error: LinkError) {
		say(error.message?.ifEmpty { null } ?: "PC not reachable")
		null
	}

	fun say(text: String) {
		message.value = text
	}

	fun launch(block: suspend () -> Unit) = scope.launch { block() }

	suspend fun refresh() {
		loading.value = true
		try {
			val answer = call("GET", "/api/smarthome") as? JsonObject ?: return
			setRaw(answer)
			call("GET", "/api/smarthome/scenes").let { setScenes(it) }
			refreshFilament()
		} catch (_: ApiError) {
		} finally {
			loading.value = false
		}
	}

	fun refreshSoon() = scope.launch { refresh() }

	private fun setRaw(next: JsonObject) {
		raw = next
		home.value = Home.of(raw)
		printerServer.value = PrinterState.of(raw["printer"])
		write("home", raw)
		// the strips' states as core knows them, unless the strip spoke itself a moment ago
		for (node in home.value.strips) {
			val state = node.view ?: continue
			if (node.id !in rawStates) {
				// the view has on/bri/col only; the full state comes with the strip's event or detail
				val bits = LinkedHashMap<String, JsonElement>()
				state["on"]?.let { bits["on"] = it }
				state["bri"]?.let { bits["bri"] = it }
				bits["seg"] = kotlinx.serialization.json.JsonArray(listOf(JsonObject(mapOf("id" to JsonPrimitive(0), "col" to (state["col"] ?: JsonNull), "fx" to (state["fx_id"] ?: JsonPrimitive(0)), "pal" to (state["pal"] ?: JsonPrimitive(0))))))
				if (bits["on"] != null) rawStates[node.id] = JsonObject(bits)
			}
		}
		publishStrips()
	}

	fun setFilament(json: JsonObject) {
		filament.value = FilamentState.of(json) ?: return
		write("filament", json)
	}

	private fun setScenes(json: JsonElement) {
		scenes.value = Scenes.of(json)
		write("scenes", json)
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
		events.tryEmit(event)
		when (event["type"].str) {
			"hello" -> refreshSoon()
			"smarthome" -> {
				val next = LinkedHashMap<String, JsonElement>(raw)
				for (key in listOf("devices", "nodes", "ha", "provider")) event[key]?.let { next[key] = it }
				setRaw(JsonObject(next))
			}
			"wled" -> {
				val id = event["node"].str
				val state = event["state"] as? JsonObject ?: return
				// what core saw is the truth unless this phone is dragging it right now
				if (System.currentTimeMillis() - (sentAt[id] ?: 0) > QUIET) setStripRaw(id, state)
			}
			"scenes" -> setScenes(event)
			"printer" -> {
				val state = JsonObject(event - "type" - "at")
				raw = JsonObject(raw + ("printer" to state))
				printerServer.value = PrinterState.of(state)
				write("home", raw)
			}
			"filament" -> setFilament(JsonObject(event - "type" - "at"))
			"smarthome_notice" -> notices.tryEmit(Notice.of(event["notice"]))
		}
	}

	/** notices that came while the app listened */
	val notices = MutableSharedFlow<Notice>(extraBufferCapacity = 16)

	// ── strips ─────────────────────────────────────────────────────────────
	private val links = HashMap<String, StripLink>()
	private val viaCore = HashMap<String, Throttle<JsonObject>>()
	private val sentAt = HashMap<String, Long>()
	private val lanHttp by lazy { StripLink.client() }

	private fun setStripRaw(id: String, state: JsonObject) {
		rawStates[id] = state
		publishStrips()
	}

	private fun publishStrips() {
		strips.value = rawStates.mapNotNull { (id, state) -> StripState.of(state)?.let { id to it } }.toMap()
		write("strips", JsonObject(rawStates))
	}

	fun strip(id: String): StripState? = strips.value[id]

	/** A strip on screen: its own socket at home (closed again by [unwatch]). */
	fun watch(id: String) {
		if (!atHome) return
		val node = home.value.node(id) ?: return
		if (node.host.isEmpty()) return
		val link = links[id]?.takeIf { !it.closed && it.host == node.host } ?: StripLink(node.host, lanHttp, scope) { state ->
			scope.launch { if (System.currentTimeMillis() - (sentAt[id] ?: 0) > QUIET) setStripRaw(id, state) }
		}.also { links[id] = it }
		link.onFail = { change -> scope.launch { throughCore(id).offer(change) } }
		link.connect()
	}

	fun unwatch(id: String) {
		links.remove(id)?.close()
	}

	fun unwatchAll() {
		links.values.forEach { it.close() }
		links.clear()
	}

	private fun throughCore(id: String) = viaCore.getOrPut(id) {
		Throttle(scope, CORE_INTERVAL, ::mergeState) { change ->
			act { call("POST", "/api/smarthome/nodes/${enc(id)}/wled/state", change) }?.let { answer ->
				(answer["state"] as? JsonObject)?.takeIf { it["on"] != null }?.let { if (System.currentTimeMillis() - (sentAt[id] ?: 0) > QUIET) setStripRaw(id, it) }
			}
		}
	}

	/**
	 * A change to a strip (WLED state JSON): shown at once, sent on the LAN at
	 * home (throttled, newest wins), through core when away or when the strip
	 * does not answer here.
	 */
	fun setStrip(id: String, change: JsonObject) {
		sentAt[id] = System.currentTimeMillis()
		rawStates[id] = mergeState(rawStates[id] ?: JsonObject(emptyMap()), change)
		publishStrips()
		val link = links[id]
		if (atHome && link != null && !link.closed) {
			scope.launch {
				if (link.ready(if (link.closed) 0 else 800)) link.offer(change) else throughCore(id).offer(change)
			}
		} else {
			if (atHome) watch(id)
			throughCore(id).offer(change)
		}
	}

	fun toggleStrip(id: String) {
		val on = strip(id)?.on ?: home.value.node(id)?.view["on"].bool
		setStrip(id, jsonOf("on" to !on))
	}

	fun stripBrightness(id: String, fraction: Float) {
		val bri = (fraction * 255).toInt().coerceIn(1, 255)
		setStrip(id, jsonOf("on" to true, "bri" to bri))
	}

	/** the segment the strip page edits (the main one) */
	fun setSegment(id: String, seg: Map<String, Any?>) {
		val main = strip(id)?.mainseg ?: 0
		setStrip(id, jsonOf("on" to true, "seg" to listOf(mapOf("id" to main) + seg)))
	}

	suspend fun loadDetail(id: String): StripDetail? = act {
		val answer = call("GET", "/api/smarthome/nodes/${enc(id)}/wled")
		(answer["state"] as? JsonObject)?.takeIf { it["on"] != null }?.let { if (System.currentTimeMillis() - (sentAt[id] ?: 0) > QUIET) setStripRaw(id, it) }
		StripDetail.of(answer).also { details.value = details.value + (id to it) }
	}

	suspend fun setLinks(id: String, body: JsonObject) {
		act { call("PUT", "/api/smarthome/nodes/${enc(id)}/wled/links", body) }?.let { answer ->
			details.value[id]?.let { details.value = details.value + (id to it.copy(links = Links.of(answer["links"]))) }
		}
	}

	suspend fun stripConfig(id: String): JsonObject? = act { call("GET", "/api/smarthome/nodes/${enc(id)}/wled/config")["config"] as? JsonObject }

	suspend fun setStripConfig(id: String, change: JsonObject): Boolean = act { call("PATCH", "/api/smarthome/nodes/${enc(id)}/wled/config", change) } != null

	suspend fun stripAction(id: String, action: String): Boolean = act { call("POST", "/api/smarthome/nodes/${enc(id)}/wled/$action") } != null

	suspend fun savePreset(id: String, name: String) {
		act { call("POST", "/api/smarthome/nodes/${enc(id)}/wled/presets", jsonOf("save" to mapOf("name" to name))) }?.let { loadDetail(id) }
	}

	/** Sends a colour straight to the strip for the colour check (whole strip, no effect). */
	fun testColour(id: String, colour: Rgb) {
		val leds = details.value[id]?.leds ?: 300
		setStrip(id, jsonOf("on" to true, "bri" to 160, "seg" to listOf(mapOf("id" to 0, "start" to 0, "stop" to leds, "fx" to 0, "col" to listOf(colour, Rgb.Black, Rgb.Black)))))
	}

	// ── plugs ──────────────────────────────────────────────────────────────
	fun togglePlug(id: String) {
		val plug = home.value.plug(id) ?: return
		val on = plug.on != true
		patchPlug(id) { it.copy(on = on) }
		scope.launch {
			act { call("POST", "/api/smarthome/devices/${enc(id)}/power", jsonOf("on" to on)) } ?: patchPlug(id) { it.copy(on = !on) }
		}
	}

	private fun patchPlug(id: String, change: (Plug) -> Plug) {
		home.value = home.value.copy(plugs = home.value.plugs.map { if (it.id == id) change(it) else it })
	}

	suspend fun setSchedule(id: String, body: JsonObject) {
		act { call("PUT", "/api/smarthome/devices/${enc(id)}/schedule", body) }?.let { refresh() }
	}

	suspend fun calibrate(id: String, body: JsonObject): Boolean = act { call("POST", "/api/smarthome/devices/${enc(id)}/calibrate", body) }?.let { refresh(); true } ?: false

	suspend fun changePlug(id: String, body: JsonObject): Boolean = act { call("PATCH", "/api/smarthome/devices/${enc(id)}", body) }?.let { refresh(); true } ?: false

	suspend fun scan(): JsonElement? = act { call("POST", "/api/smarthome/scan", JsonObject(emptyMap())) }

	suspend fun addFound(found: JsonElement, name: String): Boolean = act {
		if (found["kind"].str == "wled") call("POST", "/api/smarthome/wled", jsonOf("host" to found["host"].str, "name" to name))
		else call("POST", "/api/smarthome/devices", jsonOf("host" to found["host"].str, "name" to name))
	}?.let { refresh(); true } ?: false

	suspend fun haDevices(): List<JsonElement> = act { call("GET", "/api/smarthome/ha/devices")["devices"].list }.orEmpty()

	/** a device onto a plug: an existing node moves, a device of Home Assistant becomes a node, or an own one by name */
	suspend fun hang(plug: String?, node: String? = null, haDevice: String? = null, name: String? = null, icon: String? = null): Boolean = act {
		when {
			node != null -> call("PATCH", "/api/smarthome/nodes/${enc(node)}", jsonOf("socket" to plug))
			haDevice != null -> call("POST", "/api/smarthome/nodes", jsonOf("device" to haDevice, "at" to listOf(0, 0), "socket" to plug))
			else -> call("POST", "/api/smarthome/nodes", jsonOf("name" to name, "icon" to (icon ?: "devices"), "at" to listOf(0, 0), "socket" to plug))
		}
	}?.let { refresh(); true } ?: false

	// ── scenes ─────────────────────────────────────────────────────────────
	suspend fun applyScene(id: String) {
		scenes.value = scenes.value.copy(active = setOf(id))
		act { call("POST", "/api/smarthome/scenes/${enc(id)}/apply") }
	}

	suspend fun saveScene(scene: Scene): Boolean = act {
		val answer = if (scene.id.isEmpty()) call("POST", "/api/smarthome/scenes", scene.json())
		else call("PUT", "/api/smarthome/scenes/${enc(scene.id)}", scene.json())
		answer
	}?.let { runCatching { setScenes(call("GET", "/api/smarthome/scenes")) }; true } ?: false

	suspend fun deleteScene(id: String): Boolean = act { call("DELETE", "/api/smarthome/scenes/${enc(id)}") }?.let {
		scenes.value = scenes.value.copy(scenes = scenes.value.scenes.filter { it.id != id })
		true
	} ?: false

	suspend fun capture(): List<SceneLight> = act { call("GET", "/api/smarthome/scenes/capture")["lights"].list.mapNotNull(SceneLight::of) }.orEmpty()

	/** Everything dark: strips and plugs stay as they are (the mockup's light-off button). */
	suspend fun allLightsOff() {
		for (node in home.value.strips) if (strip(node.id)?.on != false) setStrip(node.id, jsonOf("on" to false))
	}

	// ── the PCs ────────────────────────────────────────────────────────────
	/** the PCs that have OpenRGB on (either plugin brings the topic) */
	fun lightingPcs() = core.pcs.value.filter { it.linked && (it.on("hook-openrgb") || it.on("hook-openrgb-leds")) }

	fun lighting(pc: String): Flow<Lighting?> = core.topic(pc, "lighting").map(Lighting::of)

	suspend fun pcCall(pc: String, topic: String, action: String, args: JsonObject = JsonObject(emptyMap())): JsonElement? = act { core.call(pc, topic, action, args) }

	/** every device of a PC to one mode */
	suspend fun pcMode(pc: String, devices: List<RgbDevice>, mode: String) {
		for (device in devices) pcCall(pc, "lighting", "mode", jsonOf("id" to device.id, "mode" to mode))
	}

	fun printerPc() = core.pcs.value.firstOrNull { it.linked && it.on("printer") }

	// ── notices ────────────────────────────────────────────────────────────
	suspend fun fetchNotices(): List<Notice> {
		val since = prefs.getLong("notices-since", 0L).takeIf { it > 0 } ?: (System.currentTimeMillis() / 1000 - 3600)
		val list = runCatching { call("GET", "/api/smarthome/notices?since=$since")["notices"].list.map(Notice::of) }.getOrDefault(emptyList())
		list.maxOfOrNull { it.at }?.let { prefs.edit().putLong("notices-since", it.toLong() + 1).apply() }
		return list
	}

	// ── the libraries a scene picks from ───────────────────────────────────
	suspend fun pullLibraries() {
		runCatching { series.pull() }
		runCatching { games.pull() }
	}

	companion object {
		/** ms a strip's own reports are ignored after this phone sent something (they lag behind the finger) */
		const val QUIET = 1_500L
		const val CORE_INTERVAL = 80L

		fun enc(value: String): String = URLEncoder.encode(value, "UTF-8").replace("+", "%20")
	}
}
