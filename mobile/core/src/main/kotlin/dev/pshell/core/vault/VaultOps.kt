package dev.pshell.core.vault

import dev.pshell.lib.ui.tr
import dev.pshell.core.crypto.Box
import dev.pshell.core.crypto.RecoveryKey
import dev.pshell.lib.core.ApiError
import dev.pshell.lib.core.SyncPage
import dev.pshell.lib.core.VaultMember
import dev.pshell.lib.core.VaultState
import dev.pshell.lib.core.get
import dev.pshell.lib.core.long
import dev.pshell.lib.core.str
import dev.pshell.lib.core.As
import dev.pshell.lib.core.Core
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * Membership of the vault from this phone, the same steps as
 * scripts/sync/vault.py: create, join, approve, deny, recover. Secrets
 * themselves are not touched here.
 */
class VaultOps(private val core: Core) {
	private fun body(vararg pairs: Pair<String, Any>) = JsonObject(pairs.associate { (key, value) ->
		key to when (value) {
			is Number -> JsonPrimitive(value)
			else -> JsonPrimitive(value.toString())
		}
	})

	suspend fun state(): VaultState = VaultState.of(core.call("GET", "/api/vault", auth = As.Device))

	/** The number of secrets: the live records of the sync collection `vault`. */
	suspend fun entries(): Int {
		val gone = HashSet<String>()
		val live = HashSet<String>()
		var since = 0L
		repeat(200) {
			val page = SyncPage.of(core.call("GET", "/api/sync/vault?since=$since", auth = As.Device))
			live.addAll(page.live)
			live.removeAll(page.gone)
			gone.addAll(page.gone)
			since = page.cursor
			if (!page.more) return live.size
		}
		return live.size
	}

	/** Makes the vault; the recovery key as text, to be shown once. */
	suspend fun create(): String {
		val key = Box.randomBytes(32)
		val recovery = Box.keyPair()
		val public = core.devicePublic()
		core.call("POST", "/api/vault/create", body(
			"pubkey" to Box.b64(public), "wrapped" to Box.b64(Box.seal(key, public)),
			"recovery" to Box.b64(Box.seal(key, recovery.public)), "recovery_pub" to Box.b64(recovery.public),
		), As.Device)
		return RecoveryKey.text(recovery.secret)
	}

	suspend fun join() {
		core.call("POST", "/api/vault/register", body("pubkey" to Box.b64(core.devicePublic())), As.Device)
	}

	/** After the user's yes: the vault key sealed to the waiting device. */
	suspend fun approve(member: VaultMember) {
		val state = state()
		if (!state.inVault) throw ApiError(403, "not_in_vault", tr("This device does not hold the vault key"))
		val key = Box.open(Box.unb64(state.meWrapped), core.deviceSecret()) ?: throw ApiError(0, "key", tr("The vault key does not open here"))
		val waiting = state.pending.firstOrNull { it.device == member.device } ?: throw ApiError(404, "missing", tr("No device waits"))
		core.call("POST", "/api/vault/approve", body(
			"device" to waiting.device, "wrapped" to Box.b64(Box.seal(key, Box.unb64(waiting.pubkey))), "epoch" to state.epoch,
		), As.Device)
	}

	suspend fun deny(member: VaultMember) {
		core.call("POST", "/api/vault/deny", body("device" to member.device), As.Device)
	}

	/** Lets this device in with the recovery key. */
	suspend fun recover(text: String) {
		val secret = RecoveryKey.parse(text) ?: throw ApiError(400, "invalid", tr("That is not a recovery key"))
		val blob = core.call("GET", "/api/vault/recovery", auth = As.Device)
		val key = Box.open(Box.unb64(blob["recovery"].str), secret) ?: throw ApiError(400, "invalid", tr("Wrong recovery key"))
		if (state().meState == null) join()
		core.call("POST", "/api/vault/recover", body("wrapped" to Box.b64(Box.seal(key, core.devicePublic())), "epoch" to blob["epoch"].long), As.Device)
	}
}
