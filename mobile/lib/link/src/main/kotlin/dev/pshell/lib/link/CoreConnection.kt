package dev.pshell.lib.link

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.net.Uri
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import dev.pshell.lib.core.Account
import dev.pshell.lib.core.DeviceApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * A feature app's line to the base app (dev.pshell.core): binds its
 * CoreService (signature permission [PERMISSION]) and keeps what it hands
 * out as flows – the account, where core is, the palette, the PCs – plus
 * link calls and topics through the base app's one link per PC. Binds again
 * when the base app restarts. One per process, e.g. in the Application:
 *
 *     val core = CoreConnection(this).also { it.connect() }
 *     core.palette.collect { Palette.decode(it) }   // :lib:ui
 *     core.api.call("GET", "/api/calendar/…")
 */
class CoreConnection(context: Context, private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)) {
	enum class Status {
		/** binding, or the base app restarts */
		Connecting,
		Connected,

		/** the base app is not installed: [openOrInstall] */
		Missing,

		/** the base app refuses (not signed with the same key) */
		Denied,
	}

	private val context = context.applicationContext
	private val remote = MutableStateFlow<ICore?>(null)
	private var bound = false
	private var retry: Job? = null

	val status = MutableStateFlow(Status.Connecting)
	val account: StateFlow<Account?> = MutableStateFlow(null)
	val where: StateFlow<Where> = MutableStateFlow(Where.None)

	/** the base app's palette as `Palette.encode()` text (`Palette.decode` in :lib:ui), null before it is known */
	val palette: StateFlow<String?> = MutableStateFlow(null)
	val pcs: StateFlow<List<PcState>> = MutableStateFlow(emptyList())

	/** the muted apps (ICore.muted, version 6): null before a base app that keeps them said */
	val muted: StateFlow<Set<String>?> = MutableStateFlow(null)

	/** ICore.version() of the bound base app, 0 while not bound: [send], [sendBytes] and [blob] need 2 */
	val coreVersion: StateFlow<Int> = MutableStateFlow(0)

	/** core with the base app's device token, asked for on every call (it changes with a new sign-in): calls go out as that device */
	@Volatile private var token: String? = null
	val api = DeviceApi({ where.value.base }, { deviceToken() })

	/** the base app's device token (for a WebSocket to core, which DeviceApi does not open) */
	fun deviceToken(): String? {
		val core = remote.value ?: return token
		return runCatching { core.deviceToken() }.getOrElse { return token }.also { token = it }
	}

	private val topics = Topics()
	private val states = ConcurrentHashMap<String, MutableStateFlow<JsonElement?>>()
	private val eventFlow = MutableSharedFlow<LinkEvent>(extraBufferCapacity = 64)

	private val listener = object : ICoreListener.Stub() {
		override fun account(json: String?) {
			(account as MutableStateFlow).value = Wire.accountOf(json)
		}

		override fun where(json: String?) {
			(where as MutableStateFlow).value = Wire.whereOf(json)
		}

		override fun palette(json: String?) {
			(palette as MutableStateFlow).value = json
		}

		override fun pcs(json: String?) {
			(pcs as MutableStateFlow).value = Wire.pcsOf(json)
		}

		override fun state(pc: String, topic: String, data: String?) {
			state(pc, topic).value = Wire.data(data)
		}

		override fun event(pc: String, topic: String, name: String, data: String?) {
			eventFlow.tryEmit(LinkEvent(pc, topic, name, Wire.data(data)))
		}

		override fun muted(json: String?) {
			(muted as MutableStateFlow).value = Wire.strings(json)
		}
	}

	private val connection = object : ServiceConnection {
		override fun onServiceConnected(name: ComponentName, service: IBinder) {
			val core = ICore.Stub.asInterface(service)
			scope.launch { attach(core) }
		}

		override fun onServiceDisconnected(name: ComponentName) {
			// the base app's process died: Android binds again when it is back
			remote.value = null
			status.value = Status.Connecting
			states.values.forEach { it.value = null }
		}

		override fun onBindingDied(name: ComponentName) {
			remote.value = null
			status.value = Status.Connecting
			rebind()
		}

		override fun onNullBinding(name: ComponentName) {
			status.value = Status.Denied
		}
	}

