package dev.pshell.health.data

import dev.pshell.lib.ui.tr
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.core.app.NotificationCompat
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import dev.pshell.health.App
import dev.pshell.health.MainActivity
import dev.pshell.health.R
import dev.pshell.health.train.Body
import dev.pshell.health.train.BodySettings
import dev.pshell.health.train.PhotoNames
import dev.pshell.health.train.Schedule
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.nas.Nas
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.time.Duration
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit

/** A progress photo: on this phone ([file]), on the NAS ([onNas]), or both. */
data class Photo(val date: String, val pose: String, val file: File?, val onNas: Boolean) {
	val name: String get() = PhotoNames.name(date, pose)
}

/**
 * Progress photos (docs/health-app.md "Body"): kept in the app's own files
 * (`files/progress/<date>-<pose>.jpg`, never the phone's gallery), uploaded to
 * the NAS into the account's folder (`/Health/<account>/Progress photos`, a
 * WorkManager job that waits for the network), the NAS's list merged in so
 * another phone sees them; the reminders for photos and measurements.
 */
class Progress(private val context: Context, private val repo: Repo) {
	val dir = File(context.filesDir, "progress").apply { mkdirs() }
	private val thumbs = File(context.cacheDir, "progress")
	val nas: Nas by lazy { Nas(context, repo.core) }
	private val prefs = context.getSharedPreferences("progress", Context.MODE_PRIVATE)
	private val bitmaps = object : LruCache<String, Bitmap>(48 * 1024 * 1024) {
		override fun sizeOf(key: String, value: Bitmap) = value.byteCount
	}

	/** the names on the NAS as last listed (kept for offline) */
	val remote = MutableStateFlow(prefs.getStringSet(REMOTE, emptySet()).orEmpty().toSet())

	/** bumped when a photo was added or the NAS's list changed */
	val version = MutableStateFlow(0)

	fun settings(): BodySettings = BodySettings.of(repo.training.get("profile"))

	fun account(): String = repo.core.account.value?.name.orEmpty()

	fun folder(): String = PhotoNames.folder(account())

	fun photos(): List<Photo> {
		val local = dir.listFiles().orEmpty().mapNotNull { f -> PhotoNames.parse(f.name)?.let { it to f } }.associate { (key, f) -> PhotoNames.name(key.first, key.second) to f }
		val names = local.keys + remote.value.filter { PhotoNames.parse(it) != null }
		return names.mapNotNull { name ->
			val (date, pose) = PhotoNames.parse(name) ?: return@mapNotNull null
			Photo(date, pose, local[name], name in remote.value || name in uploaded())
		}.sortedWith(compareBy({ it.date }, { it.pose }))
	}

	fun lastPhoto(): LocalDate? = photos().maxOfOrNull { it.date }?.let { runCatching { LocalDate.parse(it) }.getOrNull() }

	private fun uploaded(): Set<String> = prefs.getStringSet(UPLOADED, emptySet()).orEmpty()

	private fun markUploaded(name: String, on: Boolean) {
		val set = uploaded().toMutableSet()
		if (on) set += name else set -= name
		prefs.edit().putStringSet(UPLOADED, set).apply()
	}

	/** A photo taken now: kept, then off to the NAS. */
	suspend fun save(bitmap: Bitmap, date: String, pose: String): File = withContext(Dispatchers.IO) {
		val name = PhotoNames.name(date, pose)
		val file = File(dir, name)
		val temp = File(dir, ".$name.part")
		temp.outputStream().use { bitmap.compress(Bitmap.CompressFormat.JPEG, 88, it) }
		temp.renameTo(file)
		synchronized(bitmaps) { bitmaps.snapshot().keys.filter { it.startsWith("$name:") }.forEach(bitmaps::remove) }
		markUploaded(name, false)
		version.value += 1
		upload()
		schedule()
		file
	}

	/** The local photos the NAS does not have yet go up (when the setting is on). */
	fun upload() {
		if (!settings().nas) return
		val request = OneTimeWorkRequestBuilder<ProgressUploadWorker>()
			.setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
			.setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
			.build()
		WorkManager.getInstance(context).enqueueUniqueWork(UPLOAD_WORK, ExistingWorkPolicy.APPEND_OR_REPLACE, request)
	}

	/** One round of uploads; false when the NAS could not be reached. */
	suspend fun uploadNow(): Boolean {
		if (!settings().nas) return true
		val account = account().ifEmpty { return false }
		val done = uploaded()
		val waiting = dir.listFiles().orEmpty().filter { PhotoNames.parse(it.name) != null && it.name !in done }
		for (file in waiting.sortedBy { it.name }) {
			val (date, pose) = PhotoNames.parse(file.name)!!
			try {
				nas.upload(file, PhotoNames.nasPath(account, date, pose))
			} catch (error: IOException) {
				return false
			}
			markUploaded(file.name, true)
			remote.value = remote.value + file.name
			prefs.edit().putStringSet(REMOTE, remote.value).apply()
			version.value += 1
		}
		return true
	}

	/** The account's folder on the NAS listed again (another phone's photos). */
	suspend fun refreshRemote() {
		if (!settings().nas || account().isEmpty()) return
		val names = runCatching { nas.ls(folder()).filter { !it.dir }.map { it.name }.filter { PhotoNames.parse(it) != null }.toSet() }.getOrNull() ?: return
		if (names == remote.value) return
		remote.value = names
		prefs.edit().putStringSet(REMOTE, names).putStringSet(UPLOADED, uploaded().filter { it in names || File(dir, it).exists() }.toSet()).apply()
		version.value += 1
	}

