package dev.pshell.rhymes.data

import dev.pshell.lib.ui.tr
import android.content.Context
import dev.pshell.lib.core.ApiError
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.nas.Nas
import dev.pshell.lib.nas.NasError
import dev.pshell.lib.link.LinkError
import dev.pshell.lib.link.PcState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * The app's state: the library (pcore's sync collection `rhymes`), the sound
 * files (NAS, cached here), the rhymes (the dictionary in the app) and what
 * needs a PC (the phone daemon's topic `rhymes-pc`, docs/rhymes-app.md).
 */
@OptIn(FlowPreview::class)
class Repo(private val context: Context, val core: CoreConnection, val records: Records, private val scope: CoroutineScope) {
	val prefs = context.getSharedPreferences("rhymes-app", Context.MODE_PRIVATE)
	val library = MutableStateFlow(Library())
	val message = MutableStateFlow<String?>(null)
	val refreshing = MutableStateFlow(false)
	val nas = Nas(context, core)
	val words = Words(context, scope)

	/** a linked PC whose rhymes plugin is on; null: "Time lines from take", "Mixdown" and drawing are hidden */
	val pc: StateFlow<PcState?> = core.pcs.map { list -> list.firstOrNull { it.linked && it.plugins["rhymes"] == true } }
		.stateIn(scope, SharingStarted.Eagerly, null)

	init {
		library.value = Library.of(records.all(), records.texts())
		scope.launch {
			records.version.debounce(120).collect {
				val next = Library.of(records.all(), records.texts())
				library.value = next
				words.learn(next)
			}
		}
		words.learn(library.value)
	}

	suspend fun refresh(): Boolean {
		refreshing.value = true
		return try {
			records.flush()
			records.pull()
			true
		} catch (error: ApiError) {
			if (error.status != 0) message.value = error.message
			false
		} finally {
			refreshing.value = false
		}
	}

	fun refreshSoon() {
		scope.launch { refresh() }
	}

	private var flushing: Job? = null

	/** Sends a moment after the last change (typing makes many). */
	private fun flushSoon() {
		flushing?.cancel()
		flushing = scope.launch {
			delay(1500)
			runCatching { records.flush() }
		}
	}

	fun song(id: String): Song? = library.value.byId[id]

	/** The song as the records have it this moment (the snapshot lags a little behind typing). */
	private fun fresh(id: String): Song? = records.get(id)?.let { Song.of(id, it, records.text(id)) }

	private fun now() = System.currentTimeMillis() / 1000.0

	// ── songs ──────────────────────────────────────────────────────────────
	suspend fun create(title: String = ""): String {
		val name = title.trim().ifEmpty { "Untitled" }
		val taken = library.value.songs.map { it.folder }.toSet()
		val folder = Lyrics.folder(name, taken) { UUID.randomUUID().toString().take(4) }
		val id = "s:$folder"
		val at = now()
		records.setText(id, "")
		records.put(id, mapOf(
			"folder" to folder, "title" to name, "artist" to prefs.getString("artist", "").orEmpty(), "created" to at, "modified" to at,
			"beat" to null, "bpm" to 0, "offset" to 0, "bar" to 4, "timed" to emptyList<Any>(), "takes" to emptyList<Any>(), "_text" to true,
		))
		prefs.edit().putString("last", id).apply()
		return id
	}

	private val editing = Mutex()

	/**
	 * New words for a song: [base] is what the editor had before (what it last
	 * wrote or took in), so words that came from elsewhere meanwhile stay
	 * (Merge.three); the line starts carried along.
	 */
	fun write(id: String, base: String, text: String) {
		scope.launch {
			editing.withLock {
				val song = fresh(id) ?: return@withLock
				val old = song.lines
				val current = song.text ?: base
				val merged = if (current == base) text else Merge.three(base, text, current)
				val new = merged.split("\n")
				records.setText(id, merged)
				val fields = HashMap<String, Any?>()
				if (song.timed.isNotEmpty()) {
					val times = Timed.carry(old, song.times, new)
					fields["timed"] = Timed.pairs(new, times)
				}
				fields["modified"] = now()
				records.put(id, fields, send = false)
				prefs.edit().putString("last", id).apply()
				flushSoon()
			}
		}
	}

	fun set(id: String, fields: Map<String, Any?>, touch: Boolean = true) {
		scope.launch {
			records.put(id, if (touch) fields + ("modified" to now()) else fields, send = false)
			flushSoon()
		}
	}

	/** A line's start ([at] null: none). */
	fun time(id: String, row: Int, at: Double?) {
		val song = fresh(id) ?: return
		val lines = song.lines
		val times = song.times.toMutableList()
		if (row !in lines.indices) return
		times[row] = at?.let { LineTime.At(Math.round(it * 100) / 100.0) }
		set(id, mapOf("timed" to Timed.pairs(lines, times)))
	}

	/** The times a take was heard at (from the PC), one for each line. */
	fun times(id: String, list: List<Double?>) {
		val song = fresh(id) ?: return
		val lines = song.lines
		if (list.size != lines.size) return
		val times = song.times.toMutableList()
		list.forEachIndexed { row, at -> if (at != null) times[row] = LineTime.At(at) }
		set(id, mapOf("timed" to Timed.pairs(lines, times)))
	}

	fun delete(id: String) {
		scope.launch { records.delete(id) }
	}

	// ── versions ───────────────────────────────────────────────────────────
	fun keepVersion(id: String, why: String = "kept") {
		val song = fresh(id) ?: return
		val text = song.text ?: return
		val name = SimpleDateFormat("yyyy-MM-dd_HH-mm-ss", Locale.ROOT).format(Date())
		scope.launch { records.put("v:${id.drop(2)}:$name", mapOf("song" to id, "at" to now(), "why" to why, "text" to text)) }
	}

	fun restore(version: Version) {
		val song = song(version.song) ?: return
		val text = records.text(song.id) ?: ""
		if (text != version.text) keepVersion(song.id, "restore")
		write(song.id, text, version.text)
	}

	// ── ideas ──────────────────────────────────────────────────────────────
	fun addIdea(text: String) {
		val line = text.trim()
		if (line.isEmpty()) return
		val id = "i:" + UUID.randomUUID().toString().replace("-", "").take(10)
		scope.launch { records.put(id, mapOf("text" to line, "created" to now(), "source" to "phone", "pinned" to false, "used" to false)) }
	}

	fun dropIdea(id: String) {
		scope.launch { records.delete(id) }
	}

	// ── the daily beat ─────────────────────────────────────────────────────
	/** Keep the day as a song: the PC does it (the beat is downloaded there), now when linked, else at its next round. */
	fun keep(day: Song) {
		scope.launch {
			records.put(day.id, mapOf("keep" to now()))
			val linked = pc.value ?: return@launch
			runCatching { core.call(linked.id, TOPIC, "keep", json(mapOf("date" to day.date)) as JsonObject, 300) }
		}
	}

	/** Today's day drawn by a linked PC (the morning notice did not run). */
	suspend fun draw(): Boolean {
		val linked = pc.value ?: return false
		return try {
			core.call(linked.id, TOPIC, "daily", JsonObject(emptyMap()), 300)
			true
		} catch (error: LinkError) {
			message.value = error.message
			false
		}
	}

	// ── sound files ────────────────────────────────────────────────────────
	private fun cached(song: Song, name: String) = File(context.filesDir, "sound/${song.folder.replace('/', '_')}/$name")

	/**
	 * The beat to play: the file here (fetched from the NAS once), a day's
	 * beat streamed through core; else null with why ([Beat.problem]).
	 */
	suspend fun beat(song: Song): Beat {
		val ref = song.beat
		val file = ref?.let { cached(song, it.name) }
		return when (val way = BeatWay.of(ref, song.day?.videoId, file?.takeIf { it.exists() }?.length())) {
			is BeatWay.Here -> Beat(file!!.path)
			is BeatWay.Missing -> Beat(null, way.why)
			is BeatWay.Nas -> runCatching { Beat(nas.download(way.path, file!!).path) }.getOrElse { error ->
				Beat(null, if (error is NasError && error.status == 404) BeatWay.NOT_ON_NAS else "NAS not reachable")
			}
			is BeatWay.Stream -> try {
				Beat(core.api.call("GET", "/api/streams/play?video=" + URLEncoder.encode(way.video, "UTF-8"))["audio"].str.ifEmpty { null }, "No stream")
			} catch (error: ApiError) {
				Beat(null, error.message ?: "No stream")
			}
		}
	}

	/** A beat to load ([path] a file or an address), or [problem] when there is none. */
	data class Beat(val path: String?, val problem: String = "")

	/** A take's file here (made here, or fetched from the NAS). */
	suspend fun take(song: Song, take: Take): File? {
		val file = cached(song, "takes/${take.file}")
		if (file.exists()) return file
		if (take.nas.isEmpty()) return null
		return runCatching { nas.download(take.nas, file) }.getOrNull()
	}

	fun takeFile(song: Song, name: String) = cached(song, "takes/$name")

	fun mixFile(song: Song) = song.mix?.let { cached(song, it.name) }

	suspend fun mix(song: Song): File? {
		val ref = song.mix ?: return null
		val file = cached(song, ref.name)
		if (file.exists() && file.length() == ref.size) return file
		if (!ref.ready) return null
		return runCatching { nas.download(ref.nas, file) }.getOrNull()
	}

	/** A take recorded here: into the song at once, onto the NAS behind (the PCs fetch it from there). */
	fun addTake(id: String, file: File, start: Double, line: Int) {
		scope.launch {
			val song = fresh(id) ?: return@launch
			val length = Math.round(dev.pshell.rhymes.audio.Recorder.length(file) * 100) / 100.0
			val take = mapOf(
				"clip" to file.name, "file" to file.name, "name" to "Take ${song.takes.size + 1}", "start" to start, "in" to 0.0, "length" to length,
				"line" to line, "created" to now(), "on" to true, "gain" to 1.0, "fadeIn" to 0.0, "fadeOut" to 0.0, "nas" to "", "size" to file.length(),
			)
			records.put(id, mapOf("takes" to song.takes.map { it.raw } + listOf(json(take)), "modified" to now()))
			upload(id, file)
		}
	}

	private suspend fun upload(id: String, file: File) {
		val song = fresh(id) ?: return
		val path = "$NAS_ROOT/${song.folder}/takes/${file.name}"
		try {
			nas.upload(file, path)
		} catch (error: Exception) {
			message.value = tr("The take stays here until the NAS is reachable")
			prefs.edit().putStringSet("uploads", (prefs.getStringSet("uploads", emptySet()).orEmpty() + "$id|${file.path}")).apply()
			return
		}
		val now = fresh(id) ?: return
		records.put(id, mapOf("takes" to now.takes.map { if (it.file == file.name) it.with(mapOf("nas" to path, "size" to file.length())) else it.raw }))
		prefs.edit().putStringSet("uploads", prefs.getStringSet("uploads", emptySet()).orEmpty() - "$id|${file.path}").apply()
	}

	/** Takes that could not go to the NAS yet. */
	fun retryUploads() {
		val waiting = prefs.getStringSet("uploads", emptySet()).orEmpty()
		if (waiting.isEmpty()) return
		scope.launch {
			for (entry in waiting) {
				val (id, path) = entry.split('|', limit = 2).takeIf { it.size == 2 } ?: continue
				val file = File(path)
				if (file.exists()) upload(id, file)
				else prefs.edit().putStringSet("uploads", prefs.getStringSet("uploads", emptySet()).orEmpty() - entry).apply()
			}
		}
	}

	fun editTake(id: String, file: String, changes: Map<String, Any?>) {
		val song = fresh(id) ?: return
		set(id, mapOf("takes" to song.takes.map { if (it.file == file) it.with(changes) else it.raw }))
	}

	fun dropTake(id: String, file: String) {
		val song = fresh(id) ?: return
		set(id, mapOf("takes" to song.takes.filter { it.file != file }.map { it.raw }))
	}

	// ── what needs a PC ────────────────────────────────────────────────────
	/** The song's id for the PC's helper: its folder, `.daily/<date>` for a day. */
	fun helperId(song: Song) = if (song.isDay) ".daily/${song.date}" else song.folder

	/** "Time lines from take": the PC hears the take (faster-whisper) and gives each line its start. */
	suspend fun align(song: Song, take: Take): Boolean {
		val linked = pc.value ?: return false
		return try {
			val answer = core.call(linked.id, TOPIC, "align", json(mapOf("song" to helperId(song), "take" to take.file)) as JsonObject, 600)
			times(song.id, answer["times"].list.map { it.num })
			true
		} catch (error: LinkError) {
			message.value = error.message.orEmpty().ifEmpty { tr("The PC could not time the lines") }
			false
		}
	}

	/** The mixdown on the PC (ffmpeg); it comes back as the song's `mix` through the NAS. */
	suspend fun mixdown(song: Song): Boolean {
		val linked = pc.value ?: return false
		return try {
			core.call(linked.id, TOPIC, "mixdown", json(mapOf("song" to helperId(song))) as JsonObject, 600)
			true
		} catch (error: LinkError) {
			message.value = error.message.orEmpty().ifEmpty { tr("The PC could not mix it down") }
			false
		}
	}

	suspend fun pcStatus(): JsonElement? {
		val linked = pc.value ?: return null
		return runCatching { core.call(linked.id, TOPIC, "status", JsonObject(emptyMap()), 10) }.getOrNull()
	}

	companion object {
		const val TOPIC = "rhymes-pc"
		const val NAS_ROOT = "/Lyrics/.pshell"
	}
}
