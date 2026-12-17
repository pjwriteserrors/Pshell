package dev.pshell.printer

import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.num
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import dev.pshell.printer.data.Notice
import dev.pshell.printer.data.Printer
import dev.pshell.printer.data.PrinterPlug
import dev.pshell.printer.data.PrinterState
import dev.pshell.printer.widget.Notify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PrinterTest {
	// ── printer ─────────────────────────────────────────────────────────────
	private val printerJson = """{"configured":true,"online":true,"status":"Printing","printing":true,"paused":false,"progress":0.63,
		"layer":88,"layers":140,"secondsLeft":4320,"printingTitle":"bracket_v3","printingJob":"j1","nozzle":219.6,"nozzleTarget":220,
		"bed":60,"bedTarget":60,"speed":2,"light":true,"camera":false,"cameraUrl":"http://10.0.0.5:18088/flv",
		"ace":{"loaded":0,"humidity":21,"temp":24,"drying":true,"dryTarget":55,"dryLeft":200,"dryDuration":240},
		"slots":[{"slot":0,"index":0,"type":"PLA","color":[255,153,113],"percent":80},{"slot":1,"index":1,"type":"PETG","color":[34,34,34],"percent":40},
			{"slot":2,"index":2,"type":"","color":[0,0,0],"percent":0}],
		"dryPresets":[{"label":"PLA","temp":45,"minutes":240}],
		"jobs":[{"id":"j1","title":"bracket_v3","printed":1,"status":"sent","filaments":[{"tool":0,"color":[255,0,0],"type":"PLA","grams":12}],"suggested":[{"tool":0,"slot":0}]},
			{"id":"j2","title":"hook_set","printed":0,"status":"","seconds":3600,"grams":20.4,
			 "filaments":[{"tool":0,"color":[255,0,0],"type":"PLA","grams":12},{"tool":1,"color":[0,0,0],"type":"PETG","grams":8}],
			 "suggested":[{"tool":0,"slot":0},{"tool":1,"slot":1}]}]}"""

	@Test
	fun printerSnapshot() {
		val p = PrinterState.of(parseJson(printerJson))!!
		assertTrue(p.printing)
		assertEquals(0, p.loaded)
		assertEquals(0xFFFF9971.toInt(), p.slots[0].colour)
		assertTrue(p.slots[2].empty)
		assertEquals("Standard", p.speedName)
		assertEquals("1 new · hook_set", p.jobsLine)
		assertEquals("55° · 3 h 20 left", p.dryLine)
		assertEquals("1 h 12", Printer.duration(p.secondsLeft))
		assertEquals("Layer 88 / 140 · nozzle 220° · bed 60°", Printer.detail(p))
		assertNull(PrinterState.of(null))
		assertNull(PrinterState.of(parseJson("null")))
	}

	@Test
	fun jobMapping() {
		val p = PrinterState.of(parseJson(printerJson))!!
		val job = p.jobs[1]
		val picks = Printer.picks(job, emptyMap())
		assertEquals(mapOf(0 to 0, 1 to 1), picks)
		assertTrue(Printer.ready(job, picks, p.slots))
		// an empty slot is no slot
		val moved = Printer.picks(job, mapOf(1 to 2))
		assertFalse(Printer.ready(job, moved, p.slots))
		val args = Printer.printArgs(job, picks)
		assertEquals("j2", args["id"].str)
		assertEquals(listOf(0.0 to 0.0, 1.0 to 1.0), args["mapping"].list.map { it["tool"].num to it["slot"].num })
		assertNotNull(job.suggested[1])
		// one spool, no ACE: no mapping
		assertTrue(Printer.printArgs(job, emptyMap())["mapping"].list.isEmpty())
	}

	@Test
	fun printerFromCoreAndPc() {
		val pc = PrinterState.of(parseJson(printerJson))!!
		// core's state as GET /api/smarthome has it: no jobs, no camera
		val server = PrinterState.of(parseJson("""{"configured":true,"online":true,"printing":true,"progress":0.7,"layer":90,"layers":140,
			"printingTitle":"bracket_v3","light":false,"ace":null,"slots":[],"dryPresets":[]}"""))!!
		assertTrue(server.jobs.isEmpty() && server.pc.isEmpty())
		// without a PC: core alone
		assertEquals(server, Printer.merge(server, null, "pc1"))
		// with one: core's state, the PC's jobs and camera
		val both = Printer.merge(server, pc, "pc1")!!
		assertEquals(90, both.layer)
		assertFalse(both.light)
		assertEquals(2, both.jobs.size)
		assertEquals("j1", both.printingJob)
		assertEquals("pc1", both.pc)
		assertTrue(server.copy(cameraUrl = "http://10.0.0.5:18088/flv").cameraShown)
		assertFalse(server.copy(cameraUrl = "http://10.0.0.5:18088/flv", online = false).cameraShown)
		assertFalse(server.cameraShown) // no cameraUrl yet
		// an older core: the PC's alone
		assertEquals(88, Printer.merge(null, pc, "pc1")!!.layer)
		assertNull(Printer.merge(null, null, "pc1"))
		// core does not know the printer, the PC does
		assertEquals(88, Printer.merge(server.copy(configured = false), pc, "pc1")!!.layer)
	}

	@Test
	fun plugAndNotices() {
		val plug = PrinterPlug.of(parseJson("""{"id":"p3","name":"Printer","host":"10.0.0.9","online":true,"on":true,"reading":{"power":4.2}}"""))!!
		assertEquals("p3", plug.id)
		assertEquals(4.2, plug.watts!!, 0.001)
		assertNull(PrinterPlug.of(parseJson("null")))
		assertEquals("print" to "load", Notify.target(Notice("n", 0.0, "spool_swap", "", "", "")))
		assertEquals("filament" to "", Notify.target(Notice("n", 0.0, "filament_low", "", "", "")))
		assertFalse("washer_done" in Notice.KINDS)
	}
}
