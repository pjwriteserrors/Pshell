package dev.pshell.games.data

import dev.pshell.lib.ui.tr
import android.content.Context
import dev.pshell.lib.core.ApiError
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.str
import dev.pshell.lib.link.CoreConnection
import dev.pshell.lib.link.LinkError
import dev.pshell.lib.link.PcState
import dev.pshell.lib.stream.Power
import dev.pshell.lib.stream.PowerPc
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** A PC of the library: its games' name, the base app's link to it and pcore's power look. */
data class Pc(val name: String, val kind: String, val link: PcState?, val power: PowerPc?, val info: GamePc?) {
	/** core's device id (link and power), "" when neither knows it */
	val id get() = link?.id ?: power?.id.orEmpty()
	val linked get() = link?.linked == true
	val awake get() = linked || power?.online == true || power?.session == true
	val gamesOn get() = link?.on("games") == true
}

/**
 * The app's state: the library of every PC (pcore's `games` records, the
 * PCs' own answers on top while they are linked), each PC's live look
 * (topic `games`), pcore's free games and wishes, and the ways to a PC
 * (the base app's link, pcore's power).
 */
@OptIn(FlowPreview::class)
class Repo(private val context: Context, val core: CoreConnection, val records: Records, private val scope: CoroutineScope) {
	val prefs = context.getSharedPreferences("games-app", Context.MODE_PRIVATE)
	val message = MutableStateFlow<String?>(null)
	val power = Power(core.api) { say(describe(it)) }

	/** the PCs' own answers (`games library`), by host */
	private val live = MutableStateFlow<Map<String, Map<String, JsonElement>>>(emptyMap())
	val library = MutableStateFlow(Library.of(records.all()))

	val free = MutableStateFlow<List<FreeGame>>(emptyList())
	val soon = MutableStateFlow<List<FreeGame>>(emptyList())
	val wishes = MutableStateFlow<List<Wish>>(emptyList())

	/** pictures fetched from a PC, bumped when one more is there */
	val art = MutableStateFlow(0)
	private val asked = ConcurrentHashMap<String, Long>()

	private val chosen = MutableStateFlow(prefs.getString("pc", "").orEmpty())

	init {
		decode(prefs.getString("deals", null))
		scope.launch {
			combine(records.version, live) { _, mine -> mine }.debounce(120).collect { mine ->
				library.value = Library.of(records.all(), mine)
			}
		}
	}

	/** every PC with games: the ones the records know, and the linked ones whose games plugin is on */
	val pcs: StateFlow<List<Pc>> = combine(library, core.pcs, power.devices) { lib, links, looks ->
		val names = (lib.pcs.map { it.name } + links.filter { it.on("games") }.map { it.name }).distinctBy { it.lowercase() }
		names.map { name ->
			val link = links.firstOrNull { it.name.equals(name, ignoreCase = true) }
			val look = looks.firstOrNull { it.name.equals(name, ignoreCase = true) || it.host.equals(name, ignoreCase = true) }
			val info = lib.pc(name)
			Pc(name, info?.kind ?: link?.kind?.ifEmpty { null } ?: look?.kind?.ifEmpty { null } ?: "pc", link, look, info)
		}.sortedWith(compareByDescending<Pc> { it.info?.count ?: 0 }.thenBy { it.name.lowercase() })
	}.stateIn(scope, SharingStarted.Eagerly, emptyList())

	/** the PC whose library shows: the one picked, else the first */
	val pc: StateFlow<Pc?> = combine(pcs, chosen) { list, name -> list.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: list.firstOrNull() }
		.stateIn(scope, SharingStarted.Eagerly, null)

	fun choose(name: String) {
		chosen.value = name
		prefs.edit().putString("pc", name).apply()
	}

	fun pcOf(name: String): Pc? = pcs.value.firstOrNull { it.name.equals(name, ignoreCase = true) }

	/** The live look of a PC while collected (nothing while it is not linked). */
	fun live(pc: Pc?): Flow<Live> {
		val id = pc?.link?.id ?: return flowOf(Live.Empty)
		return core.topic(id, "games").map(Live::of)
	}

	fun say(text: String) {
		message.value = text
	}

