package dev.pshell.mind

import android.app.Application
import dev.pshell.lib.ui.Lang
import android.os.SystemClock
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.ui.Icons
import dev.pshell.lib.ui.Palette
import dev.pshell.mind.data.Repo
import dev.pshell.mind.widget.Reminders
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import androidx.glance.appwidget.updateAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/** Mind: pcore through the base app (CoreConnection); locks itself after [Repo.lockAfter] in the background. */
class App : Application() {
	lateinit var core: CoreConnection
	lateinit var repo: Repo
	val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
	val palette = MutableStateFlow(Palette.Default)
	private var away = 0L

	override fun onCreate() {
		super.onCreate()
		Lang.init(this, German)
		instance = this
		Icons.load(this)
		val look = getSharedPreferences("mind-look", MODE_PRIVATE)
		Palette.decode(look.getString("palette", null))?.let { palette.value = it; Lang.followCore(it.lang) }
		core = CoreConnection(this).also { it.connect() }
		dev.pshell.lib.link.CrashReports.install(this, core)
		repo = Repo(this, core, scope)
		Reminders.schedule(this)
		scope.launch {
			Lang.changes.drop(1).collect { runCatching { dev.pshell.mind.widget.CheckInGlance().updateAll(this@App) } }
		}
		scope.launch {
			core.palette.collect { text ->
				val decoded = Palette.decode(text) ?: return@collect
				if (decoded == palette.value) return@collect
				palette.value = decoded
				Lang.followCore(decoded.lang)
				look.edit().putString("palette", text).apply()
			}
		}
		ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
			override fun onStart(owner: LifecycleOwner) {
				if (away > 0 && SystemClock.elapsedRealtime() - away >= repo.lockAfter * 1000L) repo.lock()
				away = 0
				core.connect()
				repo.refreshSoon()
			}

			override fun onStop(owner: LifecycleOwner) {
				away = SystemClock.elapsedRealtime()
				if (repo.lockAfter == 0) repo.lock()
			}
		})
	}

	companion object {
		lateinit var instance: App
	}
}
