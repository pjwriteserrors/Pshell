package dev.pshell.kitchen

import android.app.Application
import dev.pshell.lib.ui.Lang
import androidx.glance.appwidget.updateAll
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import dev.pshell.kitchen.data.Repo
import dev.pshell.kitchen.widget.ShopGlance
import dev.pshell.kitchen.widget.TonightGlance
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.ui.Icons
import dev.pshell.lib.ui.Palette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/** Kitchen: pcore through the base app (CoreConnection). */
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
		val look = getSharedPreferences("kitchen-look", MODE_PRIVATE)
		Palette.decode(look.getString("palette", null))?.let { palette.value = it; Lang.followCore(it.lang) }
		core = CoreConnection(this).also { it.connect() }
		dev.pshell.lib.link.CrashReports.install(this, core)
		repo = Repo(this, core, scope)
		repo.changed = { changed() }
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
		scope.launch { Lang.changes.drop(1).collect { widgets() } }
		ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
			override fun onStart(owner: LifecycleOwner) {
				core.connect()
				repo.refreshSoon()
			}
		})
	}

	/** several taps redraw the widgets once */
	private fun changed() {
		redraw?.cancel()
		redraw = scope.launch {
			delay(300)
			widgets()
		}
	}

	fun widgets() {
		scope.launch {
			runCatching { ShopGlance().updateAll(this@App) }
			runCatching { TonightGlance().updateAll(this@App) }
		}
	}

	companion object {
		lateinit var instance: App
	}
}
