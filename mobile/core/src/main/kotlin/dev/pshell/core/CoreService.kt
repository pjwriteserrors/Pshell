package dev.pshell.core

import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Binder
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.RemoteCallbackList
import android.os.RemoteException
import dev.pshell.core.link.PcLink
import dev.pshell.core.phone.MutedApps
import dev.pshell.core.phone.PhoneSettings
import dev.pshell.core.vault.SecretError
import dev.pshell.core.vault.VaultRead
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.link.ICore
import dev.pshell.lib.link.ICoreListener
import dev.pshell.lib.link.ICoreResult
import dev.pshell.lib.link.ITerminal
import dev.pshell.lib.link.ITerminalListener
import dev.pshell.lib.link.LinkError
import dev.pshell.lib.link.PcState
import dev.pshell.lib.link.Topics
import dev.pshell.lib.link.Where
import dev.pshell.lib.link.Wire
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import okio.source
import java.util.concurrent.ConcurrentHashMap

/**
 * What the feature apps get from the base app (docs/core.md › App, "Feature
 * apps"): the account, where core is, the device token, the palette, the
 * PCs, and the links to them – one per PC, held open while an app is bound.
 * Bound only by apps signed with the same key ([CoreConnection.PERMISSION]).
 */
class CoreService : Service() {
	private val app get() = application as App
	private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
	private val vault by lazy { VaultRead(app.core) }

	/** one per listening app; its subscriptions die with it */
	private inner class Client(val listener: ICoreListener) {
		val topics = Topics()
		val jobs = ConcurrentHashMap<String, Job>()

		/** forwards what is wanted of [pc] that is not forwarded yet (the PC may only now be known) */
		fun attach(pc: String) {
			val link = app.links.link(pc) ?: return
			for (topic in topics.of(pc)) {
				val key = "$pc\u0000$topic"
				if (jobs.containsKey(key)) continue
				link.want(listOf(topic))
				jobs[key] = scope.launch {
					launch { link.topic(topic).collect { data -> tell { listener.state(pc, topic, data?.toString()) } } }
					link.events.collect { if (it.topic == topic) tell { listener.event(pc, topic, it.name, it.data?.toString()) } }
				}
			}
		}

		fun detach(pc: String, gone: Collection<String>) {
			val link = app.links.link(pc)
			for (topic in gone) {
				jobs.remove("$pc\u0000$topic")?.let { job ->
					job.cancel()
					link?.unwant(listOf(topic))
				}
			}
		}

		fun drop() {
			for ((pc, wanted) in topics.all()) detach(pc, wanted)
			topics.clear()
		}

		private inline fun tell(block: () -> Unit) {
			try {
				block()
			} catch (error: RemoteException) {
				// gone: RemoteCallbackList drops it
			}
		}
	}

	private val clients = ConcurrentHashMap<IBinder, Client>()
	private val listeners = object : RemoteCallbackList<ICoreListener>() {
		override fun onCallbackDied(callback: ICoreListener) {
			clients.remove(callback.asBinder())?.drop()
		}
	}

	private fun client(listener: ICoreListener): Client {
		listeners.register(listener)
		return clients.getOrPut(listener.asBinder()) { Client(listener) }
	}

	@Synchronized
	private fun broadcast(block: (ICoreListener) -> Unit) {
		val count = listeners.beginBroadcast()
		try {
			for (index in 0 until count) {
				try {
					block(listeners.getBroadcastItem(index))
				} catch (error: RemoteException) {
					// died meanwhile
				}
			}
		} finally {
			listeners.finishBroadcast()
		}
	}

	private fun pcs(): List<PcState> {
		val views = app.links.views.value
		return app.links.peers.value.map { peer ->
			val link: PcLink? = app.links.link(peer.device)
			val view = views[peer.device]
			PcState(
				peer.device, peer.name, peer.kind, view?.linked == true, view?.locked,
				if (view?.linked == true) Wire.plugins(link?.topic("plugins")?.value) else emptyMap(), peer.lastSeen,
			)
		}
	}

	/** The link of [pc] as it is now ("" = the preferred linked one), null while not linked: input does not wait. */
	private fun now(pc: String): PcLink? =
		(if (pc.isEmpty()) app.links.preferred(onlyLinked = true) else app.links.link(pc))?.takeIf { it.linked }

	private fun where() = Where(app.core.base.value, app.core.vpn.value)

