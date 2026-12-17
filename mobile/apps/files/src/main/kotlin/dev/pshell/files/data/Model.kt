package dev.pshell.files.data

import dev.pshell.lib.ui.tr
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

// What the PC's topics say (core/phone/*Topic.qml, scripts/phone features/pcs.py),
// read without a schema: a field that is missing is empty, never an error.

/** A file or folder of a PC (topic `library`). */
data class Entry(
	val name: String,
	val path: String,
	val dir: Boolean,
	val size: Long = 0,
	/** ms */
	val mtime: Long = 0,
	val mime: String = "",
	val favorite: Boolean = false,
	val tags: List<String> = emptyList(),
	val collections: List<String> = emptyList(),
	/** when it was opened on the PC (recent), ms */
	val at: Long = 0,
) {
	val parent: String get() = path.substringBeforeLast('/', "").ifEmpty { "/" }
	val kind: Kind get() = Kind.of(name, mime, dir)

	companion object {
		fun of(json: JsonElement?): Entry? {
			val path = json["path"].str
			if (path.isEmpty()) return null
			return Entry(
				json["name"].str.ifEmpty { path.substringAfterLast('/') }, path, json["dir"].bool, json["size"].long,
				Format.millis(json["mtime"].num ?: 0.0), json["mime"].str, json["favorite"].bool,
				json["tags"].list.map { it.str }, json["collections"].list.map { it.str }, Format.millis(json["at"].num ?: 0.0),
			)
		}

		fun list(json: JsonElement?): List<Entry> = json.list.mapNotNull(::of)
	}
}

/** What a file is, for its icon, its colour and which viewer shows it. */
enum class Kind(val icon: String) {
	Folder("folder"), Image("image_outline"), Video("movie_outline"), Audio("music_note"), Pdf("file_pdf_box"),
	Archive("zip_box_outline"), Disc("disc"), Text("file_document_outline"), Other("file_outline");

	val thumbnailed: Boolean get() = this == Image || this == Video || this == Pdf

	companion object {
		fun of(name: String, mime: String, dir: Boolean = false): Kind {
			if (dir) return Folder
			val ext = name.substringAfterLast('.', "").lowercase()
			return when {
				mime.startsWith("image/") || ext in setOf("jpg", "jpeg", "png", "gif", "webp", "heic", "avif", "bmp", "svg") -> Image
				mime.startsWith("video/") || ext in setOf("mp4", "mkv", "webm", "mov", "avi", "m4v") -> Video
				mime.startsWith("audio/") || ext in setOf("mp3", "flac", "ogg", "opus", "m4a", "wav") -> Audio
				mime == "application/pdf" || ext == "pdf" -> Pdf
				ext in setOf("iso", "img") -> Disc
				ext in setOf("zip", "7z", "rar", "tar", "gz", "xz", "zst", "bz2", "tgz") -> Archive
				mime.startsWith("text/") || ext in setOf("txt", "md", "doc", "docx", "odt", "rtf") -> Text
				else -> Other
			}
		}
	}
}

data class Place(val name: String, val path: String, val icon: String)
data class Tag(val id: String, val name: String, val color: String, val count: Int)
data class Collection(val id: String, val name: String, val count: Int)

/** The file manager's home page of a PC (topic `library`). */
data class Library(
	val home: String,
	val places: List<Place>,
	val favorites: List<Entry>,
	val recent: List<Entry>,
	val tags: List<Tag>,
	val collections: List<Collection>,
) {
	companion object {
		val Empty = Library("", emptyList(), emptyList(), emptyList(), emptyList(), emptyList())

		fun of(json: JsonElement?): Library? {
			if (json !is JsonObject) return null
			val home = json["home"].str
			val icons = mapOf("home" to "home_outline", "download" to "download_outline", "document" to "file_document_outline", "picture" to "image_outline")
			val places = json["places"].list.mapNotNull { place ->
				val path = place["path"].str.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
				Place(place["name"].str.ifEmpty { path.substringAfterLast('/') }, path, icons[place["icon"].str] ?: "folder_outline")
			}.ifEmpty { defaultPlaces(home) }
			return Library(
				home, places, Entry.list(json["favorites"]), Entry.list(json["recent"]),
				json["tags"].list.map { Tag(it["id"].str, it["name"].str, it["color"].str, it["count"].long.toInt()) }.filter { it.id.isNotEmpty() },
				json["collections"].list.map { Collection(it["id"].str, it["name"].str, it["count"].long.toInt()) }.filter { it.id.isNotEmpty() },
			)
		}

		/** an older shell without `places`: the usual folders below the home */
		fun defaultPlaces(home: String): List<Place> = if (home.isEmpty()) emptyList() else listOf(
			Place("Home", home, "home_outline"), Place("Downloads", "$home/Downloads", "download_outline"),
			Place("Documents", "$home/Documents", "file_document_outline"), Place("Pictures", "$home/Pictures", "image_outline"),
		)
	}
}

