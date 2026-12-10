package dev.pshell.health.train

import dev.pshell.health.train.TestData.fields
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class TargetsTest {
	private val today = LocalDate.parse("2026-12-10")
	private val base = Profile(sex = "male", born = "1990-05-01", height = 175.0, goal = "muscle", days = 4, minutes = 45)

	@Test
	fun aLightPersonNeedsLessThanAHeavyOne() {
		val light = Targets.of(base.copy(weight = 50.0, height = 160.0), today)
		val heavy = Targets.of(base.copy(weight = 100.0, height = 190.0), today)
		assertTrue(light.kcal!! < heavy.kcal!! - 600)
		// protein per kg of body weight: 1.8 g for muscle
		assertEquals(90, light.protein)
		assertEquals(180, heavy.protein)
		// water 35 ml per kg
		assertEquals(1800, light.water)
		assertEquals(3500, heavy.water)
		// the surplus is a share of maintenance, so smaller for the lighter one
		assertTrue(light.goal in 150..heavy.goal - 30)
		// the session burns less for the light one too
		assertTrue(Energy.session(50.0, 45) < Energy.session(100.0, 45) / 1.9)
	}

	@Test
	fun theGoalIsAShareOfMaintenanceWithinLimits() {
		assertEquals(150.0, Energy.goal("muscle", 1200.0), 0.0)
		assertEquals(250.0, Energy.goal("muscle", 2500.0), 1e-9)
		assertEquals(400.0, Energy.goal("muscle", 5000.0), 0.0)
		assertEquals(-300.0, Energy.goal("lose", 1400.0), 0.0)
		assertEquals(-500.0, Energy.goal("lose", 2500.0), 1e-9)
		assertEquals(-750.0, Energy.goal("lose", 4500.0), 0.0)
		assertEquals(0.0, Energy.goal("fit", 2500.0), 0.0)
		val losing = Targets.of(base.copy(weight = 90.0, goal = "lose"), today)
		assertTrue(losing.goal < 0)
	}

	@Test
	fun trainingDaysGetTheSessionRestDaysNot() {
		val p = base.copy(weight = 80.0)
		val session = Energy.session(80.0, 45)
		assertEquals(270.0, session, 1e-9)
		val training = Targets.of(p, today, session)
		val rest = Targets.of(p, today, 0.0)
		val average = Targets.of(p, today)
		assertEquals(270, training.training)
		assertEquals(0, rest.training)
		assertTrue(training.trainingDay)
		assertTrue(!rest.trainingDay)
		assertTrue(rest.kcal!! < average.kcal!! && average.kcal!! < training.kcal!!)
		// the goal does not move with the day
		assertEquals(training.goal, rest.goal)
		assertEquals(training.water!!, rest.water!! + 500)
		// protein, carbs and fat add up to the kcal (within rounding)
		val sum = training.protein!! * 4 + training.carbs!! * 4 + training.fat!! * 9
		assertTrue(kotlin.math.abs(sum - training.kcal!!) < 40)
	}

	@Test
	fun proteinOnAnAdjustedWeight() {
		// BMI 39: counted on the weight at BMI 25 plus a quarter of the rest
		val obese = Targets.of(base.copy(weight = 120.0, goal = "fit"), today)
		val ideal = 25 * 1.75 * 1.75
		assertEquals(Math.round((ideal + 0.25 * (120 - ideal)) * 1.4 / 5).toInt() * 5, obese.protein)
		assertTrue(obese.protein!! < 120 * 1.4)
		// body fat known: lean mass, its rate a fifth higher
		val lean = Targets.of(base.copy(weight = 80.0, bodyfat = 20.0), today)
		assertEquals(Math.round(64 * 1.8 * 1.2 / 5).toInt() * 5, lean.protein)
	}

	@Test
	fun nothingWithoutTheBody() {
		assertNull(Targets.of(Profile(), today).kcal)
		assertNull(Targets.of(Profile(), today).protein)
		assertNotNull(Targets.of(Profile(weight = 70.0), today).protein)
	}

	@Test
	fun theTrainerFollowsTheLatestWeight() {
		val profile = mapOf("profile" to fields(mapOf("sex" to "male", "born" to "1990-05-01", "weight" to 100.0, "height" to 180.0, "goal" to "muscle", "days" to 3)))
		val before = Trainer(TestData.library, profile, today = today)
		val after = Trainer(TestData.library, profile + ("measure:2026-12-09" to fields(mapOf("weight" to 60.0))), today = today)
		assertEquals(60.0, after.profile.weight!!, 0.0)
		assertTrue(after.targets.kcal!! < before.targets.kcal!! - 400)
		assertTrue(after.targets.protein!! < before.targets.protein!!)
	}
}
