package dev.pshell.music.data

import dev.pshell.lib.ui.tr
import android.content.Context
import dev.pshell.lib.core.ApiError
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.num
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.stream.Power
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.io.IOException
import java.util.UUID

/**
 * The app's state (docs/music-app.md): the NAS's library (`/api/music/songs`,
 * kept in a file so it opens without the NAS), playlists and found songs
 * (pcore's sync `music`), own songs (sync `rhymes`, read only), what is kept
 * offline, words and waves, and what the PCs play.
 */
@OptIn(FlowPreview::class)
class Repo(private val context: Context, val core: CoreConnection, private val scope: CoroutineScope) {
	val prefs = context.getSharedPreferences("music-app", Context.MODE_PRIVATE)
	private val node = prefs.getString("node", null) ?: ("p" + UUID.randomUUID().toString().replace("-", "").take(10)).also { prefs.edit().putString("node", it).apply() }
	val nas = Nas(context, core)
	val power = Power(core.api)
	private val syncDir = File(context.filesDir, "sync")
	val music = Records(syncDir, CoreRemote(core.api, "music"), node, "music")
	private val rhymes = Records(syncDir, CoreRemote(core.api, "rhymes"), node, "rhymes")
	val offline = Offline(File(context.filesDir, "offline"), nas)

	val library = MutableStateFlow(Library())
	val playlists = MutableStateFlow<List<Playlist>>(emptyList())
	val found = MutableStateFlow<List<Found>>(emptyList())
	val keeps = MutableStateFlow<List<Keep>>(emptyList())

	/** songs the NAS has not read the tags of yet */
	val pending = MutableStateFlow(0)

	/** The audio files outside the library's folders (null until asked for). */
	val other = MutableStateFlow<List<Song>?>(null)
	val loading = MutableStateFlow(false)
	val message = MutableStateFlow<String?>(null)

	/** what the linked PCs play (their `media` topic, while the app is in front) */
	val pcPlays = MutableStateFlow<Map<String, PcPlay>>(emptyMap())

	private val cache = File(context.filesDir, "library.json")
	private var nasSongs: List<Song> = emptyList()
	private var version = ""

	init {
		keeps.value = Keep.list(parseJson(prefs.getString("keeps", "[]")!!))
		takeRecords()
		takeRhymes()
		// the library as last fetched, read beside the start (it can be a few MB)
		scope.launch {
			withContext(Dispatchers.IO) {
				runCatching {
					val saved = parseJson(cache.readText())
					saved["songs"].list.map(Song::of) to saved["version"].str
				}.getOrNull()
			}?.let { (songs, kept) ->
				if (version.isEmpty()) {
					nasSongs = songs
					version = kept
					takeRhymes()
				}
			}
		}
		scope.launch { music.version.debounce(100).collect { takeRecords() } }
		scope.launch { rhymes.version.debounce(200).collect { takeRhymes() } }
	}

	// ── the library ──────────────────────────────────────────────────────
	private fun ownSongs(): List<Song> = rhymes.all().mapNotNull { (id, fields) ->
		if (!id.startsWith("s:") || fields["_deleted"].bool) return@mapNotNull null
		val mix = fields["mix"] as? JsonObject ?: return@mapNotNull null
		val path = mix["nas"].str
		if (!path.startsWith("/")) return@mapNotNull null
		val artist = fields["artist"].str.trim()
		val words = Words.ofTimed(fields["timed"])
		val modified = fields["modified"].num ?: fields["created"].num ?: 0.0
		Song(
			path, fields["title"].str.ifEmpty { Grouping.titleOfName(path) }, artist, album = artist.ifEmpty { Grouping.OWN_TITLE },
			year = if (modified > 0) java.util.Calendar.getInstance().apply { timeInMillis = (modified * 1000).toLong() }.get(java.util.Calendar.YEAR) else 0,
			size = mix["size"].long, mtime = modified, albumId = "own:${Grouping.sha1(artist).take(10)}", own = id, lines = words.lines,
		)
	}

	private fun takeRhymes() {
		library.value = Library(nasSongs, ownSongs())
	}

