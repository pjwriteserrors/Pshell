package dev.pshell.streams.data

import dev.pshell.lib.ui.Lang
import dev.pshell.lib.ui.tr
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToLong

/** The order of a series and what comes next (the PC decided the order; `n` keeps it). */
object Ordering {
	fun episodes(items: List<Episode>): List<Episode> = items.sortedBy { it.n }

	fun watched(episode: Episode, progress: Map<String, Progress>): Boolean = progress[episode.id]?.watched == true

	/** The first episode not watched, with what came from every device. */
	fun nextUp(series: Series, progress: Map<String, Progress>): Episode? =
		series.episodes.firstOrNull { !watched(it, progress) }

	/** The episode after [video] in its series that is not watched yet. */
	fun after(series: Series, video: String, progress: Map<String, Progress>): Episode? {
		val index = series.episodes.indexOfFirst { it.id == video }
		if (index < 0) return null
		return series.episodes.drop(index + 1).firstOrNull { !watched(it, progress) }
	}

	fun watchedCount(series: Series, progress: Map<String, Progress>) = series.episodes.count { watched(it, progress) }
}

/** Something begun and not finished, newest first: series episodes and the channels' videos. */
data class Begun(val video: String, val title: String, val picture: String, val progress: Progress, val series: String)

object Continue {
	fun of(snapshot: Snapshot, limit: Int = 12): List<Begun> {
		val out = ArrayList<Begun>()
		val seen = HashSet<String>()
		for ((id, kept) in snapshot.progress.entries.sortedByDescending { it.value.at }) {
			if (kept.watched || kept.pos < 30 || kept.dur <= 0 || kept.pos / kept.dur >= Progress.WATCHED) continue
			val found = snapshot.episodeById[id]
			if (found != null) {
				val (series, episode) = found
				out += Begun(id, "${series.name} · ${Format.episode(episode)}", episode.picture, kept, series.id)
			} else {
				val video = snapshot.feed.firstOrNull { it.id == id } ?: continue
				out += Begun(id, video.title, video.picture, kept, "")
			}
			if (seen.add(id) && out.size >= limit) break
		}
		return out
	}
}

/** Tonight's list: the PC's, without what was watched since, in the phone's order when one was set today. */
object Tonight {
	fun of(snapshot: Snapshot, today: String, watchedToo: Boolean = false): List<TonightItem> {
		val items = snapshot.tonight.filter { watchedToo || snapshot.progress[it.id]?.watched != true }
		if (snapshot.tonightDay != today || snapshot.tonightOrder.isEmpty()) return items
		val place = snapshot.tonightOrder.withIndex().associate { it.value to it.index }
		return items.sortedBy { place[it.id] ?: (1000 + items.indexOf(it)) }
	}

	fun move(items: List<String>, from: Int, to: Int): List<String> {
		if (from !in items.indices || to !in items.indices) return items
		val list = items.toMutableList()
		list.add(to, list.removeAt(from))
		return list
	}
}

/** The week of the Plan page: Monday to Sunday, each day's streams in order. */
data class Day(val date: LocalDate, val past: Boolean, val today: Boolean, val slots: List<Slot>)

object Week {
	fun monday(now: Instant, zone: ZoneId): LocalDate = now.atZone(zone).toLocalDate().with(DayOfWeek.MONDAY)

	fun of(plan: List<Slot>, now: Instant, zone: ZoneId): List<Day> {
		val monday = monday(now, zone)
		val today = now.atZone(zone).toLocalDate()
		return (0 until 7).map { offset ->
			val date = monday.plusDays(offset.toLong())
			val slots = plan.filter { Instant.ofEpochSecond(it.starts.toLong()).atZone(zone).toLocalDate() == date }.sortedBy { it.starts }
			Day(date, date < today, date == today, slots)
		}
	}

	/** What the day shows first: today, else Monday. */
	fun initial(days: List<Day>): Int = days.indexOfFirst { it.today }.coerceAtLeast(0)

	/** The episodes of followed series that came out this week, newest first. */
	fun newEpisodes(series: List<Series>, now: Instant, zone: ZoneId): List<Pair<Series, Episode>> {
		val start = monday(now, zone).atStartOfDay(zone).toEpochSecond().toDouble()
		return series.flatMap { s -> s.episodes.filter { it.published >= start && !it.guessed }.map { s to it } }.sortedByDescending { it.second.published }
	}

	/** The coming streams for the widget: running first, then what is announced or usual, from now on. */
	fun upcoming(plan: List<Slot>, now: Double, limit: Int = 4): List<Slot> =
		plan.filter { it.live || (!it.past && it.starts >= now - 1800) }.sortedWith(compareByDescending<Slot> { it.live }.thenBy { it.starts }).take(limit)
}

object Format {
	fun clock(seconds: Double): String {
		val total = seconds.roundToLong().coerceAtLeast(0)
		val h = total / 3600
		val m = (total % 3600) / 60
		val s = total % 60
		return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
	}

	fun time(seconds: Double, zone: ZoneId = ZoneId.systemDefault()): String =
		Instant.ofEpochSecond(seconds.toLong()).atZone(zone).format(DateTimeFormatter.ofPattern("HH:mm"))

	fun left(progress: Progress?, duration: Double): String {
		val total = progress?.dur?.takeIf { it > 0 } ?: duration
		val rest = (total - (progress?.pos ?: 0.0)).coerceAtLeast(0.0)
		return tr("%d min left", (rest / 60).roundToLong().coerceAtLeast(1))
	}

	fun span(seconds: Double): String {
		val minutes = (seconds / 60).roundToLong()
		return if (minutes >= 60) tr("%d h %d", minutes / 60, minutes % 60) else tr("%d min", minutes)
	}

	fun viewers(count: Long): String = when {
		count >= 100_000 -> "${count / 1000}k"
		count >= 1_000 -> "%.1fk".format(Locale.ROOT, count / 1000.0).replace(".0k", "k")
		else -> count.toString()
	}

	fun episode(episode: Episode): String = tr("Ep. %d", episode.number ?: episode.n)

	/** "Today 17:00", "yesterday", "Dec 2" */
	fun day(seconds: Double, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault(), withTime: Boolean = false): String {
		if (seconds <= 0) return ""
		val at = Instant.ofEpochSecond(seconds.toLong()).atZone(zone)
		val today = now.atZone(zone).toLocalDate()
		return when (at.toLocalDate()) {
			today -> if (withTime) tr("Today %s", at.format(DateTimeFormatter.ofPattern("HH:mm"))) else tr("today")
			today.minusDays(1) -> tr("yesterday")
			else -> at.format(DateTimeFormatter.ofPattern(if (Lang.de) (if (at.year == today.year) "d. MMM" else "d. MMM yyyy") else (if (at.year == today.year) "MMM d" else "MMM d, yyyy"), Lang.locale))
		}
	}

	fun weekday(date: LocalDate): String = date.dayOfWeek.getDisplayName(TextStyle.SHORT, Lang.locale)

	/** [seconds] falls on today (not the text "today", which is translated) */
	fun isToday(seconds: Double, now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): Boolean =
		seconds > 0 && Instant.ofEpochSecond(seconds.toLong()).atZone(zone).toLocalDate() == now.atZone(zone).toLocalDate()

	fun today(now: Instant = Instant.now(), zone: ZoneId = ZoneId.systemDefault()): String = now.atZone(zone).toLocalDate().toString()
}
