package dev.pshell.lib.core

import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import java.net.InetSocketAddress

class DeviceApiTest {
	private lateinit var server: HttpServer
	private var seen = mutableListOf<String>()

	@Before
	fun start() {
		server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
		server.createContext("/") { exchange ->
			val auth = exchange.requestHeaders.getFirst("Authorization").orEmpty()
			val body = exchange.requestBody.readBytes().decodeToString()
			seen += "${exchange.requestMethod} ${exchange.requestURI} $auth $body"
			val (status, answer) = if (auth == "Bearer good") 200 to """{"ok": true}""" else 401 to """{"error": "No", "code": "auth"}"""
			val bytes = answer.toByteArray()
			exchange.sendResponseHeaders(status, bytes.size.toLong())
			exchange.responseBody.use { it.write(bytes) }
		}
		server.start()
	}

	@After
	fun stop() = server.stop(0)

	private fun base() = "http://127.0.0.1:${server.address.port}"

	@Test
	fun callsAsTheDevice() = runBlocking {
		val api = DeviceApi({ base() }, { "good" })
		assertEquals(true, api.call("POST", "/api/x", JsonObject(mapOf("a" to JsonPrimitive(1))))["ok"].bool)
		assertEquals("POST /api/x Bearer good {\"a\":1}", seen.single())
	}

	@Test
	fun refusedIsAnApiError() = runBlocking {
		try {
			DeviceApi({ base() }, { "bad" }).call("GET", "/api/x")
			fail()
		} catch (error: ApiError) {
			assertEquals(401, error.status)
			assertEquals("auth", error.code)
		}
	}

	@Test
	fun noCoreNoTokenNoCall() = runBlocking {
		try {
			DeviceApi({ null }, { "good" }).call("GET", "/api/x")
			fail()
		} catch (error: ApiError) {
			assertEquals(0, error.status)
		}
		try {
			DeviceApi({ base() }, { null }).call("GET", "/api/x")
			fail()
		} catch (error: ApiError) {
			assertEquals("no_device", error.code)
		}
		assertEquals(0, seen.size)
	}
}
