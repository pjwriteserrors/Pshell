package dev.pshell.lib.link

import dev.pshell.lib.core.Account
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.isNull
import dev.pshell.lib.core.list
import dev.pshell.lib.core.num
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull

/** Where core is, as the base app found it. */
data class Where(val base: String?, val vpn: Boolean) {
	companion object {
		val None = Where(null, false)
	}
}

/** One of the member's PCs and its link, as the base app sees it. */
data class PcState(
	/** core's device id */
	val id: String,
	val name: String,
	/** `pc` or `laptop` */
	val kind: String,
	val linked: Boolean,
	/** the session's lock, null while not linked or unknown */
	val locked: Boolean?,
	/** the PC's plugin switches (topic `plugins`), empty while not linked */
	val plugins: Map<String, Boolean>,
	val lastSeen: Double,
) {
	fun on(plugin: String) = plugins[plugin] == true
}

/** A one-off message of a PC's topic (a notification, a file). */
data class LinkEvent(val pc: String, val topic: String, val name: String, val data: JsonElement?)

/** The bound service's values as JSON text, both ways (ICore.aidl). */
object Wire {
	fun account(account: Account?): String? = account?.let {
		JsonObject(mapOf("name" to JsonPrimitive(it.name), "role" to JsonPrimitive(it.role), "totp" to JsonPrimitive(it.totp))).toString()
	}

	fun accountOf(text: String?): Account? {
		val json = parseJson(text ?: return null)
		if (json !is JsonObject || json["name"].str.isEmpty()) return null
		return Account(json["name"].str, json["role"].str, json["totp"].bool)
	}

	fun where(where: Where): String =
		JsonObject(mapOf("base" to (where.base?.let(::JsonPrimitive) ?: JsonNull), "vpn" to JsonPrimitive(where.vpn))).toString()

	fun whereOf(text: String?): Where {
		val json = parseJson(text ?: return Where.None)
		return Where(json["base"].str.ifEmpty { null }, json["vpn"].bool)
	}

	fun pcs(list: List<PcState>): String = JsonArray(list.map { pc ->
		JsonObject(mapOf(
			"id" to JsonPrimitive(pc.id), "name" to JsonPrimitive(pc.name), "kind" to JsonPrimitive(pc.kind),
			"linked" to JsonPrimitive(pc.linked), "locked" to (pc.locked?.let(::JsonPrimitive) ?: JsonNull),
			"plugins" to JsonObject(pc.plugins.mapValues { JsonPrimitive(it.value) }), "last_seen" to JsonPrimitive(pc.lastSeen),
		))
	}).toString()

	fun pcsOf(text: String?): List<PcState> = parseJson(text ?: return emptyList()).list.mapNotNull { pc ->
		if (pc["id"].str.isEmpty()) return@mapNotNull null
		val plugins = (pc["plugins"] as? JsonObject).orEmpty().mapValues { (it.value as? JsonPrimitive)?.booleanOrNull == true }
		PcState(
			pc["id"].str, pc["name"].str, pc["kind"].str, pc["linked"].bool,
			pc["locked"].takeUnless { it.isNull }?.bool, plugins, pc["last_seen"].num ?: 0.0,
		)
	}

	/** A plugins snapshot (`{name: true|false}`) as switches. */
	fun plugins(json: JsonElement?): Map<String, Boolean> =
		(json as? JsonObject).orEmpty().mapValues { (it.value as? JsonPrimitive)?.content == "true" }

	/** An upload's query string: form-encoded pairs, "" for none. */
	fun query(pairs: Map<String, String>): String =
		pairs.entries.filter { it.key.isNotEmpty() }.joinToString("&") { java.net.URLEncoder.encode(it.key, "UTF-8") + "=" + java.net.URLEncoder.encode(it.value, "UTF-8") }

	/** The pairs of [query]'s text. */
	fun queryOf(text: String?): Map<String, String> = text.orEmpty().split('&').filter { '=' in it }.associate {
		java.net.URLDecoder.decode(it.substringBefore('='), "UTF-8") to java.net.URLDecoder.decode(it.substringAfter('='), "UTF-8")
	}

	/** JSON text that may be null or "null" → an element, null for nothing. */
	fun data(text: String?): JsonElement? = text?.let(::parseJson)?.takeUnless { it is JsonNull }

	/** A set of texts as a JSON array, and back (ICore.muted); null text is none known. */
	fun strings(set: Collection<String>): String = JsonArray(set.sorted().map(::JsonPrimitive)).toString()

	fun strings(text: String?): Set<String>? =
		(parseJson(text ?: return null) as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }?.toSet()
}
