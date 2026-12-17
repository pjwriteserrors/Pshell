package dev.pshell.printer.widget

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
import dev.pshell.printer.App
import dev.pshell.printer.MainActivity
import dev.pshell.printer.R
import dev.pshell.printer.data.Notice
import dev.pshell.printer.data.loadSpool
import dev.pshell.printer.data.refreshFilament
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Core's printer notices (print done or failed, a spool swap soon or waiting,
 * filament low) as notifications, each once (by its id); a tap opens the
 * printer. Core has no push to the phone: the app hears them on its event
 * socket while it runs and asks for them every 15 minutes ([RefreshWorker]).
 * Smart Home leaves these kinds to this app.
 */
object Notify {
	const val PRINTER = "printer"
	const val SWAPS = "swaps"

	/** the switches of Settings › Notifications */
	const val DONE = "notify-done"
	const val SWAP = "notify-swap"

	/** on the swap channel (sound, heads-up) */
	private val URGENT = setOf("spool_swap", "spool_swap_soon")

	fun channels(context: Context) {
		val manager = context.getSystemService(NotificationManager::class.java) ?: return
		manager.createNotificationChannel(NotificationChannel(PRINTER, tr("Printer"), NotificationManager.IMPORTANCE_DEFAULT))
		manager.createNotificationChannel(NotificationChannel(SWAPS, tr("Spool swap"), NotificationManager.IMPORTANCE_HIGH))
	}

	fun enabled(context: Context, key: String): Boolean = context.getSharedPreferences("printer", Context.MODE_PRIVATE).getBoolean(key, true)

	fun enable(context: Context, key: String, on: Boolean) {
		context.getSharedPreferences("printer", Context.MODE_PRIVATE).edit().putBoolean(key, on).apply()
	}

	/** where a notice's tap goes: tab and what to ask there */
	fun target(notice: Notice): Pair<String, String> = when (notice.kind) {
		"spool_swap" -> "print" to "load"
		"filament_low" -> "filament" to ""
		else -> "print" to ""
	}

	/** whether Settings lets [notice] through */
	fun wanted(context: Context, notice: Notice): Boolean = when (notice.kind) {
		"print_done", "print_failed" -> enabled(context, DONE)
		"spool_swap_soon" -> enabled(context, SWAP)
		else -> true
	}

	fun show(context: Context, notices: List<Notice>) {
		if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
		val manager = context.getSystemService(NotificationManager::class.java) ?: return
		val prefs = context.getSharedPreferences("printer-notify", Context.MODE_PRIVATE)
		val told = prefs.getStringSet("told", emptySet()).orEmpty().toMutableSet()
		for (notice in notices) {
			if (notice.id.isEmpty() || notice.id in told || notice.kind !in Notice.KINDS) continue
			told += notice.id
			if (!wanted(context, notice)) continue
			val (tab, ask) = target(notice)
			val open = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
				.putExtra(MainActivity.EXTRA_TAB, tab).apply { if (ask.isNotEmpty()) putExtra(MainActivity.EXTRA_ASK, ask) }
			val builder = Notification.Builder(context, if (notice.kind in URGENT) SWAPS else PRINTER)
				.setSmallIcon(R.drawable.ic_notification)
				.setContentTitle(notice.title)
				.setContentText(notice.text)
				.setAutoCancel(true)
				.setContentIntent(PendingIntent.getActivity(context, notice.id.hashCode(), open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
			if (notice.kind == "spool_swap") {
				// Resume: the spool core asked for is in; Other spool: the page to choose it
				val resume = Intent(context, FilamentReceiver::class.java).setAction(FilamentReceiver.RESUME).putExtra(FilamentReceiver.NOTIFICATION, notice.id.hashCode())
				builder.addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?, tr("Resume"), PendingIntent.getBroadcast(context, notice.id.hashCode(), resume, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build())
				builder.addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?, tr("Other spool"), PendingIntent.getActivity(context, notice.id.hashCode() + 1, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build())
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
					android.widget.Toast.makeText(context, tr("Not resumed"), android.widget.Toast.LENGTH_SHORT).show()
				}
				Widgets.update(app)
			} finally {
				done.finish()
			}
		}
	}

	companion object {
		const val RESUME = "dev.pshell.printer.RESUME_PRINT"
		const val NOTIFICATION = "notification"
	}
}

/** Every 15 minutes: core's printer notices and the widget. */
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
