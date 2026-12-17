package dev.pshell.nas.work

import dev.pshell.lib.ui.tr
import android.Manifest
import android.app.NotificationManager
import android.content.ContentUris
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.pshell.nas.App
import dev.pshell.nas.R
import dev.pshell.nas.data.Format
import dev.pshell.nas.data.Plan
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.FileNotFoundException
import java.io.IOException
import java.time.YearMonth
import java.util.concurrent.TimeUnit

/**
 * Camera backup: the phone's pictures and videos to `/Phone photos/<yyyy>/<mm>/`
 * (the same places as the old phone app's photo upload, so what it sent is
 * not sent again). Every hour and when MediaStore changes, within the
 * settings (Wi-Fi only on by default). Off until turned on.
 */
object CameraBackup {
	private const val PERIODIC = "nas-camera"
	private const val TRIGGER = "nas-camera-trigger"
	private const val NOW = "nas-camera-now"
	const val FOLDER = "/Phone photos"
	const val ID = 60

	data class State(val running: Boolean = false, val done: Int = 0, val total: Int = 0, val last: Long = 0, val error: String = "", val waiting: Int = 0)

	val state = MutableStateFlow(State())

	fun prefs(context: Context): SharedPreferences = context.getSharedPreferences("camera", Context.MODE_PRIVATE)
	private fun done(context: Context): SharedPreferences = context.getSharedPreferences("camera-done", Context.MODE_PRIVATE)

	fun on(context: Context) = prefs(context).getBoolean("on", false)
	fun wifiOnly(context: Context) = prefs(context).getBoolean("wifi", true)
	fun charging(context: Context) = prefs(context).getBoolean("charging", false)

	fun set(context: Context, on: Boolean = on(context), wifi: Boolean = wifiOnly(context), charging: Boolean = charging(context)) {
		prefs(context).edit().putBoolean("on", on).putBoolean("wifi", wifi).putBoolean("charging", charging).apply()
		schedule(context)
		if (on) now(context)
	}

	private fun constraints(context: Context, trigger: Boolean) = Constraints.Builder()
		.setRequiredNetworkType(if (wifiOnly(context)) NetworkType.UNMETERED else NetworkType.CONNECTED)
		.setRequiresCharging(charging(context))
		.apply {
			if (trigger) {
				addContentUriTrigger(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, true)
				addContentUriTrigger(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, true)
				setTriggerContentUpdateDelay(20, TimeUnit.SECONDS)
				setTriggerContentMaxDelay(2, TimeUnit.MINUTES)
			}
		}.build()

	fun schedule(context: Context) {
		val work = WorkManager.getInstance(context)
		val p = prefs(context)
		state.value = state.value.copy(last = p.getLong("last", 0), error = p.getString("error", "").orEmpty(), waiting = p.getInt("waiting", 0))
		if (!on(context)) {
			work.cancelUniqueWork(PERIODIC)
			work.cancelUniqueWork(TRIGGER)
			return
		}
		work.enqueueUniquePeriodicWork(PERIODIC, ExistingPeriodicWorkPolicy.UPDATE, PeriodicWorkRequestBuilder<CameraWorker>(1, TimeUnit.HOURS).setConstraints(constraints(context, false)).build())
		arm(context)
	}

	fun arm(context: Context, after: Boolean = false) {
		val request = OneTimeWorkRequestBuilder<CameraWorker>().setConstraints(constraints(context, true)).addTag(TRIGGER).build()
		WorkManager.getInstance(context).enqueueUniqueWork(TRIGGER, if (after) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE, request)
	}

	fun now(context: Context) {
		val constraints = Constraints.Builder().setRequiredNetworkType(if (wifiOnly(context)) NetworkType.UNMETERED else NetworkType.CONNECTED).build()
		WorkManager.getInstance(context).enqueueUniqueWork(NOW, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<CameraWorker>().setConstraints(constraints).build())
	}

