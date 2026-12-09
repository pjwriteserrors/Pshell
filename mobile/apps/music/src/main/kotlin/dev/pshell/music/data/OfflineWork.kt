package dev.pshell.music.data

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.pshell.music.App
import java.util.concurrent.TimeUnit

/**
 * Keeps the offline songs in line with what is kept (Repo.syncOffline): at
 * once after a change, and every few hours, so a kept playlist follows its
 * changes on the PCs and a song changed on the NAS is fetched again.
 */
class OfflineWork(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
	override suspend fun doWork(): Result {
		val repo = (applicationContext as App).repo
		runCatching { repo.music.pull() }
		repo.fetchLibrary()
		return try {
			repo.syncOffline()
			Result.success()
		} catch (error: Exception) {
			if (runAttemptCount < 5) Result.retry() else Result.failure()
		}
	}

	companion object {
		private val online = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

		fun kick(context: Context) {
			WorkManager.getInstance(context).enqueueUniqueWork(
				"music-offline", ExistingWorkPolicy.APPEND_OR_REPLACE, OneTimeWorkRequestBuilder<OfflineWork>().setConstraints(online).build(),
			)
		}

		fun schedule(context: Context) {
			WorkManager.getInstance(context).enqueueUniquePeriodicWork(
				"music-offline-every", ExistingPeriodicWorkPolicy.KEEP,
				PeriodicWorkRequestBuilder<OfflineWork>(6, TimeUnit.HOURS).setConstraints(online).build(),
			)
		}
	}
}
