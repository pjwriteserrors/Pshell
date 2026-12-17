package dev.pshell.calendar.data

import dev.pshell.lib.ui.Lang
import dev.pshell.lib.ui.trn
import dev.pshell.lib.ui.tr
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.isNull
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** Which colour role an entry of the calendar has (mockup: `--c-main` … `--c-remind`). */
enum class Tone { Main, Work, Birthday, Parcel, Remind, Expense, Other }

/** Where an entry comes from. */
enum class Source { Baikal, Microsoft, Birthday, Parcel, Reminder, Expense }

/** A calendar of the member's Baikal account (`GET /api/calendar/calendars`). */
data class CalendarInfo(val href: String, val name: String, val color: String, val readOnly: Boolean) {
	companion object {
		/** the member's main calendar: Baikal's `default`, else the first one of their own */
		fun main(list: List<CalendarInfo>): CalendarInfo? =
			list.firstOrNull { !it.readOnly && it.href.trimEnd('/').endsWith("/default") } ?: list.firstOrNull { !it.readOnly }

		fun list(json: JsonElement?): List<CalendarInfo> = json["calendars"].list.map {
			CalendarInfo(it["href"].str, it["name"].str.ifEmpty { tr("Calendar") }, it["color"].str, it["access"].str == "read")
		}
	}
}

/** A guest of an event (`attendees` of core's events); [status] iCalendar's PARTSTAT in lower case. */
data class Guest(val name: String, val email: String, val status: String = "needs-action") {
	/** "Meyer, Tom" → TM, "Sara K" → SK, "jb@x.de" → J */
	val initials: String
		get() {
			val text = name.ifBlank { email.substringBefore('@') }.trim()
			val words = if (',' in text) text.split(',').map { it.trim() }.reversed() else text.split(Regex("[\\s._-]+"))
			return words.filter { it.isNotEmpty() }.take(2).joinToString("") { it.first().uppercase() }.ifEmpty { "?" }
		}

	val label: String get() = name.ifBlank { email }

	companion object {
		fun of(json: JsonElement?): Guest? {
			if (json.isNull) return null
			val guest = Guest(json["name"].str, json["email"].str, json["status"].str.ifEmpty { "needs-action" })
			return guest.takeIf { it.name.isNotBlank() || it.email.isNotBlank() }
		}

		fun list(json: JsonElement?): List<Guest> = json.list.mapNotNull(::of)
	}
}

/**
 * One entry of the calendar, whatever its source. Times are local wall
 * clock; an all-day entry runs from [start]'s day to the day before [end]
 * (exclusive, like iCalendar).
 */
