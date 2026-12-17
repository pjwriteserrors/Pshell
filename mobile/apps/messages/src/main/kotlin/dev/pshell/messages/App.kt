package dev.pshell.messages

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
import dev.pshell.messages.data.Repo
import dev.pshell.messages.widget.Alerts
import dev.pshell.messages.widget.RefreshWorker
import dev.pshell.messages.widget.Widgets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/** Messages: the PCs' mail and pcore through the base app (CoreConnection), no sign-in of its own (docs/messages-app.md). */
@OptIn(FlowPreview::class)
class App : Application() {
	lateinit var core: CoreConnection
	lateinit var repo: Repo
	val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
	val palette = MutableStateFlow(Palette.Default)

	/** whether an activity of the app is on the screen */
	@Volatile var inFront = false
	private var ticking: Job? = null

	override fun onCreate() {
		super.onCreate()
		Lang.init(this, German)
		Icons.load(this)
		val prefs = getSharedPreferences("messages-look", MODE_PRIVATE)
		Palette.decode(prefs.getString("palette", null))?.let { palette.value = it; Lang.followCore(it.lang) }
		core = CoreConnection(this).also { it.connect() }
		dev.pshell.lib.link.CrashReports.install(this, core)
		repo = Repo(this, core, scope)
		repo.outbox.start()
		Alerts.channels(this)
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
		scope.launch {
			repo.snapshot.drop(1).map { s -> s.chats.take(3).map { it.id to it.date } to s.chats.sumOf { it.unread } }.distinctUntilChanged().debounce(300).collect {
				Widgets.update(this@App)
				// in front: what is on the screen is seen; behind: a mail that came while the link was up tells
				Alerts.check(this@App, post = !inFront)
			}
		}
		scope.launch { Lang.changes.drop(1).collect { Alerts.channels(this@App); Widgets.update(this@App) } }
		scope.launch { repo.customers.drop(1).collect { Widgets.update(this@App) } }
		WorkManager.getInstance(this).enqueueUniquePeriodicWork(
			"messages-refresh", ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<RefreshWorker>(15, TimeUnit.MINUTES).build(),
		)
		ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
			override fun onStart(owner: LifecycleOwner) {
				inFront = true
				core.connect()
				repo.refreshSoon()
				ticking?.cancel()
				ticking = scope.launch {
					while (isActive) {
						delay(60_000)
						repo.refresh()
					}
				}
			}

			override fun onStop(owner: LifecycleOwner) {
				inFront = false
				ticking?.cancel()
			}
		})
	}
}
