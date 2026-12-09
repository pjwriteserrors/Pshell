package dev.pshell.nas.data

import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

/** The texts of the screens: sizes, days, counts (English like the shell). */
object Format {
	private val month = DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH)
	private val monthYear = DateTimeFormatter.ofPattern("MMM d, yyyy", Locale.ENGLISH)
	private val time = DateTimeFormatter.ofPattern("H:mm", Locale.ENGLISH)
	private val longMonth = DateTimeFormatter.ofPattern("MMMM yyyy", Locale.ENGLISH)

	/** "4 KB", "2.4 MB", "86 MB", "720 GB", "2.71 TB" (powers of 1000, like the disk's label) */
	fun size(bytes: Long): String {
		if (bytes < 1000) return "$bytes B"
		val units = listOf("KB", "MB", "GB", "TB", "PB")
		var value = bytes / 1000.0
		var unit = 0
		while (value >= 999.5 && unit < units.lastIndex) {
			value /= 1000.0
			unit += 1
		}
		val text = when {
			unit == 0 -> "%.0f".format(Locale.ROOT, value)
			unit >= 3 && value < 10 -> "%.2f".format(Locale.ROOT, value)
			value < 10 -> "%.1f".format(Locale.ROOT, value)
			else -> "%.0f".format(Locale.ROOT, value)
		}
		return "$text ${units[unit]}"
	}

	private fun dayOf(seconds: Double, zone: ZoneId) = Instant.ofEpochMilli((seconds * 1000).toLong()).atZone(zone).toLocalDate()

	/** "Today", "Yesterday", "Mar 3", "Mar 3, 2024" */
	fun day(seconds: Double, today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault()): String {
		if (seconds <= 0) return ""
		val day = dayOf(seconds, zone)
		return when {
			day == today -> "Today"
			day == today.minusDays(1) -> "Yesterday"
			day.year == today.year -> month.format(day)
			else -> monthYear.format(day)
		}
	}

	/** "Today 3:00", "Yesterday 22:10", "Mar 3" */
	fun dayTime(seconds: Double, today: LocalDate = LocalDate.now(), zone: ZoneId = ZoneId.systemDefault()): String {
		if (seconds <= 0) return ""
		val at = Instant.ofEpochMilli((seconds * 1000).toLong()).atZone(zone)
		val day = at.toLocalDate()
		return if (day == today || day == today.minusDays(1)) "${day(seconds, today, zone)} ${time.format(at)}" else day(seconds, today, zone)
	}

	fun clock(seconds: Double, zone: ZoneId = ZoneId.systemDefault()): String = time.format(Instant.ofEpochMilli((seconds * 1000).toLong()).atZone(zone))

	/** "just now", "2 min ago", "3 h ago", "4 days ago" */
	fun ago(seconds: Double, now: Double = System.currentTimeMillis() / 1000.0): String {
		val gone = (now - seconds).coerceAtLeast(0.0)
		return when {
			gone < 60 -> "just now"
			gone < 3600 -> "${(gone / 60).toInt()} min ago"
			gone < 86_400 -> "${(gone / 3600).toInt()} h ago"
			gone < 2 * 86_400 -> "yesterday"
			else -> "${(gone / 86_400).toInt()} days ago"
		}
	}

	/** what a folder holds: "42 items", "7 folders", "1 item", "Empty" */
	fun items(items: Int?, folders: Int?): String = when {
		items == null -> ""
		items == 0 -> "Empty"
		folders == items -> if (items == 1) "1 folder" else "$items folders"
		else -> if (items == 1) "1 item" else "$items items"
	}

	/** a file's second line: "2.4 MB · Mar 3" */
	fun fileLine(entry: Entry, today: LocalDate = LocalDate.now()): String =
		if (entry.dir) items(entry.items, entry.folders) else listOf(size(entry.size), day(entry.mtime, today)).filter { it.isNotEmpty() }.joinToString(" · ")

	fun count(n: Int, one: String, many: String = one + "s") = if (n == 1) "1 $one" else "$n $many"

	/** "December 2026" */
	fun month(month: YearMonth): String = longMonth.format(month)

	/** "Dec 8, 2025" */
	fun date(day: LocalDate): String = monthYear.format(day)

	fun percent(fraction: Double): String = "${(fraction * 100).toInt().coerceIn(0, 100)} %"

	/**
	 * A video's title: "Severance · S02E04" for an episode in a show's folder
	 * (the season folder skipped), else the name without its extension.
	 */
	fun videoTitle(path: String): String {
		val name = path.substringAfterLast('/')
		val stem = name.substringBeforeLast('.')
		val episode = Regex("(?i)\\bS(\\d{1,2})E(\\d{1,3})\\b").find(stem) ?: return stem
		val code = "S%02dE%02d".format(episode.groupValues[1].toInt(), episode.groupValues[2].toInt())
		val folders = path.trim('/').split('/').dropLast(1).asReversed()
		val show = folders.firstOrNull { !Regex("(?i)^(season|staffel|s)\\s*\\d+$").matches(it.trim()) }
			?: stem.substring(0, episode.range.first).replace('.', ' ').replace('_', ' ').trim(' ', '-')
		return if (show.isEmpty()) code else "$show · $code"
	}

	/** "14 photos", "3 videos", "1 photo", "5 files" by what they are */
	fun things(kinds: List<String>): String {
		val n = kinds.size
		return when {
			kinds.isNotEmpty() && kinds.all { it == "image" } -> count(n, "photo")
			kinds.isNotEmpty() && kinds.all { it == "video" } -> count(n, "video")
			kinds.isNotEmpty() && kinds.all { it == "image" || it == "video" } -> count(n, "item")
			else -> count(n, "file")
		}
	}

	fun monthOf(seconds: Long, zone: ZoneId = ZoneId.systemDefault()): YearMonth = YearMonth.from(Instant.ofEpochSecond(seconds).atZone(zone))

	fun daysBetween(a: LocalDate, b: LocalDate) = ChronoUnit.DAYS.between(a, b)
}
