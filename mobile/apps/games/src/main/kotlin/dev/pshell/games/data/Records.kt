package dev.pshell.games.data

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
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File

/**
 * The phone's copy of pcore's sync collection `games` (user scope, written by
 * every PC's scripts/sync adapter `Games`): the records by id and the cursor,
 * in a file, so the library, stats and sessions show while every PC is off
 * and pcore is away. The phone only reads it.
 */
class Records(private val file: File, private val api: DeviceApi, private val col: String = "games") {
	private val lock = Mutex()
	private var cursor = 0L
	private val records = HashMap<String, JsonObject>()

	/** bumped whenever the records changed */
	val version = MutableStateFlow(0)

	init {
		runCatching {
			val saved = parseJson(file.readText())
			cursor = saved["cursor"].long
			(saved["records"] as? JsonObject)?.forEach { (id, fields) -> (fields as? JsonObject)?.let { records[id] = it } }
		}
	}

	fun all(): Map<String, JsonObject> = synchronized(records) { HashMap(records) }

	private fun save() {
		runCatching {
			file.parentFile?.mkdirs()
			val text = synchronized(records) { JsonObject(mapOf("cursor" to JsonPrimitive(cursor), "records" to JsonObject(records))).toString() }
			val temp = File(file.parentFile, file.name + ".tmp")
			temp.writeText(text)
			temp.renameTo(file)
		}
	}

	/** What changed on pcore since the last pull; true when something did. Throws ApiError. */
	suspend fun pull(): Boolean = lock.withLock {
		var more = true
		var pages = 0
		var moved = false
		while (more && pages < 40) {
			val answer: JsonElement = api.call("GET", "/api/sync/$col?since=$cursor&limit=500")
			if (answer["reset"].bool) synchronized(records) { records.clear() }
			for (record in answer["records"].list) {
				val id = record["id"].str
				val fields = record["fields"] as? JsonObject ?: continue
				synchronized(records) {
					if (fields["_deleted"].bool) records.remove(id) else records[id] = fields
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
}
