package dev.pshell.core

import dev.pshell.core.crypto.Box
import dev.pshell.core.crypto.XChaCha
import dev.pshell.core.vault.VaultRead
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A secret's field as scripts/sync/vault.py seals it (PyNaCl's crypto_aead_xchacha20poly1305_ietf). */
class VaultReadTest {
	private val key = ByteArray(32) { it.toByte() }                       // bytes(range(32))
	private val nonce = ByteArray(24) { (100 + it).toByte() }             // bytes(range(100, 124))

	// crypto_aead_xchacha20poly1305_ietf_encrypt(json.dumps("abc").encode(), b"teamwork|api_key|3", nonce, key)
	private val cipher = hex("5e129bd3ddbec6fb865fd1c928582de65a2e2b673c")

	private fun hex(text: String) = ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }

	@Test
	fun opensWhatPyNaClSealed() {
		val plain = XChaCha.open(cipher, "teamwork|api_key|3".toByteArray(), nonce, key)
		assertArrayEquals("\"abc\"".toByteArray(), plain)
		assertArrayEquals(cipher, XChaCha.seal("\"abc\"".toByteArray(), "teamwork|api_key|3".toByteArray(), nonce, key))
	}

	@Test
	fun wrongAssociatedDataOrKeyFails() {
		assertNull(XChaCha.open(cipher, "teamwork|api_key|4".toByteArray(), nonce, key))
		assertNull(XChaCha.open(cipher, "teamwork|api_key|3".toByteArray(), nonce, ByteArray(32)))
		val changed = cipher.copyOf().also { it[0] = (it[0].toInt() xor 1).toByte() }
		assertNull(XChaCha.open(changed, "teamwork|api_key|3".toByteArray(), nonce, key))
	}

	@Test
	fun sealOpenRoundTrip() {
		val message = "{\"base_url\":\"https://x.teamwork.com\"}".toByteArray()
		val sealed = XChaCha.seal(message, "a|b|1".toByteArray(), nonce, key)
		assertArrayEquals(message, XChaCha.open(sealed, "a|b|1".toByteArray(), nonce, key))
	}

	@Test
	fun opensAnEnvelope() {
		val envelope = JsonObject(mapOf("v" to JsonPrimitive(1), "e" to JsonPrimitive(3), "n" to JsonPrimitive(Box.b64(nonce)), "c" to JsonPrimitive(Box.b64(cipher))))
		assertEquals(JsonPrimitive("abc"), VaultRead.open(key, "teamwork", "api_key", envelope))
		assertNull(VaultRead.open(key, "teamwork", "bearer", envelope))
	}

	@Test
	fun onlyNamedAppsReadNamedSecrets() {
		assertTrue(VaultRead.allowedSecret(arrayOf("dev.pshell.work"), "teamwork"))
		assertFalse(VaultRead.allowedSecret(arrayOf("dev.pshell.work"), "nas-restic"))
		assertFalse(VaultRead.allowedSecret(arrayOf("dev.pshell.streams"), "teamwork"))
		assertFalse(VaultRead.allowedSecret(null, "teamwork"))
		assertTrue(VaultRead.allowedSecret(arrayOf("dev.pshell.messages"), "identities"))
		assertFalse(VaultRead.allowedSecret(arrayOf("dev.pshell.messages"), "teamwork"))
		assertFalse(VaultRead.allowedSecret(arrayOf("dev.pshell.work"), "identities"))
	}
}
