package dev.pshell.calendar

import dev.pshell.calendar.data.CalendarInfo
import dev.pshell.calendar.data.Contact
import dev.pshell.calendar.data.Event
import dev.pshell.calendar.data.Geo
import dev.pshell.calendar.data.Meetings
import dev.pshell.calendar.data.Parsed
import dev.pshell.calendar.data.Place
import dev.pshell.calendar.data.Radar
import dev.pshell.calendar.data.Reminder
import dev.pshell.calendar.data.Source
import dev.pshell.calendar.data.Text
import dev.pshell.calendar.data.Times
import dev.pshell.calendar.data.Tone
import dev.pshell.calendar.data.Watch
import dev.pshell.calendar.data.Weather
import dev.pshell.lib.core.parseJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** core's, the PC's and the weather services' answers as the app reads them. */
class ParseTest {
	@Test
	fun baikalEvents() {
		val json = parseJson(
			"""{"user":"lu","calendars":[{"href":"/dav.php/calendars/lu/shared/","name":"Shared","color":"#ff0000","access":"read"},
			{"href":"/dav.php/calendars/lu/default/","name":"Main","color":"","access":"own"}],
			"events":[
			{"uid":"a","recurrence":"","title":"Workshop Kunde Meyer","start":"2026-12-08T14:00","end":"2026-12-08T15:30","allDay":false,
			 "location":"Hafenstraße 12, Bremen","notes":"Bring the prototype","reminder":30,"cancelled":false,"recurring":false,
			 "href":"/dav.php/calendars/lu/default/a.ics","etag":"\"1\"","calendar":"/dav.php/calendars/lu/default/","calendarName":"Main","color":"","readOnly":false,"id":"a:2026-12-08T14:00"},
			{"uid":"b","title":"Hamburg trip","start":"2026-12-12","end":"2026-12-14","allDay":true,"location":"","notes":"https://teams.microsoft.com/l/meetup-join/19%3a123 bring","reminder":-1,
			 "cancelled":false,"recurring":true,"href":"/x/b.ics","etag":"","calendar":"/dav.php/calendars/lu/shared/","calendarName":"Shared","color":"#ff0000","readOnly":true,"id":"b:1"},
			{"uid":"c","title":"Gone","start":"2026-12-09T10:00","end":"2026-12-09T11:00","allDay":false,"cancelled":true,"id":"c"}
			]}""",
		)
		val events = Event.baikal(json)
		assertEquals(2, events.size)
		val workshop = events[0]
		assertEquals(LocalDateTime.of(2026, 12, 8, 14, 0), workshop.start)
		assertEquals(Tone.Main, workshop.tone)
		assertEquals(30, workshop.reminder)
		assertEquals("\"1\"", workshop.etag)
		assertFalse(workshop.solid)
		val trip = events[1]
		assertEquals(Tone.Other, trip.tone)
		assertTrue(trip.readOnly)
		assertEquals(LocalDate.of(2026, 12, 13), trip.lastDay)
		assertEquals(2L, trip.days)
		assertTrue(trip.join.startsWith("https://teams.microsoft.com/l/meetup-join/"))
		assertEquals("Teams", Meetings.kindOf(trip.join))
		assertEquals(2, CalendarInfo.list(json).size)
	}

	@Test
	fun microsoftFromThePc() {
		val json = parseJson(
			"""{"microsoft":true,"signedIn":true,"events":[
			{"id":"AAMk","day":"2026-12-08","subject":"Standup","start":"2026-12-08T10:00:00+01:00","end":"2026-12-08T10:30:00+01:00","allDay":false,
			 "location":"Microsoft Teams Meeting","join":"https://teams.microsoft.com/l/meetup-join/abc","link":"https://outlook.office.com/x","running":false},
			{"id":"AAMl","subject":"Holiday","start":"2026-12-24T00:00:00+01:00","end":"2026-12-25T00:00:00+01:00","allDay":true}]}""",
		)
		val events = Event.microsoft(json)
		assertEquals(Source.Microsoft, events[0].source)
		assertEquals(Tone.Work, events[0].tone)
		assertEquals(LocalDateTime.of(2026, 12, 8, 10, 0), Times.parse("2026-12-08T10:00:00+01:00", ZoneId.of("Europe/Berlin")))
		assertEquals("https://teams.microsoft.com/l/meetup-join/abc", events[0].join)
		assertTrue(events[1].allDay)
		assertEquals(LocalDate.of(2026, 12, 24), events[1].lastDay)
	}

