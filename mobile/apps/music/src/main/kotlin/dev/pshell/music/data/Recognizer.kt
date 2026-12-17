package dev.pshell.music.data

import dev.pshell.lib.ui.tr
import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.str
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.IOException

/**
 * Names the song that plays around the phone (docs/music-app.md ›
 * Recognize): the microphone at 16 kHz, sent to the NAS (`POST
 * /api/music/recognize?pcm=16000`), where scripts/song_detect.py asks Shazam
 * and the library is searched for it. A first try after [FIRST] seconds,
 * then once more with up to [LONGEST] seconds while nothing matched.
 */
class Recognizer(private val repo: Repo, private val scope: CoroutineScope) {
	sealed interface State {
		data object Idle : State
		data class Listening(val since: Long) : State
		data class Found(val found: dev.pshell.music.data.Found, val song: Song?) : State
		data class Nothing(val silent: Boolean) : State
		data class Failed(val message: String) : State
	}

	val state = MutableStateFlow<State>(State.Idle)
	private var job: Job? = null

	val listening get() = state.value is State.Listening

	@SuppressLint("MissingPermission")
	fun start() {
		if (listening) return
		state.value = State.Listening(System.currentTimeMillis())
		job = scope.launch {
			val result = try {
				withContext(Dispatchers.IO) { listen() }
			} catch (error: SecurityException) {
				State.Failed(tr("No microphone"))
			} catch (error: IOException) {
				State.Failed(error.message ?: tr("NAS not reachable"))
			} catch (error: IllegalStateException) {
				State.Failed(tr("The microphone is busy"))
			}
			if (isActive) state.value = result
		}
	}

	fun cancel() {
		job?.cancel()
		state.value = State.Idle
	}

	@SuppressLint("MissingPermission")
	private suspend fun listen(): State {
		val minimum = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
		val recorder = AudioRecord(MediaRecorder.AudioSource.MIC, RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minimum, RATE))
		if (recorder.state != AudioRecord.STATE_INITIALIZED) {
			recorder.release()
			return State.Failed(tr("No microphone"))
		}
		val heard = ByteArrayOutputStream()
		val buffer = ByteArray(RATE)                 // half a second
		var tried = false
		var last: State = State.Nothing(true)
		try {
			recorder.startRecording()
			while (heard.size() < LONGEST * RATE * 2) {
				currentCoroutineContext().ensureActive()
				val read = recorder.read(buffer, 0, buffer.size)
				if (read <= 0) break
				heard.write(buffer, 0, read)
				val seconds = heard.size() / (RATE * 2)
				if (!tried && seconds >= FIRST || heard.size() >= LONGEST * RATE * 2) {
					tried = true
					last = ask(heard.toByteArray())
					currentCoroutineContext().ensureActive()
					if (last !is State.Nothing || last.silent) return last
				}
			}
		} finally {
			runCatching { recorder.stop() }
			recorder.release()
		}
		return last
	}

	private suspend fun ask(clip: ByteArray): State {
		val tail = clip.copyOfRange((clip.size - WINDOW * RATE * 2).coerceAtLeast(0), clip.size)
		val answer = repo.nas.post("/api/music/recognize", tail, "application/octet-stream", "pcm" to RATE)
		return when (answer["state"].str) {
			"found" -> {
				val title = answer["title"].str
				val artist = answer["artist"].str
				val path = answer["library"]["path"].str
				val song = repo.library.value.song(path) ?: repo.library.value.match(title, artist)
				repo.addFound(title, artist, answer["album"].str, answer["cover"].str, song?.path.orEmpty())
				State.Found(Found(Grouping.foundId(title, artist), title, artist, answer["album"].str, answer["cover"].str, System.currentTimeMillis(), "phone", song?.path.orEmpty()), song)
			}
			"none" -> State.Nothing(answer["silent"].bool)
			else -> State.Failed(answer["error"].str.ifEmpty { tr("Recognition failed") })
		}
	}

	companion object {
		const val RATE = 16000
		const val FIRST = 7
		const val LONGEST = 16
		const val WINDOW = 12
	}
}
