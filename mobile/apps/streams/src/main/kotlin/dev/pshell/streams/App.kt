package dev.pshell.streams

import android.app.Application
import dev.pshell.lib.ui.Lang
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import coil3.ImageLoader
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.ui.Icons
import dev.pshell.lib.ui.Palette
import dev.pshell.lib.viewer.imageLoader
import dev.pshell.streams.data.Records
import dev.pshell.streams.data.Repo
import dev.pshell.streams.widget.Notify
import dev.pshell.streams.widget.RefreshWorker
import dev.pshell.streams.widget.Widgets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import java.io.File
import java.util.concurrent.TimeUnit

/** Streams: everything through the base app (CoreConnection), no sign-in of its own. */
class App : Application() {
	lateinit var core: CoreConnection
	lateinit var repo: Repo
	val images: ImageLoader by lazy { imageLoader(this, repo.http) }
	val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
	val palette = MutableStateFlow(Palette.Default)

	@OptIn(FlowPreview::class)
	override fun onCreate() {
		super.onCreate()
		Lang.init(this, German)
		instance = this
		Icons.load(this)
		val prefs = getSharedPreferences("streams-app", MODE_PRIVATE)
		Palette.decode(prefs.getString("palette", null))?.let { palette.value = it; Lang.followCore(it.lang) }
		val node = prefs.getString("node", null) ?: ("s" + java.util.UUID.randomUUID().toString().replace("-", "").take(10)).also { prefs.edit().putString("node", it).apply() }
		core = CoreConnection(this).also { it.connect() }
		dev.pshell.lib.link.CrashReports.install(this, core)
		repo = Repo(this, core, Records(File(filesDir, "streams.json"), core.api, node), scope)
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
		scope.launch { Lang.changes.drop(1).collect { Notify.channels(this@App); Widgets.update(this@App) } }
		scope.launch { repo.snapshot.drop(1).debounce(600).collect { Widgets.update(this@App) } }
		WorkManager.getInstance(this).enqueueUniquePeriodicWork(
			"streams-refresh", ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<RefreshWorker>(15, TimeUnit.MINUTES).build(),
		)
		ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
			override fun onStart(owner: LifecycleOwner) {
				core.connect()
				repo.refreshSoon()
			}

			override fun onStop(owner: LifecycleOwner) {
				repo.flushProgress()
			}
		})
		// core's address known: the first pull
		scope.launch { core.where.collect { if (it.base != null) repo.refresh() } }
	}

	companion object {
		lateinit var instance: App
	}
}
