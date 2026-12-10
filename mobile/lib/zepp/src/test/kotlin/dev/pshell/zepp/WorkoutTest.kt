package dev.pshell.zepp

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId

/**
 * Workouts (0x05 summary, 0x06 track) and SpO₂ in sleep (0x26), from real-shaped
 * bytes – the same bytes and the same expected values as
 * scripts/amazfit/test_health.py (Workouts, SleepSpo2).
 */
class WorkoutTest {
	private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

	// a run (2026-12-06 10:00), a strength workout (2026-12-08 18:30) with its track, SpO₂ readings of the night of 2026-12-07
	private val RUN = hex(
		"00800a02763112120890c8d4d80628a1e1e69501308098edd90f1a040801100022050d33e3bb453a0808981510da14183e52" +
		"0a0d8ab0e13e15ec51b83e5a0f0d14ae2740150000404018572092366a0c08a84610d83628e82030bc1e820103089c039a01" +
		"0808940110b001185caa010f259a9959402d9a99993f308001382fb2011a0801120a687c9101a501ba01cf011a0a3eac02bc" +
		"05cc08f40332d202050d6666663f")
	private val STRENGTH = hex(
		"00801a04083410013a0608880e10880e82010308be019a010708701097011800aa010a250000f0402d66660640b2010f1800" +
		"18d80418840718ac0218001800")
	private val DETAIL = hex(
		"010c000000008882b456a2010000040400000100080300005f08032003610803140563080334086508033011000803e01568" +
		"0803ac26fa0803e02e6e0803187980021400000000000000000000000000000000000000001f09066400393000003081c800" +
		"0000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000" +
		"0000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000" +
		"0000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000" +
		"000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000f" +
		"220000000000000000000000000000000c0000e100ffffffffffffffffffffffffffff010c00000000206cb556a201000008" +
		"0370fe830803b80b850f220000000000000000000000000000000a0000ffffffffffffffffffffffffffffffff080100")
	private val SPO2_SLEEP = hex(
		"020cfa156b603c6161616161615a5a5a5a5a5a5050505050504000000000002c16166b5b3c6161616161615a5a5a5a5a5a50" +
		"50505050504000000000006a32166b613c6161616161615a5a5a5a5a5a5050505050504000000000005c40166bff3c616161" +
		"6161615a5a5a5a5a5a505050505050400000000000")
	// the Active 2 itself (2026-12-10, the first three records of the night of 2026-12-07): placeholders, no reading
	private val REAL_SPO2_SLEEP = hex(
		"027cf3156b6440646464646464636363636363000000000000400000000000c0fa156b644064646464646463636363636300" +
		"00000000004000000000000402166b6440646464646464636363636363000000000000400000000000")

	private val RUN_START = 1796547600L
	private val STRENGTH_START = 1796751000L
	// the same values scripts/amazfit/test_health.py expects
	private val RUN_WORKOUT = """{"t":1796547600,"end":1796550312,"duration":2712,"active":2650,"pause":62,"type":1,"kind":"outdoor_running","avgHr":148,"maxHr":176,"minHr":92,"distance":6012,"calories":412,"steps":6930,"stride":87,"cadence":157,"maxCadence":180,"pace":441,"bestPace":360,"zones":[62,300,700,1100,500,50],"zoneMax":[104,124,145,165,186,207],"aerobic":3.4,"anaerobic":1.2,"load":128,"vo2max":47,"ascent":42,"descent":39}"""
	private val STRENGTH_WORKOUT = """{"t":1796751000,"end":1796752800,"duration":1800,"active":1800,"type":52,"kind":"strength_training","auto":true,"avgHr":112,"maxHr":151,"calories":190,"zones":[0,600,900,300,0,0],"anaerobic":2.1}"""
	private val STRENGTH_TRACK = """{"t":1796751000,"hr":[[2,101],[6,104],[12,110],[31,128],[63,133]],"sets":[[12,22.5],[10,0]]}"""

	private val berlin = ZoneId.of("Europe/Berlin")
	private val bed = 1796598780L
	private fun store(now: Long = 1796900000L) = HealthStore(null, berlin) { now }

	/** JSON as plain values: whole numbers as Long, so 22.5 and 0 compare as Python's do */
	private fun plain(v: Any?): Any? = when (v) {
		is JSONObject -> v.keys().asSequence().associateWith { plain(v.get(it)) }
		is JSONArray -> (0 until v.length()).map { plain(v.get(it)) }
		is Number -> v.toDouble().let { if (it == Math.floor(it) && !it.isInfinite()) it.toLong() else it }
		else -> v
	}

