package dev.pshell.streams.data

import dev.pshell.lib.ui.tr
import android.content.Context
import dev.pshell.lib.core.ApiError
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.link.LinkError
import dev.pshell.lib.link.PcState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit

/** What the phone's player plays: a picture file with its sound beside it, or HLS. */
data class Playable(val video: String, val audio: String, val hls: String, val height: Int, val duration: Double, val live: Boolean) {
	companion object {
		fun of(it: JsonElement?) = Playable(it["video"].str, it["audio"].str, it["hls"].str, it["height"].num?.toInt() ?: 0, it["duration"].num ?: 0.0, it["live"].bool)
	}
}

/** A SponsorBlock segment, seconds. */
data class Segment(val start: Double, val end: Double, val category: String)

/**
 * The app's state: the records (pcore's `streams`, the PC's export), what the
 * phone decides (records of its own the PC takes in), and what needs a PC
 * (through the base app's link to it, `streams-pc`).
 */
@OptIn(FlowPreview::class)
class Repo(context: Context, val core: CoreConnection, val records: Records, private val scope: CoroutineScope) {
	val prefs = context.getSharedPreferences("streams-app", Context.MODE_PRIVATE)
	val snapshot = MutableStateFlow(Snapshot.Empty)
	val message = MutableStateFlow<String?>(null)
	val refreshing = MutableStateFlow(false)

	/** a linked PC whose streams plugin is on; null: Who, Ask, Highlights, Clip and On PC are hidden */
	val pc: StateFlow<PcState?> = core.pcs.map { list -> list.firstOrNull { it.linked && it.plugins["streams"] == true } }
		.stateIn(scope, SharingStarted.Eagerly, null)

