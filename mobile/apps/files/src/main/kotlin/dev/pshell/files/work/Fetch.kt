package dev.pshell.files.work

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.pshell.files.App
import dev.pshell.files.R
import dev.pshell.files.data.Move
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.link.LinkError
import dev.pshell.lib.link.Receive
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException

/** The app's notification channels. */
object Notes {
	const val WATCH = "watch"
	const val DONE = "done"
	const val TRANSFER = "transfer"

	fun channels(context: Context) {
		val manager = context.getSystemService(NotificationManager::class.java) ?: return
		manager.createNotificationChannel(NotificationChannel(WATCH, context.getString(R.string.channel_watch), NotificationManager.IMPORTANCE_LOW))
		manager.createNotificationChannel(NotificationChannel(DONE, context.getString(R.string.channel_done), NotificationManager.IMPORTANCE_DEFAULT))
		manager.createNotificationChannel(NotificationChannel(TRANSFER, context.getString(R.string.channel_transfer), NotificationManager.IMPORTANCE_LOW))
	}

	fun allowed(context: Context) = context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

	fun mimeOf(name: String): String =
		MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"

	/** ~/Downloads for a path below a home on Linux */
	fun short(path: String): String = path.replace(Regex("^/home/[^/]+"), "~")
}

/**
 * A PC's file to the phone's Downloads (`Download/<PC>`): "To phone" in the
 * app (by its path, `library read`) or a file the PC sends ([Received], by
 * its `/blob/…`). A foreground job of WorkManager, so it goes on when the app
 * is closed; the Transfers screen and a notification show how far it is.
 */
class FetchWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
	private val app get() = applicationContext as App
	private val note = 7100 + (params.id.hashCode() and 0xfff)

	private fun progress(name: String, fraction: Float?): NotificationCompat.Builder =
		NotificationCompat.Builder(app, Notes.TRANSFER).setSmallIcon(R.drawable.ic_notification).setContentTitle(name)
			.setOngoing(true).setOnlyAlertOnce(true).setProgress(1000, ((fraction ?: 0f) * 1000).toInt(), fraction == null)

	override suspend fun getForegroundInfo(): ForegroundInfo =
		ForegroundInfo(note, progress(inputData.getString(NAME).orEmpty(), null).build(), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)

	override suspend fun doWork(): Result {
		val pc = inputData.getString(PC).orEmpty()
		val pcName = inputData.getString(PC_NAME).orEmpty().ifEmpty { "PC" }
		val path = inputData.getString(PATH).orEmpty()
		val blob = inputData.getString(BLOB).orEmpty()
		val name = inputData.getString(NAME).orEmpty().ifEmpty { path.substringAfterLast('/') }.ifEmpty { "file" }
		var size = inputData.getLong(SIZE, -1)
		val move = id.toString()
		runCatching { setForeground(getForegroundInfo()) }
		val manager = app.getSystemService(NotificationManager::class.java)
		app.repo.transfers.start(Move(move, name, pcName, "Phone", size.coerceAtLeast(0), pc = pc, path = path))
		val resolver = app.contentResolver
		var target: Uri? = null
		try {
			app.core.connect()
			withTimeoutOrNull(10_000) { app.core.status.first { it == CoreConnection.Status.Connected } }
			val input = if (blob.isNotEmpty()) app.core.stream(pc, blob) ?: throw LinkError("offline", "$pcName is not connected")
			else app.repo.open(pc, path).also { if (it.second > 0) size = it.second }.first
			val mime = Notes.mimeOf(name)
			target = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
				put(MediaStore.Downloads.DISPLAY_NAME, name)
				put(MediaStore.Downloads.MIME_TYPE, mime)
				put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/${pcName.replace('/', '_')}")
				put(MediaStore.Downloads.IS_PENDING, 1)
			}) ?: throw IOException("No place in Downloads")
			var done = 0L
			var shown = 0L
			input.use { source ->
				resolver.openOutputStream(target)!!.use { sink ->
					val buffer = ByteArray(256 * 1024)
					while (true) {
						if (isStopped) throw CancellationException()
						val count = source.read(buffer)
						if (count < 0) break
						sink.write(buffer, 0, count)
						done += count
						if (size > 0 && done - shown > size / 100) {
							shown = done
							app.repo.transfers.progress(move, done, size)
							if (Notes.allowed(app)) runCatching { manager.notify(note, progress(name, done.toFloat() / size).build()) }
						}
					}
				}
			}
			resolver.update(target, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
			val where = target
			app.repo.transfers.end(move, true) { it.copy(size = done, uri = where.toString()) }
			runCatching { manager.cancel(note) }
			if (Notes.allowed(app)) {
				val open = Intent(Intent.ACTION_VIEW).setDataAndType(where, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
				val tap = PendingIntent.getActivity(app, note, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
				runCatching {
					manager.notify(note + 1, NotificationCompat.Builder(app, Notes.DONE).setSmallIcon(R.drawable.ic_notification)
						.setContentTitle(name).setContentText("From $pcName · Download/$pcName").setContentIntent(tap).setAutoCancel(true).build())
				}
			}
			app.widgets()
			return Result.success()
		} catch (error: Throwable) {
			target?.let { runCatching { resolver.delete(it, null, null) } }
			runCatching { manager.cancel(note) }
			app.repo.transfers.end(move, false) { it.copy(error = app.repo.describe(error)) }
			if (error !is CancellationException) app.repo.say("$name: ${app.repo.describe(error)}")
			app.widgets()
			return Result.failure()
		}
	}

	companion object {
		const val PC = "pc"
		const val PC_NAME = "pcName"
		const val PATH = "path"
		const val BLOB = "blob"
		const val NAME = "name"
		const val SIZE = "size"

		/** Fetches a PC's file to the phone: by its [path] there, or by a [blob] it offered. */
		fun start(context: Context, pc: String, pcName: String, name: String, size: Long, path: String = "", blob: String = "") {
			val request = OneTimeWorkRequestBuilder<FetchWorker>()
				.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
				.setInputData(workDataOf(PC to pc, PC_NAME to pcName, PATH to path, BLOB to blob, NAME to name, SIZE to size))
				.addTag("fetch")
				.build()
			WorkManager.getInstance(context).enqueueUniqueWork("fetch-$pc-${path.ifEmpty { blob }}", ExistingWorkPolicy.KEEP, request)
		}

		fun cancel(context: Context, id: String) {
			runCatching { WorkManager.getInstance(context).cancelWorkById(java.util.UUID.fromString(id)) }
		}
	}
}

/** netcore hands over a file a PC sends to the phone (lib/link [Receive]): it is fetched like "To phone". */
class Received : BroadcastReceiver() {
	override fun onReceive(context: Context, intent: Intent) {
		if (intent.action != Receive.ACTION) return
		val pc = intent.getStringExtra(Receive.PC).orEmpty()
		val path = intent.getStringExtra(Receive.PATH).orEmpty()
		if (pc.isEmpty() || !path.startsWith("/blob/")) return
		FetchWorker.start(
			context, pc, intent.getStringExtra(Receive.PC_NAME).orEmpty(), intent.getStringExtra(Receive.NAME).orEmpty(),
			intent.getLongExtra(Receive.SIZE, -1), blob = path,
		)
	}
}
