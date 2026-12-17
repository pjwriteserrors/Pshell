package dev.pshell.core

import dev.pshell.lib.ui.tr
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
			toast(tr("Not connected"))
			return finish()
		}
		val proof = intent.getStringExtra("proof")
		if (proof != null && !UnlockKey.exists) return finish()
		app.links.scope.launch(Dispatchers.Main) {
			val message = try {
				if (proof != null) {
					val nonce = Base64.decode(intent.getStringExtra("nonce"), Base64.DEFAULT)
					val signature = UnlockKey.sign(this@UnlockActivity, nonce, intent.getStringExtra("title") ?: tr("Allow on the PC?"))
					if (signature == null) tr("Not allowed") else {
						link.call("unlock", "prove", json("id" to proof, "signature" to Base64.encodeToString(signature, Base64.NO_WRAP)))
						Unlocks.settled(app, proof)
						tr("Allowed")
					}
				} else {
					unlock(link)
				}
			} catch (error: LinkError) {
				app.links.describe(error)
			} catch (error: kotlinx.coroutines.CancellationException) {
				throw error
			} catch (error: Exception) {
				tr("This phone has no fingerprint set up")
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
			dev.pshell.core.phone.PhoneSettings.setUnlock(link.id, false)
			null
		}
		if (challenge == null) return enroll(link)
		val nonce = Base64.decode(challenge["nonce"].str, Base64.DEFAULT)
		val signature = UnlockKey.sign(this, nonce, tr("Unlock %s", link.peer.name)) ?: return tr("Not unlocked")
		link.call("unlock", "answer", json("signature" to Base64.encodeToString(signature, Base64.NO_WRAP)))
		return tr("Unlocked")
	}

	/** The key (made now when there is none) to the PC, which asks on its screen. */
	private suspend fun enroll(link: PcLink): String {
		withContext(Dispatchers.Main) { toast(tr("Confirm it on %s", link.peer.name)) }
		Unlocks.enroll(link)
		return tr("Done. Lock %s to try it.", link.peer.name)
	}

	private fun toast(text: String) = Toast.makeText(applicationContext, text, Toast.LENGTH_SHORT).show()
}
