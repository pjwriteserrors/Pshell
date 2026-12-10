package dev.pshell.core.link

import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import dev.pshell.core.App
import dev.pshell.lib.core.ApiError
import dev.pshell.lib.core.Pc
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.As
import dev.pshell.lib.core.long
import dev.pshell.lib.core.str
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.link.LinkError
import dev.pshell.lib.link.Receive
import kotlinx.serialization.json.JsonElement
import dev.pshell.lib.ui.Palette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.RequestBody
import okio.BufferedSink
import okio.source
import java.util.concurrent.ConcurrentHashMap

/** What the screens show of one PC's link. */
data class LinkView(
	val linked: Boolean,
	val locked: Boolean?,
	val canLock: Boolean,
	val canFindPointer: Boolean,
	val clipboard: Boolean,
	val files: Boolean,
	val find: Boolean,
)

/**
 * The app's links to the member's PCs, paired through pshell-core (docs/core.md
 * "Peers"): the app tells core its link certificate, core lists the PCs with
 * theirs, and each PC's phone daemon takes the app in within a minute. Links
 * are open while somebody holds them – the app in front, a widget's or a
 * share's action – and close 20 s after the last lets go.
 */
class Links(private val app: App) {
	val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
	private val prefs = app.getSharedPreferences("link", Context.MODE_PRIVATE)
	private val identity: LinkIdentity = KeystoreIdentity
	private val links = ConcurrentHashMap<String, PcLink>()
	private val refreshing = Mutex()
	private var announced: String? = null

	/** the PCs core lists, verified */
	val peers = MutableStateFlow(Peers.load(prefs.getString("peers", null)))

	/** each PC's link by its core device id */
	val views = MutableStateFlow<Map<String, LinkView>>(emptyMap())

	private var holds = 0
	private var closing: Job? = null

	init {
		PcLink.MODEL = Build.MODEL
		PcLink.SDK = Build.VERSION.SDK_INT
		peers.value.forEach(::linkFor)
	}

	// ── who is held open ───────────────────────────────────────────────────
	@Synchronized
	fun hold() {
		holds += 1
		closing?.cancel()
		closing = null
		if (holds == 1) links.values.forEach(PcLink::start)
		links.values.forEach(PcLink::retryNow)
	}

	@Synchronized
	fun release() {
		holds = (holds - 1).coerceAtLeast(0)
		if (holds > 0) return
		closing?.cancel()
		closing = scope.launch {
			delay(20_000)
			synchronized(this@Links) { if (holds == 0) links.values.forEach(PcLink::stop) }
		}
	}

	/**
	 * What a PC asks of the app: a file it sends (`phone.files receive`) goes
	 * to the Files app, which fetches it ([Receive]). Without the Files app
	 * nothing is taken, and the PC asks the next app on the phone.
	 */
	private fun answer(link: PcLink, call: Protocol.Incoming.Call): JsonElement? {
		if (call.topic != "phone.files" || call.action != "receive") return null
		val path = Receive.blobOf(call.args["url"].str) ?: return null
		if (!filesApp()) return null
		val intent = android.content.Intent(Receive.ACTION).setPackage(Receive.PACKAGE)
			.putExtra(Receive.PC, link.id).putExtra(Receive.PC_NAME, link.peer.name)
			.putExtra(Receive.NAME, Protocol.safeName(call.args["name"].str)).putExtra(Receive.SIZE, call.args["size"].long)
			.putExtra(Receive.PATH, path)
		app.sendBroadcast(intent, CoreConnection.PERMISSION)
		return JsonObject(mapOf("taken" to JsonPrimitive("files")))
	}

	private fun filesApp(): Boolean = try {
		app.packageManager.getPackageInfo(Receive.PACKAGE, 0)
		true
	} catch (error: android.content.pm.PackageManager.NameNotFoundException) {
		false
	}

	private fun linkFor(peer: Peer): PcLink = links.getOrPut(peer.device) {
		PcLink(peer, identity, scope, Build.MODEL, changed = { changed() }, calls = ::answer).also { if (holds > 0) it.start() }
	}