	override fun onCreate() {
		super.onCreate()
		val core = app.core
		scope.launch { core.account.drop(1).collect { account -> broadcast { it.account(Wire.account(account)) } } }
		scope.launch {
			combine(core.base, core.vpn) { base, vpn -> Where(base, vpn) }.drop(1).distinctUntilChanged()
				.collect { where -> broadcast { it.where(Wire.where(where)) } }
		}
		scope.launch { app.palette.drop(1).collect { palette -> broadcast { it.palette(palette.encode()) } } }
		scope.launch { PhoneSettings.muted.drop(1).collect { muted -> broadcast { it.muted(Wire.strings(muted)) } } }
		scope.launch {
			combine(app.links.peers, app.links.views) { _, _ -> pcs() }.distinctUntilChanged().drop(1).collect { list ->
				clients.values.forEach { client -> list.forEach { client.attach(it.id) } }
				broadcast { it.pcs(Wire.pcs(list)) }
			}
		}
		// the PCs as core lists them now, not only as last time
		scope.launch { app.links.refresh() }
		// started cold by a feature app: check the session (the kept account answers meanwhile)
		if (core.signedIn.value) scope.launch { runCatching { core.me() } }
	}

	override fun onBind(intent: Intent): IBinder {
		// a bound app holds the links open like the app in front does
		app.links.hold()
		return binder
	}

	override fun onUnbind(intent: Intent): Boolean {
		app.links.release()
		return false
	}

	override fun onDestroy() {
		clients.values.forEach(Client::drop)
		clients.clear()
		listeners.kill()
		scope.cancel()
		super.onDestroy()
	}

	private fun enforce() {
		if (checkCallingOrSelfPermission(CoreConnection.PERMISSION) != PackageManager.PERMISSION_GRANTED)
			throw SecurityException("${CoreConnection.PERMISSION} needed")
	}

