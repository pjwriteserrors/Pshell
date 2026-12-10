package dev.pshell.remote.data

import android.content.Context
import dev.pshell.lib.core.ApiError
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.link.LinkError
import dev.pshell.lib.link.PcState
import dev.pshell.lib.stream.Power
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** One PC to pick: the base app's link to it and pcore's power look. */
data class Pc(val id: String, val name: String, val kind: String, val link: PcState?, val power: PowerPc?) {
	val linked get() = link?.linked == true
	val awake get() = linked || power?.online == true || power?.session == true

	/** wake, lock, restart: not on a PC granted with view only (its own link still steers) */
	val steer get() = linked || power?.access != "view"
	fun on(plugin: String) = link?.on(plugin) == true
}

/**
 * The app's state and its ways to the PC: the PC in front, the topics of it
 * (through the base app's link), pcore's power and canvas, the tiles kept on
 * the phone, and a message line for what failed.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class Remote(context: Context, val core: CoreConnection) {
	val prefs = context.getSharedPreferences("remote", Context.MODE_PRIVATE)
	val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

	val message = MutableStateFlow<String?>(null)

	/** pcore's power (`:lib:stream`): the looks, waking, commands, pairing */
	val powerClient = Power(core.api) { say(describe(it)) }
	val power: MutableStateFlow<List<PowerPc>> = powerClient.devices
	val canvas = MutableStateFlow<CanvasState?>(null)
	private val chosen = MutableStateFlow(prefs.getString("pc", "").orEmpty())

	/** the member's PCs: linked ones first, as the base app knows them, with pcore's power look */
	val pcs: StateFlow<List<Pc>> = combine(core.pcs, power) { links, looks ->
		val byId = links.associateBy { it.id }
		val ids = (links.map { it.id } + looks.map { it.id }).distinct()
		ids.map { id ->
			val link = byId[id]
			val look = looks.firstOrNull { it.id == id }
			Pc(id, link?.name ?: look?.name.orEmpty(), (link?.kind ?: look?.kind).orEmpty().ifEmpty { "pc" }, link, look)
		}.sortedByDescending { it.linked }
	}.stateIn(scope, SharingStarted.Eagerly, emptyList())

	/** the PC in front: the one picked, else the first linked */
	val pc: StateFlow<Pc?> = combine(pcs, chosen) { list, id -> list.firstOrNull { it.id == id } ?: list.firstOrNull() }
		.stateIn(scope, SharingStarted.Eagerly, null)

	val pcId: String get() = pc.value?.id.orEmpty()

	fun choose(id: String) {
		chosen.value = id
		prefs.edit().putString("pc", id).apply()
	}

	/** a topic of the PC in front, following it when another is picked */
	fun topic(name: String): Flow<JsonElement?> =
		pc.map { it?.id }.distinctUntilChanged().flatMapLatest { id -> if (id.isNullOrEmpty()) flowOf(null) else core.topic(id, name) }

	// ── the link ───────────────────────────────────────────────────────────
	suspend fun call(topic: String, action: String, args: JsonObject = JsonObject(emptyMap()), timeout: Int = 15): JsonElement? =
		core.call(pcId, topic, action, args, timeout)

	/** A call whose failure becomes the message line; true when it went through. */
	suspend fun attempt(topic: String, action: String, args: JsonObject = JsonObject(emptyMap())): Boolean = try {
		call(topic, action, args)
		true
	} catch (error: LinkError) {
		say(describe(error))
		false
	}

	fun run(topic: String, action: String, args: JsonObject = JsonObject(emptyMap())) {
		scope.launch { attempt(topic, action, args) }
	}

	/**
	 * Without waiting for the answer (keys, the laser): oneway through the base
	 * app, else an ordinary call – those one after another, so keys keep their
	 * order (a BackSpace must not overtake the text before it).
	 */
	fun fire(topic: String, action: String, args: JsonObject = JsonObject(emptyMap())) {
		if (!core.send(pcId, topic, action, args)) inOrder.trySend(Triple(topic, action, args))
	}

	private val inOrder = Channel<Triple<String, String, JsonObject>>(Channel.UNLIMITED).also { channel ->
		scope.launch { for ((topic, action, args) in channel) attempt(topic, action, args) }
	}

	fun say(text: String) {
		message.value = text
	}

	fun describe(error: Throwable): String = when {
		error is LinkError && error.code == "offline" -> "${pc.value?.name ?: "The PC"} is not connected"
		error is LinkError && error.code == "plugin-off" -> "Off on the PC"
		error is LinkError && error.code == "timeout" -> "The PC did not answer"
		error is ApiError && error.status == 0 -> "pcore is not reachable"
		else -> error.message ?: "Failed"
	}

	// ── pcore ──────────────────────────────────────────────────────────────
	suspend fun refreshPower() = powerClient.refresh()

	suspend fun powerApi(method: String, path: String, body: JsonElement? = null): JsonElement? = powerClient.call(method, path, body)

	/** Wakes a PC; [stream] asks it to sign in and start Sunshine once up. */
	suspend fun wake(id: String, stream: Boolean = false): Boolean = powerClient.wake(id, stream)

	/** shutdown, reboot, lock or sunshine, relayed by pcore to the PC's shell */
	suspend fun powerCommand(id: String, action: String): Boolean = powerClient.command(id, action)

	suspend fun refreshCanvas() {
		runCatching { core.api.call("GET", "/api/canvas") }.onSuccess { canvas.value = CanvasState.of(it) }
	}

	suspend fun canvasCommand(device: String, args: Map<String, JsonElement>): Boolean =
		powerApi("POST", "/api/canvas/$device/command", JsonObject(args)) != null

	// ── tiles ──────────────────────────────────────────────────────────────
	val hidden = MutableStateFlow(Tiles.decode(prefs.getString("hidden", null)).toSet())
	val widgetTiles = MutableStateFlow(prefs.getString("widget-tiles", null)?.let(Tiles::decode) ?: Tiles.WIDGET_DEFAULT)

	fun setHidden(ids: Set<String>) {
		hidden.value = ids
		prefs.edit().putString("hidden", Tiles.encode(ids.toList())).apply()
	}

	fun setWidgetTiles(ids: List<String>) {
		widgetTiles.value = ids.take(4)
		prefs.edit().putString("widget-tiles", Tiles.encode(ids.take(4))).apply()
	}

	/** what a tile does; tiles with a sheet of their own (brightness, a command with fields) are opened by the screen */
	suspend fun runTile(id: String, quick: Quick?, recording: Recording?, values: Map<String, String> = emptyMap()): JsonElement? {
		fun on(value: Boolean) = JsonObject(mapOf("on" to JsonPrimitive(value)))
		return when (id) {
			// not linked: pcore relays it to the PC's shell
			Tiles.LOCK.id -> {
				val linked = runCatching { call("session", "lock") }.isSuccess
				if (!linked && pcId.isNotEmpty()) powerCommand(pcId, "lock")
				null
			}
			Tiles.SCREENSHOT.id -> attempt("screenshot", "screen").let { null }
			Tiles.DND.id -> attempt("quick", "dnd", on(quick?.dnd != true)).let { null }
			Tiles.AWAKE.id -> attempt("quick", "keepAwake", on(quick?.keepAwake != true)).let { null }
			Tiles.BLUETOOTH.id -> attempt("quick", "bluetooth").let { null }
			Tiles.RECORD.id -> attempt("recording", if (recording?.active == true) "stop" else "start").let { null }
			Tiles.SLEEP.id -> attempt("session", "suspend").let { null }
			else -> if (id.startsWith("cmd:")) {
				val args = JsonObject(mapOf("id" to JsonPrimitive(id.removePrefix("cmd:")), "values" to JsonObject(values.mapValues { JsonPrimitive(it.value) })))
				try {
					call("commands", "run", args, 70)
				} catch (error: LinkError) {
					say(describe(error))
					null
				}
			} else null
		}
	}
}