/** A folder, a tag's files, a collection or what a search found. */
data class Listing(val title: String, val path: String, val parent: String, val entries: List<Entry>, val more: Boolean) {
	companion object {
		fun of(json: JsonElement?, title: String): Listing = Listing(
			json["name"].str.ifEmpty { title }, json["path"].str, json["parent"].str, Entry.list(json["entries"]), json["more"].bool,
		)
	}
}

/** A download of the PC's browser or a torrent mirrored into the downloads (topic `downloads`). */
data class Download(
	val key: String, val name: String, val path: String, val url: String, val mime: String, val state: String,
	val received: Long, val total: Long, val speed: Double, val eta: Double, val error: String, val source: String,
	val started: Long, val finished: Long,
) {
	val running get() = state == "running"
	val paused get() = state == "paused"
	val done get() = state == "done"
	val fraction: Float get() = if (total > 0) (received.toFloat() / total).coerceIn(0f, 1f) else 0f
	val torrent get() = source == "torrent" || key.startsWith("torrent/")

	companion object {
		fun of(json: JsonElement?) = Download(
			json["key"].str, json["name"].str, json["path"].str, json["url"].str, json["mime"].str, json["state"].str,
			json["received"].long, json["total"].long, json["speed"].num ?: 0.0, json["eta"].num ?: -1.0, json["error"].str,
			json["source"].str, json["started"].long, json["finished"].long,
		)
	}
}

data class Downloads(val connected: Boolean, val speed: Double, val items: List<Download>) {
	val running get() = items.filter { it.running }
	val active get() = items.filter { !it.done && it.state != "failed" }

	companion object {
		val Empty = Downloads(false, 0.0, emptyList())

		fun of(json: JsonElement?): Downloads? {
			if (json !is JsonObject) return null
			return Downloads(json["connected"].bool, json["speed"].num ?: 0.0, json["items"].list.map(Download::of).filter { it.key.isNotEmpty() })
		}
	}
}

/** A torrent of the PC (topic `torrents`, scripts/torrents/daemon.py). */
data class Torrent(
	val hash: String, val name: String, val phase: String, val progress: Double, val done: Long, val size: Long,
	val down: Double, val up: Double, val seeds: Int, val peers: Int, val eta: Double, val ratio: Double,
	val sequential: Boolean, val destination: String, val error: String,
) {
	val seeding get() = phase == "seeding"
	val paused get() = phase == "paused"
	val finished get() = phase == "seeding" || phase == "done"
	val active get() = phase in setOf("downloading", "stalled", "metadata", "checking", "moving", "queued")

	companion object {
		fun of(json: JsonElement?) = Torrent(
			json["hash"].str, json["name"].str, json["phase"].str, json["progress"].num ?: 0.0, json["done"].long, json["size"].long,
			json["down"].num ?: 0.0, json["up"].num ?: 0.0, json["seeds"].long.toInt(), json["peers"].long.toInt(), json["eta"].num ?: -1.0,
			json["ratio"].num ?: 0.0, json["sequential"].bool, json["destination"].str, json["error"].str,
		)
	}
}

data class Torrents(val connected: Boolean, val down: Double, val up: Double, val destination: String, val list: List<Torrent>) {
	companion object {
		val Empty = Torrents(false, 0.0, 0.0, "", emptyList())

		fun of(json: JsonElement?): Torrents? {
			if (json !is JsonObject) return null
			return Torrents(json["connected"].bool, json["down"].num ?: 0.0, json["up"].num ?: 0.0, json["destination"].str,
				json["torrents"].list.map(Torrent::of).filter { it.hash.isNotEmpty() })
		}
	}
}

/** Something on a shelf: a file, a link or a text (topic `shelves`). */
data class ShelfItem(val id: String, val kind: String, val name: String, val path: String, val url: String, val text: String, val size: Long, val image: String) {
	val label: String get() = when (kind) {
		"link" -> url.substringAfter("://").substringBefore('/').removePrefix("www.").ifEmpty { url }
		"text" -> text.lineSequence().firstOrNull().orEmpty()
		else -> name.ifEmpty { path.substringAfterLast('/') }
	}