	private val binder = object : ICore.Stub() {
		override fun version(): Int = CoreConnection.VERSION

		override fun account(): String? {
			enforce()
			return Wire.account(app.core.account.value)
		}

		override fun where(): String {
			enforce()
			return Wire.where(this@CoreService.where())
		}

		override fun deviceToken(): String? {
			enforce()
			return app.core.deviceToken
		}

		override fun palette(): String {
			enforce()
			return app.palette.value.encode()
		}

		override fun pcs(): String {
			enforce()
			return Wire.pcs(this@CoreService.pcs())
		}

		override fun listen(listener: ICoreListener) {
			enforce()
			client(listener)
		}

		override fun forget(listener: ICoreListener) {
			enforce()
			clients.remove(listener.asBinder())?.drop()
			listeners.unregister(listener)
		}

		override fun subscribe(listener: ICoreListener, pc: String, topics: Array<String>) {
			enforce()
			val client = client(listener)
			client.topics.add(pc, topics.toList())
			client.attach(pc)
		}

		override fun unsubscribe(listener: ICoreListener, pc: String, topics: Array<String>) {
			enforce()
			val client = clients[listener.asBinder()] ?: return
			client.detach(pc, client.topics.remove(pc, topics.toList()))
		}

		override fun send(pc: String, topic: String, action: String, args: String?) {
			enforce()
			val link = now(pc) ?: return
			link.fire(topic, action, parseJson(args ?: "{}") as? JsonObject ?: JsonObject(emptyMap()))
		}

		override fun sendBytes(pc: String, frame: ByteArray?) {
			enforce()
			if (frame == null || frame.isEmpty() || frame.size > 4096) return
			now(pc)?.sendBytes(frame)
		}

		override fun blob(pc: String, path: String): ParcelFileDescriptor? {
			enforce()
			// a file of a snapshot, or the printer's live camera (FLV the daemon passes through, scripts/phone features/printer.py)
			if (!(path.startsWith("/blob/") || path == "/stream/printer") || path.contains("..")) return null
			val link = now(pc) ?: return null
			val (read, write) = ParcelFileDescriptor.createPipe()
			scope.launch {
				val out = ParcelFileDescriptor.AutoCloseOutputStream(write)
				try {
					link.blob(path, out)
				} catch (error: CancellationException) {
					throw error
				} catch (error: Exception) {
					runCatching { write.closeWithError(error.message ?: "failed") }
				}
			}
			return read
		}

		override fun secret(id: String, result: ICoreResult) {
			enforce()
			// a feature app reads only the vault records VaultRead.SECRETS names for it
			if (!VaultRead.allowedSecret(packageManager.getPackagesForUid(Binder.getCallingUid()), id)) {
				runCatching { result.failed("denied", "Not for this app") }
				return
			}
			scope.launch {
				try {
					val fields = vault.get(id)
					result.ok(fields.toString())
				} catch (error: CancellationException) {
					throw error
				} catch (error: SecretError) {
					runCatching { result.failed(error.code, error.message.orEmpty()) }
				} catch (error: RemoteException) {
					// the caller is gone
				} catch (error: Exception) {
					runCatching { result.failed("vault", error.message.orEmpty()) }
				}
			}
		}

		override fun upload(pc: String, name: String, query: String?, data: ParcelFileDescriptor, size: Long, type: String?, result: ICoreResult) {
			enforce()
			val body = object : okhttp3.RequestBody() {
				override fun contentType() = type?.toMediaTypeOrNull()
				override fun contentLength() = if (size >= 0) size else -1L
				override fun isOneShot() = true
				override fun writeTo(sink: okio.BufferedSink) {
					ParcelFileDescriptor.AutoCloseInputStream(data).source().use { sink.writeAll(it) }
				}
			}
			scope.launch {
				try {
					val answer = app.links.held {
						val link = app.links.resolve(pc) ?: throw LinkError("offline", "No PC reachable")
						if (!link.awaitLinked(10_000)) throw LinkError("offline", "Not connected")
						link.upload(name, body, Wire.queryOf(query))
					}
					result.ok(answer.toString())
				} catch (error: CancellationException) {
					throw error
				} catch (error: LinkError) {
					runCatching { result.failed(error.code, error.message.orEmpty()) }
				} catch (error: RemoteException) {
					// the caller is gone
				} catch (error: Exception) {
					runCatching { result.failed("failed", error.message.orEmpty()) }
				} finally {
					// the app's end learns it is over (a failure before anything was read)
					runCatching { data.close() }
				}
			}
		}

		override fun terminal(pc: String, query: String?, listener: ITerminalListener): ITerminal? {
			enforce()
			val path = "stream/terminal?" + (query ?: "cols=80&rows=24")
			val link = now(pc) ?: return null
			val socket = link.socket(path, object : WebSocketListener() {
				override fun onOpen(webSocket: WebSocket, response: Response) {
					runCatching { listener.opened() }
				}

				override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
					runCatching { listener.output(bytes.toByteArray()) }.onFailure { webSocket.cancel() }
				}

				override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
					runCatching { listener.closed(code, reason) }
				}

				override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
					runCatching { listener.closed(response?.code ?: 0, t.message ?: "") }
				}
			}) ?: return null
			// the app's process dies: its shell on the PC ends with it
			runCatching { listener.asBinder().linkToDeath({ socket.cancel() }, 0) }
			return object : ITerminal.Stub() {
				override fun write(data: ByteArray?) {
					if (data != null && data.isNotEmpty()) socket.send(data.toByteString())
				}

				override fun resize(columns: Int, rows: Int) {
					socket.send("{\"resize\":[${columns.coerceIn(2, 1000)},${rows.coerceIn(2, 1000)}]}")
				}

				override fun close() {
					socket.close(1000, null)
				}
			}
		}

		override fun muted(): String {
			enforce()
			return Wire.strings(PhoneSettings.muted.value)
		}

		override fun setMuted(pkg: String?, on: Boolean) {
			enforce()
			MutedApps.set(pkg.orEmpty(), on)
		}

		override fun call(pc: String, topic: String, action: String, args: String?, timeoutSeconds: Int, result: ICoreResult) {
			enforce()
			val arguments = parseJson(args ?: "{}") as? JsonObject ?: JsonObject(emptyMap())
			scope.launch {
				try {
					val data = app.links.held {
						val link = app.links.resolve(pc) ?: throw LinkError("offline", "No PC reachable")
						if (!link.awaitLinked(10_000)) throw LinkError("offline", "Not connected")
						link.call(topic, action, arguments, timeoutSeconds.coerceIn(1, 300))
					}
					result.ok(data?.toString())
				} catch (error: CancellationException) {
					throw error
				} catch (error: LinkError) {
					runCatching { result.failed(error.code, error.message.orEmpty()) }
				} catch (error: RemoteException) {
					// the caller is gone
				} catch (error: Exception) {
					runCatching { result.failed("failed", error.message.orEmpty()) }
				}
			}
		}
	}
}
