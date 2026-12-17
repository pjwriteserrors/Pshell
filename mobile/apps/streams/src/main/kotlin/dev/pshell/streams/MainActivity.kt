package dev.pshell.streams

import android.Manifest
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Rational
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.app.PictureInPictureModeChangedInfo
import androidx.core.util.Consumer
import dev.pshell.lib.link.CoreConnection
import dev.pshell.streams.ui.Nav
import dev.pshell.streams.ui.Page
import dev.pshell.streams.ui.Root
import dev.pshell.streams.ui.Shell
import dev.pshell.streams.ui.TabId

/** Streams (docs/mockups/streams-app.html). */
class MainActivity : ComponentActivity(), Shell {
	private val app get() = application as App
	private val nav = Nav()
	private var pipMode by mutableStateOf(false)
	private val permissions = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
	private val pipListener = Consumer<PictureInPictureModeChangedInfo> { pipMode = it.isInPictureInPictureMode }

	override fun onCreate(savedInstanceState: Bundle?) {
		enableEdgeToEdge()
		super.onCreate(savedInstanceState)
		handle(intent)
		addOnPictureInPictureModeChangedListener(pipListener)
		if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
			!app.repo.prefs.getBoolean("asked-notifications", false)) {
			app.repo.prefs.edit().putBoolean("asked-notifications", true).apply()
			permissions.launch(Manifest.permission.POST_NOTIFICATIONS)
		}
		setContent { Root(app, this, nav) }
	}

	override fun onDestroy() {
		removeOnPictureInPictureModeChangedListener(pipListener)
		super.onDestroy()
	}

	override fun onNewIntent(intent: Intent) {
		super.onNewIntent(intent)
		handle(intent)
	}

	/** a playing video goes on small when the user leaves */
	override fun onUserLeaveHint() {
		super.onUserLeaveHint()
		if (nav.pages.lastOrNull() is Page.Play) pip()
	}

	/** what a widget or a notification asked for */
	private fun handle(intent: Intent?) {
		intent ?: return
		when (intent.getStringExtra(EXTRA_TAB)) {
			"tonight" -> { nav.go(TabId.Tonight); nav.week = false }
			"plan" -> { nav.go(TabId.Tonight); nav.week = true }
			"explore" -> nav.go(TabId.Explore)
			"series", "library" -> { nav.go(TabId.Library); nav.channels = false }
			"channels" -> { nav.go(TabId.Library); nav.channels = true }
		}
		intent.getStringExtra(EXTRA_PLAY)?.takeIf { it.isNotEmpty() }?.let { nav.push(Page.Play(video = it)) }
		intent.getStringExtra(EXTRA_LIVE)?.takeIf { it.isNotEmpty() }?.let { nav.push(Page.Play(source = it)) }
	}

	override fun openCore() {
		startActivity(CoreConnection.openOrInstall(this))
	}

	override fun pip() {
		runCatching { enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build()) }
	}

	override fun share(text: String) {
		startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
	}

	override val inPip: Boolean get() = pipMode

	companion object {
		const val EXTRA_TAB = "tab"
		const val EXTRA_PLAY = "play"
		const val EXTRA_LIVE = "live"
	}
}
