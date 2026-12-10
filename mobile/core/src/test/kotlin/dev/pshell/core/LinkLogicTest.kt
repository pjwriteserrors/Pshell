package dev.pshell.core

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import dev.pshell.core.link.LinkIdentity
import dev.pshell.core.link.Peers
import dev.pshell.core.link.Protocol
import dev.pshell.lib.core.get
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import dev.pshell.lib.ui.Palette
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.util.Date

/** A link identity with a plain key, as the Android Keystore would make it. */
class TestIdentity(name: String = "netcore test") : LinkIdentity {
	override val certificate: X509Certificate
	override val privateKey: PrivateKey

	init {
		val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
		val subject = X500Name("CN=$name")
		val now = System.currentTimeMillis()
		val holder = JcaX509v3CertificateBuilder(subject, BigInteger(64, SecureRandom()), Date(now - 86_400_000L), Date(now + 86_400_000L * 365), subject, pair.public)
			.build(JcaContentSignerBuilder("SHA256withECDSA").build(pair.private))
		certificate = JcaX509CertificateConverter().getCertificate(holder)
		privateKey = pair.private
	}
}

class PeersTest {
	private val pc = TestIdentity("pc")
	private val laptop = TestIdentity("laptop")

	private fun peer(device: String, kind: String, identity: TestIdentity, cert: String = identity.fingerprint, seen: Double = 0.0, addresses: List<String> = listOf("192.168.178.20")) =
		JsonObject(mapOf(
			"device" to JsonPrimitive(device), "name" to JsonPrimitive(device), "kind" to JsonPrimitive(kind), "cert" to JsonPrimitive(cert),
			"pem" to JsonPrimitive(identity.pem), "addresses" to JsonArray(addresses.map(::JsonPrimitive)), "port" to JsonPrimitive(47700),
			"updated" to JsonPrimitive(1.0), "last_seen" to JsonPrimitive(seen),
		))

	private fun list(vararg peers: JsonObject) = JsonObject(mapOf("peers" to JsonArray(peers.toList())))

	@Test
	fun fingerprintIsSha256OfTheDer() {
		assertEquals(pc.fingerprint, Peers.fingerprint(pc.pem))
		assertEquals(64, pc.fingerprint.length)
		assertNull(Peers.fingerprint("not a certificate"))
		assertNull(Peers.fingerprint("-----BEGIN CERTIFICATE-----\n!!!\n-----END CERTIFICATE-----\n"))
	}

	@Test
	fun aPemThatIsNotTheCertificateItClaimsIsIgnored() {
		val found = Peers.pcs(list(peer("iseeu", "pc", pc), peer("forged", "pc", laptop, cert = pc.fingerprint)))
		assertEquals(listOf("iseeu"), found.map { it.device })
	}

	@Test
	fun onlyPcsAndLaptopsWithAnAddressAndNotThisDevice() {
		val found = Peers.pcs(list(
			peer("iseeu", "pc", pc), peer("cogi", "laptop", laptop), peer("phone", "phone", TestIdentity()),
			peer("me", "pc", TestIdentity()), peer("nowhere", "pc", TestIdentity(), addresses = emptyList()),
		), self = "me")
		assertEquals(setOf("iseeu", "cogi"), found.map { it.device }.toSet())
		// upper case and colons in the fingerprint are the same certificate
		val colons = pc.fingerprint.uppercase().chunked(2).joinToString(":")
		assertEquals(1, Peers.pcs(list(peer("iseeu", "pc", pc, cert = colons))).size)
	}

	@Test
	fun preferredIsTheLinkedOneSeenLast() {
		val found = Peers.pcs(list(peer("iseeu", "pc", pc, seen = 100.0), peer("cogi", "laptop", laptop, seen = 200.0)))
		assertEquals("cogi", Peers.preferred(found, emptySet())?.device)
		assertEquals("iseeu", Peers.preferred(found, setOf("iseeu"))?.device)
		assertEquals("cogi", Peers.preferred(found, setOf("iseeu", "cogi"))?.device)
		assertNull(Peers.preferred(emptyList(), emptySet()))
	}