data class Event(
	val id: String,
	val source: Source,
	val title: String,
	val start: LocalDateTime,
	val end: LocalDateTime,
	val allDay: Boolean,
	val tone: Tone = Tone.Main,
	val location: String = "",
	val notes: String = "",
	/** minutes before the start, -1 none */
	val reminder: Int = -1,
	val calendar: String = "",
	val calendarName: String = "",
	/** the calendar's own colour (`#rrggbb`), for [Tone.Other] */
	val color: String = "",
	val href: String = "",
	val etag: String = "",
	val readOnly: Boolean = false,
	val recurring: Boolean = false,
	/** a meeting link (Teams, Zoom, …) */
	val join: String = "",
	/** the event's own page (Outlook web) */
	val link: String = "",
	/** a contact's uid (birthdays) or a watch id (parcels) */
	val ref: String = "",
	val guests: List<Guest> = emptyList(),
	val organizer: Guest? = null,
) {
	/** the first and the last day it covers */
	val firstDay: LocalDate get() = start.toLocalDate()
	val lastDay: LocalDate
		get() {
			val endDay = end.toLocalDate()
			return when {
				allDay -> if (endDay.isAfter(firstDay)) endDay.minusDays(1) else firstDay
				end.toLocalTime() == LocalTime.MIDNIGHT && endDay.isAfter(firstDay) -> endDay.minusDays(1)
				else -> if (endDay.isBefore(firstDay)) firstDay else endDay
			}
		}

	fun covers(day: LocalDate) = !day.isBefore(firstDay) && !day.isAfter(lastDay)

	val days: Long get() = java.time.temporal.ChronoUnit.DAYS.between(firstDay, lastDay) + 1

	/** drawn as a filled bar (all day or several days), else as a line with a dot */
	val solid: Boolean get() = allDay || days > 1

	companion object {
		/** `GET /api/calendar/events`: Baikal's events, [main] is the calendar shown in the primary colour */
		fun baikal(json: JsonElement?, main: String? = null): List<Event> {
			val first = main ?: CalendarInfo.main(CalendarInfo.list(json))?.href
			return json["events"].list.mapNotNull { e ->
				if (e["cancelled"].bool) return@mapNotNull null
				val allDay = e["allDay"].bool
				val start = Times.parse(e["start"].str) ?: return@mapNotNull null
				val end = Times.parse(e["end"].str) ?: if (allDay) start.plusDays(1) else start
				val calendar = e["calendar"].str
				val text = listOf(e["location"].str, e["notes"].str).joinToString(" ")
				Event(
					id = e["id"].str.ifEmpty { "${e["uid"].str}:${e["start"].str}" },
					source = Source.Baikal,
					title = e["title"].str.ifEmpty { "(No title)" },
					start = start, end = end, allDay = allDay,
					tone = if (calendar == first || first == null) Tone.Main else Tone.Other,
					location = e["location"].str, notes = e["notes"].str,
					reminder = e["reminder"].num?.toInt() ?: -1,
					calendar = calendar, calendarName = e["calendarName"].str, color = e["color"].str,
					href = e["href"].str, etag = e["etag"].str, readOnly = e["readOnly"].bool, recurring = e["recurring"].bool,
					join = Meetings.linkOf(text),
					guests = Guest.list(e["attendees"]), organizer = Guest.of(e["organizer"]),
				)
			}
		}

		/** The PC's `calendar` topic: the next days of the Microsoft 365 calendar. */
		fun microsoft(json: JsonElement?): List<Event> = json["events"].list.mapNotNull { e ->
			val allDay = e["allDay"].bool
			val start = Times.parse(e["start"].str) ?: return@mapNotNull null
			val end = Times.parse(e["end"].str) ?: start
			val join = e["join"].str.ifEmpty { Meetings.linkOf(e["location"].str) }
			Event(
				id = "ms:" + e["id"].str + ":" + e["start"].str,
				source = Source.Microsoft,
				title = e["subject"].str.ifEmpty { "(No title)" },
				start = if (allDay) start.toLocalDate().atStartOfDay() else start,
				end = if (allDay) end.toLocalDate().let { if (it.isAfter(start.toLocalDate())) it else start.toLocalDate().plusDays(1) }.atStartOfDay() else end,
				allDay = allDay, tone = Tone.Work, location = e["location"].str,
				calendarName = "Microsoft 365", readOnly = true, join = join, link = e["link"].str,
			)
		}
	}
}

/** Wall clock times as core and the PC write them. */
object Times {
	/** "2026-12-08", "2026-12-08T14:00", "…:00+01:00" or "…Z" → local wall clock; null for anything else */
	fun parse(text: String, zone: ZoneId = ZoneId.systemDefault()): LocalDateTime? {
		val value = text.trim()
		if (value.isEmpty()) return null
		runCatching { return OffsetDateTime.parse(value).atZoneSameInstant(zone).toLocalDateTime() }
		runCatching { return ZonedDateTime.parse(value).withZoneSameInstant(zone).toLocalDateTime() }
		runCatching { return LocalDateTime.parse(value.take(19)) }
		runCatching { return LocalDateTime.parse(value.take(16)) }
		runCatching { return LocalDate.parse(value.take(10)).atStartOfDay() }
		return null
	}

	fun ofEpoch(seconds: Double, zone: ZoneId = ZoneId.systemDefault()): LocalDateTime =
		LocalDateTime.ofInstant(Instant.ofEpochMilli((seconds * 1000).toLong()), zone)

	fun epoch(time: LocalDateTime, zone: ZoneId = ZoneId.systemDefault()): Long = time.atZone(zone).toEpochSecond()

	/** what core's editor takes: "2026-12-08" all day, else "2026-12-08T14:00" */
	fun wall(time: LocalDateTime, allDay: Boolean): String =
		if (allDay) time.toLocalDate().toString() else time.toLocalDate().toString() + "T" + "%02d:%02d".format(time.hour, time.minute)
}

