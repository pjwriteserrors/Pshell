package dev.pshell.music.data

import dev.pshell.lib.ui.tr
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonElement
import java.security.MessageDigest
import java.text.Normalizer

/**
 * A song: one of the NAS (its NAS path, the tags music.py read) or an own one
 * from Rhymes (the mixdown on the NAS, `own` its record id, `lines` its timed
 * words).
 */
data class Song(
	val path: String,
	val title: String,
	val artist: String,
	val albumArtist: String = "",
	val album: String = "",
	val track: Int = 0,
	val disc: Int = 0,
	val year: Int = 0,
	val genre: String = "",
	val duration: Double = 0.0,
	val cover: Boolean = false,
	val lrc: Boolean = false,
	val size: Long = 0,
	val mtime: Double = 0.0,
	val albumId: String = "",
	val own: String = "",
	val lines: List<Line> = emptyList(),
) {
	val isOwn get() = own.isNotEmpty()

	companion object {
		fun of(it: JsonElement?) = Song(
			it["path"].str, it["title"].str, it["artist"].str, it["albumartist"].str, it["album"].str, it["track"].long.toInt(),
			it["disc"].long.toInt(), it["year"].long.toInt(), it["genre"].str, it["duration"].num ?: 0.0, it["cover"].bool, it["lrc"].bool,
			it["size"].long, it["mtime"].num ?: 0.0, it["albumId"].str,
		)
	}
}

data class Album(val id: String, val title: String, val artist: String, val year: Int, val songs: List<Song>, val own: Boolean = false) {
	val count get() = songs.size
	val duration get() = songs.sumOf { it.duration }
	val size get() = songs.sumOf { it.size }

	/** the song whose picture stands for the album: one with its own, else the first (the NAS then looks beside it) */
	val cover get() = (songs.firstOrNull { it.cover } ?: songs.firstOrNull())?.path.orEmpty()
}

data class Artist(val name: String, val songs: Int, val albums: List<String>, val cover: String)

/** A playlist of the sync collection `music` (`p:<id>`), the same as `<name>.m3u8` on the PCs. */
data class Playlist(val id: String, val name: String, val songs: List<String>, val updated: Long = 0)

/** A song recognized (`f:<id>`): by the phone's microphone or a PC's. */
data class Found(
	val id: String, val title: String, val artist: String, val album: String, val cover: String, val at: Long,
	val where: String, val path: String,
)

/**
 * The library as the app shows it: the NAS's songs and the own ones, with
 * albums and artists made the way the NAS makes them (music.py).
 */
class Library(val songs: List<Song> = emptyList(), val own: List<Song> = emptyList()) {
	val byPath: Map<String, Song> = (songs + own).associateBy { it.path }
	val albums: List<Album> by lazy { Grouping.albums(songs) + Grouping.ownAlbums(own) }
	val albumById: Map<String, Album> by lazy { albums.associateBy { it.id } }
	val artists: List<Artist> by lazy { Grouping.artists(songs, albums) }
	val empty get() = songs.isEmpty() && own.isEmpty()

	fun song(path: String) = byPath[path]
	fun albumOf(song: Song) = albumById[song.albumId]
	fun songsOf(album: String) = albumById[album]?.songs.orEmpty()
	fun byArtist(name: String) = songs.filter { Grouping.artistOf(it).equals(name, ignoreCase = true) }
	fun albumsBy(name: String): List<Album> = artists.firstOrNull { it.name.equals(name, ignoreCase = true) }?.albums?.mapNotNull { albumById[it] }.orEmpty()

	fun search(query: String) = Grouping.search(this, query)

	/** a recognized song found again (title tidied, one artist contains the other) */
	fun match(title: String, artist: String): Song? = Grouping.match(songs, title, artist)

	companion object {
		fun of(json: JsonElement?, own: List<Song> = emptyList()) = Library(json["songs"].list.map(Song::of), own)
	}
}

data class Results(val songs: List<Song>, val albums: List<Album>, val artists: List<Artist>) {
	val empty get() = songs.isEmpty() && albums.isEmpty() && artists.isEmpty()
}

/** music.py's rules, in Kotlin: tested against the same cases (MusicTest, test_units.py). */
object Grouping {
	const val VARIOUS = "Various artists"
	const val OWN_TITLE = "Own songs"
	private val numbered = Regex("^\\s*(\\d{1,3}[\\s._-]+(-\\s+)?)")

	fun plain(text: String): String =
		Normalizer.normalize(text.lowercase(), Normalizer.Form.NFC).replace(Regex("[^\\p{L}\\p{N}_]+"), " ").trim()

	fun titleOfName(path: String): String {
		val stem = path.substringAfterLast('/').substringBeforeLast('.')
		return stem.replaceFirst(numbered, "").trim().ifEmpty { stem }
	}

