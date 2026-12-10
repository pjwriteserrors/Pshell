package dev.pshell.core

import android.app.Activity
import android.os.Bundle
import android.util.Base64
import android.widget.Toast
import dev.pshell.core.link.PcLink
import dev.pshell.core.phone.Phone
import dev.pshell.core.phone.UnlockKey
import dev.pshell.core.phone.Unlocks
import dev.pshell.core.phone.json
import dev.pshell.lib.core.get
import dev.pshell.lib.core.str
import dev.pshell.lib.link.LinkError
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Nothing but the fingerprint prompt: opened by a tap on the "PC is locked"
 * notification, on a sudo request of the PC, or on the quick settings tile.
 * It unlocks the PC, or signs the request, and is gone again. A PC that does
 * not know this phone's key yet is asked to take it (`unlock enroll`; it asks
 * on its own screen, and only while it is unlocked).
 */
class UnlockActivity : Activity() {
	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		setShowWhenLocked(true)
		setTurnScreenOn(true)
		val app = application as App
		val link = Phone.pc(app, intent.getStringExtra("pc").orEmpty())
		if (link == null) {
			toast("Not connected")
			return finish()
		}
		val proof = intent.getStringExtra("proof")
		if (proof != null && !UnlockKey.exists) return finish()
		app.links.scope.launch(Dispatchers.Main) {
			val message = try {
				if (proof != null) {
					val nonce = Base64.decode(intent.getStringExtra("nonce"), Base64.DEFAULT)
					val signature = UnlockKey.sign(this@UnlockActivity, nonce, intent.getStringExtra("title") ?: "Allow on the PC?")
					if (signature == null) "Not allowed" else {
						link.call("unlock", "prove", json("id" to proof, "signature" to Base64.encodeToString(signature, Base64.NO_WRAP)))
						Unlocks.settled(app, proof)
						"Allowed"
					}
				} else {
					unlock(link)
				}
			} catch (error: LinkError) {
				app.links.describe(error)
			} catch (error: kotlinx.coroutines.CancellationException) {
				throw error
			} catch (error: Exception) {
				"This phone has no fingerprint set up"
			}
			withContext(Dispatchers.Main) { toast(message) }
			finish()
		}
	}

	private suspend fun unlock(link: PcLink): String {
		val challenge = try {
			if (!UnlockKey.exists) null else link.call("unlock", "challenge")
		} catch (error: LinkError) {
			if (error.code != "not-enrolled") throw error
			null
		}
		if (challenge == null) return enroll(link)
		val nonce = Base64.decode(challenge["nonce"].str, Base64.DEFAULT)
		val signature = UnlockKey.sign(this, nonce, "Unlock ${link.peer.name}") ?: return "Not unlocked"
		link.call("unlock", "answer", json("signature" to Base64.encodeToString(signature, Base64.NO_WRAP)))
		return "Unlocked"
	}

	/** The key (made now when there is none) to the PC, which asks on its screen. */
	private suspend fun enroll(link: PcLink): String {
		val made = !UnlockKey.exists
		val key = UnlockKey.public ?: UnlockKey.create()
		withContext(Dispatchers.Main) { toast("Confirm it on ${link.peer.name}") }
		return try {
			link.call("unlock", "enroll", json("key" to key), timeoutSeconds = 95)
			"Done. Lock ${link.peer.name} to try it."
		} catch (error: Exception) {
			// no key the PC might not have
			if (made) UnlockKey.delete()
			throw error
		}
	}

	private fun toast(text: String) = Toast.makeText(applicationContext, text, Toast.LENGTH_SHORT).show()
}
