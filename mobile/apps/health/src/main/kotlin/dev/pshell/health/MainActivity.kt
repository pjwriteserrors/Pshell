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
import dev.pshell.health.ui.CardsPage
import dev.pshell.health.ui.Nav
import dev.pshell.health.ui.Page
import dev.pshell.health.ui.Root
import dev.pshell.health.ui.Shell
import dev.pshell.health.ui.TabId
import dev.pshell.health.ui.WatchTab
import android.graphics.Bitmap
import android.view.WindowManager
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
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

	private var scanned: ((String) -> Unit)? = null
	private val scanner = registerForActivityResult(ScanContract()) { result ->
		val done = scanned
		scanned = null
		result.contents?.takeIf { it.isNotBlank() }?.let { done?.invoke(it) }
	}
	private var shot: ((Bitmap) -> Unit)? = null
	private val camera = registerForActivityResult(ActivityResultContracts.TakePicturePreview()) { bitmap ->
		val done = shot
		shot = null
		if (bitmap != null) done?.invoke(bitmap)
	}
	private val cameraAllowed = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
		if (ok) runCatching { camera.launch(null) }.onFailure { shot = null } else shot = null
	}
	private val gallery = registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
		val done = shot
		shot = null
		if (uri == null || done == null) return@registerForActivityResult
		runCatching {
			val source = android.graphics.ImageDecoder.createSource(contentResolver, uri)
			android.graphics.ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
				decoder.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
				val side = maxOf(info.size.width, info.size.height)
				if (side > 1280) decoder.setTargetSampleSize(side / 1280)
			}
		}.onSuccess(done)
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

	override fun onDestroy() {
		// a running workout ends with the app: saved when a set was logged, the watch's live heart rate let go
		if (!isChangingConfigurations) nav.train.session?.let { nav.train.session = null; it.finish() }
		super.onDestroy()
	}

	override fun onNewIntent(intent: Intent) {
		super.onNewIntent(intent)
		handle(intent)
	}

	/** a tab or a sheet from a widget */
	private fun handle(intent: Intent?) {
		when (intent?.getStringExtra(EXTRA_OPEN)) {
			OPEN_SLEEP -> nav.go(WatchTab.Sleep)
			OPEN_WATER -> {
				nav.go(TabId.Plan)
				nav.push(Page.Water)
			}
			OPEN_HEADACHE -> {
				nav.go(TabId.Plan)
				nav.headache()
			}
			OPEN_TODAY -> nav.go(WatchTab.Today)
			OPEN_PLAN -> nav.go(TabId.Plan)
			OPEN_PHOTO -> {
				nav.go(TabId.Plan)
				nav.push(Page.Camera)
			}
			OPEN_MEASURE -> {
				nav.go(TabId.Plan)
				nav.push(Page.Measure())
			}
			OPEN_WEEK -> {
				nav.go(TabId.Plan)
				nav.push(CardsPage.Week)
			}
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

	override fun scan(done: (String) -> Unit) {
		scanned = done
		runCatching { scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.PRODUCT_CODE_TYPES).setPrompt("").setBeepEnabled(false).setOrientationLocked(false)) }
			.onFailure { scanned = null }
	}

	override fun photo(gallery: Boolean, done: (Bitmap) -> Unit) {
		shot = done
		if (gallery) {
			runCatching { this.gallery.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }.onFailure { shot = null }
		} else if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
			runCatching { camera.launch(null) }.onFailure { shot = null }
		} else cameraAllowed.launch(Manifest.permission.CAMERA)
	}

	override fun keepOn(on: Boolean) {
		if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
	}

	override fun openUrl(url: String) {
		runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
	}

	companion object {
		const val EXTRA_OPEN = "open"
		const val OPEN_TODAY = "today"
		const val OPEN_PHOTO = "photo"
		const val OPEN_MEASURE = "measure"
		const val OPEN_WEEK = "week"
		const val OPEN_SLEEP = "sleep"
		const val OPEN_WATER = "water"
		const val OPEN_HEADACHE = "headache"
		const val OPEN_PLAN = "plan"
	}
}
