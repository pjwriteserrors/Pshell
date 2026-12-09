package dev.pshell.nas.data

import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.isNull
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject

/** JSON from Kotlin values (maps, lists, strings, numbers, booleans, null). */
fun json(vararg pairs: Pair<String, Any?>): JsonObject = JsonObject(pairs.associate { it.first to toJson(it.second) })

fun toJson(value: Any?): JsonElement = when (value) {
	null -> JsonNull
	is JsonElement -> value
	is String -> JsonPrimitive(value)
	is Number -> JsonPrimitive(value)
	is Boolean -> JsonPrimitive(value)
	is Map<*, *> -> JsonObject(value.entries.associate { it.key.toString() to toJson(it.value) })
	is Collection<*> -> JsonArray(value.map(::toJson))
	else -> JsonPrimitive(value.toString())
}

/** An answer's list, whether it comes bare or as `{key: [...]}`. */
fun listIn(json: JsonElement?, key: String): List<JsonElement> = json[key].list.ifEmpty { json.list }

/** A file or folder on the NAS (docs/nas.md › Files, Entry). */
data class Entry(
	val name: String,
	val path: String,
	val dir: Boolean,
	val size: Long,
	/** seconds */
	val mtime: Double,
	val mime: String,
	val kind: String,
	val thumb: Boolean,
	val favorite: Boolean,
	/** what a folder holds directly (`ls?counts=1`), null when not asked */
	val items: Int? = null,
	val folders: Int? = null,
) {
	val parent: String get() = Paths.parent(path)
	val ext: String get() = name.substringAfterLast('.', "").lowercase()

	/** the kind by the NAS, else by the name */
	val type: String get() = if (dir) "folder" else kind.takeIf { it.isNotEmpty() && it != "other" } ?: Kinds.of(name)

	fun toJson(): JsonObject = json("name" to name, "path" to path, "dir" to dir, "size" to size, "mtime" to mtime, "mime" to mime, "kind" to kind,
		"thumb" to thumb, "favorite" to favorite, "items" to items, "folders" to folders)

	companion object {
		fun of(it: JsonElement?): Entry = Entry(
			it["name"].str.ifEmpty { it["path"].str.substringAfterLast('/') }, it["path"].str, it["dir"].bool, it["size"].long, it["mtime"].num ?: 0.0,
			it["mime"].str, it["kind"].str, it["thumb"].bool, it["favorite"].bool,
			it["items"].takeUnless { v -> v.isNull }?.long?.toInt(), it["folders"].takeUnless { v -> v.isNull }?.long?.toInt(),
		)

		fun list(json: JsonElement?): List<Entry> = listIn(json, "entries").map(::of).filter { it.path.isNotEmpty() }
	}
}

/** What a file is by its name, for files the NAS has not looked at (the same groups as the server's kind_of). */
object Kinds {
	private val groups = mapOf(
		"image" to setOf("jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "avif", "bmp", "tif", "tiff", "svg", "dng", "raw", "cr2", "nef", "arw"),
		"video" to setOf("mp4", "mkv", "webm", "mov", "avi", "m4v", "wmv", "flv", "mpg", "mpeg", "ts", "3gp"),
		"audio" to setOf("mp3", "flac", "ogg", "opus", "m4a", "wav", "aac", "wma", "alac"),
		"pdf" to setOf("pdf"),
		"text" to setOf("txt", "md", "log", "csv", "json", "yaml", "yml", "toml", "ini", "srt", "vtt", "xml"),
		"archive" to setOf("zip", "7z", "rar", "tar", "gz", "bz2", "xz", "zst", "tgz"),
		"office" to setOf("doc", "docx", "odt", "xls", "xlsx", "ods", "ppt", "pptx", "odp", "rtf"),
	)

	fun of(name: String): String {
		val ext = name.substringAfterLast('.', "").lowercase()
		return groups.entries.firstOrNull { ext in it.value }?.key ?: "other"
	}

	/** the shell's icon of a kind */
	fun icon(type: String, favorite: Boolean = false): String = when (type) {
		"folder" -> if (favorite) "folder_star_outline" else "folder_outline"
		"image" -> "image_outline"
		"video" -> "file_video_outline"
		"audio" -> "file_music_outline"
		"pdf" -> "file_pdf_box"
		"archive" -> "zip_box_outline"
		else -> "file_document_outline"
	}
}

/** A picture of the photo index (`/api/photos`). */
data class Photo(val path: String, val taken: Long, val place: String, val country: String, val people: List<Int>, val width: Int, val height: Int) {
	val name: String get() = path.substringAfterLast('/')
	val video: Boolean get() = Kinds.of(name) == "video"

