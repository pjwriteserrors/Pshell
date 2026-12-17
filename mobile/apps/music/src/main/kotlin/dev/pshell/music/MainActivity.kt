package dev.pshell.music

import dev.pshell.lib.ui.tr
import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import dev.pshell.lib.link.CoreConnection
import dev.pshell.music.ui.Nav
import dev.pshell.music.ui.Page
import dev.pshell.music.ui.Root
import dev.pshell.music.ui.Shell
import dev.pshell.music.ui.Tab

/** Music (docs/mockups/redesign/structure-media.html): Listen, Library; Recognize from the ear. */
class MainActivity : ComponentActivity(), Shell {
	private val app get() = application as App
	private val nav = Nav()

	private val microphone = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
		if (granted) app.recognizer.start() else app.repo.message.value = tr("Recognizing needs the microphone")
	}
	private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

	override fun onCreate(savedInstanceState: Bundle?) {
		enableEdgeToEdge()
		super.onCreate(savedInstanceState)
		if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
			notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
		}
		if (savedInstanceState == null) handle(intent)
		setContent { Root(app, this, nav) }
	}

	override fun onNewIntent(intent: Intent) {
		super.onNewIntent(intent)
		handle(intent)
	}

	/** what a widget or the player's notification asked for */
	private fun handle(intent: Intent?) {
		when (intent?.getStringExtra(EXTRA_OPEN)) {
			"now" -> {
				nav.sheet = null
				if (nav.pages.lastOrNull() != Page.Now) nav.push(Page.Now)
			}
			"lyrics" -> {
				nav.sheet = null
				nav.push(Page.Lyrics)
			}
			"listen" -> {
				nav.sheet = null
				nav.go(Tab.Listen)
			}
			"recognize" -> {
				nav.sheet = null
				nav.go(Tab.Listen)
				nav.push(Page.Recognize)
				recognize()
			}
		}
	}

	override fun recognize() {
		if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) app.recognizer.start()
		else microphone.launch(Manifest.permission.RECORD_AUDIO)
	}

	override fun openCore() {
		startActivity(CoreConnection.openOrInstall(this))
	}

	companion object {
		const val EXTRA_OPEN = "open"
	}
}
