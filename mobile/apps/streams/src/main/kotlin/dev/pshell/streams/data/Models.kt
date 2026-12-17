package dev.pshell.streams.data

import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

// What the sync collection `streams` holds (docs/streams-app.md), read
// without a schema. The PC's streams daemon writes all but `w:` (both ways),
// `do:` and `tn:` (the phone's).

/** A YouTube id makes its own picture; anything else brings an address. */
fun pictureOf(id: String, given: String): String = given.ifEmpty { if (YOUTUBE.matches(id)) "https://i.ytimg.com/vi/$id/mqdefault.jpg" else "" }

val YOUTUBE = Regex("^[A-Za-z0-9_-]{11}$")

data class Channel(
	val id: String, val name: String, val kind: String, val ref: String, val url: String, val avatar: String,
	val favorite: Boolean, val notify: String, val group: String, val live: Boolean,
) {
	val twitch get() = kind == "twitch"

	companion object {
		fun of(id: String, it: JsonElement?) = Channel(
			id, it["name"].str, it["kind"].str, it["ref"].str, it["url"].str, it["avatar"].str, it["favorite"].bool,
			it["notify"].str.ifEmpty { "live" }, it["group"].str, it["live"].bool,
		)
	}
}

data class Episode(
	val id: String, val n: Int, val number: Int?, val title: String, val duration: Double, val published: Double,
	val picture: String, val new: Boolean, val guessed: Boolean,
) {
	companion object {
		fun of(it: JsonElement?): Episode {
			val id = it["i"].str
			return Episode(
				id, it["n"].long.toInt(), it["e"].num?.toInt(), it["t"].str, it["d"].num ?: 0.0, it["p"].num ?: 0.0,
				pictureOf(id, it["th"].str), it["nw"].long == 1L, it["g"].long == 1L,
			)
		}
	}
}

data class Rule(val title: List<String>, val desc: List<String>, val not: List<String>, val noShorts: Boolean, val minMinutes: Double, val match: String) {
	companion object {
		fun of(it: JsonElement?) = Rule(
			it["title"].list.map { w -> w.str }, it["desc"].list.map { w -> w.str }, it["not"].list.map { w -> w.str },
			(it as? JsonObject)?.get("noShorts")?.let { v -> v.bool } ?: true, it["minMinutes"].num ?: 0.0, it["match"].str,
		)
	}
}

data class Series(
	val id: String, val name: String, val sources: List<String>, val channels: List<String>, val avatar: String, val status: String,
	val total: Int, val watched: Int, val left: Int, val next: String, val fresh: Int, val maybe: Int, val rule: Rule,
	val notify: String, val created: Double, val lastWatched: Double, val remaining: Double, val guess: Double,
	val episodes: List<Episode>,
) {
	val channelName: String get() = channels.joinToString(" & ")

	companion object {
		fun of(id: String, it: JsonElement?, episodes: List<Episode>) = Series(
			id, it["name"].str, it["sources"].list.map { s -> s.str }, it["channels"].list.map { s -> s.str }, it["avatar"].str,
			it["status"].str.ifEmpty { "active" }, it["total"].long.toInt(), it["watched"].long.toInt(), it["left"].long.toInt(), it["next"].str,
			it["fresh"].long.toInt(), it["maybe"].long.toInt(), Rule.of(it["rule"]), it["notify"].str.ifEmpty { "all" }, it["created"].num ?: 0.0,
			it["lastWatched"].num ?: 0.0, it["remaining"].num ?: 0.0, it["guess"].num ?: 0.0, episodes,
		)
	}
}

/** One stream of the week (`plan`): over (`past`), running, announced, or the regular hours (`sure` false). */
data class Slot(
	val source: String, val name: String, val starts: Double, val ends: Double, val title: String, val category: String,
	val sure: Boolean, val past: Boolean, val live: Boolean, val missed: Boolean, val avatar: String,
) {
	companion object {
		fun of(it: JsonElement?) = Slot(
			it["source"].str, it["name"].str, it["starts"].num ?: 0.0, it["ends"].num ?: 0.0, it["title"].str, it["category"].str,
			it["sure"].bool, it["past"].bool, it["live"].bool, it["missed"].bool, it["avatar"].str,
		)
	}
}

data class Live(
	val source: String, val name: String, val title: String, val category: String, val viewers: Long, val started: Double,
	val url: String, val avatar: String, val picture: String, val favorite: Boolean, val platform: String,
) {
	companion object {
		fun of(it: JsonElement?) = Live(
			it["source"].str, it["name"].str, it["title"].str, it["category"].str, it["viewers"].long, it["started"].num ?: 0.0,
			it["url"].str, it["avatar"].str, it["picture"].str, it["favorite"].bool, it["platform"].str,
		)
	}
}

