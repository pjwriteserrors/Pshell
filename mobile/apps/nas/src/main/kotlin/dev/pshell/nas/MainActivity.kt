package dev.pshell.nas

import dev.pshell.lib.ui.tr
import android.Manifest
import android.app.PictureInPictureParams
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.webkit.MimeTypeMap
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.FileProvider
import androidx.core.app.PictureInPictureModeChangedInfo
import androidx.core.util.Consumer
import dev.pshell.lib.link.CoreConnection
import dev.pshell.nas.data.Entry
import dev.pshell.nas.data.Kinds
import dev.pshell.nas.ui.Nav
import dev.pshell.nas.ui.Page
import dev.pshell.nas.ui.Root
import dev.pshell.nas.ui.Shell
import dev.pshell.nas.ui.Tab
import java.io.File

/** NAS (docs/mockups/nas-app.html). */
class MainActivity : ComponentActivity(), Shell {
	private val app get() = application as App
	private val nav = Nav()
	private var picked: ((List<android.net.Uri>) -> Unit)? = null
	private var granted: ((Boolean) -> Unit)? = null
	private var pipMode by mutableStateOf(false)

	private val picker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
		picked?.invoke(uris)
		picked = null
	}
	private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
		granted?.invoke(result.entries.filter { it.key != Manifest.permission.POST_NOTIFICATIONS && it.key != Manifest.permission.ACCESS_MEDIA_LOCATION }.all { it.value })
		granted = null
	}
	private val pipListener = Consumer<PictureInPictureModeChangedInfo> { pipMode = it.isInPictureInPictureMode }

	override fun onCreate(savedInstanceState: Bundle?) {
		enableEdgeToEdge()
		super.onCreate(savedInstanceState)
		handle(intent)
		addOnPictureInPictureModeChangedListener(pipListener)
		if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
			!app.repo.prefs.getBoolean("asked-notifications", false)) {
			app.repo.prefs.edit().putBoolean("asked-notifications", true).apply()
			permissions.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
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

	/** what a widget or a notification asked for */
	private fun handle(intent: Intent?) {
		intent ?: return
		when (intent.getStringExtra(EXTRA_TAB)) {
			"files" -> dev.pshell.nas.ui.openInFiles(this)
			"photos" -> nav.go(Tab.Photos)
			"activity" -> nav.go(Tab.Activity)
			"storage" -> nav.go(Tab.Storage)
		}
		intent.getStringExtra(EXTRA_OPEN)?.let { path ->
			val name = path.substringAfterLast('/')
			nav.push(Page.View(Entry(name, path, false, 0, 0.0, "", Kinds.of(name), false, false)))
		}
		if (intent.getBooleanExtra(EXTRA_YEAR_AGO, false)) {
			nav.go(Tab.Photos)
			app.repo.yearAgo.value?.let { nav.push(Page.Photos(tr("A year ago"), it.photos)) }
		}
	}

	override fun openCore() {
		startActivity(CoreConnection.openOrInstall(this))
	}

	override fun pickFiles(done: (List<android.net.Uri>) -> Unit) {
		picked = done
		picker.launch(arrayOf("*/*"))
	}

	override fun openWith(file: File) {
		val type = MimeTypeMap.getSingleton().getMimeTypeFromExtension(file.extension.lowercase()) ?: "application/octet-stream"
		val uri = FileProvider.getUriForFile(this, "$packageName.files", file)
		val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, type).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
		runCatching { startActivity(Intent.createChooser(view, file.name)) }
	}

	override fun shareText(text: String) {
		startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), null))
	}

	override fun pip() {
		runCatching { enterPictureInPictureMode(PictureInPictureParams.Builder().setAspectRatio(Rational(16, 9)).build()) }
	}

	override fun ask(permissions: Array<String>, done: (Boolean) -> Unit) {
		if (permissions.all { checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) {
			done(true)
			return
		}
		granted = done
		this.permissions.launch(permissions)
	}

	override val inPip: Boolean get() = pipMode

	companion object {
		const val EXTRA_TAB = "tab"
		const val EXTRA_OPEN = "open"
		const val EXTRA_YEAR_AGO = "year-ago"
	}
}