	val http: OkHttpClient = OkHttpClient.Builder().connectTimeout(6, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()

	init {
		snapshot.value = Snapshot.of(records.all())
		scope.launch { records.version.debounce(150).collect { snapshot.value = withPending(Snapshot.of(records.all())) } }
	}

	/** settings the phone changed that the PC's export does not show yet */
	private val pendingSettings = java.util.concurrent.ConcurrentHashMap<String, Boolean>()

	private fun withPending(made: Snapshot): Snapshot {
		if (pendingSettings.isEmpty()) return made
		val pc = made.settings
		pendingSettings.entries.removeIf { (key, on) -> Settings.flag(pc, key) == on }
		return made.copy(settings = pendingSettings.entries.fold(pc) { settings, (key, on) -> Settings.with(settings, key, on) })
	}

	/** sponsorBlock, autoNext or trimSilence: the PC's setting, changed from the phone */
	fun setting(key: String, on: Boolean) {
		pendingSettings[key] = on
		snapshot.value = snapshot.value.copy(settings = Settings.with(snapshot.value.settings, key, on))
		decide("settings", mapOf(key to on))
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

	// ── what the phone decides (applied by the PC, docs/streams-app.md) ───────
	fun decide(op: String, args: Map<String, Any?>) {
		val id = "do:" + UUID.randomUUID().toString().replace("-", "").take(20)
		scope.launch { records.put(id, mapOf("op" to op, "args" to args, "at" to System.currentTimeMillis() / 1000.0)) }
	}

	fun follow(suggestion: Suggestion) = decide("follow", mapOf("key" to suggestion.key))
	fun dismiss(suggestion: Suggestion) = decide("dismiss", mapOf("key" to suggestion.key))
	fun teach(maybe: Maybe, belongs: Boolean) = decide("teach", mapOf("series" to maybe.series, "video" to maybe.video, "answer" to if (belongs) "yes" else "no"))
	fun favorite(channel: Channel, on: Boolean) = decide("source", mapOf("id" to channel.id, "favorite" to on))
	fun notify(channel: Channel, how: String) = decide("source", mapOf("id" to channel.id, "notify" to how))
	fun notifySeries(series: Series, on: Boolean) = decide("series", mapOf("id" to series.id, "notify" to if (on) "all" else "silent"))
	fun addChannel(input: String) = decide("add", mapOf("input" to input))
	fun rule(series: Series, rule: Map<String, Any?>) = decide("series", mapOf("id" to series.id, "rule" to rule))

	/** Watched (or not) here at once, on the PC once it took it in. */
	fun mark(video: String, watched: Boolean, upTo: String? = null) {
		val now = System.currentTimeMillis() / 1000.0
		val ids = if (upTo != null) {
			val series = snapshot.value.seriesById[upTo]
			series?.episodes?.let { list -> list.take(list.indexOfFirst { it.id == video } + 1).map { it.id } } ?: listOf(video)
		} else listOf(video)
		scope.launch {
			for (id in ids) {
				val known = snapshot.value.progress[id]
				val dur = known?.dur?.takeIf { it > 0 } ?: snapshot.value.episodeById[id]?.second?.duration ?: 0.0
				records.put("w:$id", Progress(if (watched) dur else 0.0, dur, watched, now).fields())
			}
		}
	}

	/** Where the player is; sent at once only when [send]. */
	fun progress(video: String, pos: Double, dur: Double, send: Boolean) {
		val now = System.currentTimeMillis() / 1000.0
		val value = Progress.at(pos, dur, now, snapshot.value.progress[video])
		scope.launch {
			if (send) records.put("w:$video", value.fields())
			else lastProgress[video] = value
		}
	}

	private val lastProgress = HashMap<String, Progress>()

	fun flushProgress() {
		val waiting = HashMap(lastProgress)
		lastProgress.clear()
		scope.launch { waiting.forEach { (video, value) -> records.put("w:$video", value.fields()) } }
	}

	fun tonightOrder(items: List<String>) {
		scope.launch { records.put("tn:order", mapOf("day" to Format.today(), "items" to items)) }
	}

	// ── playing on the phone ──────────────────────────────────────────────────
	/** The addresses: from the PC when one is linked (its yt-dlp is signed in), else from core. */
	suspend fun resolve(video: String? = null, channel: Channel? = null, liveUrl: String = ""): Playable {
		val linked = pc.value
		if (linked != null) {
			try {
				val args = if (channel != null) mapOf("source" to channel.id) else mapOf("video" to video)
				return Playable.of(core.call(linked.id, "streams-pc", "resolve", json(args) as JsonObject, 240))
			} catch (error: LinkError) {
				// the PC is gone or its daemon is not running: core next
			}
		}
		val query = when {
			channel != null && channel.twitch -> "twitch=" + enc(channel.ref)
			channel != null -> "video=" + enc(YOUTUBE_LIVE.find(liveUrl)?.groupValues?.get(1) ?: throw ApiError(404, "no_stream", tr("Nothing to play")))
			video != null && YOUTUBE.matches(video) -> "video=" + enc(video)
			else -> throw ApiError(404, "no_stream", tr("This one plays only through the PC"))
		}
		return Playable.of(core.api.call("GET", "/api/streams/play?$query"))
	}

	/** SponsorBlock's segments, asked by a hash prefix (so it does not learn which video). */
	suspend fun sponsor(video: String): List<Segment> = withContext(Dispatchers.IO) {
		if (!YOUTUBE.matches(video) || !snapshot.value.settings.sponsorBlock) return@withContext emptyList()
		val prefix = MessageDigest.getInstance("SHA-256").digest(video.toByteArray()).joinToString("") { "%02x".format(it) }.take(4)
		val categories = enc("[\"sponsor\",\"selfpromo\",\"interaction\",\"intro\",\"outro\"]")
		runCatching {
			http.newCall(Request.Builder().url("https://sponsor.ajay.app/api/skipSegments/$prefix?categories=$categories").build()).execute().use { response ->
				if (!response.isSuccessful) return@use emptyList()
				val data = dev.pshell.lib.core.parseJson(response.body.string())
				data.list.firstOrNull { it["videoID"].str == video }?.get("segments").list.mapNotNull { segment ->
					val pair = segment["segment"].list.mapNotNull { it.num }
					if (pair.size == 2 && segment["actionType"].str.ifEmpty { "skip" } == "skip") Segment(pair[0], pair[1], segment["category"].str) else null
				}
			}
		}.getOrDefault(emptyList())
	}

	/** Twitch's live state from core, for when the PC's list is old. */
	suspend fun twitchLive(logins: List<String>): Set<String> {
		if (logins.isEmpty()) return emptySet()
		val answer = core.api.call("GET", "/api/streams/live?twitch=" + enc(logins.joinToString(",")))
		return (answer["streams"] as? JsonObject)?.keys.orEmpty()
	}

	// ── what needs the PC ─────────────────────────────────────────────────────
	suspend fun pcCall(action: String, args: Map<String, Any?>, timeout: Int = 60): JsonElement? {
		val linked = pc.value ?: throw LinkError("offline", tr("No PC"))
		return core.call(linked.id, "streams-pc", action, json(args) as JsonObject, timeout)
	}

	/** The recap before [video] as a file here, when the PC has one (≤ 80 MB). */
	suspend fun recap(video: String, cache: File): Pair<File, JsonElement?>? {
		val linked = pc.value ?: return null
		val answer = runCatching { core.call(linked.id, "streams-pc", "recap", json(mapOf("video" to video)) as JsonObject, 30) }.getOrNull() ?: return null
		val path = answer["file"].str.takeIf { it.startsWith("/blob/") } ?: return null
		val target = File(cache, "recap-$video.mp4")
		if (!target.exists()) {
			val bytes = core.blob(linked.id, path, 80 shl 20) ?: return null
			withContext(Dispatchers.IO) { target.writeBytes(bytes) }
		}
		return target to answer["lines"]
	}

	companion object {
		val YOUTUBE_LIVE = Regex("[?&]v=([A-Za-z0-9_-]{11})")

		fun enc(text: String): String = URLEncoder.encode(text, "UTF-8")
	}
}
