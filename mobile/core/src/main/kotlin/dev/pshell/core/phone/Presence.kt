package dev.pshell.core.phone

import dev.pshell.core.App
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonElement
import dev.pshell.lib.core.get
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import okhttp3.CookieJar
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * One quiet events socket to core with the device token, open while the
 * link service runs: core counts the phone online while it is open. Nothing
 * comes over it (`quiet=1`) but the pong to the ping every 50 s, core's
 * word where the user is (`kinds=presence`, [where]; null while the socket
 * is down), that an idea's mockup is ready (`idea`, netcore's Ideas) and the
 * member's reminder events, passed on to the Calendar app
 * ([App.passReminderEvent]); a pong that does not come drops it, and it comes back with a
 * backoff and at once when a network comes back ([kick]).
 */
class Presence(private val app: App, private val scope: CoroutineScope) {
	private val client = app.core.http.newBuilder()
		.cookieJar(CookieJar.NO_COOKIES)
		.pingInterval(0, TimeUnit.SECONDS)
		.readTimeout(0, TimeUnit.SECONDS)
		.build()
	private val kicks = Channel<Unit>(Channel.CONFLATED)

	/** core's last `presence` event ({atPc, atPhone, watch, quiet, where}), null while not linked */
	val where = MutableStateFlow<JsonElement?>(null)

	/** the socket is open (a word to core now reaches it, and its answer comes back here) */
	val open = MutableStateFlow(false)
	private var job: Job? = null

	fun start() {
		if (job?.isActive == true) return
		job = scope.launch { run() }
	}

	fun stop() {
		job?.cancel()
		job = null
	}

	/** A network came back: connect now, or check the open socket now. */
	fun kick() {
		kicks.trySend(Unit)
	}

	private suspend fun run() {
		var wait = BACKOFF
		var fresh = false
		while (scope.isActive) {
			val token = app.core.deviceToken
			val address = if (token == null) null else (if (fresh) null else app.core.base.value) ?: app.core.find()
			if (token == null || address == null) {
				pause(if (token == null) NO_TOKEN else wait)
				wait = (wait * 2).coerceAtMost(MAX_BACKOFF)
				fresh = true
				continue
			}
			val result = connect(address, token)
			if (result.opened) wait = BACKOFF
			// a refused token waits long; it may be rotated in the app
			pause(if (result.refused) NO_TOKEN else wait)
			wait = (wait * 2).coerceAtMost(MAX_BACKOFF)
			fresh = !result.opened
		}
	}

	private class Result(val opened: Boolean, val refused: Boolean)

	private suspend fun connect(address: String, token: String): Result {
		val closed = CompletableDeferred<Unit>()
		val pongs = Channel<Unit>(Channel.CONFLATED)
		val opened = AtomicBoolean(false)
		val refused = AtomicBoolean(false)
		val request = Request.Builder().url(app.core.websocketUrl(address) + "?quiet=1&kinds=presence,idea")
			.header("Authorization", "Bearer $token").build()
		val socket = client.newWebSocket(request, object : WebSocketListener() {
			override fun onOpen(webSocket: WebSocket, response: Response) {
				opened.set(true)
				open.value = true
			}

			override fun onMessage(webSocket: WebSocket, text: String) {
				if (text.contains("\"pong\"")) pongs.trySend(Unit)
				else if (text.contains("\"type\": \"reminder") || text.contains("\"type\":\"reminder")) app.passReminderEvent(text)
				else if (text.contains("\"presence\"")) runCatching { parseJson(text) }.getOrNull()?.takeIf { it["type"].str == "presence" }?.let { where.value = it }
				// a mockup of an idea is ready (netcore's Ideas)
				else if (text.contains("\"idea\"")) runCatching { parseJson(text) }.getOrNull()?.takeIf { it["type"].str == "idea" }?.let { app.ideas.onEvent(it) }
			}

			override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
				webSocket.close(1000, null)
			}

			override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
				closed.complete(Unit)
			}

			override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
				refused.set(response?.code == 401 || response?.code == 403)
				closed.complete(Unit)
			}
		})
		try {
			while (!closed.isCompleted) {
				// the ping every 50 s, or at once when kicked
				val done = withTimeoutOrNull(PING) {
					select {
						closed.onAwait { true }
						kicks.onReceive { false }
					}
				} ?: false
				if (done) break
				pongs.tryReceive()
				if (!socket.send(PING_TEXT)) break
				if (withTimeoutOrNull(PONG) { pongs.receive() } == null) break
			}
		} finally {
			socket.cancel()
			open.value = false
			where.value = null
		}
		return Result(opened.get(), refused.get())
	}

	private suspend fun pause(ms: Long) {
		withTimeoutOrNull(ms) { kicks.receive() }
	}

	companion object {
		private const val PING = 50_000L
		private const val PONG = 15_000L
		private const val BACKOFF = 2_000L
		private const val MAX_BACKOFF = 5 * 60_000L
		private const val NO_TOKEN = 30 * 60_000L
		private const val PING_TEXT = """{"op":"ping"}"""
	}
}