	@Test
	fun watches() {
		val json = parseJson(
			"""{"watches":[
			{"id":"wa_1","kind":"parcel","title":"","label":"Keyboard switches","number":"00340434161094042557","carrier":"dhl","carrier_name":"DHL",
			 "state":"out","stage":4,"text":"In Zustellung","events":[{"at":"2026-12-08T07:10:00+01:00","text":"Out for delivery","place":"Bremen"}],
			 "expected":"2026-12-08","delivered":null,"done":false,"paused":false,"status":"ok","url":"https://www.dhl.de/x"},
			{"id":"wa_2","kind":"product","title":"Sony WH-1000XM6","url":"https://shop.example/sony","price":289,"currency":"EUR","target":279,
			 "prices":[{"at":1,"price":319},{"at":2,"price":319},{"at":3,"price":289}],"for":null,"paused":false,"status":"ok"},
			{"id":"wa_3","kind":"product","title":"Book","url":"https://shop.example/book","price":20,"for":{"contact":"u1","name":"Anna","birthday":"12-08"}},
			{"id":"wa_4","kind":"element","title":"Tickets","url":"https://example.org","value":"Sold out","status":"ok"},
			{"id":"wa_5","kind":"parcel","label":"Jacket","number":"H1003450981234567890","carrier":"hermes","state":"pickup","stage":4,"paused":true}
			],"keys":{"track17":false}}""",
		)
		val list = Watch.list(json)
		val parcel = list[0]
		assertTrue(parcel.parcel)
		assertEquals("Keyboard switches", parcel.name)
		assertEquals(LocalDate.of(2026, 12, 8), parcel.expectedDay)
		assertEquals("Bremen", parcel.events.first().place)
		assertFalse(parcel.done)
		val price = list[1]
		assertTrue(price.priceWatch)
		assertEquals(-30.0, price.change!!, 0.001)
		assertEquals("−30 €", Text.change(price.change!!, price.currency))
		assertTrue(list[2].gift)
		assertEquals("u1", list[2].person!!.contact)
		assertTrue(list[3].page)
		assertEquals("Sold out", list[3].value)
		// paused parcels count as picked up
		assertTrue(list[4].done)
		assertEquals("Hermes", list[4].carrierName)
	}

	@Test
	fun remindersContactsAndParse() {
		val reminders = Reminder.list(parseJson("""{"reminders":[{"id":"rm_1","title":"Call the landlord","at":1765191600,"next":1765191600,"all_day":false,"trigger":"time","state":"open","repeat":null},
			{"id":"rm_2","title":"Take the bins out","trigger":"arrive_home","state":"open","next":null,"repeat":{"every":"week","n":1}}]}"""))
		assertEquals(2, reminders.size)
		assertFalse(reminders[0].repeating)
		assertTrue(reminders[1].repeating)
		assertEquals("When home", Reminder.triggerText(reminders[1].trigger))
		assertEquals(setOf("rm_1"), Reminder.active(parseJson("""{"active":[{"reminder":{"id":"rm_1"},"occurrence":1,"escalated":false}]}""")))

		val contacts = Contact.list(parseJson("""{"contacts":[{"uid":"b","name":"ben","birthday":"","phones":["+49 1"],"emails":[],"org":"ACME"},{"uid":"a","name":"Anna","birthday":"--12-08","phones":[],"emails":["a@x"],"org":""},{"uid":"c","name":""}]}"""))
		assertEquals(listOf("Anna", "ben"), contacts.map { it.name })
		assertEquals(listOf("+49 1"), contacts[1].phones)

		val parsed = Parsed.of(parseJson("""{"title":"Dentist","at":1765548000,"all_day":false,"repeat":null,"level":null,"trigger":"time"}"""))
		assertEquals("Dentist", parsed.title)
		assertNull(parsed.repeat)
		assertEquals("2026-12-12T15:00", Times.wall(LocalDateTime.of(2026, 12, 12, 15, 0), false))
		assertEquals("2026-12-12", Times.wall(LocalDateTime.of(2026, 12, 12, 15, 0), true))
	}

