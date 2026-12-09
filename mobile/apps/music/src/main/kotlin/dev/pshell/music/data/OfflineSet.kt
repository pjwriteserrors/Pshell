package dev.pshell.music.data

import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Something kept on the phone: an album, a playlist (which keeps itself up to date) or an artist's own songs. */
data class Keep(val kind: Kind, val id: String, val name: String, val at: Long = 0) {
	enum class Kind { Album, Playlist, Own }

	val key get() = "${kind.name.lowercase()}:$id"

	fun json(): JsonElement = JsonObject(mapOf("kind" to JsonPrimitive(kind.name), "id" to JsonPrimitive(id), "name" to JsonPrimitive(name), "at" to JsonPrimitive(at)))

	companion object {
		fun of(json: JsonElement?): Keep? {
			val kind = Kind.entries.firstOrNull { it.name == json["kind"].str } ?: return null
			return Keep(kind, json["id"].str.ifEmpty { return null }, json["name"].str, json["at"].long)
		}

		fun list(json: JsonElement?) = json.list.mapNotNull(::of)
		fun json(keeps: List<Keep>) = JsonArray(keeps.map { it.json() })
	}
}

/** A song on the phone: where its copy lies and what the NAS said of it then. */
data class Kept(val path: String, val file: String, val size: Long, val mtime: Double) {
	fun json(): JsonElement = JsonObject(mapOf("path" to JsonPrimitive(path), "file" to JsonPrimitive(file), "size" to JsonPrimitive(size), "mtime" to JsonPrimitive(mtime)))

	companion object {
		fun of(json: JsonElement?) = Kept(json["path"].str, json["file"].str, json["size"].long, json["mtime"].num ?: 0.0)
	}
}

/**
 * Which songs belong on the phone (docs/music-app.md › Offline): the songs
 * of every album, playlist and own album kept, as they are now – a playlist
 * that changed brings its new songs and lets the old ones go; a song that
 * changed on the NAS (size or time) is fetched again.
 */
object OfflineSet {
	data class Plan(val fetch: List<Song>, val drop: List<String>) {
		val bytes get() = fetch.sumOf { it.size }
	}

	/** The songs of a kept thing now; null when it is not known (the library not loaded, the playlist gone). */
	fun songs(keep: Keep, library: Library, playlists: List<Playlist>): List<Song>? = when (keep.kind) {
		Keep.Kind.Album, Keep.Kind.Own -> library.albumById[keep.id]?.songs
		Keep.Kind.Playlist -> playlists.firstOrNull { it.id == keep.id }?.let { list -> list.songs.mapNotNull(library::song) }
	}

	/** Every song wanted, once, in the order of the keeps; `complete` when every keep was known. */
	fun wanted(keeps: List<Keep>, library: Library, playlists: List<Playlist>): Pair<LinkedHashMap<String, Song>, Boolean> {
		val out = LinkedHashMap<String, Song>()
		var complete = !library.empty || keeps.isEmpty()
		for (keep in keeps) {
			val songs = songs(keep, library, playlists)
			if (songs == null) {
				complete = false
				continue
			}
			songs.forEach { out.putIfAbsent(it.path, it) }
		}
		return out to complete
	}

	/**
	 * What to fetch and what to let go. Nothing goes while a keep is not
	 * known: a library not loaded yet must not empty the phone.
	 */
	fun plan(wanted: Map<String, Song>, complete: Boolean, have: Map<String, Kept>): Plan {
		val fetch = wanted.values.filter { song ->
			val kept = have[song.path] ?: return@filter true
			(song.size > 0 && kept.size != song.size) || (song.mtime > 0 && kept.mtime > 0 && Math.abs(kept.mtime - song.mtime) > 1)
		}
		val drop = if (complete) have.keys.filter { it !in wanted } else emptyList()
		return Plan(fetch, drop)
	}

	/** how many of a keep's songs are on the phone, of how many */
	fun progress(songs: List<Song>, have: Map<String, Kept>): Pair<Int, Int> = songs.count { it.path in have } to songs.size

	/** bytes a keep takes on the phone */
	fun bytes(songs: List<Song>, have: Map<String, Kept>): Long = songs.sumOf { song -> have[song.path]?.size ?: 0 }
}
