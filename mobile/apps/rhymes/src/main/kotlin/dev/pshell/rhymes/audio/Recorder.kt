package dev.pshell.rhymes.audio

import android.annotation.SuppressLint
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.media.MediaRecorder
import kotlinx.coroutines.flow.MutableStateFlow
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max

object Wav {
	fun header(dataBytes: Int, rate: Int, channels: Int): ByteArray = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
		put("RIFF".toByteArray()); putInt(36 + dataBytes); put("WAVE".toByteArray())
		put("fmt ".toByteArray()); putInt(16); putShort(1); putShort(channels.toShort()); putInt(rate); putInt(rate * channels * 2)
		putShort((channels * 2).toShort()); putShort(16)
		put("data".toByteArray()); putInt(dataBytes)
	}.array()
}

/**
 * Where a take starts in the beat, as the desktop reckons it (rhymes.py
 * record_start): the beat started at [from] seconds when the recording had
 * already run for a while, and what is heard reaches the microphone
 * [latencyMs] late. Pure, so it is tested.
 */
object TakeMath {
	/** A bar counted in: the bar's length by the tempo (two seconds without one). */
	fun countIn(bpm: Double, bar: Int): Double = if (bpm > 0) 60.0 / bpm * bar.coerceAtLeast(1) else 2.0

	/** Where the beat starts so the line comes after the count-in. */
	fun from(line: Double, countIn: Double): Double = (line - countIn).coerceAtLeast(0.0)

	/**
	 * [recordStartNs] the moment of the recording's first frame, [playStartNs]
	 * the moment the beat's first sound left the phone (both monotonic).
	 */
	fun start(from: Double, recordStartNs: Long, playStartNs: Long, latencyMs: Double): Double {
		val ahead = (playStartNs - recordStartNs) / 1e9
		return Math.round((from - ahead - latencyMs / 1000.0) * 1000) / 1000.0
	}

	/** The count-in's number now: [countIn] seconds of beats counted down to 1, 0 once the line came. */
	fun counting(at: Double, line: Double, bpm: Double): Int {
		if (at >= line) return 0
		val beat = if (bpm > 0) 60.0 / bpm else 0.5
		return kotlin.math.ceil((line - at) / beat).toInt()
	}
}

/**
 * The phone's microphone into a WAV file (44.1 kHz mono), its level as it
 * goes, and – when asked – heard at once in the headphones.
 */
class Recorder {
	val level = MutableStateFlow(0f)
	val running = MutableStateFlow(false)
	@Volatile private var stop = false
	private var thread: Thread? = null

	/** the monotonic moment of the first frame, 0 before it is known */
	@Volatile var startedNs = 0L
		private set

	@SuppressLint("MissingPermission")
	fun start(target: File, monitor: Boolean) {
		if (running.value) return
		target.parentFile?.mkdirs()
		val size = max(AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), RATE / 50 * 2)
		// the voice as it is (no gain control or noise cut), where the phone offers it
		val record = runCatching { AudioRecord(MediaRecorder.AudioSource.UNPROCESSED, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size * 2) }
			.getOrNull()?.takeIf { it.state == AudioRecord.STATE_INITIALIZED }
			?: AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size * 2)
		val echo = if (monitor) AudioTrack.Builder()
			.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
			.setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT).setSampleRate(RATE).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
			.setBufferSizeInBytes(size).setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY).build() else null
		stop = false
		startedNs = 0L
		running.value = true
		val requested = System.nanoTime()
		thread = Thread {
			val out = RandomAccessFile(target, "rw")
			out.setLength(0)
			out.write(Wav.header(0, RATE, 1))
			val buffer = ShortArray(size / 2)
			val bytes = ByteBuffer.allocate(buffer.size * 2).order(ByteOrder.LITTLE_ENDIAN)
			var written = 0
			try {
				record.startRecording()
				echo?.play()
				while (!stop) {
					val read = record.read(buffer, 0, buffer.size)
					if (read <= 0) continue
					if (startedNs == 0L) {
						// the first frame's moment, from the recorder's own clock when it gives one
						val stamp = AudioTimestamp()
						startedNs = if (record.getTimestamp(stamp, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS)
							stamp.nanoTime - stamp.framePosition * 1_000_000_000L / RATE
						else System.nanoTime() - read * 1_000_000_000L / RATE
						if (startedNs <= 0L) startedNs = requested
					}
					var loudest = 0
					bytes.clear()
					for (i in 0 until read) {
						loudest = max(loudest, abs(buffer[i].toInt()))
						bytes.putShort(buffer[i])
					}
					level.value = loudest / 32768f
					out.write(bytes.array(), 0, read * 2)
					written += read * 2
					echo?.write(buffer, 0, read)
				}
			} finally {
				runCatching { record.stop() }
				record.release()
				echo?.let { runCatching { it.stop() }; it.release() }
				out.seek(0)
				out.write(Wav.header(written, RATE, 1))
				out.close()
				level.value = 0f
				running.value = false
			}
		}.also { it.start() }
	}

	/** Stops and gives the length in seconds. */
	fun stop(): Double {
		stop = true
		thread?.join(3000)
		thread = null
		return 0.0
	}

	companion object {
		const val RATE = 44100

		fun length(file: File): Double = ((file.length() - 44).coerceAtLeast(0) / 2.0) / RATE
	}
}
