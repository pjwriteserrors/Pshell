package dev.pshell.games.data

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.TemporalAdjusters

/**
 * Play time from the sessions every PC keeps (game-sessions.json, through
 * the sync): a day's, a week's (Monday to Sunday, local days) and what was
 * played most. Seconds in, seconds out.
 */
object Stats {
	data class Played(val game: Game, val seconds: Long)

	data class Week(val start: LocalDate, val days: List<Long>, val total: Long, val most: List<Played>, val today: Int)

	/** The part of [session] within [from, to). */
	fun overlap(session: Session, from: Long, to: Long): Long = (minOf(session.end, to) - maxOf(session.start, from)).coerceAtLeast(0)

	fun dayStart(date: LocalDate, zone: ZoneId): Long = date.atStartOfDay(zone).toEpochSecond()

	/** Seconds of play of [games] on [date]. */
	fun day(games: List<Game>, date: LocalDate, zone: ZoneId): Long {
		val from = dayStart(date, zone)
		val to = dayStart(date.plusDays(1), zone)
		return games.sumOf { game -> game.sessions.sumOf { overlap(it, from, to) } }
	}

	fun monday(date: LocalDate): LocalDate = date.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

	/** The week [weeksBack] weeks before the one of [now]: a bar a day, the total, the most played first. */
	fun week(games: List<Game>, now: Long, zone: ZoneId, weeksBack: Int = 0): Week {
		val today = Instant.ofEpochSecond(now).atZone(zone).toLocalDate()
		val start = monday(today).minusWeeks(weeksBack.toLong())
		val days = (0 until 7).map { day(games, start.plusDays(it.toLong()), zone) }
		val from = dayStart(start, zone)
		val to = dayStart(start.plusDays(7), zone)
		val most = games.map { game -> Played(game, game.sessions.sumOf { overlap(it, from, to) }) }
			.filter { it.seconds > 0 }.sortedByDescending { it.seconds }
		return Week(start, days, days.sum(), most, if (weeksBack == 0) (today.dayOfWeek.value - 1) else -1)
	}

	/** One game's play since this week's Monday. */
	fun thisWeek(game: Game, now: Long, zone: ZoneId): Long {
		val from = dayStart(monday(Instant.ofEpochSecond(now).atZone(zone).toLocalDate()), zone)
		return game.sessions.sumOf { overlap(it, from, Long.MAX_VALUE) }
	}

	/** The game to go on with: the one played last (and not hidden). */
	fun continuing(games: List<Game>): Game? = games.filter { !it.hidden && it.last > 0 }.maxByOrNull { it.last }
}
