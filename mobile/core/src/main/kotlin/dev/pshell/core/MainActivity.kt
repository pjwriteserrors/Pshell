package dev.pshell.core

import dev.pshell.lib.ui.tr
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
	private var heard: ((String) -> Unit)? = null
	private val listener = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
		result.data?.getStringArrayListExtra(android.speech.RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()?.takeIf { it.isNotBlank() }?.let { heard?.invoke(it) }
		heard = null
	}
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
		intent?.let(::idea)
		askForNotifications()
		setContent {
			Root(app, this, approve) { approve = null }
		}
	}

	override fun onNewIntent(intent: Intent) {
		super.onNewIntent(intent)
		intent.getStringExtra(EXTRA_APPROVE)?.let { approve = it }
		intent.getStringExtra(EXTRA_TAB)?.let { app.openTab.value = it }
		idea(intent)
	}

	/** An idea's notification, the tile or "Share → Idea". */
	private fun idea(intent: Intent) {
		val ideas = app.ideas
		when {
			intent.action == Intent.ACTION_SEND -> {
				val text = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty().trim()
				val subject = intent.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty().trim()
				val link = Regex("https?://\\S+").find(text)?.value.orEmpty()
				val rest = text.replace(link, "").trim()
				ideas.nav.value = dev.pshell.core.ideas.IdeaNav.New(title = subject.ifEmpty { if (link.isEmpty()) rest.lineSequence().firstOrNull().orEmpty() else rest }.take(200),
					text = if (subject.isEmpty() && link.isEmpty()) rest.substringAfter('\n', "") else if (subject.isNotEmpty()) rest else "", link = link)
				intent.action = null
			}
			else -> when (val wanted = intent.getStringExtra(EXTRA_IDEA)) {
				null -> Unit
				"new" -> ideas.nav.value = dev.pshell.core.ideas.IdeaNav.New()
				"list" -> ideas.nav.value = dev.pshell.core.ideas.IdeaNav.List
				else -> ideas.nav.value = dev.pshell.core.ideas.IdeaNav.Open(wanted, intent.getIntExtra(EXTRA_IDEA_V, 0))
			}
		}
		intent.removeExtra(EXTRA_IDEA)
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
			app.store.message.value = tr("No screen lock")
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

	override fun speak(done: (String) -> Unit) {
		heard = done
		val ask = Intent(android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
			.putExtra(android.speech.RecognizerIntent.EXTRA_LANGUAGE_MODEL, android.speech.RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
			.putExtra(android.speech.RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
		runCatching { listener.launch(ask) }.onFailure { app.store.message.value = tr("No speech recognition") }
	}

	override fun launch(pkg: String) {
		packageManager.getLaunchIntentForPackage(pkg)?.let { startActivity(it) }
	}

	companion object {
		const val EXTRA_APPROVE = "approve"
		const val EXTRA_TAB = "tab"
		const val EXTRA_IDEA = "idea"
		const val EXTRA_IDEA_V = "idea_v"

		/** Only the app with the focus may read the clipboard. */
		fun clipboardOf(context: android.content.Context): String = runCatching {
			context.getSystemService(android.content.ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
		}.getOrNull().orEmpty()
	}
}
