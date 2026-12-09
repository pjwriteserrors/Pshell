package dev.pshell.calendar

import android.provider.CalendarContract.Attendees
import android.provider.CalendarContract.Calendars
import android.provider.CalendarContract.Events
import dev.pshell.calendar.data.CalendarInfo
import dev.pshell.calendar.data.Event
import dev.pshell.calendar.data.Guest
import dev.pshell.calendar.sync.PhoneEvents
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.list
import dev.pshell.lib.core.num
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class PhoneEventsTest {
	private val berlin = ZoneId.of("Europe/Berlin")

	private val series = parseJson(
		"""{"href": "/dav.php/calendars/lu/default/meet.ics", "etag": "\"m1\"", "uid": "meet-1", "title": "Workshop",
		"start": "2026-12-08T14:00", "end": "2026-12-08T15:30", "allDay": false, "location": "Meyer GmbH", "notes": "Prototype",
		"reminder": 30, "cancelled": false, "rrule": "FREQ=WEEKLY;BYDAY=TU;UNTIL=20270131T230000Z",
		"exdates": ["2026-12-22T14:00", "2026-12-29T14:00"],
		"organizer": {"name": "Tom Meyer", "email": "tom@meyer.de"},
		"attendees": [{"name": "Meyer, Tom", "email": "tom@meyer.de", "status": "accepted"}, {"name": "Sara K", "email": "sara@x.de", "status": "tentative"},
			{"name": "", "email": "jb@x.de", "status": "needs-action"}],
		"overrides": [{"recurrence": "2026-12-15T14:00", "title": "Workshop (later)", "start": "2026-12-15T16:00", "end": "2026-12-15T17:00",
			"allDay": false, "location": "", "notes": "", "reminder": -1, "cancelled": false, "attendees": [], "organizer": null}]}""",
	)

	private fun at(text: String) = Instant.parse(text).toEpochMilli()

	@Test
	fun seriesToRows() {
		val mapped = PhoneEvents.fromCore(series, berlin, 7)!!
		val v = mapped.master.values
		assertEquals("/dav.php/calendars/lu/default/meet.ics", v[Events._SYNC_ID])
		assertEquals("\"m1\"", v[Events.SYNC_DATA1])
		assertEquals(7L, v[Events.CALENDAR_ID])
		assertEquals(at("2026-12-08T13:00:00Z"), v[Events.DTSTART])
		assertEquals("Europe/Berlin", v[Events.EVENT_TIMEZONE])
		// a series: RRULE as core has it, a DURATION instead of DTEND
		assertEquals("FREQ=WEEKLY;BYDAY=TU;UNTIL=20270131T230000Z", v[Events.RRULE])
		assertEquals("P5400S", v[Events.DURATION])
		assertNull(v[Events.DTEND])
		assertEquals("20261222T130000Z,20261229T130000Z", v[Events.EXDATE])
		assertEquals(0, v[Events.ALL_DAY])
		assertEquals(1, v[Events.HAS_ALARM])
		assertEquals("tom@meyer.de", v[Events.ORGANIZER])
		assertEquals(listOf(30), mapped.master.reminders)
		// guests with their answer; the organizer is one of them
		assertEquals(3, mapped.master.guests.size)
		assertEquals(Attendees.ATTENDEE_STATUS_ACCEPTED, mapped.master.guests[0][Attendees.ATTENDEE_STATUS])
		assertEquals(Attendees.RELATIONSHIP_ORGANIZER, mapped.master.guests[0][Attendees.ATTENDEE_RELATIONSHIP])
		assertEquals(Attendees.ATTENDEE_STATUS_TENTATIVE, mapped.master.guests[1][Attendees.ATTENDEE_STATUS])
		assertEquals(Attendees.ATTENDEE_STATUS_INVITED, mapped.master.guests[2][Attendees.ATTENDEE_STATUS])
		// the changed repetition
		val ex = mapped.exceptions.single().values
		assertEquals(mapped.href, ex[Events.ORIGINAL_SYNC_ID])
		assertEquals(at("2026-12-15T13:00:00Z"), ex[Events.ORIGINAL_INSTANCE_TIME])
		assertEquals(at("2026-12-15T15:00:00Z"), ex[Events.DTSTART])
		assertEquals(at("2026-12-15T16:00:00Z"), ex[Events.DTEND])
		assertNull(ex[Events._SYNC_ID])
		assertTrue(mapped.exceptions.single().reminders.isEmpty())
	}

	@Test
	fun allDayIsUtc() {
		val json = parseJson(
			"""{"href": "/c/x.ics", "etag": "e", "uid": "x", "title": "Weihnachten", "start": "2026-12-24", "end": "2026-12-27",
			"allDay": true, "rrule": "FREQ=YEARLY", "exdates": ["2027-12-24"], "reminder": -1, "overrides": []}""",
		)
		val v = PhoneEvents.fromCore(json, berlin, 1)!!.master.values
		assertEquals(at("2026-12-24T00:00:00Z"), v[Events.DTSTART])
		assertEquals("UTC", v[Events.EVENT_TIMEZONE])
		assertEquals(1, v[Events.ALL_DAY])
		assertEquals("P3D", v[Events.DURATION])
		assertEquals("20271224", v[Events.EXDATE])
		assertEquals(0, v[Events.HAS_ALARM])
		// a single all-day one keeps DTEND (exclusive), no RRULE
		val single = parseJson("""{"href": "/c/y.ics", "etag": "e", "title": "Frei", "start": "2026-12-31", "end": "2026-12-31", "allDay": true}""")
		val s = PhoneEvents.fromCore(single, berlin, 1)!!.master.values
		assertEquals(at("2027-01-01T00:00:00Z"), s[Events.DTEND])
		assertNull(s[Events.RRULE])
		assertNull(s[Events.DURATION])
		// and back: the same UTC days, whatever the phone's zone
		val back = PhoneEvents.toCore(v, emptyList(), ZoneId.of("America/Los_Angeles"))
		assertTrue(back["allDay"].bool)
		assertEquals("2026-12-24", back["start"].str)
		assertEquals("2026-12-27", back["end"].str)
		assertEquals("FREQ=YEARLY", back["rrule"].str)
		assertEquals(listOf("2027-12-24"), back["exdates"].list.map { it.str })
		assertEquals(-1.0, back["reminder"].num)
	}

	@Test
	fun rowsToCore() {
		val mapped = PhoneEvents.fromCore(series, berlin, 7)!!
		val back = PhoneEvents.toCore(mapped.master.values, listOf(30, 10), berlin)
		assertEquals("Workshop", back["title"].str)
		assertFalse(back["allDay"].bool)
		assertEquals("2026-12-08T14:00", back["start"].str)
		assertEquals("2026-12-08T15:30", back["end"].str)      // from DURATION
		assertEquals("FREQ=WEEKLY;BYDAY=TU;UNTIL=20270131T230000Z", back["rrule"].str)
		assertEquals(listOf("2026-12-22T14:00", "2026-12-29T14:00"), back["exdates"].list.map { it.str })
		assertEquals(10.0, back["reminder"].num)                // the earliest of the phone's
		assertEquals("Meyer GmbH", back["location"].str)
		assertEquals("Prototype", back["notes"].str)
		// a repetition deleted on the phone becomes one more EXDATE
		val left = PhoneEvents.toCore(mapped.master.values, emptyList(), berlin, listOf(at("2026-12-15T13:00:00Z")))
		assertEquals(listOf("2026-12-15T14:00", "2026-12-22T14:00", "2026-12-29T14:00"), left["exdates"].list.map { it.str })

		// what the Samsung calendar writes: DTEND, its own zone, EXDATE with a TZID, no title
		val samsung = mapOf<String, Any?>(
			Events.TITLE to "", Events.ALL_DAY to 0L, Events.DTSTART to at("2026-12-10T08:30:00Z"), Events.DTEND to null,
			Events.DURATION to "PT1H", Events.RRULE to "FREQ=DAILY;COUNT=5", Events.EXDATE to "Europe/Berlin;20261212T093000",
			Events.EVENT_TIMEZONE to "Europe/Berlin",
		)
		val sent = PhoneEvents.toCore(samsung, emptyList(), berlin)
		assertEquals("(No title)", sent["title"].str)
		assertEquals("2026-12-10T09:30", sent["start"].str)
		assertEquals("2026-12-10T10:30", sent["end"].str)
		assertEquals(listOf("2026-12-12T09:30"), sent["exdates"].list.map { it.str })
		assertEquals(-1.0, sent["reminder"].num)
		// no RRULE: "" (core drops one it had), no EXDATEs
		val once = PhoneEvents.toCore(samsung + (Events.RRULE to null), emptyList(), berlin)
		assertEquals("", once["rrule"].str)
		assertTrue(once["exdates"].list.isEmpty())
	}

	@Test
	fun durationsAndExdates() {
		assertEquals(3600L, PhoneEvents.parseDuration("P3600S")!!.seconds)
		assertEquals(5400L, PhoneEvents.parseDuration("PT1H30M")!!.seconds)
		assertEquals(86400L * 2, PhoneEvents.parseDuration("P2D")!!.seconds)
		assertEquals(86400L * 7, PhoneEvents.parseDuration("P1W")!!.seconds)
		assertNull(PhoneEvents.parseDuration("soon"))
		assertEquals(listOf(at("2026-12-22T13:00:00Z"), at("2026-12-29T13:00:00Z")), PhoneEvents.parseExdates("20261222T130000Z,20261229T130000Z", false, berlin))
		assertEquals(listOf(at("2027-12-24T00:00:00Z")), PhoneEvents.parseExdates("20271224", true, berlin))
		assertEquals(listOf(at("2026-12-22T13:00:00Z")), PhoneEvents.parseExdates("20261222T140000", false, berlin))
	}

	@Test
	fun calendarsAndDavx5() {
		val info = CalendarInfo("/dav.php/calendars/lu/default/", "Main", "#3fa66b", false)
		val row = PhoneEvents.calendar(info, "Baikal", "dev.pshell.calendar", berlin)
		assertEquals(0xFF3FA66B.toInt(), row[Calendars.CALENDAR_COLOR])
		assertEquals(Calendars.CAL_ACCESS_OWNER, row[Calendars.CALENDAR_ACCESS_LEVEL])
		assertEquals("/dav.php/calendars/lu/default/", row[Calendars._SYNC_ID])
		assertEquals(Calendars.CAL_ACCESS_READ, PhoneEvents.calendar(info.copy(readOnly = true), "Baikal", "t", berlin)[Calendars.CALENDAR_ACCESS_LEVEL])
		val davx5 = listOf("https://pi.local:8082/dav.php/calendars/lu/default/", "https://pi.local:8082/dav.php/calendars/lu/f%C3%BCr%20uns/")
		assertTrue(PhoneEvents.davx5Has("/dav.php/calendars/lu/default/", davx5))
		assertTrue(PhoneEvents.davx5Has("/dav.php/calendars/lu/f%C3%BCr%20uns/", davx5))
		assertFalse(PhoneEvents.davx5Has("/dav.php/calendars/lu/work/", davx5))
		assertFalse(PhoneEvents.davx5Has("/dav.php/calendars/lu/default/", emptyList()))
	}

	@Test
	fun guestsOfCoreEvents() {
		val events = Event.baikal(parseJson("""{"calendars": [], "events": [{"id": "a", "title": "W", "start": "2026-12-08T14:00", "end": "2026-12-08T15:00",
			"attendees": [{"name": "Meyer, Tom", "email": "tom@meyer.de", "status": "accepted"}, {"name": "", "email": "jb@x.de", "status": "declined"}],
			"organizer": {"name": "Tom", "email": "tom@meyer.de"}}]}"""))
		val event = events.single()
		assertEquals(listOf("TM", "J"), event.guests.map { it.initials })
		assertEquals("declined", event.guests[1].status)
		assertEquals("tom@meyer.de", event.organizer?.email)
		assertEquals("SK", Guest("Sara K", "").initials)
		assertTrue(Event.baikal(parseJson("""{"events": [{"id": "b", "title": "x", "start": "2026-12-08"}]}""")).single().guests.isEmpty())
	}
}