	@Test
	fun savedListComesBackVerified() {
		val found = Peers.pcs(list(peer("iseeu", "pc", pc)))
		assertEquals(found, Peers.load(Peers.save(found)))
		assertEquals(emptyList<Any>(), Peers.load("garbage"))
	}
}

class ProtocolTest {
	@Test
	fun outgoingFrames() {
		val hello = parseJson(Protocol.hello("Pixel", "Pixel 9", 36))
		assertEquals("hello", hello["type"].str)
		assertEquals("1", hello["version"].str)
		assertEquals("Pixel", hello["name"].str)
		val sub = parseJson(Protocol.sub(listOf("session", "theme")))
		assertEquals("sub", sub["type"].str)
		assertEquals(JsonArray(listOf(JsonPrimitive("session"), JsonPrimitive("theme"))), sub["topics"])
		val call = parseJson(Protocol.call("c1", "clipboard", "set", JsonObject(mapOf("text" to JsonPrimitive("hi"))), 15))
		assertEquals("call", call["type"].str)
		assertEquals("c1", call["id"].str)
		assertEquals("clipboard", call["topic"].str)
		assertEquals("set", call["action"].str)
		assertEquals("hi", call["args"]["text"].str)
		assertEquals("15", call["timeout"].str)
		val refusal = parseJson(Protocol.unknownAction(JsonPrimitive(7)))
		assertEquals("result", refusal["type"].str)
		assertEquals("7", refusal["id"].str)
		assertEquals("false", refusal["ok"].str)
		assertEquals("unknown-action", refusal["error"]["code"].str)
	}

	@Test
	fun filesFromThePc() {
		val call = Protocol.decode("""{"type":"call","id":"h4","topic":"phone.files","action":"receive","args":{"name":"a.zip","size":18,"url":"https://0123456789abcdef.pc.pshell/blob/abc"}}""")
		assertTrue(call is Protocol.Incoming.Call)
		call as Protocol.Incoming.Call
		assertEquals("receive", call.action)
		assertEquals("a.zip", call.args["name"].str)
		val ok = parseJson(Protocol.ok(call.id, JsonObject(mapOf("taken" to JsonPrimitive("files")))))
		assertEquals("h4", ok["id"].str)
		assertEquals("true", ok["ok"].str)
		assertEquals("files", ok["data"]["taken"].str)
		val url = Protocol.uploadUrl("10.0.0.2", 47700, "a b.pdf", mapOf("ticket" to "t&1", "dir" to "/etc", "shelf" to ""))
		assertEquals("t&1", url.queryParameter("ticket"))
		assertEquals(null, url.queryParameter("dir"))
		assertEquals(null, url.queryParameter("shelf"))
		assertEquals("/upload/a%20b.pdf", url.encodedPath)
	}

	@Test
	fun incomingFrames() {
		assertEquals(Protocol.Incoming.Hello("iseeu", "ab", listOf("192.168.178.20", "10.8.0.3")),
			Protocol.decode("""{"type":"hello","version":1,"name":"iseeu","id":"ab","addresses":["192.168.178.20","","10.8.0.3"]}"""))
		val state = Protocol.decode("""{"type":"state","topic":"session","data":{"locked":true}}""") as Protocol.Incoming.State
		assertEquals("session", state.topic)
		assertEquals("true", state.data["locked"].str)
		assertNull((Protocol.decode("""{"type":"state","topic":"theme","data":null}""") as Protocol.Incoming.State).data)
		assertEquals(Protocol.Incoming.Result("c2", true, JsonObject(mapOf("time" to JsonPrimitive(5))), "", ""),
			Protocol.decode("""{"type":"result","id":"c2","ok":true,"data":{"time":5}}"""))
		assertEquals(Protocol.Incoming.Result("c3", false, null, "plugin-off", "clipboard"),
			Protocol.decode("""{"type":"result","id":"c3","ok":false,"error":{"code":"plugin-off","message":"clipboard"}}"""))
		assertEquals(Protocol.Incoming.Event("files", "received", JsonObject(emptyMap())), Protocol.decode("""{"type":"event","topic":"files","name":"received","data":{}}"""))
		assertEquals(Protocol.Incoming.Call(JsonPrimitive("h1"), "phone.find", "ring"), Protocol.decode("""{"type":"call","id":"h1","topic":"phone.find","action":"ring","args":{}}"""))
		assertEquals(Protocol.Incoming.Cancel("h1"), Protocol.decode("""{"type":"cancel","id":"h1"}"""))
		assertNull(Protocol.decode("""{"type":"what"}"""))
		assertNull(Protocol.decode("not json"))
		assertNull(Protocol.decode("[1,2]"))
	}

