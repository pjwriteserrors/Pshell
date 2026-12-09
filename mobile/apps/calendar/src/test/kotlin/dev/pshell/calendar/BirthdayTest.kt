package dev.pshell.calendar

import dev.pshell.calendar.data.Birthday
import dev.pshell.calendar.data.Birthdays
import dev.pshell.calendar.data.Contact
import dev.pshell.calendar.data.Person
import dev.pshell.calendar.data.Watch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class BirthdayTest {
	private val today = LocalDate.of(2026, 12, 8)

	private fun gift(id: String, person: Person?) = Watch(id, "product", "Idea $id", "", "https://shop.example/$id", false, "ok", "", null, person = person)

	@Test
	fun parsesTheAddressBookForms() {
		assertEquals(Birthday(4, 12, 1990), Birthday.parse("1990-04-12"))
		assertEquals(Birthday(4, 12, null), Birthday.parse("--04-12"))
		assertEquals(Birthday(4, 12, null), Birthday.parse("--0412"))
		assertEquals(Birthday(4, 12, null), Birthday.parse("04-12"))
		assertNull(Birthday.parse(""))
		assertNull(Birthday.parse("1990-13-01"))
		assertNull(Birthday.parse("someday"))
	}

	@Test
	fun nextOccurrence() {
		assertEquals(LocalDate.of(2026, 12, 8), Birthday(12, 8, null).next(today))
		assertEquals(LocalDate.of(2027, 12, 7), Birthday(12, 7, null).next(today))
		assertEquals(LocalDate.of(2026, 12, 24), Birthday(12, 24, 1990).next(today))
		// the 29th of February: the 1st of March in other years, like core
		assertEquals(LocalDate.of(2027, 3, 1), Birthday(2, 29, 2000).next(today))
		assertEquals(LocalDate.of(2028, 2, 29), Birthday(2, 29, 2000).next(LocalDate.of(2027, 3, 2)))
		assertEquals(36, Birthday(12, 24, 1990).age(LocalDate.of(2026, 12, 24)))
		assertNull(Birthday(12, 24, null).age(today))
	}

	@Test
	fun peopleFromContactsAndGifts() {
		val contacts = listOf(
			Contact("u1", "Anna", "1996-12-08", emptyList(), emptyList(), ""),
			Contact("u2", "Ben", "", emptyList(), emptyList(), ""),
		)
		val gifts = listOf(
			gift("1", Person("u1", "Anna", "12-08", false)),
			gift("2", Person("", "anna", "12-08", false)),
			gift("3", Person("", "Carla", "03-02", false)),
			gift("4", Person("", "Dora", "", false)),
		)
		val people = Birthdays.people(contacts, gifts)
		// Anna once (contact and name), Ben without a birthday not at all, Carla from her gift, Dora without a day not
		assertEquals(listOf("Anna", "Carla"), people.map { it.name })
		val anna = people.first()
		assertEquals(listOf("1", "2"), Birthdays.giftsFor(anna, gifts).map { it.id })
		val events = Birthdays.events(people, LocalDate.of(2026, 12, 1), LocalDate.of(2027, 3, 31))
		assertEquals(listOf("Anna's birthday", "Carla's birthday"), events.map { it.title })
		assertEquals("Turns 30", events.first().notes)
		assertEquals("Klaus' birthday", Birthdays.possessive("Klaus") + " birthday")
	}

	@Test
	fun giftsGroupedByTheNextBirthday() {
		val contacts = listOf(Contact("u1", "Anna", "--03-01", emptyList(), emptyList(), ""), Contact("u2", "Ben", "1980-12-20", emptyList(), emptyList(), ""))
		val gifts = listOf(
			gift("1", Person("u1", "Anna", "03-01", false)),
			gift("2", Person("u2", "Ben", "12-20", false)),
			gift("3", Person("", "Dora", "", false)),
			gift("4", Person("u2", "Ben", "12-20", false)),
		)
		val groups = Birthdays.grouped(gifts, contacts, today)
		assertEquals(listOf("Ben", "Anna", "Dora"), groups.map { it.first?.name })
		assertEquals(listOf("2", "4"), groups.first().second.map { it.id })
		assertNull(groups.last().first?.birthday)
	}
}