	fun folderOf(path: String) = path.substringBeforeLast('/').ifEmpty { "/" }

	/** music.py `album_key`: album artist and album, else album and folder */
	fun albumKey(song: Song) =
		if (song.albumArtist.isNotEmpty()) "a\u0000${song.albumArtist.lowercase()}\u0000${song.album.lowercase()}"
		else "f\u0000${song.album.lowercase()}\u0000${folderOf(song.path)}"

	fun albumId(song: Song): String = sha1(albumKey(song)).take(12)

	fun artistOf(song: Song) = song.albumArtist.ifEmpty { song.artist }

	fun inOrder(songs: List<Song>) = songs.sortedWith(compareBy<Song>({ it.disc }, { it.track }, { it.title.lowercase() }))

	fun albums(songs: List<Song>): List<Album> = songs.groupBy { it.albumId.ifEmpty { albumId(it) } }.map { (id, members) ->
		val ordered = inOrder(members)
		val first = ordered.first()
		val artists = ordered.map { it.artist }.filter { it.isNotEmpty() }.toSet()
		val artist = first.albumArtist.ifEmpty { if (artists.size == 1) artists.first() else if (artists.isEmpty()) "" else VARIOUS }
		Album(id, first.album, artist, ordered.maxOf { it.year }, ordered)
	}.sortedWith(compareBy<Album>({ it.artist.lowercase() }, { it.year }, { it.title.lowercase() }))

	/** the own songs as albums of their artist (Rhymes' artist name), newest first inside */
	fun ownAlbums(own: List<Song>): List<Album> = own.groupBy { it.artist }.map { (artist, songs) ->
		Album("own:${sha1(artist).take(10)}", artist.ifEmpty { OWN_TITLE }, artist, songs.maxOf { it.year }, songs.sortedByDescending { it.mtime }, own = true)
	}.sortedBy { it.title.lowercase() }

	fun artists(songs: List<Song>, albums: List<Album>): List<Artist> {
		val covers = albums.associate { it.id to it.cover }
		return songs.filter { artistOf(it).isNotEmpty() }.groupBy { artistOf(it).lowercase() }.map { (_, members) ->
			val ids = members.map { it.albumId }.distinct().sorted()
			Artist(artistOf(members.first()), members.size, ids, ids.firstNotNullOfOrNull { covers[it] }.orEmpty())
		}.sortedBy { it.name.lowercase() }
	}

	fun search(library: Library, query: String, limit: Int = 50): Results {
		val words = plain(query).split(' ').filter { it.isNotEmpty() }
		if (words.isEmpty()) return Results(emptyList(), emptyList(), emptyList())
		fun hit(vararg texts: String): Boolean {
			val hay = texts.joinToString(" ") { plain(it) }
			return words.all { it in hay }
		}
		return Results(
			(library.songs + library.own).filter { hit(it.title, it.artist, it.albumArtist, it.album) }.take(limit),
			library.albums.filter { hit(it.title, it.artist) }.take(limit),
			library.artists.filter { hit(it.name) }.take(limit),
		)
	}

	fun match(songs: List<Song>, title: String, artist: String): Song? {
		if (title.isBlank()) return null
		val wantTitle = plain(title)
		val wantArtist = plain(artist)
		return songs.firstOrNull { song ->
			val theirs = plain(song.title)
			val bare = plain(song.title.replace(Regex("\\s*[(\\[].*?[)\\]]"), ""))
			if (theirs != wantTitle && bare != wantTitle) return@firstOrNull false
			val by = plain(song.artist.ifEmpty { song.albumArtist })
			wantArtist.isEmpty() || by.isEmpty() || wantArtist in by || by in wantArtist
		}
	}

	fun sha1(text: String): String =
		MessageDigest.getInstance("SHA-1").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }

	/** `f:<hash>` of a recognized song, the same as the PC's (scripts/sync/adapters.py `found_id`) */
	fun foundId(title: String, artist: String) = "f:" + sha1("${title.trim().lowercase()}\n${artist.trim().lowercase()}").take(16)

	/** "41 min", "1 h 12 min" */
	fun minutes(seconds: Double): String {
		val total = (seconds / 60).toInt()
		return if (total >= 60) tr("%d h %d min", total / 60, total % 60) else tr("%d min", total)
	}

	/** "3:42" */
	fun clock(seconds: Double): String {
		val s = seconds.coerceAtLeast(0.0).toInt()
		return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
	}

	/** "98 MB", "3.2 GB" */
	fun bytes(value: Long): String = when {
		value >= 1L shl 30 -> String.format(dev.pshell.lib.ui.Lang.locale, "%.1f GB", value / (1L shl 30).toDouble())
		value >= 1L shl 20 -> "${value shr 20} MB"
		else -> "${(value shr 10).coerceAtLeast(if (value > 0) 1 else 0)} KB"
	}
}
