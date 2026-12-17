package dev.pshell.calendar.alarm

import dev.pshell.lib.ui.Lang
import dev.pshell.lib.ui.tr
import android.app.AlarmManager
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.RingtoneManager
import android.os.Build
import dev.pshell.calendar.R
import dev.pshell.calendar.data.Reminder
import dev.pshell.calendar.data.Text
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** Notifications, alarms and their buttons for reminders: one channel per level (quiet has none). */
object Notices {
	const val NORMAL = "reminders"
	const val IMPORTANT = "reminders_important"
	const val ALARM = "reminders_alarm"
	private const val TAG = "reminder"

	const val FIRE = "dev.pshell.calendar.REMINDER_FIRE"
	const val ESCALATE = "dev.pshell.calendar.REMINDER_ESCALATE"
	const val DONE = "dev.pshell.calendar.REMINDER_DONE"
	const val SNOOZE = "dev.pshell.calendar.REMINDER_SNOOZE"
	const val NETWORK = "dev.pshell.calendar.NETWORK"

	fun channels(context: Context) {
		val manager = context.getSystemService(NotificationManager::class.java)
		manager.createNotificationChannel(NotificationChannel(NORMAL, tr("Reminders"), NotificationManager.IMPORTANCE_DEFAULT))
		manager.createNotificationChannel(NotificationChannel(IMPORTANT, tr("Important reminders"), NotificationManager.IMPORTANCE_HIGH).apply {
			enableVibration(true)
		})
		manager.createNotificationChannel(NotificationChannel(ALARM, tr("Reminder alarms"), NotificationManager.IMPORTANCE_HIGH).apply {
			setSound(RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM), AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
			enableVibration(true)
			vibrationPattern = longArrayOf(0, 600, 400, 600, 400, 600)
			setBypassDnd(true)
			lockscreenVisibility = Notification.VISIBILITY_PUBLIC
		})
	}

	fun exactAllowed(context: Context): Boolean =
		Build.VERSION.SDK_INT < 31 || context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

	private fun code(vararg parts: Any) = parts.joinToString(":").hashCode()

	private fun receiver(context: Context, action: String, id: String, occurrence: Long, fill: Intent.() -> Unit = {}) =
		Intent(context, AlarmReceiver::class.java).setAction(action).putExtra("id", id).putExtra("occurrence", occurrence).apply(fill)

