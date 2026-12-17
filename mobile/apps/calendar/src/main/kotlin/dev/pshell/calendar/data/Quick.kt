package dev.pshell.calendar.data

import dev.pshell.lib.ui.Lang
import dev.pshell.lib.ui.trn
import dev.pshell.lib.ui.tr
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.ChronoUnit

/**
 * The quick reminder (widget and its sheet, `quick/QuickActivity`): what a
 * line says without core (a time picked under it, the level marks), the
 * quick picks' times and the next reminders the widget lists.
 */
object Quick {
	/** what `POST /api/reminders/parse` said of the line, for the sheet's preview */
	sealed interface Preview {
		data object Empty : Preview
		data class Found(val parsed: Parsed) : Preview

		/** core found no time: the quick picks */
		data class NoTime(val title: String) : Preview

		/** core found no title ("tomorrow 9") */
		data object NoTitle : Preview

		/** core not reachable: parsed when it is back */
		data object Offline : Preview
	}

	/** the quick picks, `.chips3` */
	enum class Pick {
		Hour, Tonight, Tomorrow, Other;

		val label: String get() = when (this) {
			Hour -> tr("In 1 h")
			Tonight -> tr("Tonight")
			Tomorrow -> tr("Tomorrow 9:00")
			Other -> tr("Pick…")
		}
	}

	fun at(pick: Pick, now: LocalDateTime = LocalDateTime.now()): LocalDateTime? = when (pick) {
		Pick.Hour -> now.plusHours(1).truncatedTo(ChronoUnit.MINUTES)
		Pick.Tonight -> now.toLocalDate().atTime(20, 0).let { if (it.isAfter(now)) it else it.plusDays(1) }
		Pick.Tomorrow -> now.toLocalDate().plusDays(1).atTime(9, 0)
		Pick.Other -> null
	}

	/** a time of the system's picker: today, or tomorrow when it has passed */
	fun next(time: LocalTime, now: LocalDateTime = LocalDateTime.now()): LocalDateTime =
		now.toLocalDate().atTime(time).let { if (it.isAfter(now)) it else it.plusDays(1) }

	private val marks = listOf(Regex("^(!{2,}|!|\\?)\\s*"), Regex("\\s*(!{2,}|!|\\?)$"))
	private val ask = Regex("^(?:remind me|erinnere? mich)(?:\\s+(?:to|about|that|an|daran|dass|zu))?\\b[,:]?\\s*", RegexOption.IGNORE_CASE)

	/** the level a line's `!!`/`!`/`?` asks for, as core reads it; null without */
	fun level(text: String): String? {
		val line = text.trim()
		for (pattern in marks) {
			val mark = pattern.find(line)?.groupValues?.get(1) ?: continue
			return if (mark.startsWith("!!")) "fullscreen" else if (mark == "!") "important" else "quiet"
		}
		return null
	}

	/** the line as the title when core gave none (a time picked under it): without the marks and "remind me" */
	fun title(text: String): String {
		var line = text.replace(Regex("\\s+"), " ").trim()
		for (pattern in marks) {
			val match = pattern.find(line) ?: continue
			line = line.removeRange(match.range).trim()
			break
		}
		line = line.replaceFirst(ask, "").trim(' ', ',', ';', ':', '-', '–', '—')
		return line.take(200)
	}

	/** what the widget lists under its line: the next open ones (fired first, then by time, then the triggers) */
	fun upcoming(reminders: List<Reminder>, active: Set<String>, count: Int): List<Reminder> {
		val open = reminders.filter { it.open }
		val fired = open.filter { it.id in active }
		val timed = open.filter { it.id !in active && it.next != null }.sortedBy { it.next }
		val triggers = open.filter { it.id !in active && it.next == null && it.trigger != "time" }
		return (fired + timed + triggers).take(count)
	}

	/** "today 14:00", "tomorrow 7:00", "When home" */
	fun whenText(reminder: Reminder, today: LocalDate = LocalDate.now()): String {
		Reminder.triggerText(reminder.trigger).takeIf { it.isNotEmpty() }?.let { return it }
		val at = reminder.next?.let(Times::ofEpoch) ?: return ""
		return Text.dayTime(at, reminder.allDay, today)
	}

	/** what goes to core or waits in the outbox: the line, the picked time (epoch s), the level, when it was written */
	fun body(text: String, at: LocalDateTime?, level: String?, made: Long): JsonObject = JsonObject(buildMap {
		put("text", JsonPrimitive(text.trim()))
		at?.let { put("at", JsonPrimitive(Times.epoch(it))) }
		level?.let { put("level", JsonPrimitive(it)) }
		put("made", JsonPrimitive(made))
	})

	/** the level's dot: amber when it insists */
	fun insists(level: String) = level == "important" || level == "fullscreen"
}
