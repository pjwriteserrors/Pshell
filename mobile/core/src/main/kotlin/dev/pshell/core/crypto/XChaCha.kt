package dev.pshell.core.crypto

import org.bouncycastle.crypto.InvalidCipherTextException
import org.bouncycastle.crypto.modes.ChaCha20Poly1305
import org.bouncycastle.crypto.params.AEADParameters
import org.bouncycastle.crypto.params.KeyParameter

/**
 * libsodium's XChaCha20-Poly1305-IETF (`crypto_aead_xchacha20poly1305_ietf_*`,
 * what scripts/sync/vault.py seals each secret's field with): HChaCha20 of
 * the key and the first 16 bytes of the 24-byte nonce gives a subkey, then
 * ChaCha20-Poly1305 (RFC 8439) with 4 zero bytes ‖ the nonce's last 8.
 * The output is ciphertext ‖ tag.
 */
object XChaCha {
	fun seal(message: ByteArray, ad: ByteArray, nonce: ByteArray, key: ByteArray): ByteArray = run(true, message, ad, nonce, key)!!

	/** The message, or null when the key, nonce or associated data do not fit. */
	fun open(cipher: ByteArray, ad: ByteArray, nonce: ByteArray, key: ByteArray): ByteArray? =
		if (cipher.size < 16) null else run(false, cipher, ad, nonce, key)

	private fun run(encrypt: Boolean, input: ByteArray, ad: ByteArray, nonce: ByteArray, key: ByteArray): ByteArray? {
		require(key.size == 32 && nonce.size == 24) { "XChaCha20 takes a 32-byte key and a 24-byte nonce" }
		val sub = hchacha20(key, nonce.copyOfRange(0, 16))
		val iv = ByteArray(4) + nonce.copyOfRange(16, 24)
		val aead = ChaCha20Poly1305()
		aead.init(encrypt, AEADParameters(KeyParameter(sub), 128, iv, ad))
		val out = ByteArray(aead.getOutputSize(input.size))
		return try {
			val n = aead.processBytes(input, 0, input.size, out, 0)
			val total = n + aead.doFinal(out, n)
			out.copyOf(total)
		} catch (error: InvalidCipherTextException) {
			null
		}
	}

	internal fun hchacha20(key: ByteArray, input: ByteArray): ByteArray {
		fun word(bytes: ByteArray, at: Int) = (bytes[at].toInt() and 0xff) or ((bytes[at + 1].toInt() and 0xff) shl 8) or
			((bytes[at + 2].toInt() and 0xff) shl 16) or ((bytes[at + 3].toInt() and 0xff) shl 24)
		val x = IntArray(16)
		x[0] = 0x61707865; x[1] = 0x3320646e; x[2] = 0x79622d32; x[3] = 0x6b206574
		for (i in 0 until 8) x[4 + i] = word(key, i * 4)
		for (i in 0 until 4) x[12 + i] = word(input, i * 4)
		fun quarter(a: Int, b: Int, c: Int, d: Int) {
			x[a] += x[b]; x[d] = Integer.rotateLeft(x[d] xor x[a], 16)
			x[c] += x[d]; x[b] = Integer.rotateLeft(x[b] xor x[c], 12)
			x[a] += x[b]; x[d] = Integer.rotateLeft(x[d] xor x[a], 8)
			x[c] += x[d]; x[b] = Integer.rotateLeft(x[b] xor x[c], 7)
		}
		repeat(10) {
			quarter(0, 4, 8, 12); quarter(1, 5, 9, 13); quarter(2, 6, 10, 14); quarter(3, 7, 11, 15)
			quarter(0, 5, 10, 15); quarter(1, 6, 11, 12); quarter(2, 7, 8, 13); quarter(3, 4, 9, 14)
		}
		val out = ByteArray(32)
		for ((slot, index) in listOf(0, 1, 2, 3, 12, 13, 14, 15).withIndex()) {
			val v = x[index]
			for (b in 0 until 4) out[slot * 4 + b] = (v ushr (8 * b)).toByte()
		}
		return out
	}
}