	fun describe(error: Throwable): String = when {
		error is LinkError && error.code == "offline" -> tr("The PC is not connected")
		error is LinkError && error.code == "plugin-off" -> tr("Games is off on the PC")
		error is LinkError && error.code == "timeout" -> tr("The PC did not answer")
		error is ApiError && error.status == 0 -> tr("pcore is not reachable")
		else -> error.message ?: tr("Failed")
	}

	// ── the library ────────────────────────────────────────────────────────
	suspend fun refresh(fresh: Boolean = false) {
		runCatching { records.pull() }
		power.refresh()
		for (pc in pcs.value.filter { it.linked && it.gamesOn }) {
			val answer = runCatching { core.call(pc.link!!.id, "games", "library", JsonObject(mapOf("fresh" to JsonPrimitive(fresh))), if (fresh) 200 else 60) }.getOrNull()
			val host = answer["host"].str
			val records = answer["records"] as? JsonObject
			if (host.isNotEmpty() && records != null) live.value = live.value + (host.lowercase() to records)
		}
		refreshDeals()
	}

	fun refreshSoon(fresh: Boolean = false) {
		scope.launch { refresh(fresh) }
	}

	/** A picture of the game the PC has of its own, as a file here (fetched once through the link). */
	fun artFile(game: Game, kind: String): File = File(context.filesDir, "art/${safe(game.pc)}/${safe(game.id)}-$kind.jpg")

	fun ensureArt(game: Game, kind: String) {
		if (kind !in game.art) return
		val file = artFile(game, kind)
		if (file.exists()) return
		val pc = pcOf(game.pc)?.takeIf { it.linked } ?: return
		val key = "${game.key}/$kind"
		val last = asked[key] ?: 0L
		if (System.currentTimeMillis() - last < 60_000) return
		asked[key] = System.currentTimeMillis()
		scope.launch {
			runCatching {
				val url = core.call(pc.link!!.id, "games", "art", JsonObject(mapOf("id" to JsonPrimitive(game.id), "kind" to JsonPrimitive(kind))), 30)["url"].str
				if (url.isEmpty()) return@launch
				val bytes = core.blob(pc.link.id, url, 12 shl 20) ?: return@launch
				withContext(Dispatchers.IO) {
					file.parentFile?.mkdirs()
					val temp = File(file.parentFile, file.name + ".tmp")
					temp.writeBytes(bytes)
					temp.renameTo(file)
				}
				art.value += 1
			}
		}
	}

	private val thumbs = ConcurrentHashMap<String, ByteArray>()

	/**
	 * What the image loader gets for [pics], in order: addresses as they are,
	 * the PC's own pictures that are here already (ensureArt fetches them),
	 * the record's small cover.
	 */
	fun models(game: Game, pics: List<Pic>): List<Any> = pics.mapNotNull { pic ->
		when (pic) {
			is Pic.Url -> pic.url
			is Pic.Own -> artFile(game, pic.kind).takeIf { it.exists() }
			Pic.Thumb -> thumbs[game.key + game.thumb.length]
				?: Pictures.thumb(game.thumb)?.also { thumbs[game.key + game.thumb.length] = it }
		}
	}

	fun covers(game: Game) = models(game, Pictures.cover(game))

	fun heroes(game: Game) = models(game, Pictures.hero(game))

	// ── playing ────────────────────────────────────────────────────────────
	/** The game started on its PC (the daemon's `games launch`); throws LinkError. */
	suspend fun start(game: Game, stream: Boolean): Launch.Started {
		val pc = pcOf(game.pc)?.link?.takeIf { it.linked }?.id ?: return startThroughCore(game, stream)
		val answer = core.call(pc, "games", "launch", JsonObject(mapOf("id" to JsonPrimitive(game.id), "stream" to JsonPrimitive(stream))), 90)
		return Launch.Started(answer["via"].str, answer["gamemode"].bool)
	}

