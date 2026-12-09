package dev.pshell.core.link

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.Date
import javax.security.auth.x500.X500Principal

/**
 * The app's link certificate: a P-256 key made inside the Android Keystore
 * (it never leaves it) with a self-signed certificate, separate from the
 * phone app's. Core passes the certificate on to the PCs (`PUT /api/peers/self`).
 */
object KeystoreIdentity : LinkIdentity {
	private val store: KeyStore by lazy { KeyStore.getInstance("AndroidKeyStore").apply { load(null) } }

	/** made now (not found in the Keystore before) */
	@Volatile var fresh = false
		private set

	override val certificate: X509Certificate
		@Synchronized get() {
			if (!store.containsAlias(LinkIdentity.ALIAS)) generate()
			return store.getCertificate(LinkIdentity.ALIAS) as X509Certificate
		}

	override val privateKey: PrivateKey
		get() {
			certificate
			return store.getKey(LinkIdentity.ALIAS, null) as PrivateKey
		}

	private fun generate() {
		val random = SecureRandom()
		val spec = KeyGenParameterSpec.Builder(LinkIdentity.ALIAS, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY)
			.setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
			.setDigests(KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256, KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512)
			.setCertificateSubject(X500Principal("CN=netcore ${BigInteger(48, random).toString(16)}"))
			.setCertificateSerialNumber(BigInteger(64, random))
			.setCertificateNotBefore(Date(System.currentTimeMillis() - 86_400_000L))
			.setCertificateNotAfter(Date(System.currentTimeMillis() + 30L * 365 * 86_400_000L))
			.build()
		KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore").apply { initialize(spec) }.generateKeyPair()
		fresh = true
	}
}
