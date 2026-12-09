package dev.pshell.streams.data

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

/**
 * Hybrid logical clocks as pcore's sync wants them (docs/core.md › Sync,
 * scripts/sync/hlc.py): `"<ms, 15 digits>-<counter, 4 hex>-<node>"`.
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

/**
 * The phone's copy of pcore's sync collection `streams` (user scope): the
 * records by id, the cursor, and what is still to be sent – in a file, so the
 * app and its widgets work without pcore too. Through the base app's device
 * token (DeviceApi).
 */
class Records(private val file: File, private val api: DeviceApi, node: String, private val col: String = "streams") {
	private val clock = Hlc(node)
	private val lock = Mutex()
	private var cursor = 0L
	private val records = HashMap<String, JsonObject>()
	private val outbox = LinkedHashMap<String, JsonObject>()

	/** bumped whenever the records changed */
	val version = MutableStateFlow(0)

	init {
		runCatching {
			val saved = parseJson(file.readText())
			cursor = saved["cursor"].long
			(saved["records"] as? JsonObject)?.forEach { (id, fields) -> (fields as? JsonObject)?.let { records[id] = it } }
			(saved["outbox"] as? JsonObject)?.forEach { (id, fields) -> (fields as? JsonObject)?.let { outbox[id] = it } }
		}
	}

	fun all(): Map<String, JsonObject> = synchronized(records) { HashMap(records) }

	fun get(id: String): JsonObject? = synchronized(records) { records[id] }

	private fun save() {
		runCatching {
			file.parentFile?.mkdirs()
			val text = synchronized(records) { json(mapOf("cursor" to cursor, "records" to records, "outbox" to outbox)).toString() }
			val temp = File(file.parentFile, file.name + ".tmp")
			temp.writeText(text)
			temp.renameTo(file)
		}
	}

	/** What changed on pcore since the last pull; true when something did. */
	suspend fun pull(): Boolean = lock.withLock {
		var more = true
		var pages = 0
		var moved = false
		while (more && pages < 40) {
			val answer = api.call("GET", "/api/sync/$col?since=$cursor&limit=500")
			if (answer["reset"].bool) synchronized(records) { records.keys.retainAll(outbox.keys) }
			for (record in answer["records"].list) {
				val id = record["id"].str
				(record["clocks"] as? JsonObject)?.values?.forEach { clock.observe(it.str) }
				val fields = record["fields"] as? JsonObject ?: continue
				synchronized(records) {
					if (fields["_deleted"].bool) records.remove(id)
					else records[id] = merged(id, fields)
				}
				moved = true
			}
			cursor = answer["cursor"].long.takeIf { it > 0 } ?: cursor
			more = answer["more"].bool
			pages += 1
		}
		save()
		if (moved) version.value += 1
		moved
	}

	/** pcore's record, with what is still to be sent from here on top. */
	private fun merged(id: String, fields: JsonObject): JsonObject {
		val waiting = outbox[id] ?: return fields
		return JsonObject(fields + waiting)
	}

	/** A record of the phone, kept here at once and sent (every field gets a new clock). */
	suspend fun put(id: String, fields: Map<String, Any?>) {
		val value = json(fields) as JsonObject
		synchronized(records) {
			records[id] = JsonObject((records[id] ?: JsonObject(emptyMap())) + value)
			outbox[id] = JsonObject((outbox[id] ?: JsonObject(emptyMap())) + value)
		}
		save()
		version.value += 1
		runCatching { flush() }
	}

	/** Sends what waits; it stays when pcore cannot be reached. */
	suspend fun flush() = lock.withLock {
		val waiting = synchronized(records) { LinkedHashMap(outbox) }
		if (waiting.isEmpty()) return@withLock
		for (part in waiting.entries.chunked(200)) {
			val list = part.map { (id, fields) ->
				val stamp = clock.now()
				mapOf("id" to id, "fields" to fields, "clocks" to fields.keys.associateWith { stamp })
			}
			try {
				api.call("POST", "/api/sync/$col", json(mapOf("records" to list)))
			} catch (error: ApiError) {
				if (error.status == 0) return@withLock
				// refused for good (a field pcore does not take): dropped, not sent again and again
			}
			synchronized(records) { part.forEach { (id, fields) -> if (outbox[id] == fields) outbox.remove(id) } }
		}
		save()
	}

	val waiting: Int get() = synchronized(records) { outbox.size }
}
