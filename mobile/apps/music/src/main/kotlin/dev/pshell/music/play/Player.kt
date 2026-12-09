package dev.pshell.music.play

import android.content.ComponentName
import android.content.Context
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.Player.Listener
import androidx.media3.common.Player.REPEAT_MODE_ALL
import androidx.media3.common.Player.REPEAT_MODE_OFF
import androidx.media3.common.Player.REPEAT_MODE_ONE
import androidx.media3.common.Player.STATE_BUFFERING
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.flow.MutableStateFlow
import androidx.media3.common.Player as Media3Player

/** What the phone plays. */
data class Now(
	val path: String = "",
	val title: String = "",
	val artist: String = "",
	val album: String = "",
	val playing: Boolean = false,
	val buffering: Boolean = false,
	val index: Int = -1,
	val queue: List<String> = emptyList(),
	val durationMs: Long = 0,
	/** the position at [at] (ms since the epoch) */
	val positionMs: Long = 0,
	val at: Long = 0,
	val shuffle: Boolean = false,
	/** "off", "all", "one" */
	val repeat: String = "off",
) {
	val has get() = path.isNotEmpty()

	fun positionNow(now: Long = System.currentTimeMillis()): Long =
		(positionMs + if (playing) now - at else 0).coerceIn(0, if (durationMs > 0) durationMs else Long.MAX_VALUE)
}

/** The app's line to PlaybackService: a MediaController, its state as [now]. Call it on the main thread. */
class Player(context: Context) {
	private val context = context.applicationContext
	val now = MutableStateFlow(Now())
	private var controller: MediaController? = null
	private var pending: ListenableFuture<MediaController>? = null

	fun connect(then: (MediaController) -> Unit = {}) {
		controller?.let { return then(it) }
		val future = pending ?: MediaController.Builder(context, SessionToken(context, ComponentName(context, PlaybackService::class.java))).buildAsync().also { pending = it }
		future.addListener({
			val ready = runCatching { future.get() }.getOrNull() ?: run {
				pending = null
				return@addListener
			}
			if (controller == null) {
				controller = ready
				ready.addListener(object : Listener {
					override fun onEvents(player: Media3Player, events: Media3Player.Events) = publish(player)
				})
				publish(ready)
			}
			then(ready)
		}, ContextCompat.getMainExecutor(context))
	}

	private fun publish(player: Media3Player) {
		val item = player.currentMediaItem
		val meta = item?.mediaMetadata
		now.value = Now(
			item?.mediaId.orEmpty(), meta?.title?.toString().orEmpty(), meta?.artist?.toString().orEmpty(), meta?.albumTitle?.toString().orEmpty(),
			player.isPlaying, player.playbackState == STATE_BUFFERING, player.currentMediaItemIndex,
			(0 until player.mediaItemCount).map { player.getMediaItemAt(it).mediaId },
			player.duration.coerceAtLeast(0), player.currentPosition, System.currentTimeMillis(), player.shuffleModeEnabled,
			when (player.repeatMode) {
				REPEAT_MODE_ONE -> "one"
				REPEAT_MODE_ALL -> "all"
				else -> "off"
			},
		)
	}

	private fun item(path: String) = MediaItem.Builder().setMediaId(path).build()

	fun positionMs(): Long = controller?.currentPosition ?: now.value.positionNow()

	/** Plays [paths] from [index] on, at [startMs]. */
	fun play(paths: List<String>, index: Int = 0, startMs: Long = 0, shuffle: Boolean = false) = connect { player ->
		if (paths.isEmpty()) return@connect
		player.shuffleModeEnabled = shuffle
		player.setMediaItems(paths.map(::item), if (shuffle && index == 0) (paths.indices).random() else index.coerceIn(0, paths.lastIndex), startMs)
		player.prepare()
		player.play()
	}

	fun toggle() = connect { if (it.isPlaying) it.pause() else { if (it.playbackState == Media3Player.STATE_IDLE) it.prepare(); it.play() } }
	fun pause() = connect { it.pause() }
	fun next() = connect { it.seekToNextMediaItem() }
	fun previous() = connect { it.seekToPrevious() }
	fun seek(ms: Long) = connect { it.seekTo(ms.coerceAtLeast(0)) }
	fun jump(index: Int) = connect { it.seekTo(index, 0) }
	fun remove(index: Int) = connect { if (index in 0 until it.mediaItemCount) it.removeMediaItem(index) }
	fun shuffle(on: Boolean) = connect { it.shuffleModeEnabled = on }

	fun cycleRepeat() = connect {
		it.repeatMode = when (it.repeatMode) {
			REPEAT_MODE_OFF -> REPEAT_MODE_ALL
			REPEAT_MODE_ALL -> REPEAT_MODE_ONE
			else -> REPEAT_MODE_OFF
		}
	}

	/** After the song that plays, or at the end of the queue; an empty queue starts. */
	fun add(paths: List<String>, next: Boolean) = connect { player ->
		if (player.mediaItemCount == 0) return@connect play(paths)
		val at = if (next) player.currentMediaItemIndex + 1 else player.mediaItemCount
		player.addMediaItems(at.coerceIn(0, player.mediaItemCount), paths.map(::item))
	}

	fun stop() = connect {
		it.stop()
		it.clearMediaItems()
	}
}
