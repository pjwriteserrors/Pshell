package dev.pshell.smarthome

import dev.pshell.lib.core.get
import dev.pshell.lib.core.num
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import dev.pshell.smarthome.data.Filament
import dev.pshell.smarthome.data.FilamentState
import dev.pshell.smarthome.data.PrintRecord
import dev.pshell.smarthome.data.Swap
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class FilamentTest {
	// `GET /api/smarthome/filament` as pshell_core/filament.py answers it
	private val view = """
		{"spools": [
		  {"id": "sp_a", "material": "PLA Matte", "base": "PLA", "colour": "#2b2b33", "name": "Galaxy Black", "brand": "Elegoo", "net": 1000,
		   "left": 412.4, "tare": null, "price": 19.99, "profile": "Elegoo PLA Matte", "opened": "2026-11-01", "dried": null, "note": "",
		   "created": 1, "weighed": null, "log": [{"at": 1765800000000, "kind": "print", "grams": -18.2, "name": "Plant Label"},
		   {"at": 1765900000000, "kind": "print", "grams": -41, "name": "Vase · failed"}],
		   "percent": 0.412, "value": 8.24, "loaded": true, "low": false, "empty": false, "dry": false, "fits": ["Hook", "Coaster"]},
		  {"id": "sp_b", "material": "PLA", "base": "PLA", "colour": "#e9e2d0", "name": "Bone White", "brand": "Elegoo", "net": 1000,
		   "left": 86, "tare": 182, "price": 18, "opened": "2026-10-01", "dried": null, "log": [], "percent": 0.086, "value": 1.55,
		   "loaded": false, "low": true, "empty": false, "dry": false, "fits": []},
		  {"id": "sp_c", "material": "PETG", "base": "PETG", "colour": "#d8343a", "name": "Signal Red", "brand": "", "net": 1000,
		   "left": 640, "tare": 200, "price": 22, "opened": "2026-11-11", "dried": null, "log": [], "percent": 0.64, "value": 14.08,
		   "loaded": false, "low": false, "empty": false, "dry": true, "fits": []},
		  {"id": "sp_d", "material": "PLA", "base": "PLA", "colour": "#2b2b33", "name": "Galaxy Black", "brand": "Elegoo", "net": 1000,
		   "left": 1000, "tare": null, "price": 19.99, "opened": null, "dried": null, "log": [], "percent": 1, "value": 19.99,
		   "loaded": false, "low": false, "empty": false, "dry": false, "fits": ["Hook"]},
		  {"id": "sp_e", "material": "TPU", "base": "TPU", "colour": "#3c7fd6", "name": "", "brand": "", "net": 500,
		   "left": 0, "tare": 150, "price": 25, "opened": "2026-01-01", "dried": null, "log": [], "percent": 0, "value": 0,
		   "loaded": false, "low": false, "empty": true, "dry": false, "fits": []}
		 ],
		 "loaded": "sp_a", "brands": {"Elegoo": 182},
		 "settings": {"low": 100, "buffer": 15, "warn": 10, "pauseBy": "core", "kwh": 0.32, "plug": "", "dryDays": 30},
		 "stock": {"grams": 2138, "value": 43.86, "count": 4},
		 "plan": {"file": "desk.gcode", "name": "Desk Organizer", "layer": 309, "layers": 402, "grams": 160,
		   "segments": [{"spool": "sp_a", "from": 1, "to": 317}, {"spool": "sp_d", "from": 318, "to": 402}],
		   "swaps": [{"layer": 318, "seconds": 9000, "spool": "sp_d", "secondsAhead": 540, "at": 1765900540000, "done": false}],
		   "waiting": null, "started": 1765890000000, "pauseBy": "core"},
		 "prints": [
		   {"name": "Hook", "started": 1, "ended": 1765400000000, "result": "finished", "grams": 64, "spools": [{"spool": "sp_a", "grams": 64, "colour": "#2b2b33"}], "cost": 1.28, "kwh": 0.3, "power": 0.1},
		   {"name": "Vase", "started": 1, "ended": 1765500000000, "result": "failed", "grams": 41, "spools": [{"spool": "sp_a", "grams": 41, "colour": "#2b2b33"}], "cost": 0.82, "kwh": null, "power": null},
		   {"name": "Old", "started": 1, "ended": 1762000000000, "result": "finished", "grams": 100, "spools": [], "cost": 2, "kwh": null, "power": null}
		 ]}
	""".trimIndent()

	private val state = FilamentState.of(parseJson(view))!!

	@Test
	fun parsesTheView() {
		assertEquals(5, state.spools.size)
		val a = state.spool("sp_a")!!
		assertEquals("Galaxy Black", a.label)
		assertEquals(0xFF2B2B33.toInt(), a.colour)
		assertNull(a.tare)
		assertEquals("2026-11-01", a.opened)
		assertNull(a.dried)
		assertEquals(2, a.log.size)
		assertTrue(a.log[1].failed)
		assertFalse(a.log[0].failed)
		assertEquals(listOf("Hook", "Coaster"), a.fits)
		assertEquals(a, state.inPrinter)
		assertEquals(182.0, state.brands["Elegoo"]!!, 0.0)
		assertEquals(100.0, state.settings.low, 0.0)
		assertEquals(4, state.stock.count)
		assertEquals("TPU", state.spool("sp_e")!!.label)
	}

	@Test
	fun olderCoreOrNoise() {
		assertNull(FilamentState.of(null))
		assertNull(FilamentState.of(parseJson("{}")))
		assertNull(FilamentState.of(parseJson("[]")))
		val empty = FilamentState.of(parseJson("""{"spools": [], "loaded": "", "plan": null}"""))!!
		assertNull(empty.plan)
		assertNull(empty.inPrinter)
		assertEquals(30, empty.settings.dryDays)
	}

	@Test
	fun tareFromTheSpoolElseItsBrand() {
		assertEquals(182.0, state.tare(state.spool("sp_a")!!)!!, 0.0)
		assertEquals(200.0, state.tare(state.spool("sp_c")!!)!!, 0.0)
		assertEquals(150.0, state.tare(state.spool("sp_e")!!)!!, 0.0)
		assertEquals(86.0, Filament.left(268.0, 182.0), 0.0)
		assertEquals(0.0, Filament.left(100.0, 182.0), 0.0)
	}

	@Test
	fun labels() {
		assertEquals("sp_3fa9c01b2e", Filament.scanned("pshell:spool:sp_3fa9c01b2e"))
		assertEquals("sp_x", Filament.scanned("  pshell:spool:sp_x\n"))
		assertNull(Filament.scanned("pshell:spool:"))
		assertNull(Filament.scanned("https://example.org"))
		assertNull(Filament.scanned("pshell:spool:a b"))
		assertEquals("pshell:spool:sp_a", Filament.label("sp_a"))
	}

	@Test
	fun planCurrentAndNext() {
		val plan = state.plan!!
		assertEquals("sp_a", plan.current)
		assertEquals(318, plan.next!!.layer)
		assertEquals(540.0, Filament.secondsUntil(plan.next!!, 1765900000000)!!, 0.0)
		// without a time of day: what core said
		assertEquals(540.0, Filament.secondsUntil(plan.next!!.copy(at = null), 0)!!, 0.0)
		assertEquals("in 9 min", Filament.countdown(540.0))
		assertEquals("in 1 h 05", Filament.countdown(3900.0))
		assertEquals("now", Filament.countdown(20.0))
		assertEquals("", Filament.countdown(null))
		// a swap that waits is not the next one
		val waiting = Filament.plan(parseJson(view)["plan"]!!.let {
			parseJson(it.toString().replace("\"waiting\":null", "\"waiting\":{\"layer\":318,\"spool\":\"sp_d\",\"since\":5}"))
		})!!
		assertNotNull(waiting.waiting)
		assertEquals("sp_d", waiting.waiting!!.spool)
		assertNull(waiting.next)
		val past = plan.copy(layer = 320, swaps = plan.swaps.map { it.copy(done = true) })
		assertEquals("sp_d", past.current)
		assertNull(past.next)
	}

	@Test
	fun listLines() {
		val today = LocalDate.parse("2026-12-15")
		assertEquals("PLA Matte · fits 2 jobs", Filament.line(state.spool("sp_a")!!, today))
		assertEquals("PLA · low", Filament.line(state.spool("sp_b")!!, today))
		assertEquals("PETG · dry · open 34 d", Filament.line(state.spool("sp_c")!!, today))
		assertEquals("PLA · sealed", Filament.line(state.spool("sp_d")!!, today))
		assertEquals("TPU · empty", Filament.line(state.spool("sp_e")!!, today))
		assertEquals("PLA Matte", Filament.line(state.spool("sp_a")!!.copy(percent = 0.6), today))
	}

	@Test
	fun stockOrder() {
		assertEquals(listOf("sp_a", "sp_d", "sp_c", "sp_b", "sp_e"), Filament.stock(state.spools).map { it.id })
		assertEquals(listOf("sp_b"), Filament.stock(state.spools, lowOnly = true).map { it.id })
		// for a swap: the same colour and material first, never an empty one
		val like = state.spool("sp_a")!!
		assertEquals(listOf("sp_d", "sp_a", "sp_b", "sp_c"), Filament.candidates(state.spools, like).map { it.id })
	}

	@Test
	fun monthStats() {
		val zone = ZoneId.of("Europe/Berlin")
		val now = ZonedDateTime.of(2025, 12, 15, 12, 0, 0, 0, zone).toInstant().toEpochMilli()
		val m = Filament.month(state.prints, now, zone)
		assertEquals(2, m.prints)
		assertEquals(1.28 + 0.1 + 0.82, m.cost, 1e-9)
		assertEquals(105.0, m.grams, 0.0)
		assertEquals(41.0, m.waste, 0.0)
		assertEquals(0.1, m.power, 1e-9)
		val r = PrintRecord("x", 0, 0, "stopped", 1.0, emptyList(), 1.0, null, null)
		assertFalse(r.finished)
		assertEquals(1.0, r.total, 0.0)
	}

	@Test
	fun formsAndNumbers() {
		assertEquals(22.99, Filament.number("22,99")!!, 0.0)
		assertNull(Filament.number(""))
		assertNull(Filament.number("abc"))
		assertNull(Filament.number("-3"))
		val body = Filament.body(" PLA Silk ", 0xFF3F9A62.toInt(), "Forest Green", "Eryone", 1000.0, null, 22.99, "", count = 2)
		assertEquals("PLA Silk", body["material"].str)
		assertEquals("#3f9a62", body["colour"].str)
		assertEquals(2.0, body["count"].num!!, 0.0)
		assertNull(body["tare"])
		assertNull(body["left"])
		assertEquals("PLA", Filament.body("", 0, "", "", null, null, null, "")["material"].str)
		assertEquals("€22.99", Filament.price(22.99))
		assertEquals("€18", Filament.price(18.0))
		assertEquals("", Filament.price(0.0))
		assertEquals("3.1 kg", Filament.weight(3140.0))
		assertEquals("860 g", Filament.weight(860.4))
		assertEquals("21 Oct", Filament.shortDate("2026-10-21"))
		assertEquals("–", Filament.shortDate(null as String?))
	}

	@Test
	fun swapDefaults() {
		val swap = Swap(10, 0.0, "", false, null, null, false)
		assertNull(Filament.secondsUntil(swap, 0))
	}
}
