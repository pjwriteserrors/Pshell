package dev.pshell.health

import android.app.Application
import dev.pshell.lib.ui.Lang
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import dev.pshell.health.data.Repo
import dev.pshell.health.watch.Duties
import dev.pshell.health.watch.Forward
import dev.pshell.health.watch.Link
import dev.pshell.health.watch.Prefs
import dev.pshell.health.watch.WatchService
import dev.pshell.health.widget.RefreshWorker
import dev.pshell.health.widget.Widgets
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.ui.Icons
import dev.pshell.lib.ui.Palette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/** Health: the watch's link lives here, the rest comes through the base app (CoreConnection) and pcore's sync. */
class App : Application() {
	lateinit var core: CoreConnection
	lateinit var prefs: Prefs
	lateinit var repo: Repo
	val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
	val palette = MutableStateFlow(Palette.Default)

	override fun onCreate() {
		super.onCreate()
		Lang.init(this, German)
		Icons.load(this)
		val look = getSharedPreferences("health-look", MODE_PRIVATE)
		Palette.decode(look.getString("palette", null))?.let { palette.value = it; Lang.followCore(it.lang) }
		prefs = Prefs(this)
		core = CoreConnection(this).also { it.connect() }
		dev.pshell.lib.link.CrashReports.install(this, core)
		repo = Repo(this, core, prefs, scope)
		Forward.install(this)
		Duties.install(this)
		Link.fetchAllowed = { prefs.fetch.value }
		Link.built = { days, nights, workouts -> repo.built(days, nights, workouts) }
		scope.launch {
			core.palette.collect { text ->
				val decoded = Palette.decode(text) ?: return@collect
				if (decoded == palette.value) return@collect
				palette.value = decoded
				Lang.followCore(decoded.lang)
				look.edit().putString("palette", text).apply()
				Widgets.update(this@App)
			}
		}
		scope.launch { repo.version.collect { Widgets.update(this@App) } }
		scope.launch { Lang.changes.drop(1).collect { Widgets.update(this@App) } }
		// the muted apps are the base app's (ICore 6), one list with the PCs; this app's
		// own from before is handed over once
		scope.launch {
			core.muted.collect { shared ->
				if (shared == null) return@collect
				if (!prefs.mutedMoved.value) {
					val own = prefs.mutedSet() - shared
					prefs.mutedMoved.value = true
					if (own.isNotEmpty() && own.all { core.setMuted(it, true) }) return@collect
				}
				prefs.muted.value = shared.sorted().joinToString("\n")
			}
		}
		scope.launch { runCatching { repo.train.library } }
		RefreshWorker.schedule(this)
		repo.progress.start()
		WatchService.start(this)
		ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
			override fun onStart(owner: LifecycleOwner) {
				core.connect()
				scope.launch { repo.refresh() }
			}
		})
	}
}
