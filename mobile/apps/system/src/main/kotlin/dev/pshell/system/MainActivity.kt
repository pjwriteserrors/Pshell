package dev.pshell.system

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import dev.pshell.lib.link.CoreConnection
import dev.pshell.system.ui.Nav
import dev.pshell.system.ui.Page
import dev.pshell.system.ui.Root
import dev.pshell.system.ui.Shell
import dev.pshell.system.ui.TabId
import java.io.InputStream

/** A file of the phone, opened while its grant lasts. */
class Outgoing(val name: String, val size: Long, val type: String, val input: InputStream)

/** System (docs/mockups/system-app.html). */
class MainActivity : ComponentActivity(), Shell {
	private val app get() = application as App
	private val nav = Nav()
	private val permissions = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
	private var picked: ((List<Outgoing>) -> Unit)? = null
	private val picker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
		val done = picked
		picked = null
		if (done != null && uris.isNotEmpty()) done(uris.mapNotNull(::outgoing))
	}

	override fun onCreate(savedInstanceState: Bundle?) {
		enableEdgeToEdge()
		super.onCreate(savedInstanceState)
		if (savedInstanceState == null) handle(intent)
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

	/** a tab (and a PC) from a notification or a widget */
	private fun handle(intent: Intent?) {
		intent ?: return
		intent.getStringExtra(EXTRA_PC)?.takeIf { it.isNotEmpty() }?.let(app.repo::select)
		when (intent.getStringExtra(EXTRA_TAB)) {
			TAB_MONITOR -> nav.go(TabId.Monitor)
			TAB_TASKS -> { nav.go(TabId.Tasks); nav.agents = intent.getStringExtra(EXTRA_VIEW) == TAB_AGENTS }
			TAB_AGENTS -> { nav.go(TabId.Tasks); nav.agents = true }
			TAB_ACCESS -> nav.go(TabId.Access)
			TAB_LOOK -> nav.go(TabId.Look)
			TAB_UPDATES -> { nav.go(TabId.Monitor); nav.push(Page.Updates) }
			TAB_SOUNDS -> { nav.go(TabId.Look); nav.push(Page.Sounds) }
			TAB_DAILY -> { nav.go(TabId.Look); nav.push(Page.Daily) }
			TAB_SETTINGS -> { nav.go(TabId.Monitor); nav.push(Page.Settings) }
			null -> if (intent.getStringExtra(EXTRA_VIEW) == TAB_AGENTS) { nav.go(TabId.Tasks); nav.agents = true }
		}
	}

	override fun openCore() {
		startActivity(CoreConnection.openOrInstall(this))
	}

	override fun pickFiles(images: Boolean, done: (List<Outgoing>) -> Unit) {
		picked = done
		runCatching { picker.launch(arrayOf(if (images) "image/*" else "*/*")) }.onFailure { picked = null }
	}

	override fun openUrl(url: String) {
		runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
	}

	override fun vpnSettings() {
		runCatching { startActivity(Intent(Settings.ACTION_VPN_SETTINGS)) }
	}

	private fun outgoing(uri: Uri): Outgoing? {
		var name = uri.lastPathSegment?.substringAfterLast('/') ?: "file"
		var size = -1L
		runCatching {
			contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
				if (it.moveToFirst()) {
					name = it.getString(0) ?: name
					size = if (it.isNull(1)) -1L else it.getLong(1)
				}
			}
		}
		val type = runCatching { contentResolver.getType(uri) }.getOrNull() ?: "application/octet-stream"
		val input = runCatching { contentResolver.openInputStream(uri) }.getOrNull() ?: return null
		return Outgoing(name, size, type, input)
	}

	companion object {
		const val EXTRA_TAB = "tab"
		const val EXTRA_PC = "pc"
		const val TAB_MONITOR = "monitor"
		const val TAB_TASKS = "tasks"
		/** with tab=tasks: `agents` shows the agents segment (Work's and netcore's links) */
		const val EXTRA_VIEW = "view"
		const val TAB_UPDATES = "updates"
		const val TAB_AGENTS = "agents"
		const val TAB_ACCESS = "access"
		const val TAB_LOOK = "look"
		const val TAB_SOUNDS = "sounds"
		const val TAB_DAILY = "daily"
		const val TAB_SETTINGS = "settings"
	}
}
