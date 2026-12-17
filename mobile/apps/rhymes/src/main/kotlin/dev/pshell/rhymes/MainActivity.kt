package dev.pshell.rhymes

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import dev.pshell.lib.link.CoreConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import dev.pshell.rhymes.ui.Nav
import dev.pshell.rhymes.ui.Root
import dev.pshell.rhymes.ui.Shell
import dev.pshell.rhymes.ui.TabId

/** Rhymes (docs/mockups/rhymes-app.html). */
class MainActivity : ComponentActivity(), Shell {
	private val app get() = application as App
	private val nav = Nav()
	private var afterMicrophone: (() -> Unit)? = null
	private val microphone = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
		if (granted) afterMicrophone?.invoke()
		afterMicrophone = null
	}

	override fun onCreate(savedInstanceState: Bundle?) {
		enableEdgeToEdge()
		super.onCreate(savedInstanceState)
		handle(intent)
		setContent { Root(app, this, nav) }
	}

	override fun onNewIntent(intent: Intent) {
		super.onNewIntent(intent)
		handle(intent)
	}

	override fun onStop() {
		super.onStop()
		// nothing records in the background
		if (app.session.recorder.running.value) app.session.recorder.stop()
	}

	/** what a widget asked for */
	private fun handle(intent: Intent?) {
		intent ?: return
		when (intent.getStringExtra(EXTRA_TAB)) {
			"songs" -> nav.go(TabId.Songs)
			"daily" -> nav.go(TabId.Daily)
			"ideas" -> { nav.go(TabId.Songs); nav.chip = 2 }
		}
		intent.getStringExtra(EXTRA_SONG)?.takeIf { it.isNotEmpty() }?.let { nav.open(it) }
		if (intent.getBooleanExtra(EXTRA_PLAY, false)) {
			val day = app.repo.library.value.today ?: return
			nav.go(TabId.Daily)
			app.scope.launch(Dispatchers.Main) { if (app.session.prepare(day)) app.session.player.play() }
		}
	}

	override fun openCore() {
		startActivity(CoreConnection.openOrInstall(this))
	}

	override fun askMicrophone(then: () -> Unit) {
		if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) then()
		else {
			afterMicrophone = then
			microphone.launch(Manifest.permission.RECORD_AUDIO)
		}
	}

	override fun share(text: String) {
		startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
	}

	companion object {
		const val EXTRA_TAB = "tab"
		const val EXTRA_SONG = "song"
		const val EXTRA_PLAY = "play"
	}
}
