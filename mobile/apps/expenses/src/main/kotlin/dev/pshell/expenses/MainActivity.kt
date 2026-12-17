package dev.pshell.expenses

import dev.pshell.lib.ui.tr
import android.Manifest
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
import dev.pshell.expenses.data.Mail
import dev.pshell.expenses.data.MailParser
import dev.pshell.expenses.ui.Nav
import dev.pshell.expenses.ui.Page
import dev.pshell.expenses.ui.Root
import dev.pshell.expenses.ui.Shell
import dev.pshell.expenses.ui.TabId
import dev.pshell.lib.link.CoreConnection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Expenses (docs/mockups/expenses-app.html). */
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

	/** what a widget, a notification, the Calendar app or a share asked for */
	private fun handle(intent: Intent?) {
		intent ?: return
		when (intent.action) {
			Intent.ACTION_SEND -> {
				val stream = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
				else @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_STREAM)
				if (stream != null && intent.type.orEmpty().startsWith("message/")) fromMail(stream)
				else newEntry(MailParser.shared(intent.getStringExtra(Intent.EXTRA_SUBJECT), intent.getStringExtra(Intent.EXTRA_TEXT)))
				return
			}
			Intent.ACTION_VIEW -> {
				intent.data?.let(::fromMail)
				return
			}
		}
		val group = intent.getStringExtra(EXTRA_GROUP).orEmpty()
		val item = intent.getStringExtra(EXTRA_ITEM).orEmpty()
		when (intent.getStringExtra(EXTRA_TAB)) {
			"overview" -> nav.go(TabId.Overview)
			"due" -> nav.go(TabId.Due)
			"receipts" -> nav.go(TabId.Receipts)
		}
		if (group.isNotEmpty()) {
			nav.go(TabId.Overview)
			nav.push(Page.Group(group))
			if (item.isNotEmpty()) nav.push(Page.Entry(group, item))
		}
	}

	/** a mail itself (message/rfc822), read off the main thread */
	private fun fromMail(uri: Uri) {
		lifecycleScope.launch {
			val raw = withContext(Dispatchers.IO) {
				runCatching { contentResolver.openInputStream(uri)?.use { String(it.readNBytes(4 shl 20), Charsets.UTF_8) } }.getOrNull()
			}
			if (raw == null) app.repo.say(dev.pshell.lib.ui.tr("Could not read the mail")) else newEntry(MailParser.rfc822(raw))
		}
	}

	private fun newEntry(mail: Mail) {
		nav.go(TabId.Overview)
		nav.push(Page.New(group = null, mail = mail, draft = MailParser.parse(mail)))
	}

	override fun openCore() {
		startActivity(CoreConnection.openOrInstall(this))
	}

	override fun openApp(app: String, key: String, value: String) {
		val intent = Intent().setClassName(app, "$app.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
		if (key.isNotEmpty()) intent.putExtra(key, value)
		try {
			startActivity(intent)
		} catch (error: android.content.ActivityNotFoundException) {
			this.app.repo.say(dev.pshell.lib.ui.tr("Not installed"))
		}
	}

	companion object {
		const val EXTRA_TAB = "tab"
		const val EXTRA_GROUP = "group"
		const val EXTRA_ITEM = "item"
	}
}
