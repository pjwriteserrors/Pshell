package dev.pshell.core

import dev.pshell.lib.ui.tr
import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.pshell.core.widget.Widgets

/**
 * Every 15 minutes in the background: a device waiting for the vault
 * becomes a notification (once per request) that opens the approval sheet;
 * the widgets get fresh numbers on the way.
 */
class VaultCheck(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
	override suspend fun doWork(): Result {
		val app = applicationContext as App
		if (app.core.deviceToken == null) return Result.success()
		runCatching { Widgets.refresh(app) }
		if (app.foreground.value) return Result.success()
		val state = runCatching { app.store.vaultOps.state() }.getOrNull() ?: return Result.success()
		if (!state.inVault) return Result.success()
		val prefs = app.core.prefs
		val told = prefs.getStringSet("vault_told", emptySet()).orEmpty()
		val waiting = state.pending.filter { it.device != app.core.deviceId }
		for (member in waiting) {
			val key = "${member.device}:${member.created}"
			if (key in told) continue
			notify(app, member.device, member.name)
		}
		prefs.edit().putStringSet("vault_told", waiting.map { "${it.device}:${it.created}" }.toSet()).apply()
		return Result.success()
	}

	companion object {
		fun notify(context: Context, device: String, name: String) {
			if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
			val open = Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
				.putExtra(MainActivity.EXTRA_APPROVE, device)
			val pending = PendingIntent.getActivity(context, device.hashCode(), open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
			val notification = NotificationCompat.Builder(context, App.CHANNEL_VAULT)
				.setSmallIcon(R.drawable.ic_launcher_monochrome)
				.setContentTitle(name)
				.setContentText(tr("wants into the vault"))
				.setContentIntent(pending)
				.setAutoCancel(true)
				.setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
				.build()
			NotificationManagerCompat.from(context).notify(device.hashCode(), notification)
		}
	}
}
