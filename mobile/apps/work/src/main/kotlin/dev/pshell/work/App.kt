package dev.pshell.work

import android.app.Application
import dev.pshell.lib.ui.Lang
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.ui.Icons
import dev.pshell.lib.ui.Palette
import dev.pshell.work.data.Repo
import dev.pshell.work.widget.Notify
import dev.pshell.work.widget.RefreshWorker
import dev.pshell.work.widget.Widgets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/** Work: time tracking with Teamwork, todos, agents, focus (docs/work-app.md); everything through the base app. */
class App : Application() {
	lateinit var core: CoreConnection
	lateinit var repo: Repo
	val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
	val palette = MutableStateFlow(Palette.Default)

	override fun onCreate() {
		super.onCreate()
		Lang.init(this, German)
		Icons.load(this)
		val prefs = getSharedPreferences("work-app", MODE_PRIVATE)
		Palette.decode(prefs.getString("palette", null))?.let { palette.value = it; Lang.followCore(it.lang) }
		core = CoreConnection(this).also { it.connect() }
		dev.pshell.lib.link.CrashReports.install(this, core)
		repo = Repo(this, core, scope)
		Notify.channels(this)
		scope.launch {
			core.palette.collect { text ->
				val decoded = Palette.decode(text) ?: return@collect
				if (decoded == palette.value) return@collect
				palette.value = decoded
				Lang.followCore(decoded.lang)
				prefs.edit().putString("palette", text).apply()
				Widgets.update(this@App)
			}
		}
		scope.launch {
			repo.work.drop(1).map { listOf(it.current, it.today?.trackingMinutes, it.focus) }.distinctUntilChanged().collect { Widgets.update(this@App) }
		}
		scope.launch { Lang.changes.drop(1).collect { Notify.channels(this@App); Widgets.update(this@App) } }
		scope.launch { repo.todos.drop(1).collect { Widgets.update(this@App) } }
		scope.launch { repo.agents.drop(1).collect { Widgets.update(this@App) } }
		scope.launch { repo.breaks.drop(1).collect { Widgets.update(this@App) } }
		// the focus session's end: an alarm, and the quiet off when it ended while the app ran
		scope.launch {
			repo.work.map { it.focus }.distinctUntilChanged().drop(1).collect { focus ->
				Notify.focusEnd(this@App, focus?.until)
				if (focus == null) repo.phoneQuiet(false)
			}
		}
		WorkManager.getInstance(this).enqueueUniquePeriodicWork(
			"work-refresh", ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<RefreshWorker>(15, TimeUnit.MINUTES).build(),
		)
		ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
			override fun onStart(owner: LifecycleOwner) {
				core.connect()
				repo.refreshSoon()
			}

			override fun onStop(owner: LifecycleOwner) {
				Notify.agents(this@App, repo.agents.value, post = false)
			}
		})
	}
}
