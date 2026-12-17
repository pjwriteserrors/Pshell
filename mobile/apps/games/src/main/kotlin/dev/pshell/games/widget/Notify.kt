package dev.pshell.games.widget

import dev.pshell.lib.ui.tr
import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.pshell.games.App
import dev.pshell.games.R
import dev.pshell.games.data.Tells
import dev.pshell.lib.link.CoreConnection
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** New free games and wishes on sale (Tells), each told once; a tap opens the store page. */
object Notify {
	fun channels(context: Context) {
		val manager = context.getSystemService(NotificationManager::class.java) ?: return
		manager.createNotificationChannel(NotificationChannel(Tells.FREE, tr("Free games"), NotificationManager.IMPORTANCE_DEFAULT))
		manager.createNotificationChannel(NotificationChannel(Tells.SALE, tr("Wishlist sales"), NotificationManager.IMPORTANCE_DEFAULT))
	}

	fun show(context: Context, tells: List<Tells.Tell>) {
		if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
		val manager = context.getSystemService(NotificationManager::class.java) ?: return
		for (tell in tells) {
			val open = Intent(Intent.ACTION_VIEW, Uri.parse(tell.url.ifEmpty { "https://store.steampowered.com/" })).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
			val notification = Notification.Builder(context, tell.channel)
				.setSmallIcon(R.drawable.ic_notification)
				.setContentTitle(tell.title)
				.setContentText(tell.text)
				.setAutoCancel(true)
				.setContentIntent(PendingIntent.getActivity(context, tell.key.hashCode(), open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
				.build()
			manager.notify(tell.key.hashCode(), notification)
		}
	}
}

/** Every hour: the records, pcore's deals, what to tell, the widgets. */
class RefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
	override suspend fun doWork(): Result {
		val app = applicationContext as App
		app.core.connect()
		withTimeoutOrNull(10_000) { app.core.status.first { it == CoreConnection.Status.Connected || it == CoreConnection.Status.Missing } }
		withTimeoutOrNull(60_000) { app.core.where.first { it.base != null } }
		withTimeoutOrNull(60_000) { runCatching { app.repo.records.pull() } }
		val dealt = withTimeoutOrNull(60_000) { app.repo.refreshDeals() } == true
		if (dealt) tell(app)
		Widgets.update(app)
		return Result.success()
	}

	companion object {
		fun tell(app: App) {
			val prefs = app.repo.prefs
			val first = !prefs.getBoolean("told-once", false)
			val told = prefs.getStringSet("told", emptySet()).orEmpty()
			val discounts = prefs.getString("told-discounts", "").orEmpty().split(',').mapNotNull {
				val (id, value) = it.split('=').takeIf { parts -> parts.size == 2 } ?: return@mapNotNull null
				value.toIntOrNull()?.let { number -> id to number }
			}.toMap()
			val free = app.repo.free.value
			val wishes = app.repo.wishes.value
			val now = System.currentTimeMillis() / 1000
			val tells = Tells.fresh(free, wishes, told, discounts, first, now).filter { prefs.getBoolean(if (it.channel == Tells.FREE) "tell-free" else "tell-sale", true) }
			if (tells.isNotEmpty()) Notify.show(app, tells)
			val (keys, levels) = Tells.remember(free, wishes, told)
			prefs.edit().putBoolean("told-once", true).putStringSet("told", keys)
				.putString("told-discounts", levels.entries.joinToString(",") { "${it.key}=${it.value}" }).apply()
		}
	}
}
