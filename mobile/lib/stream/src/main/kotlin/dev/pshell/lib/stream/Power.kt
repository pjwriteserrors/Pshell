package dev.pshell.lib.stream

import dev.pshell.lib.core.ApiError
import dev.pshell.lib.core.DeviceApi
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** a PC as pcore's remote power sees it (`GET /api/power`, docs/core.md "Remote power") */
data class PowerPc(
	val id: String, val name: String, val kind: String, val ip: String, val online: Boolean, val session: Boolean,
	val stream: Boolean, val host: String, val waking: Boolean, val mac: String,
	/** own | control | view (a PC another member granted) */
	val access: String = "own",
	/** the games that run there, as its shell reports them */
	val games: List<String> = emptyList(),
	/** the last game a start through pcore failed for there, why, and when (seconds) */
	val gameError: GameError? = null,
) {
	data class GameError(val id: String, val error: String, val at: Double)

	companion object {
		fun list(json: JsonElement?): List<PowerPc> = json["devices"].list.map {
			PowerPc(it["id"].str, it["name"].str, it["kind"].str, it["ip"].str, it["online"].bool, it["session"].bool,
				it["stream"].bool, it["host"].str, it["waking"].bool, it["mac"].str, it["access"].str.ifEmpty { "own" },
				it["games"].list.map { game -> game.str }.filter { game -> game.isNotEmpty() },
				it["game_error"].takeIf { error -> error["id"].str.isNotEmpty() }?.let { error -> GameError(error["id"].str, error["error"].str, error["at"].num ?: 0.0) })
		}
	}
}

/**
 * pcore's `/api/power` as the device (the base app's token): the looks of
 * the member's PCs, waking one (with `login` and `stream`: it signs in and
 * starts Sunshine once up), the commands pcore relays to a PC's shell
 * (`sunshine`, `lock`, …) and Moonlight's pairing PIN. A failure goes to
 * [onError] and the call answers null/false.
 */
class Power(private val api: DeviceApi, private val onError: (Throwable) -> Unit = {}) {
	val devices = MutableStateFlow<List<PowerPc>>(emptyList())

	fun look(id: String): PowerPc? = devices.value.firstOrNull { it.id == id }

	suspend fun refresh() {
		runCatching { api.call("GET", "/api/power") }.onSuccess { devices.value = PowerPc.list(it) }
	}

	suspend fun call(method: String, path: String, body: JsonElement? = null): JsonElement? = try {
		api.call(method, path, body)
	} catch (error: ApiError) {
		onError(error)
		null
	}

	/** Wakes a PC; [stream] asks it to start Sunshine once up, [login] to sign in. */
	suspend fun wake(id: String, stream: Boolean = false, login: Boolean = true): Boolean {
		val body = JsonObject(mapOf("login" to JsonPrimitive(login), "stream" to JsonPrimitive(stream)))
		val done = call("POST", "/api/power/$id/wake", body) != null
		if (done) refresh()
		return done
	}

	/** shutdown, reboot, lock or sunshine, relayed by pcore to the PC's shell */
	suspend fun command(id: String, action: String): Boolean =
		call("POST", "/api/power/$id/command", JsonObject(mapOf("action" to JsonPrimitive(action)))) != null

	/** A game of the PC's library started there by its shell ([stream]: to be streamed to this device). */
	suspend fun game(id: String, game: String, stream: Boolean): Boolean =
		call("POST", "/api/power/$id/command", JsonObject(mapOf("action" to JsonPrimitive("game"), "game" to JsonPrimitive(game), "stream" to JsonPrimitive(stream)))) != null

	/** A game that runs on the PC ended there. */
	suspend fun gameStop(id: String, game: String): Boolean =
		call("POST", "/api/power/$id/command", JsonObject(mapOf("action" to JsonPrimitive("game-stop"), "game" to JsonPrimitive(game)))) != null

	/** The PIN Moonlight shows, handed by pcore to the PC's Sunshine. */
	suspend fun pair(id: String, pin: String, name: String): Boolean {
		if (pin.length != 4) return false
		val body = JsonObject(mapOf("pin" to JsonPrimitive(pin), "name" to JsonPrimitive(name)))
		return call("POST", "/api/power/$id/pair", body) != null
	}
}
