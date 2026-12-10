package dev.pshell.core.phone

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import dev.pshell.core.R

/** The notification channels of the phone link, and the ids its own notifications use. */
object Channels {
	const val LINK = "link"
	const val PC = "pc"
	const val ASK = "ask"
	const val FILES = "files"
	const val LINKS = "links"
	const val FIND = "find"
	const val MEDIA = "media"

	const val ID_LINK = 1
	const val ID_MEDIA = 2
	const val ID_FIND = 10

	fun create(context: Context) {
		val manager = context.getSystemService(NotificationManager::class.java)
		fun channel(id: String, name: String, importance: Int, badge: Boolean = true) =
			manager.createNotificationChannel(NotificationChannel(id, name, importance).apply { setShowBadge(badge) })
		channel(LINK, "Connection", NotificationManager.IMPORTANCE_MIN, badge = false)
		channel(PC, "Notifications of the PC", NotificationManager.IMPORTANCE_HIGH)
		channel(ASK, "Questions of the PC", NotificationManager.IMPORTANCE_HIGH)
		channel(FILES, "Files", NotificationManager.IMPORTANCE_LOW)
		channel(LINKS, "Links and text of the PC", NotificationManager.IMPORTANCE_HIGH)
		channel(FIND, "Find my phone", NotificationManager.IMPORTANCE_HIGH)
		channel(MEDIA, "Media on the PC", NotificationManager.IMPORTANCE_LOW, badge = false)
	}

	fun builder(context: Context, channel: String): Notification.Builder =
		Notification.Builder(context, channel).setSmallIcon(R.drawable.ic_stat).setShowWhen(true)

	/** A broadcast to [Actions], carrying what was pressed. */
	fun action(context: Context, name: String, code: Int, fill: Intent.() -> Unit = {}): PendingIntent =
		PendingIntent.getBroadcast(
			context, code,
			Intent(context, Actions::class.java).setAction(name).apply(fill),
			// a reply field writes its text into the intent, so it must stay mutable
			PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE,
		)
}
