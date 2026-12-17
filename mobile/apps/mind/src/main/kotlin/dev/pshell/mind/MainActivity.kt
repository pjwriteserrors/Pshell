package dev.pshell.mind

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import dev.pshell.lib.link.CoreConnection
import dev.pshell.mind.ui.Nav
import dev.pshell.mind.ui.Kind
import dev.pshell.mind.ui.Page
import dev.pshell.mind.ui.TabId
import dev.pshell.mind.ui.Root
import dev.pshell.mind.ui.Shell

/** Mind (docs/mockups/mind-app.html). No screenshots, an empty card in the recent apps. */
class MainActivity : FragmentActivity(), Shell {
	private val app get() = application as App
	private val nav = Nav()
	private var micDone: ((Boolean) -> Unit)? = null
	private val mic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
		micDone?.invoke(granted)
		micDone = null
	}
	private val notify = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

	override fun onCreate(savedInstanceState: Bundle?) {
		window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
		setRecentsScreenshotEnabled(false)
		enableEdgeToEdge()
		super.onCreate(savedInstanceState)
		handle(intent)
		setContent { Root(app, this, nav) }
		// the check-in reminders; asked once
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
		if (intent?.getBooleanExtra(EXTRA_CHECKIN, false) == true) nav.checkInAfterUnlock = true
		// the widget's shortcuts: the page opens behind the lock, like the check-in
		when (intent?.getStringExtra(EXTRA_WRITE)) {
			"journal" -> nav.afterUnlock = Page.Editor(Kind.Journal)
			"gratitude" -> nav.afterUnlock = Page.Editor(Kind.Gratitude)
			"voice" -> nav.afterUnlock = Page.Editor(Kind.Voice)
			"thought" -> nav.afterUnlock = Page.Editor(Kind.Thought)
			"note" -> nav.afterUnlock = Page.Editor(Kind.Note)
			"headache" -> nav.headacheAfterUnlock = true
		}
		// another app's link (Health's "Mood & headaches", Work's notes)
		when (intent?.getStringExtra(EXTRA_TAB)) {
			"today" -> nav.go(TabId.Today)
			"journal" -> {
				nav.go(TabId.Journal)
				when (intent?.getStringExtra(EXTRA_VIEW)) {
					"notes" -> nav.journalFilter = "Notes"
					"headaches" -> nav.journalFilter = "Headaches"
					"checkins" -> nav.journalFilter = "Check-ins"
					"entries" -> nav.journalFilter = "Entries"
				}
			}
			"insights" -> nav.go(TabId.Insights)
		}
	}

	override fun authenticate(title: String, done: (Boolean) -> Unit) {
		val allowed = BIOMETRIC_STRONG or DEVICE_CREDENTIAL
		if (BiometricManager.from(this).canAuthenticate(allowed) != BiometricManager.BIOMETRIC_SUCCESS) {
			app.repo.say(dev.pshell.lib.ui.tr("Set a screen lock first"))
			done(false)
			return
		}
		val prompt = BiometricPrompt(this, ContextCompat.getMainExecutor(this), object : BiometricPrompt.AuthenticationCallback() {
			override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) = done(true)

			override fun onAuthenticationError(errorCode: Int, errString: CharSequence) = done(false)
		})
		prompt.authenticate(BiometricPrompt.PromptInfo.Builder().setTitle(title).setAllowedAuthenticators(allowed).build())
	}

	override fun microphone(done: (Boolean) -> Unit) {
		if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) return done(true)
		micDone = done
		mic.launch(Manifest.permission.RECORD_AUDIO)
	}

	override fun openCore() {
		startActivity(CoreConnection.openOrInstall(this))
	}

	companion object {
		const val EXTRA_CHECKIN = "checkin"
		const val EXTRA_WRITE = "write"
		const val EXTRA_TAB = "tab"
		const val EXTRA_VIEW = "view"
	}
}