	// ── core ───────────────────────────────────────────────────────────────
	/**
	 * Tells core this app's certificate (once a run, and when it is new) and
	 * fetches the member's PCs. Needs the device token, not the session.
	 */
	suspend fun refresh() = refreshing.withLock {
		val core = app.core
		val device = core.deviceId ?: return@withLock
		if (core.deviceToken == null) return@withLock
		try {
			val mine = "$device:${identity.fingerprint}"
			if (announced != mine) {
				core.call("PUT", "/api/peers/self", JsonObject(mapOf(
					"cert" to JsonPrimitive(identity.fingerprint), "pem" to JsonPrimitive(identity.pem),
					// the phone does not listen: no port of its own, no address
					"port" to JsonPrimitive(1), "addresses" to JsonArray(emptyList()),
				)), As.Device)
				announced = mine
			}
			setPeers(Peers.pcs(core.call("GET", "/api/peers", auth = As.Device), device))
		} catch (error: ApiError) {
			// offline: the PCs known from last time stay
		}
	}

	private fun setPeers(list: List<Peer>) {
		peers.value = list
		prefs.edit().putString("peers", Peers.save(list)).apply()
		val ids = list.map { it.device }.toSet()
		for ((id, link) in links) if (id !in ids) links.remove(id)?.stop()
		for (peer in list) links[peer.device]?.update(peer) ?: linkFor(peer)
		changed()
	}

	// ── state ──────────────────────────────────────────────────────────────
	private fun changed() {
		views.value = links.mapValues { (_, link) ->
			val session = link.topic("session").value
			val linked = link.linked
			LinkView(
				linked = linked,
				locked = if (linked && session is JsonObject) session["locked"].bool else null,
				canLock = linked && session["canLock"].bool,
				canFindPointer = linked && session["canFindPointer"].bool,
				clipboard = linked && link.on("phone-clipboard") == true,
				files = linked && link.on("phone-files") == true,
				find = linked && link.on("phone-find") == true,
			)
		}
		// the wallpaper's colours of the PC in front
		val front = preferred(onlyLinked = true) ?: return
		val theme = front.topic("theme").value ?: return
		val text = theme.toString()
		if (text == prefs.getString("theme", null)) return
		val palette = Palette.fromTheme(theme) ?: return
		prefs.edit().putString("theme", text).apply()
		app.palette.value = palette
	}

	/** The palette last heard from a PC, for the start. */
	fun savedPalette(): Palette? = Palette.fromTheme(dev.pshell.lib.core.parseJson(prefs.getString("theme", null) ?: "null"))

	fun link(id: String): PcLink? = links[id]

	/** The link of a PC from `/api/power` (same device id; by name for a PC that set itself up twice). */
	fun forPc(pc: Pc): PcLink? = links[pc.id] ?: links.values.firstOrNull { it.peer.name.equals(pc.name, ignoreCase = true) }

	fun view(pc: Pc, map: Map<String, LinkView> = views.value): LinkView? = map[pc.id] ?: forPc(pc)?.let { map[it.id] }

	fun preferred(onlyLinked: Boolean = false): PcLink? {
		val linked = links.values.filter { it.linked }.map { it.id }.toSet()
		val peer = Peers.preferred(peers.value.filter { !onlyLinked || it.device in linked }, linked) ?: return null
		return links[peer.device]
	}

	/**
	 * The PC a widget or a share goes to: held open, core asked when no PC is
	 * known yet, and up to [millis] for one to link.
	 */
	private suspend fun target(millis: Long = 12_000): PcLink? {
		if (peers.value.isEmpty()) withTimeoutOrNull(6_000) { refresh() }
		else scope.launch { refresh() }
		withTimeoutOrNull(millis) {
			while (links.values.none { it.linked }) delay(150)
		}
		return preferred(onlyLinked = true)
	}

	// ── actions ────────────────────────────────────────────────────────────
	/** The PC a feature app's call goes to: by id, "" for the preferred one (CoreService). */
	suspend fun resolve(pc: String): PcLink? = if (pc.isEmpty()) target() else link(pc)