	private fun attach(core: ICore) {
		try {
			(coreVersion as MutableStateFlow).value = runCatching { core.version() }.getOrDefault(1)
			token = core.deviceToken()
			(account as MutableStateFlow).value = Wire.accountOf(core.account())
			(where as MutableStateFlow).value = Wire.whereOf(core.where())
			(palette as MutableStateFlow).value = core.palette()
			(pcs as MutableStateFlow).value = Wire.pcsOf(core.pcs())
			if (coreVersion.value >= 6) (muted as MutableStateFlow).value = Wire.strings(core.muted())
			core.listen(listener)
			for ((pc, wanted) in topics.all()) core.subscribe(listener, pc, wanted.toTypedArray())
			remote.value = core
			status.value = Status.Connected
		} catch (error: RemoteException) {
			status.value = Status.Connecting
		} catch (error: SecurityException) {
			status.value = Status.Denied
		}
	}

	// ── binding ────────────────────────────────────────────────────────────
	@Synchronized
	fun connect() {
		if (bound) return
		if (!installed(context)) {
			status.value = Status.Missing
			return
		}
		status.value = Status.Connecting
		bound = try {
			context.bindService(Intent(ACTION).setPackage(PACKAGE), connection, Context.BIND_AUTO_CREATE)
		} catch (error: SecurityException) {
			status.value = Status.Denied
			false
		}
		if (!bound && status.value != Status.Denied) {
			status.value = Status.Missing
			rebind()
		}
	}

	@Synchronized
	fun disconnect() {
		retry?.cancel()
		retry = null
		if (bound) {
			runCatching { remote.value?.forget(listener) }
			runCatching { context.unbindService(connection) }
		}
		bound = false
		remote.value = null
		status.value = Status.Connecting
	}

	/** A dead binding (the base app was updated) or none: again in a moment. */
	private fun rebind() {
		retry?.cancel()
		retry = scope.launch {
			delay(RETRY)
			synchronized(this@CoreConnection) {
				if (bound) runCatching { context.unbindService(connection) }
				bound = false
			}
			connect()
		}
	}

	/** The base app, up to [millis]; null when it is not there by then. */
	private suspend fun core(millis: Long = 5_000): ICore? =
		remote.value ?: withTimeoutOrNull(millis) { remote.filter { it != null }.first() }

	// ── the PCs ────────────────────────────────────────────────────────────
	/**
	 * A call on a PC's link ([pc] "" = the preferred one), answered with the
	 * daemon's data; throws [LinkError] (`offline` also when the base app is not there).
	 */
	suspend fun call(pc: String, topic: String, action: String, args: JsonObject = JsonObject(emptyMap()), timeoutSeconds: Int = 15): JsonElement? {
		val core = core() ?: throw LinkError("offline", "pcore is not reachable")
		return suspendCancellableCoroutine { continuation ->
			val result = object : ICoreResult.Stub() {
				override fun ok(data: String?) {
					if (continuation.isActive) continuation.resume(Wire.data(data))
				}

				override fun failed(code: String?, message: String?) {
					if (continuation.isActive) continuation.resumeWithException(LinkError(code ?: "failed", message.orEmpty()))
				}
			}
			try {
				core.call(pc, topic, action, args.toString(), timeoutSeconds, result)
			} catch (error: RemoteException) {
				continuation.resumeWithException(LinkError("offline", "pcore is not reachable"))
			}
		}
	}

	/**
	 * A call on a PC's link that nobody waits for (pointer input, keys): one
	 * oneway binder call, in order with [sendBytes]. False when the base app is
	 * not there (or too old) or the PC is not linked ([delivery]): the base app
	 * would drop it without a word.
	 */
	fun send(pc: String, topic: String, action: String, args: JsonObject = JsonObject(emptyMap())): Boolean {
		val core = remote.value ?: return false
		if (delivery(pc) != Delivery.Ok) return false
		return try {
			core.send(pc, topic, action, args.toString())
			true
		} catch (error: RemoteException) {
			false
		}
	}

	/** A binary frame on a PC's link (the touchpad's frames, docs/mobile.md); oneway like [send]. */
	fun sendBytes(pc: String, frame: ByteArray): Boolean {
		val core = remote.value ?: return false
		if (delivery(pc) != Delivery.Ok) return false
		return try {
			core.sendBytes(pc, frame)
			true
		} catch (error: RemoteException) {
			false
		}
	}

	/**
	 * Mutes [pkg] for the PCs and the watch (or unmutes it); false when the
	 * base app is not there or older than 6. The new list comes back as [muted].
	 */
	fun setMuted(pkg: String, on: Boolean): Boolean {
		val core = remote.value ?: return false
		if (coreVersion.value < 6) return false
		return runCatching { core.setMuted(pkg, on) }.isSuccess
	}

