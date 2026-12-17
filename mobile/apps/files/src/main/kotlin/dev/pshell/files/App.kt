package dev.pshell.files

import android.app.Application
import dev.pshell.lib.ui.Lang
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import dev.pshell.files.data.Repo
import dev.pshell.files.data.Thumbs
import dev.pshell.files.widget.Widgets
import dev.pshell.files.work.CheckWorker
import dev.pshell.files.work.Notes
import dev.pshell.files.work.Watcher
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.ui.Icons
import dev.pshell.lib.ui.Palette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/** Files (PC): the PCs' files, downloads, shelves and transfers through the base app (CoreConnection), no sign-in of its own (docs/files-app.md). */
@OptIn(FlowPreview::class)
class App : Application() {
	lateinit var core: CoreConnection
	lateinit var repo: Repo
	lateinit var thumbs: Thumbs
	val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
	val palette = MutableStateFlow(Palette.Default)

	/** whether an activity of the app is on the screen */
	@Volatile var inFront = false

	override fun onCreate() {
		super.onCreate()
		Lang.init(this, German)
		Icons.load(this)
		val prefs = getSharedPreferences("files-look", MODE_PRIVATE)
		Palette.decode(prefs.getString("palette", null))?.let { palette.value = it; Lang.followCore(it.lang) }
		core = CoreConnection(this).also { it.connect() }
		dev.pshell.lib.link.CrashReports.install(this, core)
		repo = Repo(this, core, scope)
		repo.nas = dev.pshell.files.nas.Nas(this, core)
		repo.offline = dev.pshell.files.nas.NasOffline(java.io.File(filesDir, "nas-offline"), repo.nas)
		thumbs = Thumbs(this, repo)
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
		// the widgets follow the shelves, the downloads and the transfers
		scope.launch {
			merge(
				repo.shelves.drop(1).map { it.open.firstOrNull()?.items?.map { item -> item.id } },
				repo.summary.drop(1).map { listOf(it.name, it.running.toString(), (it.fraction * 50).toInt().toString()) },
				repo.transfers.recent.drop(1).map { list -> list.take(3).map { it.id } },
				repo.pcsViews.drop(1).map { views -> views.values.flatMap { view -> view.recent.take(3).map { it.id } } },
			).debounce(400).collect { widgets() }
		}
		// something runs on the PC while the app is open: the watcher takes over when it closes
		scope.launch {
			repo.downloads.map { it.running.isNotEmpty() }.distinctUntilChanged().collect { running ->
				if (running && inFront) Watcher.start(this@App)
			}
		}
		WorkManager.getInstance(this).enqueueUniquePeriodicWork(
			"files-check", ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<CheckWorker>(15, TimeUnit.MINUTES).build(),
		)
		ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
			override fun onStart(owner: LifecycleOwner) {
				inFront = true
				core.connect()
				if (repo.downloads.value.running.isNotEmpty()) Watcher.start(this@App)
			}

			override fun onStop(owner: LifecycleOwner) {
				inFront = false
				scope.launch { thumbs.trim() }
			}
		})
	}

	fun widgets() = Widgets.update(this)
}
