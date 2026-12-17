package dev.pshell.system.work

import dev.pshell.lib.ui.tr
import android.app.WallpaperManager
import android.content.Context
import android.graphics.BitmapFactory
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.pshell.system.App
import dev.pshell.system.data.Daily
import dev.pshell.system.data.obj
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/** Every PC's numbers and updates for the widgets, and their alerts as notifications, while the app is closed. */
class CheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
	override suspend fun doWork(): Result {
		val app = applicationContext as App
		if (!App.ready(app)) return Result.success()
		for (pc in app.core.pcs.value) {
			if (!pc.linked && withTimeoutOrNull(6_000) { app.core.pcs.first { list -> list.any { it.id == pc.id && it.linked } } } == null) continue
			withTimeoutOrNull(12_000) { app.core.topic(pc.id, "system").first { it != null } }?.let { app.repo.takeStats(pc.id, it) }
			withTimeoutOrNull(12_000) { app.core.topic(pc.id, "updates").first { it != null } }?.let { app.repo.takeUpdates(pc.id, it) }
		}
		app.widgets()
		return Result.success()
	}

	companion object {
		fun schedule(context: Context) {
			WorkManager.getInstance(context).enqueueUniquePeriodicWork(
				"system-check", ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<CheckWorker>(15, TimeUnit.MINUTES).build(),
			)
		}
	}
}

/**
 * The picture of the day as the phone's wallpaper, once a day: the source
 * picked on Picture of the day ("Every day on Phone"), fetched through a PC
 * (`studio dailies`, the picture as a blob).
 */
class DailyWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
	override suspend fun doWork(): Result {
		val app = applicationContext as App
		val provider = app.repo.prefs.getString(PHONE_AUTO, "").orEmpty()
		if (provider.isEmpty()) return Result.success()
		val today = LocalDate.now().toString()
		if (app.repo.prefs.getString(PHONE_DONE, "") == today) return Result.success()
		if (!App.ready(app)) return Result.retry()
		val pc = app.repo.pc()?.takeIf { it.linked } ?: return Result.retry()
		return try {
			setOnPhone(app, pc.id, provider, fetch = true)
			app.repo.prefs.edit().putString(PHONE_DONE, today).apply()
			Result.success()
		} catch (error: Exception) {
			if (runAttemptCount < 3) Result.retry() else Result.failure()
		}
	}

	companion object {
		const val PHONE_AUTO = "daily-phone"
		const val PHONE_DONE = "daily-phone-done"

		/** Today's picture of [provider] as the phone's wallpaper (home and lock screen); throws when there is none. */
		suspend fun setOnPhone(app: App, pc: String, provider: String, fetch: Boolean = false) {
			val (list, _) = Daily.of(app.repo.call(pc, "studio", "dailies", obj("fetch" to fetch), if (fetch) 200 else 30))
			val daily = list.firstOrNull { it.provider == provider } ?: error(tr("Nothing from %s", Daily.name(provider)))
			val path = daily.picture.ifEmpty { daily.preview }
			if (path.isEmpty()) error(tr("Nothing from %s today", daily.name))
			val bytes = app.core.blob(pc, path, 64 shl 20) ?: error(tr("The picture could not be fetched"))
			val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: error(tr("Not a picture"))
			WallpaperManager.getInstance(app).setBitmap(bitmap)
		}

		fun schedule(context: Context, on: Boolean) {
			val work = WorkManager.getInstance(context)
			if (!on) {
				work.cancelUniqueWork("system-daily")
				return
			}
			work.enqueueUniquePeriodicWork(
				"system-daily", ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<DailyWorker>(6, TimeUnit.HOURS).build(),
			)
			work.enqueueUniqueWork("system-daily-now", ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<DailyWorker>().build())
		}
	}
}