data class TonightItem(val id: String, val series: String, val seriesName: String, val title: String, val n: Int, val seconds: Double, val recap: Double) {
	companion object {
		fun of(it: JsonElement?) = TonightItem(it["id"].str, it["series"].str, it["seriesName"].str, it["title"].str, it["n"].long.toInt(), it["seconds"].num ?: 0.0, it["recap"].num ?: 0.0)
	}
}

data class Suggestion(
	val key: String, val name: String, val sourceName: String, val sources: List<String>, val count: Int, val newest: Double,
	val why: List<String>, val playlist: Boolean, val videos: List<String>, val latest: String,
) {
	companion object {
		fun of(it: JsonElement?) = Suggestion(
			it["key"].str, it["name"].str, it["sourceName"].str, it["sources"].list.map { s -> s.str }, it["count"].long.toInt(), it["newest"].num ?: 0.0,
			it["why"].list.map { s -> s.str }, it["playlist"].bool, it["videos"].list.map { s -> s.str }, it["latest"].str,
		)
	}
}

/** A video of the channels' feed, of "Your channels together", or a "maybe". */
data class Video(
	val id: String, val title: String, val source: String, val duration: Double, val published: Double, val picture: String,
	val wasLive: Boolean = false, val with: String = "",
) {
	companion object {
		fun feed(it: JsonElement?): Video {
			val id = it["i"].str
			return Video(id, it["t"].str, it["s"].str, it["d"].num ?: 0.0, it["p"].num ?: 0.0, pictureOf(id, it["th"].str), it["wl"].long == 1L)
		}

		fun together(it: JsonElement?): Video {
			val id = it["id"].str
			return Video(id, it["title"].str, "", it["duration"].num ?: 0.0, it["published"].num ?: 0.0, pictureOf(id, ""), with = it["with"].str)
		}
	}
}

data class Hit(val before: String, val word: String, val after: String)

data class Maybe(val series: String, val seriesName: String, val video: String, val title: String, val published: Double, val duration: Double, val why: String, val hit: Hit?) {
	companion object {
		fun of(it: JsonElement?): Maybe {
			val hit = it["hit"]
			return Maybe(
				it["series"].str, it["seriesName"].str, it["video"].str, it["title"].str, it["published"].num ?: 0.0, it["duration"].num ?: 0.0, it["why"].str,
				if (hit["word"].str.isEmpty()) null else Hit(hit["before"].str, hit["word"].str, hit["after"].str),
			)
		}
	}
}

/** How far a video was watched (`w:<video>`), the same on every device: the later `at` wins. */
data class Progress(val pos: Double, val dur: Double, val watched: Boolean, val at: Double) {
	val fraction: Double get() = if (watched) 1.0 else if (dur > 0) (pos / dur).coerceIn(0.0, 1.0) else 0.0

	fun fields(): Map<String, Any?> = mapOf("pos" to pos, "dur" to dur, "watched" to watched, "at" to at)

	companion object {
		const val WATCHED = 0.9

		fun of(it: JsonElement?) = Progress(it["pos"].num ?: 0.0, it["dur"].num ?: 0.0, it["watched"].bool, it["at"].num ?: 0.0)

		/** The newer of two; on the same moment the one further along. */
		fun newer(a: Progress?, b: Progress?): Progress? = when {
			a == null -> b
			b == null -> a
			a.at != b.at -> if (a.at > b.at) a else b
			else -> if (a.pos >= b.pos) a else b
		}

		/** What the player reports, counted watched from 90 % like the PC. */
		fun at(pos: Double, dur: Double, now: Double, before: Progress?): Progress =
			Progress(pos, dur, (before?.watched == true) || (dur > 0 && pos / dur >= WATCHED), now)
	}
}

/** Where to skip or speed up (`mk:<video>`): intro and outro, silences; in seconds. */
data class Marks(val intro: ClosedFloatingPointRange<Double>?, val outro: ClosedFloatingPointRange<Double>?, val silences: List<ClosedFloatingPointRange<Double>>) {
	companion object {
		val None = Marks(null, null, emptyList())

		private fun range(it: JsonElement?): ClosedFloatingPointRange<Double>? {
			val pair = it.list.mapNotNull { v -> v.num }
			return if (pair.size >= 2 && pair[1] > pair[0]) pair[0]..pair[1] else null
		}

		fun of(it: JsonElement?) = Marks(range(it["intro"]), range(it["outro"]), it["silences"].list.mapNotNull(::range))
	}
}

