package dev.pshell.lib.core

import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Small secrets (the device token, this device's X25519 private key) in the
 * app's preferences, encrypted with an AES-GCM key that never leaves the
 * Android Keystore.
 */
class Secrets(private val prefs: SharedPreferences) {
	private fun key(): SecretKey {
		val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
		(store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
		val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
		generator.init(
			KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
				.setBlockModes(KeyProperties.BLOCK_MODE_GCM)
				.setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
				.setKeySize(256)
				.build(),
		)
		return generator.generateKey()
	}

	@Synchronized
	fun put(name: String, value: ByteArray?) {
		if (value == null) {
			prefs.edit().remove("secret:$name").apply()
			return
		}
		val cipher = Cipher.getInstance("AES/GCM/NoPadding")
		cipher.init(Cipher.ENCRYPT_MODE, key())
		val sealed = cipher.iv + cipher.doFinal(value)
		prefs.edit().putString("secret:$name", Base64.getEncoder().encodeToString(sealed)).apply()
	}

	@Synchronized
	fun get(name: String): ByteArray? {
		val text = prefs.getString("secret:$name", null) ?: return null
		return runCatching {
			val sealed = Base64.getDecoder().decode(text)
			val cipher = Cipher.getInstance("AES/GCM/NoPadding")
			cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, sealed, 0, 12))
			cipher.doFinal(sealed, 12, sealed.size - 12)
		}.getOrNull()
	}

	fun putText(name: String, value: String?) = put(name, value?.toByteArray())

	fun text(name: String): String? = get(name)?.toString(Charsets.UTF_8)

	companion object {
		private const val ALIAS = "netcore-secrets"
	}
}
