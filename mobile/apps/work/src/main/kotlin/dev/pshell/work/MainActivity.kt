package dev.pshell.work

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
import dev.pshell.lib.link.CoreConnection
import dev.pshell.work.ui.Nav
import dev.pshell.work.ui.Page
import dev.pshell.work.ui.READING
import dev.pshell.work.ui.offerOf
import dev.pshell.work.ui.Root
import dev.pshell.work.ui.Shell
import dev.pshell.work.ui.TabId

/** Work (docs/mockups/work-app.html). */
class MainActivity : ComponentActivity(), Shell {
	private val app get() = application as App
	private val nav = Nav()
	private val permissions = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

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

	/** what a widget or a notification asked for */
	private fun handle(intent: Intent?) {
		val shared = when (intent?.action) {
			Intent.ACTION_SEND -> intent.getStringExtra(Intent.EXTRA_TEXT)
			Intent.ACTION_PROCESS_TEXT -> intent.getCharSequenceExtra(Intent.EXTRA_PROCESS_TEXT)?.toString()
			else -> null
		}
		if (!shared.isNullOrBlank()) {
			offerOf(app, shared, intent?.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty())?.let {
				nav.go(TabId.Todos)
				nav.todosView = READING
				nav.offer = it
			}
			return
		}
		when (intent?.getStringExtra(EXTRA_TAB)) {
			"track" -> nav.go(TabId.Track)
			"start" -> {
				nav.go(TabId.Track)
				nav.push(Page.Start)
			}
			"days" -> nav.go(TabId.Days)
			"todos" -> nav.go(TabId.Todos)
			// agents live in System now (an old widget or notification)
			"agents" -> Links.agents(this)?.let { runCatching { startActivity(it) } } ?: nav.go(TabId.Track)
		}
	}

	override fun openCore() {
		startActivity(CoreConnection.openOrInstall(this))
	}

	override fun askQuiet() {
		runCatching { startActivity(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }
	}

	override fun askUsage() {
		runCatching { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS, Uri.parse("package:$packageName"))) }
			.onFailure { runCatching { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) } }
	}

	companion object {
		const val EXTRA_TAB = "tab"
	}
}
