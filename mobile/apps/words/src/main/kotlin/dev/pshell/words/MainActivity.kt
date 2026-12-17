package dev.pshell.words

import dev.pshell.lib.ui.tr
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.speech.RecognizerIntent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import dev.pshell.lib.link.CoreConnection
import dev.pshell.words.ui.Nav
import dev.pshell.words.ui.Root
import dev.pshell.words.ui.Shell
import dev.pshell.words.ui.TabId

/** Words (docs/mockups/words-app.html): Dictionary and Translate. */
class MainActivity : ComponentActivity(), Shell {
	private val app get() = application as App
	private val nav = Nav()
	private var heard: ((String) -> Unit)? = null
	private val speech = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
		val text = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
		if (!text.isNullOrBlank()) heard?.invoke(text)
		heard = null
	}

	override fun onCreate(savedInstanceState: Bundle?) {
		enableEdgeToEdge()
		super.onCreate(savedInstanceState)
		if (savedInstanceState == null) handle(intent)
		setContent { Root(app, this, nav) }
	}

	override fun onNewIntent(intent: Intent) {
		super.onNewIntent(intent)
		handle(intent)
	}

	/** what a widget, the popup or a share asked for */
	private fun handle(intent: Intent?) {
		intent ?: return
		if (intent.action == Intent.ACTION_SEND) {
			intent.getStringExtra(Intent.EXTRA_TEXT)?.takeIf { it.isNotBlank() }?.let { nav.translate(it.trim()) }
			return
		}
		val word = intent.getStringExtra(EXTRA_WORD).orEmpty()
		val text = intent.getStringExtra(EXTRA_TEXT).orEmpty()
		when {
			word.isNotBlank() -> {
				nav.query = word
				nav.lookUp(word, intent.getStringExtra(EXTRA_LANG) ?: app.repo.lang.value)
			}
			text.isNotBlank() -> nav.translate(text)
			intent.getStringExtra(EXTRA_FOCUS) == "dictionary" -> {
				nav.go(TabId.Dictionary)
				nav.focusDictionary += 1
			}
			intent.getStringExtra(EXTRA_FOCUS) == "translate" -> {
				nav.go(TabId.Translate)
				nav.focusTranslate += 1
			}
			// the widgets' microphones: speak the word or the text straight away
			intent.getStringExtra(EXTRA_FOCUS) == "dictionary-voice" -> {
				nav.go(TabId.Dictionary)
				listen(app.repo.lang.value) { heard ->
					nav.query = heard
					if (heard.isNotBlank()) nav.lookUp(heard, app.repo.lang.value)
				}
			}
			intent.getStringExtra(EXTRA_FOCUS) == "translate-voice" -> {
				nav.go(TabId.Translate)
				listen(app.repo.source.value) { heard -> nav.text = heard }
			}
		}
	}

	override fun openCore() {
		startActivity(CoreConnection.openOrInstall(this))
	}

	override fun open(url: String) {
		if (url.isBlank()) return
		runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
	}

	override fun listen(lang: String, onText: (String) -> Unit) {
		heard = onText
		val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
			.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
		if (lang != "auto" && lang.isNotBlank()) intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang)
		runCatching { speech.launch(intent) }.onFailure {
			heard = null
			app.repo.say(tr("No speech input on this phone"))
		}
	}

	override fun copy(text: String) {
		getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(tr("Translation"), text))
	}

	companion object {
		const val EXTRA_WORD = "word"
		const val EXTRA_LANG = "lang"
		const val EXTRA_TEXT = "text"
		const val EXTRA_FOCUS = "focus"
	}
}
