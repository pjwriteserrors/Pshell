package dev.pshell.games.data

import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

/** One session of play, seconds; [via] the phone it was streamed to, "" on the PC. */
data class Session(val start: Long, val end: Long, val via: String = "") {
	val seconds get() = (end - start).coerceAtLeast(0)
}

/** A guide kept for a game (a browser tab of its last run, docs/games.md "Guides"). */
data class Guide(val url: String, val title: String, val host: String)

/**
 * A game of one PC as its export says (scripts/games.py export_records):
 * [pc] the PC's name, [id] the PC's game id (`steam:<appid>`, …), pictures as
 * Steam's public addresses ([cover], [hero], [header]) and [art], the kinds
 * the PC has of its own (through the link); [thumb] a small cover as base64
 * JPEG for a game without a public one (shown while the PC is off). Minutes
 * for [playtime] and [week], seconds since 1970 for [last].
 */
data class Game(
	val pc: String, val id: String, val name: String, val kind: String, val runner: String, val appid: String,
	val cover: String, val hero: String, val header: String, val art: List<String>,
	val playtime: Long, val last: Long, val week: Long, val installed: Boolean, val coop: List<String>?,
	val favorite: Boolean, val hidden: Boolean, val genres: List<String>, val sessions: List<Session>, val guides: List<Guide>,
	val thumb: String = "",
) {
	/** the app's key of it: unique over every PC */
	val key get() = "$pc/$id"
	val steam get() = kind == "steam"

	/** Steam's store calls it online or LAN co-op: PartyDeck can split it (Party.qml `offered`) */
	val party get() = coop.orEmpty().any { it == "online" || it == "lan" }
	val together get() = coop.orEmpty().isNotEmpty()

	/** how it starts, as the game page says it */
	val store get() = when (kind) {
		"steam" -> "Steam"
		"shortcut" -> "Steam · non-Steam"
		else -> when {
			runner.startsWith("proton") -> "Proton"
			runner == "wine" -> "Wine"
			runner == "steam" -> "Steam · non-Steam"
			else -> "Linux"
		}
	}

	val storeUrl get() = if (appid.all(Char::isDigit) && appid.isNotEmpty()) "https://store.steampowered.com/app/$appid/" else ""

	companion object {
		fun of(fields: JsonElement?): Game? {
			val id = fields["id"].str
			val pc = fields["pc"].str
			if (id.isEmpty() || pc.isEmpty()) return null
			return Game(
				pc, id, fields["name"].str.ifEmpty { id }, fields["kind"].str, fields["runner"].str, fields["appid"].str,
				fields["cover"].str, fields["hero"].str, fields["header"].str, fields["art"].list.map { it.str },
				fields["playtime"].long, fields["last"].long, fields["week"].long,
				fields["installed"].let { it == null || it is JsonNull || it.bool },
				(fields["coop"] as? JsonArray)?.map { it.str }, fields["favorite"].bool, fields["hidden"].bool,
				fields["genres"].list.map { it.str },
				fields["sessions"].list.mapNotNull { span ->
					val parts = span.list
					val start = parts.getOrNull(0).num?.toLong() ?: return@mapNotNull null
					val end = parts.getOrNull(1).num?.toLong() ?: return@mapNotNull null
					Session(start, end, parts.getOrNull(2).str)
				},
				fields["guides"].list.mapNotNull { guide ->
					guide["url"].str.takeIf { it.startsWith("http://") || it.startsWith("https://") }?.let { Guide(it, guide["title"].str, guide["host"].str) }
				},
				fields["thumb"].str,
			)
		}
	}
}

/** One way to a game's picture: an address, a kind the PC has of its own (a file here once fetched through the link), the record's small cover. */
sealed interface Pic {
	data class Url(val url: String) : Pic
	data class Own(val kind: String) : Pic
	data object Thumb : Pic
}

