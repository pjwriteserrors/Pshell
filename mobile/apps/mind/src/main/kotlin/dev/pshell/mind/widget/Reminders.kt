package dev.pshell.mind.widget

import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import dev.pshell.mind.MainActivity
import dev.pshell.mind.R
import dev.pshell.mind.data.Slot
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * The morning and evening reminder: an inexact alarm at the chosen time, a
 * notification that says nothing but "Time to check in" (also on the lock
 * screen), none when that check-in is done already.
 */
class Reminders : BroadcastReceiver() {
	override fun onReceive(context: Context, intent: Intent) {
		val slot = Slot.entries.firstOrNull { it.name == intent.getStringExtra("slot") } ?: return
		val prefs = context.getSharedPreferences("mind-app", Context.MODE_PRIVATE)
		val done = prefs.getString("done-${slot.name}", null) == LocalDate.now().toString()
		if (!done && prefs.getBoolean("on-${slot.name}", true)) notify(context)
		schedule(context)
	}

	companion object {
		private const val CHANNEL = "checkin"

		fun open(context: Context, code: Int): PendingIntent = PendingIntent.getActivity(
			context, code, Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_CHECKIN, true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
			PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
		)

		private fun notify(context: Context) {
			val manager = context.getSystemService(NotificationManager::class.java) ?: return
			manager.createNotificationChannel(NotificationChannel(CHANNEL, context.getString(R.string.channel_checkin), NotificationManager.IMPORTANCE_DEFAULT))
			val notification = Notification.Builder(context, CHANNEL)
				.setSmallIcon(R.drawable.ic_notification)
				.setContentTitle("Time to check in")
				.setContentIntent(open(context, 1))
				.setAutoCancel(true)
				.setVisibility(Notification.VISIBILITY_PUBLIC)
				.build()
			runCatching { manager.notify(1, notification) }
		}

		fun schedule(context: Context) {
			val prefs = context.getSharedPreferences("mind-app", Context.MODE_PRIVATE)
			val alarms = context.getSystemService(AlarmManager::class.java) ?: return
			for (slot in Slot.entries) {
				val pending = PendingIntent.getBroadcast(
					context, slot.ordinal, Intent(context, Reminders::class.java).putExtra("slot", slot.name),
					PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
				)
				alarms.cancel(pending)
				if (!prefs.getBoolean("on-${slot.name}", true)) continue
				val time = runCatching { LocalTime.parse(prefs.getString("time-${slot.name}", null) ?: if (slot == Slot.Morning) "08:30" else "21:30") }
					.getOrDefault(LocalTime.of(if (slot == Slot.Morning) 8 else 21, 30))
				var next = ZonedDateTime.now(ZoneId.systemDefault()).with(time).withSecond(0).withNano(0)
				if (!next.isAfter(ZonedDateTime.now())) next = next.plusDays(1)
				alarms.setWindow(AlarmManager.RTC_WAKEUP, next.toInstant().toEpochMilli(), 10 * 60_000L, pending)
			}
		}
	}
}

/** After a restart or an update the alarms are gone: set again. */
class Boot : BroadcastReceiver() {
	override fun onReceive(context: Context, intent: Intent) = Reminders.schedule(context)
}

/** The widget: the check-in button and nothing else, so the home screen shows no mood. */
class CheckInWidget : AppWidgetProvider() {
	override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
		val views = RemoteViews(context.packageName, R.layout.widget_checkin)
		views.setOnClickPendingIntent(R.id.root, Reminders.open(context, 2))
		manager.updateAppWidget(ids, views)
	}
}
