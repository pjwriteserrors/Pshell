package dev.pshell.games

import dev.pshell.lib.ui.tr
import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.lifecycleScope
import dev.pshell.games.data.Share
import dev.pshell.games.ui.Nav
import dev.pshell.games.ui.Page
import dev.pshell.games.ui.Root
import dev.pshell.games.ui.Shell
import dev.pshell.games.ui.TabId
import dev.pshell.lib.link.CoreConnection
import kotlinx.coroutines.launch

/** Games (docs/mockups/games-app.html). */
class MainActivity : ComponentActivity(), Shell {
	private val app get() = application as App
	private val nav = Nav()
	private val permissions = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

	override fun onCreate(savedInstanceState: Bundle?) {
		enableEdgeToEdge()
		super.onCreate(savedInstanceState)
		handle(intent)
		if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
			!app.repo.prefs.getBoolean("asked-notifications", false)) {
			app.repo.prefs.edit().putBoolean("asked-notifications", true).apply()
			permissions.launch(Manifest.permission.POST_NOTIFICATIONS)
		}
		setContent { Root(app, this, nav) }
	}

	override fun onNewIntent(intent: Intent) {
		super.onNewIntent(intent)
		handle(intent)
	}

	/** what a widget, a notification or a share asked for */
	private fun handle(intent: Intent?) {
		intent ?: return
		if (intent.action == Intent.ACTION_SEND) {
			val text = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
			val request = Share.parse(text, intent.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty())
			nav.go(TabId.Deals)
			nav.deal = 1
			if (request == null) app.repo.say(tr("No store page in it"))
			else lifecycleScope.launch { app.repo.wish(request)?.let { app.repo.say(tr("%s is on the wish list", it.title)) } }
			return
		}
		when (intent.getStringExtra(EXTRA_TAB)) {
			"library" -> nav.go(TabId.Library)
			"stats" -> nav.go(TabId.Stats)
			"free" -> { nav.go(TabId.Deals); nav.deal = 0 }
			"wishlist" -> { nav.go(TabId.Deals); nav.deal = 1 }
		}
		intent.getStringExtra(EXTRA_GAME)?.takeIf { it.isNotEmpty() }?.let { key ->
			nav.go(TabId.Library)
			nav.push(Page.Game(key))
			if (intent.getBooleanExtra(EXTRA_PLAY, false)) nav.play = key
			if (intent.getBooleanExtra(EXTRA_ON_PC, false)) nav.sheet = dev.pshell.games.ui.Play(key, stream = false)
		}
	}

	override fun openCore() {
		startActivity(CoreConnection.openOrInstall(this))
	}

	override fun open(url: String) {
		if (url.isEmpty()) return
		start(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
	}

	override fun start(intent: Intent): Boolean = try {
		startActivity(intent)
		true
	} catch (error: ActivityNotFoundException) {
		false
	} catch (error: SecurityException) {
		false
	}

	companion object {
		const val EXTRA_TAB = "tab"
		const val EXTRA_GAME = "game"
		const val EXTRA_PLAY = "play"
		const val EXTRA_ON_PC = "onPc"
	}
}
