package dev.pshell.health.train

import org.junit.Assert.assertEquals
import org.junit.Test

class FactsTest {
	@Test
	fun whereTheValuesCameFromRoundTrips() {
		val ing = Ingredient("ing:8717428075801", "Granatapfel", barcode = "8717428075801", per100 = mapOf("kcal" to 83.0), facts = "label")
		assertEquals(ing, Ingredient.of(ing.id, TestData.fields(ing.fields())))
		assertEquals("", Ingredient.of(ing.id, TestData.fields(ing.copy(facts = "").fields())).facts)
	}

	@Test
	fun aLabelHalfReadIsNoAnswer() {
		assertEquals(false, Nutrients.whole(mapOf("kcal" to 360.0)))
		assertEquals(true, Nutrients.whole(mapOf("kcal" to 83.0, "protein" to 1.7, "carbs" to 18.7, "fat" to 1.2)))
	}
}
