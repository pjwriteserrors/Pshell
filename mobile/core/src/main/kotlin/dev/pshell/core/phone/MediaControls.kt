package dev.pshell.core.phone

import dev.pshell.lib.ui.tr
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.VolumeProvider
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.SystemClock
import dev.pshell.core.App
import dev.pshell.core.MainActivity
import dev.pshell.core.R
import dev.pshell.core.link.PcLink
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.long
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream

/**
 * The player of the PC in front as a media session of the phone: it shows up
 * in the notification shade's media controls and on the lock screen, and
 * because its volume is "remote", the volume keys set the PC's volume while it
 * plays. A session of its own next to the Music app's (its own player):
 * Android shows both and gives the keys to the one that plays.
 */
class MediaControls(private val app: App, private val scope: CoroutineScope) {
	private val manager = app.getSystemService(NotificationManager::class.java)
	private var session: MediaSession? = null
	private var job: Job? = null
	private var artUrl: String? = null
	private var art: Bitmap? = null
	private var shown = false
	@Volatile private var target: PcLink? = null
	private val web by lazy { OkHttpClient() }

	private val volume = object : VolumeProvider(VOLUME_CONTROL_ABSOLUTE, 100, 0) {
		override fun onSetVolumeTo(volume: Int) = set(volume)

		override fun onAdjustVolume(direction: Int) {
			if (direction != 0) set(currentVolume + direction * PhoneSettings.volumeStep.value)
		}

		fun set(next: Int) {
			val clamped = next.coerceIn(0, 100)
			currentVolume = clamped
			run("sound", "set", json("volume" to clamped / 100.0))
		}
	}

	private class Snapshot(val link: PcLink?, val media: JsonElement?, val sound: JsonElement?, val legacy: Boolean)

	@OptIn(ExperimentalCoroutinesApi::class)
	fun start() {
		job = scope.launch {
			app.links.views.map { app.links.preferred(onlyLinked = true) }.distinctUntilChanged().flatMapLatest { link ->
				if (link == null) flowOf(Snapshot(null, null, null, false))
				else combine(link.topic("media"), link.topic("sound"), Legacy.installed, PhoneSettings.mediaControls.flow) { media, sound, legacy, on ->
					// switched off: as if the old app were there, nothing is shown
					Snapshot(link, media, sound, legacy || !on)
				}
			}.collect(::update)
		}
	}

	fun stop() {
		job?.cancel()
		hide()
	}

	private fun run(topic: String, action: String, args: kotlinx.serialization.json.JsonObject = json()) {
		val link = target ?: return
		Phone.run(app, link.id, topic, action, args)
	}

