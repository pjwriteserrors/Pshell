package dev.pshell.smarthome

import dev.pshell.lib.ui.tr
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
import dev.pshell.smarthome.data.Repo
import dev.pshell.smarthome.widget.Notify
import dev.pshell.smarthome.widget.RefreshWorker
import dev.pshell.smarthome.widget.Widgets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/** Smart Home: everything through the base app (CoreConnection), no sign-in of its own. */
class App : Application() {
	lateinit var core: CoreConnection
	lateinit var repo: Repo
	val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
	val palette = MutableStateFlow(Palette.Default)

	@OptIn(FlowPreview::class)
	override fun onCreate() {
		super.onCreate()
		Lang.init(this, German)
		instance = this
		Icons.load(this)
		val prefs = getSharedPreferences("smarthome-app", MODE_PRIVATE)
		Palette.decode(prefs.getString("palette", null))?.let { palette.value = it; Lang.followCore(it.lang) }
		core = CoreConnection(this).also { it.connect() }
		dev.pshell.lib.link.CrashReports.install(this, core)
		repo = Repo(this, core)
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
		scope.launch { combine(repo.home, repo.scenes, repo.strips) { _, _, _ -> }.drop(1).debounce(800).collect { Widgets.update(this@App) } }
		scope.launch { Lang.changes.drop(1).collect { Notify.channels(this@App); Widgets.update(this@App) } }
		scope.launch { repo.notices.collect { Notify.show(this@App, listOf(it)) } }
		WorkManager.getInstance(this).enqueueUniquePeriodicWork(
			"smarthome-refresh", ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<RefreshWorker>(15, TimeUnit.MINUTES).build(),
		)
		ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
			override fun onStart(owner: LifecycleOwner) {
				core.connect()
				repo.startEvents()
				repo.refreshSoon()
			}

			override fun onStop(owner: LifecycleOwner) {
				repo.stopEvents()
				repo.unwatchAll()
			}
		})
		scope.launch { core.where.collect { if (it.base != null) repo.refresh() } }
	}

	companion object {
		lateinit var instance: App
	}
}
