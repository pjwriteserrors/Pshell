package dev.pshell.smarthome

import dev.pshell.smarthome.data.MeterEntry
import dev.pshell.smarthome.data.MeterReading
import dev.pshell.smarthome.data.Provider
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class MeterTest {
	private val zone = ZoneId.of("Europe/Berlin")

	@Test
	fun keypad() {
		var text = ""
		for (key in "014108") text = MeterEntry.press(text, key)
		assertEquals("14108", text)
		assertEquals("14,108", MeterEntry.shown(text))
		text = MeterEntry.press(MeterEntry.press(MeterEntry.press(text, '.'), '5'), '7')
		assertEquals("14108.5", text)
		assertEquals(14108.5, MeterEntry.value(text)!!, 1e-9)
		assertEquals("14108", MeterEntry.press(MeterEntry.press(text, '<'), '<'))
		assertEquals("0.", MeterEntry.press("", '.'))
		assertEquals("12345678", MeterEntry.press("12345678", '9'))
		assertNull(MeterEntry.value(""))
		assertEquals("0", MeterEntry.shown(""))
	}

	@Test
	fun numbers() {
		assertEquals("14,101", MeterEntry.kwh(14101.0))
		assertEquals("14,101.4", MeterEntry.kwh(14101.4))
		assertEquals("Mar 1", MeterEntry.monthDay("03-01"))
		assertEquals("Feb 29", MeterEntry.monthDay("02-29"))
	}

	@Test
	fun before() {
		val dec1 = LocalDate.of(2026, 12, 1).atTime(12, 0).atZone(zone).toEpochSecond().toDouble()
		val nov1 = LocalDate.of(2026, 11, 1).atTime(12, 0).atZone(zone).toEpochSecond().toDouble()
		val readings = listOf(MeterReading("b", dec1, 13968.0, null, 298.0, 9.9), MeterReading("a", nov1, 13670.0, null, null, null))
		assertEquals("b", MeterEntry.before(readings, LocalDate.of(2026, 12, 14), zone)?.id)
		// a reading on Dec 1 replaces that one: the one before is Nov 1's
		assertEquals("a", MeterEntry.before(readings, LocalDate.of(2026, 12, 1), zone)?.id)
		assertNull(MeterEntry.before(readings, LocalDate.of(2026, 11, 1), zone))
	}

	@Test
	fun provider() {
		val json = Json.parseToJsonElement("""{"price": 31, "monthly": 85, "year_from": "03-01", "home": 133.2, "rest": 59.1,
			"changes": [{"from": "2027-01-01", "price": 33}],
			"meter": {"readings": [{"id": "r2", "at": 1764590400, "kwh": 13968, "used": 298, "per_day": 9.93}, {"id": "r1", "at": 1761998400, "kwh": 13670}],
			"last": {"at": 1764590400, "kwh": 13968}, "now": 14101.2, "rate": 10.2, "rest": 5.9,
			"year": {"from": "2026-03-01", "to": "2027-03-01", "kwh": 3103, "so_far": 2281, "cost": 1112.4, "payments": 1020, "paid": 850, "back": 92.4},
			"months": [{"month": "2026-03", "kwh": 286, "part": "past"}, {"month": "2026-12", "kwh": 310, "part": "now"}]}}""")
		val p = Provider.of(json)
		val meter = p.meter!!
		assertEquals("r2", meter.last?.id)
		assertEquals(14101.2, meter.now!!, 1e-9)
		assertEquals(92.4, meter.year?.back!!, 1e-9)
		assertEquals(Triple("2026-12", 310.0, "now"), meter.months[1])
		assertEquals("03-01", p.yearFrom)
		assertEquals(33.0, p.changes.single().price!!, 1e-9)
		assertNull(Provider.of(Json.parseToJsonElement("""{"price": 31}""")).meter)
	}
}