	companion object {
		fun of(it: JsonElement?) = Photo(
			it["path"].str, (it["taken"].num ?: 0.0).toLong(), it["place"].str, it["country"].str, it["people"].list.map { p -> p.long.toInt() },
			it["width"].long.toInt(), it["height"].long.toInt(),
		)

		fun list(json: JsonElement?): List<Photo> = listIn(json, "photos").map(::of).filter { it.path.isNotEmpty() }
	}
}

data class Person(val id: Int, val name: String, val count: Int, val cover: String) {
	companion object {
		fun list(json: JsonElement?) = listIn(json, "people").map { Person(it["id"].long.toInt(), it["name"].str, it["count"].long.toInt(), it["cover"].str) }
	}
}

data class Place(val place: String, val country: String, val count: Int) {
	companion object {
		fun list(json: JsonElement?) = listIn(json, "places").map { Place(it["place"].str, it["country"].str, it["count"].long.toInt()) }.filter { it.place.isNotEmpty() }
	}
}

/** A compute task of the NAS (docs/nas.md › Tasks). */
data class NasTask(
	val id: String, val type: String, val label: String, val paths: List<String>, val state: String, val where: String,
	val progress: Double, val text: String, val error: String, val created: Double, val finished: Double?, val auto: Boolean, val result: JsonElement?,
) {
	val open: Boolean get() = state in setOf("queued", "running", "waiting_pc")

	companion object {
		fun of(it: JsonElement?) = NasTask(
			it["id"].str, it["type"].str, it["label"].str, it["paths"].list.map { p -> p.str }, it["state"].str, it["where"].str,
			it["progress"].num ?: 0.0, it["text"].str, it["error"].str, it["created"].num ?: 0.0, it["finished"].num, it["auto"].bool, it["result"],
		)

		fun list(json: JsonElement?) = listIn(json, "tasks").map(::of).filter { it.id.isNotEmpty() }
	}
}

data class Share(val id: String, val kind: String, val paths: List<String>, val url: String, val expires: Double?, val downloads: Int, val maxDownloads: Int?, val note: String) {
	fun active(now: Double) = (expires == null || expires <= 0 || expires > now) && (maxDownloads == null || maxDownloads <= 0 || downloads < maxDownloads)

	companion object {
		fun list(json: JsonElement?) = listIn(json, "shares").map {
			Share(it["id"].str, it["kind"].str, it["paths"].list.map { p -> p.str }, it["url_public"].str.ifEmpty { it["url"].str }, it["expires"].num,
				it["downloads"].long.toInt(), it["max_downloads"].num?.toInt(), it["note"].str)
		}
	}
}

data class TrashItem(val id: String, val path: String, val name: String, val size: Long, val dir: Boolean, val deleted: Double) {
	companion object {
		fun list(json: JsonElement?) = listIn(json, "entries").map {
			TrashItem(it["id"].str, it["path"].str, it["name"].str.ifEmpty { it["path"].str.substringAfterLast('/') }, it["size"].long, it["dir"].bool, it["deleted"].num ?: 0.0)
		}
	}
}

/** Files that are the same (or look the same): [size] is what the extra copies take. */
data class DupeGroup(val size: Long, val kind: String, val paths: List<String>, val each: Long) {
	val extra: Int get() = (paths.size - 1).coerceAtLeast(0)

