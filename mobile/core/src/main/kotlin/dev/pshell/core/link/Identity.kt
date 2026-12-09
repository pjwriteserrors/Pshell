package dev.pshell.core.link

import java.net.Socket
import java.security.MessageDigest
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Base64
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

/** The app's link certificate and its private key (Android Keystore in the app, a plain key in the tests). */
interface LinkIdentity {
	val certificate: X509Certificate
	val privateKey: PrivateKey

	val fingerprint: String get() = fingerprint(certificate)

	val pem: String
		get() = "-----BEGIN CERTIFICATE-----\n" +
			Base64.getEncoder().encodeToString(certificate.encoded).chunked(64).joinToString("\n") +
			"\n-----END CERTIFICATE-----\n"

	/** Presents the certificate to the PC. */
	fun keyManager(): X509ExtendedKeyManager = object : X509ExtendedKeyManager() {
		override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) = ALIAS
		override fun chooseEngineClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, engine: SSLEngine?) = ALIAS
		override fun getCertificateChain(alias: String?) = arrayOf(certificate)
		override fun getPrivateKey(alias: String?) = privateKey
		override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?) = arrayOf(ALIAS)
		override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?): Array<String>? = null
		override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?): String? = null
	}

	/** TLS towards one PC: this certificate out, only [pin] trusted in. */
	fun context(pin: Pin): SSLContext = SSLContext.getInstance("TLS").apply { init(arrayOf(keyManager()), arrayOf(pin), null) }

	companion object {
		const val ALIAS = "netcore-link"

		fun fingerprint(certificate: X509Certificate): String =
			MessageDigest.getInstance("SHA-256").digest(certificate.encoded).joinToString("") { "%02x".format(it) }
	}
}

/** Trusts one certificate, the one core listed for that PC; no name check. */
class Pin(private val fingerprint: String) : X509TrustManager {
	override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
		val leaf = chain?.firstOrNull() ?: throw CertificateException("No certificate")
		if (!MessageDigest.isEqual(LinkIdentity.fingerprint(leaf).toByteArray(), fingerprint.lowercase().toByteArray()))
			throw CertificateException("Not the PC core listed")
	}

	override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = throw CertificateException()
	override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}
