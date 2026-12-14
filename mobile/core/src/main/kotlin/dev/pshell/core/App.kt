package dev.pshell.core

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
import dev.pshell.core.phone.LinkService
import dev.pshell.core.phone.Phone
import kotlinx.coroutines.launch
import dev.pshell.lib.core.Core
import dev.pshell.lib.ui.Icons
import dev.pshell.lib.ui.Palette
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.concurrent.TimeUnit

class App : Application() {
	lateinit var core: Core
	lateinit var store: Store
	lateinit var links: Links
	lateinit var appStore: dev.pshell.core.apps.AppStore

	/** The colours: the wallpaper's of the PC in front (the last one heard at the start), else the default. */
	val palette = MutableStateFlow(Palette.Default)

	/** in front: the event socket is open */
	val foreground = MutableStateFlow(false)

	/** a tab a notification asked for ("Apps") */
	val openTab = MutableStateFlow<String?>(null)

	val words: List<String> by lazy { Words.parse(assets.open("words.txt").bufferedReader().use { it.readText() }) }

	override fun onCreate() {
		super.onCreate()
		instance = this
		Icons.load(this)
		core = Core(this, BuildConfig.VERSION_NAME)
		store = Store(this, core)
		links = Links(this)
		appStore = dev.pshell.core.apps.AppStore(this)
		dev.pshell.core.apps.AppStore.schedule(this)
		links.savedPalette()?.let { palette.value = it }
		// the phone's side of the link, and the service that keeps it open
		Phone.install(this)
		LinkService.start(this)
		links.scope.launch { links.peers.collect { if (it.isNotEmpty()) LinkService.start(this@App) } }
		getSystemService(NotificationManager::class.java).createNotificationChannel(
			NotificationChannel(CHANNEL_VAULT, "Vault", NotificationManager.IMPORTANCE_HIGH),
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

	/** A short message: the snackbar while the app is in front, a toast otherwise (widgets, shares). */
	fun say(text: String) {
		if (foreground.value && store.watching) store.message.value = text
		else ContextCompat.getMainExecutor(this).execute { Toast.makeText(this, text, Toast.LENGTH_SHORT).show() }
	}

	companion object {
		const val CHANNEL_VAULT = "vault"
		lateinit var instance: App
	}
}
