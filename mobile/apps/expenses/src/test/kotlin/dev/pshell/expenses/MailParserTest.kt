package dev.pshell.expenses

import dev.pshell.expenses.data.Mail
import dev.pshell.expenses.data.MailParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class MailParserTest {
	private val today = LocalDate.of(2026, 12, 9)

	@Test
	fun numbers() {
		assertEquals(11.99, MailParser.number("11,99")!!, 1e-9)
		assertEquals(11.99, MailParser.number("11.99")!!, 1e-9)
		assertEquals(1234.56, MailParser.number("1.234,56")!!, 1e-9)
		assertEquals(1234.56, MailParser.number("1,234.56")!!, 1e-9)
		assertEquals(1234.0, MailParser.number("1.234")!!, 1e-9)
		assertEquals(1234.5, MailParser.number("1 234,5")!!, 1e-9)
		assertEquals(45.0, MailParser.number("45")!!, 1e-9)
	}

	@Test
	fun spotifyReceipt() {
		val mail = Mail("Spotify <billing@spotify.com>", "Your Spotify Premium receipt", LocalDate.of(2026, 12, 8), """
			Hi PJ,
			Thanks for your payment.
			Premium Individual        11,99 €
			Tax (VAT 19%)              1,91 €
			Total                     11,99 €
			Your plan renews monthly. Next payment: January 8, 2027.
		""".trimIndent())
		val draft = MailParser.parse(mail, today)
		assertEquals("Spotify", draft.name)
		assertEquals(11.99, draft.amount!!, 1e-9)
		assertEquals("monthly", draft.interval)
		assertEquals(LocalDate.of(2027, 1, 8), draft.next)
		assertEquals("billing@spotify.com", draft.sender)
		assertEquals("Dec 8 · 11.99 € · next payment Jan 8, 2027", draft.summary(today))
	}

	@Test
	fun germanYearly() {
		val mail = Mail("Versicherung Muster AG <service@muster-versicherung.de>", "Ihre Beitragsrechnung", null, """
			Sehr geehrte Damen und Herren,
			Ihr Jahresbeitrag für die Hausratversicherung beträgt 180,00 EUR jährlich.
			Der Betrag wird am 03.03.2027 von Ihrem Konto abgebucht.
		""".trimIndent())
		val draft = MailParser.parse(mail, today)
		assertEquals("Versicherung Muster", draft.name)
		assertEquals(180.0, draft.amount!!, 1e-9)
		assertEquals("yearly", draft.interval)
		assertEquals(LocalDate.of(2027, 3, 3), draft.next)
	}

	@Test
	fun germanMonthlyWithoutYearAndDomain() {
		val mail = Mail("noreply@mail.netflix.com", "Dein Abo", null, "Dein Abo kostet € 13,99 pro Monat. Nächste Abbuchung am 11. Dezember.")
		val draft = MailParser.parse(mail, today)
		assertEquals("Netflix", draft.name)
		assertEquals(13.99, draft.amount!!, 1e-9)
		assertEquals("monthly", draft.interval)
		assertEquals(LocalDate.of(2026, 12, 11), draft.next)
	}

	@Test
	fun intervals() {
		assertEquals("yearly", MailParser.interval("Billed annually at 99 €"))
		assertEquals("halfyearly", MailParser.interval("halbjährlich 60 €"))
		assertEquals("quarterly", MailParser.interval("quarterly plan"))
		assertEquals("weekly", MailParser.interval("4,99 €/Woche"))
		assertEquals("monthly", MailParser.interval("9.99 €/month"))
		assertEquals("monthly", MailParser.interval("nothing said"))
		// the words next to the amount count before the rest of the mail
		assertEquals("monthly", MailParser.interval("Switch to yearly and save!\n12 € monthly", "12 € monthly"))
	}

	@Test
	fun taxAndDiscountAreNotTheAmount() {
		assertEquals(29.99, MailParser.amount("Discount −5,00 €\nSubtotal 25,20 €\nVAT 4,79 €\nTotal 29,99 €").first!!, 1e-9)
		assertNull(MailParser.amount("no money here").first)
	}

	@Test
	fun dates() {
		assertEquals(LocalDate.of(2027, 1, 8), MailParser.dateIn("on 2027-01-08", today, true))
		assertEquals(LocalDate.of(2027, 1, 8), MailParser.dateIn("8 Jan 2027", today, true))
		assertEquals(LocalDate.of(2027, 1, 8), MailParser.dateIn("Jan 8th", today, true))
		assertEquals(LocalDate.of(2027, 1, 8), MailParser.dateIn("8. Januar 2027", today, true))
		assertEquals(LocalDate.of(2027, 1, 8), MailParser.dateIn("08.01.27", today, true))
		assertEquals(LocalDate.of(2027, 1, 13), MailParser.dateIn("13/01/2027", today, true))
		assertNull(MailParser.dateIn("8 Marketing", today, true))
		// a receipt's day without a "next" phrase: the next one is a month on
		val draft = MailParser.parse(Mail("Disney+ <disneyplus@mail.disneyplus.com>", "Receipt", LocalDate.of(2026, 11, 20), "Disney+ Standard 9,99 €"), today)
		assertEquals("Disney+", draft.name)
		assertEquals(LocalDate.of(2026, 12, 20), draft.next)
	}

	@Test
	fun rfc822() {
		val raw = listOf(
			"From: =?UTF-8?Q?Stromanbieter_M=C3=BCller?= <rechnung@strom-mueller.de>",
			"Subject: =?UTF-8?B?SWhyZSBBYnNjaGxhZ3NyZWNobnVuZw==?=",
			"Date: Tue, 8 Dec 2026 10:15:00 +0100",
			"MIME-Version: 1.0",
			"Content-Type: multipart/alternative; boundary=\"b1\"",
			"",
			"--b1",
			"Content-Type: text/html; charset=utf-8",
			"",
			"<p>Abschlag <b>52,00&nbsp;&euro;</b></p>",
			"--b1",
			"Content-Type: text/plain; charset=utf-8",
			"Content-Transfer-Encoding: quoted-printable",
			"",
			"Ihr monatlicher Abschlag betr=C3=A4gt 52,00 =E2=82=AC.",
			"N=C3=A4chste Abbuchung am 15.12.2026.",
			"--b1--",
		).joinToString("\r\n")
		val mail = MailParser.rfc822(raw)
		assertEquals("Ihre Abschlagsrechnung", mail.subject)
		assertEquals("Stromanbieter Müller <rechnung@strom-mueller.de>", mail.from)
		assertEquals(LocalDate.of(2026, 12, 8), mail.date)
		val draft = MailParser.parse(mail, today)
		assertEquals("Stromanbieter Müller", draft.name)
		assertEquals(52.0, draft.amount!!, 1e-9)
		assertEquals("monthly", draft.interval)
		assertEquals(LocalDate.of(2026, 12, 15), draft.next)
	}

	@Test
	fun sharedText() {
		val mail = MailParser.shared("Fwd: Your receipt", "---------- Forwarded message ---------\nFrom: Audible <noreply@audible.de>\nDate: 1 Dec 2026\n\nYour membership 9,95 € per month")
		assertEquals("noreply@audible.de", MailParser.address(mail.from))
		val draft = MailParser.parse(mail, today)
		assertEquals("Audible", draft.name)
		assertEquals(9.95, draft.amount!!, 1e-9)
		assertEquals(LocalDate.of(2027, 1, 1), draft.next)
	}
}
