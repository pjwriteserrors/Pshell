package dev.pshell.nas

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
import dev.pshell.nas.data.Nas
import dev.pshell.nas.data.Offline
import dev.pshell.nas.data.ProgressSync
import dev.pshell.nas.data.Repo
import dev.pshell.nas.data.UploadStore
import dev.pshell.nas.widget.RefreshWorker
import dev.pshell.nas.widget.Widgets
import dev.pshell.nas.work.CameraBackup
import dev.pshell.nas.work.Uploads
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

/** NAS: everything through the base app (CoreConnection), no sign-in of its own. */
class App : Application() {
	lateinit var core: CoreConnection
	lateinit var nas: Nas
	lateinit var offline: Offline
	lateinit var uploads: UploadStore
	lateinit var progress: ProgressSync
	lateinit var repo: Repo
	val images: ImageLoader by lazy { imageLoader(this, nas.client) }

	/** work that outlives a screen or sheet (a download started from a menu) */
	val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

	/** the base app's colours (the wallpaper's), kept for the widgets and the next start */
	val palette = MutableStateFlow(Palette.Default)

	@OptIn(FlowPreview::class)
	override fun onCreate() {
		super.onCreate()
		Lang.init(this, German)
		instance = this
		Icons.load(this)
		val prefs = getSharedPreferences("nas-app", MODE_PRIVATE)
		Palette.decode(prefs.getString("palette", null))?.let { palette.value = it; Lang.followCore(it.lang) }
		val node = prefs.getString("node", null) ?: ("p" + java.util.UUID.randomUUID().toString().replace("-", "").take(10)).also { prefs.edit().putString("node", it).apply() }
		core = CoreConnection(this).also { it.connect() }
		dev.pshell.lib.link.CrashReports.install(this, core)
		nas = Nas(this, core)
		offline = Offline(File(filesDir, "offline"), nas)
		uploads = UploadStore(File(filesDir, "uploads.json")).also { it.tidy() }
		progress = ProgressSync(File(filesDir, "cache/progress.json"), core.api, node)
		repo = Repo(this, core, nas, offline, uploads, progress)
		Uploads.channels(this)
		dev.pshell.nas.work.Downloads.channels(this)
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
		scope.launch { Lang.changes.drop(1).collect { Widgets.update(this@App) } }
		scope.launch { repo.changes.drop(1).debounce(400).collect { Widgets.update(this@App) } }
		scope.launch { uploads.jobs.drop(1).debounce(400).collect { Widgets.update(this@App) } }
		// the NAS's address follows core's (home or VPN)
		scope.launch { core.where.collect { nas.forgetAddress() } }
		WorkManager.getInstance(this).enqueueUniquePeriodicWork(
			"nas-refresh", ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<RefreshWorker>(30, TimeUnit.MINUTES).build(),
		)
		if (uploads.waiting().isNotEmpty()) Uploads.kick(this)
		CameraBackup.schedule(this)
		ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
			override fun onStart(owner: LifecycleOwner) {
				core.connect()
				repo.refreshAll()
				repo.pullProgress()
			}
		})
	}

	companion object {
		lateinit var instance: App
	}
}
