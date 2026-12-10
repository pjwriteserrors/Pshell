package dev.pshell.files.data

import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import java.io.File

/**
 * A transfer of the phone's own: a PC's file to the phone ("To phone", or a
 * file the PC sent), files of the phone to a PC or a shelf. [pc] and [path]
 * say where it lies on the PC (Show), [uri] where on the phone.
 */
data class Move(
	val id: String,
	val label: String,
	val from: String,
	val to: String,
	val size: Long,
	val done: Long = 0,
	val at: Long = System.currentTimeMillis(),
	val state: String = RUNNING,
	val pc: String = "",
	val path: String = "",
	val uri: String = "",
	val error: String = "",
) {
	val running get() = state == RUNNING
	val fraction: Float get() = if (size > 0) (done.toFloat() / size).coerceIn(0f, 1f) else 0f
	val kind: Kind get() = Kind.of(label, "")

	fun json(): JsonElement = obj(
		"id" to id, "label" to label, "from" to from, "to" to to, "size" to size, "at" to at, "state" to state,
		"pc" to pc, "path" to path, "uri" to uri, "error" to error,
	)

	companion object {
		const val RUNNING = "running"
		const val DONE = "done"
		const val FAILED = "failed"

		fun of(json: JsonElement?) = Move(
			json["id"].str, json["label"].str, json["from"].str, json["to"].str, json["size"].long, json["size"].long, json["at"].long,
			json["state"].str.ifEmpty { DONE }, json["pc"].str, json["path"].str, json["uri"].str, json["error"].str,
		)
	}
}

/** The phone's transfers: those under way (in memory), the last [KEEP] that ended (a file). */
class Transfers(private val file: File) {
	val running = MutableStateFlow<List<Move>>(emptyList())
	val recent = MutableStateFlow(load())

	private fun load(): List<Move> = runCatching { parseJson(file.readText()).list.map(Move::of).filter { it.id.isNotEmpty() } }.getOrDefault(emptyList())

	@Synchronized
	fun start(move: Move) {
		running.value = running.value.filter { it.id != move.id } + move
	}

	@Synchronized
	fun progress(id: String, done: Long, size: Long = -1) {
		running.value = running.value.map { if (it.id == id) it.copy(done = done, size = if (size >= 0) size else it.size) else it }
	}

	@Synchronized
	fun end(id: String, ok: Boolean, change: (Move) -> Move = { it }) {
		val move = running.value.firstOrNull { it.id == id } ?: return
		running.value = running.value.filter { it.id != id }
		val ended = change(move.copy(state = if (ok) Move.DONE else Move.FAILED, done = if (ok) move.size else move.done, at = System.currentTimeMillis()))
		recent.value = merge(recent.value, ended)
		runCatching { file.writeText(JsonArray(recent.value.map(Move::json)).toString()) }
	}

	companion object {
		const val KEEP = 30

		/** newest first, one per id, at most [KEEP] */
		fun merge(list: List<Move>, move: Move): List<Move> = (listOf(move) + list.filter { it.id != move.id }).take(KEEP)
	}
}
