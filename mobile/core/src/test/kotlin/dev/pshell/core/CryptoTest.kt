package dev.pshell.core

import dev.pshell.core.crypto.Box
import dev.pshell.core.crypto.RecoveryKey
import dev.pshell.core.crypto.Words
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

/** Vectors made with PyNaCl and scripts/sync/vault.py (see the comments). */
class CryptoTest {
	private val table: List<String> by lazy {
		// the same file the build copies into the assets
		val file = generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "scripts/sync/words.txt") }.first { it.exists() }
		Words.parse(file.readText())
	}

	private val secret = ByteArray(32) { it.toByte() }                 // PrivateKey(bytes(range(32)))
	private val public = "j0DFrbaPJWJK5bIU6nZ6bslNgp09e14a0bpvPiE4KF8="

	@Test
	fun wordsMatchThePc() {
		// vault.words(b64(bytes(range(32))))
		assertEquals(listOf("JACKE", "BAHN", "STIEFEL", "DORF", "KAKAO", "SEIL"), Words.of(table, ByteArray(32) { it.toByte() }))
		// vault.words(PrivateKey(bytes(range(32))).public_key)
		assertEquals(listOf("WOLF", "TURM", "MARMOR", "FELS", "ORBIT", "PILZ"), Words.of(table, Box.unb64(public)))
	}

	@Test
	fun publicKeyFromPrivate() {
		assertEquals(public, Box.b64(Box.publicOf(secret)))
	}

	@Test
	fun recoveryTextMatchesThePc() {
		// vault.recovery_text(PrivateKey(bytes(range(32))))
		val text = "AAAQ-EAYE-AUDA-OCAJ-BIFQ-YDIO-B4IB-CEQT-CQKR-MFYY-DENB-WHA5-DYPQ"
		assertEquals(text, RecoveryKey.text(secret))
		assertArrayEquals(secret, RecoveryKey.parse(text))
		assertArrayEquals(secret, RecoveryKey.parse(text.lowercase().replace("-", " ")))
		assertNull(RecoveryKey.parse("AAAQ-EAYE"))
		val random = Box.randomBytes(32)
		assertArrayEquals(random, RecoveryKey.parse(RecoveryKey.text(random)))
	}

	@Test
	fun sealIsLibsodiumsSealedBox() {
		// esk = bytes(range(32, 64)), nonce = blake2b(epk + pk, 24), crypto_box(bytes(range(100, 132)), nonce, pk, esk)
		val expected = "NYBy1jZYgNGu6jKa35EhODhR7SGijjt16WXQ0s0WYlQ3vAcIKegOmBtOe2rE+uwC4Tq2+bizRgW5J6cfsnBGcErs4kk+ryry0DPTVeaDDhA="
		val message = ByteArray(32) { (100 + it).toByte() }
		val sealed = Box.seal(message, Box.unb64(public), ByteArray(32) { (32 + it).toByte() })
		assertEquals(expected, Box.b64(sealed))
		assertArrayEquals(message, Box.open(sealed, secret))
	}

	@Test
	fun opensWhatPyNaClSealed() {
		// SealedBox(PrivateKey(bytes(range(32))).public_key).encrypt(b"hello vault key 0123456789abcdef")
		val sealed = Box.unb64("rNlH6lj7vG7zh1Wj/mGfdBtpTBzsAUSeYEjF+IFqbGBG8IHuCc288FNw0eD9lmsYt5OwbIj3scezQYcmmZOR6LafkntTa08Ac6SPVu2nP0U=")
		assertEquals("hello vault key 0123456789abcdef", Box.open(sealed, secret)!!.toString(Charsets.UTF_8))
		// changed or for another key: nothing
		sealed[60] = (sealed[60].toInt() xor 1).toByte()
		assertNull(Box.open(sealed, secret))
		assertNull(Box.open(Box.seal(ByteArray(32), Box.unb64(public)), Box.keyPair().secret))
	}

	@Test
	fun roundTrip() {
		val pair = Box.keyPair()
		val key = Box.randomBytes(32)
		assertArrayEquals(key, Box.open(Box.seal(key, pair.public), pair.secret))
	}
}
