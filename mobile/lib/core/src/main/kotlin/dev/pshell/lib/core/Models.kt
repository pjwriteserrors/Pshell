package dev.pshell.lib.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull

// ── reading pcore's JSON without a schema ───────────────────────────────────
operator fun JsonElement?.get(key: String): JsonElement? = (this as? JsonObject)?.get(key)
val JsonElement?.str: String get() = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.content.orEmpty()
val JsonElement?.bool: Boolean get() = (this as? JsonPrimitive)?.booleanOrNull ?: false
val JsonElement?.num: Double? get() = (this as? JsonPrimitive)?.takeIf { it !is JsonNull }?.doubleOrNull
val JsonElement?.long: Long get() = (this as? JsonPrimitive)?.longOrNull ?: num?.toLong() ?: 0L
val JsonElement?.list: List<JsonElement> get() = (this as? JsonArray).orEmpty()
val JsonElement?.isNull: Boolean get() = this == null || this is JsonNull

fun parseJson(text: String): JsonElement = runCatching { Json.parseToJsonElement(text) }.getOrDefault(JsonNull)

data class Account(val name: String, val role: String, val totp: Boolean) {
	companion object {
		/** `GET /api/auth/me` or the login answer */
		fun of(json: JsonElement?): Account? {
			val user = json["user"]
			if (user.isNull) return null
			return Account(user["name"].str, user["role"].str, user["totp"].bool)
		}
	}
}

/** A PC or laptop as remote power sees it (`GET /api/power`, event `power`). */
data class Pc(
	val id: String, val name: String, val kind: String, val ip: String, val online: Boolean,
	val session: Boolean, val user: String, val waking: Boolean, val mac: String,
	/** own | control | view: a granted PC with view is status only */
	val access: String = "own",
) {
	/** wake, lock and the other commands */
	val steer: Boolean get() = access != "view"

	companion object {
		fun list(json: JsonElement?): List<Pc> = json["devices"].list.map {
			Pc(it["id"].str, it["name"].str, it["kind"].str, it["ip"].str, it["online"].bool, it["session"].bool,
				it["user"].str, it["waking"].bool, it["mac"].str, it["access"].str.ifEmpty { "own" })
		}
	}
}

/** Another member's share of a device (`grants` of `GET /api/devices`). */
data class Grant(val user: String, val level: String)

/** `GET /api/devices` */
data class Device(
	val id: String, val name: String, val kind: String, val online: Boolean, val lastSeen: Double?,
	val lastIp: String, val owner: String, val created: Double?,
	/** own | control | view | admin (another member's, managed by an admin) */
	val access: String = "own", val member: String = "", val grants: List<Grant> = emptyList(),
) {
	val own: Boolean get() = access == "own"
	val granted: Boolean get() = access == "view" || access == "control"

	companion object {
		fun of(it: JsonElement?) = Device(it["id"].str, it["name"].str, it["kind"].str, it["online"].bool, it["last_seen"].num,
			it["last_ip"].str, it["owner"].str, it["created"].num, it["access"].str.ifEmpty { "own" }, it["member"].str,
			it["grants"].list.map { g -> Grant(g["user"].str, g["level"].str) })

		fun list(json: JsonElement?): List<Device> = json["devices"].list.map(::of)
	}
}

/** `GET /api/sessions` */
data class Session(val id: String, val user: String, val ip: String, val agent: String, val lastSeen: Double?, val created: Double?, val current: Boolean) {
	/** "Firefox", "Chrome", … from the user agent */
	val browser: String get() = browserOf(agent)

	companion object {
		fun list(json: JsonElement?): List<Session> = json["sessions"].list.map {
			Session(it["id"].str, it["user"].str, it["ip"].str, it["agent"].str, it["last_seen"].num, it["created"].num, it["current"].bool)
		}

		fun browserOf(agent: String): String = when {
			agent.contains("pshell-core-app") -> "netcore"
			agent.contains("okhttp", true) -> "netcore"
			agent.contains("Firefox") -> "Firefox"
			agent.contains("Edg/") -> "Edge"
			agent.contains("Chromium") -> "Chromium"
			agent.contains("Chrome") -> "Chrome"
			agent.contains("Safari") -> "Safari"
			agent.contains("curl") -> "curl"
			agent.contains("python", true) -> "Python"
			else -> agent.substringBefore('/').ifBlank { "Browser" }
		}
	}
}

