package dev.pshell.core

import dev.pshell.lib.ui.tr
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.IntentCompat
import dev.pshell.core.phone.Handoff

/**
 * The 1×1 widgets' actions, without a screen of their own: "Clipboard to PC"
 * reads the clipboard once the window has the focus (Android lets only the
 * app with the focus read it), "Send to PC" opens the system's file picker.
 * Both go to the preferred PC (Links) and close at once.
 */
open class ToPcActivity : ComponentActivity() {
	protected val app get() = application as App
	private var sent = false

	private val picker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
		if (uris.isNotEmpty()) app.links.send(null, uris)
		finish()
	}

	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		sent = savedInstanceState?.getBoolean("sent") ?: false
		when (intent?.action) {
			ACTION_CLIPBOARD -> Unit
			ACTION_FILES -> if (savedInstanceState == null) picker.launch(arrayOf("*/*"))
			else -> finish()
		}
	}

	override fun onSaveInstanceState(outState: Bundle) {
		super.onSaveInstanceState(outState)
		outState.putBoolean("sent", sent)
	}

	override fun onWindowFocusChanged(hasFocus: Boolean) {
		super.onWindowFocusChanged(hasFocus)
		if (!hasFocus || sent || intent?.action != ACTION_CLIPBOARD) return
		sent = true
		app.links.clipboardToPreferred(MainActivity.clipboardOf(this))
		finish()
	}

	companion object {
		const val ACTION_CLIPBOARD = "dev.pshell.core.CLIPBOARD_TO_PC"
		const val ACTION_FILES = "dev.pshell.core.FILES_TO_PC"
	}
}

/**
 * "Send to PC" in the share sheet: a link opens on the PC, text goes to its
 * clipboard, files into its downloads folder. Also "Send to PC" over marked
 * text (PROCESS_TEXT, alias ProcessSend) and "Continue on PC" (alias
 * ContinueOnPc): the page does not open, it waits on the PCs (Handoff.park).
 */
class ShareActivity : ComponentActivity() {
	override fun onCreate(savedInstanceState: Bundle?) {
		super.onCreate(savedInstanceState)
		val app = application as App
		val intent = intent
		if (savedInstanceState == null && intent != null) {
			if (intent.component?.className?.endsWith(".ContinueOnPc") == true) {
				val page = Handoff.page(intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty(), intent.getStringExtra(Intent.EXTRA_SUBJECT))
				if (page == null) app.say(tr("No link")) else {
					Handoff.park(app, page)
					app.say(tr("Waits on the PC"))
				}
				return finish()
			}
			val uris: List<Uri> = when (intent.action) {
				Intent.ACTION_SEND -> listOfNotNull(IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java))
				Intent.ACTION_SEND_MULTIPLE -> IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java).orEmpty()
				else -> emptyList()
			}
			val text = (intent.getCharSequenceExtra(Intent.EXTRA_TEXT) ?: intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT))?.toString()?.trim().orEmpty()
			val link = if (intent.action == Intent.ACTION_SEND) Regex("""https?://\S+""").find(text)?.value else null
			when {
				uris.isNotEmpty() -> app.links.send(null, uris)
				link != null -> app.links.openOnPreferred(link)
				text.isNotEmpty() -> app.links.clipboardToPreferred(text)
			}
		}
		finish()
	}
}
