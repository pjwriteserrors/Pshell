package dev.pshell.calendar

import dev.pshell.lib.ui.tr
import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import dev.pshell.calendar.sync.PhoneCalendar
import dev.pshell.calendar.sync.PhoneContacts
import dev.pshell.calendar.ui.Nav
import dev.pshell.calendar.ui.Page
import dev.pshell.calendar.ui.Root
import dev.pshell.calendar.ui.Shell
import dev.pshell.calendar.ui.Tab
import dev.pshell.calendar.ui.View
import dev.pshell.lib.link.CoreConnection
import java.time.LocalDate

/** Calendar & Weather (docs/mockups/calendar-app.html). */
class MainActivity : ComponentActivity(), Shell {
	private val app get() = application as App
	private val nav = Nav()
	private var scanned: ((String) -> Unit)? = null
	private var located: ((Boolean) -> Unit)? = null
	private var calendarGranted: ((Boolean) -> Unit)? = null
	private var contactsGranted: ((Boolean) -> Unit)? = null

	private val scanner = registerForActivityResult(ScanContract()) { result ->
		result.contents?.let { text -> scanned?.invoke(text) }
		scanned = null
	}
	private val location = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
		located?.invoke(granted.values.any { it })
		located = null
	}

	private val calendarPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
		calendarGranted?.invoke(granted.values.all { it } && granted.isNotEmpty())
		calendarGranted = null
	}

	private val contactsPermission = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { granted ->
		contactsGranted?.invoke(granted.values.all { it } && granted.isNotEmpty())
		contactsGranted = null
	}

	private val notifications = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

	override fun onCreate(savedInstanceState: Bundle?) {
		enableEdgeToEdge()
		super.onCreate(savedInstanceState)
		// reminders ring as notifications: asked for once
		val prefs = getSharedPreferences("calendar", MODE_PRIVATE)
		if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != android.content.pm.PackageManager.PERMISSION_GRANTED &&
			!prefs.getBoolean("asked-notifications", false)) {
			prefs.edit().putBoolean("asked-notifications", true).apply()
			notifications.launch(Manifest.permission.POST_NOTIFICATIONS)
		}
		nav.openExpense = ::openExpense
		handle(intent)
		setContent { Root(app, this, nav) }
	}

	override fun onNewIntent(intent: Intent) {
		super.onNewIntent(intent)
		handle(intent)
	}

	override fun onStart() {
		super.onStart()
		app.watching = true
	}

	override fun onResume() {
		super.onResume()
		app.repo.refreshIfStale()
	}

	override fun onStop() {
		super.onStop()
		app.watching = false
	}

	/** what a widget, a share or the launcher asked for */
	private fun handle(intent: Intent?) {
		intent ?: return
		if (intent.action == Intent.ACTION_SEND) {
			val text = listOfNotNull(intent.getStringExtra(Intent.EXTRA_SUBJECT), intent.getStringExtra(Intent.EXTRA_TEXT)).joinToString("\n")
			if (text.isNotBlank()) {
				nav.go(Tab.Tracking)
				nav.shared = text
			}
			return
		}
		intent.getStringExtra(EXTRA_DAY)?.let { day ->
			runCatching { LocalDate.parse(day) }.getOrNull()?.let {
				nav.go(Tab.Calendar)
				nav.view = View.Month
				nav.day = it
			}
		}
		intent.getStringExtra(EXTRA_NEW)?.let { day ->
			runCatching { LocalDate.parse(day) }.getOrNull()?.let {
				nav.go(Tab.Calendar)
				nav.day = it
				nav.push(Page.Edit(null, it))
			}
		}
		intent.getStringExtra(EXTRA_PARCEL)?.let {
			nav.go(Tab.Tracking)
			nav.push(Page.Parcel(it))
		}
		when (intent.getStringExtra(EXTRA_TAB)) {
			"today" -> nav.go(Tab.Today)
			"tracking" -> nav.go(Tab.Tracking)
			"weather" -> {
				nav.go(Tab.Today)
				nav.weather = true
			}
			"calendar" -> nav.go(Tab.Calendar)
			"people" -> nav.go(Tab.People)
		}
	}

	override fun scan(done: (String) -> Unit) {
		scanned = done
		scanner.launch(ScanOptions().setDesiredBarcodeFormats(ScanOptions.ALL_CODE_TYPES).setPrompt("").setBeepEnabled(false).setOrientationLocked(false))
	}

	/** Only the app with the focus may read the clipboard. */
	override fun clipboardText(): String = runCatching {
		getSystemService(android.content.ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(this)?.toString()
	}.getOrNull().orEmpty()

	override fun open(url: String) {
		runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }.onFailure { app.repo.message.value = tr("No app for this link") }
	}

	/** The maps app's route to a place. */
	override fun route(place: String) {
		val uri = Uri.parse("google.navigation:q=" + Uri.encode(place))
		val navigation = Intent(Intent.ACTION_VIEW, uri)
		if (navigation.resolveActivity(packageManager) != null) startActivity(navigation)
		else open("geo:0,0?q=" + Uri.encode(place))
	}

	override fun locate(done: (Boolean) -> Unit) {
		if (app.repo.canLocate()) {
			done(true)
			return
		}
		located = done
		location.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
	}

	override fun calendarAccess(done: (Boolean) -> Unit) {
		if (PhoneCalendar.granted(this)) {
			done(true)
			return
		}
		calendarGranted = done
		calendarPermission.launch(PhoneCalendar.permissions)
	}

	override fun contactsAccess(done: (Boolean) -> Unit) {
		if (PhoneContacts.granted(this)) {
			done(true)
			return
		}
		contactsGranted = done
		contactsPermission.launch(PhoneContacts.permissions)
	}

	/** an entry of the calendar "Expenses" in the Expenses app (`group/item`) */
	private fun openExpense(ref: String) {
		val intent = Intent().setClassName(EXPENSES, "$EXPENSES.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
			.putExtra("group", ref.substringBefore('/')).putExtra("item", ref.substringAfter('/', ""))
		try {
			startActivity(intent)
		} catch (error: android.content.ActivityNotFoundException) {
			app.repo.message.value = tr("Expenses is not installed")
		}
	}

	override fun openApp(app: String, tab: String) {
		val intent = Intent().setClassName(app, "$app.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
		if (tab.isNotEmpty()) intent.putExtra("tab", tab)
		try {
			startActivity(intent)
		} catch (error: android.content.ActivityNotFoundException) {
			this.app.repo.message.value = tr("Not installed")
		}
	}

	override fun openCore() {
		startActivity(CoreConnection.openOrInstall(this))
	}

	companion object {
		const val EXTRA_DAY = "day"
		const val EXTRA_NEW = "new"
		const val EXTRA_TAB = "tab"
		const val EXTRA_PARCEL = "parcel"
		const val EXPENSES = "dev.pshell.expenses"
	}
}