data class VaultMember(val device: String, val name: String, val state: String, val epoch: Int, val pubkey: String, val created: Double?, val approvedBy: String)

/** `GET /api/vault` */
data class VaultState(
	val exists: Boolean, val epoch: Int, val rekey: Boolean, val recovery: Boolean, val recoveryPub: String,
	val meState: String?, val meWrapped: String, val devices: List<VaultMember>,
) {
	val active get() = devices.filter { it.state == "active" }
	val pending get() = devices.filter { it.state == "pending" }
	val inVault get() = meState == "active" && meWrapped.isNotEmpty()

	companion object {
		val Empty = VaultState(false, 0, false, false, "", null, "", emptyList())

		fun of(json: JsonElement?): VaultState {
			val me = json["me"]
			return VaultState(
				json["exists"].bool, json["epoch"].long.toInt(), json["rekey"].bool, json["recovery"].bool, json["recovery_pub"].str,
				if (me.isNull) null else me["state"].str, me["wrapped"].str,
				json["devices"].list.map {
					VaultMember(it["device"].str, it["name"].str, it["state"].str, it["epoch"].long.toInt(), it["pubkey"].str, it["created"].num, it["approved_by"].str)
				},
			)
		}
	}
}

/** One page of `GET /api/sync/<col>`. */
data class SyncPage(val live: Set<String>, val gone: Set<String>, val cursor: Long, val more: Boolean) {
	companion object {
		fun of(json: JsonElement?): SyncPage {
			val live = HashSet<String>()
			val gone = HashSet<String>()
			for (record in json["records"].list) {
				if (record["fields"]["_deleted"].bool) gone.add(record["id"].str) else live.add(record["id"].str)
			}
			return SyncPage(live, gone, json["cursor"].long, json["more"].bool)
		}
	}
}

/** `GET /api/services` */
data class Service(val name: String, val title: String, val icon: String, val state: String, val mem: Long?, val memLimit: Long?) {
	/** memory against the limit, 0…1, or null without a limit */
	val fill: Float? get() = if (mem != null && memLimit != null && memLimit > 0) (mem.toFloat() / memLimit).coerceIn(0f, 1f) else null

	companion object {
		fun list(json: JsonElement?): List<Service> = json["services"].list.map {
			val container = it["container"]
			Service(
				it["name"].str, it["title"].str.ifEmpty { it["name"].str }, it["icon"].str, it["state"].str.ifEmpty { "unknown" },
				container["mem"].num?.toLong(), container["mem_limit"].num?.toLong()?.takeIf { limit -> limit > 0 },
			)
		}
	}
}

/** A health sample (`GET /api/health/now` → sample, `health` events, the history). */
data class Sample(
	val at: Double, val memTotal: Double?, val memAvailable: Double?, val temp: Double?, val load1: Double?,
	val diskUsed: Double?, val diskTotal: Double?,
) {
	val memUsedMb: Double? get() = if (memTotal != null && memAvailable != null) memTotal - memAvailable else null
	val memFill: Float? get() = memUsedMb?.let { used -> memTotal?.takeIf { it > 0 }?.let { (used / it).toFloat().coerceIn(0f, 1f) } }
	val diskFill: Float? get() = if (diskUsed != null && diskTotal != null && diskTotal > 0) (diskUsed / diskTotal).toFloat().coerceIn(0f, 1f) else null

	companion object {
		fun of(json: JsonElement?): Sample? {
			if (json.isNull || json !is JsonObject) return null
			return Sample(json["at"].num ?: 0.0, json["mem_total"].num, json["mem_available"].num, json["temp"].num, json["load1"].num,
				json["disk"]["used"].num, json["disk"]["total"].num)
		}

		fun history(json: JsonElement?): List<Sample> = json["samples"].list.mapNotNull(::of)
	}
}

data class LogEntry(val at: Double, val kind: String, val who: String, val ip: String, val detail: JsonElement?) {
	companion object {
		fun list(json: JsonElement?): List<LogEntry> = json["log"].list.map { LogEntry(it["at"].num ?: 0.0, it["kind"].str, it["who"].str, it["ip"].str, it["detail"]) }
	}
}

/** An error answer: `{error, code}` with its status. */
class ApiError(val status: Int, val code: String, message: String, val body: JsonElement? = null) : Exception(message) {
	companion object {
		fun of(status: Int, json: JsonElement?) = ApiError(status, json["code"].str.ifEmpty { "error" }, json["error"].str.ifEmpty { "HTTP $status" }, json)
	}
}
