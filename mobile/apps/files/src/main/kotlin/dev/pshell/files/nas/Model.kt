package dev.pshell.files.nas

import dev.pshell.files.data.Entry
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** JSON from Kotlin values (maps, lists, strings, numbers, booleans, null). */
fun json(vararg pairs: Pair<String, Any?>): JsonObject = JsonObject(pairs.associate { it.first to toJson(it.second) })

fun toJson(value: Any?): JsonElement = when (value) {
	null -> JsonNull
	is JsonElement -> value
	is String -> JsonPrimitive(value)
	is Number -> JsonPrimitive(value)
	is Boolean -> JsonPrimitive(value)
	is Map<*, *> -> JsonObject(value.entries.associate { it.key.toString() to toJson(it.value) })
	is Collection<*> -> JsonArray(value.map(::toJson))
	else -> JsonPrimitive(value.toString())
}

/** A file or folder on the NAS (docs/nas.md › Files, Entry), as Files shows it. */
object NasEntry {
	fun of(it: JsonElement?): Entry = Entry(
		it["name"].str.ifEmpty { it["path"].str.substringAfterLast('/') }, it["path"].str, it["dir"].bool, it["size"].long,
		((it["mtime"].num ?: 0.0) * 1000).toLong(), it["mime"].str, it["favorite"].bool,
	)

	fun list(json: JsonElement?): List<Entry> = (json["entries"].list.ifEmpty { json.list }).map(::of).filter { it.path.isNotEmpty() }
}
