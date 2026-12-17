package dev.pshell.core.phone

import dev.pshell.lib.ui.tr
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Intent
import dev.pshell.core.AskActivity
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
 * the buttons, or the reply field for a question with one text field. A
 * question with a form opens [dev.pshell.core.AskActivity] from its
 * notification. The answer is { action, values }.
 */
object Asks {
	class Ask(val id: String, val request: JsonObject, val pc: String = "") {
		val answer = CompletableDeferred<JsonObject>()
		val title get() = request["title"].str
		val body get() = request["body"].str
		val fields get() = request["fields"].list
		val actions get() = request["actions"].list

		/** one text field: answered in the notification */
		val reply: Boolean get() = isReply(fields)

		/** fields beyond one text field: answered in the form */
		val form: Boolean get() = fields.isNotEmpty() && !reply
	}

	fun isReply(fields: List<JsonElement>): Boolean = fields.size == 1 && fields[0]["type"].str.let { it == "text" || it.isEmpty() }

	/** open questions, newest last */
	val open = MutableStateFlow<List<Ask>>(emptyList())
	private var counter = 0
	private lateinit var app: App

	fun install(app: App) {
		this.app = app
		Phone.serve(app, "phone.ask", "ask") { link, request -> ask(request, link.peer.name) }
	}

	private suspend fun ask(request: JsonObject, pc: String): JsonElement {
		val ask = Ask("a${++counter}", request, pc)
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
		open.value.firstOrNull { it.id == id }?.answer?.completeExceptionally(LinkError("dismissed", tr("Dismissed on the phone")))
	}

	private fun notify(ask: Ask) {
		val code = ask.id.hashCode()
		val builder = Channels.builder(app, Channels.ASK)
			.setContentTitle(ask.title.ifEmpty { tr("Question from the PC") })
			.setContentText(ask.body)
			.setStyle(Notification.BigTextStyle().bigText(ask.body))
			.setCategory(Notification.CATEGORY_MESSAGE)
			.setOngoing(false)
			.setDeleteIntent(Channels.action(app, Actions.ASK_DISMISS, code) { putExtra("ask", ask.id) })
			.setContentIntent(PendingIntent.getActivity(
				app, code, Intent(app, AskActivity::class.java).putExtra("ask", ask.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
				PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
			))
		val fields = ask.fields
		if (ask.form) {
			// the fields want the form: a button here would answer them empty
		} else if (ask.reply) {
			val label = fields[0]["label"].str.ifEmpty { tr("Answer") }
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
