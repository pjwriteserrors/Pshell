package dev.pshell.skin

import dev.pshell.skin.data.Fit
import dev.pshell.skin.data.Inci
import dev.pshell.skin.data.Planner
import dev.pshell.skin.data.Product
import dev.pshell.skin.data.Profile
import dev.pshell.skin.data.Routine
import dev.pshell.skin.data.Safety
import dev.pshell.skin.data.Slot
import dev.pshell.skin.data.Status
import dev.pshell.skin.data.Step
import dev.pshell.skin.data.check
import dev.pshell.skin.data.culprits
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SkinTest {
	@Test
	fun parsesAPrintedList() {
		val text = "Gentle cream 50 ml\nINGREDIENTS: Aqua, Glycerln, Niacinamide 4%, Parfum (Fragrance), Retinaldehyde, Limonene. May contain: CI 77891"
		val ings = Inci.parse(text)
		assertEquals(listOf("Aqua", "Glycerin", "Niacinamide", "Parfum", "Retinal", "Limonene"), ings)
	}

	@Test
	fun bannedIsAvoid() {
		val p = Product("x", "Night cream", ings = listOf("Aqua", "Hydroquinone", "Glycerin"))
		val c = check(p, emptyList(), Profile(concerns = listOf("Even tone")))
		assertEquals(Safety.Avoid, c.safety)
		assertEquals(Fit.No, c.fit)
	}

	@Test
	fun duplicateActiveAndConcern() {
		val mine = Product("a", "Niacinamide 10 %", ings = listOf("Niacinamide", "Zinc PCA"))
		val cleanser = Product("b", "Gentle Cleanser", ings = listOf("Niacinamide", "Ceramides"))
		val serum = Product("c", "Niacinamide 5 % Serum", ings = listOf("Niacinamide", "Panthenol"))
		val c = check(serum, listOf(mine, cleanser), Profile(concerns = listOf("Blemishes", "Even tone")))
		assertTrue(c.why.any { it.contains("already in Niacinamide 10 %") })
		assertFalse(c.why.any { it.contains("Gentle Cleanser") })
		assertEquals(Fit.Maybe, c.fit)
	}

	@Test
	fun avoidListByFamilyAndPregnancy() {
		val p = Product("x", "Eye cream", ings = listOf("Peptides".let { "Palmitoyl tripeptide-1" }, "Parfum", "Retinol"))
		val c = check(p, emptyList(), Profile(avoid = listOf("Fragrance"), preg = true))
		assertEquals(Safety.Avoid, c.safety)
		assertTrue(c.why.any { it.contains("avoid list") })
		assertTrue(Inci.avoided("Linalool", listOf("Fragrance")))
		assertFalse(Inci.avoided("Cetearyl alcohol", listOf("Alcohol")))
	}

	@Test
	fun culpritsLeaveOutWellToleratedOnes() {
		val good = Product("g", "Cream", ings = listOf("Aqua", "Glycerin", "Squalane"), feel = 5)
		val bad = Product("b", "Hair oil", ings = listOf("Aqua", "Squalane", "Parfum", "Argan oil"))
		assertEquals(listOf("Parfum", "Argan oil"), culprits(listOf(bad), listOf(good, bad), emptyList()))
	}

	@Test
	fun conflictAndSuggestion() {
		val ret = Product("r", "Retinal", ings = listOf("Retinal"), rec = 3)
		val aha = Product("g", "Glycolic toner", ings = listOf("Glycolic acid"), rec = 2)
		val products = listOf(ret, aha).associateBy { it.id }
		val routine = Routine(mapOf(Slot.Am to emptyList(), Slot.Sh to emptyList(), Slot.Pm to listOf(Step("g", setOf(0, 3)), Step("r", setOf(1, 3, 5)))))
		assertEquals(1, Planner.conflicts(routine, products).size)
		val fixed = Planner.suggest(routine, products, emptyList())
		assertTrue(Planner.conflicts(fixed, products).isEmpty())
		assertEquals(2, fixed[Slot.Pm].first { it.p == "g" }.days.size)
	}

	@Test
	fun showerPlanKeepsSportDaysAndCount() {
		val today = LocalDate.of(2026, 12, 15)
		val showered = (1..56).filter { it % 2 == 0 }.map { today.minusDays(it.toLong()) }.toSet()
		val plan = Planner.showers(today, showered, 0, setOf(2))
		assertTrue(plan.days.any { it.dayOfWeek.value - 1 == 2 })
		val week = plan.days.count { it.isBefore(today.plusDays(7)) }
		assertEquals(plan.per, week)
		assertTrue(plan.per in 3..4)
	}

	@Test
	fun statusRoundTrip() {
		val p = Product("x", "Thing", status = Status.Wish, ings = listOf("Aqua"), effect = 4)
		val back = Product.of("x", dev.pshell.skin.data.json(p.fields()) as kotlinx.serialization.json.JsonObject)
		assertEquals(p.copy(added = 0), back.copy(added = 0))
	}

	@Test
	fun barcodeFoundWithoutStatusAndFallsThrough() = kotlinx.coroutines.runBlocking {
		// the real shape: with `fields` the answer has no `status` when found
		val found = dev.pshell.skin.data.Lookup(fetch = { url ->
			if ("openbeautyfacts" in url) """{"code":"3337875597197","product":{"brands":"CeraVe,L'Oréal","product_name":"Foaming Cleanser","quantity":"236 ml","ingredients_text":"aqua, glycerin, niacinamide"}}"""
			else error("not asked")
		}).barcode("3337875597197")!!
		assertEquals("Foaming Cleanser", found.name)
		assertEquals("CeraVe", found.brand)
		assertEquals(listOf("Aqua", "Glycerin", "Niacinamide"), found.ings)
		// not in Open Beauty Facts, but in Open Products Facts
		val other = dev.pshell.skin.data.Lookup(fetch = { url ->
			if ("openproductsfacts" in url) """{"code":"1","product":{"product_name":"Hand cream","ingredients_text":"aqua, urea"}}"""
			else """{"code":"1","status":0,"status_verbose":"product not found"}"""
		}).barcode("1")!!
		assertEquals("Hand cream", other.name)
		// nowhere: only the barcode
		val none = dev.pshell.skin.data.Lookup(fetch = { """{"code":"2","status":0}""" }).barcode("2")!!
		assertEquals("", none.name)
		assertEquals("2", none.barcode)
	}
}
