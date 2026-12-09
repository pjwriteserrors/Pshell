package dev.pshell.music.data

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

/**
 * What a PC plays, from its `media` topic (core/phone/MediaTopic.qml): the
 * position as an anchor (where it was at `positionAt`), the song's NAS path
 * when the shell's own player plays one from the NAS mount.
 */
data class PcPlay(
	val pc: String, val name: String, val has: Boolean, val playing: Boolean, val title: String, val artist: String, val album: String,
	val nas: String, val position: Double, val positionAt: Long, val length: Double, val rate: Double, val art: String,
	val canSeek: Boolean, val canNext: Boolean, val canPrevious: Boolean, val canControl: Boolean, val canHandoff: Boolean,
) {
	fun positionNow(now: Long = System.currentTimeMillis()) = Handover.position(position, positionAt, playing, rate, now, length)

	companion object {
		fun of(pc: String, name: String, json: JsonElement?): PcPlay? {
			if (json !is JsonObject || !json["has"].bool) return null
			return PcPlay(
				pc, name, true, json["playing"].bool, json["title"].str, json["artist"].str, json["album"].str, json["nas"].str,
				json["position"].num ?: 0.0, json["positionAt"].long, json["length"].num ?: 0.0, json["rate"].num ?: 1.0,
				json["art"].str, json["canSeek"].bool, json["canNext"].bool, json["canPrevious"].bool, json["canControl"].bool, json["canHandoff"].bool,
			)
		}
	}
}

/** Hand-over between the phone and a PC at the same spot (docs/music-app.md › Hand-over). */
object Handover {
	/** what the phone hands a PC at most: the queue around the song */
	const val MAX_LIST = 400

	/** A song taken over: its NAS path, the second it was at, the queue it was in and where in it. */
	data class Take(val path: String, val position: Double, val queue: List<String>, val index: Int)

	/** Where a player is now, from its anchor: on by the time since, at its rate, while it plays; never past the end. */
	fun position(anchor: Double, at: Long, playing: Boolean, rate: Double, now: Long, length: Double): Double {
		val moved = if (playing && at > 0) (now - at).coerceAtLeast(0) / 1000.0 * (if (rate > 0) rate else 1.0) else 0.0
		val value = (anchor + moved).coerceAtLeast(0.0)
		return if (length > 0) value.coerceAtMost(length) else value
	}

	/** The PC's answer to `media handoff`: a NAS song of its own player, else null (a browser's video is the Streams app's). */
	fun fromPc(answer: JsonElement?): Take? {
		val path = answer["nas"].str
		if (!path.startsWith("/")) return null
		val queue = answer["queue"].list.map { it.str }.filter { it.startsWith("/") }
		val given = answer["index"].long.toInt()
		val list = if (queue.contains(path)) queue else listOf(path)
		val index = if (list.getOrNull(given) == path) given else list.indexOf(path)
		return Take(path, (answer["position"].num ?: 0.0).coerceAtLeast(0.0), list, index)
	}

	/** What `media playNas` gets: the song, the second (a tenth precise) and the queue around it, which the PC opens as its queue. */
	fun toPc(path: String, queue: List<String>, index: Int, positionMs: Long, paused: Boolean = false): JsonObject {
		val at = if (queue.getOrNull(index) == path) index else queue.indexOf(path)
		val window = if (at < 0) listOf(path) else {
			val start = minOf(at - MAX_LIST / 4, queue.size - MAX_LIST).coerceAtLeast(0)
			queue.subList(start, (start + MAX_LIST).coerceAtMost(queue.size))
		}
		return JsonObject(mapOf(
			"path" to JsonPrimitive(path),
			"start" to JsonPrimitive(Math.floor(positionMs.coerceAtLeast(0) / 100.0) / 10.0),
			"list" to JsonArray(window.map(::JsonPrimitive)),
			"paused" to JsonPrimitive(paused),
		))
	}

	/** The PC the mini player shows when the phone plays nothing: one that plays, else one that has a song. */
	fun shown(pcs: List<PcPlay>): PcPlay? = pcs.firstOrNull { it.playing } ?: pcs.firstOrNull { it.title.isNotEmpty() }
}
