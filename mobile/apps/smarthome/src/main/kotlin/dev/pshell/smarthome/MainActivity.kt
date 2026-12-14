package dev.pshell.smarthome

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import dev.pshell.lib.link.CoreConnection
import dev.pshell.smarthome.ui.Nav
import dev.pshell.smarthome.ui.Page
import dev.pshell.smarthome.ui.Root
import dev.pshell.smarthome.ui.Shell
import dev.pshell.smarthome.ui.TabId

/** Smart Home (docs/mockups/smarthome-app.html). */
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

	/** what a widget or a notification asked for */
	private fun handle(intent: Intent?) {
		intent ?: return
		when (intent.getStringExtra(EXTRA_TAB)) {
			"home" -> nav.go(TabId.Home)
			"light" -> nav.go(TabId.Light)
			"energy" -> nav.go(TabId.Energy)
			"devices" -> nav.go(TabId.Devices)
		}
		val node = intent.getStringExtra(EXTRA_NODE).orEmpty()
		when (intent.getStringExtra(EXTRA_PAGE)) {
			"strip" -> if (node.isNotEmpty()) nav.push(Page.Strip(node))
			"washer" -> if (node.isNotEmpty()) nav.push(Page.Washer(node))
			"vacuum" -> if (node.isNotEmpty()) nav.push(Page.Vacuum(node))
			"printer" -> nav.push(Page.Printer(node))
			"plug" -> if (node.isNotEmpty()) nav.push(Page.Plug(node))
			"reading" -> {
				nav.go(TabId.Energy)
				nav.askReading = true
			}
		}
	}

	override fun openCore() {
		startActivity(CoreConnection.openOrInstall(this))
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
		const val EXTRA_PAGE = "page"
		const val EXTRA_NODE = "node"
	}
}
