package dev.pshell.rhymes

import android.app.Application
import dev.pshell.lib.ui.Lang
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.ui.Icons
import dev.pshell.lib.ui.Palette
import dev.pshell.rhymes.audio.Along
import dev.pshell.rhymes.audio.BeatPlayer
import dev.pshell.rhymes.audio.Peaks
import dev.pshell.rhymes.audio.Recorder
import dev.pshell.rhymes.audio.Wave
import dev.pshell.rhymes.data.CoreRemote
import dev.pshell.rhymes.data.Records
import dev.pshell.rhymes.data.Repo
import dev.pshell.rhymes.data.Song
import dev.pshell.rhymes.widget.RefreshWorker
import dev.pshell.rhymes.widget.Widgets
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/** Rhymes: everything through the base app (CoreConnection), no sign-in of its own. */
class App : Application() {
	lateinit var core: CoreConnection
	lateinit var repo: Repo
	lateinit var session: Session
	val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
	val palette = MutableStateFlow(Palette.Default)

	@OptIn(FlowPreview::class)
	override fun onCreate() {
		super.onCreate()
		Lang.init(this, German)
		instance = this
		Icons.load(this)
		val prefs = getSharedPreferences("rhymes-app", MODE_PRIVATE)
		Palette.decode(prefs.getString("palette", null))?.let { palette.value = it; Lang.followCore(it.lang) }
		val node = prefs.getString("node", null) ?: ("r" + java.util.UUID.randomUUID().toString().replace("-", "").take(10)).also { prefs.edit().putString("node", it).apply() }
		core = CoreConnection(this).also { it.connect() }
		dev.pshell.lib.link.CrashReports.install(this, core)
		repo = Repo(this, core, Records(File(filesDir, "sync"), CoreRemote(core.api, "rhymes"), node), scope)
		session = Session(this)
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
		scope.launch { repo.library.drop(1).debounce(800).collect { Widgets.update(this@App) } }
		WorkManager.getInstance(this).enqueueUniquePeriodicWork(
			"rhymes-refresh", ExistingPeriodicWorkPolicy.KEEP, PeriodicWorkRequestBuilder<RefreshWorker>(30, TimeUnit.MINUTES).build(),
		)
		ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
			override fun onStart(owner: LifecycleOwner) {
				core.connect()
				repo.refreshSoon()
				repo.retryUploads()
			}

			override fun onStop(owner: LifecycleOwner) {
				scope.launch { runCatching { repo.records.flush() } }
			}
		})
		scope.launch { core.where.collect { if (it.base != null) repo.refresh() } }
		// pcore says another device changed the library: pull while the app is open
		scope.launch {
			while (true) {
				kotlinx.coroutines.delay(20_000)
				if (ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) repo.refresh()
			}
		}
	}

	companion object {
		lateinit var instance: App
	}
}

/**
 * What the song's screens share: the beat player, the recorder, the line the
 * cursor is on (the sheet's, the beat's "next", the takes' "from line").
 */
class Session(private val app: App) {
	val player = BeatPlayer(app)
	val recorder = Recorder()
	val wave = MutableStateFlow(Wave.Empty)
	private val rows = mutableStateMapOf<String, Int>()
	var loading by mutableStateOf(false)

	/** why the last song asked for has no beat in the player ("" when it has one), by song */
	val problems = mutableStateMapOf<String, String>()
	private var waveOf = ""
	private var current = ""

	/** the take being recorded */
	var take: dev.pshell.rhymes.ui.Pending? = null

	/** the song whose beat is in the player */
	val loadedSong get() = current

	fun row(song: String) = rows[song] ?: 0

	fun row(song: String, row: Int) {
		rows[song] = row
	}

	/** The song's beat in the player (fetched from the NAS once), its tempo, cue, loop and the takes that are on. */
	suspend fun prepare(song: Song): Boolean {
		loading = true
		try {
			val beat = app.repo.beat(song)
			problems[song.id] = if (beat.path == null) beat.problem else ""
			val path = beat.path ?: return false
			val along = song.takes.filter { it.on }.mapNotNull { take -> app.repo.take(song, take)?.let { Along(it.path, take.start, take.gain.toFloat()) } }
			withContext(Dispatchers.Main) {
				val player = player
				player.load(path)
				player.bpm = song.bpm
				player.offset = song.offset
				player.bar = song.bar
				if (current != song.id) {
					current = song.id
					player.cue = song.cue
					player.loop = song.loop
					player.seek(song.cue)
				}
				player.along(along)
			}
			if (waveOf != path) {
				waveOf = path
				wave.value = Wave.Empty
				wave.value = withContext(Dispatchers.IO) { Peaks.of(path, app.cacheDir) }
			}
			return true
		} finally {
			loading = false
		}
	}
}
