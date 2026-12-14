package dev.pshell.expenses

import dev.pshell.expenses.data.Calc
import dev.pshell.expenses.data.Due
import dev.pshell.expenses.data.Group
import dev.pshell.expenses.data.Item
import dev.pshell.expenses.data.MonthSum
import dev.pshell.expenses.data.Overview
import dev.pshell.expenses.data.Price
import dev.pshell.expenses.data.Say
import dev.pshell.lib.core.parseJson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class ExpensesTest {
	private val today = LocalDate.of(2026, 12, 9)

	@Test
	fun money() {
		assertEquals("1,184 €", Say.euro(1184.2))
		assertEquals("45 €", Say.euro(45.0))
		assertEquals("13.99 €", Say.euro(13.99))
		assertEquals("31.20 €", Say.euro(31.2))
		assertEquals("150 €", Say.euro(149.6))
		assertEquals("−12 €", Say.euro(-12.0))
		assertEquals("–", Say.euro(null))
		assertEquals("11.99", Say.plain(11.99))
		assertEquals("45", Say.plain(45.0))
		assertEquals("60 %", Say.pct(60.0))
		assertEquals("33.3 %", Say.pct(33.33))
	}

	@Test
	fun words() {
		assertEquals(listOf("1st", "2nd", "3rd", "4th", "11th", "12th", "13th", "21st", "22nd", "31st"), listOf(1, 2, 3, 4, 11, 12, 13, 21, 22, 31).map(Say::ordinal))
		assertEquals("Fri, Dec 11", Say.weekday(LocalDate.of(2026, 12, 11)))
		assertEquals("Jan 31, 2027", Say.date(LocalDate.of(2027, 1, 31), today))
		assertEquals("Dec 31", Say.date(LocalDate.of(2026, 12, 31), today))
		assertEquals("tomorrow", Say.relative(today.plusDays(1), today))
		assertEquals("in 3 days", Say.relative(today.plusDays(3), today))
		assertEquals("December", Say.monthName("2026-12"))
		assertEquals("D", Say.monthLetter("2026-12"))
		assertEquals("PJ", Say.initials("pj"))
		assertEquals("EV", Say.initials("Eva Vogel"))
		assertEquals("then monthly", Say.then(1))
		assertEquals("1 day before", Say.remind(1))
		assertEquals("2 months", Say.notice(60))
	}

	@Test
	fun monthlyLikeCore() {
		assertEquals(15.0, Calc.monthly(180.0, "yearly"), 1e-9)
		assertEquals(10.0, Calc.monthly(30.0, "quarterly"), 1e-9)
		assertEquals(52.0 / 12 * 10, Calc.monthly(10.0, "weekly"), 1e-9)
		assertEquals(45.0, Calc.monthly(45.0, "monthly"), 1e-9)
	}

	private fun overview(income: Double?) = Overview(
		me = "pj",
		groups = listOf(
			Group("a", "Apartment", color = "#86b1ff", part = 905.0, total = 1510.0),
			Group("s", "Subs", color = "#ef99dc", part = 79.0, total = 79.0),
			Group("i", "Investment", color = "", part = 200.0, total = 200.0),
			Group("e", "Empty", part = 0.0),
		),
		part = 1184.0, income = income, left = income?.minus(1184.0),
	)

	@Test
	fun stackOfTheIncome() {
		val parts = Calc.stack(overview(2900.0)) { "#fallback$it" }
		assertEquals(listOf("a", "i", "s"), parts.map { it.group })
		assertEquals(905f / 2900f, parts[0].fraction, 1e-4f)
		assertEquals(200f / 2900f, parts[1].fraction, 1e-4f)
		assertEquals("#fallback2", parts[1].color)
		assertTrue(parts.sumOf { it.fraction.toDouble() } < 1.0)
	}

	@Test
	fun stackWithoutIncomeFillsTheBar() {
		val parts = Calc.stack(overview(null))
		assertEquals(1.0, parts.sumOf { it.fraction.toDouble() }, 1e-4)
		// more spent than earned: the bar is the part, full
		assertEquals(1.0, Calc.stack(overview(1000.0)).sumOf { it.fraction.toDouble() }, 1e-4)
		assertTrue(Calc.stack(Overview()).isEmpty())
	}

	@Test
	fun bars() {
		val months = listOf(MonthSum("2026-10", 100.0, 50.0), MonthSum("2026-11", 100.0, 100.0), MonthSum("2026-12", 200.0, 25.0))
		assertEquals(listOf(0.5f, 1f, 0.25f), Calc.bars(months))
		assertEquals(listOf(0.5f, 0.5f, 1f), Calc.bars(months, part = false))
		assertEquals(listOf(0f), Calc.bars(listOf(MonthSum("2026-12", 0.0, 0.0))))
	}

	private fun due(name: String, date: LocalDate) = Due("g", "Subs", "", "", name, name, date, 10.0, 6.0)

	@Test
	fun dueThisWeekAndLater() {
		val list = listOf(due("Rent", LocalDate.of(2027, 1, 1)), due("Netflix", LocalDate.of(2026, 12, 11)), due("Power", LocalDate.of(2026, 12, 15)),
			due("Old", LocalDate.of(2026, 12, 8)), due("Gym", LocalDate.of(2026, 12, 16)), due("Today", today))
		val (week, later) = Calc.split(list, today)
		// the week is today and the six days after (the mockup: Wed → Tue)
		assertEquals(listOf("Today", "Netflix", "Power"), week.map { it.name })
		assertEquals(listOf("Gym", "Rent"), later.map { it.name })
		assertEquals(week, Calc.thisWeek(list, today))
	}

	private fun item(id: String, notice: Int, cancel: String?, term: String?, state: String? = null, renew: Int = 12, paused: String? = null) =
		Item(id, id, noticeDays = notice, cancelBy = cancel, term = term, termEnd = term, notice = state, renewMonths = renew, paused = paused)

	@Test
	fun noticeStatus() {
		val g = Group("a", "Apartment", items = listOf(
			item("internet", 59, "2027-01-31", "2027-03-31"),
			item("gym", 30, "2026-12-02", "2027-01-01", state = "late"),
			item("soon", 14, "2026-12-19", "2027-01-02", state = "soon", renew = 0),
			item("none", 0, "2027-01-01", "2027-01-01"),
			item("paused", 30, "2027-01-01", "2027-02-01", paused = "2026-11-01"),
			item("noterm", 30, null, null),
		))
		val rows = Calc.notices(listOf(g), today)
		assertEquals(listOf("gym", "soon", "internet"), rows.map { it.item.id })
		val gym = rows[0]
		assertTrue(gym.late)
		assertEquals("Too late", Calc.noticeTag(gym))
		assertEquals("Renews Jan 1, 2027 for 12 months", Calc.noticeLine(gym, today))
		val internet = rows[2]
		assertFalse(internet.late)
		assertEquals(53, internet.days)
		assertEquals("53 days", Calc.noticeTag(internet))
		assertTrue(Calc.noticeWarn(internet))
		assertEquals("Cancel by Jan 31, 2027 · ends Mar 31, 2027", Calc.noticeLine(internet, today))
		assertEquals("10 days", Calc.noticeTag(rows[1]))
	}

	@Test
	fun dueText() {
		assertEquals("3rd of the month", Calc.dueText(Item("i", "Internet", next = "2027-01-03"), today))
		assertEquals("Fridays", Calc.dueText(Item("i", "Gym", interval = "weekly", next = "2026-12-11"), today))
		assertEquals("Mar 3, every year", Calc.dueText(Item("i", "Insurance", interval = "yearly", next = "2027-03-03"), today))
		assertEquals("–", Calc.dueText(Item("i", "Nothing"), today))
	}

	@Test
	fun itemLines() {
		val shared = Group("a", "Apartment", owner = "pj", members = listOf(dev.pshell.expenses.data.Member("ev", "write")), split = mapOf("ev" to 40.0))
		assertEquals("Monthly · 1st", Calc.itemLine(shared, Item("r", "Rent", next = "2027-01-01"), "pj"))
		assertEquals("From the smart home · 15th", Calc.itemLine(shared, Item("p", "Power", source = "power_monthly", next = "2026-12-15"), "pj"))
		assertEquals("Yearly · 180 €", Calc.itemLine(shared, Item("i", "Insurance", amount = 180.0, interval = "yearly"), "pj"))
		assertEquals("Own split · 100 % me", Calc.itemLine(shared, Item("c", "Phone", split = emptyMap()), "pj"))
		assertEquals("Own split · 30 % me", Calc.itemLine(shared, Item("c", "Phone", split = mapOf("ev" to 30.0)), "ev"))
		// paused: its price still shows in the row
		assertEquals(35.0, Calc.rowAmount(Item("g", "Gym", amount = 35.0, monthly = 0.0, paused = "2026-11-01")), 1e-9)
	}

	@Test
	fun priceHistory() {
		val prices = listOf(Price("2024-01-01", 35.0, "monthly"), Price("2026-01-01", 40.0, "monthly"), Price("2026-07-01", 45.0, "monthly"))
		val rows = Calc.history(prices, today)
		assertEquals(listOf("since Jul", "Jan – Jun", "Jan 2024 – Dec 2025"), rows.map { it.label })
		assertEquals(1f, rows[0].fraction, 1e-6f)
		assertEquals(35f / 45f, rows[2].fraction, 1e-6f)
		val year = Calc.history(listOf(Price("2024-01-01", 35.0, "monthly"), Price("2025-01-01", 40.0, "monthly")), today)
		assertEquals(listOf("since Jan 2025", "2024"), year.map { it.label })
		// a yearly price against a monthly one: by the month
		val mixed = Calc.history(listOf(Price("2025-01-01", 120.0, "yearly"), Price("2026-03-01", 20.0, "monthly")), today)
		assertEquals(0.5f, mixed[1].fraction, 1e-6f)
	}

	@Test
	fun alertsOnceAndOnlyInTime() {
		val g = Group("a", "Apartment", items = listOf(
			Item("net", "Netflix", amount = 13.99, remind = 3, next = "2026-12-11", share = 100.0),
			Item("rent", "Rent", amount = 1150.0, remind = 1, next = "2027-01-01", share = 60.0),
			Item("far", "Far", amount = 5.0, remind = 1, next = "2026-12-11", share = 100.0),
			Item("none", "Nothing mine", amount = 5.0, remind = 7, next = "2026-12-10", share = 0.0),
			Item("internet", "Internet", noticeDays = 59, cancelBy = "2026-12-20", term = "2027-02-17", renewMonths = 1),
			Item("late", "Gym", noticeDays = 30, cancelBy = "2026-12-01", term = "2026-12-31", notice = "late"),
		))
		val ov = Overview(groups = listOf(g), upcoming = listOf(Due("a", "Apartment", "", "", "net", "Netflix", LocalDate.of(2026, 12, 11), 13.99, 13.99)))
		val alerts = Calc.alerts(ov, today, emptySet())
		assertEquals(listOf("due|net|2026-12-11", "notice|internet|2027-02-17"), alerts.map { it.key })
		assertEquals("Netflix is due in 2 days", alerts[0].title)
		assertEquals("Apartment · 13.99 €", alerts[0].text)
		assertEquals("Notice for Internet by Dec 20", alerts[1].title)
		assertEquals("Apartment · otherwise it renews for 1 month", alerts[1].text)
		assertTrue(Calc.alerts(ov, today, alerts.map { it.key }.toSet()).isEmpty())
	}

	@Test
	fun parsesCore() {
		val json = parseJson("""{"me":"pj","part":984.5,"total":1590,"yearly":11814,"income":2900,"left":1915.5,
			"groups":[{"id":"eg_1","name":"Apartment","icon":"home_outline","color":"#4f8ef7","owner":"pj","access":"owner",
			"members":[{"user":"ev","access":"write"}],"split":{"ev":40},"owner_share":60,"total":1510,"part":906,"yearly":18120,"active":2,
			"items":[{"id":"ei_1","name":"Rent","amount":1150,"interval":"monthly","monthly":1150,"part":690,"share":60,"source":"","due":"2026-01-01",
			"next":"2027-01-01","remind":1,"paused":null,"ended":false,"term_end":null,"term":null,"notice_days":0,"renew_months":0,"cancel_by":null,
			"notice":null,"split":null,"prices":[{"from":"2026-01-01","amount":1150,"interval":"monthly"}]}],"months":[{"month":"2026-12","total":1510,"part":906}]}],
			"months":[],"upcoming":[{"group":"eg_1","group_name":"Apartment","color":"#4f8ef7","icon":"home_outline","item":"ei_1","name":"Rent","date":"2027-01-01","amount":1150,"part":690}],
			"notices":[],"power":{"monthly":52,"forecast":null},"users":["ev"]}""")
		val ov = Overview.of(json)
		assertTrue(ov.loaded)
		assertEquals(2900.0, ov.income!!, 1e-9)
		val g = ov.group("eg_1")!!
		assertTrue(g.mine && g.shared && g.writable)
		assertEquals(60.0, g.shareOf("pj"), 1e-9)
		assertEquals(40.0, g.shareOf("ev"), 1e-9)
		val rent = g.item("ei_1")!!
		assertNull(rent.split)
		assertNull(rent.paused)
		assertEquals(LocalDate.of(2027, 1, 1), rent.nextDay)
		assertEquals(690.0, ov.upcoming.single().part, 1e-9)
		assertEquals(52.0, ov.power!!.monthly!!, 1e-9)
		assertNull(ov.power!!.forecast)
		assertEquals(Overview.Empty, Overview.of(parseJson("null")))
	}

	@Test
	fun icons() {
		assertEquals("home_outline", Calc.icon("Rent", "x"))
		assertEquals("lightning_bolt", Calc.icon("Strom", "x"))
		assertEquals("play_box_multiple_outline", Calc.icon("Netflix", "x"))
		assertEquals("wifi", Calc.icon("Internet", "x"))
		assertEquals("tag_outline", Calc.icon("Something", "tag_outline"))
		assertEquals("currency_eur", Calc.icon("Something", ""))
	}
}

