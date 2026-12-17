package dev.pshell.rhymes.data

import dev.pshell.lib.ui.tr
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.isNull
import dev.pshell.lib.core.list
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.LocalDate

// What the records of the collection `rhymes` stand for (docs/rhymes-app.md).

/** A sound file of a song on the NAS (`nas` is "" until a PC put it there). */
data class FileRef(val name: String, val nas: String, val size: Long) {
	val ready get() = nas.isNotEmpty()

	fun fields(): Map<String, Any?> = mapOf("name" to name, "nas" to nas, "size" to size)

	companion object {
		fun of(json: JsonElement?): FileRef? = (json as? JsonObject)?.let { FileRef(it["name"].str, it["nas"].str, it["size"].num?.toLong() ?: 0L) }?.takeIf { it.name.isNotEmpty() }
	}
}

/** Where a song's beat comes from: the file here, the NAS, a day's video, or why there is none. */
sealed interface BeatWay {
	data class Here(val name: String) : BeatWay
	data class Nas(val path: String, val name: String) : BeatWay
	data class Stream(val video: String) : BeatWay
	data class Missing(val why: String) : BeatWay

	companion object {
		/** [have] the length of the copy here (null: none). A beat the PC has not put on the NAS yet has `nas` "". */
		fun of(beat: FileRef?, video: String?, have: Long?): BeatWay = when {
			beat != null && have != null && (beat.size <= 0 || have == beat.size) -> Here(beat.name)
			beat != null && beat.ready -> Nas(beat.nas, beat.name)
			beat != null -> Missing(NOT_ON_NAS)
			!video.isNullOrEmpty() -> Stream(video)
			else -> Missing(NO_BEAT)
		}

		const val NOT_ON_NAS = "Beat not on the NAS yet"
		const val NO_BEAT = "No beat"
	}
}

/** A take (a clip of the desktop's studio): where it starts in the beat, how long, on or off. */
data class Take(
	val file: String, val name: String, val start: Double, val length: Double, val line: Int, val on: Boolean, val gain: Double,
	val created: Double, val nas: String, val size: Long, val raw: JsonObject,
) {
	fun with(changes: Map<String, Any?>): JsonObject = JsonObject(raw + (json(changes) as JsonObject))

	companion object {
		fun of(json: JsonElement?): Take? {
			val raw = json as? JsonObject ?: return null
			val file = raw["file"].str.ifEmpty { return null }
			return Take(
				file, raw["name"].str.ifEmpty { file }, raw["start"].num ?: 0.0, raw["length"].num ?: 0.0, raw["line"].num?.toInt() ?: -1,
				raw["on"]?.let { !it.isNull && it.bool || it.isNull } ?: true, raw["gain"].num ?: 1.0, raw["created"].num ?: 0.0,
				raw["nas"].str, raw["size"].num?.toLong() ?: 0L, raw,
			)
		}
	}
}

/** A line start: a time in the beat, or the times of a repeated hook's lines under its heading. */
sealed interface LineTime {
	data class At(val seconds: Double) : LineTime
	data class Ref(val times: List<Double?>) : LineTime

	companion object {
		fun of(json: JsonElement?): LineTime? = when {
			json.isNull -> null
			json is JsonObject -> Ref(json["ref"].list.map { if (it.isNull) null else it.num })
			else -> json.num?.let { At(it) }
		}

		fun json(time: LineTime?): JsonElement = when (time) {
			null -> JsonNull
			is At -> JsonPrimitive(time.seconds)
			is Ref -> JsonObject(mapOf("ref" to JsonArray(time.times.map { if (it == null) JsonNull else JsonPrimitive(it) })))
		}
	}
}

