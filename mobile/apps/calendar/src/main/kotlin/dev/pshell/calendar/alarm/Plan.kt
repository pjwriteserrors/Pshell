package dev.pshell.calendar.alarm

import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.isNull
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.time.temporal.TemporalAdjusters

/** A reminder's repeat as core sends it (`{every, n, days, until}`). */
data class Repeat(val every: String, val n: Int = 1, val days: List<Int> = emptyList(), val until: Long? = null) {
	fun toJson(): JsonObject = JsonObject(buildMap {
		put("every", JsonPrimitive(every))
		put("n", JsonPrimitive(n))
		if (every == "week" && days.isNotEmpty()) put("days", JsonArray(days.map { JsonPrimitive(it) }))
		if (until != null) put("until", JsonPrimitive(until))
	})

	companion object {
		fun of(data: JsonElement?): Repeat? {
			val every = data["every"].str
			if (every !in EVERY) return null
			return Repeat(
				every, data["n"].long.toInt().coerceAtLeast(1),
				data["days"].list.map { it.long.toInt() }.filter { it in 1..7 }.distinct().sorted(),
				data["until"].takeUnless { it.isNull }?.long,
			)
		}

		val EVERY = listOf("day", "week", "month", "year")
	}
}

/**
 * A reminder of core (`GET /api/reminders`) with what the phone needs to
 * ring it by itself: repeat, pending occurrences, snooze, escalation.
 */
data class Entry(
	val id: String,
	val title: String,
	val note: String = "",
	/** epoch seconds; null for one that only a trigger fires */
	val at: Long? = null,
	val allDay: Boolean = false,
	val repeat: Repeat? = null,
	val level: String = "normal",
	val escalateMin: Int = 10,
	val trigger: String = "time",
	val state: String = "open",
	val snoozedUntil: Long? = null,
	val next: Long? = null,
	/** fired and not acknowledged */
	val pending: List<Long> = emptyList(),
	val updated: Long = 0,
) {
	val open get() = state == "open"

	fun toJson(): JsonObject = JsonObject(mapOf(
		"id" to JsonPrimitive(id), "title" to JsonPrimitive(title), "note" to JsonPrimitive(note),
		"at" to (at?.let { JsonPrimitive(it) } ?: JsonNull), "all_day" to JsonPrimitive(allDay),
		"repeat" to (repeat?.toJson() ?: JsonNull), "level" to JsonPrimitive(level), "escalate_min" to JsonPrimitive(escalateMin),
		"trigger" to JsonPrimitive(trigger), "state" to JsonPrimitive(state),
		"snoozed_until" to (snoozedUntil?.let { JsonPrimitive(it) } ?: JsonNull), "next" to (next?.let { JsonPrimitive(it) } ?: JsonNull),
		"pending" to JsonArray(pending.map { JsonPrimitive(it) }), "updated" to JsonPrimitive(updated),
	))

	companion object {
		val LEVELS = listOf("quiet", "normal", "important", "fullscreen")

		fun of(data: JsonElement?): Entry? {
			val id = data["id"].str
			if (id.isEmpty()) return null
			return Entry(
				id = id,
				title = data["title"].str,
				note = data["note"].str,
				at = data["at"].takeUnless { it.isNull }?.long,
				allDay = data["all_day"].bool,
				repeat = Repeat.of(data["repeat"]),
				level = data["level"].str.takeIf { it in LEVELS } ?: "normal",
				escalateMin = if (data["escalate_min"].isNull) 10 else data["escalate_min"].long.toInt(),
				trigger = data["trigger"].str.ifEmpty { "time" },
				state = data["state"].str.ifEmpty { "open" },
				snoozedUntil = data["snoozed_until"].takeUnless { it.isNull }?.long,
				next = data["next"].takeUnless { it.isNull }?.long,
				pending = data["pending"].list.map { it.long }.filter { it > 0 },
				updated = data["updated"].long,
			)
		}

		/** `GET /api/reminders` (or the cached copy) */
		fun list(data: JsonElement?): List<Entry> = data["reminders"].list.mapNotNull(::of)

		fun listJson(entries: List<Entry>) = JsonObject(mapOf("reminders" to JsonArray(entries.map { it.toJson() })))
	}
}

/**
 * When a reminder is due, without the server: the phone sets its own alarms
 * from the cached list so a reminder rings offline too. Pure (AlarmsTest).
 */
object Schedule {
	/** An alarm to set: [occurrence] is the reminder's scheduled time (its id on the server), [at] when the phone rings. */
	data class Due(val id: String, val occurrence: Long, val at: Long)

	const val ALL_DAY_HOUR = 9

	private fun epoch(time: LocalDateTime, zone: ZoneId) = time.atZone(zone).toEpochSecond()

