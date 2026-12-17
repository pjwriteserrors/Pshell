package dev.pshell.nas.work

import dev.pshell.lib.ui.trn
import dev.pshell.lib.ui.tr
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.pshell.lib.link.CoreConnection
import dev.pshell.nas.App
import dev.pshell.nas.MainActivity
import dev.pshell.nas.R
import dev.pshell.nas.ShareActivity
import dev.pshell.nas.data.Paths
import dev.pshell.nas.data.Plan
import dev.pshell.nas.data.UploadJob
import dev.pshell.nas.widget.Widgets
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.io.FileNotFoundException
import java.io.IOException
import java.util.concurrent.TimeUnit

/** The background upload of shared files (UploadStore's jobs), resumable, with a notification. */
object Uploads {
	const val WORK = "nas-uploads"
	const val CHANNEL = "uploads"
	const val CHANNEL_DONE = "uploaded"
	const val ID_PROGRESS = 50

	fun channels(context: Context) {
		val manager = context.getSystemService(NotificationManager::class.java)
		manager.createNotificationChannel(NotificationChannel(CHANNEL, tr("Uploads"), NotificationManager.IMPORTANCE_LOW))
		manager.createNotificationChannel(NotificationChannel(CHANNEL_DONE, tr("Uploaded"), NotificationManager.IMPORTANCE_DEFAULT))
	}

	/** Runs the waiting jobs (after the one running now). */
	fun kick(context: Context) {
		val request = OneTimeWorkRequestBuilder<UploadWorker>()
			.setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
			.setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
			.build()
		WorkManager.getInstance(context).enqueueUniqueWork(WORK, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
	}

	fun pause(context: Context, id: String, paused: Boolean) {
		val app = context.applicationContext as App
		app.uploads.get(id)?.let { app.uploads.put(it.copy(paused = paused)) }
		if (!paused) kick(context)
	}

	fun remove(context: Context, id: String) {
		val app = context.applicationContext as App
		app.uploads.update { list -> list.filter { it.id != id } }
	}

	fun open(context: Context): PendingIntent = PendingIntent.getActivity(
		context, 1, Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_TAB, "activity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
		PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
	)

	fun line(job: UploadJob) = "${job.title} → ${Paths.display(job.items.firstOrNull()?.target?.let(Paths::parent) ?: job.folder)}"
}

private class Paused : Exception()

class UploadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
	private val app = context.applicationContext as App
	private val notifications = context.getSystemService(NotificationManager::class.java)

	override suspend fun getForegroundInfo(): ForegroundInfo = foreground(null)

	private fun notification(job: UploadJob?) = NotificationCompat.Builder(app, Uploads.CHANNEL)
		.setSmallIcon(R.drawable.ic_notification)
		.setContentTitle(job?.let(Uploads::line) ?: app.getString(R.string.app_name))
		.setContentText(job?.let { "${it.doneCount} / ${it.items.size}" })
		.setProgress(1000, ((job?.fraction ?: 0f) * 1000).toInt(), job == null)
		.setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
		.setContentIntent(Uploads.open(app))
		.build()

	private fun foreground(job: UploadJob?) = ForegroundInfo(Uploads.ID_PROGRESS, notification(job), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)

	override suspend fun doWork(): Result {
		app.core.connect()
		withTimeoutOrNull(10_000) { app.core.status.first { it == CoreConnection.Status.Connected || it == CoreConnection.Status.Missing } }
		runCatching { setForeground(foreground(app.uploads.waiting().firstOrNull())) }
		try {
			val tried = mutableSetOf<String>()
			while (true) {
				val job = app.uploads.waiting().firstOrNull { it.id !in tried } ?: break
				tried += job.id
				if (!run(job)) return Result.retry()
			}
			return Result.success()
		} finally {
			notifications.cancel(Uploads.ID_PROGRESS)
			Widgets.update(app)
		}
	}

	/** One job, file by file; false when the NAS or the network failed (tried again later). */
	private suspend fun run(start: UploadJob): Boolean {
		val folders = mutableSetOf<String>()
		var shown = 0L
		for (first in start.items.filter { !it.done }) {
			var job = app.uploads.get(start.id) ?: return true
			if (job.paused) return true
			var item = job.items.firstOrNull { it.uri == first.uri && it.target == first.target } ?: continue
			try {
				val folder = Paths.parent(item.target)
				if (folder !in folders) {
					ensureFolder(folder)
					folders += folder
				}
				val uri = Uri.parse(item.uri)
				val entry = app.nas.upload({ app.contentResolver.openInputStream(uri) ?: throw FileNotFoundException(item.name) }, item.size, item.target, item.mtime) { offset ->
					item = Plan.resume(item, offset)
					val now = System.currentTimeMillis()
					if (now - shown > 800) {
						shown = now
						val current = app.uploads.get(start.id) ?: throw Paused()
						job = current.with(item)
						app.uploads.put(job)
						if (current.paused) throw Paused()
						notifications.notify(Uploads.ID_PROGRESS, notification(job))
						Widgets.update(app)
					}
				}
				item = item.copy(done = entry.size == item.size, offset = entry.size, path = entry.path, error = if (entry.size == item.size) "" else "size")
			} catch (paused: Paused) {
				app.uploads.get(start.id)?.let { app.uploads.put(it.with(item)) }
				return true
			} catch (error: FileNotFoundException) {
				item = item.copy(done = true, error = "missing")
			} catch (error: SecurityException) {
				item = item.copy(done = true, error = "missing")
			} catch (error: IOException) {
				app.uploads.get(start.id)?.let { app.uploads.put(it.with(item).copy(error = error.message.orEmpty())) }
				return false
			}
			// a copy made for the share goes once its file is on the NAS
			if (item.done && item.origin.isNotEmpty()) Uri.parse(item.uri).path?.let { java.io.File(it).delete() }
			job = (app.uploads.get(start.id) ?: return true).with(item).copy(error = "")
			app.uploads.put(job)
			notifications.notify(Uploads.ID_PROGRESS, notification(job))
		}
		val done = app.uploads.get(start.id) ?: return true
		if (done.complete) {
			app.uploads.put(done.copy(finished = System.currentTimeMillis()))
			if (done.deleteOriginals && !done.cleaned) offerCleaning(done)
			app.repo.refreshAll()
		}
		return true
	}

	private suspend fun ensureFolder(folder: String) {
		var walked = ""
		for (part in folder.split('/').filter { it.isNotEmpty() }) {
			walked += "/$part"
			if (app.nas.stat(walked) == null) runCatching { app.nas.mkdir(walked) }
		}
	}

	/** Android asks before an app deletes pictures: the notification opens that question. */
	private fun offerCleaning(job: UploadJob) {
		val ask = PendingIntent.getActivity(
			app, job.id.hashCode(), Intent(app, ShareActivity::class.java).putExtra(ShareActivity.EXTRA_CLEAN, job.id).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
			PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
		)
		val notification = NotificationCompat.Builder(app, Uploads.CHANNEL_DONE)
			.setSmallIcon(R.drawable.ic_notification)
			.setContentTitle(Uploads.line(job))
			.setContentText(trn(job.items.count { it.media && it.error.isEmpty() }, "Delete %d original", "Delete %d originals"))
			.setContentIntent(ask).setAutoCancel(true)
			.build()
		notifications.notify(job.id.hashCode(), notification)
	}
}