	fun permissions(): Array<String> = if (Build.VERSION.SDK_INT >= 33)
		arrayOf(Manifest.permission.READ_MEDIA_IMAGES, Manifest.permission.READ_MEDIA_VIDEO, Manifest.permission.ACCESS_MEDIA_LOCATION, Manifest.permission.POST_NOTIFICATIONS)
	else arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.ACCESS_MEDIA_LOCATION)

	fun mayRead(context: Context): Boolean = context.checkSelfPermission(if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

	data class Item(val uri: Uri, val key: String, val name: String, val size: Long, val taken: Long, val modified: Long)

	fun items(context: Context): List<Item> {
		if (!mayRead(context)) return emptyList()
		val found = mutableListOf<Item>()
		for ((kind, collection) in listOf("i" to MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "v" to MediaStore.Video.Media.EXTERNAL_CONTENT_URI)) {
			val columns = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_TAKEN, MediaStore.MediaColumns.DATE_ADDED, MediaStore.MediaColumns.DATE_MODIFIED)
			runCatching {
				context.contentResolver.query(collection, columns, "${MediaStore.MediaColumns.IS_PENDING} = 0", null, "${MediaStore.MediaColumns.DATE_ADDED} ASC")?.use { cursor ->
					while (cursor.moveToNext()) {
						val id = cursor.getLong(0)
						val size = cursor.getLong(2)
						if (size <= 0) continue
						val taken = cursor.getLong(3).takeIf { it > 0 } ?: (cursor.getLong(4) * 1000)
						found += Item(ContentUris.withAppendedId(collection, id), "$kind$id", cursor.getString(1) ?: "$kind$id", size, taken, cursor.getLong(5) * 1000)
					}
				}
			}
		}
		return found.sortedBy { it.taken }
	}

	fun target(item: Item) = Plan.folder(FOLDER, true, item.taken) + "/" + item.name.replace('/', '_')

	fun isDone(context: Context, item: Item) = done(context).getString(item.key, null) != null

	/** per month of the phone's pictures: how many are not on the NAS yet (for the Photos screen's "all saved") */
	fun waitingByMonth(context: Context): Map<YearMonth, Int> {
		if (!on(context)) return emptyMap()
		val kept = done(context)
		return items(context).groupBy { Format.monthOf(it.taken / 1000) }.mapValues { (_, list) -> list.count { kept.getString(it.key, null) == null } }
	}

	internal fun markDone(context: Context, item: Item, path: String) = done(context).edit().putString(item.key, "${item.size}|$path").apply()
}

class CameraWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
	private val app = context.applicationContext as App
	private val notifications = context.getSystemService(NotificationManager::class.java)

	override suspend fun getForegroundInfo() = ForegroundInfo(CameraBackup.ID, notification(0, 1, ""), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)

	private fun notification(index: Int, total: Int, name: String) = NotificationCompat.Builder(app, Uploads.CHANNEL)
		.setSmallIcon(R.drawable.ic_notification)
		.setContentTitle(tr("Camera backup · %1\$d / %2\$d", index + 1, total))
		.setContentText(name)
		.setProgress(total.coerceAtLeast(1), index, false)
		.setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
		.setContentIntent(Uploads.open(app))
		.build()

	override suspend fun doWork(): Result {
		if (!CameraBackup.on(app)) return Result.success()
		try {
			return run()
		} finally {
			if (CameraBackup.on(app) && "nas-camera-trigger" in tags) CameraBackup.arm(app, after = true)
			notifications.cancel(CameraBackup.ID)
		}
	}

	private suspend fun run(): Result {
		if (!CameraBackup.mayRead(app)) return finish(0, "permission")
		if (app.nas.resolve() == null) return finish(0, "unreachable", retry = true)
		val waiting = CameraBackup.items(app).filter { !CameraBackup.isDone(app, it) }
		CameraBackup.prefs(app).edit().putInt("waiting", waiting.size).apply()
		if (waiting.isEmpty()) return finish(0, "")
		val folders = mutableSetOf<String>()
		var count = 0
		for ((index, item) in waiting.withIndex()) {
			if (isStopped) break
			CameraBackup.state.value = CameraBackup.state.value.copy(running = true, done = index, total = waiting.size, waiting = waiting.size - index)
			runCatching { setForeground(ForegroundInfo(CameraBackup.ID, notification(index, waiting.size, item.name), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)) }
			val target = CameraBackup.target(item)
			try {
				// already there with the same size (an earlier run, the old app): nothing to send
				val there = app.nas.stat(target)
				val path = if (there != null && there.size == item.size) there.path else {
					val folder = target.substringBeforeLast('/')
					if (folder !in folders) {
						var walked = ""
						for (part in folder.split('/').filter { it.isNotEmpty() }) {
							walked += "/$part"
							if (app.nas.stat(walked) == null) runCatching { app.nas.mkdir(walked) }
						}
						folders += folder
					}
					val uri = if (app.checkSelfPermission(Manifest.permission.ACCESS_MEDIA_LOCATION) == PackageManager.PERMISSION_GRANTED) MediaStore.setRequireOriginal(item.uri) else item.uri
					val entry = app.nas.upload({ app.contentResolver.openInputStream(uri) ?: throw FileNotFoundException(item.name) }, item.size, target, item.modified.takeIf { it > 0 })
					if (entry.size != item.size) continue
					entry.path
				}
				CameraBackup.markDone(app, item, path)
				count += 1
			} catch (error: FileNotFoundException) {
				CameraBackup.markDone(app, item, "")
			} catch (error: IOException) {
				return finish(count, error.message ?: "failed", retry = true)
			}
		}
		CameraBackup.prefs(app).edit().putInt("waiting", (waiting.size - count).coerceAtLeast(0)).apply()
		return finish(count, "")
	}

	private fun finish(uploaded: Int, error: String, retry: Boolean = false): Result {
		val now = System.currentTimeMillis()
		val p = CameraBackup.prefs(app)
		p.edit().putLong("last", now).putString("error", error).apply()
		CameraBackup.state.value = CameraBackup.State(running = false, last = now, error = error, waiting = p.getInt("waiting", 0))
		if (uploaded > 0) app.repo.refreshAll()
		return if (retry) Result.retry() else Result.success()
	}
}
