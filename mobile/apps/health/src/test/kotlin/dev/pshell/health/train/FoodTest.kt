package dev.pshell.health.train

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

class FoodTest {
	private val penne = Ingredient("ing:8076800195057", "Penne Rigate", "Barilla", "8076800195057", mapOf("kcal" to 359.0, "protein" to 13.0, "carbs" to 71.0, "fat" to 2.0, "fibre" to 3.0))
	private val passata = Ingredient("ing:1", "Passata", "Mutti", "", mapOf("kcal" to 36.0, "protein" to 1.4, "carbs" to 6.0, "fat" to 0.2, "vit_c" to 9.0))
	private val cream = Ingredient("ing:2", "Cream 30 %", "", "", mapOf("kcal" to 292.0, "protein" to 2.4, "fat" to 30.0), unit = "ml")
	private val food = listOf(penne, passata, cream).associate { it.id to TestData.fields(it.fields()) }

	@Test
	fun scaling() {
		val eaten = Nutrients.scale(penne.per100, 125.0)
		assertEquals(448.8, eaten["kcal"]!!, 0.01)
		assertEquals(16.25, eaten["protein"]!!, 0.001)
	}

	@Test
	fun dishPerServing() {
		val parts = listOf(DishPart("ing:8076800195057", "Penne", 125.0), DishPart("ing:1", "Passata", 150.0), DishPart("ing:2", "Cream", 50.0))
		val dish = Food.dish("Penne alla panna", parts, 1.0, food)
		// 448.75 + 54 + 146
		assertEquals(648.8, dish.nutrients["kcal"]!!, 0.01)
		// carbs unknown for the cream (50 of 325 g = 15 %): not stated
		assertNull(dish.nutrients["carbs"])
		// vitamin C only from the passata: unknown for the dish
		assertNull(dish.nutrients["vit_c"])
		val two = Food.dish("x", parts, 2.0, food)
		assertEquals(324.4, two.nutrients["kcal"]!!, 0.01)
	}

	@Test
	fun portionsAndPieces() {
		val dish = Dish("dish:a", "Pasta", emptyList(), 1.0, listOf(Portion("Big plate", 1.4)), mapOf("kcal" to 740.0, "protein" to 48.0), "photo")
		val ate = Food.eat(dish, dish.portions[0])
		assertEquals("Big plate", ate["portion"])
		assertEquals(1036.0, (ate["nutrients"] as Map<*, *>)["kcal"])
		val sausage = Ingredient("ing:3", "Wiener", per100 = mapOf("kcal" to 280.0), piece = 50.0)
		assertEquals(140.0, (Food.eat(sausage, pieces = 1.0)["nutrients"] as Map<*, *>)["kcal"])
	}

	@Test
	fun dayTotalsSayHowMuchIsKnown() {
		val day = LocalDate.parse("2026-12-10")
		val at = day.atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli()
		val training = mapOf(
			"ate:${at + 1000}" to TestData.fields(Food.eat(penne, 100.0)),
			"ate:${at + 2000}" to TestData.fields(Food.eat(passata, 200.0)),
			"ate:${at - 5000}" to TestData.fields(Food.eat(penne, 500.0)),
		)
		val t = Food.totals(training, day, ZoneOffset.UTC)
		assertEquals(2, t.foods)
		assertEquals(431.0, t["kcal"]!!, 0.01)
		assertEquals(1, t.knownFor("vit_c"))
		assertEquals(2, t.knownFor("kcal"))
		assertEquals(1, t.knownAny)
		assertEquals(18.0, t["vit_c"]!!, 0.01)
	}

	// trimmed answers of the real API (2026-12-10)
	private val product = """{"code":"8076800195057","product":{"brands":"Barilla, BARILLA NORGE AS","code":"8076800195057",
		"nutriments":{"carbohydrates_100g":71,"energy-kcal_100g":359,"energy-kj_100g":1521,"fat_100g":2,"fiber_100g":3,"proteins_100g":13,
		"salt_100g":0.01,"saturated-fat_100g":0.5,"sugars_100g":3.5,"calcium_100g":0.0205,"vitamin-d_100g":0.0000025,"vitamin-b12_100g":0.0000004},
		"nutriments_estimated":{"iron_100g":0.0015,"magnesium_100g":0.0575,"vitamin-c_100g":0,"water_100g":17.1,"proteins_100g":99},
		"nutriscore_grade":"a","product_name":"Spaghetti Nº5","product_quantity_unit":"g","quantity":"500 g","serving_size":"1 serving (85 g)"},
		"status":1,"status_verbose":"product found"}"""
	private val search = """{"hits":[{"code":"25217001","brands":["xx:Sweet Harvest"],"nutriments":{"energy-kcal_100g":132.0,"energy-kj_100g":132.4,
		"fat_100g":0.5,"carbohydrates_100g":4.6,"proteins_100g":1.3,"sodium_100g":0.016},"product_name":"Passata"},
		{"code":"","product_name":"No code"},{"code":"1","product_name":"Milk","quantity":"1 l","nutriments":{"energy-kj_100g":272}}],"count":3}"""

	@Test
	fun openFoodFactsUnitsAreConverted() {
		val urls = ArrayList<String>()
		val off = OpenFoodFacts { url -> urls += url; product }
		val i = off.barcode("8076800195057", by = "pj")!!
		assertTrue(urls.single().startsWith("https://world.openfoodfacts.org/api/v2/product/8076800195057?fields="))
		assertEquals("ing:8076800195057", i.id)
		assertEquals("Barilla", i.brand)
		assertEquals("A", i.grade)
		assertEquals(359.0, i.per100["kcal"]!!, 0.0)
		assertEquals(13.0, i.per100["protein"]!!, 0.0)
		assertEquals(0.5, i.per100["sat"]!!, 0.0)
		// g → mg and µg
		assertEquals(20.5, i.per100["calcium"]!!, 0.001)
		assertEquals(1.5, i.per100["iron"]!!, 0.001)
		assertEquals(57.5, i.per100["magnesium"]!!, 0.001)
		assertEquals(2.5, i.per100["vit_d"]!!, 0.001)
		assertEquals(0.4, i.per100["b12"]!!, 0.001)
		assertEquals(17.1, i.per100["water"]!!, 0.001)
		// estimated values only for vitamins, minerals and water
		assertEquals(13.0, i.per100["protein"]!!, 0.0)
		assertNull(i.piece)
		val record = TestData.fields(off.barcode("8076800195057")!!.fields())
		assertTrue("per100" in record && "name" in record && "unit" in record)
	}

	@Test
	fun openFoodFactsSearch() {
		val urls = ArrayList<String>()
		val off = OpenFoodFacts { url -> urls += url; search }
		val list = off.search("tomato sauce")
		assertEquals("https://search.openfoodfacts.org/search?q=tomato+sauce&page_size=20&fields=${OpenFoodFacts.FIELDS}", urls.single())
		assertEquals(listOf("Passata", "Milk"), list.map { it.name })
		val passata = list[0]
		assertEquals("Sweet Harvest", passata.brand)
		// kJ typed into the kcal field
		assertEquals(31.6, passata.per100["kcal"]!!, 0.01)
		assertEquals(0.04, passata.per100["salt"]!!, 0.001)
		assertEquals("ml", list[1].unit)
		assertEquals(65.0, list[1].per100["kcal"]!!, 0.01)
		assertFalse(list.any { it.name == "No code" })
	}

	@Test
	fun unknownBarcode() {
		val off = OpenFoodFacts { """{"status":0,"status_verbose":"product not found"}""" }
		assertNull(off.barcode("123"))
	}
}
