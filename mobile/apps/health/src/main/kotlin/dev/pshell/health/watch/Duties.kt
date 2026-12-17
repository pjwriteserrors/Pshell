package dev.pshell.health.watch

import dev.pshell.lib.ui.tr
import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.Ringtone
import android.media.RingtoneManager
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import dev.pshell.health.App
import dev.pshell.health.R
import dev.pshell.health.data.Coach
import dev.pshell.health.train.Coaching
import dev.pshell.zepp.WeatherZepp
import dev.pshell.zepp.Zepp
import java.util.concurrent.Executors

/**
 * What the phone does for the watch while it owns the link (what Gadgetbridge
 * did): calls (reject, mute), what plays (the watch's music app steers it),
 * weather for the phone's place, find my phone, replies and dismissals.
 */
@SuppressLint("MissingPermission")
object Duties {
	private val main = Handler(Looper.getMainLooper())
	private val io = Executors.newSingleThreadExecutor()
	private lateinit var app: App
	private var media: MediaController? = null
	private var ringing: Ringtone? = null

	fun install(app: App) {
		this.app = app
		Link.ready = { z -> main.post { ready(z) } }
	}

	private fun ready(z: Zepp) {
		z.events.findPhone = { start -> main.post { if (start && app.prefs.find.value) ring() else if (!start) stopRinging() } }
		z.events.reply = { id, text -> Forward.replyFromWatch(id, text) }
		z.events.dismiss = { id -> main.post { Forward.dismissedOnWatch(id) } }
		z.events.callAction = { what -> main.post { callAction(what) } }
		z.events.musicOpen = { open -> main.post { if (open) music() } }
		z.events.button = { name -> main.post { button(name) } }
		z.events.http = { id, url -> weather(id, url) }
		if (app.prefs.weather.value) location()?.let { (lat, lon) -> z.weatherLocation(lat, lon, tr("Here")) }
		Forward.forwarded.clear()
		app.repo.watchReady()
	}

	// ── calls ─────────────────────────────────────────────────────────────
	fun call(state: String, number: String) {
		val z = Link.zepp ?: return
		if (!app.prefs.calls.value) return
		when (state) {
			TelephonyManager.EXTRA_STATE_RINGING -> z.call(name(number).ifEmpty { number.ifEmpty { tr("Call") } }, number, true)
			else -> z.call("", "", false)
		}
	}

	private fun name(number: String): String {
		if (number.isEmpty() || app.checkSelfPermission(Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) return ""
		val uri = android.net.Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, android.net.Uri.encode(number))
		return runCatching { app.contentResolver.query(uri, arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } }.getOrNull().orEmpty()
	}

	private fun callAction(what: String) {
		if (what == "reject" && app.checkSelfPermission(Manifest.permission.ANSWER_PHONE_CALLS) == PackageManager.PERMISSION_GRANTED)
			runCatching { @Suppress("DEPRECATION") app.getSystemService(TelecomManager::class.java).endCall() }
		else runCatching { app.getSystemService(AudioManager::class.java).adjustStreamVolume(AudioManager.STREAM_RING, AudioManager.ADJUST_MUTE, 0) }
	}

	// ── music ─────────────────────────────────────────────────────────────
	private val callback = object : MediaController.Callback() {
		override fun onMetadataChanged(metadata: MediaMetadata?) = music()
		override fun onPlaybackStateChanged(state: PlaybackState?) = music()
	}

	private fun controller(): MediaController? {
		val sessions = runCatching { app.getSystemService(MediaSessionManager::class.java).getActiveSessions(ComponentName(app, Listener::class.java)) }.getOrNull() ?: return null
		val best = sessions.firstOrNull { it.playbackState?.state == PlaybackState.STATE_PLAYING } ?: sessions.firstOrNull()
		if (best?.sessionToken != media?.sessionToken) {
			media?.unregisterCallback(callback)
			media = best
			best?.registerCallback(callback, main)
		}
		return best
	}

	// a running workout on the music screen (Coaching.WatchLine), instead of what plays
	@Volatile private var coach: Coaching.WatchLine? = null

	fun coachLine(line: Coaching.WatchLine?) {
		main.post {
			val was = coach
			coach = line
			if (line != null || was != null) music()
		}
	}

