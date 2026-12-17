package dev.pshell.games

import android.app.Application
import dev.pshell.lib.ui.Lang
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import coil3.ImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.network.okhttp.OkHttpNetworkFetcherFactory
import coil3.request.crossfade
import dev.pshell.games.data.Records
import dev.pshell.games.data.Repo
import dev.pshell.games.widget.Notify
import dev.pshell.games.widget.RefreshWorker
import dev.pshell.games.widget.Widgets
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.ui.Icons
import dev.pshell.lib.ui.Palette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okio.Path.Companion.toOkioPath
import java.io.File
import java.util.concurrent.TimeUnit

/** Games: everything through the base app (CoreConnection), no sign-in of its own. */
class App : Application() {
	lateinit var core: CoreConnection
	lateinit var repo: Repo
	val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
	val palette = MutableStateFlow(Palette.Default)
	val http: OkHttpClient by lazy { OkHttpClient.Builder().connectTimeout(6, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build() }

	/** covers from Steam's CDN and the stores, kept on disk */
	val images: ImageLoader by lazy {
		ImageLoader.Builder(this)
			.components { add(OkHttpNetworkFetcherFactory(callFactory = { http })) }
			.memoryCache { MemoryCache.Builder().maxSizePercent(this, 0.2).build() }
			.diskCache { DiskCache.Builder().directory(cacheDir.resolve("covers").toOkioPath()).maxSizeBytes(256L * 1024 * 1024).build() }
			.crossfade(true).build()
	}

	@OptIn(FlowPreview::class)
	override fun onCreate() {
		super.onCreate()
		Lang.init(this, German)
		instance = this
		Icons.load(this)
		val prefs = getSharedPreferences("games-app", MODE_PRIVATE)
		Palette.decode(prefs.getString("palette", null))?.let { palette.value = it; Lang.followCore(it.lang) }
		core = CoreConnection(this).also { it.connect() }
		dev.pshell.lib.link.CrashReports.install(this, core)
		repo = Repo(this, core, Records(File(filesDir, "games.json"), core.api), scope)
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
		scope.launch { combine(repo.library, repo.free, repo.wishes) { _, _, _ -> }.drop(1).debounce(800).collect { Widgets.update(this@App) } }
		WorkManager.getInstance(this).enqueueUniquePeriodicWork(
			"games-refresh", ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<RefreshWorker>(1, TimeUnit.HOURS).build(),
		)
		ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
			override fun onStart(owner: LifecycleOwner) {
				core.connect()
				repo.refreshSoon()
			}
		})
		// core's address known, a PC linked: the first pull
		scope.launch { core.where.collect { if (it.base != null) repo.refresh() } }
		scope.launch {
			core.pcs.map { list -> list.filter { it.linked && it.on("games") }.map { it.id }.toSet() }.distinctUntilChanged()
				.collect { if (it.isNotEmpty()) repo.refresh() }
		}
	}

	companion object {
		lateinit var instance: App
	}
}
