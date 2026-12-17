package dev.pshell.mind.notes

import android.util.Base64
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
import java.net.URLEncoder
import java.security.MessageDigest

/*
 * Work's sync copy with Automerge texts (apps/work › data/Records.kt), for
 * the `notes` collection Mind shows since Notes moved over from Work.
 */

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
	is Array<*> -> JsonArray(value.map(::json))
	is Pair<*, *> -> JsonArray(listOf(json(value.first), json(value.second)))
	else -> JsonPrimitive(value.toString())
}

object B64 {
	fun encode(bytes: ByteArray): String = java.util.Base64.getEncoder().encodeToString(bytes)
	fun decode(text: String): ByteArray = runCatching { java.util.Base64.getDecoder().decode(text) }.getOrElse { Base64.decode(text, Base64.DEFAULT) }
}

/** What the phone and pcore speak about a collection. */
interface Remote {
	suspend fun pull(since: Long): JsonElement?
	suspend fun push(records: List<Map<String, Any?>>, changes: List<Map<String, Any?>>): JsonElement?
	suspend fun document(id: String): JsonElement?
}

class CoreRemote(private val api: DeviceApi, private val col: String, private val ready: suspend () -> Unit = {}) : Remote {
	override suspend fun pull(since: Long): JsonElement {
		ready()
		return api.call("GET", "/api/sync/$col?since=$since&limit=500")
	}

	override suspend fun push(records: List<Map<String, Any?>>, changes: List<Map<String, Any?>>): JsonElement {
		ready()
		return api.call("POST", "/api/sync/$col", json(mapOf("records" to records, "changes" to changes)))
	}

	override suspend fun document(id: String): JsonElement? = try {
		ready()
		api.call("GET", "/api/sync/$col/docs/" + URLEncoder.encode(id, "UTF-8").replace("+", "%20"))
	} catch (error: ApiError) {
		if (error.status == 404) null else throw error
	}
}

/**
 * The phone's copy of a sync collection (user scope): the records, the
 * cursor, what is still to be sent – each field with the clock of the moment
 * it was changed here, so an edit made offline does not win over a later one
 * from a PC – and, for `todo`, the files' text as Automerge documents. Kept
 * in files, so the app and its widgets work without pcore.
 */
class Records(private val dir: File, private val remote: Remote, node: String, private val col: String, actor: ByteArray? = null) {
	private val clock = Hlc(node)
	private val lock = Mutex()
	private var cursor = 0L
	private val records = HashMap<String, JsonObject>()
	private val outbox = LinkedHashMap<String, JsonObject>()
	private val stamps = LinkedHashMap<String, MutableMap<String, String>>()
	private val file = File(dir, "$col.json")
	private val docsDir = File(dir, "$col-docs")
	private val docMeta = File(dir, "$col-docs.json")
	private val sent = HashMap<String, List<String>>()
	private val texts = HashMap<String, String>()
	private val actor: ByteArray = actor ?: MessageDigest.getInstance("SHA-256").digest("pshell-phone|$node".toByteArray()).copyOf(16)

