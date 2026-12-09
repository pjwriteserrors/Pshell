package dev.pshell.calendar

import dev.pshell.calendar.data.ExpenseDay
import dev.pshell.calendar.data.Expenses
import dev.pshell.calendar.data.Source
import dev.pshell.calendar.data.Tone
import dev.pshell.lib.core.parseJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ExpensesTest {
	private val today = LocalDate.of(2026, 12, 9)

	private val due = parseJson("""{"due":[
		{"group":"eg_1","group_name":"Subs","color":"#e0457b","icon":"television","item":"ei_n","name":"Netflix","date":"2026-12-11","amount":13.99,"part":13.99},
		{"group":"eg_2","group_name":"Apartment","color":"","icon":"home_outline","item":"ei_p","name":"Power","date":"2026-12-15","amount":52,"part":31.2},
		{"group":"eg_2","group_name":"Apartment","color":"","icon":"home_outline","item":"ei_r","name":"Rent","date":"2027-01-01","amount":1150,"part":690},
		{"group":"eg_2","group_name":"Apartment","item":"ei_x","name":"Broken","date":"soon"}]}""")

	private val overview = parseJson("""{"groups":[{"id":"eg_2","name":"Apartment","icon":"home_outline","items":[
		{"id":"ei_i","name":"Internet","term":"2027-03-31","cancel_by":"2027-01-31","notice_days":59,"notice":null,"renew_months":1,"ended":false,"paused":null,"share":60},
		{"id":"ei_g","name":"Gym","term":"2027-01-01","cancel_by":"2026-12-02","notice_days":30,"notice":"late","renew_months":12,"ended":false,"paused":null,"share":100},
		{"id":"ei_o","name":"Old","term":"2026-01-01","ended":true,"paused":null},
		{"id":"ei_z","name":"Paused","term":"2027-05-01","notice_days":30,"cancel_by":"2027-04-01","ended":false,"paused":"2026-10-01"},
		{"id":"ei_r","name":"Rent","term":null,"ended":false,"paused":null}]}]}""")

	@Test
	fun payments() {
		val list = Expenses.due(due)
		assertEquals(3, list.size)
		val power = list[1]
		assertEquals("Power · 31.20 €", power.title)
		val event = power.event()
		assertEquals(Source.Expense, event.source)
		assertEquals(Tone.Expense, event.tone)
		assertTrue(event.allDay)
		assertEquals("eg_2/ei_p", event.ref)
		assertEquals(LocalDate.of(2026, 12, 15), event.firstDay)
		assertEquals(LocalDate.of(2026, 12, 15), event.lastDay)
		assertEquals("Rent · 690 €", list[2].title)
	}

	@Test
	fun termsAndNotice() {
		val list = Expenses.terms(overview)
		assertEquals(
			listOf("Last day to cancel Internet" to "2027-01-31", "Internet renews" to "2027-03-31", "Gym renews" to "2027-01-01"),
			list.map { it.title to it.date.toString() },
		)
		assertEquals(ExpenseDay.Kind.Notice, list[0].kind)
		// ids stay apart from the payment of the same entry
		assertTrue(list.map { it.event().id }.toSet().size == 3)
	}

	@Test
	fun debitedThisWeek() {
		val all = Expenses.due(due) + Expenses.terms(overview)
		assertEquals(listOf("Netflix", "Power"), Expenses.thisWeek(all, today).map { it.name })
		assertEquals(listOf("Power"), Expenses.thisWeek(all, LocalDate.of(2026, 12, 12)).map { it.name })
	}

	@Test
	fun rangeFitsCore() {
		val (from, to) = Expenses.range(today)
		assertEquals(LocalDate.of(2026, 10, 1), from)
		assertTrue(to.isAfter(today.plusMonths(6)))
		assertTrue(java.time.temporal.ChronoUnit.DAYS.between(from, to) <= 400)
	}
}
