package dev.pshell.messages.widget

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import dev.pshell.lib.ui.tr
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.pshell.lib.link.CoreConnection
import dev.pshell.messages.App
import dev.pshell.messages.R
import dev.pshell.messages.data.Notify
import dev.pshell.messages.ui.customerOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A notification per chat that brought new mail, by its mailbox's level
 * (Important only, All, Never – the sync collection `mail`, the same on the
 * PC); Mark read right there. What was told is kept, so a chat tells again
 * only when a newer mail came.
 */
object Alerts {
	const val CHANNEL = "mail"

	fun channels(context: Context) {
		val manager = context.getSystemService(NotificationManager::class.java) ?: return
		manager.createNotificationChannel(NotificationChannel(CHANNEL, tr("Mail"), NotificationManager.IMPORTANCE_HIGH))
	}

	private fun allowed(context: Context) = context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

	/** [post] false: the app is in front, what is there now counts as seen */
	@Synchronized
	fun check(context: Context, post: Boolean) {
		val app = context.applicationContext as App
		val repo = app.repo
		val manager = context.getSystemService(NotificationManager::class.java) ?: return
		val prefs = context.getSharedPreferences("messages-notify", Context.MODE_PRIVATE)
		val told = prefs.getStringSet("told", emptySet()).orEmpty().toMutableSet()
		val chats = repo.snapshot.value.chats
		val levels = repo.snapshot.value.accounts.associate { it.id to repo.level(it.id) }
		// read or gone: its notification goes
		val unread = chats.filter { it.unread > 0 }.map { Notify.key(it) }.toSet()
		for (key in told.toList()) if (key !in unread) {
			manager.cancel(key.substringBeforeLast('|').hashCode())
			told -= key
		}
		val due = Notify.due(chats, levels, repo.snoozed.value, repo.customers.value, told, System.currentTimeMillis())
		for (chat in due) {
			told += Notify.key(chat)
			if (!post || !allowed(context)) continue
			val customer = customerOf(chat, repo.customers.value)
			val open = PendingIntent.getActivity(context, chat.id.hashCode(), Widgets.open(context, chat.id), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
			val read = PendingIntent.getBroadcast(context, chat.id.hashCode(), Intent(context, ReadReceiver::class.java).putExtra("chat", chat.id),
				PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
			val text = listOf(chat.subject, chat.preview).filter { it.isNotBlank() }.distinct().joinToString("\n")
			manager.notify(chat.id.hashCode(), Notification.Builder(context, CHANNEL)
				.setSmallIcon(R.drawable.ic_notification)
				.setContentTitle(customer?.name?.let { "$it · ${chat.sender.ifEmpty { chat.title }}" } ?: chat.sender.ifEmpty { chat.title })
				.setContentText(chat.subject.ifEmpty { chat.preview })
				.setStyle(Notification.BigTextStyle().bigText(text))
				.setWhen(chat.date * 1000)
				.setShowWhen(true)
				.setContentIntent(open)
				.addAction(Notification.Action.Builder(null, tr("Mark read"), read).build())
				.setAutoCancel(true)
				.build())
		}
		prefs.edit().putStringSet("told", told).apply()
	}
}

/** Mark read from the notification: through the PC's mail daemon. */
class ReadReceiver : BroadcastReceiver() {
	override fun onReceive(context: Context, intent: Intent) {
		val app = context.applicationContext as App
		val chat = intent.getStringExtra("chat") ?: return
		val pending = goAsync()
		CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
			try {
				app.core.connect()
				withTimeoutOrNull(10_000) { app.core.status.first { it == CoreConnection.Status.Connected } }
				withTimeoutOrNull(8_000) { app.core.pcs.first { app.repo.pc(it) != null } }
				val ok = withTimeoutOrNull(20_000) { runCatching { app.repo.call("read", mapOf("id" to chat, "value" to true)) }.isSuccess } == true
				if (ok) context.getSystemService(NotificationManager::class.java)?.cancel(chat.hashCode())
			} finally {
				pending.finish()
			}
		}
	}
}

/** Every 15 minutes: pcore's records, the PC's mail, what waits in the outbox, notifications and widgets. */
class RefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
	override suspend fun doWork(): Result {
		val app = applicationContext as App
		app.core.connect()
		withTimeoutOrNull(10_000) { app.core.status.first { it == CoreConnection.Status.Connected || it == CoreConnection.Status.Missing } }
		withTimeoutOrNull(30_000) { app.repo.refresh() }
		withTimeoutOrNull(6_000) { app.core.pcs.first { app.repo.pc(it) != null } }
		val pc = app.repo.pc()
		if (pc != null) withTimeoutOrNull(15_000) { app.core.topic(pc.id, "messages").first { it != null } }?.let(app.repo::take)
		// mails written while no PC was on
		if (pc != null) withTimeoutOrNull(5 * 60_000) { app.repo.outbox.drain() }
		Alerts.check(app, post = !app.inFront)
		Widgets.update(app)
		return Result.success()
	}
}
