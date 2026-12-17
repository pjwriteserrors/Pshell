package dev.pshell.health.train

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WeightsTest {
	private val lib = TestData.library

	// 60 kg, handles of 2 kg, a 10 kg bar, eight 2.5 kg plates
	private val plates = Weights(handle = 2.0, bar = 10.0, plates = mapOf(2.5 to 8))
	private val home = Profile(sex = "male", weight = 60.0, equipment = listOf("dumbbells", "barbell"), goal = "muscle", weights = plates)

	@Test
	fun loadsBothSidesAlike() {
		assertEquals(listOf(2.0, 7.0, 12.0), plates.dumbbell())
		assertEquals(listOf(10.0, 15.0, 20.0, 25.0, 30.0), plates.barbell())
		assertEquals(listOf(2.5, 5.0), plates.copy(mode = Weights.PAIRS, pairs = listOf(5.0, 2.5)).dumbbell())
		assertTrue(Weights().dumbbell().isEmpty())
	}

	@Test
	fun startWeightIsOneTheyCanMake() {
		for (id in listOf("Dumbbell_Shoulder_Press", "Dumbbell_Bicep_Curl", "Side_Lateral_Raise", "Dumbbell_Bench_Press")) {
			val kg = StartWeights.kg(lib[id]!!, home, 1)
			assertTrue("$id $kg", kg in plates.dumbbell())
		}
		// the bar counts: never below it
		val shrug = StartWeights.kg(lib["Barbell_Shrug_Behind_The_Back"]!!, home, 1)
		assertTrue("$shrug", shrug in plates.barbell())
		assertTrue(StartWeights.kg(lib["Barbell_Shrug_Behind_The_Back"]!!, home.copy(weights = Weights()), 1) >= StartWeights.BAR)
	}

	@Test
	fun progressionGoesToTheNextLoad() {
		val e = PlanExercise("Dumbbell_Shoulder_Press", 3, 10, 2.0, Group.SHOULDERS)
		assertEquals(7.0, Progression.next(e, lib, home)!!.kg, 0.0)
		val top = e.copy(kg = 12.0)
		val next = Progression.next(top, lib, home)!!
		assertEquals(12.0, next.kg, 0.0)
		assertEquals(12, next.reps)
	}

	@Test
	fun recordRoundTrips() {
		val back = Weights.of(TestData.fields(plates.fields()))
		assertEquals(plates, back)
		assertEquals(plates, Profile.of(TestData.fields(mapOf("weights" to plates.fields()))).weights)
	}

	@Test
	fun platesEachSide() {
		val mine = Weights(handle = 0.5, bar = 1.4, plates = mapOf(2.5 to 4, 1.25 to 4, 1.0 to 4))
		assertEquals(listOf(1.0), mine.side(true, 3.4))
		assertEquals(listOf(2.5, 2.5, 1.25, 1.0), mine.side(true, 15.9))
		assertEquals(listOf(1.25, 1.0), mine.side(false, 5.0))
		assertEquals(emptyList<Double>(), mine.side(false, 0.5))
		assertEquals(null, mine.side(false, 3.5))
		assertEquals(null, mine.copy(mode = Weights.PAIRS).side(false, 5.0))
	}
}