	companion object {
		fun of(json: JsonElement?) = ShelfItem(
			idOf(json["id"]), json["kind"].str, json["name"].str, json["path"].str, json["url"].str, json["text"].str, json["size"].long, json["image"].str,
		)
	}
}

data class Shelf(val id: String, val name: String, val items: List<ShelfItem>)
data class ClosedShelf(val id: String, val name: String, val count: Int)

data class Shelves(val open: List<Shelf>, val closed: List<ClosedShelf>) {
	companion object {
		val Empty = Shelves(emptyList(), emptyList())

		fun of(json: JsonElement?): Shelves? {
			if (json !is JsonObject) return null
			return Shelves(
				json["shelves"].list.map { Shelf(idOf(it["id"]), it["name"].str.ifEmpty { tr("Shelf") }, it["items"].list.map(ShelfItem::of)) },
				json["recent"].list.map { ClosedShelf(idOf(it["id"]), it["name"].str.ifEmpty { tr("Shelf") }, it["count"].long.toInt()) },
			)
		}
	}
}

/** ids come as numbers or text; they go back the way they came ([idArg]). */
fun idOf(json: JsonElement?): String = (json as? JsonPrimitive)?.content.orEmpty()

fun idArg(id: String): JsonPrimitive = id.toLongOrNull()?.let(::JsonPrimitive) ?: JsonPrimitive(id)

/** A PC↔PC transfer under way or over (topic `pcs`). */
data class PcTransfer(
	val id: String, val peer: String, val peerName: String, val direction: String, val label: String,
	val count: Int, val files: Int, val size: Long, val done: Long, val at: Long, val failed: Boolean, val stopped: Boolean,
	/** where it landed, on the receiving PC */
	val paths: List<String> = emptyList(),
) {
	val fraction: Float get() = if (size > 0) (done.toFloat() / size).coerceIn(0f, 1f) else 0f
}

data class PcDevice(val id: String, val name: String, val connected: Boolean, val seen: Long)

/** One PC's view of the other PCs (topic `pcs`). */
data class PcsView(val name: String, val devices: List<PcDevice>, val running: List<PcTransfer>, val recent: List<PcTransfer>) {
	companion object {
		fun of(json: JsonElement?): PcsView? {
			if (json !is JsonObject) return null
			val devices = json["devices"].list.map { PcDevice(it["id"].str, it["name"].str, it["connected"].bool || it["incoming"].bool, Format.millis(it["seen"].num ?: 0.0)) }
			val names = devices.associate { it.id to it.name }
			fun transfer(it: JsonElement, running: Boolean): PcTransfer {
				val count = it["count"].long.toInt()
				val label = it["label"].str.ifEmpty { if (running && count == 1) it["name"].str else if (count == 1) it["name"].str else "$count files" }
				return PcTransfer(
					idOf(it["transfer"]), it["id"].str, if (running) names[it["id"].str].orEmpty() else it["name"].str.ifEmpty { names[it["id"].str].orEmpty() },
					it["direction"].str, label, count, it["files"].long.toInt(), it["size"].long, it["done"].long,
					Format.millis(it["at"].num ?: it["started"].num ?: 0.0), it["failed"].bool, it["stopped"].bool,
					it["paths"].list.map { path -> path.str }.ifEmpty { listOfNotNull(it["folder"].str.takeIf { folder -> folder.isNotEmpty() }) },
				)
			}
			return PcsView(json["name"].str, devices, json["transfers"].list.map { transfer(it, true) }, json["recent"].list.map { transfer(it, false) })
		}
	}
}

fun obj(vararg pairs: Pair<String, Any?>): JsonObject = JsonObject(pairs.associate { (key, value) ->
	key to when (value) {
		null -> kotlinx.serialization.json.JsonNull
		is JsonElement -> value
		is String -> JsonPrimitive(value)
		is Number -> JsonPrimitive(value)
		is Boolean -> JsonPrimitive(value)
		is List<*> -> JsonArray(value.map { JsonPrimitive(it.toString()) })
		else -> JsonPrimitive(value.toString())
	}
})

/** How a folder shows by itself, before it was switched by hand. */
object Layouts {
	/** thumbnails when most files are pictures or videos */
	fun media(kinds: List<Kind>): Boolean = kinds.isNotEmpty() && kinds.count { it == Kind.Image || it == Kind.Video } * 2 > kinds.size
}
