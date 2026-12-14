package dev.pshell.mind.crypto

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Mind's key. Everything Mind writes is sealed on the phone before it is
 * stored or synced (XChaCha20-Poly1305, the vault's cipher), so pcore, its
 * backups and an admin read only ever see ciphertext.
 *
 * The key comes from a seed of [SEED] random bytes, shown as as many words
 * of the vault's list (scripts/sync/words.txt, 256 words: a byte a word):
 * the recovery key, the only way to the entries on a new phone. The seed is
 * kept wrapped by an AES key in the Android Keystore that only works for a
 * few seconds after the fingerprint or the phone's PIN.
 */
object Seal {
	const val SEED = 15
	private val random = SecureRandom()

	fun newSeed(): ByteArray = ByteArray(SEED).also { random.nextBytes(it) }

	fun keyOf(seed: ByteArray): ByteArray =
		MessageDigest.getInstance("SHA-256").digest("pshell-mind-v1\u0000".toByteArray() + seed)

	/** [plain] sealed for the record [id] (bound to it): nonce and ciphertext, base64. */
	fun seal(plain: ByteArray, id: String, key: ByteArray): Pair<String, String> {
		val nonce = ByteArray(24).also { random.nextBytes(it) }
		return b64(nonce) to b64(XChaCha.seal(plain, ad(id), nonce, key))
	}

	/** The plain bytes, or null when the key or the id do not fit. */
	fun open(nonce: String, cipher: String, id: String, key: ByteArray): ByteArray? = runCatching {
		XChaCha.open(unb64(cipher), ad(id), unb64(nonce), key)
	}.getOrNull()

	private fun ad(id: String) = "mind:$id".toByteArray()

	fun b64(data: ByteArray): String = Base64.getEncoder().encodeToString(data)

	fun unb64(text: String): ByteArray = Base64.getDecoder().decode(text.trim())
}

/** The recovery key as words and back. */
object Recovery {
	fun words(table: List<String>, seed: ByteArray): List<String> {
		require(table.size == 256) { "The word list has 256 words" }
		return seed.map { table[it.toInt() and 0xff].lowercase() }
	}

	/** The seed, or null when [text] is not [Seal.SEED] words of the list. */
	fun parse(table: List<String>, text: String): ByteArray? {
		val index = table.withIndex().associate { (i, w) -> w.lowercase() to i }
		val words = text.trim().split(Regex("[\\s,.;-]+")).filter { it.isNotEmpty() }.map { it.lowercase() }
		if (words.size != Seal.SEED) return null
		val bytes = words.map { index[it] ?: return null }
		return ByteArray(bytes.size) { bytes[it].toByte() }
	}
}

/** Where the seed waits: wrapped by the Keystore, in the app's own preferences. */
class SeedStore(context: Context) {
	private val prefs = context.getSharedPreferences("mind-key", Context.MODE_PRIVATE)

	val has: Boolean get() = prefs.contains(WRAPPED)

	/** Throws android.security.keystore.UserNotAuthenticatedException when the unlock is too old. */
	fun keep(seed: ByteArray) {
		val cipher = Cipher.getInstance("AES/GCM/NoPadding")
		try {
			cipher.init(Cipher.ENCRYPT_MODE, wrapKey(create = true))
		} catch (gone: android.security.keystore.KeyPermanentlyInvalidatedException) {
			// the screen lock was removed since: a new wrapping key
			runCatching { keystore().deleteEntry(ALIAS) }
			cipher.init(Cipher.ENCRYPT_MODE, wrapKey(create = true))
		}
		val wrapped = cipher.doFinal(seed)
		prefs.edit().putString(WRAPPED, Seal.b64(cipher.iv) + ":" + Seal.b64(wrapped)).apply()
	}

	/** The seed (right after an unlock), or null when there is none. */
	fun read(): ByteArray? {
		val text = prefs.getString(WRAPPED, null) ?: return null
		val (iv, wrapped) = text.split(':').takeIf { it.size == 2 } ?: return null
		val cipher = Cipher.getInstance("AES/GCM/NoPadding")
		cipher.init(Cipher.DECRYPT_MODE, wrapKey(create = false) ?: return null, GCMParameterSpec(128, Seal.unb64(iv)))
		return cipher.doFinal(Seal.unb64(wrapped))
	}

	fun forget() {
		prefs.edit().remove(WRAPPED).apply()
		runCatching { keystore().deleteEntry(ALIAS) }
	}

	private fun keystore() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

	private fun wrapKey(create: Boolean): SecretKey? {
		(keystore().getKey(ALIAS, null) as? SecretKey)?.let { return it }
		if (!create) return null
		val spec = KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
			.setBlockModes(KeyProperties.BLOCK_MODE_GCM)
			.setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
			.setKeySize(256)
			.setUserAuthenticationRequired(true)
			.setUserAuthenticationParameters(AUTH_SECONDS, KeyProperties.AUTH_BIOMETRIC_STRONG or KeyProperties.AUTH_DEVICE_CREDENTIAL)
			.setInvalidatedByBiometricEnrollment(false)
			.build()
		return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply { init(spec) }.generateKey()
	}

	companion object {
		private const val ALIAS = "mind-seed"
		private const val WRAPPED = "seed"
		const val AUTH_SECONDS = 20
	}
}
