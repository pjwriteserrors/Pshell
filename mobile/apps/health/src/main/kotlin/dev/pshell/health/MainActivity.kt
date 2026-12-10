package dev.pshell.health

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import dev.pshell.health.ui.Nav
import dev.pshell.health.ui.Page
import dev.pshell.health.ui.Root
import dev.pshell.health.ui.Shell
import dev.pshell.health.ui.TabId
import dev.pshell.lib.link.CoreConnection

/** Health (docs/mockups/health-app.html). */
class MainActivity : ComponentActivity(), Shell {
	private val app get() = application as App
	private val nav = Nav()
	private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
	private var picked: ((java.io.File) -> Unit)? = null
	private val picker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
		val done = picked
		picked = null
		if (uri == null || done == null) return@registerForActivityResult
		val copy = java.io.File(cacheDir, "gadgetbridge.db")
		runCatching { contentResolver.openInputStream(uri)!!.use { i -> copy.outputStream().use { i.copyTo(it) } } }.onSuccess { done(copy) }
	}

	override fun onCreate(savedInstanceState: Bundle?) {
		enableEdgeToEdge()
		super.onCreate(savedInstanceState)
		if (savedInstanceState == null) handle(intent)
		if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
			!app.prefs.raw.getBoolean("asked-notifications", false)) {
			app.prefs.raw.edit().putBoolean("asked-notifications", true).apply()
			permissions.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
		}
		setContent { Root(app, this, nav) }
	}

	override fun onNewIntent(intent: Intent) {
		super.onNewIntent(intent)
		handle(intent)
	}

	/** a tab or a sheet from a widget */
	private fun handle(intent: Intent?) {
		when (intent?.getStringExtra(EXTRA_OPEN)) {
			OPEN_SLEEP -> nav.go(TabId.Sleep)
			OPEN_WATER -> {
				nav.go(TabId.Today)
				nav.push(Page.Water)
			}
			OPEN_HEADACHE -> {
				nav.go(TabId.Today)
				nav.headache()
			}
			OPEN_TODAY -> nav.go(TabId.Today)
		}
	}

	override fun openCore() {
		startActivity(CoreConnection.openOrInstall(this))
	}

	override fun ask(vararg permissions: String) {
		val missing = permissions.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }
		if (missing.isNotEmpty()) runCatching { this.permissions.launch(missing.toTypedArray()) }
	}

	override fun listenerSettings() {
		runCatching { startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
	}

	override fun pickFile(done: (java.io.File) -> Unit) {
		picked = done
		runCatching { picker.launch(arrayOf("*/*")) }.onFailure { picked = null }
	}

	override fun openUrl(url: String) {
		runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
	}

	companion object {
		const val EXTRA_OPEN = "open"
		const val OPEN_TODAY = "today"
		const val OPEN_SLEEP = "sleep"
		const val OPEN_WATER = "water"
		const val OPEN_HEADACHE = "headache"
	}
}
