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
		File(state, "plugins.json").writeText("""{"watch": false, "phone": true, "phone-files": true, "phone-clipboard": false, "phone-find": true, "phone-status": true, "phone-telephony": true}""")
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

	/** A line-per-message client on the daemon's unix socket, like the shell or phonectl. */
	private class Local(socket: File, role: String) : AutoCloseable {
		private val channel = java.nio.channels.SocketChannel.open(java.net.UnixDomainSocketAddress.of(socket.toPath()))
		private val writer = java.nio.channels.Channels.newWriter(channel, "UTF-8")
		private val lines = java.util.concurrent.LinkedBlockingQueue<String>()

		init {
			val reader = java.nio.channels.Channels.newReader(channel, "UTF-8").buffered()
			Thread { runCatching { while (true) lines.put(reader.readLine() ?: break) } }.apply { isDaemon = true }.start()
			send("""{"type":"hello","role":"$role"}""")
		}

		fun send(line: String) {
			writer.write(line + "\n")
			writer.flush()
		}

		/** The next message [match] accepts within 10 s; the others are skipped. */
		fun next(match: (JsonObject) -> Boolean): JsonObject {
			val deadline = System.currentTimeMillis() + 10_000
			while (true) {
				val left = deadline - System.currentTimeMillis()
				val line = (if (left > 0) lines.poll(left, java.util.concurrent.TimeUnit.MILLISECONDS) else null) ?: throw AssertionError("no such message in time")
				val message = dev.pshell.lib.core.parseJson(line) as? JsonObject ?: continue
				if (match(message)) return message
			}
		}

		override fun close() = channel.close()
	}

	@Test
	fun answersCallsPublishesAndEmits() = runBlocking {
		val cancelled = kotlinx.coroutines.CompletableDeferred<Boolean>()
		val link = PcLink(pc(), identity, scope, "netcore test", listOf("plugins"), calls = { _, call ->
			when ("${call.topic}.${call.action}") {
				"phone.ask.ask" -> JsonObject(mapOf("action" to JsonPrimitive("yes"), "title" to call.args["title"]!!))
				"phone.find.ring" -> try {
					kotlinx.coroutines.awaitCancellation()
				} finally {
					cancelled.complete(true)
				}
				"phone.find.stop" -> throw LinkError("not-ringing", "Nothing rings")
				else -> null
			}
		}, own = { mapOf("phone.status" to JsonObject(mapOf("battery" to JsonPrimitive(42)))) }).also { links.add(it) }
		link.start()
		assertTrue("linked", link.awaitLinked(15_000))
		val socket = File(tmp, "run/pshell/phone.sock")
		Local(socket, "cli").use { cli ->
			// the phone's own topic, sent on linking
			cli.send("""{"type":"sub","topics":["phone.status"]}""")
			val status = cli.next { it["type"].str == "state" && it["topic"].str == "phone.status" }
			assertEquals("42", status["data"]["battery"].str)

			// a call answered by the app
			cli.send("""{"type":"call","id":"q1","topic":"phone.ask","action":"ask","args":{"title":"Go?"}}""")
			val asked = cli.next { it["type"].str == "result" && it["id"].str == "q1" }
			assertEquals("true", asked["ok"].str)
			assertEquals("yes", asked["data"]["action"].str)
			assertEquals("Go?", asked["data"]["title"].str)

			// a LinkError keeps its code; a call the app does not know is unknown-action
			cli.send("""{"type":"call","id":"q2","topic":"phone.find","action":"stop","args":{}}""")
			assertEquals("not-ringing", cli.next { it["id"].str == "q2" }["error"]["code"].str)
			cli.send("""{"type":"call","id":"q3","topic":"phone.notifications","action":"sync","args":{}}""")
			assertEquals("unknown-action", cli.next { it["id"].str == "q3" }["error"]["code"].str)

			// one that waits: the PC gives up, cancels, and the app stops answering it
			cli.send("""{"type":"call","id":"q4","topic":"phone.find","action":"ring","args":{},"timeout":1}""")
			assertEquals("timeout", cli.next { it["id"].str == "q4" }["error"]["code"].str)
			assertTrue(withTimeout(5_000) { cancelled.await() })
		}
		// an event of the phone reaches the shell
		Local(socket, "shell").use { shell ->
			Thread.sleep(300)
			assertTrue(link.send(dev.pshell.core.link.Protocol.event("phone.telephony", "call", JsonObject(mapOf("state" to JsonPrimitive("ringing"))))))
			val event = shell.next { it["type"].str == "event" && it["topic"].str == "phone.telephony" }
			assertEquals("ringing", event["data"]["state"].str)
			assertEquals(identity.fingerprint, event["device"].str)
		}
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
