package dev.pshell.calendar.sync

import android.provider.CalendarContract.Attendees
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import dev.pshell.calendar.data.CalendarInfo
import dev.pshell.calendar.data.Guest
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * core's events ↔ the rows of Android's calendar storage, as plain maps
 * (column → value; [Sync] makes ContentValues of them), so the mapping runs
 * on the JVM. Times from core are wall clock in core's zone (`zone` of
 * `GET /api/calendar/objects`); all-day ones are UTC midnights on the phone,
 * as CalendarContract wants.
 */
object PhoneEvents {
	/** one row of Events with its reminders (minutes) and guests */
	data class Row(val values: Map<String, Any?>, val reminders: List<Int> = emptyList(), val guests: List<Map<String, Any?>> = emptyList())

	/** a series (or single event) and its changed repetitions */
	data class Mapped(val href: String, val etag: String, val master: Row, val exceptions: List<Row>)

	private val utcStamp = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC)
	private val day = DateTimeFormatter.ofPattern("yyyyMMdd")

	// ── core → phone ───────────────────────────────────────────────────────
	/** "2026-12-08" or "2026-12-08T14:00" in [zone] → epoch millis (all day: UTC midnight) */
	fun millis(wall: String, allDay: Boolean, zone: ZoneId): Long? {
		val text = wall.trim()
		return runCatching {
			if (allDay || text.length == 10) LocalDate.parse(text.take(10)).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
			else LocalDateTime.parse(text.take(16)).atZone(zone).toInstant().toEpochMilli()
		}.getOrNull()
	}

	/** RFC 2445 duration as the calendar storage keeps it */
	fun duration(start: Long, end: Long, allDay: Boolean): String {
		val length = (end - start).coerceAtLeast(0)
		return if (allDay) "P${(length / 86_400_000L).coerceAtLeast(1)}D" else "P${length / 1000}S"
	}

	fun statusOf(status: String): Int = when (status) {
		"accepted" -> Attendees.ATTENDEE_STATUS_ACCEPTED
		"declined" -> Attendees.ATTENDEE_STATUS_DECLINED
		"tentative" -> Attendees.ATTENDEE_STATUS_TENTATIVE
		"needs-action" -> Attendees.ATTENDEE_STATUS_INVITED
		else -> Attendees.ATTENDEE_STATUS_NONE
	}

	fun guests(json: JsonElement?): List<Map<String, Any?>> {
		val organizer = Guest.of(json["organizer"])
		val out = Guest.list(json["attendees"]).map { guest ->
			mapOf(
				Attendees.ATTENDEE_NAME to guest.name, Attendees.ATTENDEE_EMAIL to guest.email,
				Attendees.ATTENDEE_STATUS to statusOf(guest.status), Attendees.ATTENDEE_TYPE to Attendees.TYPE_REQUIRED,
				Attendees.ATTENDEE_RELATIONSHIP to
					if (organizer != null && organizer.email.isNotEmpty() && organizer.email.equals(guest.email, true)) Attendees.RELATIONSHIP_ORGANIZER else Attendees.RELATIONSHIP_ATTENDEE,
			)
		}
		return out
	}

	private fun common(json: JsonElement?, zone: ZoneId, calendarId: Long): MutableMap<String, Any?>? {
		val allDay = json["allDay"].bool
		val start = millis(json["start"].str, allDay, zone) ?: return null
		val end = (millis(json["end"].str, allDay, zone) ?: start).let { if (allDay && it <= start) start + 86_400_000L else it.coerceAtLeast(start) }
		val reminder = json["reminder"].num?.toInt() ?: -1
		return mutableMapOf(
			Events.CALENDAR_ID to calendarId,
			Events.TITLE to json["title"].str,
			Events.EVENT_LOCATION to json["location"].str,
			Events.DESCRIPTION to json["notes"].str,
			Events.ALL_DAY to if (allDay) 1 else 0,
			Events.DTSTART to start,
			Events.DTEND to end,
			Events.DURATION to null,
			Events.EVENT_TIMEZONE to if (allDay) "UTC" else zone.id,
			Events.EVENT_END_TIMEZONE to if (allDay) "UTC" else zone.id,
			Events.STATUS to if (json["cancelled"].bool) Events.STATUS_CANCELED else Events.STATUS_CONFIRMED,
			Events.HAS_ALARM to if (reminder >= 0) 1 else 0,
			Events.HAS_ATTENDEE_DATA to 1,
			Events.ORGANIZER to Guest.of(json["organizer"])?.email?.takeIf { it.isNotEmpty() },
			Events.DIRTY to 0,
		)
	}

	/** One object of `GET /api/calendar/objects` → its rows; null when it has no start. */
	fun fromCore(json: JsonElement?, zone: ZoneId, calendarId: Long): Mapped? {
		val href = json["href"].str.ifEmpty { return null }
		val values = common(json, zone, calendarId) ?: return null
		val allDay = json["allDay"].bool
		val rule = json["rrule"].str
		values[Events._SYNC_ID] = href
		values[Events.SYNC_DATA1] = json["etag"].str
		values[Events.UID_2445] = json["uid"].str
		values[Events.RRULE] = rule.ifEmpty { null }
		val excluded = json["exdates"].list.mapNotNull { millis(it.str, allDay, zone) }
		values[Events.EXDATE] = excluded.takeIf { rule.isNotEmpty() && it.isNotEmpty() }?.joinToString(",") { exdate(it, allDay) }
		if (rule.isNotEmpty()) {
			values[Events.DURATION] = duration(values[Events.DTSTART] as Long, values[Events.DTEND] as Long, allDay)
			values[Events.DTEND] = null
			values[Events.EVENT_END_TIMEZONE] = null
		}
		val reminder = json["reminder"].num?.toInt() ?: -1
		val master = Row(values, if (reminder >= 0) listOf(reminder) else emptyList(), guests(json))
		val exceptions = if (rule.isEmpty()) emptyList() else json["overrides"].list.mapNotNull { o ->
			val own = common(o, zone, calendarId) ?: return@mapNotNull null
			val original = millis(o["recurrence"].str, allDay, zone) ?: return@mapNotNull null
			own[Events.ORIGINAL_SYNC_ID] = href
			own[Events.ORIGINAL_INSTANCE_TIME] = original
			own[Events.ORIGINAL_ALL_DAY] = if (allDay) 1 else 0
			own[Events.UID_2445] = json["uid"].str
			val minutes = o["reminder"].num?.toInt() ?: -1
			Row(own, if (minutes >= 0) listOf(minutes) else emptyList(), guests(o))
		}
		return Mapped(href, json["etag"].str, master, exceptions)
	}

	fun exdate(at: Long, allDay: Boolean): String =
		if (allDay) day.format(Instant.ofEpochMilli(at).atZone(ZoneOffset.UTC)) else utcStamp.format(Instant.ofEpochMilli(at))

	/** a Baikal calendar as a row of Calendars */
	fun calendar(info: CalendarInfo, account: String, type: String, zone: ZoneId): Map<String, Any?> = mapOf(
		Calendars.ACCOUNT_NAME to account,
		Calendars.ACCOUNT_TYPE to type,
		Calendars._SYNC_ID to info.href,
		Calendars.NAME to info.href,
		Calendars.CALENDAR_DISPLAY_NAME to info.name,
		Calendars.CALENDAR_COLOR to color(info.color),
		Calendars.CALENDAR_ACCESS_LEVEL to if (info.readOnly) Calendars.CAL_ACCESS_READ else Calendars.CAL_ACCESS_OWNER,
		Calendars.OWNER_ACCOUNT to account,
		Calendars.VISIBLE to 1,
		Calendars.SYNC_EVENTS to 1,
		Calendars.CALENDAR_TIME_ZONE to zone.id,
		Calendars.ALLOWED_REMINDERS to "${android.provider.CalendarContract.Reminders.METHOD_DEFAULT},${android.provider.CalendarContract.Reminders.METHOD_ALERT}",
		Calendars.ALLOWED_AVAILABILITY to "${Events.AVAILABILITY_BUSY},${Events.AVAILABILITY_FREE}",
		Calendars.ALLOWED_ATTENDEE_TYPES to "${Attendees.TYPE_NONE},${Attendees.TYPE_OPTIONAL},${Attendees.TYPE_REQUIRED}",
	)

	/** "#3fa66b" → opaque ARGB; the primary blue when there is none */
	fun color(text: String): Int {
		val hex = text.trim().removePrefix("#").take(6)
		return if (hex.length == 6) hex.toLongOrNull(16)?.let { (0xFF000000 or it).toInt() } ?: DEFAULT else DEFAULT
	}

	private const val DEFAULT = 0xFF4F7BE0.toInt()

	// ── phone → core ───────────────────────────────────────────────────────
	/** "P3600S", "PT1H30M", "P1D", "P2W" → length; null for anything else */
	fun parseDuration(text: String?): Duration? {
		val m = Regex("^([+-])?P(?:(\\d+)W)?(?:(\\d+)D)?T?(?:(\\d+)H)?(?:(\\d+)M)?(?:(\\d+)S)?$").find(text?.trim().orEmpty()) ?: return null
		val (sign, w, d, h, mi, s) = m.destructured
		val length = Duration.ofDays((w.toLongOrNull() ?: 0) * 7 + (d.toLongOrNull() ?: 0))
			.plusHours(h.toLongOrNull() ?: 0).plusMinutes(mi.toLongOrNull() ?: 0).plusSeconds(s.toLongOrNull() ?: 0)
		return if (sign == "-") length.negated() else length
	}

	/** epoch millis → what core's editor takes, in [zone] (all day: the UTC day) */
	fun wall(at: Long, allDay: Boolean, zone: ZoneId): String {
		val instant = Instant.ofEpochMilli(at)
		if (allDay) return instant.atZone(ZoneOffset.UTC).toLocalDate().toString()
		val time = instant.atZone(zone).toLocalDateTime()
		return time.toLocalDate().toString() + "T" + "%02d:%02d".format(time.hour, time.minute)
	}

	/** EXDATE as the calendar storage keeps it ("TZID;a,b", UTC "…Z", floating or days) → epoch millis */
	fun parseExdates(text: String?, allDay: Boolean, zone: ZoneId): List<Long> {
		if (text.isNullOrBlank()) return emptyList()
		val out = ArrayList<Long>()
		for (line in text.split('\n')) {
			var values = line.trim()
			var source = if (allDay) ZoneOffset.UTC else zone
			if (';' in values) {
				val tz = values.substringBefore(';')
				values = values.substringAfter(';')
				source = runCatching { ZoneId.of(tz) }.getOrDefault(source)
			}
			for (value in values.split(',').map { it.trim() }.filter { it.isNotEmpty() }) {
				val at = runCatching {
					when {
						value.length == 8 -> LocalDate.parse(value, day).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
						value.endsWith("Z") -> Instant.from(utcStamp.parse(value)).toEpochMilli()
						else -> LocalDateTime.parse(value.take(15), DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss")).atZone(source).toInstant().toEpochMilli()
					}
				}.getOrNull() ?: continue
				out += at
			}
		}
		return out
	}

	/**
	 * A row of Events (and its reminders) → the fields of `POST /api/calendar/event`
	 * (without calendar/href/etag); the RRULE goes through as it is, the EXDATEs
	 * as wall times, plus [exclude] (repetitions deleted on the phone).
	 */
	fun toCore(values: Map<String, Any?>, reminders: List<Int>, zone: ZoneId, exclude: List<Long> = emptyList()): Map<String, JsonElement> {
		val allDay = (values[Events.ALL_DAY] as? Number)?.toInt() == 1
		val start = (values[Events.DTSTART] as? Number)?.toLong() ?: 0L
		val end = (values[Events.DTEND] as? Number)?.toLong()
			?: parseDuration(values[Events.DURATION] as? String)?.let { start + it.toMillis() }
			?: (start + if (allDay) 86_400_000L else 3_600_000L)
		val rule = (values[Events.RRULE] as? String).orEmpty().trim()
		val excluded = (parseExdates(values[Events.EXDATE] as? String, allDay, zone) + exclude).distinct().sorted()
		return mapOf(
			"title" to JsonPrimitive((values[Events.TITLE] as? String).orEmpty().trim().ifEmpty { "(No title)" }),
			"allDay" to JsonPrimitive(allDay),
			"start" to JsonPrimitive(wall(start, allDay, zone)),
			"end" to JsonPrimitive(wall(if (allDay && end <= start) start + 86_400_000L else end.coerceAtLeast(start), allDay, zone)),
			"location" to JsonPrimitive((values[Events.EVENT_LOCATION] as? String).orEmpty()),
			"notes" to JsonPrimitive((values[Events.DESCRIPTION] as? String).orEmpty()),
			"rrule" to JsonPrimitive(rule),
			"exdates" to JsonArray(if (rule.isEmpty()) emptyList() else excluded.map { JsonPrimitive(wall(it, allDay, zone)) }),
			"reminder" to JsonPrimitive(reminders.filter { it >= 0 }.minOrNull() ?: -1),
		)
	}

	// ── DAVx5 ──────────────────────────────────────────────────────────────
	/** DAVx5's account type and the collection URL it keeps in Calendars.NAME */
	const val DAVX5 = "bitfire.at.davdroid"

	/** whether one of DAVx5's calendars ([urls], each its collection URL) is the calendar at [href] */
	fun davx5Has(href: String, urls: List<String>): Boolean {
		val wanted = java.net.URLDecoder.decode(href, "UTF-8").trimEnd('/')
		if (wanted.isEmpty()) return false
		return urls.any { url ->
			val path = runCatching { java.net.URI(url.trim()).path }.getOrNull() ?: url
			java.net.URLDecoder.decode(path, "UTF-8").trimEnd('/').let { it.isNotEmpty() && (it == wanted || it.endsWith(wanted)) }
		}
	}
}
