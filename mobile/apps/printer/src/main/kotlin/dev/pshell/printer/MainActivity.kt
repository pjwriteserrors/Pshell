package dev.pshell.printer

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
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.ui.tr
import dev.pshell.printer.ui.Nav
import dev.pshell.printer.ui.Page
import dev.pshell.printer.ui.Root
import dev.pshell.printer.ui.Shell
import dev.pshell.printer.ui.TabId

/**
 * Printer (docs/mockups/redesign/structure-home-pc.html). Other apps open it
 * with `tab` (print, filament, stats), `ask` (weigh, load, swap, add) or
 * `page` (camera, settings, spool + `node` the spool's id).
 */
class MainActivity : ComponentActivity(), Shell {
	private val app get() = application as App
	private val nav = Nav()
	private val permissions = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
	private var scanned: ((String) -> Unit)? = null
	private val scanner = registerForActivityResult(ScanContract()) { result ->
		val done = scanned
		scanned = null
		result.contents?.takeIf { it.isNotBlank() }?.let { done?.invoke(it) }
	}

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

	/** what a widget, a notification or another app asked for */
	private fun handle(intent: Intent?) {
		intent ?: return
		val ask = intent.getStringExtra(EXTRA_ASK)
		when (intent.getStringExtra(EXTRA_TAB)) {
			"print" -> nav.go(TabId.Print)
			"filament" -> nav.go(TabId.Filament)
			"stats" -> nav.go(TabId.Stats)
			null -> when (ask) {
				"weigh", "add" -> nav.go(TabId.Filament)
				"load", "swap" -> nav.go(TabId.Print)
			}
		}
		if (ask in setOf("weigh", "load", "swap", "add")) nav.ask = ask
		when (intent.getStringExtra(EXTRA_PAGE)) {
			"camera" -> nav.push(Page.Camera)
			"settings" -> nav.push(Page.Settings)
			"spool" -> intent.getStringExtra(EXTRA_NODE)?.takeIf { it.isNotEmpty() }?.let { nav.push(Page.Spool(it)) }
		}
	}

	override fun openCore() {
		startActivity(CoreConnection.openOrInstall(this))
	}

	override fun openSmartHome(plug: String?, settings: Boolean) {
		val intent = Intent().setClassName(SMARTHOME, "$SMARTHOME.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
		if (settings) intent.putExtra("page", "settings")
		else intent.putExtra("tab", "sockets").apply { if (!plug.isNullOrEmpty()) putExtra("node", plug) }
		if (!start(intent)) app.repo.say(tr("Smart Home is not installed"))
	}

	override fun scan(done: (String) -> Unit): Boolean {
		if (!packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)) return false
		scanned = done
		return runCatching {
			scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("").setBeepEnabled(false).setOrientationLocked(false))
		}.onFailure { scanned = null }.isSuccess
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
		const val EXTRA_ASK = "ask"
		const val EXTRA_PAGE = "page"
		const val EXTRA_NODE = "node"
		const val SMARTHOME = "dev.pshell.smarthome"
	}
}
