package dev.pshell.words

import android.app.Application
import dev.pshell.lib.ui.Lang
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.ui.Icons
import dev.pshell.lib.ui.Palette
import dev.pshell.words.data.Repo
import dev.pshell.words.widget.Widgets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch

/** Words: pcore through the base app (CoreConnection), no sign-in of its own. */
class App : Application() {
	lateinit var core: CoreConnection
	lateinit var repo: Repo
	lateinit var speech: Speech
	val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
	val palette = MutableStateFlow(Palette.Default)

	override fun onCreate() {
		super.onCreate()
		Lang.init(this, German)
		instance = this
		Icons.load(this)
		val prefs = getSharedPreferences("words-look", MODE_PRIVATE)
		Palette.decode(prefs.getString("palette", null))?.let { palette.value = it; Lang.followCore(it.lang) }
		core = CoreConnection(this).also { it.connect() }
		dev.pshell.lib.link.CrashReports.install(this, core)
		repo = Repo(this, core, scope)
		speech = Speech(this)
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
		// the app's own language: the widgets' texts follow
		scope.launch { Lang.changes.drop(1).collect { Widgets.update(this@App) } }
		scope.launch { repo.lastDirection.drop(1).collect { Widgets.update(this@App) } }
		// the larger widgets show the last word and the last translation
		scope.launch { repo.words.drop(1).collect { Widgets.update(this@App) } }
		scope.launch { repo.translations.drop(1).collect { Widgets.update(this@App) } }
		ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
			override fun onStart(owner: LifecycleOwner) {
				core.connect()
				repo.refreshSoon()
			}

			override fun onStop(owner: LifecycleOwner) {
				speech.stop()
			}
		})
	}

	companion object {
		lateinit var instance: App
	}
}
