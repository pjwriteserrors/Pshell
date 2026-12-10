package dev.pshell.health.train

import dev.pshell.health.train.TestData.fields
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class FuelTest {
	private val today = LocalDate.parse("2026-12-10")
	private val zone = ZoneOffset.UTC

	private fun ms(date: String, hour: Int) = LocalDate.parse(date).atTime(hour, 0).toInstant(zone).toEpochMilli()

	private val profile = "profile" to fields(mapOf("sex" to "male", "born" to "1990-05-01", "weight" to 80.0, "height" to 180.0, "goal" to "muscle", "days" to 3, "equipment" to listOf("dumbbells")))

	private fun ate(date: String, hour: Int, kcal: Double, protein: Double, name: String = "Food") =
		"ate:${ms(date, hour)}" to fields(mapOf("name" to name, "nutrients" to mapOf("kcal" to kcal, "protein" to protein)))

	private fun trainer(records: Map<String, Fields>): Trainer {
		val base = Trainer(TestData.library, records, today = today, zone = zone)
		val withPlan = TestData.apply(records, base.rebuild())
		return Trainer(TestData.library, withPlan, today = today, zone = zone)
	}

	@Test
	fun theWeekHasTheDaysTargets() {
		val t = trainer(mapOf(profile, ate("2026-12-07", 12, 2500.0, 150.0)))
		val week = Fuel.week(t, Food.days(mapOf(ate("2026-12-07", 12, 2500.0, 150.0)), zone))
		assertEquals(7, week.size)
		assertEquals(LocalDate.parse("2026-12-07"), week.first().date)
		assertEquals(2500.0, week.first().kcal!!, 0.0)
		val trainingDays = week.filter { it.training }
		assertEquals(3, trainingDays.size)
		assertTrue(trainingDays.first().target.kcal!! > week.first { !it.training }.target.kcal!!)
	}

	@Test
	fun theTreeSaysWhatTheOptimizerSees() {
		val records = mutableMapOf(profile)
		// protein far too low for a week: the optimizer's protein_low would start
		for (d in 1L..7L) {
			val date = today.minusDays(d).toString()
			records += ate(date, 12, 2600.0, 60.0)
		}
		val t = trainer(records)
		val states = t.ruleStates()
		val protein = states.first { it.key == "protein_low" }
		assertTrue(protein.reason != null)
		val tree = Fuel.tree(t, records, states, emptyMap(), Food.days(records, zone), zone)
		val node = tree.first { it.key == "protein" }
		assertEquals("LOW", node.status)
		assertEquals(listOf(protein.what), node.means)
		assertTrue(node.line.startsWith("Under "))
		val energy = tree.first { it.key == "energy" }
		assertTrue(energy.status == "ON TRACK" || energy.status == "SHORT")
		assertEquals("goal", tree.first().key)
		assertEquals("plan", tree.last().key)
	}

	@Test
	fun weightTrendAndUsualFood() {
		val body = Body(mapOf(
			"measure:2026-11-12" to fields(mapOf("weight" to 78.0)),
			"measure:2026-12-10" to fields(mapOf("weight" to 79.0)),
		))
		assertEquals(0.25, Fuel.weightTrend(body, today)!!, 1e-9)
		assertNull(Fuel.weightTrend(Body(mapOf("measure:2026-12-10" to fields(mapOf("weight" to 79.0)))), today))
		val now = ms("2026-12-10", 18)
		val records = mapOf(
			ate("2026-12-01", 8, 400.0, 10.0, "Muesli"), ate("2026-12-02", 8, 400.0, 10.0, "Muesli"), ate("2026-12-03", 8, 400.0, 10.0, "Muesli"),
			ate("2026-12-04", 12, 200.0, 30.0, "Skyr"),
		)
		assertEquals(listOf("Muesli", "Skyr"), Fuel.usual(records, now).map { it["name"].toString().trim('"') })
		assertEquals(listOf("Skyr", "Muesli"), Fuel.usual(records, now, proteinFirst = true).map { it["name"].toString().trim('"') })
		assertEquals(1500 to 0, Fuel.still(Targets(2000, 100, null), 500.0, 120.0))
	}

	@Test
	fun eatingBeforeTraining() {
		val sessions = mapOf("ses:${ms("2026-12-08", 18)}" to fields(emptyMap()), "ses:${ms("2026-12-09", 18)}" to fields(emptyMap()))
		val records = mapOf(ate("2026-12-08", 15, 600.0, 30.0), ate("2026-12-09", 17, 100.0, 5.0).let { (it.first.replace(ms("2026-12-09", 17).toString(), (ms("2026-12-09", 18) - 20 * 60_000).toString())) to it.second })
		// Tuesday ate 3 h before; Wednesday only 20 min before
		assertEquals(1 to 2, Fuel.beforeTraining(records, sessions, LocalDate.parse("2026-12-07"), zone))
	}
}