	suspend fun <T> held(block: suspend () -> T): T {
		hold()
		try {
			return block()
		} finally {
			release()
		}
	}

	private fun describe(error: Throwable): String = when {
		error is LinkError && error.code == "offline" -> "Not connected"
		error is LinkError && error.code == "timeout" -> "The PC did not answer"
		error is LinkError && error.code == "plugin-off" -> "Off on the PC"
		else -> error.message ?: "Failed"
	}

	private suspend fun attempt(link: PcLink, done: String, block: suspend (PcLink) -> Unit) {
		try {
			if (!link.awaitLinked(10_000)) throw LinkError("offline", "")
			block(link)
			app.say(done)
		} catch (error: kotlinx.coroutines.CancellationException) {
			throw error
		} catch (error: Exception) {
			app.say(describe(error))
		}
	}

	fun clipboard(link: PcLink, text: String) = scope.launch {
		if (text.isEmpty()) return@launch app.say("Clipboard is empty")
		held { attempt(link, "Clipboard sent to ${link.peer.name}") { it.call("clipboard", "set", JsonObject(mapOf("text" to JsonPrimitive(text)))) } }
	}

	fun find(link: PcLink) = scope.launch { held { attempt(link, "${link.peer.name} rings") { it.call("session", "find") } } }

	fun pointer(link: PcLink) = scope.launch { held { attempt(link, "Pointer shown on ${link.peer.name}") { it.call("session", "pointer") } } }

	fun lock(link: PcLink) = scope.launch { held { attempt(link, "${link.peer.name} locked") { it.call("session", "lock") } } }

	/**
	 * Uploads files to the PC's downloads folder. Each file is opened right
	 * here: what another app shared may only be read while the activity that
	 * received it lives.
	 */
	fun send(link: PcLink?, uris: List<Uri>) {
		val files = uris.mapNotNull(::open)
		if (files.isEmpty()) return app.say("No access to the file")
		scope.launch {
			held {
				val target = link ?: target() ?: return@held app.say("No PC reachable").also { files.forEach { runCatching { it.descriptor.close() } } }
				val label = if (files.size == 1) files[0].name else "${files.size} files"
				attempt(target, "$label sent to ${target.peer.name}") { pc ->
					for (file in files) pc.upload(file.name, file.body())
				}
				files.forEach { runCatching { it.descriptor.close() } }
			}
		}
	}

	/** A widget's or a share's text: to the preferred PC's clipboard. */
	fun clipboardToPreferred(text: String) = scope.launch {
		if (text.isEmpty()) return@launch app.say("Clipboard is empty")
		held {
			val target = target() ?: return@held app.say("No PC reachable")
			attempt(target, "Clipboard sent to ${target.peer.name}") { it.call("clipboard", "set", JsonObject(mapOf("text" to JsonPrimitive(text)))) }
		}
	}

	private class Opened(val name: String, val size: Long, val type: String, val descriptor: ParcelFileDescriptor) {
		fun body() = object : RequestBody() {
			override fun contentType() = type.toMediaTypeOrNull()
			override fun contentLength() = size
			override fun isOneShot() = true
			override fun writeTo(sink: BufferedSink) {
				ParcelFileDescriptor.AutoCloseInputStream(descriptor).source().use { sink.writeAll(it) }
			}
		}
	}

	private fun open(uri: Uri): Opened? {
		val resolver = app.contentResolver
		var name = uri.lastPathSegment ?: "file"
		var size = -1L
		runCatching {
			resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
				if (it.moveToFirst()) {
					name = it.getString(0) ?: name
					size = if (it.isNull(1)) -1L else it.getLong(1)
				}
			}
		}
		val type = runCatching { resolver.getType(uri) }.getOrNull()
			?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"
		val descriptor = runCatching { resolver.openFileDescriptor(uri, "r") }.getOrNull() ?: return null
		if (size < 0) size = descriptor.statSize
		return Opened(name, size, type, descriptor)
	}
}