	/** bumped whenever the records or a text changed */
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
		runCatching { (parseJson(docMeta.readText()) as? JsonObject)?.forEach { (id, heads) -> sent[id] = heads.list.map { it.str } } }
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
			val meta = File(dir, docMeta.name + ".tmp")
			meta.writeText(synchronized(records) { json(sent).toString() })
			meta.renameTo(docMeta)
		}
	}

	// ── documents (the `todo` collection's files) ─────────────────────────
	private fun docFile(id: String) = File(docsDir, MessageDigest.getInstance("SHA-1").digest(id.toByteArray()).joinToString("") { "%02x".format(it) }.take(24) + ".am")

	private fun open(id: String): TextDoc? {
		val saved = docFile(id).takeIf { it.exists() }?.readBytes() ?: return null
		return runCatching { TextDoc.load(saved, actor) }.getOrNull()
	}

	private fun keep(id: String, doc: TextDoc) {
		docsDir.mkdirs()
		val target = docFile(id)
		val temp = File(docsDir, target.name + ".tmp")
		temp.writeBytes(doc.save())
		temp.renameTo(target)
		synchronized(records) { texts[id] = doc.text() }
	}

	fun text(id: String): String? = synchronized(records) { texts[id] } ?: open(id)?.let { doc ->
		val text = doc.text()
		doc.free()
		synchronized(records) { texts[id] = text }
		text
	}

	suspend fun setText(id: String, text: String) {
		lock.withLock {
			val doc = open(id) ?: TextDoc.genesis("$col/$id", actor)
			val changed = doc.setText(text)
			if (changed || !docFile(id).exists()) keep(id, doc)
			doc.free()
			if (!changed) return@withLock
		}
		version.value += 1
	}

	private suspend fun fetch(id: String): TextDoc {
		val answer = remote.document(id)
		val doc = TextDoc.genesis("$col/$id", actor)
		for (change in answer["changes"].list) runCatching { doc.apply(B64.decode(change["data"].str)) }
		keep(id, doc)
		synchronized(records) { sent[id] = doc.heads().map(::hex) }
		return doc
	}

	// ── pull ───────────────────────────────────────────────────────────────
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
				val byDoc = LinkedHashMap<String, MutableList<JsonElement>>()
				for (change in answer["changes"].list) byDoc.getOrPut(change["id"].str) { mutableListOf() } += change
				for ((id, changes) in byDoc) {
					moved = true
					val doc = open(id)
					if (doc == null) {
						fetch(id).free()
						continue
					}
					val before = doc.heads().map(::hex)
					val applied = runCatching { changes.forEach { doc.apply(B64.decode(it["data"].str)) } }.isSuccess
					if (!applied) {
						doc.free()
						fetch(id).free()
						continue
					}
					keep(id, doc)
					synchronized(records) { if (sent[id] == before) sent[id] = doc.heads().map(::hex) }
					doc.free()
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

	/** a text record met here first that has no document yet: fetched whole */
	suspend fun ensureText(id: String) {
		if (hasDoc(id)) return
		lock.withLock { fetch(id).free() }
		version.value += 1
	}

	fun hasDoc(id: String) = synchronized(records) { texts.containsKey(id) } || docFile(id).exists()

	private fun merged(id: String, fields: JsonObject): JsonObject {
		val waiting = outbox[id] ?: return fields
		return JsonObject(fields + waiting)
	}

	// ── push ───────────────────────────────────────────────────────────────
	/** Fields of a record changed here (null clears one), kept at once with this moment's clock and sent. */
	suspend fun put(id: String, fields: Map<String, Any?>, send: Boolean = true) {
		val value = json(fields) as JsonObject
		val stamp = clock.now()
		synchronized(records) {
			records[id] = JsonObject((records[id] ?: JsonObject(emptyMap())) + value)
			outbox[id] = JsonObject((outbox[id] ?: JsonObject(emptyMap())) + value)
			stamps.getOrPut(id) { LinkedHashMap() }.putAll(value.keys.associateWith { stamp })
		}
		save()
		version.value += 1
		if (send) runCatching { flush() }
	}

	suspend fun delete(id: String, send: Boolean = true) {
		put(id, mapOf("_deleted" to true), send = false)
		synchronized(records) { records.remove(id) }
		version.value += 1
		if (send) runCatching { flush() }
	}

	/** Sends what waits; it stays when pcore cannot be reached. */
	suspend fun flush() = lock.withLock {
		val waiting = synchronized(records) { LinkedHashMap(outbox) }
		val clocks = synchronized(records) { stamps.mapValues { HashMap(it.value) } }
		val changes = ArrayList<Triple<String, ByteArray, List<String>>>()
		val ids = synchronized(records) { records.filterValues { it["_text"].bool }.keys.toList() }
		for (id in ids) {
			val doc = open(id) ?: continue
			val heads = doc.heads().map(::hex)
			val known = synchronized(records) { sent[id] }
			if (known != heads) {
				val blob = doc.changesSince((known ?: emptyList()).map(::unhex))
				if (blob.isNotEmpty()) changes += Triple(id, blob, heads)
			}
			doc.free()
		}
		if (waiting.isEmpty() && changes.isEmpty()) return@withLock
		val parts = waiting.entries.chunked(200).ifEmpty { listOf(emptyList()) }
		for ((index, part) in parts.withIndex()) {
			val list = part.map { (id, fields) ->
				val own = clocks[id].orEmpty()
				mapOf("id" to id, "fields" to fields, "clocks" to fields.keys.associateWith { own[it] ?: clock.now() })
			}
			val docs = if (index == parts.lastIndex) changes else emptyList()
			var answer: JsonElement? = null
			try {
				answer = remote.push(list, docs.map { mapOf("id" to it.first, "data" to B64.encode(it.second)) })
				online.value = true
			} catch (error: ApiError) {
				if (error.status == 0) {
					online.value = false
					return@withLock
				}
				// refused for good (a field pcore does not take): dropped, not sent again and again
			}
			synchronized(records) {
				part.forEach { (id, fields) ->
					if (outbox[id] == fields) {
						outbox.remove(id)
						stamps.remove(id)
					}
				}
				docs.forEach { sent[it.first] = it.third }
				// pcore's merged record (a later change from elsewhere wins), with what is still waiting here on top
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

	/**
	 * One record straight to pcore (the send lock): its merged fields back, kept
	 * here as pcore's. [stamp] null: this moment's clock.
	 */
	suspend fun pushNow(id: String, fields: Map<String, Any?>, stamp: String? = null): JsonObject = lock.withLock {
		val value = json(fields) as JsonObject
		val clockValue = stamp ?: clock.now()
		val answer = remote.push(listOf(mapOf("id" to id, "fields" to value, "clocks" to value.keys.associateWith { clockValue })), emptyList())
		val record = answer["records"].list.firstOrNull { it["id"].str == id }
		(record["clocks"] as? JsonObject)?.values?.forEach { clock.observe(it.str) }
		val merged = record["fields"] as? JsonObject ?: JsonObject(emptyMap())
		synchronized(records) { records[id] = merged(id, merged) }
		save()
		version.value += 1
		merged
	}

	val waiting: Int get() = synchronized(records) { outbox.size }

	companion object {
		fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it) }
		fun unhex(text: String) = ByteArray(text.length / 2) { text.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
	}
}
