package dev.pshell.core

import dev.pshell.lib.link.LinkError
import dev.pshell.core.link.PcLink
import dev.pshell.core.link.Peer
import dev.pshell.core.link.Peers
import dev.pshell.lib.core.get
import dev.pshell.lib.core.str
import dev.pshell.lib.ui.Palette
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.RequestBody.Companion.toRequestBody
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files

/**
 * The link client against the real phone daemon (scripts/phone/pshell-phone),
 * started like scripts/phone/test_daemon.py does: a port and state of its
 * own, the app's test certificate written into its devices.json as if
 * features/peers.py had taken it from core. Skipped where the daemon or
 * its Python packages are missing.
 */
class LinkTest {
	private val root = generateSequence(File("").absoluteFile) { it.parentFile }.firstOrNull { File(it, "scripts/phone/pshell-phone").isFile }
	private lateinit var tmp: File
	private var daemon: Process? = null
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
	private val identity = TestIdentity("netcore link test")
	private var port = 0
	private val links = mutableListOf<PcLink>()

	@Before
	fun start() {
		assumeTrue("no checkout around", root != null)
		val python = runCatching { ProcessBuilder("python3", "-c", "import aiohttp, cryptography").start().waitFor() }.getOrDefault(1)
		assumeTrue("python3 with aiohttp and cryptography", python == 0)
		tmp = Files.createTempDirectory("netcore-link-test").toFile()
		port = ServerSocket(0).use { it.localPort }
		val state = File(tmp, "state/pshell").apply { mkdirs() }
		// clipboard off: the daemon would set this machine's real clipboard; no watch on Bluetooth
		File(state, "plugins.json").writeText("""{"watch": false, "phone": true, "phone-files": true, "phone-clipboard": false}""")
		File(state, "phone").mkdirs()
		val now = System.currentTimeMillis() / 1000
		File(state, "phone/devices.json").writeText(JsonArray(listOf(JsonObject(mapOf(
			"id" to JsonPrimitive(identity.fingerprint), "name" to JsonPrimitive("netcore"), "model" to JsonPrimitive("via pshell-core"),
			"cert" to JsonPrimitive(identity.pem), "paired" to JsonPrimitive(now), "seen" to JsonPrimitive(now), "via" to JsonPrimitive("core"),
		)))).toString())
		File(tmp, "cache/wal").mkdirs()
		File(tmp, "cache/wal/colors.json").writeText(
			"""{"wallpaper": "", "special": {"background": "#101010", "foreground": "#eeeeee"}, "colors": {${(0..15).joinToString(",") { "\"color$it\": \"#336699\"" }}}}""",
		)
		File(tmp, "run").mkdirs()
		File(tmp, "downloads").mkdirs()
		val builder = ProcessBuilder(File(root, "scripts/phone/pshell-phone").path).redirectErrorStream(true).redirectOutput(File(tmp, "daemon.log"))
		builder.environment().apply {
			put("XDG_STATE_HOME", File(tmp, "state").path)
			put("XDG_RUNTIME_DIR", File(tmp, "run").path)
			put("XDG_CACHE_HOME", File(tmp, "cache").path)
			put("XDG_CONFIG_HOME", File(tmp, "config").path)
			put("PSHELL_PHONE_PORT", port.toString())
			put("PSHELL_PHONE_DOWNLOADS", File(tmp, "downloads").path)
			put("PSHELL_KVM_FAKE", "1")
			put("PYTHONUNBUFFERED", "1")
			remove("WAYLAND_DISPLAY")
			remove("DISPLAY")
		}
		daemon = builder.start()
		val deadline = System.currentTimeMillis() + 15_000
		while (System.currentTimeMillis() < deadline) {
			if (File(state, "phone/cert.pem").isFile && runCatching { Socket("127.0.0.1", port).close() }.isSuccess) return
			if (daemon?.isAlive != true) fail("daemon died: " + File(tmp, "daemon.log").readText())
			Thread.sleep(50)
		}
		fail("daemon did not start: " + File(tmp, "daemon.log").readText())
	}

	@After
	fun stop() {
		links.forEach { it.stop() }
		scope.cancel()
		daemon?.let {
			it.destroy()
			if (!it.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) it.destroyForcibly()
		}
		if (::tmp.isInitialized) tmp.deleteRecursively()
	}

	private fun pc(): Peer {
		val pem = File(tmp, "state/pshell/phone/cert.pem").readText()
		return Peer("pc-device", "test pc", "pc", Peers.fingerprint(pem)!!, pem, listOf("127.0.0.1"), port, 1.0, 1.0)
	}

	private fun link(peer: Peer, who: TestIdentity = identity, topics: List<String> = listOf("theme", "plugins", "link")) =
		PcLink(peer, who, scope, "netcore test", topics).also { links.add(it) }

	@Test
	fun linksSubscribesCallsAndUploads() = runBlocking {
		val link = link(pc())
		link.start()
		assertTrue("linked", link.awaitLinked(15_000))

		// the wallpaper's colours become the palette
		val theme = withTimeout(5_000) { link.topic("theme").first { it is JsonObject } }
		assertEquals(Color(0xFF101010), Palette.fromTheme(theme)!!.bg)
		withTimeout(5_000) { link.topic("plugins").first { it is JsonObject } }
		assertEquals(true, link.on("phone-files"))
		assertEquals(false, link.on("phone-clipboard"))

		assertEquals("7", link.call("link", "ping", JsonObject(mapOf("echo" to JsonPrimitive(7))))["echo"].str)

		// a plugin that is off: refused by the daemon, not hanging
		try {
			link.call("clipboard", "set", JsonObject(mapOf("text" to JsonPrimitive("hello"))))
			fail("clipboard set went through with the plugin off")
		} catch (expected: LinkError) {
		}

		val name = "a b ü#?%.txt"
		val answer = link.upload(name, "hello pc".toRequestBody())
		val arrived = File(tmp, "downloads/$name")
		assertEquals(name, answer["name"].str)
		assertEquals("hello pc", arrived.readText())
	}

	@Test
	fun aPinThatDoesNotFitNeverLinks() = runBlocking {
		val wrong = pc().copy(cert = "0".repeat(64))
		val link = link(wrong)
		link.start()
		assertFalse(link.awaitLinked(3_000))
	}

	@Test
	fun aCertificateThePcDoesNotKnowIsRefused() = runBlocking {
		val link = link(pc(), TestIdentity("stranger"))
		link.start()
		assertFalse(link.awaitLinked(3_000))
	}
}
