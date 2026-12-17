package dev.pshell.core.phone

import dev.pshell.lib.ui.tr
import dev.pshell.core.App
import dev.pshell.core.link.PcLink
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The phone's side of the PC link, moved over from the old app (docs/mobile.md):
 * what the PCs ask of the phone (unlock, ask, find, notifications, calls,
 * files, handoff), what the phone tells them, and what it shows of them.
 * The handlers are installed with the app, the rest runs in [LinkService].
 */
object Phone {
	fun install(app: App) {
		PhoneSettings.install(app)
		ClipHistory.install(app)
		Channels.create(app)
		Legacy.watch(app)
		Unlocks.install(app)
		Asks.install(app)
		Finder.install(app)
		PhoneNotificationListener.install(app)
		MutedApps.install(app)
		Telephony.install(app)
		PhoneMedia.install(app)
		Received.install(app)
		Handoff.install(app)
	}

	/**
	 * Answers a PC's call – unless the old app is still installed: then it is
	 * `unknown-action` and the PC asks the old app ([Legacy]).
	 */
	fun serve(app: App, topic: String, action: String, handler: suspend (PcLink, JsonObject) -> JsonElement) {
		app.links.handle(topic, action) { link, args -> if (Legacy.active) null else handler(link, args) }
	}

	/** The PC of [id], or the one in front ("" or gone) while it is linked. */
	fun pc(app: App, id: String = ""): PcLink? =
		(if (id.isEmpty()) null else app.links.link(id)?.takeIf { it.linked }) ?: app.links.preferred(onlyLinked = true)

	/** A call whose answer nobody waits for; a failure is shown once. */
	fun run(app: App, pc: String, topic: String, action: String, args: JsonObject = JsonObject(emptyMap()), quiet: Boolean = false) {
		app.links.scope.launch {
			val link = pc(app, pc) ?: return@launch if (!quiet) app.say(tr("Not connected")) else Unit
			try {
				link.call(topic, action, args)
			} catch (error: kotlinx.coroutines.CancellationException) {
				throw error
			} catch (error: Exception) {
				if (!quiet) app.say(app.links.describe(error))
			}
		}
	}
}

/** JSON from Kotlin values, as the old app's `json(…)`. */
fun json(vararg pairs: Pair<String, Any?>): JsonObject = JsonObject(pairs.associate { (key, value) -> key to element(value) })

fun element(value: Any?): JsonElement = when (value) {
	null -> JsonNull
	is JsonElement -> value
	is String -> JsonPrimitive(value)
	is Number -> JsonPrimitive(value)
	is Boolean -> JsonPrimitive(value)
	is Map<*, *> -> JsonObject(value.entries.associate { (key, item) -> key.toString() to element(item) })
	is Iterable<*> -> JsonArray(value.map(::element))
	is Array<*> -> JsonArray(value.map(::element))
	else -> JsonPrimitive(value.toString())
}
