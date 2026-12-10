package dev.pshell.health.train

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class TrainerTest {
	private val lib = TestData.library
	// Wednesday
	private val today = LocalDate.parse("2026-12-09")
	private val now = today.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli() + 7 * 3_600_000L
	private val profile = mapOf(
		"sex" to "female", "born" to "1994", "weight" to 62.1, "height" to 168, "equipment" to listOf("dumbbells:2-12", "bench"),
		"goal" to "fit", "days" to 4, "minutes" to 35, "limits" to listOf("knee-left"), "features" to mapOf("cards" to false),
	)

	private fun trainer(records: Map<String, Fields>, at: Long = now) = Trainer(lib, records, emptyMap(), today, ZoneOffset.UTC, at, "ev")

	private fun start(): Map<String, Fields> {
		val records = mapOf("profile" to TestData.fields(profile))
		return TestData.apply(records, trainer(records).rebuild())
	}

	@Test
	fun firstPlanAndLevels() {
		val records = start()
		assertNotNull(records["plan"])
		assertNotNull(records["levels"])
		val t = trainer(records)
		assertEquals(4, t.plan!!.split.size)
		val today = t.today()
		assertEquals("Legs and core", today.name)
		assertFalse(today.rest)
		assertTrue(today.items.isNotEmpty())
		assertTrue(today.items.none { "lunge" in it.name.lowercase() })
	}

	@Test
	fun feelingChangesTodayAndCanBeKept() {
		var records = start()
		val (decision, puts) = trainer(records).feel(setOf(Tags.LITTLE_TIME), emptySet(), Vitals(sleep = 450))
		assertEquals("today", decision.change)
		records = TestData.apply(records, puts)
		val short = trainer(records).today()
		assertTrue(short.reasons.contains(decision.what))
		val full = trainer(records).let { t -> t.plan!!.day(today)!! }
		assertTrue(short.items.size < full.exercises.size)
		records = TestData.apply(records, trainer(records).keepAnyway())
		val kept = trainer(records).today()
		assertEquals(full.exercises.size, kept.items.size)
		assertTrue(records.values.any { it["undone"]?.toString() == "true" })
	}

	@Test
	fun aSessionGivesPoints() {
		var records = start()
		val t = trainer(records)
		val day = t.plan!!.day(today)!!
		val (puts, _) = t.finish(now, TestData.session(day))
		records = TestData.apply(records, puts)
		val after = trainer(records)
		assertTrue(after.levels.of(Group.LEGS).points > t.levels.of(Group.LEGS).points)
		assertEquals(today.toString(), after.levels.of(Group.LEGS).last)
		assertTrue(after.weekPoints() > 0)
	}

	@Test
	fun undoBringsThePlanBack() {
		var records = start()
		val first = trainer(records).plan!!
		records = TestData.apply(records, mapOf("profile" to mapOf("days" to 2)).map { Put(TRAINING, it.key, it.value) })
		records = TestData.apply(records, trainer(records, now + 1).rebuild("Days changed"))
		assertEquals(2, trainer(records).plan!!.split.size)
		val change = trainer(records).changes.single()
		records = TestData.apply(records, trainer(records).undo(change.id))
		val back = trainer(records).plan!!
		assertEquals(first.split, back.split)
		assertEquals(3, back.version)
	}

	@Test
	fun foodFromTheFacade() {
		val penne = Ingredient("ing:1", "Penne", per100 = mapOf("kcal" to 359.0, "protein" to 13.0))
		val t = Trainer(lib, emptyMap(), mapOf("ing:1" to TestData.fields(penne.fields())), today, ZoneOffset.UTC, now, "ev")
		val dish = t.saveDish("Pasta", listOf(DishPart("ing:1", "Penne", 200.0)), 2.0, listOf(Portion("Big plate", 1.5)))
		assertEquals(FOOD, dish.col)
		assertEquals(359.0, (dish.fields["nutrients"] as Map<*, *>)["kcal"])
		assertEquals("ev", dish.fields["by"])
		val ate = t.eat(t.ingredients().single(), grams = 100.0)
		assertEquals("ate:$now", ate.id)
		val records = TestData.apply(emptyMap(), listOf(ate))
		assertEquals(359.0, Trainer(lib, records, emptyMap(), today, ZoneOffset.UTC, now).totals()["kcal"]!!, 0.0)
	}
}
