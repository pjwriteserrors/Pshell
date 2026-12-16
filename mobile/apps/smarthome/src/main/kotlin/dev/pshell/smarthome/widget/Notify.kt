package dev.pshell.smarthome.widget

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.pshell.lib.link.CoreConnection
import dev.pshell.smarthome.App
import dev.pshell.smarthome.MainActivity
import dev.pshell.smarthome.R
import dev.pshell.smarthome.data.MeterEntry
import dev.pshell.smarthome.data.Notice
import dev.pshell.smarthome.data.jsonOf
import dev.pshell.smarthome.data.loadSpool
import dev.pshell.smarthome.data.refreshFilament
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Core's notices (washer done, vacuum stuck, print done or failed, a plug
 * drawing too much, a vacuum's care note of Home Assistant, a spool swap soon or waiting, filament low) as notifications, each once (by its id); a tap opens the
 * device. Core has no push to the phone: the app hears them on its event
 * socket while it runs and asks for them every 15 minutes ([RefreshWorker]).
 */
object Notify {
	const val DEVICES = "devices"
	const val ALERTS = "alerts"
	const val KEY_KWH = "kwh"
	const val METER_ID = 0x6d657472

	/** on the alerts channel (sound, heads-up) */
	private val URGENT = setOf("plug_alert", "spool_swap", "spool_swap_soon")

	fun channels(context: Context) {
		val manager = context.getSystemService(NotificationManager::class.java) ?: return
		manager.createNotificationChannel(NotificationChannel(DEVICES, context.getString(R.string.channel_devices), NotificationManager.IMPORTANCE_DEFAULT))
		manager.createNotificationChannel(NotificationChannel(ALERTS, context.getString(R.string.channel_alerts), NotificationManager.IMPORTANCE_HIGH))
	}

	/** where a notice's tap goes */
	fun page(notice: Notice): Pair<String, String> = when (notice.kind) {
		"washer_done" -> "washer" to notice.node
		"vacuum_stuck", "vacuum_care" -> "vacuum" to notice.node
		"print_done", "print_failed" -> "printer" to ""
		"spool_swap_soon" -> "printer" to ""
		"spool_swap" -> "printer" to "load"
		"filament_low" -> "printer" to "filament"
		"plug_alert" -> "plug" to notice.node
		"meter_due" -> "reading" to ""
		else -> "" to ""
	}