	@Test
	fun openMeteoAndWarnings() {
		val json = parseJson(
			"""{"current":{"time":"2026-12-08T09:45","temperature_2m":4.3,"apparent_temperature":0.8,"weather_code":2,"is_day":1},
			"hourly":{"time":["2026-12-08T09:00","2026-12-08T10:00","2026-12-08T11:00","2026-12-08T17:00"],"temperature_2m":[4.0,5.1,6,4],
			 "weather_code":[2,2,0,61],"is_day":[1,1,1,0],"precipitation_probability":[0,5,0,80],"precipitation":[0,0,0,1.2]},
			"daily":{"time":["2026-12-08","2026-12-09"],"weather_code":[2,61],"temperature_2m_max":[7.2,5],"temperature_2m_min":[-1.4,0],"precipitation_probability_max":[80,80]}}""",
		)
		val weather = Weather.parse(json, Place("Bremen", 53.08, 8.8))!!
		assertEquals("Partly cloudy", weather.text)
		assertEquals("weather_partly_cloudy", weather.icon)
		assertEquals("4°", Weather.deg(weather.temp))
		assertEquals("−1°", Weather.deg(weather.today!!.min))
		val now = LocalDateTime.of(2026, 12, 8, 9, 41)
		assertEquals(4, weather.from(now).size)
		assertEquals(LocalDateTime.of(2026, 12, 8, 17, 0), weather.rainFrom(now)!!.at)
		assertEquals("weather_rainy", weather.rainFrom(now)!!.icon)
		assertEquals(LocalDateTime.of(2026, 12, 8, 10, 0), weather.at(LocalDateTime.of(2026, 12, 8, 10, 20))!!.at)
		assertNull(Weather.parse(parseJson("{}"), Place("x", 0.0, 0.0)))

		val alerts = Weather.alerts(parseJson("""{"alerts":[{"id":1,"event_en":"black ice","headline_en":"Official WARNING of BLACK ICE","onset":"2026-12-08T22:00:00+01:00","expires":"2026-12-09T09:00:00+01:00","severity":"moderate"}]}"""))
		assertEquals("Black ice", alerts.single().event)
		assertNotNull(alerts.single().expires)
		assertEquals(Place("Bremen", 53.07, 8.8), Weather.place(parseJson("""{"results":[{"name":"Bremen","latitude":53.07,"longitude":8.8}]}""")))
	}

	@Test
	fun placesRoutesTilesAndRadar() {
		val place = Geo.photon(parseJson("""{"features":[{"geometry":{"coordinates":[8.81,53.07]},"properties":{"name":"Meyer GmbH","street":"Hafenstraße","city":"Bremen"}}]}"""))!!
		assertEquals("Meyer GmbH", place.name)
		assertEquals(53.07, place.lat, 1e-9)
		assertEquals(25, Geo.osrmMinutes(parseJson("""{"routes":[{"duration":1500.4,"distance":20000}]}""")))
		assertEquals("400 m", Geo.distanceText(410.0))
		val (x, y) = Geo.tile(0.0, 0.0, 1)
		assertEquals(1.0, x, 1e-9)
		assertEquals(1.0, y, 1e-9)
		assertEquals(0.0, Geo.latOf(1.0, 1), 1e-9)
		assertEquals("https://tilecache.rainviewer.com/v2/radar/1765180800", Radar.latest(parseJson("""{"host":"https://tilecache.rainviewer.com","radar":{"past":[{"time":1,"path":"/v2/radar/1"},{"time":2,"path":"/v2/radar/1765180800"}]}}""")))
	}

	@Test
	fun texts() {
		val today = LocalDate.of(2026, 12, 8)
		assertEquals("Tuesday, 8", Text.head(today))
		assertEquals("today", Text.relative(today, today))
		assertEquals("Thu", Text.relative(today.plusDays(2), today))
		assertEquals("Dec 24", Text.relative(LocalDate.of(2026, 12, 24), today))
		assertEquals("30 min before", Text.reminder(30))
		assertEquals("1 day before", Text.reminder(1440))
		assertEquals("289 €", Text.money(289.0))
		assertEquals("19.99 €", Text.money(19.99))
		assertEquals("in 18 min", Text.until(LocalDateTime.of(2026, 12, 8, 10, 0), LocalDateTime.of(2026, 12, 8, 9, 42)))
		val event = Event("x", Source.Baikal, "Workshop", LocalDateTime.of(2026, 12, 8, 14, 0), LocalDateTime.of(2026, 12, 8, 15, 30), false)
		assertEquals("Tue, Dec 8 · 14:00 – 15:30", Text.span(event))
	}
}
