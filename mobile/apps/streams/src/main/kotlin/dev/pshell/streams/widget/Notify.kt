package dev.pshell.streams.widget

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import dev.pshell.lib.link.CoreConnection
import dev.pshell.streams.App
import dev.pshell.streams.MainActivity
import dev.pshell.streams.R
import dev.pshell.streams.data.Format
import dev.pshell.streams.data.Snapshot
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

/** What a notification says, made without Android (tested). */
data class Tell(val key: String, val channel: String, val title: String, val text: String, val video: String = "", val source: String = "")

/**
 * New episodes of followed series and favourite channels going live, from
 * the records (the PC's export) and – when the PC's list is old – core's
 * own look at Twitch. Each told once.
 */
object Notify {
	const val EPISODES = "episodes"
	const val LIVE = "live"

	fun channels(context: Context) {
		val manager = context.getSystemService(NotificationManager::class.java) ?: return
		manager.createNotificationChannel(NotificationChannel(EPISODES, context.getString(R.string.channel_episodes), NotificationManager.IMPORTANCE_DEFAULT))
		manager.createNotificationChannel(NotificationChannel(LIVE, context.getString(R.string.channel_live), NotificationManager.IMPORTANCE_DEFAULT))
	}

	/**
	 * What is new since [since] (seconds) and not told yet; [liveNow]: the
	 * Twitch logins core sees live, [wasLive] those it saw the last time.
	 */
	fun fresh(snapshot: Snapshot, since: Double, told: Set<String>, liveNow: Set<String> = emptySet(), wasLive: Set<String> = emptySet()): List<Tell> {
		val out = ArrayList<Tell>()
		for (series in snapshot.series) {
			if (series.status != "active" || series.notify == "silent") continue
			for (episode in series.episodes) {
				if (!episode.new || episode.guessed || episode.published <= since) continue
				val key = "ep:${episode.id}"
				if (key in told || snapshot.progress[episode.id]?.watched == true) continue
				out += Tell(key, EPISODES, "${series.name} · ${Format.episode(episode)}", episode.title, video = episode.id)
			}
		}
		val favourites = snapshot.channels.filter { it.favorite && it.notify != "silent" }
		for (live in snapshot.live) {
			val channel = favourites.firstOrNull { it.id == live.source } ?: continue
			val key = "live:${live.source}:${live.started.toLong()}"
			if (key !in told) out += Tell(key, LIVE, "${channel.name} is live", live.title, source = channel.id)
		}
		for (channel in favourites.filter { it.twitch && it.ref.lowercase() in liveNow && it.ref.lowercase() !in wasLive }) {
			if (snapshot.live.none { it.source == channel.id }) out += Tell("live:${channel.id}:core", LIVE, "${channel.name} is live", "", source = channel.id)
		}
		return out
	}

	fun show(context: Context, tells: List<Tell>) {
		if (context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
		val manager = context.getSystemService(NotificationManager::class.java) ?: return
		for (tell in tells) {
			val open = Intent(context, MainActivity::class.java).setData(Uri.parse("pshell-streams://${tell.key}"))
				.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
				.putExtra(MainActivity.EXTRA_PLAY, tell.video).putExtra(MainActivity.EXTRA_LIVE, tell.source)
			val notification = android.app.Notification.Builder(context, tell.channel)
				.setSmallIcon(R.drawable.ic_notification)
				.setContentTitle(tell.title)
				.setContentText(tell.text)
				.setAutoCancel(true)
				.setContentIntent(PendingIntent.getActivity(context, tell.key.hashCode(), open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
				.build()
			manager.notify(tell.key.hashCode(), notification)
		}
	}
}

/** Every quarter of an hour: the records, notifications, the widgets. */
class RefreshWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
	override suspend fun doWork(): Result {
		val app = applicationContext as App
		app.core.connect()
		withTimeoutOrNull(10_000) { app.core.status.first { it == CoreConnection.Status.Connected || it == CoreConnection.Status.Missing } }
		withTimeoutOrNull(60_000) { app.core.where.first { it.base != null } }
		withTimeoutOrNull(60_000) { app.repo.refresh() }
		tell(app)
		Widgets.update(app)
		return Result.success()
	}

	companion object {
		suspend fun tell(app: App) {
			val prefs = app.repo.prefs
			val now = System.currentTimeMillis() / 1000
			val since = prefs.getLong("told-since", 0L)
			val snapshot = app.repo.snapshot.value
			if (since == 0L) {
				// the first time: from now on, nothing from before
				prefs.edit().putLong("told-since", now - 3600).apply()
				return
			}
			val told = prefs.getStringSet("told", emptySet()).orEmpty()
			val wasLive = prefs.getStringSet("core-live", emptySet()).orEmpty()
			// the PC's list is older than ten minutes: core looks at the favourite Twitch channels
			val liveNow = if (now - snapshot.settings.at > 600) {
				runCatching { app.repo.twitchLive(snapshot.channels.filter { it.favorite && it.twitch }.map { it.ref.lowercase() }) }.getOrDefault(emptySet())
			} else emptySet()
			val tells = Notify.fresh(snapshot, since.toDouble(), told, liveNow, wasLive)
			if (tells.isNotEmpty()) Notify.show(app, tells)
			val keep = (told + tells.map { it.key }).toList().takeLast(400).toSet()
			prefs.edit().putStringSet("told", keep).putStringSet("core-live", liveNow).putLong("told-since", maxOf(since, now - 7 * 86400)).apply()
		}
	}
}