data class Settings(val at: Double, val sponsorBlock: Boolean, val autoNext: Boolean, val trimSilence: Boolean) {
	companion object {
		val Default = Settings(0.0, true, true, false)

		fun flag(settings: Settings, key: String): Boolean? = when (key) {
			"sponsorBlock" -> settings.sponsorBlock
			"autoNext" -> settings.autoNext
			"trimSilence" -> settings.trimSilence
			else -> null
		}

		fun with(settings: Settings, key: String, on: Boolean): Settings = when (key) {
			"sponsorBlock" -> settings.copy(sponsorBlock = on)
			"autoNext" -> settings.copy(autoNext = on)
			"trimSilence" -> settings.copy(trimSilence = on)
			else -> settings
		}

		fun of(it: JsonElement?) = if (it == null || it is JsonNull) Default else
			Settings(it["at"].num ?: 0.0, (it as? JsonObject)?.get("sponsorBlock")?.bool ?: true, (it as? JsonObject)?.get("autoNext")?.bool ?: true, it["trimSilence"].bool)
	}
}

/** Everything the screens show, made from the records. */
data class Snapshot(
	val settings: Settings,
	val channels: List<Channel>,
	val series: List<Series>,
	val live: List<Live>,
	val monday: Double,
	val plan: List<Slot>,
	val tonight: List<TonightItem>,
	val tonightOrder: List<String>,
	val tonightDay: String,
	val explore: List<Suggestion>,
	val together: List<Video>,
	val maybe: List<Maybe>,
	val feed: List<Video>,
	val progress: Map<String, Progress>,
	val marks: Map<String, Marks>,
) {
	val channelById: Map<String, Channel> by lazy { channels.associateBy { it.id } }
	val seriesById: Map<String, Series> by lazy { series.associateBy { it.id } }
	val episodeById: Map<String, Pair<Series, Episode>> by lazy { series.flatMap { s -> s.episodes.map { it.id to (s to it) } }.toMap() }

	fun progressOf(video: String): Progress? = progress[video]

	companion object {
		val Empty = Snapshot(Settings.Default, emptyList(), emptyList(), emptyList(), 0.0, emptyList(), emptyList(), emptyList(), "", emptyList(), emptyList(), emptyList(), emptyList(), emptyMap(), emptyMap())

		/** The records (id → fields) as the screens want them. */
		fun of(records: Map<String, JsonElement>): Snapshot {
			val channels = ArrayList<Channel>()
			val series = ArrayList<Pair<String, JsonElement>>()
			val parts = HashMap<String, MutableList<Pair<Int, JsonElement>>>()
			val feeds = ArrayList<Pair<Int, JsonElement>>()
			val progress = HashMap<String, Progress>()
			val marks = HashMap<String, Marks>()
			for ((id, fields) in records) {
				when {
					id.startsWith("ch:") -> channels += Channel.of(id.removePrefix("ch:"), fields)
					id.startsWith("se:") -> series += id.removePrefix("se:") to fields
					id.startsWith("ep:") -> {
						val rest = id.removePrefix("ep:")
						val series_ = rest.substringBeforeLast(':')
						parts.getOrPut(series_) { ArrayList() } += (rest.substringAfterLast(':').toIntOrNull() ?: 0) to fields
					}
					id.startsWith("feed:") -> feeds += (id.removePrefix("feed:").toIntOrNull() ?: 0) to fields
					id.startsWith("w:") -> progress[id.removePrefix("w:")] = Progress.of(fields)
					id.startsWith("mk:") -> marks[id.removePrefix("mk:")] = Marks.of(fields)
				}
			}
			val shows = series.map { (id, fields) ->
				val episodes = parts[id].orEmpty().sortedBy { it.first }.flatMap { (_, part) -> part["items"].list.map(Episode::of) }
				Series.of(id, fields, Ordering.episodes(episodes))
			}.sortedBy { it.created }
			val plan = records["plan"]
			val order = records["tn:order"]
			return Snapshot(
				Settings.of(records["pc"]),
				channels.sortedWith(compareByDescending<Channel> { it.favorite }.thenBy { it.name.lowercase() }),
				shows,
				records["live"]["items"].list.map(Live::of),
				plan["monday"].num ?: 0.0,
				plan["items"].list.map(Slot::of).sortedBy { it.starts },
				records["tonight"]["items"].list.map(TonightItem::of),
				order["items"].list.map { it.str },
				order["day"].str,
				records["explore"]["items"].list.map(Suggestion::of),
				records["together"]["items"].list.map(Video::together),
				records["maybe"]["items"].list.map(Maybe::of),
				feeds.sortedBy { it.first }.flatMap { (_, part) -> part["items"].list.map(Video::feed) },
				progress,
				marks,
			)
		}
	}
}
