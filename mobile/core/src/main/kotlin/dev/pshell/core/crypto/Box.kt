package dev.pshell.core.crypto

import org.bouncycastle.crypto.digests.Blake2bDigest
import org.bouncycastle.crypto.engines.XSalsa20Engine
import org.bouncycastle.crypto.macs.Poly1305
import org.bouncycastle.crypto.params.KeyParameter
import org.bouncycastle.crypto.params.ParametersWithIV
import org.bouncycastle.math.ec.rfc7748.X25519
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64

/**
 * libsodium's sealed box (`crypto_box_seal`, what PyNaCl's SealedBox and
 * scripts/sync/vault.py use): an ephemeral X25519 key, the nonce
 * BLAKE2b-24(epk ‖ pk), then crypto_box (HSalsa20 over the shared secret,
 * XSalsa20-Poly1305). The output is epk ‖ mac ‖ ciphertext.
 */
object Box {
	private val random = SecureRandom()

	class KeyPair(val secret: ByteArray) {
		val public: ByteArray = publicOf(secret)
	}

	fun keyPair(): KeyPair = KeyPair(randomBytes(32))

	fun randomBytes(size: Int) = ByteArray(size).also { random.nextBytes(it) }

	/** crypto_scalarmult_base: the public half of a private key. */
	fun publicOf(secret: ByteArray): ByteArray {
		require(secret.size == 32) { "A key is 32 bytes" }
		return ByteArray(32).also { X25519.scalarMultBase(secret, 0, it, 0) }
	}

	fun seal(message: ByteArray, recipient: ByteArray): ByteArray = seal(message, recipient, randomBytes(32))

	/** The sealed box with a given ephemeral key (deterministic, for the tests). */
	internal fun seal(message: ByteArray, recipient: ByteArray, ephemeral: ByteArray): ByteArray {
		require(recipient.size == 32) { "A public key is 32 bytes" }
		val epk = publicOf(ephemeral)
		val nonce = nonce(epk, recipient)
		val key = boxKey(ephemeral, recipient) ?: throw IllegalArgumentException("Not a usable public key")
		return epk + secretbox(message, nonce, key)
	}

	/** The message, or null when the box is not for this key or was changed. */
	fun open(sealed: ByteArray, secret: ByteArray): ByteArray? {
		if (sealed.size < 48) return null
		val epk = sealed.copyOfRange(0, 32)
		val nonce = nonce(epk, publicOf(secret))
		val key = boxKey(secret, epk) ?: return null
		return secretboxOpen(sealed.copyOfRange(32, sealed.size), nonce, key)
	}

	private fun nonce(epk: ByteArray, pk: ByteArray): ByteArray {
		val digest = Blake2bDigest(192)
		digest.update(epk, 0, 32)
		digest.update(pk, 0, 32)
		return ByteArray(24).also { digest.doFinal(it, 0) }
	}

	/** crypto_box_beforenm: HSalsa20(X25519(sk, pk), 0); null for a weak key. */
	private fun boxKey(secret: ByteArray, public: ByteArray): ByteArray? {
		val shared = ByteArray(32)
		if (!X25519.calculateAgreement(secret, 0, public, 0, shared, 0)) return null
		return hsalsa20(shared, ByteArray(16))
	}

	private fun stream(nonce: ByteArray, key: ByteArray) = XSalsa20Engine().apply { init(true, ParametersWithIV(KeyParameter(key), nonce)) }

	private fun mac(key: ByteArray, data: ByteArray): ByteArray {
		val poly = Poly1305()
		poly.init(KeyParameter(key))
		poly.update(data, 0, data.size)
		return ByteArray(16).also { poly.doFinal(it, 0) }
	}

	private fun secretbox(message: ByteArray, nonce: ByteArray, key: ByteArray): ByteArray {
		val engine = stream(nonce, key)
		val polyKey = ByteArray(32).also { engine.processBytes(ByteArray(32), 0, 32, it, 0) }
		val cipher = ByteArray(message.size).also { engine.processBytes(message, 0, message.size, it, 0) }
		return mac(polyKey, cipher) + cipher
	}