	/**
	 * A vault record's fields, decrypted by the base app (only the records it
	 * names for this app); null when the base app is not there or older than
	 * 3. Throws [LinkError]: `denied`, `missing`, `vault`, `offline`.
	 */
	suspend fun secret(id: String): JsonObject? {
		val core = core() ?: return null
		if (coreVersion.value < 3) return null
		return suspendCancellableCoroutine { continuation ->
			val result = object : ICoreResult.Stub() {
				override fun ok(data: String?) {
					if (continuation.isActive) continuation.resume(Wire.data(data) as? JsonObject)
				}

				override fun failed(code: String?, message: String?) {
					if (continuation.isActive) continuation.resumeWithException(LinkError(code ?: "failed", message.orEmpty()))
				}
			}
			try {
				core.secret(id, result)
			} catch (error: RemoteException) {
				continuation.resumeWithException(LinkError("offline", "pcore is not reachable"))
			}
		}
	}

	/**
	 * A file into a PC through the base app (its phone daemon's
	 * `PUT /upload/<name>`): [input] is read here to its end and goes over a
	 * pipe, [progress] hears the bytes so far. [query] says where: a folder's
	 * `ticket` (the PC hands them out), a `shelf`, nothing for the downloads
	 * folder. The daemon's answer (`{path, name}`); throws [LinkError]
	 * (`old-core` when the base app is older than 4).
	 */
	suspend fun upload(
		pc: String, name: String, input: java.io.InputStream, size: Long, type: String,
		query: Map<String, String> = emptyMap(), progress: (Long) -> Unit = {},
	): JsonElement? = withContext(Dispatchers.IO) {
		val core = core() ?: throw LinkError("offline", "pcore is not reachable")
		if (coreVersion.value < 4) throw LinkError("old-core", "Update netcore")
		val (read, write) = ParcelFileDescriptor.createPipe()
		val pump = launch {
			try {
				ParcelFileDescriptor.AutoCloseOutputStream(write).use { out ->
					input.use { source ->
						val buffer = ByteArray(256 * 1024)
						var done = 0L
						while (true) {
							val count = source.read(buffer)
							if (count < 0) break
							out.write(buffer, 0, count)
							done += count
							progress(done)
						}
					}
				}
			} catch (error: java.io.IOException) {
				// the base app closed its end: the upload failed or was cancelled, its answer says which
				runCatching { write.close() }
			}
		}
		try {
			suspendCancellableCoroutine { continuation ->
				val result = object : ICoreResult.Stub() {
					override fun ok(data: String?) {
						if (continuation.isActive) continuation.resume(Wire.data(data))
					}

					override fun failed(code: String?, message: String?) {
						if (continuation.isActive) continuation.resumeWithException(LinkError(code ?: "failed", message.orEmpty()))
					}
				}
				try {
					core.upload(pc, name, Wire.query(query), read, size, type, result)
				} catch (error: RemoteException) {
					continuation.resumeWithException(LinkError("offline", "pcore is not reachable"))
				}
			}
		} finally {
			// the base app holds its own copy of the reading end
			runCatching { read.close() }
			pump.cancel()
		}
	}

	/** A file a PC's snapshot offers (`{"$blob"}` became `/blob/…`), null when it cannot be had. */
	suspend fun blob(pc: String, path: String, limit: Int = 16 shl 20): ByteArray? = withContext(Dispatchers.IO) {
		val core = core() ?: return@withContext null
		if (coreVersion.value < 2 || !path.startsWith("/blob/")) return@withContext null
		val descriptor = runCatching { core.blob(pc, path) }.getOrNull() ?: return@withContext null
		runCatching {
			ParcelFileDescriptor.AutoCloseInputStream(descriptor).use { input ->
				val out = java.io.ByteArrayOutputStream()
				val buffer = ByteArray(64 * 1024)
				while (true) {
					val read = input.read(buffer)
					if (read < 0) break
					out.write(buffer, 0, read)
					if (out.size() > limit) return@runCatching null
				}
				out.toByteArray().takeIf { it.isNotEmpty() }
			}
		}.getOrNull()
	}

	/**
	 * A stream of a PC as it comes (the base app's pipe, read on the caller's
	 * thread): a `/blob/…` path or `/stream/printer`, the printer's live camera.
	 * Null when it cannot be had; closing it ends the stream on the PC's side too.
	 */
	suspend fun stream(pc: String, path: String): java.io.InputStream? = withContext(Dispatchers.IO) {
		val core = core() ?: return@withContext null
		if (coreVersion.value < 2 || path.contains("..") || !(path.startsWith("/blob/") || path == "/stream/printer")) return@withContext null
		val descriptor = runCatching { core.blob(pc, path) }.getOrNull() ?: return@withContext null
		ParcelFileDescriptor.AutoCloseInputStream(descriptor)
	}