/**
 * Where a game's pictures may come from, best first; the screens go to the
 * next one when one fails (an address Steam's CDN answers 404 for, a file the
 * PC has not sent yet), so a cover shows whenever any of them is there.
 */
object Pictures {
	fun cover(game: Game): List<Pic> = buildList {
		if (game.cover.isNotEmpty()) add(Pic.Url(game.cover))
		if ("cover" in game.art) add(Pic.Own("cover"))
		if (game.thumb.isNotEmpty()) add(Pic.Thumb)
		if (game.header.isNotEmpty()) add(Pic.Url(game.header))
		if ("header" in game.art) add(Pic.Own("header"))
	}

	fun hero(game: Game): List<Pic> = buildList {
		if (game.hero.isNotEmpty()) add(Pic.Url(game.hero))
		if ("hero" in game.art) add(Pic.Own("hero"))
		if (game.header.isNotEmpty()) add(Pic.Url(game.header))
		if ("header" in game.art) add(Pic.Own("header"))
		for (pic in cover(game)) if (pic !in this) add(pic)
	}

	/** The small cover's bytes, null when it is no base64. */
	fun thumb(text: String): ByteArray? = if (text.isEmpty()) null else runCatching { java.util.Base64.getDecoder().decode(text) }.getOrNull()?.takeIf { it.size > 100 }
}

/** A PC with games (`pc:<host>`): its kind (pc, laptop), when it last wrote, Steam and PartyDeck there. */
data class GamePc(val name: String, val kind: String, val at: Long, val steam: Boolean, val partydeck: Boolean, val count: Int) {
	companion object {
		fun of(fields: JsonElement?): GamePc? {
			val name = fields["name"].str.ifEmpty { return null }
			return GamePc(name, fields["kind"].str.ifEmpty { "pc" }, fields["at"].long, fields["steam"].bool, fields["partydeck"].bool, fields["count"].long.toInt())
		}
	}
}

/** Every PC's games from the sync records (and the PCs' own answers on top). */
data class Library(val pcs: List<GamePc>, val games: List<Game>) {
	fun of(pc: String) = games.filter { it.pc.equals(pc, ignoreCase = true) && !it.hidden }

	fun game(key: String) = games.firstOrNull { it.key == key }

	/** every PC's games, one per name: the copy on [preferred], else the one played last */
	fun merged(preferred: String?): List<Game> = games.filter { !it.hidden }.groupBy { it.name.lowercase() }.values
		.map { copies -> copies.firstOrNull { it.pc.equals(preferred, ignoreCase = true) } ?: copies.maxBy { it.last } }
		.sortedWith(compareByDescending<Game> { it.last }.thenBy { it.name.lowercase() })

	/** the same game on every PC that has it ([game] included), by PC name */
	fun copies(game: Game): List<Game> = games.filter { !it.hidden && it.name.equals(game.name, ignoreCase = true) }.sortedBy { it.pc.lowercase() }

	fun pc(name: String) = pcs.firstOrNull { it.name.equals(name, ignoreCase = true) }

	companion object {
		val Empty = Library(emptyList(), emptyList())

		/** Records by id: `pc:<host>` and `g:<host>:<id>`; [live] (a PC's own answer, by host) wins over the sync's of that host. */
		fun of(records: Map<String, JsonObject>, live: Map<String, Map<String, JsonElement>> = emptyMap()): Library {
			val hosts = live.keys.map { it.lowercase() }.toSet()
			val all = records.filterKeys { id -> hosts.none { id == "pc:$it" || id.lowercase().startsWith("g:$it:") } }.mapValues { it.value as JsonElement } +
				live.values.fold(emptyMap()) { acc, map -> acc + map }
			val pcs = all.filterKeys { it.startsWith("pc:") }.values.mapNotNull(GamePc::of).sortedBy { it.name.lowercase() }
			val games = all.filterKeys { it.startsWith("g:") }.values.mapNotNull(Game::of)
				.sortedWith(compareByDescending<Game> { it.last }.thenBy { it.name.lowercase() })
			return Library(pcs, games)
		}
	}
}