/** Meeting links, the same pattern as the shell's Meetings.qml. */
object Meetings {
	private val pattern = Regex(
		"https?://(?:[\\w-]+\\.)*(?:teams\\.microsoft\\.com/(?:l/meetup-join|meet)|teams\\.live\\.com/meet|zoom\\.us/(?:j|my|w|s)|meet\\.google\\.com|meet\\.jit\\.si|8x8\\.vc|jitsi\\.[\\w.-]+|webex\\.com/(?:meet|join|[\\w.-]+/j\\.php)|whereby\\.com)/[^\\s<>\"'\\\\)\\]]+",
		RegexOption.IGNORE_CASE,
	)

	fun linkOf(text: String): String = pattern.find(text)?.value?.trimEnd('.', ',', ';', ':').orEmpty()

	fun kindOf(url: String): String = when {
		Regex("teams\\.(microsoft|live)\\.com", RegexOption.IGNORE_CASE).containsMatchIn(url) -> "Teams"
		url.contains("meet.google.com", true) -> "Meet"
		url.contains("zoom.us", true) -> "Zoom"
		url.contains("webex.com", true) -> "Webex"
		url.contains("whereby.com", true) -> "Whereby"
		else -> "Jitsi"
	}
}

/** `GET /api/reminders` */
data class Reminder(
	val id: String, val title: String, val note: String, val at: Double?, val allDay: Boolean, val next: Double?,
	val trigger: String, val level: String, val state: String, val url: String, val repeating: Boolean,
	val source: String = "",
	val owner: String = "", val members: List<String> = emptyList(),
) {
	val open get() = state == "open"

	companion object {
		fun of(it: JsonElement?) = Reminder(
			it["id"].str, it["title"].str, it["note"].str, it["at"].num, it["all_day"].bool, it["next"].num,
			it["trigger"].str.ifEmpty { "time" }, it["level"].str, it["state"].str, it["url"].str, !it["repeat"].isNull,
			it["source"].str,
			it["owner"].str, it["members"].list.map { m -> m.str }.filter { m -> m.isNotEmpty() },
		)

		fun list(json: JsonElement?): List<Reminder> = json["reminders"].list.map(::of)

		/** `GET /api/reminders/active`: the ids that fired and wait for an ack */
		fun active(json: JsonElement?): Set<String> = json["active"].list.map { it["reminder"]["id"].str }.toSet()

		fun triggerText(trigger: String) = when (trigger) {
			"unlock" -> tr("At the PC")
			"leave_home" -> tr("When leaving")
			"arrive_home" -> tr("When home")
			"washer_done" -> tr("Washer done")
			"qtrack_stop" -> tr("After tracking")
			"game_end" -> tr("After the game")
			else -> ""
		}
	}
}

data class ParcelEvent(val at: String, val text: String, val place: String)

/** Who a gift idea is for: a contact of the address book or a name with a birthday. */
data class Person(val contact: String, val name: String, val birthday: String, val missing: Boolean) {
	companion object {
		fun of(json: JsonElement?): Person? {
			if (json.isNull || json !is JsonObject) return null
			val name = json["name"].str
			if (name.isEmpty() && json["contact"].str.isEmpty()) return null
			return Person(json["contact"].str, name, json["birthday"].str, json["missing"].bool)
		}
	}
}