	fun music() {
		val z = Link.zepp ?: return
		val line = coach
		if (line != null) {
			if (Link.flow.value.musicOpen) z.music(line.playing, line.artist, "", line.title, line.position, line.duration, null)
			return
		}
		if (!app.prefs.music.value || !Link.flow.value.musicOpen) return
		val m = controller()
		val meta = m?.metadata
		val audio = app.getSystemService(AudioManager::class.java)
		val volume = audio?.let { it.getStreamVolume(AudioManager.STREAM_MUSIC) * 100 / maxOf(1, it.getStreamMaxVolume(AudioManager.STREAM_MUSIC)) }
		if (m == null) return z.music(null, "", "", "", 0, 0, volume)
		z.music(m.playbackState?.state == PlaybackState.STATE_PLAYING,
			meta?.getString(MediaMetadata.METADATA_KEY_ARTIST).orEmpty(), meta?.getString(MediaMetadata.METADATA_KEY_ALBUM).orEmpty(),
			meta?.getString(MediaMetadata.METADATA_KEY_TITLE).orEmpty(), ((m.playbackState?.position ?: 0) / 1000).toInt(),
			((meta?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0) / 1000).toInt(), volume)
	}

	private fun button(name: String) {
		// a running workout takes play, pause and next as "set done"
		if (Coach.button?.invoke(name) == true) return
		val t = controller()?.transportControls
		val audio = app.getSystemService(AudioManager::class.java)
		when (name) {
			"play" -> t?.play()
			"pause" -> t?.pause()
			"next" -> t?.skipToNext()
			"previous" -> t?.skipToPrevious()
			"volup" -> audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_RAISE, 0)
			"voldown" -> audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_LOWER, 0)
		}
		main.postDelayed({ music() }, 300)
	}

	// ── weather ───────────────────────────────────────────────────────────
	private fun location(): Pair<Double, Double>? {
		if (app.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) != PackageManager.PERMISSION_GRANTED) return null
		val lm = app.getSystemService(LocationManager::class.java)
		val l = lm.getProviders(true).mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }.maxByOrNull { it.time } ?: return null
		return l.latitude to l.longitude
	}

	private fun weather(id: Int, url: String) {
		val z = Link.zepp ?: return
		val place = if (app.prefs.weather.value) location() else null
		// the watch asks Huami's server by its full address: https://api-mifit.huami.com/weather/…
		val path = url.substringAfter("://", url).let { if (url.contains("://")) "/" + it.substringAfter('/', "") else it }
		if (!path.startsWith("/weather/") || place == null) return z.httpReply(id, 0, null)
		io.execute {
			val (status, body) = runCatching { WeatherZepp.answer(path, place.first, place.second) }.getOrDefault(404 to "{}")
			main.post { Link.zepp?.httpReply(id, status, body) }
		}
	}

	// ── find my phone ─────────────────────────────────────────────────────
	private const val FIND = "find"
	private const val FIND_ID = 7

	fun ring() {
		stopRinging()
		val manager = app.getSystemService(NotificationManager::class.java)
		manager.createNotificationChannel(NotificationChannel(FIND, tr("Find my phone"), NotificationManager.IMPORTANCE_HIGH))
		val stop = PendingIntent.getBroadcast(app, 1, Intent(app, Actions::class.java).setAction(Actions.STOP_RING), PendingIntent.FLAG_IMMUTABLE)
		manager.notify(FIND_ID, Notification.Builder(app, FIND).setSmallIcon(R.drawable.ic_notification).setContentTitle(tr("Your watch is looking for this phone"))
			.setOngoing(true).setCategory(Notification.CATEGORY_ALARM).setDeleteIntent(stop).addAction(Notification.Action.Builder(null, tr("Found"), stop).build()).build())
		val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM) ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
		ringing = RingtoneManager.getRingtone(app, uri)?.apply {
			audioAttributes = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).build()
			isLooping = true
			play()
		}
		main.postDelayed({ stopRinging() }, 60_000)
	}

	fun stopRinging(fromPhone: Boolean = false) {
		ringing?.stop()
		ringing = null
		app.getSystemService(NotificationManager::class.java).cancel(FIND_ID)
		if (fromPhone) Link.zepp?.foundPhone()
	}
}

/** Stop ringing (the notification's Found). */
class Actions : BroadcastReceiver() {
	override fun onReceive(context: Context, intent: Intent) {
		if (intent.action == STOP_RING) Duties.stopRinging(fromPhone = true)
	}

	companion object {
		const val STOP_RING = "dev.pshell.health.STOP_RING"
	}
}

/** Calls on the watch: who rings, and when it stops. */
class Calls : BroadcastReceiver() {
	override fun onReceive(context: Context, intent: Intent) {
		val state = intent.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return
		@Suppress("DEPRECATION") val number = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER).orEmpty()
		Duties.call(state, number)
	}
}

/** After a restart of the phone or an update: the watch comes back by itself. */
class Boot : BroadcastReceiver() {
	override fun onReceive(context: Context, intent: Intent) = WatchService.start(context)
}
