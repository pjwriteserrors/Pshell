package dev.pshell.zepp

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.time.ZoneId

/**
 * The decoding and the days and nights built from it, pinned to a real night
 * (2026-12-07, as the phone daemon on cogi holds it) and to what broke: the
 * unfinished session that made "1092 h" of sleep.
 */
class HealthTest {
	private val berlin = ZoneId.of("Europe/Berlin")
	// 2026-12-07 00:00 in Berlin; the record's "midnight" is that, the minutes count from the one before
	private val midnight = 1796598000L
	private val base = midnight - 86400

	/** the real night: [kind, from, to) minutes from going to bed */
	private val real = listOf(
		"light" to (0 to 12), "deep" to (12 to 20), "light" to (20 to 27), "deep" to (27 to 32), "light" to (32 to 46), "deep" to (46 to 67),
		"light" to (67 to 116), "deep" to (116 to 125), "light" to (125 to 155), "rem" to (155 to 186), "light" to (186 to 236), "deep" to (236 to 239),
		"light" to (239 to 282), "wake" to (282 to 283), "light" to (283 to 320), "rem" to (320 to 346), "light" to (346 to 375), "deep" to (375 to 394),
		"light" to (394 to 410), "rem" to (410 to 417), "light" to (417 to 453), "rem" to (453 to 463), "light" to (463 to 469),
	)
	private val codes = mapOf("light" to 4, "deep" to 5, "rem" to 8, "wake" to 7)

	/** A 594-byte record as the watch sends it. */
	private fun record(t: Long, startM: Int, endM: Int, stages: List<Pair<String, Pair<Int, Int>>>, sums: List<Int>, score: Int = 79, hr: Int = 57): ByteArray {
		val b = ByteBuffer.allocate(Fetcher.SLEEP_RECORD).order(ByteOrder.LITTLE_ENDIAN)
		b.putInt(0, t.toInt()).putInt(4, midnight.toInt()).putShort(0x0A, startM.toShort()).putShort(0x0C, endM.toShort())
		b.put(0x15, hr.toByte()).put(0x16, score.toByte()).put(0x54, stages.size.toByte())
		stages.forEachIndexed { n, (kind, range) ->
			b.putShort(0x56 + 5 * n, (startM + range.first).toShort()).putShort(0x58 + 5 * n, (startM + range.second - 1).toShort()).put(0x5A + 5 * n, codes[kind]!!.toByte())
		}
		b.putShort(0x24A, sums[0].toShort()).putShort(0x24C, sums[1].toShort()).putShort(0x24E, sums[2].toShort()).putShort(0x250, sums[3].toShort())
		return b.array()
	}

	// bed 00:13 → 1440 + 13 minutes after the base; wake 08:03 → the last minute is 1922
	private val realRecord get() = record(1796627100, 1453, 1922, real, listOf(74, 329, 65, 1))

	private fun store(now: Long = midnight + 20 * 3600) = HealthStore(null, berlin) { now }

	@Test
	fun theRealNightDecodesAsItWas() {
		val s = Fetcher.parse("sleep", 0, realRecord).single()
		assertEquals(1796598780L, s.getLong("bed"))
		assertEquals(1796626980L, s.getLong("wake"))
		val store = store()
		val dates = store.add("sleep", listOf(s))
		assertEquals(setOf("2026-12-07"), dates)
		val night = store.build(dates).second.single()
		assertEquals("2026-12-07", night.getString("date"))
		assertEquals(468, night.getInt("total"))
		assertEquals(65, night.getInt("deep")); assertEquals(329, night.getInt("light")); assertEquals(74, night.getInt("rem")); assertEquals(1, night.getInt("awake"))
		assertEquals(79, night.getInt("score")); assertEquals(57, night.getInt("avgHr"))
		assertTrue(night.getInt("total") < 24 * 60)
		// the stages add up to the sums
		val st = night.getJSONArray("stages")
		val sums = HashMap<String, Int>()
		for (i in 0 until st.length()) st.getJSONArray(i).let { sums[it.getString(0)] = (sums[it.getString(0)] ?: 0) + it.getInt(2) - it.getInt(1) }
		assertEquals(mapOf("light" to 329, "deep" to 65, "rem" to 74, "wake" to 1), sums)
		assertEquals(listOf("light", 0, 12), st.getJSONArray(0).let { listOf(it.getString(0), it.getInt(1), it.getInt(2)) })
		assertEquals(469, st.getJSONArray(st.length() - 1).getInt(2))
	}

