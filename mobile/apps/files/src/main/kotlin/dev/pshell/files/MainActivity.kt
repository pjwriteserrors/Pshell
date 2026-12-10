package dev.pshell.files

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.FileProvider
import dev.pshell.files.data.Format
import dev.pshell.files.data.Outgoing
import dev.pshell.files.ui.DownloadsView
import dev.pshell.files.ui.Nav
import dev.pshell.files.ui.Root
import dev.pshell.files.ui.Shell
import dev.pshell.files.ui.TabId
import dev.pshell.files.work.Notes
import dev.pshell.lib.link.CoreConnection
import java.io.File

/** Files (docs/mockups/files-app.html). */
class MainActivity : ComponentActivity(), Shell {
	private val app get() = application as App
	private val nav = Nav()
	private val permissions = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
	private var picked: ((List<Outgoing>) -> Unit)? = null
	private val picker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
		val done = picked
		picked = null
		if (done != null && uris.isNotEmpty()) done(uris.mapNotNull { outgoing(this, it) })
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

	/** a tab from a notification or a widget, a magnet link, a magnet shared to the app */
	private fun handle(intent: Intent?) {
		intent ?: return
		val magnet = intent.getStringExtra(EXTRA_MAGNET) ?: intent.data?.takeIf { it.scheme == "magnet" }?.toString()
		if (magnet != null && Format.isTorrent(magnet)) {
			app.repo.magnet.value = magnet
			nav.go(TabId.Downloads)
			nav.downloads = DownloadsView.Torrents
			return
		}
		when (intent.getStringExtra(EXTRA_TAB)) {
			TAB_DOWNLOADS -> nav.go(TabId.Downloads)
			TAB_SHELVES -> {
				nav.go(TabId.Shelves)
				if (intent.getBooleanExtra(EXTRA_ADD, false)) {
					val pc = app.repo.pc()?.takeIf { it.linked } ?: return app.repo.say("No PC is connected")
					pickFiles { files -> app.repo.upload(pc, files, shelf = app.repo.shelves.value.open.firstOrNull()?.id ?: "new", to = "Shelf") }
				}
			}
			TAB_TRANSFERS -> nav.go(TabId.Transfers)
		}
	}

	override fun openCore() {
		startActivity(CoreConnection.openOrInstall(this))
	}

	override fun pickFiles(done: (List<Outgoing>) -> Unit) {
		picked = done
		runCatching { picker.launch(arrayOf("*/*")) }.onFailure { picked = null }
	}

	private fun uriOf(file: File): Uri = FileProvider.getUriForFile(this, "$packageName.files", file)

	override fun openFile(file: File, name: String) {
		val uri = uriOf(file)
		val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, Notes.mimeOf(name)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
		runCatching { startActivity(Intent.createChooser(view, name)) }.onFailure { app.repo.say("No app opens $name") }
	}

	override fun share(file: File, name: String) {
		val uri = uriOf(file)
		val send = Intent(Intent.ACTION_SEND).setType(Notes.mimeOf(name)).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
		runCatching { startActivity(Intent.createChooser(send, name)) }
	}

	override fun openUri(uri: String, name: String) {
		val view = Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(uri), Notes.mimeOf(name)).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
		try {
			startActivity(view)
		} catch (error: ActivityNotFoundException) {
			app.repo.say("No app opens $name")
		} catch (error: SecurityException) {
			app.repo.say("$name is gone")
		}
	}

	override fun openUrl(url: String) {
		runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
	}

	override fun copy(text: String) {
		getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("", text))
	}

	override fun openApp(pkg: String) {
		val launch = packageManager.getLaunchIntentForPackage(pkg)
		if (launch != null) startActivity(launch) else app.repo.say("Not installed")
	}

	companion object {
		const val EXTRA_TAB = "tab"
		const val EXTRA_ADD = "add"
		const val EXTRA_MAGNET = "magnet"
		const val TAB_DOWNLOADS = "downloads"
		const val TAB_SHELVES = "shelves"
		const val TAB_TRANSFERS = "transfers"

		/** A file of the phone, opened now: its name, size and type. */
		fun outgoing(context: Context, uri: Uri): Outgoing? {
			val resolver = context.contentResolver
			var name = uri.lastPathSegment?.substringAfterLast('/') ?: "file"
			var size = -1L
			runCatching {
				resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE), null, null, null)?.use {
					if (it.moveToFirst()) {
						name = it.getString(0) ?: name
						size = if (it.isNull(1)) -1L else it.getLong(1)
					}
				}
			}
			val type = runCatching { resolver.getType(uri) }.getOrNull() ?: Notes.mimeOf(name)
			val input = runCatching { resolver.openInputStream(uri) }.getOrNull() ?: return null
			return Outgoing(name, size, type, input)
		}
	}
}