	fun show(context: Context, notices: List<Notice>) {
		if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
		val manager = context.getSystemService(NotificationManager::class.java) ?: return
		val prefs = context.getSharedPreferences("smarthome-notify", Context.MODE_PRIVATE)
		val told = prefs.getStringSet("told", emptySet()).orEmpty().toMutableSet()
		for (notice in notices) {
			if (notice.id.isEmpty() || notice.id in told) continue
			told += notice.id
			val (page, node) = page(notice)
			val open = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
				.putExtra(MainActivity.EXTRA_PAGE, page).putExtra(MainActivity.EXTRA_NODE, node)
			val builder = Notification.Builder(context, if (notice.kind in URGENT) ALERTS else DEVICES)
				.setSmallIcon(R.drawable.ic_notification)
				.setContentTitle(notice.title)
				.setContentText(notice.text)
				.setAutoCancel(true)
				.setContentIntent(PendingIntent.getActivity(context, notice.id.hashCode(), open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
			if (notice.kind == "meter_due") {
				// the reading typed right into the notification
				val save = PendingIntent.getBroadcast(context, METER_ID, Intent(context, MeterReplyReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE)
				val input = RemoteInput.Builder(KEY_KWH).setLabel("kWh").build()
				builder.addAction(Notification.Action.Builder(Icon.createWithResource(context, R.drawable.ic_notification), "Enter", save)
					.addRemoteInput(input).setAllowGeneratedReplies(false).build())
				manager.notify(METER_ID, builder.build())
				continue
			}
			if (notice.kind == "spool_swap") {
				// Resume: the spool core asked for is in; Other spool: the page to choose it
				val resume = Intent(context, FilamentReceiver::class.java).setAction(FilamentReceiver.RESUME).putExtra(FilamentReceiver.NOTIFICATION, notice.id.hashCode())
				builder.addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?, "Resume", PendingIntent.getBroadcast(context, notice.id.hashCode(), resume, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build())
				builder.addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?, "Other spool", PendingIntent.getActivity(context, notice.id.hashCode() + 1, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build())
			}
			manager.notify(notice.id.hashCode(), builder.build())
		}
		prefs.edit().putStringSet("told", told.toList().takeLast(200).toSet()).apply()
	}
}

/**
 * The swap notification's Resume: the spool the waiting swap asks for is in,
 * the print goes on (`POST …/filament/load {id, resume}`).
 */
class FilamentReceiver : BroadcastReceiver() {
	override fun onReceive(context: Context, intent: Intent) {
		if (intent.action != RESUME) return
		val app = context.applicationContext as App
		val done = goAsync()
		app.scope.launch {
			try {
				withTimeoutOrNull(25_000) {
					app.core.connect()
					app.core.where.first { it.base != null }
					app.repo.refreshFilament()
					val spool = app.repo.filament.value?.plan?.waiting?.spool.orEmpty()
					if (spool.isNotEmpty() && app.repo.loadSpool(spool, resume = true)) {
						context.getSystemService(NotificationManager::class.java)?.cancel(intent.getIntExtra(NOTIFICATION, 0))
					} else null
				} ?: kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
					// no spool asked for, or core not reachable: the notification stays with "Other spool"
					android.widget.Toast.makeText(context, "Not resumed", android.widget.Toast.LENGTH_SHORT).show()
				}
				Widgets.update(app)
			} finally {
				done.finish()
			}
		}
	}

	companion object {
		const val RESUME = "dev.pshell.smarthome.RESUME_PRINT"
		const val NOTIFICATION = "notification"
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

/** The reading typed into the reminder: to core, then the notification says what was kept. */
class MeterReplyReceiver : BroadcastReceiver() {
	override fun onReceive(context: Context, intent: Intent) {
		val app = context.applicationContext as App
		val text = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(Notify.KEY_KWH)?.toString() ?: return
		val kwh = text.trim().replace(" ", "").let { if (it.count { c -> c == ',' } == 1 && '.' !in it && it.substringAfter(',').length <= 2) it.replace(',', '.') else it.replace(",", "") }.toDoubleOrNull()
		val pending = goAsync()
		CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
			try {
				val said = if (kwh == null) "Not a number: $text" else {
					app.core.connect()
					withTimeoutOrNull(10_000) { app.core.status.first { it == CoreConnection.Status.Connected } }
					withTimeoutOrNull(30_000) { app.core.where.first { it.base != null } }
					withTimeoutOrNull(25_000) {
						runCatching { app.repo.call("POST", "/api/smarthome/provider/readings", jsonOf("kwh" to kwh)) }
							.fold({ "" }, { it.message?.ifEmpty { null } ?: "Not saved" })
					} ?: "Server not reachable"
				}
				val manager = context.getSystemService(NotificationManager::class.java)
				if (said.isEmpty()) {
					manager?.cancel(Notify.METER_ID)
					app.repo.refresh()
					Widgets.update(app)
				} else {
					val open = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
						.putExtra(MainActivity.EXTRA_PAGE, "reading")
					manager?.notify(Notify.METER_ID, Notification.Builder(context, Notify.DEVICES).setSmallIcon(R.drawable.ic_notification)
						.setContentTitle("Read the meter").setContentText(said).setAutoCancel(true)
						.setContentIntent(PendingIntent.getActivity(context, Notify.METER_ID, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build())
				}
			} finally {
				pending.finish()
			}
		}
	}
}