	/** The next [limit] occurrences strictly after [after] (epoch s), by `at` and `repeat` in [zone]. */
	fun occurrences(reminder: Entry, after: Long, zone: ZoneId, limit: Int = 1): List<Long> {
		val at = reminder.at ?: return emptyList()
		val given = Instant.ofEpochSecond(at).atZone(zone).toLocalDateTime()
		// as core: an all-day one rings at 9
		val base = if (reminder.allDay) given.toLocalDate().atTime(ALL_DAY_HOUR, 0) else given
		val repeat = reminder.repeat ?: return epoch(base, zone).let { if (it > after) listOf(it) else emptyList() }
		val until = repeat.until ?: Long.MAX_VALUE
		val n = repeat.n.coerceAtLeast(1).toLong()
		val out = ArrayList<Long>()
		val from = Instant.ofEpochSecond(maxOf(after, at)).atZone(zone).toLocalDateTime()
		// where to start counting, a step before the first that can be after [after]
		val unit = when (repeat.every) { "day" -> ChronoUnit.DAYS; "week" -> ChronoUnit.WEEKS; "month" -> ChronoUnit.MONTHS; else -> ChronoUnit.YEARS }
		val start = maxOf(0L, unit.between(base, from) / n - 1)
		var guard = 0
		if (repeat.every == "week" && repeat.days.isNotEmpty()) {
			val monday = base.toLocalDate().with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))
			var week = start
			while (out.size < limit && guard++ < 2000) {
				for (day in repeat.days.sorted()) {
					val date = monday.plusWeeks(week * n).plusDays((day - 1).toLong())
					if (date.isBefore(base.toLocalDate())) continue
					val time = epoch(date.atTime(base.toLocalTime()), zone)
					if (time > until) return out
					if (time > after && out.size < limit) out += time
				}
				week++
			}
			return out
		}
		var k = start
		while (out.size < limit && guard++ < 5000) {
			val step = k * n
			val time = epoch(when (repeat.every) {
				"day" -> base.plusDays(step)
				"week" -> base.plusWeeks(step)
				"month" -> base.plusMonths(step)
				else -> base.plusYears(step)
			}, zone)
			if (time > until) break
			if (time > after) out += time
			k++
		}
		return out
	}

	/**
	 * The alarm a reminder needs now: its snooze, or the first occurrence after
	 * [now] the phone has not shown or seen acknowledged ([seen]). Core's
	 * `next` first when it is still ahead, then the phone's own count.
	 */
	fun next(reminder: Entry, now: Long, zone: ZoneId, seen: (String, Long) -> Boolean): Due? {
		if (!reminder.open) return null
		reminder.snoozedUntil?.let { until ->
			if (until > now) return Due(reminder.id, reminder.pending.maxOrNull() ?: until, until)
		}
		if (reminder.trigger != "time") return null
		val candidates = (listOfNotNull(reminder.next) + occurrences(reminder, now, zone, 4)).filter { it > now }.distinct().sorted()
		val first = candidates.firstOrNull { !seen(reminder.id, it) } ?: return null
		return Due(reminder.id, first, first)
	}

	/** Every alarm of the list (quiet ones ring nowhere). */
	fun plan(list: List<Entry>, now: Long, zone: ZoneId, seen: (String, Long) -> Boolean): List<Due> =
		list.filter { it.level != "quiet" }.mapNotNull { next(it, now, zone, seen) }.sortedBy { it.at }

	/** Alarms planned earlier whose time passed while the phone could not ring them (off, killed): shown now, up to [window] s late. */
	fun missed(planned: Collection<Due>, now: Long, window: Long, seen: (String, Long) -> Boolean): List<Due> =
		planned.filter { it.at <= now && now - it.at <= window && !seen(it.id, it.occurrence) }

	/** "Tomorrow" of a snooze: the same time of day, a day later. */
	fun tomorrow(now: Long, zone: ZoneId): Long = Instant.ofEpochSecond(now).atZone(zone).plusDays(1).toEpochSecond()
}

/**
 * One notification per reminder; this decides what a fire (the phone's own
 * alarm, core's event, `/active` after being offline) does to it, so the
 * same occurrence never rings twice.
 */
object Dedupe {
	/** What the phone shows for a reminder now. */
	data class Shown(val id: String, val occurrence: Long, val level: String, val escalated: Boolean, val at: Long)

	enum class Action { Ignore, Show, Escalate, Adopt }

	/** Within this many seconds two fires of one reminder with different occurrences are one (a snooze, a trigger seen by phone and core). */
	const val SAME = 300L

	fun decide(shown: Shown?, acked: Boolean, occurrence: Long, escalated: Boolean, now: Long): Action {
		if (acked) return Action.Ignore
		if (shown == null) return Action.Show
		if (shown.occurrence == occurrence) return if (escalated && !shown.escalated) Action.Escalate else Action.Ignore
		if (kotlin.math.abs(now - shown.at) <= SAME) return if (escalated && !shown.escalated) Action.Escalate else Action.Adopt
		// an older occurrence is still showing; a new one replaces it
		return if (occurrence > shown.occurrence) Action.Show else Action.Ignore
	}

	/** The level a fire is shown at: escalated is fullscreen. */
	fun level(level: String, escalated: Boolean) = if (escalated && level == "important") "fullscreen" else level

	/** When an important one, shown at [shownAt], is escalated by the phone itself; null for never. */
	fun escalateAt(level: String, escalateMin: Int, occurrence: Long, shownAt: Long): Long? =
		if (level != "important" || escalateMin <= 0) null else maxOf(occurrence, shownAt) + escalateMin * 60L

	/** A showing one that `/active` no longer lists was acknowledged elsewhere; one just shown may not have reached core yet. */
	fun goneElsewhere(shown: Shown, active: Set<Pair<String, Long>>, activeIds: Set<String>, now: Long): Boolean {
		if (now - shown.at < 120) return false
		return (shown.id to shown.occurrence) !in active && shown.id !in activeIds
	}
}

/** Whether the phone is at home: a default route through the home network's gateway, not over the VPN. Pure for the tests. */
object Home {
	/** "192.168.178." of core's home address `http://192.168.178.22:8097` */
	fun prefix(homeAddress: String): String? =
		Regex("^https?://(\\d+\\.\\d+\\.\\d+)\\.\\d+").find(homeAddress)?.groupValues?.get(1)?.plus(".")

	fun at(prefix: String?, gateways: List<String>): Boolean = prefix != null && gateways.any { it.startsWith(prefix) }

	/** The trigger a change of [before] to [now] fires; nothing on the first look. */
	fun trigger(before: Boolean?, now: Boolean): String? = when {
		before == null || before == now -> null
		now -> "arrive_home"
		else -> "leave_home"
	}
}
