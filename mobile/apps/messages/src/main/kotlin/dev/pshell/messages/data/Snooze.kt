package dev.pshell.messages.data

import dev.pshell.lib.ui.Lang
import dev.pshell.lib.ui.tr
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters
import java.util.Locale

/** One line of the snooze sheet: its name, when (ms) and how that is said ("Thu 09:00"). */
data class Later(val name: String, val until: Long, val said: String)

/**
 * When a snoozed chat comes back (mockup screen 4). The snooze is a record of
 * the sync collection `mail` (`z:<hash>` {chat, until}), so every device
 * keeps it; the PC marks the chat unread when it is due.
 */
object Snooze {
	val MORNING: LocalTime = LocalTime.of(9, 0)
	val EVENING: LocalTime = LocalTime.of(18, 0)

	/**
	 * Later today 18:00 (before 17:00; until 21:00 three hours on, to the full
	 * hour; later none), Tomorrow 09:00, Next week Monday 09:00.
	 */
	fun choices(now: ZonedDateTime): List<Later> {
		val out = ArrayList<Later>()
		val later = when {
			now.toLocalTime() < LocalTime.of(17, 0) -> now.with(EVENING).truncatedTo(ChronoUnit.MINUTES)
			now.toLocalTime() < LocalTime.of(21, 0) -> now.plusHours(3).let { at ->
				val whole = at.truncatedTo(ChronoUnit.HOURS)
				if (whole == at) whole else whole.plusHours(1)
			}
			else -> null
		}?.takeIf { it.toLocalDate() == now.toLocalDate() }
		if (later != null) out += Later("Later today", ms(later), time(later))
		val tomorrow = now.toLocalDate().plusDays(1).atTime(MORNING).atZone(now.zone)
		out += Later("Tomorrow", ms(tomorrow), "${weekday(tomorrow)} ${time(tomorrow)}")
		val monday = nextWeek(now.toLocalDate()).atTime(MORNING).atZone(now.zone)
		out += Later("Next week", ms(monday), "${weekday(monday)} ${time(monday)}")
		return out
	}

	/** the Monday after this week */
	fun nextWeek(day: LocalDate): LocalDate = day.with(TemporalAdjusters.next(DayOfWeek.MONDAY))

	/** a day picked: its morning, or – today – the evening */
	fun onDay(day: LocalDate, now: ZonedDateTime): Long {
		val at = day.atTime(MORNING).atZone(now.zone)
		return if (at.isAfter(now)) ms(at) else ms(day.atTime(EVENING).atZone(now.zone).coerceAtLeast(now.plusHours(1)))
	}

	/** "Snoozed until Fri 09:00", "Snoozed until 18:00" today, "Snoozed until Dec 24" further off */
	fun until(until: Long, now: ZonedDateTime): String {
		val at = java.time.Instant.ofEpochMilli(until).atZone(now.zone)
		val days = ChronoUnit.DAYS.between(now.toLocalDate(), at.toLocalDate())
		val said = when {
			days == 0L -> time(at)
			days in 1..6 -> "${weekday(at)} ${time(at)}"
			else -> at.format(DateTimeFormatter.ofPattern(if (Lang.de) "d. MMM" else "MMM d", Lang.locale))
		}
		return tr("Snoozed until %s", said)
	}

	private fun ZonedDateTime.coerceAtLeast(other: ZonedDateTime) = if (isBefore(other)) other else this
	private fun ms(at: ZonedDateTime) = at.toInstant().toEpochMilli()
	private fun time(at: ZonedDateTime) = at.format(DateTimeFormatter.ofPattern("HH:mm"))
	private fun weekday(at: ZonedDateTime) = at.dayOfWeek.getDisplayName(TextStyle.SHORT, Lang.locale)

	fun zone(): ZoneId = ZoneId.systemDefault()
}
