package dev.pshell.core.link

import dev.pshell.lib.ui.tr
import dev.pshell.lib.core.get
import dev.pshell.lib.core.parseJson
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import dev.pshell.lib.link.LinkError
import dev.pshell.lib.link.Topics
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString.Companion.toByteString
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/**
 * The link to one PC's phone daemon (`wss://<address>:<port>/link`): its
 * certificate pinned as the only one trusted, the app's presented. Knocks
 * on every address at once, the first that opens wins; while none does (the
 * PC is off, or has not taken the app from core yet) again after 2 s,
 * doubling up to a minute. Holds what the PC publishes of [topics] and
 * of what the feature apps [want] on top.
 */
class PcLink(
	peer: Peer,
	private val identity: LinkIdentity,
	private val scope: CoroutineScope,
	private val hello: String,
	private val topics: List<String> = TOPICS,
	private val changed: () -> Unit = {},
	/**
	 * a call of the PC the app takes: its answer, null for one it does not know (answered
	 * unknown-action); a [LinkError] is answered with its code. It may wait (a fingerprint, a
	 * question) until the PC cancels it.
	 */
	private val calls: suspend (PcLink, Protocol.Incoming.Call) -> JsonElement? = { _, _ -> null },
	/** the phone's own topics, sent to the PC on every link (`phone.status`, `phone.handoff`) */
	private val own: () -> Map<String, JsonElement> = { emptyMap() },
) {
	@Volatile var peer: Peer = peer
		private set
	val id: String get() = peer.device

	/** where it is linked, null while not */
	private val mutableAddress = MutableStateFlow<String?>(null)
	val address: StateFlow<String?> = mutableAddress
	val linked: Boolean get() = mutableAddress.value != null

	/** what the PC's name is on its side */
	@Volatile var pcName: String = ""
		private set

	private val states = ConcurrentHashMap<String, MutableStateFlow<JsonElement?>>()
	private val pending = ConcurrentHashMap<String, CompletableDeferred<JsonElement?>>()
	private val ids = AtomicInteger()
	/** calls of the PC being answered, by their id, so a `cancel` stops one */
	private val answering = ConcurrentHashMap<String, Job>()
	private val kick = Channel<Unit>(Channel.CONFLATED)
	private var loop: Job? = null
	@Volatile private var session: Session? = null
	@Volatile private var client: OkHttpClient? = null

	fun topic(name: String): StateFlow<JsonElement?> = flow(name)

	/** the PC's one-off messages (`event`) of the subscribed topics */
	private val mutableEvents = MutableSharedFlow<Protocol.Incoming.Event>(extraBufferCapacity = 64)
	val events: SharedFlow<Protocol.Incoming.Event> = mutableEvents

	/** topics the feature apps want besides [topics], counted (CoreService) */
	private val wanted = Topics()

	/** Subscribes [names] on top of [topics] while somebody wants them. */
	fun want(names: Collection<String>) {
		val fresh = wanted.add(SELF, names).filter { it !in topics }
		if (fresh.isNotEmpty()) session?.send(Protocol.sub(fresh))
	}

	fun unwant(names: Collection<String>) {
		val gone = wanted.remove(SELF, names).filter { it !in topics }
		if (gone.isEmpty()) return
		session?.send(Protocol.unsub(gone))
		gone.forEach { states[it]?.value = null }
	}

	private fun flow(name: String) = states.getOrPut(name) { MutableStateFlow(null) }

	/** A plugin's switch on that PC, null while its `plugins` are unknown. */
	fun on(plugin: String): Boolean? {
		val plugins = flow("plugins").value as? JsonObject ?: return null
		return (plugins[plugin] as? kotlinx.serialization.json.JsonPrimitive)?.content == "true"
	}

	private fun client(): OkHttpClient = client ?: run {
		val pin = Pin(peer.cert)
		OkHttpClient.Builder()
			.sslSocketFactory(identity.context(pin).socketFactory, pin)
			.hostnameVerifier { _, _ -> true }
			.connectTimeout(4, TimeUnit.SECONDS)
			.readTimeout(0, TimeUnit.SECONDS)
			// the keepalive that notices a dead link; the daemon pings every 45 s as well
			.pingInterval(30, TimeUnit.SECONDS)
			.build()
			.also { client = it }
	}

	/** Core said something new about this PC: another certificate starts over, new addresses are tried at once. */
	fun update(next: Peer) {
		val before = peer
		peer = next
		if (before.cert != next.cert) {
			client = null
			session?.socket?.cancel()
		}
		if (before.addresses != next.addresses || before.port != next.port) retryNow()
	}

	fun start() {
		if (loop?.isActive == true) return
		loop = scope.launch { run() }
	}

	fun stop() {
		loop?.cancel()
		loop = null
		session?.socket?.close(1000, null)
		session = null
		dropped()
	}

	fun retryNow() {
		kick.trySend(Unit)
	}

	/** Waits until linked; false when [millis] pass first. */
	suspend fun awaitLinked(millis: Long): Boolean = linked || withTimeoutOrNull(millis) { mutableAddress.first { it != null } } != null

	suspend fun call(topic: String, action: String, args: JsonObject = JsonObject(emptyMap()), timeoutSeconds: Int = 15): JsonElement? {
		val current = session ?: throw LinkError("offline", "Not connected")
		val callId = "c${ids.incrementAndGet()}"
		val answer = CompletableDeferred<JsonElement?>()
		pending[callId] = answer
		try {
			current.send(Protocol.call(callId, topic, action, args, timeoutSeconds))
			return withTimeoutOrNull(timeoutSeconds * 1000L + 2000L) { answer.await() } ?: throw LinkError("timeout", "The PC did not answer")
		} finally {
			pending.remove(callId)
		}
	}

	/** A call nobody waits for (pointer input, keys): its answer is dropped. False while not linked. */
	fun fire(topic: String, action: String, args: JsonObject = JsonObject(emptyMap())): Boolean {
		val current = session ?: return false
		current.send(Protocol.call("f${ids.incrementAndGet()}", topic, action, args, 15))
		return true
	}

	/** A frame of the phone's own (a state, an event); false while not linked. */
	fun send(text: String): Boolean {
		val current = session ?: return false
		current.send(text)
		return true
	}

	/** A binary frame (the touchpad's, docs/mobile.md); false while not linked. */
	fun sendBytes(frame: ByteArray): Boolean = session?.socket?.send(frame.toByteString()) ?: false

	/**
	 * `GET /blob/<token>`: a file a snapshot offers, streamed into [out] (closed at the end).
	 * Also `/stream/printer`, the printer's live camera: it is copied as it comes
	 * until the reader closes its end; 30 s without a byte ends it as well.
	 */
	suspend fun blob(path: String, out: java.io.OutputStream) = withContext(Dispatchers.IO) {
		out.use { sink ->
			val where = mutableAddress.value ?: throw LinkError("offline", "Not connected")
			val url = Protocol.base(where, peer.port).newBuilder().encodedPath(path).build()
			val http = client().newBuilder().pingInterval(0, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).build()
			http.newCall(Request.Builder().url(url).build()).execute().use { response ->
				if (!response.isSuccessful) throw LinkError("failed", tr("The PC answered %d", response.code))
				response.body.byteStream().copyTo(sink)
			}
		}
	}

	/** A WebSocket to [path] (with its query, e.g. `stream/terminal?cols=80&rows=24`) of the PC; null while not linked. */
	fun socket(path: String, listener: WebSocketListener): WebSocket? {
		val where = mutableAddress.value ?: return null
		val url = Protocol.base(where, peer.port).resolve(path) ?: return null
		return client().newBuilder().pingInterval(20, TimeUnit.SECONDS).build().newWebSocket(Request.Builder().url(url).build(), listener)
	}

	/** `PUT /upload/<name>` into the PC's downloads folder; the daemon's answer (`{path, name}`). */
	suspend fun upload(name: String, body: RequestBody, query: Map<String, String> = emptyMap()): JsonElement = withContext(Dispatchers.IO) {
		val where = mutableAddress.value ?: throw LinkError("offline", "Not connected")
		val http = client().newBuilder().pingInterval(0, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).writeTimeout(0, TimeUnit.SECONDS).build()
		http.newCall(Request.Builder().url(Protocol.uploadUrl(where, peer.port, name, query)).put(body).build()).execute().use { response ->
			when {
				response.isSuccessful -> parseJson(response.body.string())
				response.code == 403 -> throw LinkError("plugin-off", tr("Files are off on the PC"))
				response.code == 404 -> throw LinkError("gone", tr("That folder is gone"))
				else -> throw LinkError("failed", tr("The PC answered %d", response.code))
			}
		}
	}

	private fun dropped() {
		answering.values.forEach { it.cancel() }
		answering.clear()
		pending.values.forEach { it.completeExceptionally(LinkError("offline", tr("Connection lost"))) }
		pending.clear()
		states.values.forEach { it.value = null }
		if (mutableAddress.value != null) {
			mutableAddress.value = null
			changed()
		}
	}

	private suspend fun run() {
		var wait = FIRST_WAIT
		while (true) {
			val opened = connect(peer)
			if (opened == null) {
				withTimeoutOrNull(wait) { kick.receive() }
				wait = (wait * 2).coerceAtMost(LAST_WAIT)
				continue
			}
			wait = FIRST_WAIT
			session = opened
			opened.send(Protocol.hello(hello, MODEL, SDK))
			val all = (topics + wanted.of(SELF)).distinct()
			if (all.isNotEmpty()) opened.send(Protocol.sub(all))
			for ((topic, data) in own()) opened.send(Protocol.state(topic, data))
			mutableAddress.value = opened.address
			changed()
			opened.closed.await()
			if (session === opened) session = null
			dropped()
		}
	}

	private suspend fun connect(target: Peer): Session? {
		if (target.addresses.isEmpty()) return null
		val attempts = target.addresses.distinct().map { Session(target, it).also(Session::open) }
		val winner = CompletableDeferred<Session?>()
		val left = AtomicInteger(attempts.size)
		for (attempt in attempts) {
			scope.launch {
				if (attempt.opened.await()) winner.complete(attempt)
				else if (left.decrementAndGet() == 0) winner.complete(null)
			}
		}
		val won = withTimeoutOrNull(8000) { winner.await() }
		attempts.filter { it !== won }.forEach { it.socket?.cancel() }
		return won
	}

	private inner class Session(val target: Peer, val address: String) : WebSocketListener() {
		val opened = CompletableDeferred<Boolean>()
		val closed = CompletableDeferred<Unit>()
		@Volatile var socket: WebSocket? = null

		fun open() {
			socket = client().newWebSocket(Request.Builder().url(Protocol.linkUrl(address, target.port)).build(), this)
		}

		fun send(text: String) {
			socket?.send(text)
		}

		override fun onOpen(webSocket: WebSocket, response: Response) {
			opened.complete(true)
		}

		override fun onMessage(webSocket: WebSocket, text: String) {
			val message = Protocol.decode(text) ?: return
			if (message is Protocol.Incoming.Hello) {
				pcName = message.name
				return
			}
			if (session !== this) return
			when (message) {
				is Protocol.Incoming.State -> {
					val flow = flow(message.topic)
					flow.value = message.data ?: JsonNull
					changed()
				}
				is Protocol.Incoming.Result -> pending.remove(message.id)?.let { answer ->
					if (message.ok) answer.complete(message.data)
					else answer.completeExceptionally(LinkError(message.code.ifEmpty { "failed" }, message.message))
				}
				is Protocol.Incoming.Event -> mutableEvents.tryEmit(message)
				is Protocol.Incoming.Call -> answer(message)
				// the PC no longer waits for the answer
				is Protocol.Incoming.Cancel -> answering.remove(message.id)?.cancel()
				is Protocol.Incoming.Hello -> Unit
			}
		}

		private fun answer(call: Protocol.Incoming.Call) {
			val key = (call.id as? kotlinx.serialization.json.JsonPrimitive)?.content ?: call.id.toString()
			val job = scope.launch {
				val reply = try {
					val data = calls(this@PcLink, call)
					if (data != null) Protocol.ok(call.id, data) else Protocol.unknownAction(call.id)
				} catch (error: kotlinx.coroutines.CancellationException) {
					throw error
				} catch (error: LinkError) {
					Protocol.failed(call.id, error.code, error.message.orEmpty())
				} catch (error: Exception) {
					Protocol.failed(call.id, "failed", error.message.orEmpty())
				}
				send(reply)
			}
			answering[key] = job
			job.invokeOnCompletion { answering.remove(key, job) }
		}

		override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
			webSocket.close(1000, null)
		}

		override fun onClosed(webSocket: WebSocket, code: Int, reason: String) = finish()

		override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) = finish()

		private fun finish() {
			opened.complete(false)
			closed.complete(Unit)
		}
	}

	companion object {
		val TOPICS = listOf("session", "theme", "plugins")
		private const val SELF = ""
		const val FIRST_WAIT = 2_000L
		const val LAST_WAIT = 60_000L

		/** set by the app (android.os.Build is not there in the JVM tests) */
		@Volatile var MODEL = ""
		@Volatile var SDK = 0
	}
}