	/**
	 * A picture of a photo at about [size] px on its long side: the local file,
	 * else the NAS's thumb (256 or 1024) kept in the cache. Null when neither can be had.
	 */
	suspend fun bitmap(photo: Photo, size: Int): Bitmap? {
		val key = "${photo.name}:$size"
		synchronized(bitmaps) { bitmaps.get(key) }?.let { return it }
		val decoded = withContext(Dispatchers.IO) {
			val file = photo.file?.takeIf { it.exists() } ?: run {
				if (!photo.onNas || account().isEmpty()) return@withContext null
				val thumb = if (size > 256) 1024 else 256
				val cached = File(thumbs, "$thumb/${photo.name}.webp")
				if (!cached.exists()) runCatching { nas.fetch(nas.thumbUrl(PhotoNames.nasPath(account(), photo.date, photo.pose), thumb), cached) }.getOrNull()
				cached.takeIf { it.exists() }
			} ?: return@withContext null
			decode(file, size)
		} ?: return null
		synchronized(bitmaps) { bitmaps.put(key, decoded) }
		return decoded
	}

	private fun decode(file: File, size: Int): Bitmap? {
		val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
		BitmapFactory.decodeFile(file.path, bounds)
		val side = maxOf(bounds.outWidth, bounds.outHeight)
		if (side <= 0) return null
		var sample = 1
		while (side / (sample * 2) >= size) sample *= 2
		return BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
	}

	fun delete(photo: Photo) {
		photo.file?.delete()
		version.value += 1
	}

	// ── reminders ──────────────────────────────────────────────────────────
	/** The next photo and measurement reminders, as the settings and the last ones say. */
	fun schedule(now: LocalDateTime = LocalDateTime.now()) {
		val work = WorkManager.getInstance(context)
		runCatching { WeekReview.schedule(context, repo, now) }
		if (!repo.train.hasProfile()) {
			work.cancelUniqueWork(PHOTO_WORK)
			work.cancelUniqueWork(MEASURE_WORK)
			return
		}
		val s = settings()
		val photo = Schedule.nextPhoto(now, s, lastPhoto())
		if (photo == null) work.cancelUniqueWork(PHOTO_WORK) else enqueue(PHOTO_WORK, KIND_PHOTO, now, photo)
		val last = Body(repo.training.all()).last?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
		enqueue(MEASURE_WORK, KIND_MEASURE, now, Schedule.nextMeasure(now, s, last))
	}

	fun nextPhoto(): LocalDateTime? = Schedule.nextPhoto(LocalDateTime.now(), settings(), lastPhoto())

	private fun enqueue(name: String, kind: String, now: LocalDateTime, at: LocalDateTime) {
		val delay = Duration.between(now, at).toMillis().coerceAtLeast(0)
		val request = OneTimeWorkRequestBuilder<BodyReminderWorker>().setInitialDelay(delay, TimeUnit.MILLISECONDS).setInputData(workDataOf("kind" to kind)).build()
		WorkManager.getInstance(context).enqueueUniqueWork(name, ExistingWorkPolicy.REPLACE, request)
	}

	/** A reminder now, unless what it asks for was just done; then the next one. */
	fun remind(kind: String) {
		val now = LocalDateTime.now()
		val today = now.toLocalDate()
		val s = settings()
		val due = when (kind) {
			KIND_PHOTO -> s.photos != "off" && lastPhoto() != today
			else -> {
				val last = Body(repo.training.all()).last?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
				last == null || !last.plusWeeks(s.measureWeeks.toLong()).minusDays(3).isAfter(today)
			}
		}
		if (due && repo.train.hasProfile()) notify(kind)
		schedule(now.plusMinutes(1))
	}

	private fun notify(kind: String) {
		val manager = context.getSystemService(NotificationManager::class.java)
		manager.createNotificationChannel(NotificationChannel(CHANNEL, tr("Body reminders"), NotificationManager.IMPORTANCE_DEFAULT))
		val open = PendingIntent.getActivity(
			context, kind.hashCode(), Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN, if (kind == KIND_PHOTO) MainActivity.OPEN_PHOTO else MainActivity.OPEN_MEASURE)
				.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
			PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
		)
		val title = if (kind == KIND_PHOTO) tr("Progress photo day") else tr("Time to measure")
		manager.notify(
			if (kind == KIND_PHOTO) 31 else 32,
			NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_notification).setContentTitle(title).setContentIntent(open).setAutoCancel(true).build(),
		)
	}

	fun start() {
		repo.scope.launch {
			runCatching { schedule() }
			upload()
		}
	}

	companion object {
		private const val REMOTE = "remote"
		private const val UPLOADED = "uploaded"
		const val UPLOAD_WORK = "progress-upload"
		const val PHOTO_WORK = "body-photo"
		const val MEASURE_WORK = "body-measure"
		const val KIND_PHOTO = "photo"
		const val KIND_MEASURE = "measure"
		const val CHANNEL = "body"
	}
}

class ProgressUploadWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
	private val app = context.applicationContext as App

	override suspend fun doWork(): Result {
		app.core.connect()
		withTimeoutOrNull(10_000) { app.core.account.first { it != null } }
		if (app.core.status.value == CoreConnection.Status.Missing) return Result.success()
		val ok = app.repo.progress.uploadNow()
		return if (ok) Result.success() else if (runAttemptCount < 12) Result.retry() else Result.failure()
	}
}

class BodyReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
	private val app = context.applicationContext as App

	override suspend fun doWork(): Result {
		app.repo.progress.remind(inputData.getString("kind") ?: Progress.KIND_PHOTO)
		return Result.success()
	}
}