	/** The NAS's audio files outside the library (`scope=other`), shown apart below it. */
	suspend fun fetchOther() {
		val answer = try {
			nas.get("/api/music/songs", "scope" to "other")
		} catch (error: NasError) {
			message.value = error.message
			return
		} catch (error: IOException) {
			return
		}
		other.value = withContext(Dispatchers.IO) { answer["songs"].list.map(Song::of).sortedBy { it.path.lowercase() } }
	}

	/** The NAS's songs, again only when they changed there (`v`). */
	suspend fun fetchLibrary(): Boolean {
		val answer = try {
			nas.get("/api/music/songs", "v" to version.ifEmpty { null })
		} catch (error: NasError) {
			message.value = error.message
			return false
		} catch (error: IOException) {
			return false
		}
		pending.value = answer["pending"].long.toInt()
		if (answer["same"].bool) return true
		val songs = withContext(Dispatchers.IO) {
			runCatching {
				val temporary = File(cache.path + ".tmp")
				temporary.writeText(answer.toString())
				temporary.renameTo(cache)
			}
			answer["songs"].list.map(Song::of)
		}
		nasSongs = songs
		version = answer["version"].str
		library.value = Library(nasSongs, ownSongs())
		return true
	}

	private val refreshing = Mutex()

	/** Everything again: the library, playlists, found songs, own songs; then what is kept offline. */
	suspend fun refresh() = refreshing.withLock {
		loading.value = true
		try {
			runCatching { music.flush() }
			runCatching { music.pull() }.onFailure { if (it is ApiError && it.status != 0) message.value = it.message }
			runCatching { rhymes.pull() }
			fetchLibrary()
		} finally {
			loading.value = false
		}
		OfflineWork.kick(context)
	}

	fun refreshSoon() {
		scope.launch { refresh() }
	}

	// ── playlists and found songs (sync `music`) ─────────────────────────
	private fun takeRecords() {
		val all = music.all()
		playlists.value = all.filter { (id, f) -> id.startsWith("p:") && !f["_deleted"].bool }.map { (id, f) ->
			Playlist(id, f["name"].str.ifEmpty { "Playlist" }, f["songs"].list.map { it.str }.filter { it.startsWith("/") }, f["updated"].long)
		}.sortedWith(compareBy<Playlist> { -it.updated }.thenBy { it.name.lowercase() })
		found.value = all.filter { (id, f) -> id.startsWith("f:") && !f["_deleted"].bool }.map { (id, f) ->
			Found(id, f["title"].str, f["artist"].str, f["album"].str, f["cover"].str, f["at"].long, f["where"].str, f["path"].str)
		}.sortedByDescending { it.at }
	}

	private var sending: Job? = null

	private fun sendSoon() {
		sending?.cancel()
		sending = scope.launch {
			delay(1200)
			runCatching { music.flush() }
		}
	}

	fun newPlaylist(name: String, songs: List<String> = emptyList()): String {
		val id = "p:" + UUID.randomUUID().toString().replace("-", "").take(12)
		music.put(id, mapOf("kind" to "p", "name" to name.trim().ifEmpty { "Playlist" }, "songs" to songs, "updated" to System.currentTimeMillis()))
		sendSoon()
		return id
	}

	fun setSongs(id: String, songs: List<String>) {
		music.put(id, mapOf("songs" to songs, "updated" to System.currentTimeMillis()))
		sendSoon()
		OfflineWork.kick(context)
	}

	fun addTo(id: String, paths: List<String>) {
		val list = playlists.value.firstOrNull { it.id == id } ?: return
		setSongs(id, list.songs + paths.filter { it !in list.songs })
		message.value = if (paths.size == 1) tr("Added to %s", list.name) else tr("%d songs added to %s", paths.size, list.name)
	}

	fun rename(id: String, name: String) {
		music.put(id, mapOf("name" to name.trim().ifEmpty { "Playlist" }, "updated" to System.currentTimeMillis()))
		sendSoon()
	}

	fun deletePlaylist(id: String) {
		music.delete(id)
		unkeep(Keep.Kind.Playlist, id)
		sendSoon()
	}

