package dev.pshell.words

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.speech.tts.TextToSpeech
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.Locale

/**
 * Says a word or a text: Wiktionary's (or dictionaryapi.dev's) recording when
 * there is one, else the phone's text to speech in the text's language.
 */
class Speech(private val context: Context) {
	val speaking = MutableStateFlow(false)
	private var player: MediaPlayer? = null
	private var tts: TextToSpeech? = null
	private var ready = false
	private var waiting: Pair<String, String>? = null

	fun say(text: String, lang: String, audio: String = "") {
		stop()
		if (audio.startsWith("http")) {
			val media = MediaPlayer()
			player = media
			runCatching {
				media.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
				media.setDataSource(audio)
				media.setOnPreparedListener {
					speaking.value = true
					it.start()
				}
				media.setOnCompletionListener { done() }
				// the recording cannot be had: the voice of the phone then
				media.setOnErrorListener { _, _, _ ->
					done()
					speak(text, lang)
					true
				}
				media.prepareAsync()
			}.onFailure {
				done()
				speak(text, lang)
			}
			return
		}
		speak(text, lang)
	}

	private fun speak(text: String, lang: String) {
		if (text.isBlank()) return
		val engine = tts
		if (engine == null || !ready) {
			waiting = text to lang
			if (engine == null) tts = TextToSpeech(context.applicationContext) { status ->
				ready = status == TextToSpeech.SUCCESS
				waiting?.let { (t, l) -> if (ready) speak(t, l) }
				waiting = null
			}
			return
		}
		val locale = if (lang.isBlank() || lang == "auto") Locale.getDefault() else Locale.forLanguageTag(lang)
		if (engine.isLanguageAvailable(locale) >= TextToSpeech.LANG_AVAILABLE) engine.language = locale
		speaking.value = true
		engine.speak(text, TextToSpeech.QUEUE_FLUSH, null, "words")
		engine.setOnUtteranceProgressListener(object : android.speech.tts.UtteranceProgressListener() {
			override fun onStart(utteranceId: String?) {}
			override fun onDone(utteranceId: String?) {
				speaking.value = false
			}

			@Deprecated("Deprecated in Java")
			override fun onError(utteranceId: String?) {
				speaking.value = false
			}
		})
	}

	private fun done() {
		speaking.value = false
		player?.release()
		player = null
	}

	fun stop() {
		runCatching { player?.stop() }
		done()
		tts?.stop()
	}

	fun close() {
		stop()
		tts?.shutdown()
		tts = null
		ready = false
	}
}
