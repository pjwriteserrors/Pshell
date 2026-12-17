package dev.pshell.system

import android.app.Application
import dev.pshell.lib.ui.Lang
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.ui.Icons
import dev.pshell.lib.ui.Palette
import dev.pshell.system.data.Repo
import dev.pshell.system.widget.Widgets
import dev.pshell.system.work.CheckWorker
import dev.pshell.system.work.DailyWorker
import dev.pshell.system.work.Notes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** System: the PCs and the server through the base app (CoreConnection), no sign-in of its own (docs/system-app.md). */
class App : Application() {
	lateinit var core: CoreConnection
	lateinit var repo: Repo
	val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
	val palette = MutableStateFlow(Palette.Default)

	override fun onCreate() {
		super.onCreate()
		Lang.init(this, German)
		Icons.load(this)
		val prefs = getSharedPreferences("system-look", MODE_PRIVATE)
		Palette.decode(prefs.getString("palette", null))?.let { palette.value = it; Lang.followCore(it.lang) }
		core = CoreConnection(this).also { it.connect() }
		dev.pshell.lib.link.CrashReports.install(this, core)
		repo = Repo(this, core, scope)
		repo.widgets = { widgets() }
		Notes.channels(this)
		scope.launch {
			core.palette.collect { text ->
				val decoded = Palette.decode(text) ?: return@collect
				if (decoded == palette.value) return@collect
				palette.value = decoded
				Lang.followCore(decoded.lang)
				prefs.edit().putString("palette", text).apply()
				widgets()
			}
		}
		scope.launch { Lang.changes.drop(1).collect { Notes.channels(this@App); widgets() } }
		CheckWorker.schedule(this)
		if (repo.prefs.getString(DailyWorker.PHONE_AUTO, "").orEmpty().isNotEmpty()) DailyWorker.schedule(this, true)
		ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
			override fun onStart(owner: LifecycleOwner) {
				core.connect()
			}
		})
	}

	fun widgets() = Widgets.update(this)

	companion object {
		/** Binds the base app and waits a moment for its PCs; false when it is not there. */
		suspend fun ready(app: App): Boolean {
			app.core.connect()
			val status = withTimeoutOrNull(10_000) { app.core.status.first { it == CoreConnection.Status.Connected || it == CoreConnection.Status.Missing } }
			if (status != CoreConnection.Status.Connected) return false
			withTimeoutOrNull(8_000) { app.core.pcs.first { list -> list.any { it.linked } } }
			return true
		}
	}
}
