package dev.pshell.core.phone

import dev.pshell.lib.ui.tr
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import dev.pshell.core.App
import dev.pshell.core.UnlockActivity
import dev.pshell.core.link.PcLink
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.long
import dev.pshell.lib.core.str
import dev.pshell.lib.link.LinkError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.JsonElement
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import kotlin.coroutines.resume

/**
 * The fingerprint, within reach (`phone.unlock`, scripts/phone features/unlock.py):
 * a notification while the PC in front is locked (tap, finger, unlocked),
 * and one for every request of a PC (sudo through pam_phone) that opens the
 * prompt right away. The PC calls this phone by its device id, so this works
 * next to the old app: each has a key of its own, enrolled on its own.
 */
object Unlocks {
	private const val LOCKED = 30

	fun intent(context: Context, pc: String, proof: JsonElement? = null): Intent =
		Intent(context, UnlockActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION).putExtra("pc", pc).apply {
			if (proof != null) {
				putExtra("proof", proof["id"].str)
				putExtra("nonce", proof["nonce"].str)
				putExtra("title", proof["title"].str)
			}
		}

	fun install(app: App) {
		val manager = app.getSystemService(NotificationManager::class.java)
		// a request of the PC: sudo, or whatever asked through the PAM helper
		app.links.handle("phone.unlock", "prove") { link, request ->
			if (!UnlockKey.exists) throw LinkError("not-enrolled", tr("This phone has no key"))
			val front = ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
			val tap = intent(app, link.id, request)
			val opened = front && runCatching { app.startActivity(tap) }.isSuccess
			if (!opened) {
				val code = request["id"].str.hashCode()
				val pending = PendingIntent.getActivity(app, code, tap, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
				manager.notify("prove", code, Channels.builder(app, Channels.ASK)
					.setContentTitle(request["title"].str.ifEmpty { tr("Allow on the PC?") })
					.setContentText(request["body"].str.ifEmpty { tr("Tap and put your finger on the sensor.") })
					.setContentIntent(pending)
					// the request is urgent: it shows over whatever is on the screen
					.setFullScreenIntent(pending, true)
					.setCategory(Notification.CATEGORY_ALARM)
					.setAutoCancel(true)
					.setTimeoutAfter(request["timeout"].long.takeIf { it > 0 }?.times(1000L) ?: 60_000L)
					.build())
			}
			json("shown" to true, "opened" to opened)
		}
		app.links.handle("phone.unlock", "settle") { _, request ->
			settled(app, request["id"].str)
			json()
		}
	}

	/** "PC locked": as long as the PC in front is, with a key here and phone-unlock on. */
	fun watch(app: App, scope: CoroutineScope) {
		val manager = app.getSystemService(NotificationManager::class.java)
		scope.launch {
			combine(app.links.views, app.links.peers) { views, _ -> views }.collect { views ->
				val front = app.links.preferred(onlyLinked = true)
				val view = front?.let { views[it.id] }
				if (front == null || view?.locked != true || !UnlockKey.exists || front.on("phone-unlock") != true) return@collect manager.cancel("unlock", LOCKED)
				val tap = PendingIntent.getActivity(app, LOCKED, intent(app, front.id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
				manager.notify("unlock", LOCKED, Channels.builder(app, Channels.ASK)
					.setContentTitle(tr("%s is locked", front.peer.name))
					.setContentText(tr("Tap and put your finger on the sensor to unlock it"))
					.setContentIntent(tap)
					.setOngoing(true)
					.setOnlyAlertOnce(true)
					.setCategory(Notification.CATEGORY_STATUS)
					.build())
			}
		}
	}

	// ── set up per PC (Devices › this phone › Fingerprint) ─────────────────
	/** Whether [link] holds this phone's key now; remembered for when it is not linked. */
	suspend fun status(link: PcLink): Boolean {
		val answer = link.call("unlock", "status")
		val mine = UnlockKey.public
		val enrolled = answer["enrolled"].bool && mine != null && answer["key"].str == mine
		PhoneSettings.setUnlock(link.id, enrolled)
		return enrolled
	}

	/** The key (made now when there is none) to [link], which asks on its own screen. */
	suspend fun enroll(link: PcLink) {
		val made = !UnlockKey.exists
		val key = UnlockKey.public ?: UnlockKey.create()
		try {
			link.call("unlock", "enroll", json("key" to key), timeoutSeconds = 95)
			PhoneSettings.setUnlock(link.id, true)
		} catch (error: Exception) {
			// no key the PC might not have
			if (made) UnlockKey.delete()
			throw error
		}
	}

	/** [link] forgets the key; with no PC left holding it, it goes here too. */
	suspend fun remove(link: PcLink) {
		link.call("unlock", "forget")
		PhoneSettings.setUnlock(link.id, false)
		if (PhoneSettings.unlockPcs.value.isEmpty()) UnlockKey.delete()
	}

	fun settled(context: Context, id: String) {
		context.getSystemService(NotificationManager::class.java).cancel("prove", id.hashCode())
	}
}

/**
 * The key that unlocks the PC: made in the phone's secure hardware, and it
 * signs only right after a fingerprint (or face) was recognised. The PC
 * holds its public half (`unlock enroll`).
 */
object UnlockKey {
	private const val ALIAS = "pshell-unlock"
	private val store: KeyStore get() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

	val exists: Boolean get() = runCatching { store.containsAlias(ALIAS) }.getOrDefault(false)

	/** The public half as the PC wants it; null without a key. */
	val public: String? get() = runCatching { store.getCertificate(ALIAS)?.publicKey?.encoded }.getOrNull()?.let { Base64.encodeToString(it, Base64.NO_WRAP) }

	/** Makes the key and returns its public half. */
	fun create(): String {
		val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
			.setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
			.setDigests(KeyProperties.DIGEST_SHA256)
			.setUserAuthenticationRequired(true)
			.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
			.setInvalidatedByBiometricEnrollment(true)
			.build()
		val pair = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply { initialize(spec) }.generateKeyPair()
		return Base64.encodeToString(pair.public.encoded, Base64.NO_WRAP)
	}

	fun delete() = runCatching { store.deleteEntry(ALIAS) }

	/** Asks for the fingerprint and signs [nonce]; null if the user gave up. */
	suspend fun sign(context: Context, nonce: ByteArray, title: String): ByteArray? = suspendCancellableCoroutine { continuation ->
		val signature = try {
			Signature.getInstance("SHA256withECDSA").apply { initSign(store.getKey(ALIAS, null) as PrivateKey) }
		} catch (error: Exception) {
			// a new fingerprint was enrolled: the key is gone for good, on purpose
			continuation.resume(null)
			return@suspendCancellableCoroutine
		}
		val cancel = CancellationSignal()
		continuation.invokeOnCancellation { cancel.cancel() }
		val prompt = BiometricPrompt.Builder(context)
			.setTitle(title)
			.setNegativeButton(tr("Cancel"), context.mainExecutor) { _, _ -> if (continuation.isActive) continuation.resume(null) }
			.build()
		prompt.authenticate(BiometricPrompt.CryptoObject(signature), cancel, context.mainExecutor, object : BiometricPrompt.AuthenticationCallback() {
			override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
				val signed = runCatching {
					result.cryptoObject.signature!!.run {
						update(nonce)
						sign()
					}
				}.getOrNull()
				if (continuation.isActive) continuation.resume(signed)
			}

			override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
				if (continuation.isActive) continuation.resume(null)
			}
		})
	}
}