	companion object {
		fun list(json: JsonElement?) = listIn(json, "groups").map {
			DupeGroup(it["size"].long, it["kind"].str, it["paths"].list.map { p -> p.str }, it["each"].long)
		}.filter { it.paths.size > 1 }

		/** "318 files · 41 GB": the extra copies and what they take */
		fun total(groups: List<DupeGroup>): Pair<Int, Long> = groups.sumOf { it.extra } to groups.sumOf { it.size }
	}
}

/** A PC's last backup as it put it in the NAS's kv `backup/<host>`. */
data class Backup(val host: String, val last: Double, val ok: Boolean, val size: Long, val error: String, val next: Double) {
	companion object {
		fun list(json: JsonElement?): List<Backup> = (json as? JsonObject).orEmpty().map { (key, item) ->
			val value = item["value"].takeUnless { it.isNull } ?: item
			Backup(value["host"].str.ifEmpty { key }, value["last"].num ?: 0.0, value["ok"].takeUnless { it.isNull }?.bool ?: true, value["size"].long, value["error"].str, value["next"].num ?: 0.0)
		}.sortedByDescending { it.last }
	}
}

data class Disk(val total: Long, val free: Long, val used: Long) {
	val fraction: Float get() = if (total > 0) used.toFloat() / total else 0f
}

data class Status(val disk: Disk, val worker: Boolean, val workerName: String, val queued: Int, val running: Int) {
	companion object {
		fun of(json: JsonElement?) = Status(
			Disk(json["disk"]["total"].long, json["disk"]["free"].long, json["disk"]["used"].long),
			json["worker"]["connected"].bool, json["worker"]["device"].str, json["tasks"]["queued"].long.toInt(), json["tasks"]["running"].long.toInt(),
		)
	}
}

/** `/api/du`: a folder's size and its children's, plus the bytes per kind (`kinds=1`). */
data class Du(val name: String, val path: String, val size: Long, val children: List<Du>, val files: Boolean = false, val kinds: Map<String, Long> = emptyMap()) {
	companion object {
		fun of(json: JsonElement?): Du = Du(
			json["name"].str, json["path"].str, json["size"].long, json["children"].list.map(::of), json["files"].bool,
			(json["kinds"] as? JsonObject).orEmpty().mapValues { (_, v) -> v["size"].takeUnless { it.isNull }?.long ?: v.long },
		)

		/**
		 * The folders that take the most: each top folder, or its biggest
		 * child when that holds most of it ("Videos / Serien"), largest first,
		 * with their share of the largest.
		 */
		fun largest(root: Du, count: Int = 5): List<Pair<Du, Float>> {
			val picked = root.children.filter { !it.files && it.size > 0 }.map { top ->
				val biggest = top.children.filter { !it.files }.maxByOrNull { it.size }
				if (biggest != null && biggest.size >= top.size * 0.7) biggest else top
			}.sortedByDescending { it.size }.take(count)
			val max = picked.maxOfOrNull { it.size }?.takeIf { it > 0 } ?: return emptyList()
			return picked.map { it to it.size.toFloat() / max }
		}

		/** The legend: Videos, Photos, Music and the rest, biggest first, without empty ones. */
		fun legend(kinds: Map<String, Long>): List<Pair<String, Long>> {
			val named = listOf("video" to "Videos", "image" to "Photos", "audio" to "Music")
			val out = named.map { (kind, label) -> label to (kinds[kind] ?: 0L) }.toMutableList()
			out += "Other" to kinds.filterKeys { key -> named.none { it.first == key } }.values.sum()
			return out.filter { it.second > 0 }.sortedByDescending { it.second }
		}
	}
}

/** NAS paths. */
object Paths {
	fun parent(path: String): String = path.trimEnd('/').substringBeforeLast('/', "").ifEmpty { "/" }

	fun join(folder: String, name: String): String = folder.trimEnd('/') + "/" + name.trim('/').replace('/', '_')

	/** "/Photos/2026/12" → "Photos / 2026 / 12", "/" → "NAS" */
	fun display(path: String): String = path.trim('/').split('/').filter { it.isNotEmpty() }.joinToString(" / ").ifEmpty { "NAS" }

	/** the crumbs of a path: ("/", "NAS"), ("/Documents", "Documents"), … */
	fun crumbs(path: String): List<Pair<String, String>> {
		val parts = path.trim('/').split('/').filter { it.isNotEmpty() }
		return listOf("/" to "NAS") + parts.indices.map { index -> "/" + parts.take(index + 1).joinToString("/") to parts[index] }
	}

	/** a NAS path as the shell's sync names it (`nas:/…`, docs/sync.md › Progress) */
	fun syncWhere(path: String) = "nas:/" + path.trimStart('/')
}

fun JsonElement?.objectOrEmpty(): JsonObject = (this as? JsonObject) ?: JsonObject(emptyMap())

internal fun JsonElement.asObject(): JsonObject = jsonObject