	private fun assertJson(expected: String, actual: JSONObject?) = assertEquals(plain(JSONObject(expected)), plain(actual))

	@Test
	fun aRunReadsAsGadgetbridgeReadsIt() {
		assertJson(RUN_WORKOUT, Fetcher.parse("workout", RUN_START, RUN).single())
	}

	@Test
	fun aStrengthWorkoutWithItsTrack() {
		assertJson(STRENGTH_WORKOUT, Fetcher.parse("workout", STRENGTH_START, STRENGTH).single())
		// heart rate: zero and 250 dropped, the last of each second, one every 5 s; sets with their kg (none: 0)
		assertJson(STRENGTH_TRACK, Fetcher.parse("workout_detail", STRENGTH_START, DETAIL).single())
		val store = store()
		val dates = store.add("workout", Fetcher.parse("workout", STRENGTH_START, STRENGTH)) + store.add("workout_detail", Fetcher.parse("workout_detail", STRENGTH_START, DETAIL))
		assertEquals(setOf("2026-12-08"), dates)
		val w = store.build(dates).third.single()
		assertEquals(listOf(STRENGTH_START, STRENGTH_START + 1800, "2026-12-08", "strength_training"), listOf(w.getLong("start"), w.getLong("end"), w.getString("date"), w.getString("kind")))
		assertEquals(plain(JSONObject(STRENGTH_TRACK).get("hr")), plain(w.get("hr")))
		assertEquals(plain(JSONObject(STRENGTH_TRACK).get("sets")), plain(w.get("sets")))
		assertFalse(w.has("t"))
		assertEquals(w, store.workouts[STRENGTH_START.toString()])
		// the next summary is asked from its end
		assertEquals(STRENGTH_START + 1800, store.since["workout"])
	}

	@Test
	fun whatCannotBeReadIsPassedOver() {
		val broken = """{"t":1796547600,"broken":true}"""
		assertJson(broken, Fetcher.parse("workout", RUN_START, hex("0080ffff")).single())
		for (body in listOf("3a00", "3a020800", "1a020801")) assertJson(broken, Fetcher.parse("workout", RUN_START, hex("0080$body")).single())
		val store = store()
		store.since["workout"] = RUN_START - 3600
		assertTrue(store.add("workout", Fetcher.parse("workout", RUN_START, hex("0080ff"))).isEmpty())
		assertTrue(store.build(setOf("2026-12-06")).third.isEmpty())
		assertEquals(RUN_START + 60, store.since["workout"])
		// heart rate before any time
		assertTrue(Fetcher.parse("workout_detail", RUN_START, hex("0803000050")).isEmpty())
	}

	@Test
	fun aWorkoutBegunAndEndedInOneMinuteMovesSinceOn() {
		val w = JSONObject().put("t", RUN_START).put("end", RUN_START + 40).put("duration", 40)
		assertEquals(RUN_START + 100, Fetcher.nextSince("workout", listOf(w)))
		assertEquals(RUN_START + 2712, Fetcher.nextSince("workout", listOf(JSONObject(RUN_WORKOUT))))
	}

	@Test
	fun aWorkoutStillGoingIsFetchedAgain() {
		val now = RUN_START + 600
		val store = store(now)
		store.since["workout"] = RUN_START - 86400
		assertTrue(store.add("workout", Fetcher.parse("workout", RUN_START, RUN)).isEmpty())
		assertTrue(store.build(setOf("2026-12-06")).third.isEmpty())
		assertEquals(RUN_START - 86400, store.since["workout"])
	}

	@Test
	fun theSameWorkoutTwiceIsOne() {
		val store = store()
		store.add("workout", Fetcher.parse("workout", RUN_START, RUN))
		val dates = store.add("workout", Fetcher.parse("workout", RUN_START, RUN))
		val built = store.build(dates).third
		assertEquals(1, built.size)
		// from elsewhere: older news changes nothing, newer wins, a twin 20 s off is the same one
		val w = built.single()
		assertFalse(store.takeWorkout(JSONObject(w.toString()).put("calories", 1).put("at", w.getLong("at") - 10)))
		assertTrue(store.takeWorkout(JSONObject(w.toString()).put("calories", 420).put("at", w.getLong("at") + 10)))
		assertFalse(store.takeWorkout(JSONObject(w.toString()).put("start", RUN_START + 20).put("end", RUN_START + 2732)))
		assertEquals(listOf(RUN_START.toString()), store.workouts.keys.toList())
		assertEquals(420, store.workouts[RUN_START.toString()]!!.getInt("calories"))
		// impossible ones never
		assertFalse(store.takeWorkout(JSONObject(w.toString()).put("start", 1796600000).put("end", 1796600000 - 5).put("date", "2026-12-07")))
		assertFalse(store.takeWorkout(JSONObject(w.toString()).put("date", "2026-12-07")))
	}

