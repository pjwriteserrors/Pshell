package dev.pshell.chat

import dev.pshell.lib.ui.tr
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dev.pshell.chat.ui.Attach
import dev.pshell.chat.ui.Nav
import dev.pshell.chat.ui.Root
import dev.pshell.chat.ui.Shell
import dev.pshell.chat.ui.Page
import dev.pshell.lib.link.CoreConnection

/** Assistant (docs/mockups/redesign/structure-files-talk.html): chats, model picker, settings. */
class MainActivity : ComponentActivity(), Shell {
	private val app get() = application as App
	private val nav = Nav()

	/** the widget's mic: what was said becomes the new chat's text */
	private val dictation = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
		val said = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
		nav.sharedText = said
		nav.open(app.repo.newChat(), focus = true)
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

	/** what the widget, the popup or a share asked for */
	private fun handle(intent: Intent?) {
		intent ?: return
		if (intent.action == Intent.ACTION_SEND) {
			val text = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
			val stream = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
			else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
			stream?.let { uri -> runCatching { nav.shared = listOf(Attach.read(this, uri)) }.onFailure { app.repo.say(it.message ?: tr("Could not be read")) } }
			nav.sharedText = text
			nav.open(app.repo.newChat(), focus = true)
			return
		}
		val chat = intent.getStringExtra(EXTRA_CHAT).orEmpty()
		when {
			chat.isNotEmpty() -> nav.open(chat)
			intent.getStringExtra(EXTRA_FOCUS) == "ask" -> nav.open(app.repo.newChat(), focus = true)
			intent.getStringExtra(EXTRA_FOCUS) == "voice" -> runCatching {
				dictation.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM))
			}.onFailure { nav.open(app.repo.newChat(), focus = true) }
			intent.getStringExtra(EXTRA_FOCUS) == "models" -> nav.go(Page.Models)
			intent.getStringExtra(EXTRA_PAGE) == "settings" -> nav.go(Page.Settings)
			intent.getStringExtra(EXTRA_PAGE) == "models" -> nav.go(Page.Models)
		}
	}

	override fun openCore() {
		startActivity(CoreConnection.openOrInstall(this))
	}

	override fun copy(text: String) {
		getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("AI answer", text))
	}

	companion object {
		const val EXTRA_CHAT = "chat"
		const val EXTRA_FOCUS = "focus"

		/** "settings" or "models": open at that page (Messages' settings link here) */
		const val EXTRA_PAGE = "page"
	}
}
