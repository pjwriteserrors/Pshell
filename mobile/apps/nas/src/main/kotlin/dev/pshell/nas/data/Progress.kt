package dev.pshell.nas.data

import dev.pshell.lib.core.DeviceApi
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.num
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.security.MessageDigest

/**
 * Hybrid logical clocks as pcore's sync wants them (docs/core.md › Sync,
 * scripts/sync/hlc.py): `"<ms, 15 digits>-<counter, 4 hex>-<node>"`, compared
 * as text; never back, and after a later one from elsewhere on from there.
 */
class Hlc(private val node: String, private val wall: () -> Long = System::currentTimeMillis) {
	private var ms = 0L
	private var counter = 0

	@Synchronized
	fun now(): String {
		val time = wall()
		if (time > ms) {
			ms = time
			counter = 0
		} else {
			counter += 1
			if (counter > 0xFFFF) {
				ms += 1
				counter = 0
			}
		}
		return "%015d-%04x-%s".format(ms, counter, node)
	}

	@Synchronized
	fun observe(stamp: String) {
		val parts = stamp.split('-', limit = 3)
		if (parts.size < 3) return
		val otherMs = parts[0].toLongOrNull() ?: return
		val otherCounter = parts[1].toIntOrNull(16) ?: return
		if (otherMs > ms || otherMs == ms && otherCounter > counter) {
			ms = otherMs
			counter = otherCounter
		}
	}
}

/** How far a video was watched or a PDF read, as the sync collection `progress` keeps it (docs/sync.md). */
data class Seen(val kind: String, val name: String, val size: Long, val where: String, val pos: Double, val dur: Double, val watched: Boolean, val page: Int, val pages: Int, val at: Long) {
	val fraction: Double get() = if (kind == "video") (if (dur > 0) pos / dur else 0.0) else (if (pages > 0) (page + 1.0) / pages else 0.0)

	companion object {
		fun of(it: JsonElement?) = Seen(
			it["kind"].str, it["name"].str, it["size"].long, it["where"].str, it["pos"].num ?: 0.0, it["dur"].num ?: 0.0, it["watched"].bool,
			it["page"].long.toInt(), it["pages"].long.toInt(), it["at"].long,
		)

		/** the record's id: the same as the shell's (`Progress.rid` in scripts/sync/adapters.py) */
		fun id(kind: String, name: String, size: Long): String {
			val digest = MessageDigest.getInstance("SHA-1").digest("$kind|$name|$size".toByteArray()).joinToString("") { "%02x".format(it) }
			return "${kind[0]}-${digest.take(24)}"
		}

		/** watched as the desktop player counts it: 93 % or more */
		fun watched(pos: Double, dur: Double) = dur > 0 && pos >= dur * 0.93
	}
}

/**
 * The phone's side of pcore's `progress` collection: a copy (cursor and
 * records) in a file, pulled on demand, written when a video or PDF moves on.
 * Through the base app's device token (DeviceApi).
 */
class ProgressSync(private val file: File, private val api: DeviceApi, node: String) {
	private val clock = Hlc(node)
	private val lock = Mutex()
	private var cursor = 0L
	private val records = HashMap<String, Seen>()

	init {
		runCatching {
			val saved = parseJson(file.readText())
			cursor = saved["cursor"].long
			(saved["records"] as? JsonObject)?.forEach { (id, fields) -> records[id] = Seen.of(fields) }
		}
	}

	private fun save() {
		runCatching {
			file.parentFile?.mkdirs()
			val temp = File(file.parentFile, file.name + ".tmp")
			temp.writeText(json("cursor" to cursor, "records" to records.mapValues { (_, s) -> fields(s) }).toString())
			temp.renameTo(file)
		}
	}

	private fun fields(s: Seen): Map<String, Any?> = if (s.kind == "video")
		mapOf("kind" to s.kind, "name" to s.name, "size" to s.size, "where" to s.where, "pos" to s.pos, "dur" to s.dur, "watched" to s.watched, "at" to s.at)
	else mapOf("kind" to s.kind, "name" to s.name, "size" to s.size, "where" to s.where, "page" to s.page, "pages" to s.pages, "at" to s.at)

	fun get(kind: String, name: String, size: Long): Seen? = synchronized(records) { records[Seen.id(kind, name, size)] }

	fun all(): List<Seen> = synchronized(records) { records.values.toList() }

	/** What changed on pcore since the last pull. */
	suspend fun pull() = lock.withLock {
		var more = true
		var pages = 0
		while (more && pages < 20) {
			val answer = api.call("GET", "/api/sync/progress?since=$cursor&limit=500")
			if (answer["reset"].bool) synchronized(records) { records.clear() }
			for (record in answer["records"].list) {
				val id = record["id"].str
				(record["clocks"] as? JsonObject)?.values?.forEach { clock.observe(it.str) }
				val fields = record["fields"]
				if (fields["_deleted"].bool) synchronized(records) { records.remove(id) } else synchronized(records) { records[id] = Seen.of(fields) }
			}
			cursor = answer["cursor"].long.takeIf { it > 0 } ?: cursor
			more = answer["more"].bool
			pages += 1
		}
		save()
	}

	/** A video or PDF moved on: kept here and sent (the fields that changed get a new clock). */
	suspend fun put(seen: Seen) = lock.withLock {
		val id = Seen.id(seen.kind, seen.name, seen.size)
		synchronized(records) { records[id] = seen }
		save()
		val values = fields(seen)
		val stamp = clock.now()
		api.call("POST", "/api/sync/progress", json("records" to listOf(mapOf("id" to id, "fields" to values, "clocks" to values.mapValues { stamp }))))
	}
}