	private fun ensureSession(): MediaSession = session ?: MediaSession(app, "pshell-pc").apply {
		setCallback(object : MediaSession.Callback() {
			override fun onPlay() = run("media", "play")
			override fun onPause() = run("media", "pause")
			override fun onStop() = run("media", "pause")
			override fun onSkipToNext() = run("media", "next")
			override fun onSkipToPrevious() = run("media", "previous")
			override fun onSeekTo(pos: Long) = run("media", "seek", json("position" to pos / 1000.0))
		})
		setSessionActivity(PendingIntent.getActivity(app, 1, Intent(app, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
		session = this
	}

	private fun hide() {
		if (!shown) return
		shown = false
		session?.isActive = false
		session?.release()
		session = null
		manager.cancel(Channels.ID_MEDIA)
	}

	/** Where the track is now: the PC sends a position at a time, the phone counts on. */
	private fun position(media: JsonElement?): Double {
		val length = media["length"].num ?: 0.0
		val base = media["position"].num ?: 0.0
		if (!media["playing"].bool) return base.coerceIn(0.0, length.coerceAtLeast(base))
		val rate = media["rate"].num?.takeIf { it > 0 } ?: 1.0
		val elapsed = (System.currentTimeMillis() - media["positionAt"].long) / 1000.0 * rate
		return (base + elapsed).coerceIn(0.0, if (length > 0) length else Double.MAX_VALUE)
	}

	private suspend fun picture(link: PcLink, url: String): Bitmap? = withContext(Dispatchers.IO) {
		runCatching {
			if (url.startsWith("/blob/")) {
				val bytes = ByteArrayOutputStream()
				link.blob(url, bytes)
				BitmapFactory.decodeByteArray(bytes.toByteArray(), 0, bytes.size())
			} else if (url.startsWith("https://") || url.startsWith("http://")) {
				web.newCall(Request.Builder().url(url).build()).execute().use { BitmapFactory.decodeStream(it.body.byteStream()) }
			} else null
		}.getOrNull()
	}

	private fun update(snapshot: Snapshot) {
		val link = snapshot.link
		val media = snapshot.media
		target = link
		if (link == null || snapshot.legacy || !media["has"].bool || link.on("media") != true) return hide()
		val current = ensureSession()

		val url = media["art"].str.ifEmpty { null }
		if (url != artUrl) {
			artUrl = url
			art = null
			if (url != null) scope.launch {
				val loaded = picture(link, url)
				if (artUrl == url && loaded != null) {
					art = loaded
					update(snapshot)
				}
			}
		}

		val playing = media["playing"].bool
		var actions = PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE
		if (media["canNext"].bool) actions = actions or PlaybackState.ACTION_SKIP_TO_NEXT
		if (media["canPrevious"].bool) actions = actions or PlaybackState.ACTION_SKIP_TO_PREVIOUS
		if (media["canSeek"].bool) actions = actions or PlaybackState.ACTION_SEEK_TO
		val length = media["length"].num ?: 0.0
		current.setMetadata(MediaMetadata.Builder()
			.putString(MediaMetadata.METADATA_KEY_TITLE, media["title"].str)
			.putString(MediaMetadata.METADATA_KEY_ARTIST, media["artist"].str)
			.putString(MediaMetadata.METADATA_KEY_ALBUM, media["album"].str)
			.putLong(MediaMetadata.METADATA_KEY_DURATION, if (length > 0) (length * 1000).toLong() else -1L)
			.apply { art?.let { putBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART, it) } }
			.build())
		current.setPlaybackState(PlaybackState.Builder()
			.setActions(actions)
			.setState(if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED, (position(media) * 1000).toLong(), if (playing) media["rate"].num?.toFloat()?.takeIf { it > 0f } ?: 1f else 0f, SystemClock.elapsedRealtime())
			.build())

		if (link.on("sound") == true) {
			val sound = snapshot.sound
			val level = if (sound["muted"].bool) 0 else Math.round((sound["volume"].num ?: 0.0) * 100).toInt()
			if (volume.currentVolume != level) volume.currentVolume = level
			current.setPlaybackToRemote(volume)
		} else {
			current.setPlaybackToLocal(AudioAttributes.Builder().setLegacyStreamType(AudioManager.STREAM_MUSIC).build())
		}
		current.isActive = true

		fun action(icon: Int, title: String, name: String) = Notification.Action.Builder(
			Icon.createWithResource(app, icon), title, Channels.action(app, name, name.hashCode()),
		).build()

		val notification = Notification.Builder(app, Channels.MEDIA)
			.setSmallIcon(R.drawable.ic_stat)
			.setContentTitle(media["title"].str)
			.setContentText(media["artist"].str)
			.setSubText(media["player"].str)
			.setLargeIcon(art)
			.setContentIntent(current.controller.sessionActivity)
			.setVisibility(Notification.VISIBILITY_PUBLIC)
			.setOngoing(playing)
			.setShowWhen(false)
			.addAction(action(android.R.drawable.ic_media_previous, tr("Previous"), Actions.MEDIA_PREVIOUS))
			.addAction(action(if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play, if (playing) tr("Pause") else tr("Play"), Actions.MEDIA_TOGGLE))
			.addAction(action(android.R.drawable.ic_media_next, tr("Next"), Actions.MEDIA_NEXT))
			.setStyle(Notification.MediaStyle().setMediaSession(current.sessionToken).setShowActionsInCompactView(0, 1, 2))
			.build()
		manager.notify(Channels.ID_MEDIA, notification)
		shown = true
	}
}
