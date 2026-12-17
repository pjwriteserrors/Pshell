package dev.pshell.system.work

import dev.pshell.lib.ui.tr
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.link.AlarmPush
import dev.pshell.lib.link.AppPush
import dev.pshell.system.App
import dev.pshell.lib.ui.tr
import dev.pshell.system.MainActivity
import dev.pshell.system.R
import dev.pshell.system.data.Alert

/** The task manager's alerts of every PC as notifications (topic `system` › tasks.alerts). */
object Notes {
	const val ALARMS = "alarms"

	fun channels(context: Context) {
		val manager = context.getSystemService(NotificationManager::class.java) ?: return
		manager.createNotificationChannel(NotificationChannel(ALARMS, tr("Alarms of the PCs"), NotificationManager.IMPORTANCE_HIGH))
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

/**
 * A PC's alarm pushed through the base app (lib/link AlarmPush), posted like the ones [CheckWorker]
 * and the open app find in `system`, with the same "newer than the last seen of that PC".
 */
class AlarmReceiver : BroadcastReceiver() {
	override fun onReceive(context: Context, intent: Intent) {
		if (intent.action != AlarmPush.ACTION) return
		val pc = intent.getStringExtra(AppPush.PC).orEmpty().ifEmpty { return }
		val alert = Alert.of(parseJson(intent.getStringExtra(AppPush.DATA) ?: "{}"))
		if (alert.kind.isEmpty() || alert.at <= 0) return
		val app = context.applicationContext as App
		app.repo.alerts(pc, listOf(alert), intent.getStringExtra(AppPush.PC_NAME).orEmpty().ifEmpty { tr("PC") }, pushed = true)
	}
}
