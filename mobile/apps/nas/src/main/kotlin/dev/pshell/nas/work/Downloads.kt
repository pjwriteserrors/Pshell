package dev.pshell.nas.work

import dev.pshell.lib.ui.tr
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Intent
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.core.app.NotificationCompat
import dev.pshell.nas.App
import dev.pshell.nas.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import okhttp3.Request
import java.io.IOException

/**
 * A NAS file into the phone's Downloads (`Download/NAS`), where the file
 * manager, the installer and every other app find it; a notification shows
 * how far it is and opens it when done.
 */
object Downloads {
	private const val CHANNEL = "downloads"
	private const val CHANNEL_DONE = "downloaded"

	fun channels(app: App) {
		val manager = app.getSystemService(NotificationManager::class.java)
		manager.createNotificationChannel(NotificationChannel(CHANNEL, tr("Downloads"), NotificationManager.IMPORTANCE_LOW))
		manager.createNotificationChannel(NotificationChannel(CHANNEL_DONE, tr("Downloaded"), NotificationManager.IMPORTANCE_DEFAULT))
	}

	fun mimeOf(name: String): String =
		MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"

	suspend fun save(app: App, path: String) {
		val name = path.substringAfterLast('/')
		val mime = mimeOf(name)
		val manager = app.getSystemService(NotificationManager::class.java)
		val id = 7000 + (path.hashCode() and 0xfff)
		val progress = NotificationCompat.Builder(app, CHANNEL).setSmallIcon(R.drawable.ic_notification)
			.setContentTitle(name).setOngoing(true).setOnlyAlertOnce(true).setProgress(0, 0, true)
		runCatching { manager.notify(id, progress.build()) }
		val resolver = app.contentResolver
		val target = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
			put(MediaStore.Downloads.DISPLAY_NAME, name)
			put(MediaStore.Downloads.MIME_TYPE, mime)
			put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/NAS")
			put(MediaStore.Downloads.IS_PENDING, 1)
		}) ?: throw IOException(tr("No place in Downloads"))
		try {
			runInterruptible(Dispatchers.IO) {
				app.nas.client.newCall(Request.Builder().url(app.nas.fileUrl(path)).build()).execute().use { response ->
					if (!response.isSuccessful) throw IOException(tr("The NAS answered %d", response.code))
					val total = response.body.contentLength()
					var done = 0L
					var shown = 0L
					resolver.openOutputStream(target)!!.use { output ->
						response.body.byteStream().use { input ->
							val buffer = ByteArray(256 * 1024)
							while (true) {
								if (Thread.interrupted()) throw InterruptedException()
								val read = input.read(buffer)
								if (read < 0) break
								output.write(buffer, 0, read)
								done += read
								if (total > 0 && done - shown > total / 50) {
									shown = done
									runCatching { manager.notify(id, progress.setProgress(1000, (done * 1000 / total).toInt(), false).build()) }
								}
							}
						}
					}
				}
			}
			resolver.update(target, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
		} catch (error: Throwable) {
			runCatching { resolver.delete(target, null, null) }
			runCatching { manager.cancel(id) }
			throw error
		}
		runCatching { manager.cancel(id) }
		val open = Intent(Intent.ACTION_VIEW).setDataAndType(target, mime)
			.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
		val tap = PendingIntent.getActivity(app, id, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
		runCatching {
			manager.notify(id, NotificationCompat.Builder(app, CHANNEL_DONE).setSmallIcon(R.drawable.ic_notification)
				.setContentTitle(name).setContentText("Download/NAS").setContentIntent(tap).setAutoCancel(true).build())
		}
	}
}
