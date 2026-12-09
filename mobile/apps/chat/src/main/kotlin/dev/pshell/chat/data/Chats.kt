package dev.pshell.chat.data

import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonObject
import kotlin.random.Random

/** Something sent along with a message: text the model reads, or a picture (kept on this phone only). */
data class Attachment(val name: String, val kind: String, val content: String = "") {
	val isImage get() = kind == "image"
}

data class Message(
	val id: String, val seq: Int, val role: String, val content: String, val thinking: String = "",
	val model: String = "", val at: Long = 0, val attachments: List<Attachment> = emptyList(),
	/** how long the model thought, s (0: unknown) */
	val thought: Long = 0,
	/** who answered (`ollama`, `claude`, `codex`); "" for the chat's */
	val provider: String = "",
)

data class Chat(
	val id: String, val title: String, val provider: String, val model: String, val pc: String,
	val thinking: Boolean, val short: Boolean, val created: Long, val updated: Long, val messages: List<Message>,
) {
	val ref get() = Ref(provider, model, pc)

	/** the list's icon: a picture, a file, or talk */
	val icon: String
		get() {
			val all = messages.flatMap { it.attachments }
			return when {
				all.any { it.isImage } -> "image_outline"
				all.isNotEmpty() -> "file_document_outline"
				else -> "chat_outline"
			}
		}
}

/**
 * The sync collection `chats` (docs/chat-app.md): `c:<chat>` per chat,
 * `m:<chat>:<message>` per message, `default` for the default model. The
 * launcher's chats come in the same shape (scripts/sync/adapters.py `Chats`).
 */
object Chats {
	const val MAX_CHATS = 100
	const val MAX_TEXT = 30_000
	const val DEFAULT = "default"
	const val SHORT = "Answer briefly and directly. Keep the response short, usually 1-3 concise sentences, unless the user explicitly asks for detail."

	fun chatId(id: String) = "c:$id"
	fun messageId(chat: String, id: String) = "m:$chat:$id"

	/** `chat-<ms>-<n>` like the launcher's makeId */
	fun makeId(prefix: String, now: Long = System.currentTimeMillis(), random: Random = Random.Default) = "$prefix-$now-${random.nextInt(1_000_000)}"

	/** the launcher's chatTitle: one line, at most 54 characters */
	fun title(text: String): String {
		val compact = text.replace(Regex("\\s+"), " ").trim()
		return if (compact.length <= 54) compact else compact.take(51) + "..."
	}

	/** at most [limit] characters, the cut marked */
	fun cut(text: String, limit: Int = MAX_TEXT): String = if (text.length <= limit) text else text.take(limit - 1) + "…"

	/** All chats of the records, the newest first, each with its messages in order. */
	fun of(records: Map<String, JsonObject>): List<Chat> {
		val messages = HashMap<String, MutableList<Message>>()
		for ((rid, fields) in records) {
			if (!rid.startsWith("m:") || fields["_deleted"].bool) continue
			val chat = fields["chat"].str.ifEmpty { rid.removePrefix("m:").substringBefore(':') }
			val id = rid.removePrefix("m:$chat:")
			messages.getOrPut(chat) { mutableListOf() } += Message(
				id, fields["seq"].long.toInt(), fields["role"].str, fields["content"].str, fields["thinking"].str,
				fields["model"].str, fields["at"].long,
				fields["attachments"].list.map { Attachment(it["name"].str, it["kind"].str.ifEmpty { "text" }, it["content"].str) },
				fields["thought"].long, fields["provider"].str,
			)
		}
		val chats = records.mapNotNull { (rid, fields) ->
			if (!rid.startsWith("c:") || fields["_deleted"].bool) return@mapNotNull null
			val id = rid.removePrefix("c:")
			val updated = fields["updated"].long
			// the launcher's messages have no time (0): the chat's
			val list = messages[id].orEmpty().sortedWith(compareBy({ it.seq }, { it.at })).map { if (it.at <= 0) it.copy(at = updated) else it }
				.map { if (it.provider.isEmpty()) it.copy(provider = fields["provider"].str.ifEmpty { Ref.OLLAMA }) else it }
			Chat(
				id, fields["title"].str.ifEmpty { list.firstOrNull { it.role == "user" }?.content?.let(::title).orEmpty() },
				fields["provider"].str.ifEmpty { Ref.OLLAMA }, fields["model"].str, fields["pc"].str,
				fields["thinking"].bool, fields["short"].bool, fields["created"].long, fields["updated"].long, list,
			)
		}
		return chats.sortedByDescending { maxOf(it.updated, it.created) }
	}

	fun chatFields(chat: Chat): Map<String, Any?> = mapOf(
		"kind" to "chat", "title" to chat.title, "provider" to chat.provider, "model" to chat.model, "pc" to chat.pc,
		"thinking" to chat.thinking, "short" to chat.short, "created" to chat.created, "updated" to chat.updated,
	)

