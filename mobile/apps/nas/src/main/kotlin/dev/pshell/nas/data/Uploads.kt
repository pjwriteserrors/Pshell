package dev.pshell.nas.data

import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.num
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

/** One file of an upload: where it comes from, where it goes, how far it is. */
data class UploadItem(
	val uri: String,
	val name: String,
	val size: Long,
	val target: String,
	/** ms, kept on the NAS as the file's time */
	val mtime: Long?,
	val kind: String,
	val offset: Long = 0,
	val done: Boolean = false,
	/** where the NAS put it (a renamed copy when the name was taken) */
	val path: String = "",
	val error: String = "",
	/** a MediaStore picture or video the phone may delete afterwards */
	val media: Boolean = false,
	/** the shared URI when [uri] is a copy in the app's storage ("" when it is the same) */
	val origin: String = "",
) {
	/** what to delete when the originals go */
	val original: String get() = origin.ifEmpty { uri }

	val sent: Long get() = if (done) size else offset.coerceIn(0, size)

	fun toJson() = json("uri" to uri, "name" to name, "size" to size, "target" to target, "mtime" to mtime, "kind" to kind, "offset" to offset,
		"done" to done, "path" to path, "error" to error, "media" to media, "origin" to origin)

	companion object {
		fun of(it: JsonElement?) = UploadItem(
			it["uri"].str, it["name"].str, it["size"].long, it["target"].str, it["mtime"].num?.toLong(), it["kind"].str, it["offset"].long,
			it["done"].bool, it["path"].str, it["error"].str, it["media"].bool, it["origin"].str,
		)
	}
}

/** Files shared to the NAS together ("14 photos → Photos / 2026 / 12"), uploaded in the background. */
data class UploadJob(
	val id: String,
	val folder: String,
	val items: List<UploadItem>,
	val created: Long,
	val deleteOriginals: Boolean = false,
	val paused: Boolean = false,
	val finished: Long = 0,
	val error: String = "",
	/** the originals were deleted (or that was declined) */
	val cleaned: Boolean = false,
) {
	val total: Long get() = items.sumOf { it.size }
	val sent: Long get() = items.sumOf { it.sent }
	val doneCount: Int get() = items.count { it.done }
	val complete: Boolean get() = items.isNotEmpty() && items.all { it.done }
	val fraction: Float get() = if (total > 0) (sent.toDouble() / total).toFloat() else if (complete) 1f else 0f
	val title: String get() = Format.things(items.map { it.kind })
	val waiting: Boolean get() = !complete && !paused

	/** the next file to send, null when all are there */
	fun next(): UploadItem? = items.firstOrNull { !it.done }

	fun with(item: UploadItem): UploadJob = copy(items = items.map { if (it.uri == item.uri && it.target == item.target) item else it })

	fun toJson() = json("id" to id, "folder" to folder, "items" to items.map { it.toJson() }, "created" to created, "delete" to deleteOriginals,
		"paused" to paused, "finished" to finished, "error" to error, "cleaned" to cleaned)

	companion object {
		fun of(it: JsonElement?) = UploadJob(
			it["id"].str, it["folder"].str, it["items"].list.map(UploadItem::of), it["created"].long, it["delete"].bool, it["paused"].bool,
			it["finished"].long, it["error"].str, it["cleaned"].bool,
		)
	}
}

/** Where shared files go: the folder, by date, renamed. */
object Plan {
	/** `/Photos` + by date → `/Photos/2026/12` (the month the picture was taken) */
	fun folder(base: String, byDate: Boolean, takenMs: Long, zone: ZoneId = ZoneId.systemDefault()): String {
		if (!byDate) return base.ifEmpty { "/" }
		val at = Instant.ofEpochMilli(takenMs).atZone(zone)
		return base.trimEnd('/') + "/%04d/%02d".format(at.year, at.monthValue)
	}

	/** "Urlaub" for 14 files → "Urlaub 01.jpg" … "Urlaub 14.jpg"; one file → "Urlaub.jpg"; blank keeps the name */
	fun name(original: String, rename: String, index: Int, count: Int): String {
		val base = rename.trim().replace('/', '_')
		if (base.isEmpty()) return original.replace('/', '_')
		val ext = original.substringAfterLast('.', "").let { if (it.isEmpty() || it == original) "" else ".$it" }
		if (count <= 1) return base + ext
		val digits = count.toString().length.coerceAtLeast(2)
		return "$base ${(index + 1).toString().padStart(digits, '0')}$ext"
	}

	/** One job from the shared files: each into its folder (by its date), under its name. */
	fun job(base: String, files: List<Shared>, byDate: Boolean, rename: String, deleteOriginals: Boolean, now: Long = System.currentTimeMillis(), zone: ZoneId = ZoneId.systemDefault()): UploadJob {
		val ordered = files.sortedBy { it.taken }
		val items = ordered.mapIndexed { index, file ->
			UploadItem(
				file.uri, file.name, file.size, Paths.join(folder(base, byDate, file.taken, zone), name(file.name, rename, index, ordered.size)),
				file.modified.takeIf { it > 0 }, Kinds.of(file.name), media = file.media, origin = file.origin,
			)
		}
		return UploadJob(UUID.randomUUID().toString().take(12), base, items, now, deleteOriginals = deleteOriginals && items.all { it.media })
	}

	/** the line in Activity and the sheet's preview: "Photos / 2026 / 12" (by date: the month of the newest) */
	fun shown(base: String, byDate: Boolean, takenMs: Long, zone: ZoneId = ZoneId.systemDefault()) = Paths.display(folder(base, byDate, takenMs, zone))

	/**
	 * Where an upload goes on after the NAS answered: its offset (a 409 says
	 * where the NAS really is); never past the file's end, never back below 0.
	 */
	fun resume(item: UploadItem, nasOffset: Long): UploadItem = item.copy(offset = nasOffset.coerceIn(0, item.size))
}

/** A file shared to the app (gallery, Files, any app). */
data class Shared(val uri: String, val name: String, val size: Long, val taken: Long, val modified: Long, val media: Boolean, val origin: String = "")

/** The jobs, kept in a file so a stopped upload goes on after a restart. */
class UploadStore(private val file: File) {
	val jobs = MutableStateFlow<List<UploadJob>>(load())

	private fun load(): List<UploadJob> = runCatching { parseJson(file.readText()).list.map(UploadJob::of) }.getOrDefault(emptyList())

	@Synchronized
	fun update(change: (List<UploadJob>) -> List<UploadJob>) {
		val next = change(jobs.value)
		jobs.value = next
		runCatching {
			file.parentFile?.mkdirs()
			val temp = File(file.parentFile, file.name + ".tmp")
			temp.writeText(JsonArray(next.map { it.toJson() }).toString())
			temp.renameTo(file)
		}
	}

	fun add(job: UploadJob) = update { it + job }

	fun put(job: UploadJob) = update { list -> list.map { if (it.id == job.id) job else it } }

	fun get(id: String) = jobs.value.firstOrNull { it.id == id }

	/** finished jobs older than a day go */
	fun tidy(now: Long = System.currentTimeMillis()) = update { list -> list.filter { !(it.complete && it.finished > 0 && now - it.finished > 86_400_000L && (it.cleaned || !it.deleteOriginals)) } }

	fun waiting(): List<UploadJob> = jobs.value.filter { it.waiting }
}