	/**
	 * Without the link (the PC signed in, its phone daemon not up yet): pcore
	 * relays the start to the PC's shell (`power_command game`), which reports
	 * what runs; waited for up to 2 min. Throws LinkError.
	 */
	private suspend fun startThroughCore(game: Game, stream: Boolean): Launch.Started {
		val id = pcOf(game.pc)?.id?.takeIf { it.isNotEmpty() } ?: throw LinkError("offline", tr("%s is not connected", game.pc))
		// a failure from before this start (pcore's clock) does not count
		power.refresh()
		val before = power.look(id)?.gameError?.at ?: 0.0
		if (!power.game(id, game.id, stream)) throw LinkError("offline", tr("%s is not connected", game.pc))
		repeat(60) {
			kotlinx.coroutines.delay(2_000)
			power.refresh()
			val look = power.look(id)
			if (look?.games?.contains(game.id) == true) return Launch.Started("", false)
			val error = look?.gameError
			if (error != null && error.id == game.id && error.at > before) throw LinkError("failed", error.error.ifEmpty { tr("%s did not start", game.name) })
		}
		throw LinkError("timeout", tr("%1\$s did not start on %2\$s", game.name, game.pc))
	}

	/** The game ended on its PC (the daemon's `games stop`, up to ~15 s); throws LinkError. */
	suspend fun stop(game: Game): Stop.Report {
		val pc = pcOf(game.pc)?.link?.id ?: throw LinkError("offline", tr("%s is not connected", game.pc))
		return Stop.Report.of(core.call(pc, "games", "stop", JsonObject(mapOf("id" to JsonPrimitive(game.id))), 60))
	}

	/** Sunshine on the PC started or stopped; whether it runs now. Throws LinkError. */
	suspend fun sunshine(pcName: String, on: Boolean): Boolean {
		val pc = pcOf(pcName)?.link?.id ?: throw LinkError("offline", tr("%s is not connected", pcName))
		return core.call(pc, "games", "sunshine", JsonObject(mapOf("on" to JsonPrimitive(on))), 60)["running"].bool
	}

	suspend fun party(pc: Pc, action: String, args: Map<String, String> = emptyMap(), timeout: Int = 30): JsonElement? =
		core.call(pc.link?.id ?: throw LinkError("offline", tr("%s is not connected", pc.name)), "games", action, JsonObject(args.mapValues { JsonPrimitive(it.value) }), timeout)

	// ── deals (pcore) ──────────────────────────────────────────────────────
	suspend fun refreshDeals(): Boolean {
		val lists = runCatching { core.api.call("GET", "/api/games/free") }.getOrNull()
		val mine = runCatching { core.api.call("GET", "/api/games/wishes") }.getOrNull()
		if (lists != null) FreeGame.lists(lists).let { (now, coming) -> free.value = now; soon.value = coming }
		if (mine != null) wishes.value = Wish.list(mine)
		if (lists != null || mine != null) {
			prefs.edit().putString("deals", JsonObject(mapOf("free" to (lists ?: JsonNull), "wishes" to (mine ?: JsonNull))).toString()).apply()
		}
		return lists != null
	}

	private fun decode(text: String?) {
		val saved = dev.pshell.lib.core.parseJson(text ?: return)
		saved["free"].takeIf { it is JsonObject }?.let { FreeGame.lists(it).let { (now, coming) -> free.value = now; soon.value = coming } }
		saved["wishes"].takeIf { it is JsonObject }?.let { wishes.value = Wish.list(it) }
	}

	/** A store page as a wish; the wish, or null with the reason said. */
	suspend fun wish(request: Share.WishRequest): Wish? = try {
		val body = JsonObject(mapOf("store" to JsonPrimitive(request.store), "key" to JsonPrimitive(request.key),
			"title" to JsonPrimitive(request.title), "url" to JsonPrimitive(request.url)))
		val answer = core.api.call("POST", "/api/games/wishes", body)
		refreshDeals()
		Wish.of(answer["wish"] ?: JsonNull)
	} catch (error: ApiError) {
		say(describe(error))
		null
	}

	suspend fun target(wish: Wish, cents: Long?): Boolean = try {
		core.api.call("PATCH", "/api/games/wishes/${wish.id}", JsonObject(mapOf("target" to (cents?.let(::JsonPrimitive) ?: JsonNull))))
		refreshDeals()
		true
	} catch (error: ApiError) {
		say(describe(error))
		false
	}

	suspend fun unwish(wish: Wish): Boolean = try {
		core.api.call("DELETE", "/api/games/wishes/${wish.id}")
		wishes.value = wishes.value.filter { it.id != wish.id }
		true
	} catch (error: ApiError) {
		say(describe(error))
		false
	}

	companion object {
		fun safe(text: String) = text.replace(Regex("[^A-Za-z0-9._-]+"), "_")
	}
}
