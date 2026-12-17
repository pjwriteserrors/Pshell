package dev.pshell.files.data

import dev.pshell.lib.ui.tr
import android.content.Context
import android.content.SharedPreferences
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.num
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.link.LinkError
import dev.pshell.lib.link.PcState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/** A file of the phone on its way to a PC, opened while its grant lasts. */
class Outgoing(val name: String, val size: Long, val type: String, val input: InputStream)

/**
 * The Files app's data (docs/files-app.md): everything comes from the PCs
 * through the base app's link – the file manager (`library`), the browser's
 * downloads (`downloads`), the torrents (`torrents`), the shelves (`shelves`)
 * and the transfers between the PCs (`pcs`); what the phone itself sent and
 * fetched is kept here ([Transfers]).
 */
class Repo(private val context: Context, val core: CoreConnection, val scope: CoroutineScope) {
	val prefs: SharedPreferences = context.getSharedPreferences("files-app", Context.MODE_PRIVATE)

	/** the PC the Files and Downloads tabs show (core's device id), [PHONE] for the phone, "" the first linked */
	val selected = MutableStateFlow(prefs.getString("pc", "").orEmpty())

	/** the PC whose downloads and torrents Transfers shows ("" the first linked) */
	val transferPc = MutableStateFlow(prefs.getString("transfer-pc", "").orEmpty())

	/** the NAS as a place of Files (the NAS app keeps photos, backups, storage) */
	lateinit var nas: dev.pshell.files.nas.Nas
	lateinit var offline: dev.pshell.files.nas.NasOffline

	val library = MutableStateFlow<Library?>(null)
	val downloads = MutableStateFlow(Downloads.Empty)
	val torrents = MutableStateFlow<Torrents?>(null)
	val shelves = MutableStateFlow(Shelves.of(parseJson(prefs.getString("shelves", null) ?: "null")) ?: Shelves.Empty)

	/** each linked PC's `pcs` (its transfers with the other PCs), by core's id */
	val pcsViews = MutableStateFlow<Map<String, PcsView>>(emptyMap())

	val transfers = Transfers(File(context.filesDir, "transfers.json"))

	/** a magnet or torrent link to add, shown as the card on Downloads */
	val magnet = MutableStateFlow<String?>(null)

	/** what the Downloads widget shows, kept for when the app is not running */
	val summary = MutableStateFlow(Summary.of(parseJson(prefs.getString("summary", null) ?: "null")))

	val message = MutableStateFlow<String?>(null)
	private val jobs = ConcurrentHashMap<String, Job>()

	fun say(text: String) {
		message.value = text
	}

	fun select(id: String) {
		if (id == selected.value) return
		selected.value = id
		prefs.edit().putString("pc", id).apply()
		library.value = null
	}

	fun selectTransfers(id: String) {
		transferPc.value = id
		prefs.edit().putString("transfer-pc", id).apply()
		downloads.value = Downloads.Empty
		torrents.value = null
	}

	/** The PC shown: the chosen one, else the first linked, else the first. */
	fun pc(pcs: List<PcState> = core.pcs.value): PcState? = choose(selected.value, pcs)

	fun name(pc: String): String = if (pc == NAS) "NAS" else core.pcs.value.firstOrNull { it.id == pc }?.name ?: tr("PC")

	fun describe(error: Throwable): String = when {
		error is LinkError && error.code == "offline" -> tr("No PC is connected")
		error is LinkError && error.code == "plugin-off" -> tr("Off on the PC")
		error is LinkError && error.code == "unknown-action" -> tr("Update the shell on the PC")
		error is LinkError && error.code == "timeout" -> tr("The PC did not answer")
		error is LinkError && error.code == "old-core" -> tr("Update netcore")
		else -> error.message?.takeIf { it.isNotBlank() } ?: tr("Failed")
	}

	// ── snapshots ──────────────────────────────────────────────────────────
	fun takeShelves(json: JsonElement?) {
		val shelves = Shelves.of(json) ?: return
		this.shelves.value = shelves
		prefs.edit().putString("shelves", json.toString()).apply()
	}

	fun takeDownloads(json: JsonElement?) {
		downloads.value = Downloads.of(json) ?: Downloads.Empty
	}

	fun widgetDownloads(downloads: Downloads?) {
		val next = Summary.of(downloads ?: return)
		if (next.copy(at = summary.value.at) == summary.value) return
		summary.value = next
		prefs.edit().putString("summary", next.json().toString()).apply()
	}

	fun takePcs(pc: String, json: JsonElement?) {
		val view = PcsView.of(json)
		pcsViews.value = if (view == null) pcsViews.value - pc else pcsViews.value + (pc to view)
	}

	// ── calls ──────────────────────────────────────────────────────────────
	suspend fun call(pc: String, topic: String, action: String, args: JsonObject = obj(), timeout: Int = 20): JsonElement? =
		core.call(pc, topic, action, args, timeout)

