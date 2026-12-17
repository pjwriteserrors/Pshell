package dev.pshell.health.data

import dev.pshell.lib.ui.tr
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.pshell.health.App
import dev.pshell.health.MainActivity
import dev.pshell.health.R
import dev.pshell.health.train.Profile
import dev.pshell.health.train.Sunday
import java.time.Duration
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit

/** The week in review: a notification on Sunday at 18:00 (`features.review`), opening the Sunday page. */
object WeekReview {
	const val WORK = "train-review"
	private const val CHANNEL = "train"

	private fun on(repo: Repo): Boolean = repo.train.hasProfile() && Profile.of(repo.training.get("profile")).features.review

	fun schedule(context: Context, repo: Repo, now: LocalDateTime = LocalDateTime.now()) {
		val work = WorkManager.getInstance(context)
		if (!on(repo)) {
			work.cancelUniqueWork(WORK)
			return
		}
		val delay = Duration.between(now, Sunday.next(now)).toMillis().coerceAtLeast(0)
		work.enqueueUniqueWork(WORK, ExistingWorkPolicy.REPLACE, OneTimeWorkRequestBuilder<WeekReviewWorker>().setInitialDelay(delay, TimeUnit.MILLISECONDS).build())
	}

	fun remind(context: Context, repo: Repo) {
		if (on(repo)) {
			val trainer = repo.train.trainer()
			val week = trainer.week()
			val parts = listOfNotNull(
				if (week.planned > 0) tr("%1\$d of %2\$d sessions", week.sessions, week.planned) else if (week.sessions == 1) tr("%d session", week.sessions) else tr("%d sessions", week.sessions),
				trainer.streak(headaches = repo.train.headaches()).takeIf { trainer.profile.features.streak && it > 0 }?.let { if (it == 1) tr("%d week in a row", it) else tr("%d weeks in a row", it) },
			)
			val manager = context.getSystemService(NotificationManager::class.java)
			manager.createNotificationChannel(NotificationChannel(CHANNEL, tr("Training"), NotificationManager.IMPORTANCE_DEFAULT))
			val open = PendingIntent.getActivity(
				context, WORK.hashCode(), Intent(context, MainActivity::class.java).putExtra(MainActivity.EXTRA_OPEN, MainActivity.OPEN_WEEK)
					.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
				PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
			)
			manager.notify(
				33,
				NotificationCompat.Builder(context, CHANNEL).setSmallIcon(R.drawable.ic_notification).setContentTitle(tr("Your week"))
					.setContentText(parts.joinToString(" · ")).setContentIntent(open).setAutoCancel(true).build(),
			)
		}
		schedule(context, repo, LocalDateTime.now().plusMinutes(1))
	}
}

class WeekReviewWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
	private val app = context.applicationContext as App

	override suspend fun doWork(): Result {
		WeekReview.remind(applicationContext, app.repo)
		return Result.success()
	}
}
