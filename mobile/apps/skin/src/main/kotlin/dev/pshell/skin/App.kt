package dev.pshell.skin

import android.app.Application
import dev.pshell.lib.ui.Lang
import kotlinx.coroutines.flow.drop
import androidx.glance.appwidget.updateAll
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.ui.Icons
import dev.pshell.lib.ui.Palette
import dev.pshell.skin.data.Repo
import dev.pshell.skin.notify.Alarms
import dev.pshell.skin.widget.RoutineGlance
import dev.pshell.skin.widget.ShowerGlance
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** Skin: pcore through the base app (CoreConnection). */
class App : Application() {
	lateinit var core: CoreConnection
	lateinit var repo: Repo
	val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
	val palette = MutableStateFlow(Palette.Default)
	private var redraw: Job? = null

	override fun onCreate() {
		super.onCreate()
		Lang.init(this, German)
		instance = this
		Icons.load(this)
		val look = getSharedPreferences("skin-look", MODE_PRIVATE)
		Palette.decode(look.getString("palette", null))?.let { palette.value = it; Lang.followCore(it.lang) }
		core = CoreConnection(this).also { it.connect() }
		dev.pshell.lib.link.CrashReports.install(this, core)
		repo = Repo(this, core, scope)
		repo.changed = { changed() }
		Alarms.schedule(this)
		scope.launch {
			core.palette.collect { text ->
				val decoded = Palette.decode(text) ?: return@collect
				if (decoded == palette.value) return@collect
				palette.value = decoded
				Lang.followCore(decoded.lang)
				look.edit().putString("palette", text).apply()
				widgets()
			}
		}
		scope.launch { Lang.changes.drop(1).collect { changed() } }
		ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
			override fun onStart(owner: LifecycleOwner) {
				core.connect()
				repo.refreshSoon()
			}
		})
	}

	/** after every change: the widgets and the alarms, a moment later (several taps redraw once) */
	private fun changed() {
		redraw?.cancel()
		redraw = scope.launch {
			delay(250)
			Alarms.schedule(this@App)
			widgets()
		}
	}

	fun widgets() {
		scope.launch {
			runCatching { RoutineGlance().updateAll(this@App) }
			runCatching { ShowerGlance().updateAll(this@App) }
		}
	}

	companion object {
		lateinit var instance: App
	}
}
