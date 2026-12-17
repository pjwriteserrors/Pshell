package dev.pshell.core.ideas

import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.pshell.core.App
import kotlinx.coroutines.launch

/** "Revise" typed into a mockup's notification: a new version with that note. */
class IdeaReceiver : BroadcastReceiver() {
	override fun onReceive(context: Context, intent: Intent) {
		if (intent.action != REVISE) return
		val id = intent.getStringExtra(ID) ?: return
		val note = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(NOTE)?.toString()?.trim().orEmpty()
		val ideas = (context.applicationContext as App).ideas
		ideas.cancelNotification(id)
		if (note.isEmpty()) return
		val pending = goAsync()
		ideas.requestMockup(id, note)
		ideas.scope.launch {
			try {
				ideas.sync().join()
			} finally {
				pending.finish()
			}
		}
	}

	companion object {
		const val REVISE = "dev.pshell.core.IDEA_REVISE"
		const val ID = "id"
		const val NOTE = "note"
	}
}
