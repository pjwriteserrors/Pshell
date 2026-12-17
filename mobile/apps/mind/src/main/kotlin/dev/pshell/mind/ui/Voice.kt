package dev.pshell.mind.ui

import dev.pshell.lib.ui.tr
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.pshell.lib.ui.Glyph
import dev.pshell.lib.ui.Theme
import dev.pshell.mind.App
import dev.pshell.mind.data.Voice
import dev.pshell.mind.data.newId
import kotlinx.coroutines.delay

/**
 * Speech to text on the phone only: Android's on-device recognizer (no
 * audio leaves the phone, nothing is kept but the text). It stops after a
 * pause, so it is started again while [listening].
 */
class Dictation(private val context: Context, private val onText: (String) -> Unit, private val onMissing: () -> Unit) {
	var listening by mutableStateOf(false)
		private set
	var partial by mutableStateOf("")
		private set
	var level by mutableFloatStateOf(0f)
		private set
	private var recognizer: SpeechRecognizer? = null

	val available: Boolean
		get() = Build.VERSION.SDK_INT >= 31 && SpeechRecognizer.isOnDeviceRecognitionAvailable(context)

	fun start() {
		if (!available) return onMissing()
		listening = true
		listen()
	}

	private fun listen() {
		if (Build.VERSION.SDK_INT < 31) return
		recognizer?.destroy()
		val r = SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
		recognizer = r
		r.setRecognitionListener(object : RecognitionListener {
			override fun onReadyForSpeech(params: Bundle?) {}
			override fun onBeginningOfSpeech() {}
			override fun onRmsChanged(rmsdB: Float) {
				level = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
			}
			override fun onBufferReceived(buffer: ByteArray?) {}
			override fun onEndOfSpeech() {}
			override fun onError(error: Int) {
				partial = ""
				if (listening && (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT)) listen()
				else if (listening) {
					listening = false
					if (error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED || error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE) onMissing()
				}
			}
			override fun onResults(results: Bundle?) {
				val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
				partial = ""
				if (text.isNotBlank()) onText(text.trim())
				if (listening) listen()
			}
			override fun onPartialResults(partialResults: Bundle?) {
				partial = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
			}
			override fun onEvent(eventType: Int, params: Bundle?) {}
		})
		r.startListening(
			Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
				.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
				.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
				.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true),
		)
	}

	fun stop() {
		listening = false
		level = 0f
		recognizer?.stopListening()
	}

	fun destroy() {
		listening = false
		recognizer?.destroy()
		recognizer = null
	}
}

@Composable
fun rememberDictation(onText: (String) -> Unit): Dictation {
	val context = LocalContext.current
	val latest by rememberUpdatedState(onText)
	val dictation = remember { Dictation(context, { latest(it) }, { App.instance.repo.say(tr("No speech recognition on this phone")) }) }
	DisposableEffect(Unit) { onDispose { dictation.destroy() } }
	return dictation
}

@Composable
fun VoiceScreen(app: App, shell: Shell, nav: Nav, id: String?) {
	val entries by app.repo.entries.collectAsState()
	val old = remember { entries.firstOrNull { it.id == id } as? Voice }
	val at = remember { old?.at ?: System.currentTimeMillis() }
	var text by remember { mutableStateOf(old?.text ?: "") }
	var seconds by remember { mutableIntStateOf(old?.seconds ?: 0) }
	val levels = remember { mutableStateListOf<Float>().apply { repeat(24) { add(0f) } } }
	val dictation = rememberDictation { heard -> text = (text.trimEnd() + " " + heard).trim() }
	LaunchedEffect(Unit) { if (old == null) shell.microphone { ok -> if (ok) dictation.start() } }
	LaunchedEffect(dictation.listening) {
		var ticks = seconds * 4
		while (dictation.listening) {
			delay(250)
			levels.removeAt(0)
			levels.add(dictation.level)
			ticks += 1
			seconds = ticks / 4
		}
	}
	fun save() {
		dictation.stop()
		if (text.isNotBlank()) {
			app.repo.save(Voice(old?.id ?: newId("vo"), at, seconds, text.trim()))
			app.repo.say(tr("Saved"))
		}
		nav.pop()
	}
	Body {
		SubHead(if (old != null) tr("Voice") else tr("New"), "close", { dictation.stop(); nav.pop() })
		if (old == null) KindChips(Kind.Voice, nav)
		Text("%d:%02d".format(seconds / 60, seconds % 60), Modifier.fillMaxWidth().padding(top = 26.dp, bottom = 16.dp), color = Theme.colors.fg,
			style = Theme.text(46f, 300, (-1).sp), textAlign = TextAlign.Center)
		Row(Modifier.fillMaxWidth().height(60.dp).padding(bottom = 0.dp), horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
			for (l in levels) Box(Modifier.width(5.dp).height((6 + l * 44).dp).clip(RoundedCornerShape(3.dp)).background(Theme.colors.primary.copy(alpha = 0.85f)))
		}
		Tile(Modifier.padding(top = 22.dp), radius = 20.dp, padding = androidx.compose.foundation.layout.PaddingValues(16.dp)) {
			if (dictation.listening) Text((text + " " + dictation.partial).trim(), Modifier.height(220.dp), color = Theme.colors.fg, style = Theme.text(15f).copy(lineHeight = 22.sp))
			else Area(text, { text = it }, "", size = 15f, minHeight = 220.dp)
		}
		Row(Modifier.fillMaxWidth().padding(top = 34.dp), horizontalArrangement = Arrangement.spacedBy(30.dp, Alignment.CenterHorizontally), verticalAlignment = Alignment.CenterVertically) {
			Round(52, "trash_can_outline", Theme.colors.surface2, Theme.colors.fg) {
				dictation.stop()
				if (old != null) app.repo.delete(old.id)
				nav.pop()
			}
			Round(76, if (dictation.listening) "pause" else "microphone", Theme.colors.red, androidx.compose.ui.graphics.Color(0xFF1D0808)) {
				if (dictation.listening) dictation.stop() else shell.microphone { ok -> if (ok) dictation.start() }
			}
			Round(52, "check", Theme.colors.surface2, Theme.colors.fg, ::save)
		}
	}
}

@Composable
private fun Round(size: Int, icon: String, bg: androidx.compose.ui.graphics.Color, fg: androidx.compose.ui.graphics.Color, onClick: () -> Unit) {
	Box(Modifier.size(size.dp).clip(CircleShape).background(bg).clickable(onClick = onClick), contentAlignment = Alignment.Center) {
		Glyph(icon, size * 0.44f, fg)
	}
}