/** The daily beat of a day (`song.json` `daily`, the log entry). */
data class DayInfo(
	val date: String, val category: String, val word: String, val name: String, val credit: String, val creditRequired: Boolean,
	val limit: String, val license: List<String>, val videoId: String, val videoTitle: String, val videoUrl: String, val bpm: Double,
	val expires: String,
) {
	companion object {
		fun of(json: JsonElement?, date: String = ""): DayInfo {
			val video = json["video"]
			val license = json["license"].let { if (it is JsonArray) it.map { line -> line.str } else listOfNotNull(it.str.takeIf { s -> s.isNotEmpty() }) }
			return DayInfo(
				json["date"].str.ifEmpty { date }, json["category"].str, json["word"].str, json["name"].str, json["credit"].str, json["creditRequired"].bool,
				json["limit"].str, license, video["id"].str, video["title"].str, video["url"].str, json["bpm"].num ?: 0.0, json["expires"].str,
			)
		}
	}
}

data class Song(
	val id: String, val folder: String, val title: String, val artist: String, val created: Double, val modified: Double,
	val bpm: Double, val offset: Double, val bar: Int, val keyName: String, val camelot: String, val cue: Double, val loop: Pair<Double, Double>?,
	val done: Boolean, val latency: Double?, val beat: FileRef?, val beatName: String, val mix: FileRef?, val takes: List<Take>,
	val timed: List<Pair<String, LineTime?>>, val day: DayInfo?, val keepAsked: Double, val text: String?, val raw: JsonObject,
) {
	val isDay get() = id.startsWith("d:")
	val date get() = if (isDay) id.removePrefix("d:") else ""

	/** The words (null while the document is not here yet) as lines. */
	val lines: List<String> get() = (text ?: "").split("\n")

	/** Each line's start, matched to the words as they are now (docs/rhymes-app.md › timed). */
	val times: List<LineTime?> get() = Timed.align(timed, lines)

	val written get() = Lyrics.written(text ?: "")

	companion object {
		fun of(id: String, fields: JsonObject, text: String?): Song {
			val key = fields["key"]
			val loop = fields["loop"].list.mapNotNull { it.num }.takeIf { it.size == 2 }?.let { it[0] to it[1] }
			val timed = fields["timed"].list.mapNotNull { pair ->
				val items = pair.list
				if (items.isEmpty()) null else items[0].str to LineTime.of(items.getOrNull(1))
			}
			return Song(
				id, fields["folder"].str, fields["title"].str.ifEmpty { tr("Untitled") }, fields["artist"].str, fields["created"].num ?: 0.0,
				fields["modified"].num ?: 0.0, fields["bpm"].num ?: 0.0, fields["offset"].num ?: 0.0, fields["bar"].num?.toInt()?.takeIf { it > 0 } ?: 4,
				key["name"].str, key["camelot"].str, fields["cue"].num ?: 0.0, loop, fields["done"].bool, fields["latency"].num,
				FileRef.of(fields["beat"]), fields["beatName"].str, FileRef.of(fields["mix"]), fields["takes"].list.mapNotNull { Take.of(it) },
				timed, if (id.startsWith("d:")) DayInfo.of(fields["daily"], id.removePrefix("d:")) else null, fields["keep"].num ?: 0.0, text, fields,
			)
		}
	}
}

data class Idea(val id: String, val text: String, val created: Double, val source: String, val pinned: Boolean, val used: Boolean) {
	companion object {
		fun of(id: String, fields: JsonObject) = Idea(id, fields["text"].str, fields["created"].num ?: 0.0, fields["source"].str, fields["pinned"].bool, fields["used"].bool)
	}
}

data class Version(val id: String, val song: String, val at: Double, val why: String, val text: String) {
	companion object {
		fun of(id: String, fields: JsonObject) = Version(id, fields["song"].str, fields["at"].num ?: 0.0, fields["why"].str, fields["text"].str)
	}
}

/** A day of the daily log (`.daily/log.json`). */
data class LogEntry(val date: String, val info: DayInfo, val kept: String, val gone: Boolean, val first: String, val words: Int, val used: Boolean) {
	companion object {
		fun of(date: String, fields: JsonObject) =
			LogEntry(date, DayInfo.of(fields, date), fields["kept"].str, fields["gone"].bool, fields["first"].str, fields["words"].num?.toInt() ?: 0, fields["used"].bool)
	}
}