	@Test
	fun aWorkoutLateOnTheDayTheClocksGoBack() {
		// 2026-10-25 23:30 (a 25 h day): midnight + 86 400 s would have put it on the 26th
		val start = java.time.LocalDateTime.of(2026, 10, 25, 23, 30).atZone(berlin).toEpochSecond()
		val store = store()
		assertEquals(setOf("2026-10-25"), store.add("workout", Fetcher.parse("workout", start, RUN)))
		val w = store.build(setOf("2026-10-25")).third.single()
		assertEquals("2026-10-25", w.getString("date")); assertEquals(start, w.getLong("start"))
		assertTrue(store.build(setOf("2026-10-26")).third.isEmpty())
	}

	@Test
	fun storedAndLoaded() {
		val file = java.io.File.createTempFile("health", ".json")
		val store = HealthStore(file, berlin) { 1796680000L }
		store.add("workout", Fetcher.parse("workout", RUN_START, RUN))
		store.build(setOf("2026-12-06"))
		store.save()
		val again = HealthStore(file, berlin) { 1796680000L }
		assertEquals(6012, again.workouts[RUN_START.toString()]!!.getInt("distance"))
		file.delete()
	}

	@Test
	fun theReadingsOfTheNight() {
		val samples = Fetcher.parse("spo2_sleep", 0, SPO2_SLEEP)
		// 0xFF is no reading
		assertEquals(listOf(bed + 3600 to 96, bed + 3 * 3600 to 91, bed + 5 * 3600 + 30 to 97), samples.map { it.getLong("t") to it.getInt("v") })
		val store = store()
		val night = JSONObject().put("t", 1796627000L).put("bed", bed).put("wake", 1796626980L).put("avgHr", 57).put("score", 79)
			.put("stages", JSONArray()).put("rem", 74).put("light", 329).put("deep", 65).put("awake", 1)
		val dates = store.add("sleep", listOf(night)) + store.add("spo2_sleep", samples)
		val built = store.build(dates).second.single()
		assertEquals(95, built.getInt("spo2")); assertEquals(91, built.getInt("spo2Min"))
		assertEquals(listOf(listOf(60L, 96L), listOf(180L, 91L), listOf(301L, 97L)), plain(built.getJSONArray("spo2Samples")))
		assertEquals(468, built.getInt("total"))
	}

	@Test
	fun aReadingBeforeMidnightRebuildsTheNightAfterIt() {
		val late = java.time.LocalDateTime.of(2026, 12, 6, 23, 30).atZone(berlin).toEpochSecond()
		assertEquals(setOf("2026-12-06", "2026-12-07"), store().add("spo2_sleep", listOf(JSONObject().put("t", late).put("v", 95))))
	}

	@Test
	fun theWatchsPlaceholdersAreNoReadings() {
		// the real bytes: spo2 100, high 100 ×6, low 99 ×6, no signal in any window
		assertEquals(91, REAL_SPO2_SLEEP.size)
		assertTrue(Fetcher.parse("spo2_sleep", 0, REAL_SPO2_SLEEP).isEmpty())
		val store = store()
		val night = JSONObject().put("t", 1796627000L).put("bed", bed).put("wake", 1796626980L).put("avgHr", 57).put("score", 79)
			.put("stages", JSONArray()).put("rem", 74).put("light", 329).put("deep", 65).put("awake", 1)
		val dates = store.add("sleep", listOf(night)) + store.add("spo2_sleep", (1..4).map { JSONObject().put("t", bed + 600L * it).put("v", 100) })
		assertFalse(store.build(dates).second.single().has("spo2"))
	}