	/** A call whose answer nobody needs; a failure is said, [done] too when given. */
	fun act(pc: String, topic: String, action: String, args: JsonObject = obj(), done: String? = null, then: (JsonElement?) -> Unit = {}) = scope.launch {
		try {
			val answer = call(pc, topic, action, args)
			if (done != null) say(done)
			then(answer)
		} catch (error: LinkError) {
			say(describe(error))
		}
	}

	suspend fun list(pc: String, path: String): Listing = if (pc == NAS) Listing(path.substringAfterLast('/').ifEmpty { "NAS" }, path, path.substringBeforeLast('/', ""), nas.ls(path), false)
	else Listing.of(call(pc, "library", "list", obj("path" to path)), path.substringAfterLast('/'))

	suspend fun tagged(pc: String, tag: Tag): Listing = Listing.of(call(pc, "library", "tagged", obj("id" to tag.id)), tag.name)

	suspend fun collection(pc: String, collection: Collection): Listing =
		Listing.of(call(pc, "library", "collection", obj("id" to collection.id)), collection.name)

	suspend fun search(pc: String, path: String, query: String): Listing = if (pc == NAS) Listing("“$query”", path, "", nas.search(query, path.takeIf { it != "/" }.orEmpty()), false)
	else Listing.of(call(pc, "library", "search", obj("path" to path, "query" to query), 60), "“$query”")

	/** The thumbnail's `/blob/…`, "" when there is none. */
	suspend fun thumb(pc: String, path: String): String = call(pc, "library", "thumb", obj("path" to path, "size" to 256), 20)["url"].str

	/** `{width, height, duration}` as far as the PC knows. */
	suspend fun info(pc: String, path: String): JsonElement? = if (pc == NAS) null else runCatching { call(pc, "library", "info", obj("path" to path), 10) }.getOrNull()

	/** A file of a PC as a stream: `library read` hands out its `/blob/…`. */
	suspend fun open(pc: String, path: String): Pair<InputStream, Long> {
		if (pc == NAS) return nas.stream(path)
		val answer = call(pc, "library", "read", obj("path" to path))
		val blob = answer["url"].str
		val stream = core.stream(pc, blob) ?: throw LinkError("offline", tr("The file could not be fetched"))
		return stream to answer["size"].long
	}

	/** A PC's file in the app's cache, for a viewer or another app; kept while its size is the same. */
	suspend fun cached(pc: String, entry: Entry, progress: (Float) -> Unit = {}): File = if (pc == NAS) nas.local(entry.path, offline) { done, total -> if (total > 0) progress(done.toFloat() / total) } else withContext(Dispatchers.IO) {
		val folder = File(context.cacheDir, "pc/" + digest("$pc|${entry.path}").take(16)).apply { mkdirs() }
		val target = File(folder, entry.name.replace('/', '_'))
		if (target.isFile && entry.size > 0 && target.length() == entry.size) return@withContext target
		val (input, size) = open(pc, entry.path)
		val total = if (size > 0) size else entry.size
		val partial = File(folder, target.name + ".part")
		try {
			input.use { source ->
				partial.outputStream().use { sink ->
					val buffer = ByteArray(256 * 1024)
					var done = 0L
					while (true) {
						val count = source.read(buffer)
						if (count < 0) break
						sink.write(buffer, 0, count)
						done += count
						if (total > 0) progress(done.toFloat() / total)
					}
				}
			}
			partial.renameTo(target)
		} finally {
			partial.delete()
		}
		trimCache()
		target
	}

	/** The viewer's copies stay below 1 GB, the oldest go first. */
	private fun trimCache() {
		val files = File(context.cacheDir, "pc").walkTopDown().filter { it.isFile }.sortedBy { it.lastModified() }.toMutableList()
		var total = files.sumOf { it.length() }
		while (total > 1L shl 30 && files.isNotEmpty()) {
			val oldest = files.removeAt(0)
			total -= oldest.length()
			oldest.delete()
		}
	}

	// ── torrents ───────────────────────────────────────────────────────────
	fun addTorrent(pc: String, uri: String) = scope.launch {
		try {
			val answer = call(pc, "torrents", "add", obj("uri" to uri.trim()), 60)
			magnet.value = null
			say(tr("%s added on %s", answer["name"].str.ifEmpty { Format.torrentName(uri) }, name(pc)))
		} catch (error: LinkError) {
			say(describe(error))
		}
	}

