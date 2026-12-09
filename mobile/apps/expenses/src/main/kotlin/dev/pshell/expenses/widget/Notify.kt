package dev.pshell.expenses.widget

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.pshell.expenses.App
import dev.pshell.expenses.MainActivity
import dev.pshell.expenses.R
import dev.pshell.expenses.data.Calc
import dev.pshell.lib.link.CoreConnection
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.LocalTime

/**
 * A payment coming up (the entry's reminder, days before) and a notice
 * period running out (two weeks before the last day), each once, from 9:00.
 * Core tells the PCs the same through its events `expense_due` and
 * `expense_notice`; on the phone only this app tells, from the overview it
 * has (the base app's reminders list them, read only, without a
 * notification). The level of the reminders' source `expenses` counts:
 * quiet tells nothing, important comes as a heads-up.
 */
object Notify {
	const val DUE = "due"
	const val NOTICE = "notice"
	const val DUE_HIGH = "due-high"

	fun channels(context: Context) {
		val manager = context.getSystemService(NotificationManager::class.java) ?: return
		manager.createNotificationChannel(NotificationChannel(DUE, context.getString(R.string.channel_due), NotificationManager.IMPORTANCE_DEFAULT))
		manager.createNotificationChannel(NotificationChannel(NOTICE, context.getString(R.string.channel_notice), NotificationManager.IMPORTANCE_HIGH))
		manager.createNotificationChannel(NotificationChannel(DUE_HIGH, context.getString(R.string.channel_due), NotificationManager.IMPORTANCE_HIGH).apply { description = "important" })
	}

	@Synchronized
	fun check(context: Context, now: LocalTime = LocalTime.now()) {
		val app = context.applicationContext as App
		if (now.hour < 9) return
		val level = app.repo.level.value
		if (level == "quiet") return
		if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
		val manager = context.getSystemService(NotificationManager::class.java) ?: return
		val prefs = context.getSharedPreferences("expenses-notify", Context.MODE_PRIVATE)
		val told = prefs.getStringSet("told", emptySet()).orEmpty().toMutableSet()
		val alerts = Calc.alerts(app.repo.overview.value, LocalDate.now(), told)
		if (alerts.isEmpty()) return
		for (alert in alerts) {
			told += alert.key
			val open = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
				.putExtra(MainActivity.EXTRA_GROUP, alert.group).putExtra(MainActivity.EXTRA_ITEM, alert.item)
			val channel = if (alert.notice) NOTICE else if (level == "important" || level == "fullscreen") DUE_HIGH else DUE
			val notification = Notification.Builder(context, channel)
				.setSmallIcon(R.drawable.ic_notification)
				.setContentTitle(alert.title)
				.setContentText(alert.text)
				.setAutoCancel(true)
				.setContentIntent(PendingIntent.getActivity(context, alert.key.hashCode(), open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
				.build()
			manager.notify(alert.key.hashCode(), notification)
		}
		// the keys end in their day: forgotten two months after it
		val keep = told.filter { key -> dev.pshell.expenses.data.day(key.substringAfterLast('|'))?.isAfter(LocalDate.now().minusDays(60)) ?: false }.toSet()
		prefs.edit().putStringSet("told", keep).apply()
	}
}

/** Every 15 minutes: the overview, the widgets, what is to be told. */
class RefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
	override suspend fun doWork(): Result {
		val app = applicationContext as App
		app.core.connect()
		withTimeoutOrNull(10_000) { app.core.status.first { it == CoreConnection.Status.Connected || it == CoreConnection.Status.Missing } }
		withTimeoutOrNull(30_000) { app.core.where.first { it.base != null } } ?: run {
			Widgets.update(app)
			return Result.success()
		}
		withTimeoutOrNull(30_000) { app.repo.refresh() }
		Widgets.update(app)
		Notify.check(app)
		return Result.success()
	}
}
