package dev.pshell.music

import dev.pshell.lib.ui.tr
import android.app.Application
import dev.pshell.lib.ui.Lang
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import coil3.ImageLoader
import dev.pshell.lib.core.str
import dev.pshell.lib.core.get
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.link.LinkError
import dev.pshell.lib.ui.Icons
import dev.pshell.lib.ui.Palette
import dev.pshell.lib.viewer.imageLoader
import dev.pshell.music.data.Handover
import dev.pshell.music.data.Lrc
import dev.pshell.music.data.OfflineWork
import dev.pshell.music.data.PcPlay
import dev.pshell.music.data.Recognizer
import dev.pshell.music.data.Repo
import dev.pshell.music.data.Song
import dev.pshell.music.data.Words
import dev.pshell.music.play.Now
import dev.pshell.music.play.Player
import dev.pshell.music.widget.Widgets
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** What the mini player, Now playing and the widgets show: the phone's player or a PC's. */
sealed interface Shown {
	data class Phone(val now: Now) : Shown
	data class Pc(val play: PcPlay) : Shown
	data object Nothing : Shown
}

/** Music: the NAS, pcore and the PCs through the base app (CoreConnection), no sign-in of its own. */
@OptIn(FlowPreview::class)
class App : Application() {
	lateinit var core: CoreConnection
	lateinit var repo: Repo
	lateinit var player: Player
	lateinit var recognizer: Recognizer
	val images: ImageLoader by lazy { imageLoader(this, repo.nas.client) }
	// a failure of one piece of work (a PC gone mid-call, a file that would not write) is said, not a crash
	val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, error ->
		android.util.Log.w("music", "failed", error)
		if (::repo.isInitialized) repo.message.value = error.message ?: error.javaClass.simpleName
	})
	val palette = MutableStateFlow(Palette.Default)
	lateinit var shown: StateFlow<Shown>

	/** the words of what is shown, for Now playing, the lyrics and the widget */
	val words = MutableStateFlow(Words())
	private var watching: Job? = null
	private var ticking: Job? = null

	override fun onCreate() {
		super.onCreate()
		Lang.init(this, German)
		instance = this
		Icons.load(this)
		val prefs = getSharedPreferences("music-look", MODE_PRIVATE)
		Palette.decode(prefs.getString("palette", null))?.let { palette.value = it; Lang.followCore(it.lang) }
		core = CoreConnection(this).also { it.connect() }
		dev.pshell.lib.link.CrashReports.install(this, core)
		repo = Repo(this, core, scope)
		player = Player(this)
		recognizer = Recognizer(repo, scope)
		shown = combine(player.now, repo.pcPlays) { now, pcs -> pick(now, pcs.values.toList()) }.stateIn(scope, SharingStarted.Eagerly, Shown.Nothing)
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
		// the NAS's address follows core's (home or VPN)
		scope.launch { core.where.collect { repo.nas.forgetAddress() } }
		// the words of the song shown
		scope.launch {
			shown.map { key(it) }.distinctUntilChanged().collectLatest { key ->
				words.value = Words()
				if (key.isEmpty()) return@collectLatest
				words.value = Words.Loading
				words.value = wordsOf(shown.value)
			}
		}
		scope.launch {
			shown.map { Triple(key(it), title(it), playing(it)) }.distinctUntilChanged().collect { Widgets.update(this@App) }
		}
		// the lyrics widget's line while something plays
		scope.launch {
			var line = ""
			while (isActive) {
				delay(700)
				val current = if (playing(shown.value) && words.value.synced) Lrc.current(words.value.lines, positionOf(shown.value)) else ""
				if (current != line) {
					line = current
					Widgets.updateLine(this@App)
				}
			}
		}
		player.connect()
		OfflineWork.schedule(this)
		ProcessLifecycleOwner.get().lifecycle.addObserver(object : DefaultLifecycleObserver {
			override fun onStart(owner: LifecycleOwner) {
				core.connect()
				repo.refreshSoon()
				watchPcs()
				ticking?.cancel()
				ticking = scope.launch {
					while (isActive) {
						delay(30_000)
						repo.refresh()
					}
				}
				scope.launch { repo.power.refresh() }
			}

			override fun onStop(owner: LifecycleOwner) {
				ticking?.cancel()
				// the PCs' players are watched only while the app is in front (each link stays open while watched)
				watching?.cancel()
				repo.pcPlays.value = emptyMap()
			}
		})
	}

	/** what the PCs play, from their `media` topic */
	private fun watchPcs() {
		watching?.cancel()
		watching = scope.launch {
			core.pcs.map { list -> list.filter { it.linked }.map { it.id to it.name } }.distinctUntilChanged().collectLatest { pcs ->
				repo.pcPlays.value = repo.pcPlays.value.filterKeys { id -> pcs.any { it.first == id } }
				coroutineScope {
					for ((id, name) in pcs) launch { core.topic(id, "media").collect { repo.pcPlay(id, name, it) } }
				}
			}
		}
	}

	private fun pick(now: Now, pcs: List<PcPlay>): Shown {
		val pc = Handover.shown(pcs)
		return when {
			now.has && now.playing -> Shown.Phone(now)
			pc != null && pc.playing -> Shown.Pc(pc)
			now.has -> Shown.Phone(now)
			pc != null -> Shown.Pc(pc)
			else -> Shown.Nothing
		}
	}

	fun songOf(shown: Shown): Song? = when (shown) {
		is Shown.Phone -> repo.library.value.song(shown.now.path)
		is Shown.Pc -> shown.play.nas.takeIf { it.isNotEmpty() }?.let { repo.library.value.song(it) }
		Shown.Nothing -> null
	}

	private fun key(shown: Shown) = when (shown) {
		is Shown.Phone -> "phone\u0000${shown.now.path}"
		is Shown.Pc -> "pc\u0000${shown.play.nas}\u0000${shown.play.title}\u0000${shown.play.artist}"
		Shown.Nothing -> ""
	}

	fun title(shown: Shown) = when (shown) {
		is Shown.Phone -> shown.now.title.ifEmpty { songOf(shown)?.title.orEmpty() }
		is Shown.Pc -> shown.play.title
		Shown.Nothing -> ""
	}

	fun playing(shown: Shown) = when (shown) {
		is Shown.Phone -> shown.now.playing
		is Shown.Pc -> shown.play.playing
		Shown.Nothing -> false
	}

	/** seconds into the song shown, now */
	fun positionOf(shown: Shown): Double = when (shown) {
		is Shown.Phone -> player.positionMs() / 1000.0
		is Shown.Pc -> shown.play.positionNow()
		Shown.Nothing -> 0.0
	}

	private suspend fun wordsOf(shown: Shown): Words {
		songOf(shown)?.let { return repo.words(it) }
		return when (shown) {
			is Shown.Pc -> if (shown.play.title.isNotEmpty()) repo.wordsOf(shown.play.title, shown.play.artist) else Words.None
			is Shown.Phone -> Words.None
			Shown.Nothing -> Words()
		}
	}

	// ── steering what is shown (the mini player, Now playing, the widget) ──
	fun toggle() = steer("playPause") { player.toggle() }
	fun next() = steer("next") { player.next() }
	fun previous() = steer("previous") { player.previous() }

	fun seek(seconds: Double) = when (val now = shown.value) {
		is Shown.Pc -> scope.launch { call(now.play.pc, "seek", mapOf("position" to seconds)) }.let {}
		else -> player.seek((seconds * 1000).toLong())
	}

	private fun steer(action: String, here: () -> Unit) {
		when (val now = shown.value) {
			is Shown.Pc -> scope.launch { call(now.play.pc, action) }
			else -> here()
		}
	}

	private suspend fun call(pc: String, action: String, args: Map<String, Any?> = emptyMap()): kotlinx.serialization.json.JsonElement? = try {
		core.call(pc, "media", action, dev.pshell.music.data.json(args) as kotlinx.serialization.json.JsonObject)
	} catch (error: LinkError) {
		repo.message.value = error.message.orEmpty().ifEmpty { tr("The PC did not answer") }
		null
	}

	/** What the phone plays goes on on [pc] at the same second; the phone stops. */
	fun toPc(pc: String) {
		val now = player.now.value
		if (!now.has) return
		scope.launch {
			val args = Handover.toPc(now.path, now.queue, now.index, player.positionMs())
			try {
				core.call(pc, "media", "playNas", args, timeoutSeconds = 20)
				player.pause()
			} catch (error: LinkError) {
				repo.message.value = error.message.orEmpty().ifEmpty { tr("The PC did not take it") }
			}
		}
	}

	/** the sleep timer: when the phone stops (ms since the epoch), or -1 at the end of the song; null when off */
	val sleep = MutableStateFlow<Long?>(null)
	private var sleeping: Job? = null

	/** Stops the phone after [minutes], or at the end of the current song when [minutes] is 0; null turns it off. */
	fun sleepIn(minutes: Int?) {
		sleeping?.cancel()
		if (minutes == null) {
			sleep.value = null
			return
		}
		val now = player.now.value
		val wait = if (minutes > 0) minutes * 60_000L else (now.durationMs - player.positionMs() - 400).coerceAtLeast(0)
		sleep.value = if (minutes > 0) System.currentTimeMillis() + wait else -1L
		sleeping = scope.launch {
			kotlinx.coroutines.delay(wait)
			player.pause()
			sleep.value = null
		}
	}

	/** What [pc] plays goes on here at the same second; the PC pauses. */
	fun fromPc(pc: String) {
		scope.launch {
			val answer = call(pc, "handoff") ?: return@launch
			val take = Handover.fromPc(answer)
			if (take == null) {
				repo.message.value = tr("%s is no song of the NAS", answer["title"].str.ifEmpty { tr("That") })
				return@launch
			}
			player.play(take.queue, take.index, (take.position * 1000).toLong())
		}
	}

	companion object {
		lateinit var instance: App
	}
}
