package dev.pshell.core.vault

import dev.pshell.core.crypto.Box
import dev.pshell.core.crypto.XChaCha
import dev.pshell.lib.core.ApiError
import dev.pshell.lib.core.As
import dev.pshell.lib.core.Core
import dev.pshell.lib.core.VaultState
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/** Why a secret could not be had: `missing`, `vault` or `offline` (ICore.secret's codes). */
class SecretError(val code: String, message: String) : Exception(message)

/**
 * Reads one secret of the vault on this phone (scripts/sync/vault.py's
 * `get`): the vault key comes sealed to this device's X25519 key, every
 * field of the record is an envelope `{v: 1, e: epoch, n, c}` sealed with
 * XChaCha20-Poly1305 and `"<id>|<field>|<epoch>"` as associated data.
 */
class VaultRead(private val core: Core) {
	private val lock = Mutex()
	private var key: Pair<ByteArray, Int>? = null

	private suspend fun <T> api(block: suspend () -> T): T = try {
		block()
	} catch (error: ApiError) {
		throw if (error.status == 0) SecretError("offline", error.message ?: "Server not reachable")
		else SecretError("vault", error.message ?: "The vault refused")
	}

	private suspend fun openKey(fresh: Boolean): Pair<ByteArray, Int> = lock.withLock {
		key?.takeIf { !fresh }?.let { return@withLock it }
		val state = VaultState.of(api { core.call("GET", "/api/vault", auth = As.Device) })
		if (!state.inVault) throw SecretError("vault", "This device is not in the vault")
		val opened = Box.open(Box.unb64(state.meWrapped), core.deviceSecret()) ?: throw SecretError("vault", "The vault key does not open here")
		(opened to state.epoch).also { key = it }
	}

	private suspend fun record(id: String): JsonObject {
		var found: JsonObject? = null
		var since = 0L
		repeat(200) {
			val page = api { core.call("GET", "/api/sync/vault?since=$since", auth = As.Device) }
			for (item in page["records"].list) {
				if (item["id"].str != id) continue
				val fields = item["fields"] as? JsonObject
				found = if (fields == null || fields["_deleted"].bool) null else fields
			}
			since = page["cursor"].long
			if (!page["more"].bool) return found ?: throw SecretError("missing", "No secret $id")
		}
		return found ?: throw SecretError("missing", "No secret $id")
	}

	/** The record's fields, decrypted (without `_deleted`). */
	suspend fun get(id: String): JsonObject {
		val fields = record(id)
		var (secret, epoch) = openKey(false)
		val epochs = fields.filterKeys { it != "_deleted" }.values.map { it["e"].long.toInt() }.toSet()
		if (epochs.any { it != epoch }) {
			val again = openKey(true)
			secret = again.first
			epoch = again.second
			if (epochs.any { it != epoch }) throw SecretError("vault", "The secret is of another vault key")
		}
		return JsonObject(fields.filterKeys { it != "_deleted" }.mapValues { (field, envelope) ->
			open(secret, id, field, envelope) ?: throw SecretError("vault", "The secret does not open here")
		})
	}

	companion object {
		/** One field's envelope opened with the vault key; null when it does not fit. */
		fun open(key: ByteArray, id: String, field: String, envelope: JsonElement): JsonElement? = runCatching {
			val plain = XChaCha.open(Box.unb64(envelope["c"].str), "$id|$field|${envelope["e"].long}".toByteArray(), Box.unb64(envelope["n"].str), key)
				?: return null
			parseJson(plain.toString(Charsets.UTF_8))
		}.getOrNull()

		/**
		 * The vault records a feature app may read, by its package: an app
		 * reads only what is named here.
		 */
		val SECRETS = mapOf(
			"dev.pshell.work" to setOf("teamwork"),
			// the saved identities (scripts/sync/identities_vault.py), read by Messages
			"dev.pshell.messages" to setOf("identities"),
		)

		fun allowedSecret(packages: Array<String>?, id: String): Boolean = packages.orEmpty().any { SECRETS[it]?.contains(id) == true }
	}
}
