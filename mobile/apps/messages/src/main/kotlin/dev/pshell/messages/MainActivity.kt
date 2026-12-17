package dev.pshell.messages

import dev.pshell.lib.ui.tr
import android.Manifest
import android.app.DatePickerDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import dev.pshell.lib.link.CoreConnection
import dev.pshell.messages.ui.Nav
import dev.pshell.messages.ui.Page
import dev.pshell.messages.ui.Root
import dev.pshell.messages.ui.Shell
import dev.pshell.messages.ui.TabId
import java.io.File
import java.time.LocalDate

/** Messages (docs/mockups/messages-app.html). */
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

	/** a chat from a notification or a widget, a mailto: link */
	private fun handle(intent: Intent?) {
		intent ?: return
		intent.getStringExtra(EXTRA_CHAT)?.let { chat ->
			nav.go(TabId.Inbox)
			nav.push(if (chat == "compose") Page.Compose() else Page.Chat(chat))
			return
		}
		val data = intent.data
		if (data?.scheme == "mailto") {
			val to = data.schemeSpecificPart.substringBefore('?')
			val subject = Uri.parse("mailto:?" + data.schemeSpecificPart.substringAfter('?', "")).getQueryParameter("subject").orEmpty()
			nav.go(TabId.Inbox)
			nav.push(Page.Compose(Uri.decode(to), subject))
		}
	}

	override fun openCore() {
		startActivity(CoreConnection.openOrInstall(this))
	}

	override fun openAssistant() {
		val open = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setPackage(ASSISTANT)
			.putExtra("page", "settings").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
		runCatching { startActivity(open) }.onFailure { app.repo.say(tr("Assistant is not installed")) }
	}

	override fun openFile(file: File, type: String) {
		val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
		val mime = type.ifEmpty { contentResolver.getType(uri) ?: "application/octet-stream" }
		val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
		runCatching { startActivity(Intent.createChooser(view, file.name)) }
			.onFailure { app.repo.say(tr("No app opens %s", file.name)) }
	}

	override fun copy(text: String) {
		getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("", text))
	}

	override fun pickDay(done: (LocalDate) -> Unit) {
		val today = LocalDate.now()
		DatePickerDialog(this, { _, year, month, day -> done(LocalDate.of(year, month + 1, day)) }, today.year, today.monthValue - 1, today.dayOfMonth)
			.apply { datePicker.minDate = System.currentTimeMillis() - 1000 }.show()
	}

	companion object {
		const val EXTRA_CHAT = "chat"
		const val ASSISTANT = "dev.pshell.chat"
	}
}