	@Test
	fun uploadUrlEscapesTheName() {
		assertEquals("https://192.168.178.20:47700/upload/Photo%201.jpg", Protocol.uploadUrl("192.168.178.20", 47700, "Photo 1.jpg").toString())
		assertEquals("https://10.8.0.3:47700/upload/a%23b%3Fc%25d%C3%BC.txt", Protocol.uploadUrl("10.8.0.3", 47700, "a#b?c%dü.txt").toString())
		// no folders, nothing hidden, never empty
		assertEquals("https://10.8.0.3:47700/upload/passwd", Protocol.uploadUrl("10.8.0.3", 47700, "../../etc/passwd").toString())
		assertEquals("profile", Protocol.safeName(".profile"))
		assertEquals("file", Protocol.safeName(""))
		assertEquals("file", Protocol.safeName("dir/"))
		assertEquals("https://[fe80::1]:47700/upload/x", Protocol.uploadUrl("fe80::1", 47700, "x").toString())
		assertEquals("https://192.168.178.20:47700/link", Protocol.linkUrl("192.168.178.20", 47700).toString())
	}
}

class ThemePaletteTest {
	/** what features/core.py publishes from ~/.cache/wal/colors.json */
	private val theme = parseJson("""
		{"background": "#110E0C", "foreground": "#F5EDE7",
		 "colors": ["#171411", "#ED7E52", "#76BB78", "#F1AB36", "#729BE5", "#D387C2", "#2DC4CC", "#CCC2BB",
		            "#4F4A47", "#FF9971", "#84D487", "#FFC671", "#86B1FF", "#EF99DC", "#29DEE6", "#F5EDE7"],
		 "wallpaper": null}
	""")

	@Test
	fun parsesHex() {
		assertEquals(Color(0xFF110E0C), Palette.parse("#110E0C"))
		assertEquals(Color(0x80FFFFFF), Palette.parse("#80ffffff"))
		assertNull(Palette.parse("#12"))
		assertNull(Palette.parse("red"))
	}

	@Test
	fun derivesFromTheWallpaper() {
		val palette = Palette.fromTheme(theme)
		assertNotNull(palette)
		palette!!
		assertEquals(Color(0xFF110E0C), palette.bg)
		assertEquals(Color(0xFFF5EDE7), palette.fg)
		assertTrue(palette.dark)
		// the accent reads on the background, the slots keep their colour family
		assertTrue(Palette.contrast(palette.primary, palette.bg) >= 3.2f)
		for (color in listOf(palette.red, palette.green, palette.amber, palette.blue, palette.pink, palette.cyan)) assertTrue(Palette.contrast(color, palette.bg) >= 3.0f)
		assertTrue(palette.red.red > palette.red.blue)
		assertTrue(palette.blue.blue > palette.blue.red)
		// surfaces are the foreground tinted over the background, lighter step by step
		assertTrue(palette.surface.luminance() > palette.bg.luminance())
		assertTrue(palette.surface3.luminance() > palette.surface.luminance())
		assertFalse(palette == Palette.Default)
	}

	@Test
	fun lightWallpaperDarkensTheAccent() {
		val light = Palette.fromTheme(parseJson("""{"background":"#FAF7F2","foreground":"#1A1714","colors":["#FAF7F2","#F5C6B5","#D0F0C0","#FFF1B0","#C0D8FF","#F0C8F0","#C0F0F0","#333333"]}"""))!!
		assertFalse(light.dark)
		assertTrue(Palette.contrast(light.primary, light.bg) >= 3.2f)
	}

	@Test
	fun nothingUsableIsNull() {
		assertNull(Palette.fromTheme(null))
		assertNull(Palette.fromTheme(JsonNull))
		assertNull(Palette.fromTheme(parseJson("""{"background":"nope","foreground":"#ffffff","colors":[]}""")))
	}
}
