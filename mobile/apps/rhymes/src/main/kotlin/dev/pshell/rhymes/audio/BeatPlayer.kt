package dev.pshell.rhymes.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.floor
import kotlin.math.sin

/** A take that plays along with the beat from [start] seconds of it. */
data class Along(val path: String, val start: Double, val gain: Float)

/**
 * The beat on the phone (Media3): play from a spot, stop back to the chosen
 * one, a loop, slower or faster with the pitch kept, the metronome by the
 * tempo, and the takes that are on played along. Lives on the main thread.
 */
class BeatPlayer(private val context: Context) {
	private val main = Handler(Looper.getMainLooper())
	private var player: ExoPlayer? = null
	private var source = ""
	private val along = HashMap<Along, ExoPlayer>()
	private var takes: List<Along> = emptyList()

	val playing = MutableStateFlow(false)
	val position = MutableStateFlow(0.0)
	val duration = MutableStateFlow(0.0)
	val speed = MutableStateFlow(1f)

	/** where Stop goes back to */
	var cue = 0.0
	var loop: Pair<Double, Double>? = null
	var metronome = false
	var bpm = 0.0
	var offset = 0.0
	var bar = 4

	private var clicks: SoundPool? = null
	private var high = 0
	private var low = 0
	private var lastBeat = Long.MIN_VALUE

	private fun exo(): ExoPlayer = player ?: ExoPlayer.Builder(context).build().also { made ->
		player = made
		made.addListener(object : Player.Listener {
			override fun onIsPlayingChanged(isPlaying: Boolean) {
				playing.value = isPlaying
				if (isPlaying) tick() else along.values.forEach { it.pause() }
			}

			override fun onPlaybackStateChanged(state: Int) {
				if (made.duration > 0) duration.value = made.duration / 1000.0
				if (state == Player.STATE_ENDED) {
					playing.value = false
					seek(cue)
				}
			}
		})
	}

	/** [path] a file or an address; nothing happens when it is loaded already. */
	fun load(path: String) {
		if (path == source && player != null) return
		source = path
		val made = exo()
		made.setMediaItem(MediaItem.fromUri(if (path.startsWith("/")) android.net.Uri.fromFile(File(path)).toString() else path))
		made.prepare()
		position.value = 0.0
	}

	val loaded get() = source

	fun along(list: List<Along>) {
		if (list == takes) return
		takes = list
		along.values.forEach { it.release() }
		along.clear()
	}

	/** From [from] (it becomes the chosen spot, as on the desktop) or where it is. */
	fun play(from: Double? = null) {
		val made = player ?: return
		if (from != null) {
			cue = from.coerceAtLeast(0.0)
			seek(cue)
		}
		made.playWhenReady = true
	}

	fun pause() {
		player?.playWhenReady = false
		along.values.forEach { it.pause() }
	}

	/** Play from the chosen spot, or stop back to it (the desktop's play/pause). */
	fun toggle() = if (playing.value) stop() else play(cue)

	/** Stop: back to the chosen spot. */
	fun stop() {
		pause()
		seek(cue)
	}

	fun seek(seconds: Double) {
		val made = player ?: return
		made.seekTo((seconds.coerceAtLeast(0.0) * 1000).toLong())
		position.value = seconds.coerceAtLeast(0.0)
		lastBeat = Long.MIN_VALUE
		along.values.forEach { it.pause() }
		syncAlong(seconds, force = true)
	}

	fun setSpeed(value: Float) {
		speed.value = value
		player?.playbackParameters = PlaybackParameters(value, 1f)
		along.values.forEach { it.playbackParameters = PlaybackParameters(value, 1f) }
	}

	/** Where the beat is now, read from the player (the flow lags a frame). */
	fun now(): Double = (player?.currentPosition ?: 0L) / 1000.0

	private val ticker = Runnable { tick() }

	private fun tick() {
		val made = player ?: return
		val at = made.currentPosition / 1000.0
		position.value = at
		loop?.let { (a, b) -> if (b > a && at >= b) seek(a) }
		if (metronome) click(at)
		syncAlong(at, force = false)
		if (made.isPlaying) main.postDelayed(ticker, 8)
	}

