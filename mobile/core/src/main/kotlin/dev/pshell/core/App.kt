package dev.pshell.core

import dev.pshell.lib.ui.tr
import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import dev.pshell.core.crypto.Words
import dev.pshell.core.link.Links
import dev.pshell.core.phone.Channels
import dev.pshell.core.widget.Widgets
import dev.pshell.core.phone.LinkService
import dev.pshell.core.phone.Phone
import kotlinx.coroutines.launch
import dev.pshell.lib.core.Core
import dev.pshell.lib.ui.Icons
import dev.pshell.lib.ui.Lang
import dev.pshell.lib.ui.Palette
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.TimeUnit

class App : Application() {
	lateinit var core: Core
	lateinit var store: Store
	lateinit var links: Links
	lateinit var appStore: dev.pshell.core.apps.AppStore
	lateinit var ideas: dev.pshell.core.ideas.Ideas

	/** The colours: the phone's wallpaper's (Android's dynamic colours), else the default. */
	val palette = MutableStateFlow(Palette.Default)

	private var seeded = false

	/** in front: the event socket is open */
	val foreground = MutableStateFlow(false)

	/** a tab a notification asked for ("Apps") */
	val openTab = MutableStateFlow<String?>(null)

	/** the converter of the search (units offline, money at a PC's rates) */
	val converter by lazy { dev.pshell.core.convert.Converter(this) }

	val words: List<String> by lazy { Words.parse(assets.open("words.txt").bufferedReader().use { it.readText() }) }

	override fun onCreate() {
		super.onCreate()
		instance = this
		Icons.load(this)
		Lang.init(this, dev.pshell.core.German)
		Lang.chooseCore(language)
		core = Core(this, BuildConfig.VERSION_NAME)
		store = Store(this, core)
		links = Links(this)
		appStore = dev.pshell.core.apps.AppStore(this)
		ideas = dev.pshell.core.ideas.Ideas(this)
		dev.pshell.core.apps.AppStore.schedule(this)
		// the phone's wallpaper decides the colours of netcore, the apps and their widgets (not the PC's)
		phonePalette()
		getSystemService(android.app.WallpaperManager::class.java)?.addOnColorsChangedListener(
			{ _, _ -> android.os.Handler(mainLooper).postDelayed({ phonePalette() }, 1500) },
			android.os.Handler(mainLooper),
		)
		// the phone's side of the link, and the service that keeps it open
		Phone.install(this)
		LinkService.start(this)
		links.scope.launch { links.peers.collect { if (it.isNotEmpty()) LinkService.start(this@App) } }
		getSystemService(NotificationManager::class.java).createNotificationChannel(
			NotificationChannel(CHANNEL_VAULT, tr("Vault"), NotificationManager.IMPORTANCE_HIGH),
		)
		WorkManager.getInstance(this).enqueueUniquePeriodicWork(
			"vault-check", ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<VaultCheck>(15, TimeUnit.MINUTES).build(),
		)
		ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
			override fun onStart(owner: LifecycleOwner) {
				foreground.value = true
				store.startEvents()
				links.hold()
				LinkService.start(this@App)
			}

			override fun onStop(owner: LifecycleOwner) {
				foreground.value = false
				store.stopEvents()
				links.release()
			}
		})
	}

	/** The language of netcore and of every app that does not choose its own; goes to the apps with the palette. */
	var language: String
		get() = getSharedPreferences("look", MODE_PRIVATE).getString("lang", "en")?.takeIf { it in Lang.CODES } ?: "en"
		set(value) {
			getSharedPreferences("look", MODE_PRIVATE).edit().putString("lang", value).apply()
			if (value == Lang.core) return
			Lang.chooseCore(value)
			phonePalette()
			refreshTexts()
		}

	/** The texts the system keeps: notification channel names, and netcore's widgets drawn again. */
	private fun refreshTexts() {
		val manager = getSystemService(NotificationManager::class.java)
		manager.createNotificationChannel(NotificationChannel(CHANNEL_VAULT, tr("Vault"), NotificationManager.IMPORTANCE_HIGH))
		manager.createNotificationChannel(NotificationChannel(dev.pshell.core.apps.AppStore.CHANNEL, tr("App updates"), NotificationManager.IMPORTANCE_LOW))
		manager.createNotificationChannel(NotificationChannel(dev.pshell.core.ideas.Ideas.CHANNEL, tr("Ideas"), NotificationManager.IMPORTANCE_DEFAULT))
		Channels.create(this)
	}

	/** How opaque the widgets of every app are (0…1); goes to the apps with the palette. */
	var widgetAlpha: Float
		get() = getSharedPreferences("look", MODE_PRIVATE).getFloat("widget-alpha", 1f)
		set(value) {
			getSharedPreferences("look", MODE_PRIVATE).edit().putFloat("widget-alpha", value.coerceIn(0f, 1f)).apply()
			phonePalette()
		}

	/** The palette from the phone's wallpaper, again after it changed (or the system switched dark/light). */
	fun phonePalette() {
		val next = (Palette.fromSystem(this) ?: links.savedPalette() ?: palette.value).copy(widgetAlpha = widgetAlpha, lang = language)
		val first = !seeded
		seeded = true
		if (next == palette.value) return
		palette.value = next
		if (!first) {
			wakeApps()
			Widgets.redraw(this)
		}
	}

	/** core's reminder event from the presence socket → the Calendar app (its ReminderWake), running or not. */
	fun passReminderEvent(text: String) {
		if (runCatching { packageManager.getPackageInfo(CALENDAR, 0) }.isFailure) return
		sendBroadcast(android.content.Intent("dev.pshell.action.REMINDERS").setPackage(CALENDAR).putExtra("event", text), "dev.pshell.permission.CORE")
	}

	/** Wakes every installed pshell app so its widgets take the new look (lib/link LookReceiver). */
	private fun wakeApps() {
		val pm = packageManager
		val packages = (appStore.apps.value.map { it.pkg } + KNOWN_APPS).distinct().filter { it != packageName }
		for (pkg in packages) {
			if (runCatching { pm.getPackageInfo(pkg, 0) }.isFailure) continue
			sendBroadcast(android.content.Intent("dev.pshell.action.LOOK").setPackage(pkg), "dev.pshell.permission.CORE")
		}
	}

	override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
		super.onConfigurationChanged(newConfig)
		phonePalette()
	}

	/** A short message: the snackbar while the app is in front, a toast otherwise (widgets, shares). */
	fun say(text: String) {
		if (foreground.value && store.watching) store.message.value = text
		else ContextCompat.getMainExecutor(this).execute { Toast.makeText(this, text, Toast.LENGTH_SHORT).show() }
	}

	companion object {
		/** the feature apps, for waking them when the store list is not loaded yet */
		val KNOWN_APPS = listOf("calendar", "chat", "expenses", "files", "games", "health", "messages", "mind", "music", "nas", "remote", "rhymes", "smarthome", "streams", "system", "words", "work").map { "dev.pshell.$it" }

		const val CHANNEL_VAULT = "vault"
		const val CALENDAR = "dev.pshell.calendar"
		lateinit var instance: App
	}
}
