package dev.pshell.nas.data

import dev.pshell.lib.ui.tr
import android.content.Context
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import dev.pshell.lib.link.CoreConnection
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import java.io.File
import java.io.IOException
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** The last answers as JSON files, so the app and the widgets start with them (offline too). */
class Cache(private val dir: File) {
	init {
		dir.mkdirs()
	}

	fun read(name: String): JsonElement? = runCatching { File(dir, "$name.json").takeIf { it.exists() }?.readText()?.let(::parseJson) }.getOrNull()?.takeUnless { it is JsonNull }

	fun write(name: String, json: JsonElement) {
		runCatching {
			val temp = File(dir, "$name.json.tmp")
			temp.writeText(json.toString())
			temp.renameTo(File(dir, "$name.json"))
		}
	}

	fun file(name: String) = File(dir, name)
}

/** "A year ago": the day a year back that has pictures (or the nearest within three days), its place and pictures. */
data class YearAgo(val day: LocalDate, val place: String, val photos: List<Photo>) {
	companion object {
		fun pick(photos: List<Photo>, target: LocalDate, zone: ZoneId = ZoneId.systemDefault()): YearAgo? {
			val byDay = photos.filter { it.taken > 0 }.groupBy { Instant.ofEpochSecond(it.taken).atZone(zone).toLocalDate() }
			val day = byDay.keys.filter { kotlin.math.abs(Format.daysBetween(target, it)) <= 3 }
				.minWithOrNull(compareBy({ kotlin.math.abs(Format.daysBetween(target, it)) }, { it })) ?: return null
			val list = byDay.getValue(day).sortedBy { it.taken }
			val place = list.groupingBy { it.place }.eachCount().filterKeys { it.isNotEmpty() }.maxByOrNull { it.value }?.key.orEmpty()
			return YearAgo(day, place, list)
		}

		/** the line under it: "Dec 8, 2025 · Lisbon · 23 photos" */
		fun line(memory: YearAgo) = listOf(Format.date(memory.day), memory.place, Format.count(memory.photos.size, "photo")).filter { it.isNotEmpty() }.joinToString(" · ")
	}
}

/**
 * What the screens and widgets show, from the NAS (and pcore's progress),
 * kept in [Cache]; refreshed on demand, while the app is in front and by the
 * background job.
 */
class Repo(private val context: Context, val core: CoreConnection, val nas: Nas, val offline: Offline, val uploads: UploadStore, val progress: ProgressSync) {
	val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
	val cache = Cache(File(context.filesDir, "cache"))
	val prefs = context.getSharedPreferences("nas-app", Context.MODE_PRIVATE)

	val message = MutableStateFlow<String?>(null)
	val recent = MutableStateFlow(cache.read("recent")?.let(Entry::list).orEmpty())
	val favorites = MutableStateFlow(cache.read("favorites")?.let(Entry::list).orEmpty())
	val status = MutableStateFlow(cache.read("status")?.let(Status::of))
	val storage = MutableStateFlow(cache.read("du")?.let(Du::of))
	val dupes = MutableStateFlow(cache.read("dupes")?.let(DupeGroup::list))
	val shares = MutableStateFlow(cache.read("shares")?.let(Share::list).orEmpty())
	val trash = MutableStateFlow(cache.read("trash")?.let(TrashItem::list))
	val backups = MutableStateFlow(cache.read("backups")?.let(Backup::list).orEmpty())
	val tasks = MutableStateFlow(cache.read("tasks")?.let(NasTask::list).orEmpty())
	val types = MutableStateFlow<Map<String, String>>(emptyMap())
	val yearAgo = MutableStateFlow(cache.read("yearago")?.let { saved -> YearAgo(LocalDate.parse(saved["day"].str.ifEmpty { return@let null }), saved["place"].str, Photo.list(saved["photos"])) })

	/** raised when anything a widget shows changed */
	val changes = MutableStateFlow(0)

	fun say(text: String) {
		message.value = text
	}

	private fun bump() {
		changes.value += 1
	}

	/** A call that may fail quietly (offline): the cache stays. */
	private suspend fun <T> quietly(block: suspend () -> T): T? = try {
		block()
	} catch (error: IOException) {
		null
	} catch (error: dev.pshell.lib.core.ApiError) {
		null
	}

	// ── folders ────────────────────────────────────────────────────────────
	fun cachedList(path: String): List<Entry>? = cache.read("ls-${Nas.hash(path)}")?.let(Entry::list)

