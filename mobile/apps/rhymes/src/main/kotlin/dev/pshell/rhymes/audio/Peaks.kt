package dev.pshell.rhymes.audio

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlin.math.abs
import kotlin.math.max

/** The beat's wave: the loudest sample of each of [POINTS] slices, 0..1, and the length in seconds. */
data class Wave(val peaks: FloatArray, val duration: Double) {
	override fun equals(other: Any?) = other is Wave && other.duration == duration && other.peaks.contentEquals(peaks)
	override fun hashCode() = peaks.contentHashCode() * 31 + duration.hashCode()

	companion object {
		val Empty = Wave(FloatArray(0), 0.0)
	}
}

/** Decodes a sound file (or an address) once and keeps its wave beside the cache. */
object Peaks {
	const val POINTS = 600

	fun of(source: String, cacheDir: File): Wave {
		val key = MessageDigest.getInstance("SHA-1").digest((source + "|" + File(source).let { if (it.exists()) it.length() else 0 }).toByteArray())
			.joinToString("") { "%02x".format(it) }.take(20)
		val cached = File(cacheDir, "waves/$key.bin")
		read(cached)?.let { return it }
		val wave = decode(source)
		if (wave.peaks.isNotEmpty()) write(cached, wave)
		return wave
	}

	private fun read(file: File): Wave? = runCatching {
		val buffer = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
		val duration = buffer.double
		val count = buffer.int
		Wave(FloatArray(count) { buffer.float }, duration)
	}.getOrNull()

	private fun write(file: File, wave: Wave) {
		runCatching {
			file.parentFile?.mkdirs()
			val buffer = ByteBuffer.allocate(12 + wave.peaks.size * 4).order(ByteOrder.LITTLE_ENDIAN)
			buffer.putDouble(wave.duration).putInt(wave.peaks.size)
			wave.peaks.forEach { buffer.putFloat(it) }
			file.writeBytes(buffer.array())
		}
	}

	/** Every sample decoded, folded into [POINTS] slices by the length the file says it has. */
	fun decode(source: String): Wave {
		val extractor = MediaExtractor()
		try {
			extractor.setDataSource(source)
			val track = (0 until extractor.trackCount).firstOrNull { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true } ?: return Wave.Empty
			val format = extractor.getTrackFormat(track)
			extractor.selectTrack(track)
			val duration = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) / 1e6 else 0.0
			if (duration <= 0) return Wave.Empty
			val codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
			codec.configure(format, null, null, 0)
			codec.start()
			val peaks = FloatArray(POINTS)
			val info = MediaCodec.BufferInfo()
			var inputDone = false
			var outputDone = false
			try {
				while (!outputDone) {
					if (!inputDone) {
						val index = codec.dequeueInputBuffer(10_000)
						if (index >= 0) {
							val buffer = codec.getInputBuffer(index)!!
							val size = extractor.readSampleData(buffer, 0)
							if (size < 0) {
								codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
								inputDone = true
							} else {
								codec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
								extractor.advance()
							}
						}
					}
					val out = codec.dequeueOutputBuffer(info, 10_000)
					if (out >= 0) {
						if (info.size > 0) {
							val buffer = codec.getOutputBuffer(out)!!.order(ByteOrder.LITTLE_ENDIAN)
							val slot = ((info.presentationTimeUs / 1e6) / duration * POINTS).toInt().coerceIn(0, POINTS - 1)
							val shorts = buffer.asShortBuffer()
							var loudest = 0
							// every fourth sample is plenty for a picture
							var i = 0
							while (i < shorts.remaining()) {
								loudest = max(loudest, abs(shorts.get(i).toInt()))
								i += 4
							}
							peaks[slot] = max(peaks[slot], loudest / 32768f)
						}
						codec.releaseOutputBuffer(out, false)
						if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
					}
				}
			} finally {
				runCatching { codec.stop() }
				codec.release()
			}
			// slices no buffer started in take their neighbour's
			for (i in 1 until POINTS) if (peaks[i] == 0f) peaks[i] = peaks[i - 1] * 0.9f
			return Wave(peaks, duration)
		} catch (error: Exception) {
			return Wave.Empty
		} finally {
			extractor.release()
		}
	}
}
