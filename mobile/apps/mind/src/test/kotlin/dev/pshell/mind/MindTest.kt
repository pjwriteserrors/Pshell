package dev.pshell.mind

import dev.pshell.lib.core.parseJson
import dev.pshell.mind.crypto.Recovery
import dev.pshell.mind.crypto.Seal
import dev.pshell.mind.data.CheckIn
import dev.pshell.mind.data.DayFacts
import dev.pshell.mind.data.Entry
import dev.pshell.mind.data.Feel
import dev.pshell.mind.data.MindPrefs
import dev.pshell.mind.data.Patterns
import dev.pshell.mind.data.Slot
import dev.pshell.mind.data.Sources
import dev.pshell.mind.data.Thought
import dev.pshell.mind.data.dailyMood
import dev.pshell.mind.data.json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

class MindTest {
	private val zone = ZoneId.of("Europe/Berlin")
	private val table by lazy {
		generateSequence(File("").absoluteFile) { it.parentFile }.map { File(it, "scripts/sync/words.txt") }.first { it.exists() }
			.readText().split(Regex("\\s+")).filter { it.isNotEmpty() }
	}

	@Test
	fun sealedOnlyOpensForItsRecordAndKey() {
		val key = Seal.keyOf(Seal.newSeed())
		val (n, c) = Seal.seal("hello".toByteArray(), "ci:1", key)
		assertEquals("hello", String(Seal.open(n, c, "ci:1", key)!!))
		assertNull(Seal.open(n, c, "ci:2", key))
		assertNull(Seal.open(n, c, "ci:1", Seal.keyOf(Seal.newSeed())))
		assertTrue(!c.contains("hello"))
	}

	@Test
	fun recoveryWordsGoBothWays() {
		assertEquals(256, table.size)
		val seed = Seal.newSeed()
		val words = Recovery.words(table, seed)
		assertEquals(Seal.SEED, words.size)
		assertArrayEquals(seed, Recovery.parse(table, words.joinToString(" ").uppercase()))
		assertArrayEquals(seed, Recovery.parse(table, "  " + words.joinToString(",\n") + " "))
		assertNull(Recovery.parse(table, words.drop(1).joinToString(" ")))
		assertNull(Recovery.parse(table, (words.drop(1) + "notaword").joinToString(" ")))
		assertEquals(Seal.keyOf(seed).toList(), Seal.keyOf(Recovery.parse(table, words.joinToString(" "))!!).toList())
	}

	@Test
	fun entriesSurviveTheirFields() {
		val c = CheckIn("ci:a", 1_765_000_000_000, Slot.Evening, 4, 2, 3, 0, listOf("Tired"), listOf("Work"), "note")
		assertEquals(c, Entry.of(c.id, parseJson(json(c.fields()).toString()) as JsonObject))
		val t = Thought("th:a", 5, "s", "t", listOf(Feel("Anxious", 70, 40)), "f", "a", "b")
		assertEquals(t, Entry.of(t.id, parseJson(json(t.fields()).toString()) as JsonObject))
		val p = MindPrefs(listOf("Numb"), listOf("Family"), setOf("calendar", "health.food"), true)
		assertEquals(p, MindPrefs.of(parseJson(json(p.fields()).toString()) as JsonObject))
		assertTrue(!p.reads("calendar.events"))
		assertTrue(!p.reads("health.food"))
		assertTrue(p.reads("health.screen"))
	}

	@Test
	fun slotFollowsTheTime() {
		val morning = LocalDate.of(2026, 12, 12).atTime(9, 0).atZone(zone).toInstant().toEpochMilli()
		val evening = LocalDate.of(2026, 12, 12).atTime(21, 0).atZone(zone).toInstant().toEpochMilli()
		assertEquals(Slot.Morning, Slot.of(morning, zone))
		assertEquals(Slot.Evening, Slot.of(evening, zone))
	}

	@Test
	fun shortNightsShowAsAPattern() {
		val start = LocalDate.of(2026, 9, 1)
		val moods = HashMap<LocalDate, Double>()
		val facts = HashMap<LocalDate, DayFacts>()
		for (i in 0 until 60) {
			val day = start.plusDays(i.toLong())
			val short = i % 3 == 0
			facts[day] = DayFacts(sleepMin = if (short) 320 else 450, steps = 6000 + (i % 5) * 1000)
			moods[day] = if (short) 2.0 else 3.5
		}
		val patterns = Patterns.compute(moods, facts, emptyMap(), start)
		val sleep = patterns.first { it.factor.key == "sleep" }
		assertEquals(-1.5, sleep.effect, 1e-9)
		assertEquals(20, sleep.days)
		assertEquals("sleep", patterns.first().factor.key)
		val buckets = Patterns.buckets(sleep.factor, moods, facts, start)
		assertEquals(2.0, buckets.first { it.first.label == "5–6" }.second!!, 1e-9)
		assertEquals(3.5, buckets.first { it.first.label == "7–8" }.second!!, 1e-9)
		val hint = Patterns.hint(patterns, DayFacts(sleepMin = 340), Patterns.thresholds(facts))
		assertNotNull(hint)
		assertEquals("5 h 40 min sleep · on short nights your mood is 1.5 lower", hint!!.second)
	}

	@Test
	fun factsComeFromTheOtherApps() {
		fun o(vararg pairs: Pair<String, Any?>) = json(mapOf(*pairs)) as JsonObject
		val health = mapOf(
			"wn:2026-12-08" to o("date" to "2026-12-08", "total" to 312),
			"wd:2026-12-08" to o("date" to "2026-12-08", "steps" to 4210, "hrv" to 38, "stressDay" to 61),
			"h:1765180800000" to o("date" to "2026-12-08", "strength" to 3),
			"wd:2026-12-07" to o("date" to "2026-12-07", "steps" to 9000),
		)
		val screen = mapOf("st:cogi:2026-12-08" to o("day" to "2026-12-08", "seconds" to 10_000), "st:iseeu:2026-12-08" to o("day" to "2026-12-08", "seconds" to 12_200))
		val noon = LocalDate.of(2026, 12, 8).atTime(12, 0).atZone(zone).toInstant().toEpochMilli()
		val training = mapOf("ate:$noon" to o("nutrients" to mapOf("kcal" to 640.0)))
		val events = o("2026-12-08" to 6)
		val facts = Sources.build(health, screen, training, events, MindPrefs(off = emptySet()), zone)
		val day = facts[LocalDate.of(2026, 12, 8)]!!
		assertEquals(312, day.sleepMin)
		assertEquals(4210, day.steps)
		assertEquals(38, day.hrv)
		assertEquals(61, day.stress)
		assertEquals(true, day.headache)
		assertEquals(22_200L, day.screenSec)
		assertEquals(6, day.events)
		assertEquals(640.0, day.kcal!!, 1e-9)
		assertEquals(false, facts[LocalDate.of(2026, 12, 7)]!!.headache)
		val none = Sources.build(health, screen, training, events, MindPrefs(off = setOf("watch", "calendar")), zone)[LocalDate.of(2026, 12, 8)]!!
		assertNull(none.sleepMin)
		assertNull(none.events)
		assertEquals(true, none.headache)
	}

	@Test
	fun dailyMoodIsTheMeanOfTheDay() {
		val at = LocalDate.of(2026, 12, 12).atTime(9, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
		val moods = dailyMood(listOf(CheckIn("a", at, Slot.Morning, 2), CheckIn("b", at + 3_600_000 * 11, Slot.Evening, 4)))
		assertEquals(3.0, moods[LocalDate.of(2026, 12, 12)]!!, 1e-9)
	}
}
