package dev.pshell.games.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

/** The words and numbers of the mockup: "1 h 50", "148 h", "2 h ago", "14,99 €". */
object Format {
	/** Seconds as the stats say them: "1 h 50", "45 min", "9 h 40". */
	fun duration(seconds: Long): String {
		val minutes = seconds / 60
		val hours = minutes / 60
		val rest = minutes % 60
		return when {
			hours == 0L -> "$minutes min"
			rest == 0L -> "$hours h"
			else -> "$hours h ${rest.toString().padStart(2, '0')}"
		}
	}

	/** A game's play time (minutes) as the library says it: "148 h", "40 min". */
	fun playtime(minutes: Long): String = when {
		minutes <= 0 -> "–"
		minutes < 60 -> "$minutes min"
		else -> "${minutes / 60} h"
	}

	/** "now", "12 min ago", "2 h ago", "3 days ago", else the date. */
	fun ago(at: Long, now: Long): String {
		if (at <= 0) return "never"
		val seconds = (now - at).coerceAtLeast(0)
		return when {
			seconds < 120 -> "now"
			seconds < 3600 -> "${seconds / 60} min ago"
			seconds < 86400 -> "${seconds / 3600} h ago"
			seconds < 86400 * 2 -> "yesterday"
			seconds < 86400 * 14 -> "${seconds / 86400} days ago"
			else -> date(at)
		}
	}

	fun date(at: Long, zone: ZoneId = ZoneId.systemDefault()): String {
		val day = Instant.ofEpochSecond(at).atZone(zone).toLocalDate()
		return "${day.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)} ${day.dayOfMonth}"
	}

	fun time(at: Long, zone: ZoneId = ZoneId.systemDefault()): String {
		val moment = Instant.ofEpochSecond(at).atZone(zone)
		return "%02d:%02d".format(moment.hour, moment.minute)
	}

	/** "Today", "Yesterday", "Sun" within the week, else "Dec 3". */
	fun day(at: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
		val day = Instant.ofEpochSecond(at).atZone(zone).toLocalDate()
		val today = Instant.ofEpochSecond(now).atZone(zone).toLocalDate()
		return when {
			day == today -> "Today"
			day == today.minusDays(1) -> "Yesterday"
			day.isAfter(today.minusDays(7)) -> weekday(day)
			else -> date(at, zone)
		}
	}

	fun weekday(day: LocalDate): String = day.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)

	/** A session's line: "Today 18:12 – 20:02". */
	fun span(session: Session, now: Long, zone: ZoneId = ZoneId.systemDefault()) =
		"${day(session.start, now, zone)} ${time(session.start, zone)} – ${time(session.end, zone)}"

	/** A free game's time: "Thu 17:00" this week, "Dec 19" later, a weekday alone at midnight. */
	/** how long until [at]: "2 d 4 h", "5 h", "40 min" ("" when it is past) */
	fun left(at: Long, now: Long): String {
		val s = at - now
		return when {
			s <= 0 -> ""
			s >= 86400 -> "${s / 86400} d" + ((s % 86400) / 3600).let { if (it > 0) " $it h" else "" }
			s >= 3600 -> "${s / 3600} h"
			else -> "${(s / 60).coerceAtLeast(1)} min"
		}
	}

	fun moment(at: Long, now: Long, zone: ZoneId = ZoneId.systemDefault()): String {
		val then = Instant.ofEpochSecond(at).atZone(zone)
		val today = Instant.ofEpochSecond(now).atZone(zone).toLocalDate()
		val near = then.toLocalDate().isBefore(today.plusDays(7))
		val label = if (near) weekday(then.toLocalDate()) else date(at, zone)
		return if (then.hour == 0 && then.minute == 0) label else "$label ${time(at, zone)}"
	}

	/** Cents as the stores show euros: "14,99 €". */
	fun euros(cents: Long): String = "%d,%02d €".format(cents / 100, cents % 100)

	/** A target in whole euros where it is one: "39 €", else "39,50 €". */
	fun target(cents: Long): String = if (cents % 100 == 0L) "${cents / 100} €" else euros(cents)

	/** "39", "39,5", "39.50 €" → cents; null when it is no price. */
	fun cents(text: String): Long? {
		val clean = text.replace("€", "").replace(" ", "").replace(',', '.').trim()
		if (clean.isEmpty()) return null
		val value = clean.toBigDecimalOrNull() ?: return null
		if (value.signum() < 0) return null
		return value.movePointRight(2).setScale(0, java.math.RoundingMode.HALF_UP).toLong()
	}
}
