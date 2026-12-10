package dev.pshell.core.phone

import android.app.NotificationManager
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.pshell.core.App
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** Buttons and reply fields of the link's own notifications end up here. */
class Actions : BroadcastReceiver() {
	override fun onReceive(context: Context, intent: Intent) {
		val app = context.applicationContext as App
		val manager = context.getSystemService(NotificationManager::class.java)
		val id = intent.getIntExtra("id", 0)
		val pc = intent.getStringExtra("pc").orEmpty()
		val typed = RemoteInput.getResultsFromIntent(intent)?.getCharSequence("text")?.toString()
		fun call(action: String, vararg args: Pair<String, JsonPrimitive>, quiet: Boolean = false) =
			Phone.run(app, pc, "notifications", action, JsonObject(mapOf("id" to JsonPrimitive(id), *args)), quiet)
		when (intent.action) {
			PC_ACT -> {
				call("act", "action" to JsonPrimitive(intent.getStringExtra("action")))
				manager.cancel(PcNotifications.TAG, intent.getIntExtra("place", id))
			}
			PC_REPLY -> {
				if (!typed.isNullOrBlank()) call("reply", "text" to JsonPrimitive(typed))
				manager.cancel(PcNotifications.TAG, intent.getIntExtra("place", id))
			}
			PC_DISMISS -> call("dismiss", quiet = true)
			ASK_ANSWER -> Asks.answer(intent.getStringExtra("ask").orEmpty(), action = intent.getStringExtra("action"), text = typed)
			ASK_DISMISS -> Asks.dismiss(intent.getStringExtra("ask").orEmpty())
			FIND_STOP -> Finder.stop(context)
			MEDIA_TOGGLE -> Phone.run(app, "", "media", "playPause")
			MEDIA_NEXT -> Phone.run(app, "", "media", "next")
			MEDIA_PREVIOUS -> Phone.run(app, "", "media", "previous")
		}
	}

	companion object {
		const val PC_ACT = "dev.pshell.core.PC_ACT"
		const val PC_REPLY = "dev.pshell.core.PC_REPLY"
		const val PC_DISMISS = "dev.pshell.core.PC_DISMISS"
		const val ASK_ANSWER = "dev.pshell.core.ASK_ANSWER"
		const val ASK_DISMISS = "dev.pshell.core.ASK_DISMISS"
		const val FIND_STOP = "dev.pshell.core.FIND_STOP"
		const val MEDIA_TOGGLE = "dev.pshell.core.MEDIA_TOGGLE"
		const val MEDIA_NEXT = "dev.pshell.core.MEDIA_NEXT"
		const val MEDIA_PREVIOUS = "dev.pshell.core.MEDIA_PREVIOUS"
	}
}
