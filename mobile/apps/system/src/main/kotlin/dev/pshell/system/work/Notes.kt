package dev.pshell.system.work

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import dev.pshell.system.MainActivity
import dev.pshell.system.R
import dev.pshell.system.data.Alert

/** The task manager's alerts of every PC as notifications (topic `system` › tasks.alerts). */
object Notes {
	const val ALARMS = "alarms"

	fun channels(context: Context) {
		val manager = context.getSystemService(NotificationManager::class.java) ?: return
		manager.createNotificationChannel(NotificationChannel(ALARMS, context.getString(R.string.channel_alarms), NotificationManager.IMPORTANCE_HIGH))
	}

	fun alert(context: Context, pc: String, pcName: String, alert: Alert) {
		val manager = context.getSystemService(NotificationManager::class.java) ?: return
		if (!manager.areNotificationsEnabled()) return
		val open = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
			.putExtra(MainActivity.EXTRA_TAB, if (alert.kind == "heat" || alert.kind == "memory") MainActivity.TAB_MONITOR else MainActivity.TAB_TASKS)
			.putExtra(MainActivity.EXTRA_PC, pc)
		val tap = PendingIntent.getActivity(context, ("$pc|${alert.kind}").hashCode(), open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
		val title = alert.text.ifEmpty { alert.name }
		val note = NotificationCompat.Builder(context, ALARMS).setSmallIcon(R.drawable.ic_notification)
			.setContentTitle(title).setContentText(alert.detail).setSubText(pcName)
			.setStyle(NotificationCompat.BigTextStyle().bigText(alert.detail))
			.setCategory(NotificationCompat.CATEGORY_STATUS).setWhen(alert.at).setShowWhen(true)
			.setContentIntent(tap).setAutoCancel(true).build()
		// one notification per PC and kind: a new heat alert replaces the last
		manager.notify(("$pc|${alert.kind}").hashCode(), note)
	}
}
