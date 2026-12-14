package dev.pshell.calendar.alarm

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.pshell.calendar.App
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import dev.pshell.lib.core.get
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * netcore passes on core's reminder events from its presence socket
 * (pcore events.py QUIET_KINDS), also while this app is not running: a fired
 * reminder shows at once, and the list is fetched again so the phone's own
 * alarm is set for one made on the PC a minute ahead.
 */
class ReminderWake : BroadcastReceiver() {
	override fun onReceive(context: Context, intent: Intent) {
		val event = parseJson(intent.getStringExtra(EXTRA_EVENT).orEmpty())
		val app = context.applicationContext as? App ?: return
		val pending = goAsync()
		if (event["type"].str == "reminder") Alarms.event(event)
		app.repo.scope.launch {
			try {
				withTimeoutOrNull(8_000) { runCatching { app.repo.refreshReminders() } }
				if (event["type"].str != "reminder") Alarms.event(event)
			} finally {
				pending.finish()
			}
		}
	}

	companion object {
		const val ACTION = "dev.pshell.action.REMINDERS"
		const val EXTRA_EVENT = "event"
	}
}
