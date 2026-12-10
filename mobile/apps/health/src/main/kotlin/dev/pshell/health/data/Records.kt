package dev.pshell.health.data

import dev.pshell.lib.core.ApiError
import dev.pshell.lib.core.DeviceApi
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File

/** Hybrid logical clocks as pcore's sync wants them (scripts/sync/hlc.py). */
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

fun json(value: Any?): JsonElement = when (value) {
	null -> JsonNull
	is JsonElement -> value
	is String -> JsonPrimitive(value)
	is Number -> JsonPrimitive(value)
	is Boolean -> JsonPrimitive(value)
	is Map<*, *> -> JsonObject(value.entries.associate { it.key.toString() to json(it.value) })
	is Iterable<*> -> JsonArray(value.map(::json))
	else -> JsonPrimitive(value.toString())
}

/** What the phone and pcore speak about a collection. */
interface Remote {
	suspend fun pull(since: Long): JsonElement?
	suspend fun push(records: List<Map<String, Any?>>): JsonElement?
}

/** [scope]: "user" (the member's) or "household" (shared by every member; pcore allows it only for some collections, e.g. food). */
class CoreRemote(
	private val api: DeviceApi,
	private val col: String,
	private val scope: String = "user",
	private val ready: suspend () -> Unit = {},
) : Remote {
	override suspend fun pull(since: Long): JsonElement {
		ready()
		return api.call("GET", "/api/sync/$col?since=$since&limit=500&scope=$scope")
	}

	override suspend fun push(records: List<Map<String, Any?>>): JsonElement {
		ready()
		return api.call("POST", "/api/sync/$col", json(mapOf("scope" to scope, "records" to records, "changes" to emptyList<Any>())))
	}
}

/**
 * The phone's copy of a sync collection of plain records (the scope is the remote's): the
 * records, the cursor and what is still to be sent – each field with the clock
 * of the moment it was changed here, so a change made offline does not win
 * over a later one from a PC. Kept in a file, so the history is there without
 * pcore. (The Work app's Records without the text documents.)
 */
class Records(private val dir: File, private val remote: Remote, node: String, private val col: String) {
	private val clock = Hlc(node)
	private val lock = Mutex()
	private var cursor = 0L
	private val records = HashMap<String, JsonObject>()
	private val outbox = LinkedHashMap<String, JsonObject>()
	private val stamps = LinkedHashMap<String, MutableMap<String, String>>()
	private val file = File(dir, "$col.json")

	/** bumped whenever the records changed */
	val version = MutableStateFlow(0)

	/** whether the last pull or push reached pcore */
	val online = MutableStateFlow(false)

	init {
		runCatching {
			val saved = parseJson(file.readText())
			cursor = saved["cursor"].long
			(saved["records"] as? JsonObject)?.forEach { (id, fields) -> (fields as? JsonObject)?.let { records[id] = it } }
			(saved["outbox"] as? JsonObject)?.forEach { (id, fields) -> (fields as? JsonObject)?.let { outbox[id] = it } }
			(saved["stamps"] as? JsonObject)?.forEach { (id, clocks) ->
				(clocks as? JsonObject)?.let { stamps[id] = it.mapValues { (_, v) -> v.str }.toMutableMap() }
			}
			saved["clock"].str.takeIf { it.isNotEmpty() }?.let(clock::observe)
		}
	}

	fun all(): Map<String, JsonObject> = synchronized(records) { HashMap(records) }

	fun get(id: String): JsonObject? = synchronized(records) { records[id] }

	private fun save() {
		runCatching {
			dir.mkdirs()
			val text = synchronized(records) {
				json(mapOf("cursor" to cursor, "records" to records, "outbox" to outbox, "stamps" to stamps, "clock" to clock.now())).toString()
			}
			val temp = File(dir, file.name + ".tmp")
			temp.writeText(text)
			temp.renameTo(file)
		}
	}

	private fun merged(id: String, fields: JsonObject): JsonObject {
		val waiting = outbox[id] ?: return fields
		return JsonObject(fields + waiting)
	}

	/** What changed on pcore since the last pull; true when something did. */
	suspend fun pull(): Boolean = lock.withLock {
		var more = true
		var pages = 0
		var moved = false
		try {
			while (more && pages < 40) {
				val answer = remote.pull(cursor)
				if (answer["reset"].bool) synchronized(records) { records.keys.retainAll(outbox.keys) }
				for (record in answer["records"].list) {
					val id = record["id"].str
					(record["clocks"] as? JsonObject)?.values?.forEach { clock.observe(it.str) }
					val fields = record["fields"] as? JsonObject ?: continue
					synchronized(records) {
						if (fields["_deleted"].bool && !outbox.containsKey(id)) records.remove(id)
						else records[id] = merged(id, JsonObject((records[id] ?: JsonObject(emptyMap())) + fields))
					}
					moved = true
				}
				cursor = answer["cursor"].long.takeIf { it > 0 } ?: cursor
				more = answer["more"].bool
				pages += 1
			}
			online.value = true
		} catch (error: ApiError) {
			if (error.status == 0) online.value = false
			throw error
		} finally {
			save()
		}
		if (moved) version.value += 1
		moved
	}

	/** Fields of a record changed here, kept at once with this moment's clock. */
	fun put(id: String, fields: Map<String, Any?>) {
		val value = json(fields) as JsonObject
		val stamp = clock.now()
		synchronized(records) {
			records[id] = JsonObject((records[id] ?: JsonObject(emptyMap())) + value)
			outbox[id] = JsonObject((outbox[id] ?: JsonObject(emptyMap())) + value)
			stamps.getOrPut(id) { LinkedHashMap() }.putAll(value.keys.associateWith { stamp })
		}
		save()
		version.value += 1
	}

	fun delete(id: String) {
		put(id, mapOf("_deleted" to true))
		synchronized(records) { records.remove(id) }
		version.value += 1
	}

	/** Sends what waits; it stays when pcore cannot be reached. */
	suspend fun flush() = lock.withLock {
		val waiting = synchronized(records) { LinkedHashMap(outbox) }
		if (waiting.isEmpty()) return@withLock
		val clocks = synchronized(records) { stamps.mapValues { HashMap(it.value) } }
		for (part in waiting.entries.chunked(200)) {
			val list = part.map { (id, fields) ->
				val own = clocks[id].orEmpty()
				mapOf("id" to id, "fields" to fields, "clocks" to fields.keys.associateWith { own[it] ?: clock.now() })
			}
			var answer: JsonElement? = null
			try {
				answer = remote.push(list)
				online.value = true
			} catch (error: ApiError) {
				if (error.status == 0 || error.status == 401) {
					online.value = false
					return@withLock
				}
				// refused for good: dropped, not sent again and again
			}
			synchronized(records) {
				part.forEach { (id, fields) ->
					if (outbox[id] == fields) {
						outbox.remove(id)
						stamps.remove(id)
					}
				}
				for (record in answer["records"].list) {
					val id = record["id"].str
					val fields = record["fields"] as? JsonObject ?: continue
					(record["clocks"] as? JsonObject)?.values?.forEach { clock.observe(it.str) }
					if (fields["_deleted"].bool && !outbox.containsKey(id)) records.remove(id) else records[id] = merged(id, fields)
				}
			}
		}
		save()
		version.value += 1
	}

	val waiting: Int get() = synchronized(records) { outbox.size }
}