	/** A message's record; content and attachment text cut so the record stays below pcore's 64 KB. */
	fun messageFields(chat: String, message: Message): Map<String, Any?> {
		var budget = MAX_TEXT
		val attachments = message.attachments.map { attachment ->
			val text = if (attachment.isImage) "" else attachment.content.let { if (it.length > budget) cut(it, budget.coerceAtLeast(1)) else it }
			budget = (budget - text.length).coerceAtLeast(0)
			attachment.copy(content = text)
		}
		return fit(chat, message.copy(content = cut(message.content), thinking = cut(message.thinking, 8_000), attachments = attachments))
	}

	private fun fields(chat: String, message: Message): Map<String, Any?> {
		val fields = linkedMapOf<String, Any?>(
			"kind" to "msg", "chat" to chat, "seq" to message.seq, "role" to message.role, "content" to message.content,
			"thinking" to message.thinking, "model" to message.model, "provider" to message.provider.ifEmpty { Ref.OLLAMA }, "at" to message.at,
			"attachments" to message.attachments.map { mapOf("name" to it.name, "kind" to it.kind, "content" to it.content) },
		)
		if (message.thought > 0) fields["thought"] = message.thought
		return fields
	}

	const val MAX_RECORD = 60_000

	/**
	 * Smaller until pcore counts it below [MAX_RECORD] (its JSON with every
	 * non-ASCII character escaped): the longest text loses a fifth, again and again.
	 */
	fun fit(chat: String, message: Message): Map<String, Any?> {
		var current = message
		repeat(60) {
			val fields = fields(chat, current)
			if (size(fields) <= MAX_RECORD) return fields
			val texts = listOf(current.content.length, current.thinking.length) + current.attachments.map { it.content.length }
			val longest = texts.indices.maxBy { texts[it] }
			fun shorter(text: String) = text.take(text.length * 4 / 5).let { if (it.endsWith("…")) it else it.dropLast(1) + "…" }
			current = when (longest) {
				0 -> current.copy(content = shorter(current.content))
				1 -> current.copy(thinking = shorter(current.thinking))
				else -> current.copy(attachments = current.attachments.mapIndexed { i, a -> if (i == longest - 2) a.copy(content = shorter(a.content)) else a })
			}
		}
		return fields(chat, current)
	}

	/** the length of `json.dumps(value, separators=(",", ":"))` in Python (ensure_ascii) */
	fun size(value: Any?): Int = when (value) {
		null -> 4
		is String -> 2 + value.sumOf { c ->
			when {
				c == '"' || c == '\\' || c == '\n' || c == '\r' || c == '\t' || c == '\b' || c == '\u000C' -> 2
				c.code < 0x20 || c.code > 0x7f -> 6
				else -> 1
			}.toInt()
		}
		is Boolean -> if (value) 4 else 5
		is Number -> value.toString().length
		is Map<*, *> -> 2 + value.entries.sumOf { size(it.key.toString()) + 1 + size(it.value) } + (value.size - 1).coerceAtLeast(0)
		is Iterable<*> -> { val list = value.toList(); 2 + list.sumOf { size(it) } + (list.size - 1).coerceAtLeast(0) }
		else -> size(value.toString())
	}

	/** The records of the messages after [seq] (editing a message drops them). */
	fun after(chat: Chat, seq: Int): List<String> = chat.messages.filter { it.seq > seq }.map { messageId(chat.id, it.id) }

	/** Every record of a chat. */
	fun all(chat: Chat): List<String> = listOf(chatId(chat.id)) + chat.messages.map { messageId(chat.id, it.id) }

	/** The chats past the newest [MAX_CHATS]. */
	fun beyond(chats: List<Chat>): List<Chat> = chats.drop(MAX_CHATS)

	/**
	 * The conversation as the PC's `chat send` wants it: attached text as the
	 * launcher writes it (`<attached_file name="…">`), pictures as base64.
	 */
	fun request(messages: List<Message>, images: (Message) -> List<String> = { emptyList() }): List<Map<String, Any?>> =
		messages.filter { it.role == "user" || it.role == "assistant" }.mapNotNull { message ->
			val blocks = message.attachments.filter { !it.isImage && it.content.isNotEmpty() }.map { block(it.name, it.content) }
			val content = (listOf(message.content) + blocks).filter { it.isNotEmpty() }.joinToString("\n\n")
			val pictures = if (message.role == "user") images(message) else emptyList()
			if (content.isEmpty() && pictures.isEmpty()) return@mapNotNull null
			val out = linkedMapOf<String, Any?>("role" to message.role, "content" to content)
			if (pictures.isNotEmpty()) out["images"] = pictures.take(6)
			out
		}

	fun block(name: String, content: String) = "<attached_file name=\"${name.replace('"', '\'')}\">\n$content\n</attached_file>"
}