	private fun secretboxOpen(boxed: ByteArray, nonce: ByteArray, key: ByteArray): ByteArray? {
		if (boxed.size < 16) return null
		val engine = stream(nonce, key)
		val polyKey = ByteArray(32).also { engine.processBytes(ByteArray(32), 0, 32, it, 0) }
		val cipher = boxed.copyOfRange(16, boxed.size)
		if (!MessageDigest.isEqual(mac(polyKey, cipher), boxed.copyOfRange(0, 16))) return null
		return ByteArray(cipher.size).also { engine.processBytes(cipher, 0, cipher.size, it, 0) }
	}

	internal fun hsalsa20(key: ByteArray, input: ByteArray): ByteArray {
		fun word(bytes: ByteArray, at: Int) = (bytes[at].toInt() and 0xff) or ((bytes[at + 1].toInt() and 0xff) shl 8) or
			((bytes[at + 2].toInt() and 0xff) shl 16) or ((bytes[at + 3].toInt() and 0xff) shl 24)
		val x = IntArray(16)
		x[0] = 0x61707865; x[5] = 0x3320646e; x[10] = 0x79622d32; x[15] = 0x6b206574
		for (i in 0 until 4) {
			x[1 + i] = word(key, i * 4)
			x[11 + i] = word(key, 16 + i * 4)
			x[6 + i] = word(input, i * 4)
		}
		fun quarter(a: Int, b: Int, c: Int, d: Int) {
			x[b] = x[b] xor Integer.rotateLeft(x[a] + x[d], 7)
			x[c] = x[c] xor Integer.rotateLeft(x[b] + x[a], 9)
			x[d] = x[d] xor Integer.rotateLeft(x[c] + x[b], 13)
			x[a] = x[a] xor Integer.rotateLeft(x[d] + x[c], 18)
		}
		repeat(10) {
			quarter(0, 4, 8, 12); quarter(5, 9, 13, 1); quarter(10, 14, 2, 6); quarter(15, 3, 7, 11)
			quarter(0, 1, 2, 3); quarter(5, 6, 7, 4); quarter(10, 11, 8, 9); quarter(15, 12, 13, 14)
		}
		val out = ByteArray(32)
		listOf(0, 5, 10, 15, 6, 7, 8, 9).forEachIndexed { index, w ->
			for (b in 0 until 4) out[index * 4 + b] = (x[w] ushr (8 * b)).toByte()
		}
		return out
	}

	fun b64(data: ByteArray): String = Base64.getEncoder().encodeToString(data)

	fun unb64(text: String): ByteArray = Base64.getDecoder().decode(text.trim())
}

/** The six words both devices show for a device key (vault.py `words`). */
object Words {
	fun of(table: List<String>, public: ByteArray): List<String> {
		require(table.size == 256) { "The word list has 256 words" }
		return MessageDigest.getInstance("SHA-256").digest(public).take(6).map { table[it.toInt() and 0xff] }
	}

	fun parse(text: String): List<String> = text.split(Regex("\\s+")).filter { it.isNotEmpty() }
}

/** The recovery key as text: base32 of the private key in groups of four (vault.py `recovery_text`). */
object RecoveryKey {
	private const val ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZ234567"

	fun text(secret: ByteArray): String = base32(secret).chunked(4).joinToString("-")

	/** The private key, or null when the text is no recovery key. */
	fun parse(text: String): ByteArray? {
		val raw = text.uppercase().filter { it.isLetterOrDigit() }
		val data = unbase32(raw) ?: return null
		return data.takeIf { it.size == 32 }
	}

	fun base32(data: ByteArray): String {
		val out = StringBuilder()
		var buffer = 0
		var bits = 0
		for (byte in data) {
			buffer = (buffer shl 8) or (byte.toInt() and 0xff)
			bits += 8
			while (bits >= 5) {
				out.append(ALPHABET[(buffer ushr (bits - 5)) and 31])
				bits -= 5
			}
		}
		if (bits > 0) out.append(ALPHABET[(buffer shl (5 - bits)) and 31])
		return out.toString()
	}

	fun unbase32(text: String): ByteArray? {
		val out = java.io.ByteArrayOutputStream()
		var buffer = 0
		var bits = 0
		for (char in text) {
			val value = ALPHABET.indexOf(char)
			if (value < 0) return null
			buffer = (buffer shl 5) or value
			bits += 5
			if (bits >= 8) {
				out.write((buffer ushr (bits - 8)) and 0xff)
				bits -= 8
			}
		}
		return out.toByteArray()
	}
}