	// ── the phone's own transfers ──────────────────────────────────────────
	/**
	 * Files of the phone to a PC: into its downloads, a folder it handed a
	 * ticket for ([folder], "" none) or onto a shelf ([shelf]: an id or "new").
	 */
	fun upload(pc: PcState, files: List<Outgoing>, folder: String = "", shelf: String = "", to: String = pc.name) {
		if (files.isEmpty()) return
		val id = "up-" + System.nanoTime()
		val total = files.sumOf { it.size.coerceAtLeast(0) }
		val label = if (files.size == 1) files[0].name else "${files.size} files"
		transfers.start(Move(id, label, "Phone", to, total, pc = pc.id))
		jobs[id] = scope.launch(Dispatchers.IO) {
			var before = 0L
			var last: String = ""
			try {
				val query = mutableMapOf<String, String>()
				if (folder.isNotEmpty()) query["ticket"] = call(pc.id, "library", "upload", obj("folder" to folder))["ticket"].str
				if (shelf.isNotEmpty()) query["shelf"] = shelf
				for (file in files) {
					val answer = core.upload(pc.id, file.name, file.input, file.size, file.type, query) { done -> transfers.progress(id, before + done) }
					before += file.size.coerceAtLeast(0)
					last = answer["path"].str
				}
				transfers.end(id, true) { it.copy(path = if (files.size == 1) last else last.substringBeforeLast('/')) }
				say(tr("%s sent to %s", label, to))
			} catch (error: Exception) {
				if (error is kotlinx.coroutines.CancellationException) transfers.end(id, false) else {
					transfers.end(id, false) { it.copy(error = describe(error)) }
					say(describe(error))
				}
				files.forEach { runCatching { it.input.close() } }
			} finally {
				jobs.remove(id)
			}
		}
	}

	fun cancel(id: String) {
		jobs[id]?.cancel()
	}

	fun job(id: String, job: Job) {
		jobs[id] = job
		job.invokeOnCompletion { jobs.remove(id) }
	}

	companion object {
		const val PHONE = "phone"
		const val NAS = "nas"

		/** Pure: the PC the app shows. */
		fun choose(selected: String, pcs: List<PcState>): PcState? =
			pcs.firstOrNull { it.id == selected } ?: pcs.firstOrNull { it.linked } ?: pcs.firstOrNull()

		/** Offline, or when it was last seen */
		fun offline(pc: PcState): String = Format.ago(Format.millis(pc.lastSeen))

		fun digest(text: String): String =
			MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

		/**
		 * Pure: what the Transfers screen lists as recent – the PCs' own (each
		 * transfer once, though both ends may tell it) and the phone's, newest first.
		 */
		fun recent(views: Map<String, PcsView>, names: Map<String, String>, mine: List<Move>, limit: Int = 20): List<Line> {
			val lines = mutableListOf<Line>()
			for ((pc, view) in views) {
				val here = view.name.ifEmpty { names[pc].orEmpty() }
				for (transfer in view.recent) {
					val (from, to) = if (transfer.direction == "in") transfer.peerName to here else here to transfer.peerName
					// the same transfer told by both PCs: the same ends and label, ending within 90 s
					val landed = if (transfer.direction == "in") transfer.paths.firstOrNull().orEmpty() else ""
					val line = Line("$pc/${transfer.id}/${transfer.direction}", transfer.label, from, to, transfer.at, transfer.failed, pc, landed)
					val same = lines.indexOfFirst {
						it.label == transfer.label && setOf(it.from.lowercase(), it.to.lowercase()) == setOf(from.lowercase(), to.lowercase()) && kotlin.math.abs(it.at - transfer.at) < 90_000
					}
					// the receiving end knows where it landed
					if (same < 0) lines += line else if (lines[same].path.isEmpty() && landed.isNotEmpty()) lines[same] = line
				}
			}
			for (move in mine) lines += Line(move.id, move.label, move.from, move.to, move.at, move.state == Move.FAILED, move.pc, move.path, move.uri)
			return lines.sortedByDescending { it.at }.take(limit)
		}
	}
}

/** The Downloads widget: the speed and the first running download of the PC. */
data class Summary(val pc: String, val speed: Double, val name: String, val fraction: Float, val eta: Double, val running: Int, val at: Long) {
	fun json(): JsonElement = obj("pc" to pc, "speed" to speed, "name" to name, "fraction" to fraction, "eta" to eta, "running" to running, "at" to at)

	companion object {
		fun of(downloads: Downloads, pc: String = ""): Summary {
			val first = downloads.running.firstOrNull()
			return Summary(pc, downloads.speed, first?.name.orEmpty(), first?.fraction ?: 0f, first?.eta ?: -1.0, downloads.running.size, System.currentTimeMillis())
		}

		fun of(json: JsonElement?): Summary = Summary(
			json["pc"].str, json["speed"].num ?: 0.0, json["name"].str, (json["fraction"].num ?: 0.0).toFloat(), json["eta"].num ?: -1.0,
			json["running"].long.toInt(), json["at"].long,
		)
	}
}

/** A row of the Transfers screen's recent list. */
data class Line(
	val id: String, val label: String, val from: String, val to: String, val at: Long, val failed: Boolean,
	val pc: String, val path: String, val uri: String = "",
)