/** Everything of the collection at one moment. */
data class Library(
	val songs: List<Song> = emptyList(),
	val days: List<Song> = emptyList(),
	val ideas: List<Idea> = emptyList(),
	val versions: List<Version> = emptyList(),
	val log: List<LogEntry> = emptyList(),
) {
	val byId: Map<String, Song> by lazy { (songs + days).associateBy { it.id } }

	/** The newest day drawn (today when a PC drew it, else the last one). */
	val today: Song? get() = days.maxByOrNull { it.date }

	fun versionsOf(song: String) = versions.filter { it.song == song }.sortedByDescending { it.at }

	/** Days in a row with words, up to today (daily.py streak: yesterday keeps it alive). */
	fun streak(today: LocalDate = LocalDate.now()): Int {
		val written = (log.filter { it.words > 0 }.map { it.date } + days.filter { it.written.words > 0 }.map { it.date }).toSet()
		var day = if (today.toString() in written) today else today.minusDays(1)
		var count = 0
		while (day.toString() in written) {
			count += 1
			day = day.minusDays(1)
		}
		return count
	}

	companion object {
		fun of(records: Map<String, JsonObject>, texts: Map<String, String>): Library {
			val songs = ArrayList<Song>()
			val days = ArrayList<Song>()
			val ideas = ArrayList<Idea>()
			val versions = ArrayList<Version>()
			val log = ArrayList<LogEntry>()
			for ((id, fields) in records) {
				if (fields["_deleted"].bool) continue
				when {
					id.startsWith("s:") -> songs += Song.of(id, fields, texts[id])
					id.startsWith("d:") -> days += Song.of(id, fields, texts[id])
					id.startsWith("i:") -> ideas += Idea.of(id, fields)
					id.startsWith("v:") -> versions += Version.of(id, fields)
					id.startsWith("log:") -> log += LogEntry.of(id.removePrefix("log:"), fields)
				}
			}
			return Library(
				songs.sortedByDescending { it.modified }, days.sortedByDescending { it.date }, ideas.sortedByDescending { it.created },
				versions, log.sortedByDescending { it.date },
			)
		}
	}
}

/** What is written in the words: lines that are not headings, and their words. */
data class Written(val lines: List<String>, val words: Int) {
	val first get() = lines.firstOrNull().orEmpty()
}

object Lyrics {
	val HEADING = Regex("""\s*\[([^\]]+)\]\s*""")

	fun heading(line: String) = HEADING.matches(line)

	fun written(text: String): Written {
		val lines = text.split("\n").filter { it.isNotBlank() && !heading(it) }.map { it.trim() }
		return Written(lines, lines.sumOf { line -> line.split(Regex("\\s+")).count { it.isNotEmpty() } })
	}

	/** Whether the day's word (or a longer form of it) is in the words (daily.py `used`). */
	fun used(text: String, word: String): Boolean =
		word.isNotEmpty() && Regex("\\b" + Regex.escape(word) + "\\w*", RegexOption.IGNORE_CASE).containsMatchIn(text)

	/** A folder name for a new song: the title's slug, made unique with a bit of chance (two devices never pick the same). */
	fun folder(title: String, taken: Set<String>, random: () -> String): String {
		val base = title.lowercase().replace(Regex("[^a-z0-9\\s_-]"), "").trim().replace(Regex("[\\s_-]+"), "-").take(40).trim('-').ifEmpty { "untitled" }
		var name = "$base-${random()}"
		while (name in taken) name = "$base-${random()}"
		return name
	}

	/** A line's start in the beat, with the line it shows (a repeated hook shows the hook's line under its heading). */
	data class Mark(val t: Double, val row: Int, val shows: Int)

