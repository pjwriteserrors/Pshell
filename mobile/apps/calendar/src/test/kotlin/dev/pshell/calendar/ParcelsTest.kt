package dev.pshell.calendar

import dev.pshell.calendar.data.Parcels
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ParcelsTest {
	@Test
	fun stagesOnFourParts() {
		// the mockup: announced 1, out for delivery 3, at the pickup point 4
		assertEquals(1, Parcels.lit(0, "info"))
		assertEquals(1, Parcels.lit(null, "info"))
		assertEquals(0, Parcels.lit(null, "unknown"))
		assertEquals(2, Parcels.lit(1, "transit"))
		assertEquals(2, Parcels.lit(3, "transit"))
		assertEquals(3, Parcels.lit(4, "out"))
		assertEquals(4, Parcels.lit(4, "pickup"))
		assertEquals(4, Parcels.lit(5, "delivered"))
		// a problem keeps its stage
		assertEquals(2, Parcels.lit(2, "problem"))
	}

	@Test
	fun stateWords() {
		assertEquals("out for delivery", Parcels.stateText("out", 4))
		assertEquals("at pickup point", Parcels.stateText("pickup", 4))
		assertEquals("in the depot", Parcels.stateText("transit", 3))
		assertEquals("announced", Parcels.stateText("info", 0))
		assertEquals("store_outline", Parcels.icon("pickup", false))
		assertEquals("check_circle_outline", Parcels.icon("pickup", true))
	}

	@Test
	fun numbersInSharedText() {
		assertEquals("00340434161094042557", Parcels.numberIn("00340434161094042557"))
		assertEquals("00340434161094042557", Parcels.numberIn("0034 0434 1610 9404 2557"))
		assertEquals("00340434161094042557", Parcels.numberIn("https://www.dhl.de/de/privatkunden/pakete-empfangen/verfolgen.html?piececode=00340434161094042557"))
		assertEquals("H1003450981234567890", Parcels.numberIn("https://www.myhermes.de/empfangen/sendungsverfolgung/sendungsinformation#H1003450981234567890"))
		assertEquals("1Z999AA10123456784", Parcels.numberIn("https://www.ups.com/track?loc=de_DE&tracknum=1Z999AA10123456784"))
		assertEquals("01234567890123", Parcels.numberIn("https://tracking.dpd.de/status/de_DE/parcel/01234567890123"))
		assertEquals(
			"00340434161094042557",
			Parcels.numberIn("Your order 4711 has shipped with DHL.\nTracking number: 00340434161094042557\nThanks for shopping"),
		)
		assertNull(Parcels.numberIn("See you at 15:00 tomorrow"))
		assertNull(Parcels.numberIn("https://example.org/blog/2026/12/a-post"))
		assertEquals("dhl", Parcels.hint("Versand mit DHL"))
	}
}
