package dev.pshell.core.link

import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.security.MessageDigest
import java.util.Base64

/** A device of the member as `GET /api/peers` lists it (docs/core.md "Peers"). */
data class Peer(
	val device: String,
	val name: String,
	val kind: String,
	/** SHA-256 of the certificate's DER, hex */
	val cert: String,
	val pem: String,
	val addresses: List<String>,
	val port: Int,
	val updated: Double,
	val lastSeen: Double,
) {
	val isPc: Boolean get() = kind == "pc" || kind == "laptop"

	/** The PEM is the certificate it claims to be. */
	val verified: Boolean get() = cert.length == 64 && Peers.fingerprint(pem) == cert.lowercase()

	fun toJson() = JsonObject(mapOf(
		"device" to JsonPrimitive(device), "name" to JsonPrimitive(name), "kind" to JsonPrimitive(kind), "cert" to JsonPrimitive(cert),
		"pem" to JsonPrimitive(pem), "addresses" to JsonArray(addresses.map(::JsonPrimitive)), "port" to JsonPrimitive(port),
		"updated" to JsonPrimitive(updated), "last_seen" to JsonPrimitive(lastSeen),
	))

	companion object {
		fun of(it: JsonElement?) = Peer(
			it["device"].str, it["name"].str, it["kind"].str, it["cert"].str.lowercase().replace(":", ""), it["pem"].str,
			it["addresses"].list.map { address -> address.str }.filter { address -> address.isNotBlank() }, it["port"].long.toInt(),
			it["updated"].num ?: 0.0, it["last_seen"].num ?: 0.0,
		)
	}
}

object Peers {
	/** SHA-256 of a PEM certificate's DER in hex, or null when it is not one. */
	fun fingerprint(pem: String): String? {
		val body = pem.substringAfter("-----BEGIN CERTIFICATE-----", "").substringBefore("-----END CERTIFICATE-----", "")
		if (body.isBlank()) return null
		val der = runCatching { Base64.getMimeDecoder().decode(body.filterNot { it.isWhitespace() }) }.getOrNull() ?: return null
		if (der.isEmpty()) return null
		return MessageDigest.getInstance("SHA-256").digest(der).joinToString("") { "%02x".format(it) }
	}

	/** The PCs and laptops to link to: listed with a port and an address, and a PEM that is what it claims. */
	fun pcs(json: JsonElement?, self: String? = null): List<Peer> =
		json["peers"].list.map(Peer::of).filter { it.isPc && it.device != self && it.port in 1..65535 && it.addresses.isNotEmpty() && it.verified }

	/** The PC a widget or a share goes to: a linked one, the most recently seen first; none linked → the most recently seen. */
	fun preferred(pcs: List<Peer>, linked: Set<String>): Peer? {
		val order = compareByDescending<Peer> { it.lastSeen }.thenByDescending { it.updated }
		return pcs.filter { it.device in linked }.minWithOrNull(order) ?: pcs.minWithOrNull(order)
	}

	fun save(pcs: List<Peer>) = JsonArray(pcs.map { it.toJson() }).toString()

	fun load(text: String?): List<Peer> =
		runCatching { dev.pshell.lib.core.parseJson(text ?: "[]").list.map(Peer::of).filter { it.verified } }.getOrDefault(emptyList())
}
