package dev.pshell.calendar

import android.provider.ContactsContract.CommonDataKinds.Event as AndroidEvent
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.CommonDataKinds.StructuredName
import dev.pshell.calendar.data.Birthday
import dev.pshell.calendar.data.Contact
import dev.pshell.calendar.data.ContactForm
import dev.pshell.calendar.data.Event
import dev.pshell.calendar.data.Guest
import dev.pshell.calendar.data.People
import dev.pshell.calendar.data.Source
import dev.pshell.calendar.sync.ContactRows
import dev.pshell.calendar.sync.PhoneContacts
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class PeopleTest {
	private val today = LocalDate.of(2026, 12, 8)

	private fun contact(uid: String, name: String, birthday: String = "", given: String = "", family: String = "", phones: List<String> = emptyList(), types: List<String> = emptyList(), emails: List<String> = emptyList()) =
		Contact(uid, name, birthday, phones, emails, "", given = given, family = family, phoneTypes = types)

	@Test
	fun birthdayLines() {
		val anna = Birthday.parse("1992-12-08")!!
		assertEquals("Today · 34", People.stripLine(anna, today))
		assertEquals("Turns 34", People.turns(anna, today))
		assertEquals("December 8, 1992", People.date(anna))
		assertEquals("Today", People.nextLine(anna, today))
		val tom = Birthday.parse("--12-19")!!
		assertEquals("Dec 19", People.stripLine(tom, today))
		assertEquals("", People.turns(tom, today))
		assertEquals("December 19", People.date(tom))
		assertEquals("Saturday, in 11 days", People.nextLine(tom, today))
		assertEquals("Wednesday, tomorrow", People.nextLine(Birthday(12, 9, null), today))
		assertEquals("Today", People.stripLine(Birthday(12, 8, null), today))
		// the 29th of February: the 1st of March in other years, the age then
		val leap = Birthday(2, 29, 2000)
		assertEquals(LocalDate.of(2027, 3, 1), leap.next(today))
		assertEquals("Turns 27", People.turns(leap, today))
		assertEquals(83, People.days(leap, today))
		assertEquals("February 29", People.date(Birthday(2, 29, null)))
		assertEquals("--02-29", Birthday(2, 29, null).api())
		assertEquals("1990-04-02", Birthday(4, 2, 1990).api())
		// what phones write: no dashes, a time, Apple's year for none
		assertEquals(Birthday(4, 12, 1990), Birthday.parse("19900412"))
		assertEquals(Birthday(4, 12, 1990), Birthday.parse("1990-04-12T00:00:00Z"))
		assertEquals(Birthday(12, 19, null), Birthday.parse("1604-12-19"))
	}

	@Test
	fun upcomingSoonestFirst() {
		val list = listOf(contact("1", "Sarah", "1990-01-22"), contact("2", "Anna", "1992-12-08"), contact("3", "Tom", "--12-19"), contact("4", "Cleo"))
		assertEquals(listOf("Anna", "Tom", "Sarah"), People.upcoming(list, today).map { it.first.name })
	}

	@Test
	fun initialsAndColour() {
		assertEquals("AK", People.initials(contact("1", "Anna Krüger", given = "Anna", family = "Krüger")))
		assertEquals("M", People.initials(contact("2", "Mama")))
		assertEquals("JB", People.initials(contact("3", "Jonas Peter Brandt")))
		assertEquals("ÄB", People.initials(contact("4", "ä b", given = "ä", family = "b")))
		assertEquals("?", People.initials(contact("5", "  ")))
		val a = People.colorIndex("uid-anna", 6)
		assertEquals(a, People.colorIndex("uid-anna", 6))
		assertTrue(a in 0 until 6)
		assertTrue((0 until 40).map { People.colorIndex("uid-$it", 6) }.toSet().size > 3)
	}

	@Test
	fun groupedAToZ() {
		val list = listOf(contact("1", "Özil"), contact("2", "Ärger Anna"), contact("3", "anton"), contact("4", "Bernd"), contact("5", "1&1 Hotline"), contact("6", "Zoë"), contact("7", "Ölaf"))
		val groups = People.groups(list)
		assertEquals(listOf("A", "B", "O", "Z", "#"), groups.map { it.first })
		assertEquals(listOf("anton", "Ärger Anna"), groups[0].second.map { it.name })
		assertEquals(listOf("Ölaf", "Özil"), groups[2].second.map { it.name })
		assertEquals(listOf("Ärger Anna"), People.search(list, "arger").map { it.name })
		assertEquals("S", People.letter("Ştefan"))
	}

	@Test
	fun formToRequest() {
		val new = ContactForm(given = " Tom ", family = "Meyer", birthday = "--12-19", phones = listOf("+49 170 555" to "mobile", "  " to "mobile"), emails = listOf(""), org = "Meyer GmbH")
		assertEquals(
			"""{"given":"Tom","family":"Meyer","birthday":"--12-19","phones":[{"number":"+49 170 555","type":"mobile"}],"org":"Meyer GmbH"}""",
			new.json().toString(),
		)
		assertFalse(ContactForm(org = "Firma").valid)
		val card = Contact("u", "Anna Berg", "1990-03-15", listOf("+49 1", "+49 2"), listOf("a@x.de"), "", given = "Anna", family = "Berg", phoneTypes = listOf("mobile", "work"), note = "n")
		val was = ContactForm.of(card)
		assertEquals(JsonObject(emptyMap()), was.json(was))
		assertEquals("""{"birthday":"--03-15"}""", was.copy(birthday = "--03-15").json(was).toString())
		assertEquals("""{"given":"Anna","family":"Krüger"}""", was.copy(family = "Krüger").json(was).toString())
		assertEquals("""{"birthday":"","note":""}""", was.copy(birthday = "", note = " ").json(was).toString())
		assertEquals("""{"phones":[{"number":"+49 2","type":"work"}]}""", was.copy(phones = was.phones.drop(1)).json(was).toString())
		// a card with only a full name: the form shows it as the first name, unchanged it sends nothing
		val plain = ContactForm.of(Contact("p", "Mama", "", emptyList(), emptyList(), ""))
		assertEquals("Mama", plain.given)
		assertEquals(JsonObject(emptyMap()), plain.json(plain))
	}

	@Test
	fun contactRowsBothWays() {
		val card = contact("u", "Sam Uel", "--12-19", given = "Sam", family = "Uel", phones = listOf("+49 170 1", "+49 30 2", "+49 30 3"), types = listOf("mobile", "work", ""), emails = listOf("s@x.de"))
			.copy(address = "Lindenweg 4, Bremen", note = "hi", org = "Firma")
		val rows = ContactRows.rows(card)
		val phones = rows.filter { it.mime == Phone.CONTENT_ITEM_TYPE }
		assertEquals(listOf(Phone.TYPE_MOBILE, Phone.TYPE_WORK, Phone.TYPE_OTHER), phones.map { it.values[Phone.TYPE] })
		val birthday = rows.single { it.mime == AndroidEvent.CONTENT_ITEM_TYPE }
		assertEquals("--12-19", birthday.values[AndroidEvent.START_DATE])
		assertEquals(AndroidEvent.TYPE_BIRTHDAY, birthday.values[AndroidEvent.TYPE])
		assertEquals("Sam", rows.single { it.mime == StructuredName.CONTENT_ITEM_TYPE }.values[StructuredName.GIVEN_NAME])

		// back as the cursor gives them (text); unchanged, nothing goes to core
		val asText = rows.map { r -> ContactRows.Row(r.mime, r.values.mapValues { it.value?.toString() }) }
		val form = ContactRows.form(asText)
		assertEquals(listOf("+49 170 1" to "mobile", "+49 30 2" to "work", "+49 30 3" to ""), form.phones)
		assertEquals(JsonObject(emptyMap()), form.json(ContactForm.of(card)))

		// edited on the phone: a year, a new number of another type
		val edited = asText.map { r ->
			if (r.mime == AndroidEvent.CONTENT_ITEM_TYPE) r.copy(values = r.values + (AndroidEvent.START_DATE to "1985-12-19")) else r
		} + ContactRows.Row(Phone.CONTENT_ITEM_TYPE, mapOf(Phone.NUMBER to "0151 9", Phone.TYPE to Phone.TYPE_HOME.toString()))
		assertEquals(
			"""{"birthday":"1985-12-19","phones":[{"number":"+49 170 1","type":"mobile"},{"number":"+49 30 2","type":"work"},{"number":"+49 30 3","type":""},{"number":"0151 9","type":"home"}]}""",
			ContactRows.form(edited).json(ContactForm.of(card)).toString(),
		)
		// a year-less birthday as Samsung may write it, a name only as display name
		val samsung = listOf(
			ContactRows.Row(StructuredName.CONTENT_ITEM_TYPE, mapOf(StructuredName.DISPLAY_NAME to "Mama")),
			ContactRows.Row(AndroidEvent.CONTENT_ITEM_TYPE, mapOf(AndroidEvent.START_DATE to "--01-04", AndroidEvent.TYPE to "3")),
		)
		val mama = ContactRows.form(samsung)
		assertEquals("Mama", mama.given)
		assertEquals("--01-04", mama.birthday)
	}

	@Test
	fun duplicatesAndDavx5() {
		val have = listOf(contact("u1", "Anna Berg", phones = listOf("+49 151 2345678")), contact("u2", "Mama"))
		assertTrue(People.known(ContactForm(given = "anna", family = "berg", phones = listOf("0151 2345678" to "")), have))
		assertFalse(People.known(ContactForm(given = "Anna", family = "Berg", phones = listOf("0170 1" to "")), have))
		assertTrue(People.known(ContactForm(given = "Mama"), have))
		assertFalse(People.known(ContactForm(given = "Papa"), have))
		assertTrue(PhoneContacts.davx5Has(have, setOf("u1")))
		assertFalse(PhoneContacts.davx5Has(have, setOf("other")))
		assertFalse(PhoneContacts.davx5Has(have, emptySet()))
	}

	@Test
	fun together() {
		val anna = contact("u1", "Anna Berg", given = "Anna", emails = listOf("anna@x.de"))
		fun ev(id: String, title: String, day: LocalDate, guests: List<Guest> = emptyList()) =
			Event(id, Source.Baikal, title, day.atTime(19, 0), day.atTime(21, 0), false, guests = guests)
		val events = listOf(
			ev("1", "Dinner", today.plusDays(8), listOf(Guest("A", "ANNA@x.de"))),
			ev("2", "Coffee with Anna", today.plusDays(2)),
			ev("3", "Annabelle's party", today.plusDays(3)),
			ev("4", "Anna again", today.minusDays(1)),
		)
		assertEquals(listOf("2", "1"), People.together(anna, events, today).map { it.id })
	}
}
