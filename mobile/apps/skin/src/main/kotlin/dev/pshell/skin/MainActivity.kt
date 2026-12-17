package dev.pshell.skin

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import dev.pshell.lib.link.CoreConnection
import dev.pshell.skin.data.Slot
import dev.pshell.skin.ui.Nav
import dev.pshell.skin.ui.Root
import dev.pshell.skin.ui.Shell
import dev.pshell.skin.ui.Sheet
import dev.pshell.skin.ui.TabId
import java.io.File

/** Skin (docs/mockups/redesign/skin.html). */
class MainActivity : ComponentActivity(), Shell {
	private val app get() = application as App
	private val nav = Nav()
	private val notify = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

	private var scanned: ((String) -> Unit)? = null
	private val scanner = registerForActivityResult(ScanContract()) { result ->
		val done = scanned
		scanned = null
		result.contents?.takeIf { it.isNotBlank() }?.let { done?.invoke(it) }
	}

	private var read: ((String?) -> Unit)? = null
	private var shot: Uri? = null
	private val camera = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
		val done = read
		read = null
		val uri = shot
		if (!ok || uri == null || done == null) return@registerForActivityResult done?.invoke(null) ?: Unit
		recognise(uri, done)
	}
	private val cameraAllowed = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
		if (ok) launchCamera() else { read?.invoke(null); read = null }
	}

	override fun onCreate(savedInstanceState: Bundle?) {
		enableEdgeToEdge()
		super.onCreate(savedInstanceState)
		handle(intent)
		setContent { Root(app, this, nav) }
		val prefs = app.repo.prefs
		if (android.os.Build.VERSION.SDK_INT >= 33 && !prefs.getBoolean("askedNotify", false) &&
			ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
			prefs.edit().putBoolean("askedNotify", true).apply()
			notify.launch(Manifest.permission.POST_NOTIFICATIONS)
		}
	}

	override fun onNewIntent(intent: Intent) {
		super.onNewIntent(intent)
		handle(intent)
	}

	private fun handle(intent: Intent?) {
		val target = intent?.getStringExtra(EXTRA_OPEN) ?: return
		intent.removeExtra(EXTRA_OPEN)
		nav.go(TabId.Today)
		if (target.startsWith("notall:")) Slot.of(target.removePrefix("notall:"))?.let { nav.sheet = Sheet.NotAll(it) }
		if (target == "shower") nav.sheet = null
	}

	override fun scan(done: (String) -> Unit) {
		scanned = done
		runCatching { scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.PRODUCT_CODE_TYPES).setPrompt("").setBeepEnabled(false).setOrientationLocked(false)) }
			.onFailure { scanned = null }
	}

	override fun readIngredients(done: (String?) -> Unit) {
		read = done
		if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) launchCamera()
		else cameraAllowed.launch(Manifest.permission.CAMERA)
	}

	private fun launchCamera() {
		val dir = File(cacheDir, "shots").apply { mkdirs() }
		val file = File(dir, "ingredients.jpg")
		val uri = FileProvider.getUriForFile(this, "dev.pshell.skin.files", file)
		shot = uri
		runCatching { camera.launch(uri) }.onFailure { read?.invoke(null); read = null }
	}

	/** on the phone, no download: ML Kit's bundled Latin model */
	private fun recognise(uri: Uri, done: (String?) -> Unit) {
		val image = runCatching { InputImage.fromFilePath(this, uri) }.getOrNull() ?: return done(null)
		val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
		recognizer.process(image)
			.addOnSuccessListener { done(it.text) }
			.addOnFailureListener { done(null) }
			.addOnCompleteListener {
				recognizer.close()
				runCatching { File(cacheDir, "shots/ingredients.jpg").delete() }
			}
	}

	override fun openCore() {
		startActivity(CoreConnection.openOrInstall(this))
	}

	companion object {
		const val EXTRA_OPEN = "open"
	}
}
