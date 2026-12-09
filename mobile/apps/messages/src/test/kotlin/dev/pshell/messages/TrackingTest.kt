package dev.pshell.messages

import dev.pshell.messages.data.Parcel
import dev.pshell.messages.data.Tracking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackingTest {
	@Test
	fun dhlShapes() {
		assertEquals(listOf(Parcel("00340434161234567890", "dhl")), Tracking.find("Shipment 00340434161234567890 is on its way.", "DHL noreply@dhl.de"))
		assertEquals(listOf(Parcel("JJD000390007822354512", "dhl")), Tracking.find("Ihre Sendung JJD000390007822354512 wurde verschickt."))
		assertEquals(listOf(Parcel("RX123456789DE", "dhl")), Tracking.find("Paket aus dem Ausland: RX123456789DE"))
		// written in groups
		assertEquals(listOf(Parcel("00340434161234567890", "dhl")), Tracking.find("Sendungsnummer: 0034 0434 1612 3456 7890"))
		// twelve digits with a lead word
		assertEquals(listOf(Parcel("123456789012", "dhl")), Tracking.find("DHL Sendungsnummer: 123456789012"))
	}

	@Test
	fun dpdHermesUpsGls() {
		assertEquals(listOf(Parcel("01234567890123", "dpd")), Tracking.find("Ihre DPD Paketnummer 01234567890123 ist unterwegs"))
		assertEquals(listOf(Parcel("H1000123456789012345", "hermes")), Tracking.find("myHermes: Sendung H1000123456789012345 angekündigt"))
		assertEquals(listOf(Parcel("1Z999AA10123456784", "ups")), Tracking.find("UPS tracking number: 1Z999AA10123456784"))
		assertEquals(listOf(Parcel("12345678901", "gls")), Tracking.find("GLS Paketnummer: 12345678901"))
		// Hermes' 14 digits when the mail names Hermes
		assertEquals(listOf(Parcel("12345678901234", "hermes")), Tracking.find("Hermes Sendungsnummer 12345678901234", "Hermes Germany"))
	}

	@Test
	fun notEveryNumber() {
		// an order or customer number without a lead word, a phone number, an IBAN
		assertTrue(Tracking.find("Bestellnummer 123456789012, Kundennummer 98765432109").isEmpty())
		assertTrue(Tracking.find("Sendungsnummer: +49 15112345678").isEmpty())
		assertTrue(Tracking.find("IBAN DE89 3704 0044 0532 0130 00, Paket kommt").isEmpty())
		// a carrier's shape in a mail about nothing parcel-like
		assertTrue(Tracking.find("Meeting ID 1Z999AA10123456784 for the call").isEmpty())
		assertTrue(Tracking.find("").isEmpty())
	}

	@Test
	fun eachOnce() {
		val text = "Shipment 00340434161234567890 sent. Track 00340434161234567890 here, and DPD Paketnummer 01234567890123."
		assertEquals(listOf("00340434161234567890", "01234567890123"), Tracking.find(text).map { it.number })
	}

	@Test
	fun guessLikeCore() {
		assertEquals("ups", Tracking.guess("1Z999AA10123456784"))
		assertEquals("hermes", Tracking.guess("H1000123456789012345"))
		assertEquals("dhl", Tracking.guess("00340434161234567890"))
		assertEquals("dpd", Tracking.guess("01234567890123"))
		assertEquals("gls", Tracking.guess("12345678901"))
		assertEquals("gls", Tracking.guess("123456789012", "GLS"))
		assertEquals("other", Tracking.guess("ABCDEFGHIJKL"))
	}
}