class ChangeTest {
	@org.junit.Test
	fun `the change is this month's part against last month's`() {
		val now = java.time.YearMonth.now()
		val months = listOf(dev.pshell.expenses.data.MonthSum(now.toString(), 500.0, 300.0), dev.pshell.expenses.data.MonthSum(now.minusMonths(1).toString(), 480.0, 280.0))
		org.junit.Assert.assertEquals(20.0, dev.pshell.expenses.data.Calc.change(months)!!, 0.001)
		org.junit.Assert.assertNull(dev.pshell.expenses.data.Calc.change(months.take(1)))
	}
}

class MailMarksTest {
	private fun draft(amount: Double?, name: String) = dev.pshell.expenses.data.MailDraft("s", "subj", name, amount, "monthly", null, null)

	@org.junit.Test
	fun `the amount and the name are marked in the mail`() {
		val body = "Hallo,\nIhr Netflix Abo kostet ab sofort 13,99 € im Monat. Ref 113,99"
		val ex = dev.pshell.expenses.data.MailMarks.excerpt(body, draft(13.99, "Netflix"))!!
		val marked = ex.marks.map { ex.text.substring(it) }
		org.junit.Assert.assertEquals(listOf("Netflix", "13,99"), marked)
	}

	@org.junit.Test
	fun `nothing found, nothing shown`() {
		org.junit.Assert.assertNull(dev.pshell.expenses.data.MailMarks.excerpt("no numbers", draft(9.99, "xy")))
	}
}