	@Test
	fun anUnfinishedSessionIsNoNightOf1092Hours() {
		// the watch writes the record while the night goes on: no end yet, no sums
		val open = Fetcher.parse("sleep", 0, record(1796612000, 1453, 0xFFFF, real.take(10), listOf(0, 0, 0, 0))).single()
		assertTrue(open.optBoolean("incomplete"))
		val store = store()
		store.since["sleep"] = 1796500000
		assertTrue(store.add("sleep", listOf(open)).isEmpty())
		assertTrue(store.build(setOf("2026-12-07", "2027-01-21")).second.isEmpty())
		// it is asked for again, and then comes finished
		assertTrue(store.since["sleep"]!! <= 1796612000)
		store.add("sleep", Fetcher.parse("sleep", 0, realRecord))
		assertEquals(468, store.build(setOf("2026-12-07")).second.single().getInt("total"))
	}

	@Test
	fun anUnfinishedRecordTheWatchNeverClosesIsGivenUpAfter36Hours() {
		// the phone, 2026-12-10: a record of 2026-11-13 17:21 still open, since stuck there for four weeks
		val zombieAt = 1794586888L
		val zombie = record(zombieAt, 1453, 0xFFFF, emptyList(), listOf(0, 0, 0, 0))
		val store = store(1796627100L + 30 * 3600)
		store.since["sleep"] = zombieAt
		store.add("sleep", Fetcher.parse("sleep", 0, zombie + realRecord))
		assertEquals(1796627160L, store.since["sleep"])
		// only the zombie: past it all the same
		store.since["sleep"] = zombieAt
		store.add("sleep", Fetcher.parse("sleep", 0, zombie))
		assertEquals(zombieAt + 60, store.since["sleep"])
		// a night still open within 36 h holds since back, the old one does not
		val tonight = record(1796700000, 1453 + 1440, 0xFFFF, emptyList(), listOf(0, 0, 0, 0))
		val later = record(1796727100, 1453, 1922, real, listOf(74, 329, 65, 1))
		store.since["sleep"] = zombieAt
		store.add("sleep", Fetcher.parse("sleep", 0, zombie + tonight + later))
		assertEquals(1796700000L, store.since["sleep"])
		// read again from there: the same night once
		val dates = store.add("sleep", Fetcher.parse("sleep", 0, later))
		assertEquals(listOf(1796727100L), store.between("sleep", 0, Long.MAX_VALUE).map { it.getLong("t") })
		assertEquals(468, store.build(dates).second.single().getInt("total"))
	}

	@Test
	fun minutesWithoutAValueMoveSinceOnButNotOverTheLast36Hours() {
		val now = 1796610000L
		val store = store(now)
		val start = now - 28 * 86400
		store.since["stress"] = start
		val data = byteArrayOf(30, 40) + ByteArray(28 * 1440 - 2) { -1 }
		store.add("stress", Fetcher.parse("stress", start, data))
		assertEquals(start + 120, store.since["stress"])
		store.reached("stress", start + data.size * 60L)
		assertEquals(now - Fetcher.REREAD, store.since["stress"])
		store.reached("stress", start)
		assertEquals(now - Fetcher.REREAD, store.since["stress"])
		// read again over the window: each reading once
		repeat(2) { store.add("stress", Fetcher.parse("stress", now - Fetcher.REREAD, byteArrayOf(50) + ByteArray(10) { -1 })) }
		assertEquals(listOf(start, start + 60, now - Fetcher.REREAD), store.between("stress", 0, Long.MAX_VALUE).map { it.getLong("t") })
	}