	@Test
	fun thePlaceholdersKeptBeforeAreDroppedOnLoad() {
		val file = java.io.File.createTempFile("health", ".json")
		file.writeText("""{"kinds":{"spo2_sleep":[{"t":1796602380,"v":100}]},"since":{"spo2_sleep":1796610000},"nights":{"2026-12-07":
			{"date":"2026-12-07","bed":1796598780,"wake":1796626980,"total":468,"at":1796630000,"spo2":100,"spo2Min":100,"spo2Samples":[[45,100],[76,100]]},
			"2026-12-08":{"date":"2026-12-08","bed":1796685000,"wake":1796712000,"total":440,"spo2":95,"spo2Min":91,"spo2Samples":[[60,96],[180,91]]}}}""")
		val store = HealthStore(file, berlin) { 1796900000L }
		assertTrue(store.between("spo2_sleep", 0, Long.MAX_VALUE).isEmpty())
		assertFalse(store.nights["2026-12-07"]!!.has("spo2"))
		assertEquals(95, store.nights["2026-12-08"]!!.getInt("spo2"))
		assertEquals(setOf("2026-12-07"), store.stale)
		assertEquals(1796610000L, store.since["spo2_sleep"])
		// from sync too
		assertTrue(store.takeNight(JSONObject("""{"date":"2026-12-06","bed":1796512000,"wake":1796540000,"total":460,"at":1,"spo2":100,"spo2Samples":[[45,100]]}""")))
		assertFalse(store.nights["2026-12-06"]!!.has("spo2"))
		store.save()
		assertTrue(HealthStore(file, berlin) { 1796900000L }.stale.isEmpty())
		file.delete()
	}

	@Test
	fun noWorkoutsStillGetASince() {
		val store = store()
		store.noData("workout", RUN_START)
		store.noData("workout", RUN_START + 3600)
		assertEquals(RUN_START, store.since["workout"])
	}

	@Test
	fun otherShapesAreNotRead() {
		assertTrue(Fetcher.parse("spo2_sleep", 0, SPO2_SLEEP.copyOf(SPO2_SLEEP.size - 1)).isEmpty())
		assertTrue(Fetcher.parse("spo2_sleep", 0, byteArrayOf(1) + SPO2_SLEEP.copyOfRange(1, SPO2_SLEEP.size)).isEmpty())
	}

	@Test
	fun theFetchAsksTheTrackThenTheNextWorkout() {
		val sent = ArrayList<ByteArray>()
		val got = ArrayList<Pair<String, List<JSONObject>>>()
		var finished = false
		val nothing = ArrayList<Pair<String, Long>>()
		val f = Fetcher({ sent.add(it) }, { kind, samples -> got.add(kind to samples) }, { kind, since -> nothing.add(kind to since) }) { finished = true }
		f.start(Fetcher.TYPES.keys.associateWith { RUN_START - 86400 })
		val served = hashMapOf(0x05 to (STRENGTH_START to STRENGTH), 0x06 to (STRENGTH_START to DETAIL))
		val asked = ArrayList<Pair<Int, Long>>()
		repeat(100) {
			if (finished) return@repeat
			val p = sent.last()
			assertEquals(1, p[0].toInt())
			val code = p[1].toInt()
			asked.add(code to Fetcher.parseTime(p, 2))
			val (start, data) = served.remove(code) ?: (0L to ByteArray(0))
			val len = java.nio.ByteBuffer.allocate(4).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(data.size).array()
			f.onControl(byteArrayOf(0x10, 0x01, 0x01) + len + Fetcher.timeBytes(if (start != 0L) start else RUN_START))
			if (data.isNotEmpty()) {
				assertArrayEquals(byteArrayOf(0x02), sent.last())
				f.onData(byteArrayOf(0) + data)
				val crc = java.util.zip.CRC32().apply { update(data) }.value.toInt()
				f.onControl(byteArrayOf(0x10, 0x02, 0x01) + java.nio.ByteBuffer.allocate(4).order(java.nio.ByteOrder.LITTLE_ENDIAN).putInt(crc).array())
			}
			assertArrayEquals(byteArrayOf(0x03, 0x09), sent.last())
			f.onControl(byteArrayOf(0x10, 0x03, 0x01))
		}
		assertTrue(finished)
		assertEquals(listOf(0x05 to RUN_START - 86400, 0x06 to STRENGTH_START, 0x05 to STRENGTH_START + 1800), asked.takeLast(3))
		assertTrue((0x26 to RUN_START - 86400) in asked)
		assertEquals(listOf("workout", "workout_detail"), got.map { it.first })
		assertJson(STRENGTH_TRACK, got[1].second.single())
		// a kind without data is told, with where it was asked from; the workout's later empty round is not
		assertTrue(("spo2" to RUN_START - 86400) in nothing)
		assertFalse(nothing.any { it.first == "workout" })
	}
}
