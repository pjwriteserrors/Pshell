package dev.pshell.remote

import android.content.ClipboardManager
import android.content.Intent
import android.os.Bundle
import android.view.KeyEvent
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import dev.pshell.lib.link.CoreConnection
import dev.pshell.remote.ui.Nav
import dev.pshell.remote.ui.Page
import dev.pshell.remote.ui.Root
import dev.pshell.remote.ui.Shell
import dev.pshell.remote.ui.Tab

/** Remote (docs/mockups/remote-app.html). */
class MainActivity : ComponentActivity(), Shell {
	private val app get() = application as App
	private val nav = Nav()

	override var volumeKeys: ((up: Boolean) -> Boolean)? = null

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

	/** what a widget asked for */
	private fun handle(intent: Intent?) {
		intent ?: return
		intent.getStringExtra(EXTRA_PC)?.takeIf { it.isNotEmpty() }?.let { app.remote.choose(it) }
		when (intent.getStringExtra(EXTRA_OPEN)) {
			"pc" -> nav.go(Tab.Pc)
			"touchpad" -> { nav.typing = false; nav.go(Tab.Touchpad) }
			"keyboard" -> { nav.typing = true; nav.go(Tab.Touchpad) }
			"media" -> nav.go(Tab.Media)
			"commands" -> nav.go(Tab.Commands)
			"stream" -> nav.go(Tab.Pc).also { nav.streaming = true }
		}
	}

	override fun dispatchKeyEvent(event: KeyEvent): Boolean {
		val handler = volumeKeys
		if (handler != null && (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP || event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)) {
			if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
				if (handler(event.keyCode == KeyEvent.KEYCODE_VOLUME_UP)) return true
			} else return true
		}
		return super.dispatchKeyEvent(event)
	}

	override fun openCore() {
		startActivity(CoreConnection.openOrInstall(this))
	}

	override fun start(intent: Intent): Boolean = runCatching { startActivity(intent) }.isSuccess

	override fun clipboardText(): String? =
		(getSystemService(CLIPBOARD_SERVICE) as ClipboardManager).primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(this)?.toString()

	override fun keepScreenOn(on: Boolean) {
		if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
		else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
	}

	companion object {
		const val EXTRA_OPEN = "open"
		const val EXTRA_PC = "pc"
	}
}