	fun alertIntent(context: Context, id: String, occurrence: Long): Intent =
		Intent(context, AlarmActivity::class.java)
			.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION or Intent.FLAG_ACTIVITY_CLEAR_TOP)
			.putExtra("id", id).putExtra("occurrence", occurrence)

	/** "Today 09:00", "Tomorrow 09:00", "Fri 09:00", "Dec 24 09:00" */
	fun whenText(occurrence: Long, allDay: Boolean = false, zone: ZoneId = ZoneId.systemDefault(), today: LocalDate = LocalDate.now(zone)): String {
		val at = Instant.ofEpochSecond(occurrence).atZone(zone).toLocalDateTime()
		return Text.dayTime(at, allDay, today).replaceFirstChar { it.uppercase() }
	}

	fun show(context: Context, reminder: Entry, shown: Dedupe.Shown, alert: Boolean) {
		val level = shown.level
		if (level == "quiet") return
		val manager = context.getSystemService(NotificationManager::class.java)
		val id = reminder.id
		val occurrence = shown.occurrence
		val open = PendingIntent.getActivity(context, code("open", id), alertIntent(context, id, occurrence), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
		fun action(label: String, action: String, snooze: String = "") = Notification.Action.Builder(
			Icon.createWithResource(context, R.drawable.ic_notification), label,
			PendingIntent.getBroadcast(context, code(action, id, snooze), receiver(context, action, id, occurrence) { putExtra("snooze", snooze) }, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT),
		).build()
		val channel = when (level) { "fullscreen" -> ALARM; "important" -> IMPORTANT; else -> NORMAL }
		val timed = reminder.trigger == "time" || shown.escalated
		val text = listOf(if (timed) whenText(occurrence, reminder.allDay) else "", reminder.note).filter { it.isNotEmpty() }.joinToString(" · ")
		val builder = Notification.Builder(context, channel)
			.setSmallIcon(R.drawable.ic_notification)
			.setContentTitle(reminder.title)
			.setContentText(text)
			.setStyle(Notification.BigTextStyle().bigText(text))
			.setContentIntent(open)
			.setOnlyAlertOnce(!alert)
			.setCategory(if (level == "fullscreen") Notification.CATEGORY_ALARM else Notification.CATEGORY_REMINDER)
			.addAction(action(tr("Done"), DONE))
			.addAction(action(Snooze.Minutes5.label, SNOOZE, Snooze.Minutes5.name))
			.addAction(action(Snooze.Hour.label, SNOOZE, Snooze.Hour.name))
		if (timed) builder.setWhen(occurrence * 1000).setShowWhen(true)
		else builder.setShowWhen(false).setSubText(Reminder.triggerText(reminder.trigger).let { if (Lang.de) it else it.lowercase() })
		when (level) {
			"normal" -> builder.setAutoCancel(true)
			"important" -> builder.setOngoing(true)
			"fullscreen" -> builder.setOngoing(true).setFullScreenIntent(open, true).setVisibility(Notification.VISIBILITY_PUBLIC)
		}
		val notification = builder.build()
		// rings until answered
		if (level == "fullscreen") notification.flags = notification.flags or Notification.FLAG_INSISTENT
		runCatching { manager.notify(TAG, id.hashCode(), notification) }
		// over the screen at once while the phone is in use; the full-screen intent covers the rest
		if (level == "fullscreen" && alert) runCatching { context.startActivity(alertIntent(context, id, occurrence)) }
	}

	fun cancel(context: Context, id: String) {
		context.getSystemService(NotificationManager::class.java).cancel(TAG, id.hashCode())
	}

	// ── alarms ─────────────────────────────────────────────────────────────
	private fun firePending(context: Context, id: String, occurrence: Long, flags: Int) =
		PendingIntent.getBroadcast(context, code("fire", id), receiver(context, FIRE, id, occurrence), PendingIntent.FLAG_IMMUTABLE or flags)

	fun setAlarm(context: Context, due: Schedule.Due, level: String) {
		val alarms = context.getSystemService(AlarmManager::class.java)
		val pending = firePending(context, due.id, due.occurrence, PendingIntent.FLAG_UPDATE_CURRENT)
		val at = due.at * 1000
		if (!exactAllowed(context)) return alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
		if (level == "fullscreen") {
			val show = PendingIntent.getActivity(context, code("show", due.id), alertIntent(context, due.id, due.occurrence), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
			alarms.setAlarmClock(AlarmManager.AlarmClockInfo(at, show), pending)
		} else alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pending)
	}

	fun unsetAlarm(context: Context, id: String) {
		firePending(context, id, 0, PendingIntent.FLAG_NO_CREATE)?.let { context.getSystemService(AlarmManager::class.java).cancel(it) }
	}

	fun setEscalation(context: Context, id: String, occurrence: Long, at: Long) {
		val alarms = context.getSystemService(AlarmManager::class.java)
		val pending = PendingIntent.getBroadcast(context, code("escalate", id), receiver(context, ESCALATE, id, occurrence), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
		if (exactAllowed(context)) alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at * 1000, pending)
		else alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at * 1000, pending)
	}

	fun unsetEscalation(context: Context, id: String) {
		PendingIntent.getBroadcast(context, code("escalate", id), receiver(context, ESCALATE, id, 0), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_NO_CREATE)
			?.let { context.getSystemService(AlarmManager::class.java).cancel(it) }
	}

	/** Networks coming and going, also while the app is not running: arriving home and leaving it. */
	fun networkPending(context: Context): PendingIntent =
		PendingIntent.getBroadcast(context, code("network"), Intent(context, AlarmReceiver::class.java).setAction(NETWORK), PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
}

enum class Snooze {
	Minutes5, Hour, Tomorrow, Pc;

	val label: String get() = when (this) {
		Minutes5 -> tr("5 min")
		Hour -> tr("1 h")
		Tomorrow -> tr("Tomorrow")
		Pc -> tr("At PC")
	}
}

/** Alarms, notification buttons, networks, and what makes the alarms be set again (boot, update, time, time zone, the exact alarm permission). */
class AlarmReceiver : BroadcastReceiver() {
	override fun onReceive(context: Context, intent: Intent) {
		val id = intent.getStringExtra("id").orEmpty()
		val occurrence = intent.getLongExtra("occurrence", 0)
		val done = goAsync()
		CoroutineScope(Dispatchers.Main.immediate).launch {
			try {
				when (intent.action) {
					Notices.FIRE -> Alarms.alarm(id, occurrence)
					Notices.ESCALATE -> Alarms.escalate(id, occurrence)
					Notices.DONE -> Alarms.ack(id, occurrence.takeIf { it > 0 })
					Notices.SNOOZE -> Alarms.snooze(id, runCatching { Snooze.valueOf(intent.getStringExtra("snooze").orEmpty()) }.getOrDefault(Snooze.Minutes5))
					Notices.NETWORK -> Alarms.networks(settle = 4_000)
					else -> Alarms.reschedule()
				}
				// what waits for core, while the process is sure to live
				withTimeoutOrNull(5_000) { Alarms.flush() }
			} finally {
				done.finish()
			}
		}
	}
}
