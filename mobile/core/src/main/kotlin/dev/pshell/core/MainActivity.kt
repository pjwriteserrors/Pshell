package dev.pshell.core

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.content.pm.PackageManager
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import dev.pshell.core.phone.PhoneMedia
import dev.pshell.core.ui.Root
import dev.pshell.core.ui.Shell

/** netcore: account, devices, vault and server of pshell-core, native. */
class MainActivity : FragmentActivity(), Shell {
	private val app get() = application as App

	/** the vault request a notification opened */
	private var approve by mutableStateOf<String?>(null)
	private var scanned: ((String) -> Unit)? = null

	private val scanner = registerForActivityResult(ScanContract()) { result ->
		result.contents?.let { text -> scanned?.invoke(text) }
	}
	private val permission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { askForLink() }
	private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {}
	private var picked: ((List<Uri>) -> Unit)? = null
	private val picker = registerForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
		if (uris.isNotEmpty()) picked?.invoke(uris)
		picked = null
	}

	override fun onCreate(savedInstanceState: Bundle?) {
		enableEdgeToEdge()
		super.onCreate(savedInstanceState)
		approve = intent?.getStringExtra(EXTRA_APPROVE)
		intent?.getStringExtra(EXTRA_TAB)?.let { app.openTab.value = it }
		askForNotifications()
		setContent {
			Root(app, this, approve) { approve = null }
		}
	}

	override fun onNewIntent(intent: Intent) {
		super.onNewIntent(intent)
		intent.getStringExtra(EXTRA_APPROVE)?.let { approve = it }
		intent.getStringExtra(EXTRA_TAB)?.let { app.openTab.value = it }
	}

	override fun onStart() {
		super.onStart()
		app.store.watching = true
	}

	override fun onStop() {
		super.onStop()
		app.store.watching = false
	}

	override fun onResume() {
		super.onResume()
		app.store.loadApps()
	}

	private fun askForNotifications() {
		val prefs = app.core.prefs
		if (prefs.getBoolean("asked_notifications", false) || ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return askForLink()
		prefs.edit().putBoolean("asked_notifications", true).apply()
		permission.launch(Manifest.permission.POST_NOTIFICATIONS)
	}

	/** Once: what the PC link uses on the phone – calls, contacts, photos for the PC's file manager, headphones. */
	private fun askForLink() {
		val prefs = app.core.prefs
		if (prefs.getBoolean("asked_link", false)) return
		val wanted = (listOf(Manifest.permission.READ_PHONE_STATE, Manifest.permission.READ_CALL_LOG, Manifest.permission.READ_CONTACTS, Manifest.permission.BLUETOOTH_CONNECT) + PhoneMedia.permissions)
			.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
		prefs.edit().putBoolean("asked_link", true).apply()
		if (wanted.isNotEmpty()) permissions.launch(wanted.toTypedArray())
	}

	override fun authenticate(title: String, done: (Boolean) -> Unit) {
		val allowed = BIOMETRIC_STRONG or DEVICE_CREDENTIAL
		if (BiometricManager.from(this).canAuthenticate(allowed) != BiometricManager.BIOMETRIC_SUCCESS) {
			app.store.message.value = "No screen lock"
			done(false)
			return
		}
		val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
			override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = done(true)

			override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = done(false)
		})
		prompt.authenticate(BiometricPrompt.PromptInfo.Builder().setTitle(title).setAllowedAuthenticators(allowed).build())
	}

	override fun scan(done: (String) -> Unit) {
		scanned = done
		scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.QR_CODE).setPrompt("").setBeepEnabled(false).setOrientationLocked(false))
	}

	override fun pickFiles(done: (List<Uri>) -> Unit) {
		picked = done
		picker.launch(arrayOf("*/*"))
	}

	override fun clipboardText(): String = clipboardOf(this)

	override fun launch(pkg: String) {
		packageManager.getLaunchIntentForPackage(pkg)?.let { startActivity(it) }
	}

	companion object {
		const val EXTRA_APPROVE = "approve"
		const val EXTRA_TAB = "tab"

		/** Only the app with the focus may read the clipboard. */
		fun clipboardOf(context: android.content.Context): String = runCatching {
			context.getSystemService(android.content.ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
		}.getOrNull().orEmpty()
	}
}