/** The PC's live look (link topic `games`): what runs, the party, the lobby. */
data class Live(
	val running: Set<String>, val party: Party?, val partydeck: Boolean, val lobby: Lobby?,
	/** when each running game started (seconds), 0 when not said */
	val since: Map<String, Long> = emptyMap(),
	val sunshine: Boolean = false,
) {
	data class Party(val id: String, val name: String)

	companion object {
		val Empty = Live(emptySet(), null, false, null)

		fun of(json: JsonElement?): Live {
			if (json !is JsonObject) return Empty
			val party = json["party"].takeIf { it is JsonObject }?.let { Party(it["id"].str, it["name"].str) }
			val since = (json["since"] as? JsonObject)?.mapValues { it.value.long }?.filterValues { it > 0 }.orEmpty()
			return Live(json["running"].list.map { it.str }.toSet(), party, json["partydeck"].bool, Lobby.of(json["lobby"]), since, json["sunshine"].bool)
		}
	}
}

/** The party lobby on the PC (features/games.py Lobby.view). */
data class Lobby(
	val gameId: String, val gameName: String, val pads: List<Pad>, val players: List<Player>, val layout: String,
	val layouts: List<String>, val rects: List<List<Double>>, val ready: Boolean, val missing: List<String>, val starting: Boolean, val error: String,
) {
	data class Pad(val id: String, val name: String, val kind: String, val player: Int)
	data class Player(val pad: String, val profile: String, val name: String, val here: Boolean)

	companion object {
		fun of(json: JsonElement?): Lobby? {
			if (json !is JsonObject) return null
			return Lobby(
				json["game"]["id"].str, json["game"]["name"].str,
				json["pads"].list.map { Pad(it["id"].str, it["name"].str, it["kind"].str, it["player"].long.toInt()) },
				json["players"].list.map { Player(it["pad"].str, it["profile"].str, it["name"].str, it["here"].bool) },
				json["layout"].str, json["layouts"].list.map { it.str },
				json["rects"].list.map { rect -> rect.list.map { it.num ?: 0.0 } },
				json["ready"].bool, json["missing"].list.map { it.str }, json["starting"].bool, json["error"].str,
			)
		}
	}
}

/** A free game (pcore `/api/games/free`). [from]/[until] seconds, 0 when not said. */
data class FreeGame(val id: String, val store: String, val title: String, val url: String, val image: String, val from: Long, val until: Long, val now: Boolean) {
	companion object {
		fun of(it: JsonElement) = FreeGame(it["id"].str, it["store"].str, it["title"].str, it["url"].str, it["image"].str, it["from"].long, it["until"].long, it["now"].bool)

		/** `{free: [...], soon: [...]}` → now, coming */
		fun lists(json: JsonElement?): Pair<List<FreeGame>, List<FreeGame>> = json["free"].list.map(::of) to json["soon"].list.map(::of)
	}
}

/** A wish (pcore `/api/games/wishes`): prices in cents, [target] and [low] null when not known. */
data class Wish(
	val id: String, val store: String, val key: String, val title: String, val url: String, val image: String,
	val discount: Int, val final: Long?, val initial: Long?, val text: String, val target: Long?, val low: Long?,
) {
	val onSale get() = discount > 0
	val lowest get() = final != null && low != null && final <= low && onSale
	val atTarget get() = target != null && final != null && final <= target

	companion object {
		fun of(it: JsonElement): Wish {
			val price = it["price"].takeIf { p -> p is JsonObject }
			return Wish(
				it["id"].str, it["store"].str, it["key"].str, it["title"].str, it["url"].str, it["image"].str,
				price["discount"].long.toInt(), price["final"].num?.toLong(), price["initial"].num?.toLong(), price["text"].str,
				it["target"].num?.toLong(), it["low"].num?.toLong(),
			)
		}

		fun list(json: JsonElement?): List<Wish> = json["wishes"].list.map(::of)
	}
}
