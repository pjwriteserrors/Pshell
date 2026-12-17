package dev.pshell.calendar

import kotlinx.coroutines.flow.drop
import android.app.Application
import dev.pshell.lib.ui.Lang
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import dev.pshell.calendar.data.Repo
import dev.pshell.calendar.widget.RefreshWorker
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.ui.Icons
import dev.pshell.lib.ui.Palette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/** Calendar & Weather: everything through the base app (CoreConnection), no sign-in of its own. */
class App : Application() {
	lateinit var core: CoreConnection
	lateinit var repo: Repo

	/** the base app's colours (the wallpaper's), kept for the widgets and the next start */
	val palette = MutableStateFlow(Palette.Default)

	/** the screens are visible */
	@Volatile var watching = false

	override fun onCreate() {
		super.onCreate()
		Lang.init(this, German)
		instance = this
		Icons.load(this)
		val prefs = getSharedPreferences("calendar", MODE_PRIVATE)
		Palette.decode(prefs.getString("palette", null))?.let { palette.value = it; Lang.followCore(it.lang) }
		core = CoreConnection(this).also { it.connect() }
		dev.pshell.lib.link.CrashReports.install(this, core)
		repo = Repo(this, core)
		dev.pshell.calendar.alarm.Alarms.install(this)
		CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
			core.palette.collect { text ->
				val decoded = Palette.decode(text) ?: return@collect
				if (decoded == palette.value) return@collect
				palette.value = decoded
				Lang.followCore(decoded.lang)
				prefs.edit().putString("palette", text).apply()
				dev.pshell.calendar.widget.Widgets.update(this@App)
			}
		}
		// the app's own language: the widgets and the notification channels follow
		CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
			Lang.changes.drop(1).collect {
				dev.pshell.calendar.alarm.Notices.channels(this@App)
				dev.pshell.calendar.widget.Widgets.update(this@App)
			}
		}
		WorkManager.getInstance(this).enqueueUniquePeriodicWork(
			"calendar-refresh", ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<RefreshWorker>(30, TimeUnit.MINUTES).build(),
		)
		ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
			override fun onStart(owner: LifecycleOwner) {
				core.connect()
				repo.startEvents()
				repo.followPc(true)
			}

			override fun onStop(owner: LifecycleOwner) {
				repo.stopEvents()
				repo.followPc(false)
			}
		})
	}

	fun say(text: String) {
		if (watching) repo.message.value = text
		else ContextCompat.getMainExecutor(this).execute { Toast.makeText(this, text, Toast.LENGTH_SHORT).show() }
	}

	companion object {
		lateinit var instance: App
	}
}
