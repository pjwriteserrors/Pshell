package dev.pshell.health.watch

import android.app.RemoteInput
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** The phone's notifications, for the watch (Forward), and its media sessions (Duties.music). */
class Listener : NotificationListenerService() {
	override fun onListenerConnected() {
		instance = this
	}

	override fun onListenerDisconnected() {
		if (instance === this) instance = null
	}

	override fun onNotificationPosted(sbn: StatusBarNotification, rankingMap: RankingMap?) {
		val ranking = rankingMap?.let { map -> Ranking().takeIf { map.getRanking(sbn.key, it) } }
		runCatching { Forward.posted(sbn, ranking) }
	}

	override fun onNotificationRemoved(sbn: StatusBarNotification) {
		runCatching { Forward.removed(sbn) }
	}

	/** A reply from the watch: into the notification's first action that takes text. */
	fun reply(key: String, text: String) {
		val sbn = activeNotifications?.firstOrNull { it.key == key } ?: return
		val action = sbn.notification.actions.orEmpty().firstOrNull { !it.remoteInputs.isNullOrEmpty() } ?: return
		val inputs = action.remoteInputs
		val intent = Intent()
		RemoteInput.addResultsToIntent(inputs, intent, Bundle().apply { inputs.forEach { putCharSequence(it.resultKey, text) } })
		action.actionIntent.send(this, 0, intent)
	}

	companion object {
		@Volatile var instance: Listener? = null

		fun enabled(context: Context): Boolean =
			Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty()
				.contains(ComponentName(context, Listener::class.java).flattenToString())
	}
}