	fun addFound(title: String, artist: String, album: String, cover: String, path: String) {
		music.put(Grouping.foundId(title, artist), mapOf(
			"kind" to "f", "title" to title, "artist" to artist, "album" to album, "cover" to cover,
			"at" to System.currentTimeMillis(), "where" to "phone", "path" to path,
		))
		sendSoon()
	}

	fun forget(found: Found) {
		music.delete(found.id)
		sendSoon()
	}

	// ── offline ──────────────────────────────────────────────────────────
	private fun saveKeeps(list: List<Keep>) {
		keeps.value = list
		prefs.edit().putString("keeps", Keep.json(list).toString()).apply()
		OfflineWork.kick(context)
	}

	fun keep(kind: Keep.Kind, id: String, name: String) {
		if (keeps.value.any { it.kind == kind && it.id == id }) return
		saveKeeps(keeps.value + Keep(kind, id, name, System.currentTimeMillis()))
	}

	fun unkeep(kind: Keep.Kind, id: String) {
		if (keeps.value.none { it.kind == kind && it.id == id }) return
		saveKeeps(keeps.value.filterNot { it.kind == kind && it.id == id })
	}

	fun kept(kind: Keep.Kind, id: String) = keeps.value.any { it.kind == kind && it.id == id }

	val syncing = MutableStateFlow(false)
	private val offlineLock = Mutex()

	/** Brings the phone in line with what is kept (OfflineWork). */
	suspend fun syncOffline() = offlineLock.withLock {
		val (wanted, complete) = OfflineSet.wanted(keeps.value, library.value, playlists.value)
		val plan = OfflineSet.plan(wanted, complete, offline.kept.value)
		plan.drop.forEach(offline::drop)
		if (plan.fetch.isEmpty()) return@withLock
		syncing.value = true
		try {
			for (song in plan.fetch) {
				offline.fetch(song)
				runCatching { if (!song.lrc) offline.keepWords(song.path, words(song)) }
				runCatching { offline.keepWave(song.path, wave(song.path)) }
			}
		} finally {
			syncing.value = false
		}
	}

	// ── words and waves ──────────────────────────────────────────────────
	private val wordsKept = object : LinkedHashMap<String, Words>(64, 0.75f, true) {
		override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Words>?) = size > 64
	}
	private val wavesKept = object : LinkedHashMap<String, List<Float>>(64, 0.75f, true) {
		override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, List<Float>>?) = size > 64
	}

	/** A song's words: an own song's from Rhymes, a kept one's from the phone, else the NAS's (an `.lrc` beside it, else LRCLIB). */
	suspend fun words(song: Song): Words {
		if (song.isOwn) return if (song.lines.isEmpty()) Words.None else Words("found", song.lines.any { it.t >= 0 }, song.lines, "rhymes")
		synchronized(wordsKept) { wordsKept[song.path] }?.let { return it }
		offline.words(song.path)?.let { return it.also { synchronized(wordsKept) { wordsKept[song.path] = it } } }
		val words = try {
			Words.of(nas.get("/api/music/lyrics", "path" to song.path))
		} catch (error: IOException) {
			return Words("error")
		}
		if (words.state != "error") synchronized(wordsKept) { wordsKept[song.path] = words }
		offline.keepWords(song.path, words)
		return words
	}

	/** The words of a song that is not in the library (one recognized): LRCLIB through the NAS. */
	suspend fun wordsOf(title: String, artist: String): Words = try {
		Words.of(nas.get("/api/music/lyrics", "title" to title, "artist" to artist))
	} catch (error: IOException) {
		Words("error")
	}

	suspend fun wave(path: String): List<Float> {
		synchronized(wavesKept) { wavesKept[path] }?.let { return it }
		offline.wave(path)?.let { return it }
		val points = try {
			nas.get("/api/music/wave", "path" to path)["points"].list.map { (it.num ?: 0.0).toFloat() }
		} catch (error: IOException) {
			return emptyList()
		}
		if (points.isNotEmpty()) synchronized(wavesKept) { wavesKept[path] = points }
		return points
	}

	// ── the PCs ──────────────────────────────────────────────────────────
	fun pcPlay(pc: String, name: String, json: JsonElement?) {
		val play = PcPlay.of(pc, name, json)
		pcPlays.value = if (play == null) pcPlays.value - pc else pcPlays.value + (pc to play)
	}
}