	@Test
	fun theFetchGoesOnPastMinutesWithoutAValue() {
		val now = System.currentTimeMillis() / 1000 / 60 * 60
		val sent = ArrayList<ByteArray>()
		val got = ArrayList<String>()
		val reached = ArrayList<Pair<String, Long>>()
		var finished = false
		val f = Fetcher({ sent.add(it) }, { kind, _ -> got.add(kind) }, reached = { kind, until -> reached.add(kind to until) }) { finished = true }
		val from = now - 2 * 86400
		f.start(Fetcher.TYPES.keys.associateWith { from })
		val served = ArrayDeque(listOf(from to ByteArray(600) { -1 }, from + 600 * 60 to ByteArray(10) { 25 }))
		val asked = ArrayList<Long>()
		repeat(100) {
			if (finished) return@repeat
			val p = sent.last()
			val stress = p[1].toInt() == 0x13
			if (stress) asked.add(Fetcher.parseTime(p, 2))
			val (start, data) = (if (stress) served.removeFirstOrNull() else null) ?: (now to ByteArray(0))
			val len = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(data.size).array()
			f.onControl(byteArrayOf(0x10, 0x01, 0x01) + len + Fetcher.timeBytes(start))
			if (data.isNotEmpty()) {
				f.onData(byteArrayOf(0) + data)
				val crc = java.util.zip.CRC32().apply { update(data) }.value.toInt()
				f.onControl(byteArrayOf(0x10, 0x02, 0x01) + ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(crc).array())
			}
			f.onControl(byteArrayOf(0x10, 0x03, 0x01))
		}
		assertTrue(finished)
		assertEquals(listOf(from, from + 600 * 60, from + 610 * 60), asked)
		assertEquals(listOf("stress" to from + 600 * 60, "stress" to from + 610 * 60), reached)
		assertEquals(listOf("stress"), got)
	}

	@Test
	fun aStoredBogusNightIsDroppedOnLoad() {
		val file = java.io.File.createTempFile("health", ".json")
		file.writeText(JSONObject().put("nights", JSONObject()
			.put("2027-01-21", JSONObject().put("date", "2027-01-21").put("bed", 1796598780).put("wake", 1796598780 + 65536 * 60L).put("total", 65536))
			.put("2026-12-07", JSONObject().put("date", "2026-12-07").put("bed", 1796598780).put("wake", 1796626980).put("total", 468))).toString())
		val store = HealthStore(file, berlin) { midnight + 20 * 3600 }
		assertEquals(listOf("2026-12-07"), store.nights.keys.toList())
		file.delete()
	}

	@Test
	fun wrongSumsAreTakenFromTheStages() {
		// sums the record cannot hold (more than the session is long): counted from the stages instead
		val s = Fetcher.parse("sleep", 0, record(1796627100, 1453, 1922, real, listOf(4000, 9000, 65, 1))).single()
		assertEquals(74, s.getInt("rem")); assertEquals(329, s.getInt("light")); assertEquals(65, s.getInt("deep")); assertEquals(1, s.getInt("awake"))
	}

	@Test
	fun theSameSessionTwiceIsOneNight() {
		val store = store()
		store.add("sleep", Fetcher.parse("sleep", 0, record(1796627000, 1453, 1922, real, listOf(74, 329, 65, 1), score = 70)))
		store.add("sleep", Fetcher.parse("sleep", 0, realRecord))
		val nights = store.build(setOf("2026-12-07")).second
		assertEquals(1, nights.size)
		assertEquals(79, nights.single().getInt("score"))
	}

	@Test
	fun aNapIsKeptBesideTheNight() {
		val store = store()
		store.add("sleep", Fetcher.parse("sleep", 0, realRecord))
		// 14:00–14:20 the same day
		store.add("sleep", Fetcher.parse("sleep", 0, record(1796656000, 1440 + 14 * 60, 1440 + 14 * 60 + 19, listOf("light" to (0 to 20)), listOf(0, 20, 0, 0), score = 0)))
		val night = store.build(setOf("2026-12-07")).second.single()
		assertEquals(468, night.getInt("total"))
		val nap = night.getJSONArray("naps").getJSONArray(0)
		assertEquals(midnight + 14 * 3600, nap.getLong(0))
		assertEquals(20 * 60L, nap.getLong(1) - nap.getLong(0))
	}

