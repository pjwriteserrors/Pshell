package dev.pshell.core.link

import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.str
import dev.pshell.lib.link.LinkError
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl

/**
 * The phone daemon's protocol (docs/mobile.md "Protocol"): JSON text frames
 * on one WebSocket: hello, sub, unsub, call, result and the phone's own
 * state and event out; hello, state, result, event, call and cancel in.
 */
object Protocol {
	const val VERSION = 1

	sealed interface Incoming {
		data class Hello(val name: String, val id: String, val addresses: List<String>) : Incoming
		data class State(val topic: String, val data: JsonElement?) : Incoming
		data class Result(val id: String, val ok: Boolean, val data: JsonElement?, val code: String, val message: String) : Incoming
		data class Event(val topic: String, val name: String, val data: JsonElement?) : Incoming
		data class Call(val id: JsonElement, val topic: String, val action: String, val args: JsonObject = JsonObject(emptyMap())) : Incoming
		data class Cancel(val id: String) : Incoming
	}

	private fun obj(vararg pairs: Pair<String, JsonElement>) = JsonObject(mapOf(*pairs)).toString()

	fun hello(name: String, model: String, android: Int) = obj(
		"type" to JsonPrimitive("hello"), "version" to JsonPrimitive(VERSION), "name" to JsonPrimitive(name),
		"model" to JsonPrimitive(model), "android" to JsonPrimitive(android), "app" to JsonPrimitive("netcore"),
	)

	fun sub(topics: Collection<String>) = obj("type" to JsonPrimitive("sub"), "topics" to JsonArray(topics.map(::JsonPrimitive)))

	fun unsub(topics: Collection<String>) = obj("type" to JsonPrimitive("unsub"), "topics" to JsonArray(topics.map(::JsonPrimitive)))

	fun call(id: String, topic: String, action: String, args: JsonObject, timeout: Int) = obj(
		"type" to JsonPrimitive("call"), "id" to JsonPrimitive(id), "topic" to JsonPrimitive(topic), "action" to JsonPrimitive(action),
		"args" to args, "timeout" to JsonPrimitive(timeout),
	)

	/** The answer to a call of the PC the app took (`phone.files receive`). */
	fun ok(id: JsonElement, data: JsonElement = JsonObject(emptyMap())) = obj("type" to JsonPrimitive("result"), "id" to id, "ok" to JsonPrimitive(true), "data" to data)

	/** A call from the PC the app does not take is answered at once, so nothing waits (the PC asks the next app). */
	fun unknownAction(id: JsonElement) = failed(id, "unknown-action", "")

	fun failed(id: JsonElement, code: String, message: String) = obj(
		"type" to JsonPrimitive("result"), "id" to id, "ok" to JsonPrimitive(false),
		"error" to JsonObject(mapOf("code" to JsonPrimitive(code), "message" to JsonPrimitive(message))),
	)

	/** A topic the phone owns (`phone.status`, `phone.handoff`), to every PC. */
	fun state(topic: String, data: JsonElement) = obj("type" to JsonPrimitive("state"), "topic" to JsonPrimitive(topic), "data" to data)

	/** Something that happened on the phone (`phone.notifications posted`, `phone.telephony call`). */
	fun event(topic: String, name: String, data: JsonElement) = obj(
		"type" to JsonPrimitive("event"), "topic" to JsonPrimitive(topic), "name" to JsonPrimitive(name), "data" to data,
	)

	fun decode(text: String): Incoming? {
		val message = runCatching { Json.parseToJsonElement(text) }.getOrNull() as? JsonObject ?: return null
		fun data() = message["data"]?.takeUnless { it is JsonNull }
		return when (message["type"].str) {
			"hello" -> Incoming.Hello(message["name"].str, message["id"].str, message["addresses"].list.map { it.str }.filter { it.isNotBlank() }.take(8))
			"state" -> Incoming.State(message["topic"].str, data())
			"result" -> Incoming.Result(message["id"].str, message["ok"].bool, data(), message["error"]["code"].str, message["error"]["message"].str)
			"event" -> Incoming.Event(message["topic"].str, message["name"].str, data())
			"call" -> message["id"]?.let { Incoming.Call(it, message["topic"].str, message["action"].str, message["args"] as? JsonObject ?: JsonObject(emptyMap())) }
			"cancel" -> Incoming.Cancel(message["id"].str)
			else -> null
		}
	}

	/** `https://<address>:<port>/`; an IPv6 address in brackets. */
	fun base(address: String, port: Int): HttpUrl =
		if (address.contains(':')) "https://[$address]:$port/".toHttpUrl() else "https://$address:$port/".toHttpUrl()

	fun linkUrl(address: String, port: Int): HttpUrl = base(address, port).newBuilder().addPathSegment("link").build()

	/** `PUT /upload/<name>`: the name is one path segment, every reserved character escaped. */
	fun uploadUrl(address: String, port: Int, name: String, query: Map<String, String> = emptyMap()): HttpUrl =
		base(address, port).newBuilder().addPathSegment("upload").addPathSegment(safeName(name)).apply {
			// only what the daemon reads: a folder's ticket, a shelf
			for ((key, value) in query) if (key in UPLOAD_QUERY && value.isNotEmpty()) addQueryParameter(key, value)
		}.build()

	val UPLOAD_QUERY = setOf("ticket", "shelf")

	/** What a file is called on the PC: no folders, not hidden, never empty. */
	fun safeName(name: String): String =
		name.substringAfterLast('/').substringAfterLast('\\').replace("\u0000", "").trim().trimStart('.').take(200).ifEmpty { "file" }
}
