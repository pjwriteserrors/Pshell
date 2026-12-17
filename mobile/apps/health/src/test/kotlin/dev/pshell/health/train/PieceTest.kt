package dev.pshell.health.train

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** One piece of an ingredient (docs/mockups/redesign/health-pieces.html). */
class PieceTest {
	private val toast = Ingredient("ing:1", "Vollkorn Toast", per100 = mapOf("kcal" to 245.0, "protein" to 9.0), piece = 27.0, pieceName = "Toast")

	@Test
	fun eatenInPiecesKeepsThePieces() {
		val ate = Food.eat(toast, pieces = 2.0)
		assertEquals(54.0, ate["grams"])
		assertEquals(2.0, ate["pieces"])
		assertEquals("Toast", ate["piece_name"])
		assertEquals(132.3, (ate["nutrients"] as Map<*, *>)["kcal"])
		assertNull(Food.eat(toast, grams = 40.0)["pieces"])
	}

	@Test
	fun pieceNameAndDishPartRoundTrip() {
		val back = Ingredient.of(toast.id, TestData.fields(toast.fields()))
		assertEquals("Toast", back.pieceName)
		assertEquals(27.0, back.piece)
		val dish = Dish("dish:1", "Toast", listOf(DishPart(toast.id, toast.name, 54.0, 2.0)), 1.0, emptyList(), emptyMap(), "built")
		val again = Dish.of(dish.id, TestData.fields(dish.fields()))
		assertEquals(2.0, again.ingredients.first().pieces)
		assertEquals(54.0, again.ingredients.first().grams, 0.0)
	}
}