	/** 8 bytes a minute: kind, intensity, steps, heart rate, ?, sleep, deep, rem */
	private fun minutes(vararg m: IntArray): ByteArray = m.flatMap { listOf(it[0], 30, it[1], it[2], 0, 0, 0, 0) }.map { it.toByte() }.toByteArray()

	@Test
	fun stepsOfADayAreTheMinutesSum() {
		val start = midnight + 17 * 3600
		val data = minutes(intArrayOf(1, 20, 80), intArrayOf(1, 112, 141), intArrayOf(115, 0, 0), intArrayOf(118, 0, 255), intArrayOf(1, 7, 90))
		val samples = Fetcher.parse("activity", start, data)
		val store = store()
		store.add("activity", samples)
		val day = store.build(setOf("2026-12-07")).first.single()
		assertEquals(139, day.getInt("steps"))
		assertEquals(141, day.getInt("max"))
		assertEquals(start + 60, day.getLong("maxAt"))
		assertEquals(3, day.getInt("worn"))
		// 17:00 is the 102nd ten-minute slot; 0 and 255 are no beat
		assertEquals(Math.round((80 + 141 + 90) / 3.0 * 10) / 10.0, day.getJSONArray("heart").getDouble(102), 0.01)
		assertEquals(144, day.getJSONArray("heart").length())
	}

	@Test
	fun heartMaxAndManualAndStressManualCount() {
		val store = store()
		val b = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN)
		b.putInt(0, (midnight + 3600 * 18).toInt()).put(4, 4).put(5, 152.toByte()).putInt(6, (midnight + 3600 * 19).toInt()).put(10, 4).put(11, 0)
		store.add("heart_max", Fetcher.parse("heart_max", 0, b.array()))
		val m = ByteBuffer.allocate(10).order(ByteOrder.LITTLE_ENDIAN)
		m.putInt(0, (midnight + 3600 * 9).toInt()).put(4, 41).putInt(5, (midnight + 3600 * 10).toInt()).put(9, 0xFF.toByte())
		store.add("stress_manual", Fetcher.parse("stress_manual", 0, m.array()))
		val day = store.buildDay("2026-12-07")!!
		assertEquals(152, day.getInt("max"))
		assertEquals(41, day.getInt("stressDay"))
		assertEquals(41.0, day.getJSONArray("stress").getDouble(9), 0.01)
	}

	@Test
	fun aDstDayHas25Hours() {
		// 2026-10-25: the clocks go back in Berlin
		val store = HealthStore(null, berlin) { 1793000000 }
		val start = java.time.LocalDate.parse("2026-10-25").atStartOfDay(berlin).toEpochSecond()
		val data = ByteArray(25 * 60 * 8) { if (it % 8 == 2) 1 else 0 }
		store.add("activity", Fetcher.parse("activity", start, data))
		val day = store.buildDay("2026-10-25")!!
		assertEquals(25 * 60, day.getInt("steps"))
		assertEquals(150, day.getJSONArray("heart").length())
		assertNull(store.buildDay("2026-10-26"))
	}

	@Test
	fun theFutureIsNeverBuilt() {
		val store = store()
		assertNull(store.buildDay("2026-12-08"))
		assertNull(store.buildNight("2026-12-08"))
		assertFalse(store.takeNight(JSONObject().put("date", "2026-12-09").put("bed", midnight + 2 * 86400).put("wake", midnight + 2 * 86400 + 3600).put("total", 60)))
	}

	@Test
	fun liveStepsCarryDistanceAndCalories() {
		val p = ByteArray(15)
		p[0] = 0x04; p[1] = 0x01
		ByteBuffer.wrap(p).order(ByteOrder.LITTLE_ENDIAN).putInt(3, 7240).putInt(7, 5210).putInt(11, 312)
		assertEquals(Triple(7240, 5210, 312), Steps.parse(p))
	}
}
