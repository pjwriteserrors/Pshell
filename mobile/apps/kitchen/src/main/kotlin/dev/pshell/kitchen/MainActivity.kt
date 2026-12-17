package dev.pshell.kitchen

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import android.os.Bundle
import android.util.Base64
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import dev.pshell.kitchen.data.firstLink
import dev.pshell.kitchen.data.videoSite
import dev.pshell.kitchen.ui.Nav
import dev.pshell.kitchen.ui.Root
import dev.pshell.kitchen.ui.Shell
import dev.pshell.kitchen.ui.Sheet
import dev.pshell.kitchen.ui.TabId
import dev.pshell.lib.link.CoreConnection
import java.io.ByteArrayOutputStream
import java.io.File

/** Kitchen (docs/mockups/redesign/kitchen.html). */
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

	private var took: ((Uri?) -> Unit)? = null
	private var shot: Uri? = null
	private val camera = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
		val done = took
		took = null
		done?.invoke(if (ok) shot else null)
	}
	private val cameraAllowed = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
		if (ok) launchCamera() else { took?.invoke(null); took = null }
	}
	private var picked: ((List<Uri>) -> Unit)? = null
	private val gallery = registerForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(6)) { uris ->
		val done = picked
		picked = null
		done?.invoke(uris)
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

	/** a widget's tab, or what another app shared: a link (page or video) or photos */
	private fun handle(intent: Intent?) {
		intent ?: return
		intent.getStringExtra(EXTRA_OPEN)?.let { target ->
			intent.removeExtra(EXTRA_OPEN)
			when {
				target == "shop" -> nav.go(TabId.Shop)
				target == "shop-add" -> { nav.go(TabId.Shop); nav.focusAdd = true }
				target == "receipt" -> { nav.go(TabId.Shop); nav.sheet = Sheet.Done }
				target == "pantry" -> nav.go(TabId.Pantry)
				target == "use" -> { nav.go(TabId.Pantry); nav.pantry = "use" }
				target.startsWith("rc:") -> { nav.go(TabId.Cook); nav.push(dev.pshell.kitchen.ui.Page.Recipe(target)) }
				else -> nav.go(TabId.Cook)
			}
		}
		when (intent.action) {
			Intent.ACTION_SEND -> {
				if (intent.type?.startsWith("image/") == true) {
					@Suppress("DEPRECATION") val uri = intent.getParcelableExtra<Uri>(Intent.EXTRA_STREAM)
					if (uri != null) { nav.go(TabId.Cook); nav.sheet = Sheet.New(mode = "photo", photos = photos(listOf(uri))) }
				} else {
					val text = (intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty() + " " + intent.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty()).trim()
					val link = firstLink(text)
					if (link != null) { nav.go(TabId.Cook); nav.sheet = Sheet.New(mode = if (videoSite(link) != null) "video" else "link", url = link, auto = true) }
				}
				intent.action = null
			}
			Intent.ACTION_SEND_MULTIPLE -> {
				@Suppress("DEPRECATION") val uris = intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM).orEmpty()
				if (uris.isNotEmpty()) { nav.go(TabId.Cook); nav.sheet = Sheet.New(mode = "photo", photos = photos(uris)) }
				intent.action = null
			}
		}
	}

	override fun scan(done: (String) -> Unit) {
		scanned = done
		runCatching { scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.PRODUCT_CODE_TYPES).setPrompt("").setBeepEnabled(false).setOrientationLocked(false)) }
			.onFailure { scanned = null }
	}

	override fun photo(done: (Uri?) -> Unit) {
		took = done
		if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) launchCamera()
		else cameraAllowed.launch(Manifest.permission.CAMERA)
	}

	override fun pick(done: (List<Uri>) -> Unit) {
		picked = done
		runCatching { gallery.launch(androidx.activity.result.PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }.onFailure { picked = null }
	}

	private fun launchCamera() {
		val dir = File(cacheDir, "shots").apply { mkdirs() }
		val file = File(dir, "shot-${System.currentTimeMillis()}.jpg")
		val uri = FileProvider.getUriForFile(this, "dev.pshell.kitchen.files", file)
		shot = uri
		runCatching { camera.launch(uri) }.onFailure { took?.invoke(null); took = null }
	}

	/** on the phone, no download: ML Kit's bundled Latin model */
	override fun read(uri: Uri, done: (String?) -> Unit) {
		val image = runCatching { InputImage.fromFilePath(this, uri) }.getOrNull() ?: return done(null)
		val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
		recognizer.process(image)
			.addOnSuccessListener { done(it.text) }
			.addOnFailureListener { done(null) }
			.addOnCompleteListener { recognizer.close() }
	}

	/**
	 * photos for Claude: upright, JPEG, small enough for a sync record of its own
	 * (pcore takes 64 KB a record; base64 ≤ 60 000 characters, about 1200 px)
	 */
	override fun photos(uris: List<Uri>): List<String> = uris.take(6).mapNotNull { uri ->
		runCatching {
			val bytes = contentResolver.openInputStream(uri)!!.use { it.readBytes() }
			val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
			BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
			var sample = 1
			while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= 1400) sample *= 2
			val source = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
			val turn = when (ExifInterface(bytes.inputStream()).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)) {
				ExifInterface.ORIENTATION_ROTATE_90 -> 90f
				ExifInterface.ORIENTATION_ROTATE_180 -> 180f
				ExifInterface.ORIENTATION_ROTATE_270 -> 270f
				else -> 0f
			}
			var side = 1400
			var out: ByteArray
			while (true) {
				val longest = maxOf(source.width, source.height)
				val scale = minOf(1f, side.toFloat() / longest)
				val m = Matrix().apply { postScale(scale, scale); postRotate(turn) }
				val bmp = Bitmap.createBitmap(source, 0, 0, source.width, source.height, m, true)
				var quality = 70
				do {
					out = ByteArrayOutputStream().also { bmp.compress(Bitmap.CompressFormat.JPEG, quality, it) }.toByteArray()
					quality -= 10
				} while (out.size > 44_000 && quality >= 40)
				if (out.size <= 44_000 || side <= 700) break
				side -= 200
			}
			Base64.encodeToString(out, Base64.NO_WRAP).takeIf { it.length <= 60_000 }
		}.getOrNull()
	}

	override fun keepAwake(on: Boolean) {
		if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
	}

	override fun openCore() {
		startActivity(CoreConnection.openOrInstall(this))
	}

	override fun open(url: String) {
		runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
	}

	override fun openApp(app: String, tab: String) {
		val intent = Intent().setClassName(app, "$app.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
		if (tab.isNotEmpty()) intent.putExtra("tab", tab)
		try {
			startActivity(intent)
		} catch (error: android.content.ActivityNotFoundException) {
			this.app.repo.say(dev.pshell.lib.ui.tr("Not installed"))
		}
	}

	companion object {
		const val EXTRA_OPEN = "open"
	}
}
