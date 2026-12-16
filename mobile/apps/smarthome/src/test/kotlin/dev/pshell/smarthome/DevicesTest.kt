package dev.pshell.smarthome

import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.num
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import dev.pshell.smarthome.data.DevEntities
import dev.pshell.smarthome.data.Printer
import dev.pshell.smarthome.data.PrinterState
import dev.pshell.smarthome.data.VacAction
import dev.pshell.smarthome.data.VacBox
import dev.pshell.smarthome.data.VacMap
import dev.pshell.smarthome.data.VacTool
import dev.pshell.smarthome.data.Vacuum
import dev.pshell.smarthome.data.Washer
import dev.pshell.smarthome.data.WasherInfo
import dev.pshell.smarthome.data.WasherPreset
import dev.pshell.smarthome.data.WasherPrograms
import dev.pshell.smarthome.data.WasherRun
import dev.pshell.smarthome.data.WasherSetup
import dev.pshell.smarthome.data.WasherState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DevicesTest {
	// ── washer ──────────────────────────────────────────────────────────────
	private val options = listOf(
		"resistant_cotton", "iot_wash_rapid_14", "iot_wash_rapid_30", "iot_wash_rapid_44", "iot_wash_rapid_44_steam", "eco_40_60",
		"synthetic_and_colored", "synthetic_and_coloured", "iot_wash_quick_drum_cleaner", "wool", "iot_wash_mix_xl",
	)

	@Test
	fun programsFoldIntoFamilies() {
		val p = WasherPrograms.of(options)
		val rapid = p.fams.getValue("rapid")
		assertEquals(listOf("14", "30", "44"), rapid.lens)
		assertTrue(rapid.steam)
		assertEquals("quick", rapid.cat)
		assertEquals("iot_wash_rapid_44_steam", p.keyFor("rapid", "44", true))
		assertEquals("iot_wash_rapid_44", p.keyFor("rapid", "44", false))
		assertEquals("iot_wash_rapid_30", p.keyFor("rapid", "30", true))
		assertTrue(p.steamOk("rapid", "44"))
		assertFalse(p.steamOk("rapid", "30"))
		// eco 40–60 stays whole, the twins colored/coloured are one family with the first key
		assertEquals("Eco 40–60", p.fams.getValue("eco_40_60").name)
		assertEquals("synthetic_and_colored", p.fams.getValue("synthetic_and_coloured").keys[""])
		assertEquals("steps", p.fams.getValue("quick_drum_cleaner").cat)
		assertEquals("Drum clean", p.nameOf("iot_wash_quick_drum_cleaner"))
		assertEquals("Rapid 30′", p.nameOf("iot_wash_rapid_30"))
		assertEquals(listOf("xl"), p.fams.getValue("mix").lens)
		assertEquals("Cotton", p.nameOf("resistant_cotton"))
	}

	@Test
	fun phasesOfThePhaseSensor() {
		assertEquals(0, Washer.phaseKind("2"))
		assertEquals(1, Washer.phaseKind("17"))
		assertEquals(2, Washer.phaseKind("11.0"))
		assertNull(Washer.phaseKind("0"))
		assertNull(Washer.phaseKind("unknown"))
	}

	@Test
	fun durationsFromRunsOrAGuess() {
		val p = WasherPrograms.of(options)
		val runs = listOf(
			WasherRun(100, 200, "resistant_cotton", listOf(100, 20, 10), "40", 1200),
			WasherRun(300, 400, "resistant_cotton", listOf(110, 22, 12), "40", 1200),
		)
		assertEquals(listOf(105, 21, 11), Washer.known(runs, "resistant_cotton"))
		val cotton = WasherSetup(fam = "resistant_cotton", temp = "90", prewash = 1)
		// its own runs win over options
		assertEquals(listOf(105, 21, 11), Washer.plan(cotton, p, runs))
		// a guess: 30 min rapid split 62/24/14 %, then the options
		val rapid = WasherSetup(fam = "rapid", len = "30", rinse = 2, anticrease = 1, temp = "30")
		assertEquals(listOf(19, 7 + 16, 4 + 4), Washer.plan(rapid, p, emptyList()))
		assertEquals(listOf(40, 10, 5), Washer.plan(WasherSetup(fam = "quick_drum_cleaner"), p, emptyList()))
		assertEquals(208, Washer.plan(WasherSetup(fam = "eco_40_60"), p, emptyList()).sum())
		assertEquals("2 h 51", Washer.minutes(171))
		assertEquals("42 min", Washer.minutes(42))
	}

	@Test
	fun startBodyCarriesHonsParameters() {
		val p = WasherPrograms.of(options)
		val setup = WasherSetup(fam = "rapid", len = "44", steam = true, temp = "40", spin = "800", soil = 2, delay = 90, prewash = 1, rinse = 2, goodnight = 1)
		val body = setup.startBody(p)!!
		assertEquals("iot_wash_rapid_44_steam", body["program"].str)
		val o = body["options"]
		assertEquals(40.0, o["temp"].num)
		assertEquals(800.0, o["spinSpeed"].num)
		assertEquals(2.0, o["dirtyLevel"].num)
		assertEquals(90.0, o["delayTime"].num)
		assertEquals(1.0, o["extraRinse1"].num)
		assertEquals(1.0, o["extraRinse2"].num)
		assertEquals(0.0, o["extraRinse3"].num)
		assertEquals(1.0, o["goodNight"].num)
		assertNull(WasherSetup(fam = "nothing").startBody(p))
	}

	@Test
	fun presetsRoundTrip() {
		val p = WasherPrograms.of(options)
		val setup = WasherSetup(fam = "rapid", len = "30", temp = "40", spin = "1200", soil = 2, rinse = 3, anticrease = 1)
		val preset = setup.preset(p, "p1", "Gym clothes")
		val body = WasherPreset.body(listOf(preset))
		val back = body["presets"].list.map(WasherPreset::of)
		assertEquals(listOf(preset), back)
		assertEquals("iot_wash_rapid_30", back[0].program)
		assertEquals(preset, setup.matching(p, back))
		assertNull(setup.copy(temp = "60").matching(p, back))
		val again = WasherSetup.of(back[0], p)!!
		assertEquals(setup, again)
		assertNull(WasherSetup.of(preset.copy(program = "gone"), p))
	}

	@Test
	fun washerFromCore() {
		val json = parseJson(
			"""{"node":{"view":{"name":"Washing Machine"}},"roles":{"program":"select_2","spin":"select","temp":"select_3","mode":"sensor.mode",
			"phase":"sensor.program_phase","remote":"binary_sensor.remote_control","remaining":"sensor.remaining_time"},
			"entities":{"select_2":{"id":"select.washing_machine_2","s":"iot_wash_rapid_30","a":{"options":${options.joinToString(",", "[", "]") { "\"$it\"" }}}},
			"select":{"id":"select.washing_machine","s":"800","a":{"options":["0","1200","1600","400","800"]}},
			"select_3":{"id":"select.washing_machine_3","s":"40","a":{"options":["0","20","30","40","60","90"]}},
			"sensor.mode":{"id":"sensor.washing_machine_mode","s":"1","a":{}},
			"sensor.program_phase":{"id":"sensor.washing_machine_program_phase","s":"0","a":{}},
			"binary_sensor.remote_control":{"id":"binary_sensor.washing_machine_remote_control","s":"off","a":{}},
			"number.prewash":{"id":"number.washing_machine_prewash","s":"1","a":{"min":0,"max":1}},
			"sensor.water":{"id":"sensor.washing_machine_water_current","s":"38","a":{"unit_of_measurement":"L"}}},
			"presets":[{"id":"p1","name":"Quick","program":"iot_wash_rapid_30","temp":"30","spin":"800","soil":1}],
			"runs":[{"start":1,"end":2,"program":"resistant_cotton","phases":[10,5,3],"temp":"40","spin":1200}]}""",
		)
		val w = WasherInfo.of(json)
		assertEquals(WasherState.Ready, w.state)
		assertEquals(false, w.remote)
		assertTrue(w.locked)
		assertEquals(listOf("0", "400", "800", "1200", "1600"), w.spins)
		val now = w.setupNow()
		assertEquals("rapid", now.fam)
		assertEquals("30", now.len)
		assertEquals("40", now.temp)
		assertEquals("800", now.spin)
		assertEquals(1, now.prewash)
		assertEquals("38", w.meter("l")?.s)
		// a change of event hass reaches its entity by id
		val moved = w.entities.merge(parseJson("""{"states":{"sensor.washing_machine_mode":{"s":"2","a":{}},"sensor.other":{"s":"x"}}}""")["states"])!!
		assertEquals(WasherState.Running, w.copy(entities = moved).state)
		assertNull(w.entities.merge(parseJson("""{"sensor.other":{"s":"x"}}""")))
		assertEquals(18, w.runs[0].minutes)
	}

	// ── vacuum ──────────────────────────────────────────────────────────────
	private val mapJson = """{"map":{"pixel":5,"size":[2000,1000],"bounds":[10,20,40,50],"walls":[10,20,30],
		"rooms":[{"id":1,"name":"Kitchen","runs":[10,20,10,10,21,10],"order":2},{"id":2,"name":"Bath","runs":[30,20,5],"order":1,"label":[32,20]}],
		"robot":{"x":12,"y":21,"a":90},"charger":{"x":11,"y":22},"path":[[1,2,3,4]],"obstacles":[{"x":3,"y":4,"type":"shoe","ignored":false}],
		"zones":[],"version":"v1"}}"""

	@Test
	fun mapRunsAndRooms() {
		val map = VacMap.of(parseJson(mapJson))!!
		assertEquals(2, map.rooms[0].runs.size)
		assertEquals(10, map.rooms[0].runs[1].length)
		assertEquals(21, map.rooms[0].runs[1].y)
		assertEquals(15f to 21f, map.rooms[0].labelAt)
		assertEquals(32f to 20f, map.rooms[1].labelAt)
		assertEquals(1, map.roomAt(12.5f, 21.3f)?.id)
		assertEquals(2, map.roomAt(31f, 20.5f)?.id)
		assertNull(map.roomAt(0f, 0f))
		assertEquals(listOf(2, 1), map.ordered.map { it.id })
		assertEquals(VacBox(2f, 12f, 46f, 46f), map.box())
		assertEquals(1, map.walls.size)
	}

	@Test
	fun pixelsAndRobotMillimetres() {
		val map = VacMap.of(parseJson(mapJson))!!
		// mm = ((x·pixel − size/2)·10, (size/2 − y·pixel)·10)
		assertEquals(-9000 to 4000, map.toRobot(20f, 20f))
		val (x, y) = map.fromRobot(-9000.0, 4000.0)
		assertEquals(20f, x, 0.001f)
		assertEquals(20f, y, 0.001f)
		val zone = Vacuum.zoneData(map, VacBox.between(30f, 30f, 20f, 20f), 2)
		assertEquals(listOf(-9000.0, 3500.0, -8500.0, 4000.0), zone["zone"].list.map { it.num })
		assertEquals(2.0, zone["repeats"].num)
		assertEquals(-9000.0, Vacuum.gotoData(map, 20f, 20f)["x"].num)
	}

	@Test
	fun roomOrderAndSegments() {
		var order = emptyList<Int>()
		order = Vacuum.toggle(order, 3)
		order = Vacuum.toggle(order, 1)
		order = Vacuum.toggle(order, 5)
		order = Vacuum.toggle(order, 1)
		assertEquals(listOf(3, 5), order)
		val data = Vacuum.segmentData(order, 7)
		assertEquals(listOf(3.0, 5.0), data["segments"].list.map { it.num })
		assertEquals(3.0, data["repeats"].num)
		assertEquals("2 rooms", Vacuum.mainAction("docked", VacTool.Rooms, 2, false, false).third)
		assertEquals("All", Vacuum.mainAction("docked", VacTool.Zone, 2, false, false).third)
		assertEquals("Zone", Vacuum.mainAction("idle", VacTool.Zone, 0, true, false).third)
		assertEquals(VacAction.Resume, Vacuum.mainAction("paused", VacTool.Rooms, 0, false, false).first)
		assertEquals(VacAction.Stop, Vacuum.mainAction("cleaning", VacTool.Rooms, 0, false, false).first)
	}

	@Test
	fun vacuumStateAndHistory() {
		val e = DevEntities.of(parseJson(
			"""{"vacuum":{"id":"vacuum.connor","s":"docked","a":{"cleaning_sequence":[2,1]}},
			"sensor.battery_level":{"id":"sensor.connor_battery_level","s":"80","a":{}},
			"sensor.cleaning_history":{"id":"sensor.connor_cleaning_history","s":"x","a":{
				"a":{"timestamp":1000,"cleaning_time":"38","cleaned_area":"42","completed":true},
				"b":{"timestamp":500,"cleaning_time":10,"cleaned_area":5,"completed":false}}},
			"sensor.clean_water_tank_status":{"id":"sensor.connor_clean_water_tank_status","s":"installed","a":{}}}""",
		))
		assertEquals("docked", Vacuum.phase(e))
		assertEquals("remote", Vacuum.phase(e, remote = true))
		assertEquals("battery_80", Vacuum.batteryIcon(e.num("sensor.battery_level"), false))
		val runs = Vacuum.history(e)
		assertEquals(listOf(500_000L, 1_000_000L), runs.map { it.at })
		assertEquals("Today · 42 m² · 38 min", Vacuum.runLine(runs[1], 1_000_000L))
		assertEquals("In" to null, Vacuum.level(e, "sensor.clean_water_tank_status"))
		assertEquals("Both", Vacuum.word("sweeping_and_mopping"))
		assertEquals("Mop after", Vacuum.word("mopping_after_sweeping"))
		assertEquals("Some thing", Vacuum.word("some_thing"))
		val map = VacMap.of(parseJson(mapJson))!!
		assertEquals(listOf(2, 1), Vacuum.ownOrder(e, map))
		assertEquals("offline", Vacuum.phase(DevEntities.Empty))
	}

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
	fun withoutAce() {
		val p = PrinterState.of(parseJson("""{"slots":[{"slot":100,"index":0,"type":"PLA","color":[175,175,175],"percent":0,"direct":true}],"jobs":[
			{"id":"a","filaments":[{"tool":0}],"suggested":[{"tool":0,"slot":100}]},
			{"id":"b","filaments":[{"tool":0},{"tool":1}],"suggested":[{"tool":0,"slot":100},{"tool":1,"slot":100}]}]}"""))!!
		assertFalse(p.hasAce)
		assertTrue(Printer.ready(p.jobs[0], Printer.picks(p.jobs[0], emptyMap()), p.slots))
		// two filaments need the ACE
		assertFalse(Printer.ready(p.jobs[1], Printer.picks(p.jobs[1], emptyMap()), p.slots))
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
}

class ScheduleChipsTest {
	@org.junit.Test
	fun `a plug's schedule shows as chips`() {
		val chips = dev.pshell.smarthome.ui.scheduleChips(dev.pshell.smarthome.data.Schedule(120, "23:00", 2000.0)).map { it.second }
		org.junit.Assert.assertEquals(listOf("Off after 2 h", "Off at 23:00", "Above 2000 W"), chips)
		org.junit.Assert.assertTrue(dev.pshell.smarthome.ui.scheduleChips(dev.pshell.smarthome.data.Schedule.None).isEmpty())
	}
}
