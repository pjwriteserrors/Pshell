package dev.pshell.smarthome.widget

import dev.pshell.lib.ui.tr
import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.pshell.lib.link.CoreConnection
import dev.pshell.smarthome.App
import dev.pshell.smarthome.MainActivity
import dev.pshell.smarthome.R
import dev.pshell.smarthome.data.Notice
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Core's notices (washer done, vacuum stuck, a plug drawing too much, a
 * vacuum's care note of Home Assistant) as notifications, each once (by its
 * id); the printer's go to the Printer app. A tap opens the
 * device. Core has no push to the phone: the app hears them on its event
 * socket while it runs and asks for them every 15 minutes ([RefreshWorker]).
 */
object Notify {
	const val DEVICES = "devices"
	const val ALERTS = "alerts"

	/** on the alerts channel (sound, heads-up) */
	private val URGENT = setOf("plug_alert")

	/** the switches of Settings › Notifications */
	const val WASHER = "notify-washer"
	const val VACUUM = "notify-vacuum"

	fun enabled(context: Context, key: String): Boolean = context.getSharedPreferences("smarthome-notify", Context.MODE_PRIVATE).getBoolean(key, true)

	fun enable(context: Context, key: String, on: Boolean) {
		context.getSharedPreferences("smarthome-notify", Context.MODE_PRIVATE).edit().putBoolean(key, on).apply()
	}

	private fun wanted(context: Context, notice: Notice): Boolean = when (notice.kind) {
		"washer_done" -> enabled(context, WASHER)
		"vacuum_stuck", "vacuum_care" -> enabled(context, VACUUM)
		else -> true
	}

	fun channels(context: Context) {
		val manager = context.getSystemService(NotificationManager::class.java) ?: return
		manager.createNotificationChannel(NotificationChannel(DEVICES, tr("Devices"), NotificationManager.IMPORTANCE_DEFAULT))
		manager.createNotificationChannel(NotificationChannel(ALERTS, tr("Plug alerts"), NotificationManager.IMPORTANCE_HIGH))
	}

	/** where a notice's tap goes */
	fun page(notice: Notice): Pair<String, String> = when (notice.kind) {
		"washer_done" -> "washer" to notice.node
		"vacuum_stuck", "vacuum_care" -> "vacuum" to notice.node
		"plug_alert" -> "plug" to notice.node
		else -> "" to ""
	}

	fun show(context: Context, notices: List<Notice>) {
		if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
		val manager = context.getSystemService(NotificationManager::class.java) ?: return
		val prefs = context.getSharedPreferences("smarthome-notify", Context.MODE_PRIVATE)
		val told = prefs.getStringSet("told", emptySet()).orEmpty().toMutableSet()
		for (notice in notices) {
			if (notice.id.isEmpty() || notice.id in told || notice.kind in Notice.PRINTER) continue
			told += notice.id
			if (!wanted(context, notice)) continue
			val (page, node) = page(notice)
			val open = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
				.putExtra(MainActivity.EXTRA_PAGE, page).putExtra(MainActivity.EXTRA_NODE, node)
			val builder = Notification.Builder(context, if (notice.kind in URGENT) ALERTS else DEVICES)
				.setSmallIcon(R.drawable.ic_notification)
				.setContentTitle(notice.title)
				.setContentText(notice.text)
				.setAutoCancel(true)
				.setContentIntent(PendingIntent.getActivity(context, notice.id.hashCode(), open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
			manager.notify(notice.id.hashCode(), builder.build())
		}
		prefs.edit().putStringSet("told", told.toList().takeLast(200).toSet()).apply()
	}
}

/** Every 15 minutes: core's notices and the widgets. */
class RefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
	override suspend fun doWork(): Result {
		val app = applicationContext as App
		app.core.connect()
		withTimeoutOrNull(10_000) { app.core.status.first { it == CoreConnection.Status.Connected || it == CoreConnection.Status.Missing } }
		withTimeoutOrNull(30_000) { app.core.where.first { it.base != null } } ?: return Result.success()
		withTimeoutOrNull(30_000) { app.repo.refresh() }
		withTimeoutOrNull(30_000) { app.repo.fetchNotices() }?.let { Notify.show(app, it) }
		Widgets.update(app)
		return Result.success()
	}
}