	// ── the takes along ──────────────────────────────────────────────────
	private fun syncAlong(at: Double, force: Boolean) {
		if (!(player?.playWhenReady ?: false) && !force) return
		for (take in takes) {
			val inside = at >= take.start
			val made = along[take]
			if (!inside) {
				made?.pause()
				continue
			}
			val other = made ?: ExoPlayer.Builder(context).build().also {
				it.setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(File(take.path)).toString()))
				it.volume = take.gain.coerceIn(0f, 1f)
				it.playbackParameters = PlaybackParameters(speed.value, 1f)
				it.prepare()
				along[take] = it
			}
			if (force || made == null) other.seekTo(((at - take.start) * 1000).toLong())
			if (player?.playWhenReady == true && !other.playWhenReady) other.playWhenReady = true
		}
	}

	// ── the metronome ────────────────────────────────────────────────────
	private fun click(at: Double) {
		if (bpm <= 0) return
		val pool = clicks ?: SoundPool.Builder().setMaxStreams(2)
			.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()).build()
			.also { made ->
				clicks = made
				high = made.load(clickFile(1760.0).path, 1)
				low = made.load(clickFile(1175.0).path, 1)
			}
		val beat = Metronome.beatAt(at, bpm, offset)
		if (beat == lastBeat) return
		val crossed = lastBeat != Long.MIN_VALUE && beat == lastBeat + 1
		lastBeat = beat
		if (!crossed) return
		pool.play(if (Metronome.accent(beat, bar)) high else low, 0.8f, 0.8f, 1, 0, 1f)
	}

	private fun clickFile(hz: Double): File {
		val file = File(context.cacheDir, "click-${hz.toInt()}.wav")
		if (file.exists()) return file
		val rate = 44100
		val samples = ShortArray((rate * 0.035).toInt()) { i -> (sin(2 * PI * hz * i / rate) * exp(-i / (rate * 0.008)) * 26000).toInt().toShort() }
		file.writeBytes(Wav.header(samples.size * 2, rate, 1) + ByteBuffer.allocate(samples.size * 2).order(ByteOrder.LITTLE_ENDIAN).also { b -> samples.forEach { b.putShort(it) } }.array())
		return file
	}

	fun release() {
		main.removeCallbacks(ticker)
		player?.release()
		player = null
		source = ""
		along.values.forEach { it.release() }
		along.clear()
		clicks?.release()
		clicks = null
	}
}

/** Beats and bars by the tempo: pure, the beat bar and the metronome agree. */
object Metronome {
	fun beatAt(at: Double, bpm: Double, offset: Double): Long = if (bpm <= 0) 0 else floor((at - offset) * bpm / 60.0).toLong()

	fun accent(beat: Long, bar: Int) = Math.floorMod(beat, bar.coerceAtLeast(1).toLong()) == 0L

	/** "bar.beat" from 1.1 at the offset (as the desktop's beat bar counts), "" without a tempo or before the first beat. */
	fun counter(at: Double, bpm: Double, offset: Double, bar: Int): String {
		if (bpm <= 0 || at < offset) return ""
		val beat = beatAt(at, bpm, offset)
		val per = bar.coerceAtLeast(1).toLong()
		return "${beat / per + 1}.${beat % per + 1}"
	}

	/** The start of each bar inside [0, duration). */
	fun bars(duration: Double, bpm: Double, offset: Double, bar: Int): List<Double> {
		if (bpm <= 0 || duration <= 0) return emptyList()
		val length = 60.0 / bpm * bar.coerceAtLeast(1)
		val out = ArrayList<Double>()
		var at = offset - floor(offset / length) * length
		while (at < duration && out.size < 2000) {
			out += at
			at += length
		}
		return out
	}

	/** Tap tempo: the beats a minute of the taps' mean distance (the last eight, none older than 2 s apart). */
	fun tapped(taps: List<Long>): Double? {
		val recent = taps.takeLast(8)
		val gaps = recent.zipWithNext { a, b -> b - a }.filter { it in 200..2000 }
		if (gaps.size < 3) return null
		return Math.round(60_000.0 / gaps.average() * 10) / 10.0
	}
}
