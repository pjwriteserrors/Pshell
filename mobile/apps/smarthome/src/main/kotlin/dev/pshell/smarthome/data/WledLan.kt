package dev.pshell.smarthome.data

import dev.pshell.lib.core.get
import dev.pshell.lib.core.parseJson
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import java.util.concurrent.TimeUnit

/**
 * One strip straight on the LAN (at home): its own WebSocket (`/ws`, WLED
 * pushes `{state, info}` on every change and takes state JSON back), held open
 * while the strip is on screen. Changes go through a [Throttle] of [INTERVAL]
 * ms – while dragging only the newest value, merged – so the strip follows
 * the finger instead of a queue. Without the socket, `POST /json/state`.
 * Core keeps its own socket to the strip and learns every change from it.
 */
class StripLink(
	val host: String,
	private val http: OkHttpClient,
	private val scope: CoroutineScope,
	private val onState: (JsonObject) -> Unit,
) {
	@Volatile private var socket: WebSocket? = null
	@Volatile private var open = CompletableDeferred<Boolean>()
	@Volatile var closed = false
		private set

	private val throttle = Throttle<JsonObject>(scope, INTERVAL, ::mergeState) { send(it) }

	fun connect() {
		if (closed || socket != null) return
		val ready = CompletableDeferred<Boolean>().also { open = it }
		val request = Request.Builder().url("ws://$host/ws").build()
		socket = http.newWebSocket(request, object : WebSocketListener() {
			override fun onOpen(webSocket: WebSocket, response: Response) {
				ready.complete(true)
			}

			override fun onMessage(webSocket: WebSocket, text: String) {
				val state = parseJson(text)["state"] as? JsonObject ?: return
				onState(state)
			}

			override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
				webSocket.close(1000, null)
			}

			override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = gone(webSocket, ready)

			override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = gone(webSocket, ready)
		})
	}

	private fun gone(webSocket: WebSocket, ready: CompletableDeferred<Boolean>) {
		ready.complete(false)
		if (socket === webSocket) socket = null
	}

	/** whether the socket is up within [millis] (connecting first when it is not) */
	suspend fun ready(millis: Long = 1_200): Boolean {
		connect()
		return withTimeoutOrNull(millis) { open.await() } == true && socket != null
	}

	/** a change, throttled; [onFail] when the strip took it nowhere */
	fun offer(change: JsonObject) = throttle.offer(change)

	var onFail: (JsonObject) -> Unit = {}

	private suspend fun send(change: JsonObject) {
		val text = JsonObject(change + ("v" to JsonPrimitive(true))).toString()
		val ws = socket
		if (ws != null && ws.send(text)) return
		val ok = withContext(Dispatchers.IO) {
			runCatching {
				http.newCall(Request.Builder().url("http://$host/json/state").post(text.toRequestBody(JSON)).build()).execute().use { response ->
					if (!response.isSuccessful) return@use false
					(parseJson(response.body.string()) as? JsonObject)?.let { if (it["on"] != null) onState(it) }
					true
				}
			}.getOrDefault(false)
		}
		if (!ok) onFail(change)
	}

	fun close() {
		closed = true
		throttle.cancel()
		socket?.close(1000, null)
		socket = null
	}

	companion object {
		/** ms between two changes on the wire while dragging */
		const val INTERVAL = 30L
		private val JSON = "application/json".toMediaType()

		fun client(): OkHttpClient = OkHttpClient.Builder().connectTimeout(1500, TimeUnit.MILLISECONDS).readTimeout(4, TimeUnit.SECONDS)
			.pingInterval(20, TimeUnit.SECONDS).build()
	}
}