/** `GET /api/watches`: a parcel, a price, a part of a page or a gift idea. */
data class Watch(
	val id: String,
	/** parcel, product, element */
	val kind: String,
	val title: String,
	val note: String,
	val url: String,
	val paused: Boolean,
	val status: String,
	val error: String,
	val checked: Double?,
	// product
	val price: Double? = null,
	val currency: String = "",
	val target: Double? = null,
	val prices: List<Double> = emptyList(),
	val person: Person? = null,
	// element
	val value: String = "",
	// parcel
	val number: String = "",
	val carrier: String = "",
	val carrierName: String = "",
	val label: String = "",
	val state: String = "",
	val stage: Int? = null,
	val text: String = "",
	val events: List<ParcelEvent> = emptyList(),
	val expected: String = "",
	val delivered: Double? = null,
	val created: Double? = null,
) {
	val parcel get() = kind == "parcel"
	val gift get() = kind == "product" && person != null
	val priceWatch get() = kind == "product" && person == null
	val page get() = kind == "element"

	/** delivered, or marked picked up (paused) */
	val done get() = parcel && (state == "delivered" || paused)

	val name: String
		get() = when {
			parcel -> label.ifBlank { title }.ifBlank { "$carrierName ${number.takeLast(6)}" }
			else -> title.ifBlank { url.removePrefix("https://").removePrefix("http://").substringBefore('/') }
		}

	/** the day it is expected, when the carrier says one */
	val expectedDay: LocalDate? get() = Times.parse(expected)?.toLocalDate()

	/** the price before the last change, for "−30 €" */
	val change: Double?
		get() {
			val now = price ?: return null
			val before = prices.dropLast(1).lastOrNull { it != now } ?: return null
			return now - before
		}

	companion object {
		fun of(w: JsonElement?): Watch = Watch(
			id = w["id"].str, kind = w["kind"].str, title = w["title"].str, note = w["note"].str, url = w["url"].str,
			paused = w["paused"].bool, status = w["status"].str, error = w["error"].str, checked = w["checked"].num,
			price = w["price"].num, currency = w["currency"].str, target = w["target"].num,
			prices = w["prices"].list.mapNotNull { it["price"].num }, person = Person.of(w["for"]),
			value = (w["value"] as? JsonPrimitive)?.takeUnless { w["value"].isNull }?.content.orEmpty(),
			number = w["number"].str, carrier = w["carrier"].str, carrierName = w["carrier_name"].str.ifEmpty { Parcels.carrierName(w["carrier"].str) },
			label = w["label"].str, state = w["state"].str, stage = w["stage"].num?.toInt(), text = w["text"].str,
			events = w["events"].list.map { ParcelEvent(it["at"].str, it["text"].str, it["place"].str) },
			expected = w["expected"].str, delivered = w["delivered"].num, created = w["created"].num,
		)

		fun list(json: JsonElement?): List<Watch> = json["watches"].list.map(::of)
	}
}

/** `GET /api/contacts`; [phoneTypes] beside [phones] ("mobile", "home", "work", … or ""). */
data class Contact(
	val uid: String, val name: String, val birthday: String, val phones: List<String>, val emails: List<String>, val org: String,
	val given: String = "", val family: String = "", val phoneTypes: List<String> = emptyList(), val address: String = "", val note: String = "",
	val giftCount: Int = 0, val etag: String = "",
) {
	fun phoneType(index: Int) = phoneTypes.getOrNull(index).orEmpty()

	companion object {
		fun of(it: JsonElement?) = Contact(
			it["uid"].str, it["name"].str, it["birthday"].str, it["phones"].list.map { p -> p.str }, it["emails"].list.map { m -> m.str }, it["org"].str,
			given = it["given"].str, family = it["family"].str, phoneTypes = it["phone_types"].list.map { t -> t.str },
			address = it["address"].str, note = it["note"].str, giftCount = it["gift_count"].num?.toInt() ?: 0, etag = it["etag"].str,
		)

		fun list(json: JsonElement?): List<Contact> = json["contacts"].list.map(::of).filter { it.name.isNotBlank() }.sortedBy { it.name.lowercase() }
	}
}

/** `POST /api/reminders/parse` */
data class Parsed(
	val title: String, val at: Double?, val allDay: Boolean, val repeat: JsonElement?, val trigger: String, val level: String, val asked: Boolean,
	val members: List<String> = emptyList(),
) {
	companion object {
		fun of(json: JsonElement?) = Parsed(json["title"].str, json["at"].num, json["all_day"].bool, json["repeat"].takeUnless { it.isNull }, json["trigger"].str,
			json["level"].str, json["asked"].bool, json["members"].list.map { it.str }.filter { it.isNotEmpty() })
	}

	/** `@name` in the line: shared with those members */
	fun putMembers(into: MutableMap<String, JsonElement>) {
		if (members.isNotEmpty()) into["members"] = JsonArray(members.map { JsonPrimitive(it) })
	}

	/** what the quick-add makes a reminder of, not an event */
	val reminder get() = asked || trigger.isNotEmpty() && trigger != "time"
}

/** A reminder's levels (docs/reminders.md): name and glyph, as the shell shows them */
object Levels {
	val all = listOf("quiet", "normal", "important", "fullscreen")

	fun name(level: String) = when (level) {
		"quiet" -> tr("Quiet")
		"important" -> tr("Important")
		"fullscreen" -> tr("Fullscreen")
		else -> tr("Normal")
	}

	fun glyph(level: String) = when (level) {
		"quiet" -> "bell_off_outline"
		"important" -> "bell_ring_outline"
		"fullscreen" -> "fullscreen"
		else -> "bell_outline"
	}
}

internal val JsonElement?.int: Int get() = long.toInt()
