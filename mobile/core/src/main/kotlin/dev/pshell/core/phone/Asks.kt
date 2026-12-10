package dev.pshell.core.phone

import android.app.Notification
import android.app.NotificationManager
import android.app.RemoteInput
import dev.pshell.core.App
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.str
import dev.pshell.lib.link.LinkError
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

/**
 * Questions the PC asks the phone (`phone.ask`, scripts/phone/ask): a title,
 * a text, buttons, and fields to fill in, answered inside the notification –
 * the buttons, or the reply field for a question with one text field. The
 * answer is { action, values }. A form of several fields has no screen here
 * yet: its buttons answer it with the fields left empty.
 */
object Asks {
	class Ask(val id: String, val request: JsonObject) {
		val answer = CompletableDeferred<JsonObject>()
		val title get() = request["title"].str
		val body get() = request["body"].str
		val fields get() = request["fields"].list
		val actions get() = request["actions"].list
	}

	/** open questions, newest last */
	val open = MutableStateFlow<List<Ask>>(emptyList())
	private var counter = 0
	private lateinit var app: App

	fun install(app: App) {
		this.app = app
		Phone.serve(app, "phone.ask", "ask") { _, request -> ask(request) }
	}

	private suspend fun ask(request: JsonObject): JsonElement {
		val ask = Ask("a${++counter}", request)
		open.value = open.value + ask
		notify(ask)
		val seconds = request["timeout"].long.takeIf { it > 0 } ?: 600
		try {
			return withTimeoutOrNull(seconds * 1000L) { ask.answer.await() } ?: throw LinkError("timeout", "Nobody answered")
		} finally {
			open.value = open.value - ask
			app.getSystemService(NotificationManager::class.java).cancel("ask", ask.id.hashCode())
		}
	}

	fun answer(id: String, action: String? = null, text: String? = null, values: Map<String, Any?> = emptyMap()) {
		val ask = open.value.firstOrNull { it.id == id } ?: return
		val filled = values.toMutableMap()
		// the notification's reply field answers the only text field
		if (text != null) ask.fields.firstOrNull()?.let { filled[it["id"].str] = text }
		ask.answer.complete(json("action" to (action ?: ask.actions.firstOrNull()?.get("id").str.ifEmpty { "ok" }), "values" to filled))
	}

	fun dismiss(id: String) {
		open.value.firstOrNull { it.id == id }?.answer?.completeExceptionally(LinkError("dismissed", "Dismissed on the phone"))
	}

	private fun notify(ask: Ask) {
		val code = ask.id.hashCode()
		val builder = Channels.builder(app, Channels.ASK)
			.setContentTitle(ask.title.ifEmpty { "Question from the PC" })
			.setContentText(ask.body)
			.setStyle(Notification.BigTextStyle().bigText(ask.body))
			.setCategory(Notification.CATEGORY_MESSAGE)
			.setOngoing(false)
			.setDeleteIntent(Channels.action(app, Actions.ASK_DISMISS, code) { putExtra("ask", ask.id) })
		val fields = ask.fields
		val single = fields.size == 1 && fields[0]["type"].str.let { it == "text" || it.isEmpty() }
		if (single) {
			val label = fields[0]["label"].str.ifEmpty { "Answer" }
			builder.addAction(
				Notification.Action.Builder(null, label, Channels.action(app, Actions.ASK_ANSWER, code + 1) { putExtra("ask", ask.id) })
					.addRemoteInput(RemoteInput.Builder("text").setLabel(label).build())
					.build(),
			)
		} else {
			val actions = ask.actions.ifEmpty { listOf(json("id" to "ok", "label" to "OK")) }
			actions.take(3).forEachIndexed { index, action ->
				builder.addAction(Notification.Action.Builder(null, action["label"].str, Channels.action(app, Actions.ASK_ANSWER, code + 1 + index) {
					putExtra("ask", ask.id)
					putExtra("action", action["id"].str)
				}).build())
			}
		}
		app.getSystemService(NotificationManager::class.java).notify("ask", code, builder.build())
	}
}