	/**
	 * The login shell of a PC through the base app (its phone daemon's
	 * `/stream/terminal`): [query] "cols=…&rows=…", optionally "&run=<tile>"
	 * or "&cmd=<command>". What it prints reaches [listener] on a binder
	 * thread. Null when the base app is older than 5 or the PC is not linked.
	 */
	fun terminal(pc: String, query: String, listener: TerminalListener): Terminal? {
		val core = remote.value ?: return null
		if (coreVersion.value < 5) return null
		val stub = object : ITerminalListener.Stub() {
			override fun opened() = listener.opened()
			override fun output(data: ByteArray?) {
				if (data != null) listener.output(data)
			}
			override fun closed(code: Int, reason: String?) = listener.closed(code, reason.orEmpty())
		}
		val remoteTerminal = try {
			core.terminal(pc, query, stub)
		} catch (error: RemoteException) {
			null
		} ?: return null
		return Terminal(remoteTerminal)
	}

	/** What [terminal] prints, and when it opens and ends (code 403: switched off on the PC, 0: no link). */
	interface TerminalListener {
		fun opened()
		fun output(data: ByteArray)
		fun closed(code: Int, reason: String)
	}

	/** An open [terminal]: oneway, in order. */
	class Terminal internal constructor(private val remote: ITerminal) {
		fun write(data: ByteArray) {
			runCatching { remote.write(data) }
		}

		fun resize(columns: Int, rows: Int) {
			runCatching { remote.resize(columns, rows) }
		}

		fun close() {
			runCatching { remote.close() }
		}
	}

	/**
	 * A topic of a PC while collected: its snapshots, null while the PC is not
	 * linked. The base app keeps the link open as long as somebody collects.
	 */
	fun topic(pc: String, name: String): Flow<JsonElement?> = flow {
		want(pc, listOf(name))
		try {
			emitAll(state(pc, name))
		} finally {
			unwant(pc, listOf(name))
		}
	}

	/** The one-off messages of a PC's topic while collected. */
	fun events(pc: String, topic: String): Flow<LinkEvent> = flow {
		want(pc, listOf(topic))
		try {
			eventFlow.collect { if (it.pc == pc && it.topic == topic) emit(it) }
		} finally {
			unwant(pc, listOf(topic))
		}
	}

	private fun state(pc: String, topic: String) = states.getOrPut("$pc\u0000$topic") { MutableStateFlow(null) }

	private fun want(pc: String, names: List<String>) {
		val fresh = topics.add(pc, names)
		if (fresh.isNotEmpty()) runCatching { remote.value?.subscribe(listener, pc, fresh.toTypedArray()) }
	}

	private fun unwant(pc: String, names: List<String>) {
		val gone = topics.remove(pc, names)
		if (gone.isEmpty()) return
		gone.forEach { states.remove("$pc\u0000$it") }
		runCatching { remote.value?.unsubscribe(listener, pc, gone.toTypedArray()) }
	}

	/** Whether [send] and [sendBytes] reach [pc] now ("" = the preferred PC, whose link is not known here). */
	fun delivery(pc: String): Delivery = delivery(remote.value != null, coreVersion.value, pc, pcs.value)

	enum class Delivery {
		Ok,

		/** the base app is not bound */
		NoCore,

		/** the base app is older than [VERSION] 2 */
		OldCore,

		/** the base app has no link to that PC */
		NotLinked,
	}

	companion object {
		/** Pure: what [delivery] answers. */
		fun delivery(bound: Boolean, version: Int, pc: String, pcs: List<PcState>): Delivery = when {
			!bound -> Delivery.NoCore
			version < 2 -> Delivery.OldCore
			pc.isNotEmpty() && pcs.none { it.id == pc && it.linked } -> Delivery.NotLinked
			else -> Delivery.Ok
		}

		/** the interface's version; ICore.version() answers the base app's (2: send, sendBytes, blob; 3: secret; 4: upload; 5: terminal; 6: muted) */
		const val VERSION = 6
		const val PACKAGE = "dev.pshell.core"
		const val ACTION = "dev.pshell.core.BIND"
		const val PERMISSION = "dev.pshell.permission.CORE"
		private const val RETRY = 3_000L

		fun installed(context: Context): Boolean = try {
			context.packageManager.getPackageInfo(PACKAGE, 0)
			true
		} catch (error: PackageManager.NameNotFoundException) {
			false
		}

		/** Opens the base app, or – when it is missing – its page in an app store. */
		fun openOrInstall(context: Context): Intent =
			context.packageManager.getLaunchIntentForPackage(PACKAGE)
				?: Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$PACKAGE")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
	}
}