	suspend fun list(path: String): List<Entry> {
		val entries = nas.ls(path)
		cache.write("ls-${Nas.hash(path)}", JsonArray(entries.map { it.toJson() }))
		return entries
	}

	// ── refreshing ─────────────────────────────────────────────────────────
	suspend fun refreshFiles() {
		quietly { nas.recent(12) }?.let { list ->
			recent.value = list
			cache.write("recent", JsonArray(list.map { it.toJson() }))
			bump()
		}
		quietly { nas.favorites() }?.let { list ->
			favorites.value = list
			cache.write("favorites", JsonArray(list.map { it.toJson() }))
		}
		refreshShares()
	}

	suspend fun refreshShares() {
		quietly { nas.get("/api/shares") }?.let { json ->
			shares.value = Share.list(json)
			cache.write("shares", json)
		}
	}

	suspend fun refreshStatus() {
		quietly { nas.get("/api/status") }?.let { json ->
			status.value = Status.of(json)
			cache.write("status", json)
			bump()
		}
	}

	suspend fun refreshStorage() {
		refreshStatus()
		quietly { nas.get("/api/du", "path" to "/", "depth" to 2, "kinds" to 1) }?.let { json ->
			storage.value = Du.of(json)
			cache.write("du", json)
		}
		quietly { nas.get("/api/dupes", "mode" to "exact") }?.let { json ->
			dupes.value = DupeGroup.list(json)
			cache.write("dupes", json)
		}
		quietly { nas.get("/api/trash") }?.let { json ->
			trash.value = TrashItem.list(json)
			cache.write("trash", json)
		}
		refreshShares()
	}

	suspend fun refreshActivity() {
		refreshStatus()
		if (types.value.isEmpty()) quietly { nas.taskTypes() }?.let { types.value = it }
		quietly { nas.get("/api/tasks") }?.let { json ->
			tasks.value = NasTask.list(json)
			cache.write("tasks", json)
		}
		quietly { nas.get("/api/kv/backup") }?.let { json ->
			backups.value = Backup.list(json)
			cache.write("backups", json)
		}
	}

	suspend fun refreshTasks() {
		quietly { nas.get("/api/tasks") }?.let { json -> tasks.value = NasTask.list(json) }
	}

	/** The pictures of a year ago (a day each run), its cover kept as a file for the widget. */
	suspend fun refreshYearAgo(zone: ZoneId = ZoneId.systemDefault()) {
		val target = LocalDate.now().minusYears(1)
		val from = target.minusDays(3).atStartOfDay(zone).toEpochSecond()
		val to = target.plusDays(4).atStartOfDay(zone).toEpochSecond()
		val photos = quietly { nas.photos(from = from, to = to, limit = 2000) } ?: return
		val memory = YearAgo.pick(photos, target, zone)
		yearAgo.value = memory
		cache.write("yearago", if (memory == null) JsonNull else json("day" to memory.day.toString(), "place" to memory.place,
			"photos" to memory.photos.map { mapOf("path" to it.path, "taken" to it.taken, "place" to it.place) }))
		val cover = cache.file("yearago.img")
		if (memory == null) cover.delete()
		else if (prefs.getString("yearago-cover", "") != memory.photos.first().path || !cover.exists()) {
			quietly { nas.downloadThumb(memory.photos.first().path, cover) }?.let { prefs.edit().putString("yearago-cover", memory.photos.first().path).apply() }
		}
		bump()
	}

	fun refreshAll() {
		scope.launch {
			refreshFiles()
			refreshStatus()
		}
	}

	// ── progress (pcore's `progress`) ──────────────────────────────────────
	fun seen(entry: Entry): Seen? = progress.get(if (entry.type == "pdf") "pdf" else "video", entry.name, entry.size)

	fun pullProgress() {
		scope.launch(Dispatchers.IO) { quietly { progress.pull() }?.let { bump() } }
	}
}

/** A thumbnail of the NAS to a file (for widgets, which cannot load pictures themselves). */
suspend fun Nas.downloadThumb(path: String, target: File, size: Int = 1024): File = kotlinx.coroutines.runInterruptible(Dispatchers.IO) {
	client.newCall(okhttp3.Request.Builder().url(thumbUrl(path, size)).build()).execute().use { response ->
		if (!response.isSuccessful) throw NasError(response.code, "", tr("No thumbnail"))
		target.parentFile?.mkdirs()
		val temp = File(target.parentFile, target.name + ".tmp")
		response.body.byteStream().use { input -> temp.outputStream().use { input.copyTo(it) } }
		temp.renameTo(target)
	}
	target
}