	/** The rows of the hook a heading at [at] repeats (library.py `repeated`): the first section before it of the same name with words. */
	fun repeated(lines: List<String>, at: Int): List<Int> {
		val name = HEADING.matchEntire(lines.getOrNull(at) ?: return emptyList())?.groupValues?.get(1)?.trim()?.lowercase() ?: return emptyList()
		for (start in 0 until at) {
			val other = HEADING.matchEntire(lines[start])?.groupValues?.get(1)?.trim()?.lowercase() ?: continue
			if (other != name) continue
			val out = ArrayList<Int>()
			for (row in start + 1 until lines.size) {
				if (heading(lines[row])) break
				if (lines[row].isNotBlank()) out += row
			}
			if (out.isNotEmpty()) return out
		}
		return emptyList()
	}

	/** Every start by time. */
	fun marks(lines: List<String>, times: List<LineTime?>): List<Mark> {
		val out = ArrayList<Mark>()
		times.forEachIndexed { row, time ->
			when (time) {
				is LineTime.At -> if (row < lines.size) out += Mark(time.seconds, row, row)
				is LineTime.Ref -> {
					val hook = repeated(lines, row)
					time.times.forEachIndexed { n, at -> if (at != null && at >= 0 && n < hook.size) out += Mark(at, row, hook[n]) }
				}
				null -> {}
			}
		}
		return out.sortedBy { it.t }
	}

	/** The rows that are written (not headings, not empty). */
	fun writtenRows(lines: List<String>) = lines.indices.filter { lines[it].isNotBlank() && !heading(lines[it]) }

	/** The section a row is in: its heading's name ("" before any). */
	fun section(lines: List<String>, row: Int): String {
		for (i in row downTo 0) HEADING.matchEntire(lines.getOrNull(i) ?: continue)?.let { return it.groupValues[1].trim() }
		return ""
	}

	/** The rows of the section [row] is in (heading to the next heading). */
	fun sectionRows(lines: List<String>, row: Int): IntRange {
		var start = row
		while (start > 0 && !heading(lines[start])) start -= 1
		var end = row + 1
		while (end < lines.size && !heading(lines[end])) end += 1
		return start until end
	}
}

/** Edits made here and edits that came from elsewhere, both kept (the words merge in the CRDT; this is the editor's side). */
object Merge {
	/** (start, removed, inserted) in UTF-16 units, not cutting a surrogate pair. */
	fun splice(old: String, new: String): Triple<Int, Int, String> {
		var prefix = 0
		while (prefix < old.length && prefix < new.length && old[prefix] == new[prefix]) prefix += 1
		if (prefix > 0 && Character.isHighSurrogate(old[prefix - 1])) prefix -= 1
		var suffix = 0
		while (suffix < old.length - prefix && suffix < new.length - prefix && old[old.length - 1 - suffix] == new[new.length - 1 - suffix]) suffix += 1
		if (suffix > 0 && Character.isLowSurrogate(old[old.length - suffix])) suffix -= 1
		return Triple(prefix, old.length - prefix - suffix, new.substring(prefix, new.length - suffix))
	}

	/** [base] changed into [ours] here and into [theirs] elsewhere: both changes, theirs never lost. */
	fun three(base: String, ours: String, theirs: String): String {
		if (ours == base || ours == theirs) return theirs
		if (theirs == base) return ours
		val (s1, r1, i1) = splice(base, ours)
		val (s2, r2, i2) = splice(base, theirs)
		val e1 = s1 + r1
		val e2 = s2 + r2
		return when {
			e1 <= s2 && !(e1 == s2 && s1 == s2) -> base.substring(0, s1) + i1 + base.substring(e1, s2) + i2 + base.substring(e2)
			e2 <= s1 -> base.substring(0, s2) + i2 + base.substring(e2, s1) + i1 + base.substring(e1)
			// both changed the same place: theirs as it is, ours put in where ours began
			else -> {
				val at = s1.coerceAtMost(theirs.length)
				theirs.substring(0, at) + i1 + theirs.substring(at)
			}
		}
	}

	/** Where a cursor at [cursor] in [old] is in [new]. */
	fun cursor(old: String, new: String, cursor: Int): Int {
		val (start, removed, inserted) = splice(old, new)
		return when {
			cursor <= start -> cursor
			cursor >= start + removed -> cursor + inserted.length - removed
			else -> start + inserted.length
		}.coerceIn(0, new.length)
	}
}

