package dev.pshell.system.data

import dev.pshell.lib.ui.tr
import android.content.Context
import android.content.SharedPreferences
import dev.pshell.lib.core.ApiError
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.link.LinkError
import dev.pshell.lib.link.PcState
import dev.pshell.system.work.Notes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** A JSON object of plain values. */
fun obj(vararg pairs: Pair<String, Any?>): JsonObject = JsonObject(pairs.associate { (key, value) -> key to json(value) })

fun json(value: Any?): JsonElement = when (value) {
	null -> JsonNull
	is JsonElement -> value
	is String -> JsonPrimitive(value)
	is Number -> JsonPrimitive(value)
	is Boolean -> JsonPrimitive(value)
	is List<*> -> JsonArray(value.map(::json))
	else -> JsonPrimitive(value.toString())
}

/** What a home screen widget shows of a PC, kept for when the app is not running. [at] in ms. */
data class Snap(val pc: String, val name: String, val kind: String, val cpu: Float, val memUsed: Long, val temp: Double?, val gpu: Float?, val at: Long) {
	fun json() = obj("pc" to pc, "name" to name, "kind" to kind, "cpu" to cpu, "memUsed" to memUsed, "temp" to temp, "gpu" to gpu, "at" to at)

	companion object {
		fun of(json: JsonElement?) = Snap(
			json["pc"].str, json["name"].str, json["kind"].str, (json["cpu"] as? JsonPrimitive)?.content?.toFloatOrNull() ?: 0f,
			(json["memUsed"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L, (json["temp"] as? JsonPrimitive)?.content?.toDoubleOrNull(),
			(json["gpu"] as? JsonPrimitive)?.content?.toFloatOrNull(), (json["at"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L,
		)
	}
}

/** The Updates widget: each PC's count and whether Arch news wait. */
data class Waiting(val pc: String, val name: String, val count: Int, val news: Boolean, val at: Long) {
	fun json() = obj("pc" to pc, "name" to name, "count" to count, "news" to news, "at" to at)

	companion object {
		fun of(json: JsonElement?) = Waiting(
			json["pc"].str, json["name"].str, (json["count"] as? JsonPrimitive)?.content?.toIntOrNull() ?: 0,
			(json["news"] as? JsonPrimitive)?.content == "true", (json["at"] as? JsonPrimitive)?.content?.toLongOrNull() ?: 0L,
		)
	}
}

/**
 * The System app's data (docs/system-app.md): the PCs' topics through the
 * base app's links (`system`, `updates`, `ssh`, `machines`, `connections`,
 * `plugins`, `sounds`) and their calls (`vpn`, `studio`, `sounds`), pcore's health for the
 * Server chip and the looks of all devices from sync (`looks`).
 */
class Repo(private val context: Context, val core: CoreConnection, val scope: CoroutineScope) {
	val prefs: SharedPreferences = context.getSharedPreferences("system-app", Context.MODE_PRIVATE)

	/** the PC shown (core's device id), [SERVER] for pcore on Monitor, "" the first linked */
	val selected = MutableStateFlow(prefs.getString("pc", "").orEmpty())

	/** each PC's last `system`, by core's id */
	val stats = MutableStateFlow<Map<String, Stats>>(emptyMap())

	/** each PC's last `updates`, by core's id */
	val updates = MutableStateFlow<Map<String, Updates>>(emptyMap())

	/** the widgets' numbers, kept */
	val snaps = MutableStateFlow(load("snaps").map(Snap::of).associateBy { it.pc })
	val waiting = MutableStateFlow(load("waiting").map(Waiting::of).associateBy { it.pc })

	val message = MutableStateFlow<String?>(null)

	/** the shown PC's own sounds (topic `sounds`) while Studio's Sounds pages are open */
	val sounds = MutableStateFlow<Sounds?>(null)

	fun say(text: String) {
		message.value = text
	}

	private fun load(key: String): List<JsonElement> = parseJson(prefs.getString(key, null) ?: "[]").list

	fun select(id: String) {
		selected.value = id
		prefs.edit().putString("pc", id).apply()
	}

	/** The PC shown: the chosen one, else the first linked, else the first. */
	fun pc(pcs: List<PcState> = core.pcs.value): PcState? = choose(selected.value, pcs)

	fun name(pc: String): String = core.pcs.value.firstOrNull { it.id == pc }?.name ?: tr("PC")

	fun describe(error: Throwable): String = when {
		error is LinkError && error.code == "offline" -> tr("No PC is connected")
		error is LinkError && error.code == "plugin-off" -> tr("Off on the PC")
		error is LinkError && (error.code == "unknown-action" || error.code == "unknown-topic") -> tr("Update the shell on the PC")
		error is LinkError && error.code == "timeout" -> tr("The PC did not answer")
		error is LinkError && error.code == "old-core" -> tr("Update netcore")
		error is LinkError && error.code == "local-only" -> tr("Not for the phone on this PC")
		error is ApiError && error.status == 0 -> tr("Server not reachable")
		else -> error.message?.takeIf { it.isNotBlank() } ?: tr("Failed")
	}

	// ── snapshots ──────────────────────────────────────────────────────────
	/** A PC's `system`: kept for the screens and the widget; new alerts become notifications. */
	fun takeStats(pc: String, json: JsonElement?) {
		val next = Stats.of(json) ?: return
		stats.value = stats.value + (pc to next)
		val state = core.pcs.value.firstOrNull { it.id == pc }
		snap(Snap(pc, state?.name ?: name(pc), state?.kind ?: "pc", next.cpu, next.memoryUsed, next.temp, next.gpu, System.currentTimeMillis()))
		alerts(pc, next.alerts)
	}

	fun takeUpdates(pc: String, json: JsonElement?) {
		val next = Updates.of(json) ?: return
		updates.value = updates.value + (pc to next)
		val before = waiting.value[pc]
		val now = Waiting(pc, name(pc), next.count, next.news.isNotEmpty(), System.currentTimeMillis())
		if (before != null && before.copy(at = 0, name = "") == now.copy(at = 0, name = "") && now.at - before.at < 10 * 60_000) return
		waiting.value = waiting.value + (pc to now)
		prefs.edit().putString("waiting", JsonArray(waiting.value.values.map { it.json() }).toString()).apply()
		widgets()
	}

	private fun snap(next: Snap) {
		val before = snaps.value[next.pc]
		// the widget does not need every half second
		if (before != null && next.at - before.at < 60_000) return
		snaps.value = snaps.value + (next.pc to next)
		prefs.edit().putString("snaps", JsonArray(snaps.value.values.map { it.json() }).toString()).apply()
		widgets()
	}

	var widgets: () -> Unit = {}

	/**
	 * Alerts newer than the last one seen of that PC, each once; the first look only remembers where it
	 * stands. The same for what the PC pushes ([pushed], through the base app) and what the app reads
	 * of `system`, so neither tells one twice.
	 */
	@Synchronized
	fun alerts(pc: String, list: List<Alert>, pcName: String = name(pc), pushed: Boolean = false) {
		val key = "alert-at:$pc"
		val seen = prefs.getLong(key, -1L)
		val (newest, fresh) = Alert.fresh(seen, list, System.currentTimeMillis(), pushed)
		if (newest > seen) prefs.edit().putLong(key, newest).commit()
		for (alert in fresh) Notes.alert(context, pc, pcName, alert)
	}

	// ── calls ──────────────────────────────────────────────────────────────
	suspend fun call(pc: String, topic: String, action: String, args: JsonObject = obj(), timeout: Int = 20): JsonElement? =
		core.call(pc, topic, action, args, timeout)

	/** A call whose answer nobody needs; a failure is said, [done] too when given. */
	fun act(pc: String, topic: String, action: String, args: JsonObject = obj(), done: String? = null, timeout: Int = 20, then: (JsonElement?) -> Unit = {}) = scope.launch {
		try {
			val answer = call(pc, topic, action, args, timeout)
			if (done != null) say(done)
			then(answer)
		} catch (error: LinkError) {
			say(describe(error))
		}
	}

	/** pcore's health now (the Server chip). */
	// ── agents (topic `agents` of each PC: Claude Code, Codex in the PCs' terminals) ──
	/** the agents of all PCs, waiting ones first */
	val agents = MutableStateFlow<List<Agent>>(emptyList())

	fun takeAgents(pc: String, name: String, data: JsonElement?) {
		agents.value = Agent.sorted(agents.value.filter { it.pc != pc } + Agent.list(pc, name, data))
	}

	fun dropAgents(pc: String) {
		agents.value = agents.value.filter { it.pc != pc }
	}

	/** an answer typed into the agent's terminal on its PC */
	fun reply(agent: Agent, text: String) = act(agent.pc, "agents", "reply", obj("window" to agent.window, "text" to text)) {
		agents.value = agents.value.map { if (it.pc == agent.pc && it.window == agent.window) it.copy(state = "busy", question = "", waitingSince = 0) else it }
	}

	/** the agent's window to the front on its PC */
	fun showAgent(agent: Agent) = act(agent.pc, "agents", "focus", obj("window" to agent.window), tr("Shown on %s", agent.pcName))

	suspend fun server(): Server? = Server.of(core.api.call("GET", "/api/health/now")["sample"])

	/** The look of every device that put one into sync, by name. */
	suspend fun looks(): Map<String, Look> {
		val all = ArrayList<JsonElement>()
		var since = 0L
		repeat(10) {
			val page = core.api.call("GET", "/api/sync/looks?since=$since")
			all += page["records"].list
			since = (page["cursor"] as? JsonPrimitive)?.content?.toLongOrNull() ?: return@repeat
			if (!(page["more"] as? JsonPrimitive)?.content.toBoolean()) return Look.all(JsonObject(mapOf("records" to JsonArray(all))))
		}
		return Look.all(JsonObject(mapOf("records" to JsonArray(all))))
	}

	companion object {
		const val SERVER = "server"

		fun choose(selected: String, pcs: List<PcState>): PcState? =
			pcs.firstOrNull { it.id == selected } ?: pcs.firstOrNull { it.linked } ?: pcs.firstOrNull()

		/** "Off", "Seen 2 h ago" */
		fun offline(pc: PcState): String =
			if (pc.lastSeen > 0) tr("Seen %s", Format.ago(if (pc.lastSeen < 1e11) pc.lastSeen.toLong() else (pc.lastSeen / 1000).toLong())) else tr("Off")
	}
}
