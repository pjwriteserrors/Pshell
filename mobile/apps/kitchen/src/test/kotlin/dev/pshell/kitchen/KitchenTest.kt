package dev.pshell.kitchen

import dev.pshell.kitchen.data.Bon
import dev.pshell.kitchen.data.Nutrition
import dev.pshell.kitchen.data.Part
import dev.pshell.kitchen.data.Place
import dev.pshell.kitchen.data.Repo
import dev.pshell.kitchen.data.Request
import dev.pshell.kitchen.data.Shelf
import dev.pshell.kitchen.data.Units
import dev.pshell.kitchen.data.firstLink
import dev.pshell.kitchen.data.videoSite
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class KitchenTest {
	@Test fun weightsAndVolumesAreCertain() {
		val a = Units.parse("250 g rote Linsen")
		assertEquals("rote Linsen", a.name)
		assertEquals(250.0, a.grams, 0.01)
		assertTrue(a.sure)
		val b = Units.parse("200g Mehl")
		assertEquals("Mehl", b.name)
		assertEquals(200.0, b.grams, 0.01)
		val c = Units.parse("0,5 l Milch")
		assertEquals(500.0, c.grams, 0.01)
		assertEquals("Milch", c.name)
	}

	@Test fun spoonsCansAndPieces() {
		assertEquals(30.0, Units.parse("2 EL Olivenöl").grams, 0.01)
		assertTrue(Units.parse("2 tbsp olive oil").sure)
		// Chefkoch's lines
		assertEquals("Gemüsebrühepulver", Units.parse("1 EL, gehäuft Gemüsebrühepulver").name)
		assertEquals(15.0, Units.parse("1 EL, gehäuft Gemüsebrühepulver").grams, 0.01)
		assertEquals("Saucenbinder", Units.parse("1 EL Saucenbinder (heller (bis 2 EL))").name)
		assertEquals("Tortellini", Units.parse("750 g Tortellini (mit Spinat- Ricotta Füllung)").name)
		assertEquals("Tortellini", Units.parse("250 g Tortellini (getrocknete mit Spinat- und Käsefüllung").name)
		assertEquals("große Paprikaschote", Units.parse("1 große Paprikaschote(n), grüne").name)
		assertEquals("Frühlingszwiebel", Units.parse("1 Bund Frühlingszwiebel(n)").name)
		assertEquals("Ei", Units.parse("2 Ei(er)").name)
		assertEquals("Muskat", Units.parse("1 Prise(n) Muskat").name)
		assertEquals("Salz und Pfeffer", Units.parse("Salz und Pfeffer").name)
		assertEquals("Petersilie", Units.parse("Petersilie (zum Garnieren)").name)
		val can = Units.parse("1 Dose Kokosmilch")
		assertEquals("Kokosmilch", can.name)
		assertEquals(400.0, can.grams, 0.01)
		assertFalse(can.sure)
		val eggs = Units.parse("3 Eier")
		assertEquals(180.0, eggs.grams, 0.01)
		assertFalse(eggs.sure)
		assertEquals(10.0, Units.parse("2 Zehen Knoblauch").grams, 0.01)
		assertEquals("Knoblauch", Units.parse("2 Zehen Knoblauch").name)
	}

	@Test fun fractionsRangesAndExtras() {
		assertEquals(25.0, Units.parse("½ Bund Petersilie, gehackt").grams, 0.01)
		assertEquals("Petersilie", Units.parse("½ Bund Petersilie, gehackt").name)
		assertEquals(165.0, Units.parse("1 1/2 Zwiebeln").grams, 0.01)
		assertEquals(450.0, Units.parse("2-3 Äpfel (säuerlich)").grams, 0.01)
		assertEquals("Äpfel", Units.parse("2-3 Äpfel (säuerlich)").name)
		val salt = Units.parse("Salz")
		assertEquals("Salz", salt.name)
		assertEquals(0.0, salt.grams, 0.01)
		assertFalse(salt.sure)
	}

	@Test fun shopText() {
		assertEquals("Oat milk" to "2", Units.shopText("oat milk 2"))
		assertEquals("Feta" to "500 g", Units.shopText("500g feta"))
		assertEquals("Avocados" to "2", Units.shopText("+ 2 avocados"))
		assertEquals("Bread" to "", Units.shopText("bread"))
		assertEquals(1000.0 to "ml", Units.amount("1 l"))
		assertEquals(6.0 to "pcs", Units.amount("6"))
		assertNull(Units.amount("a bit"))
		assertEquals("3", Units.toBuy(150.0, 60.0))
		assertEquals("250 g", Units.toBuy(220.0, null))
	}

	@Test fun bestBefore() {
		val today = LocalDate.of(2026, 12, 15)
		assertEquals(LocalDate.of(2026, 12, 20), Shelf.readDate("Zutaten: Milch\nMindestens haltbar bis: 20.12.26\nL 4711", today))
		assertEquals(LocalDate.of(2027, 3, 12), Shelf.readDate("EXP 2027-03-12", today))
		assertEquals(LocalDate.of(2027, 3, 31), Shelf.readDate("MHD 03.2027", today))
		assertEquals(LocalDate.of(2026, 12, 22), Shelf.readDate("Packed 01.12.2026 MHD 22/12/2026", today))
		assertNull(Shelf.readDate("no date here", today))
		assertEquals(2, Shelf.days("Hähnchenbrustfilet", false))
		assertEquals(Place.Fridge, Shelf.place("Griechischer Joghurt"))
		assertEquals(180, Shelf.days("Spinat", false, Place.Freezer))
		assertTrue(Shelf.days("Kokosmilch", true) < Shelf.days("Kokosmilch", false))
	}

	@Test fun receipt() {
		val b = Bon.read(
			"""
			REWE Markt GmbH
			Musterstr. 1
			HAFERDRINK BARISTA  1,79 B
			BANANEN             1,49 B
			EIER FREILAND 10    2,99 B
			PFAND 0,25          0,25 A
			SUMME EUR           6,52
			Geg. EC-Karte       6,52
			MwSt 7%             0,40
			""".trimIndent(),
		)
		assertEquals("REWE", b.store)
		assertEquals(6.52, b.total!!, 0.001)
		assertEquals(4, b.lines.size)
		assertNotNull(Bon.match("Bananen", b.lines))
		assertNull(Bon.match("Toothpaste", b.lines))
	}

	@Test fun links() {
		assertEquals("https://vm.tiktok.com/ZMabc/", firstLink("Look at this https://vm.tiktok.com/ZMabc/ !"))
		assertEquals("tiktok", videoSite("https://www.tiktok.com/@x/video/1")?.first)
		assertEquals("youtube", videoSite("https://youtu.be/abc")?.first)
		assertNull(videoSite("https://www.chefkoch.de/rezepte/1"))
	}

	@Test fun recipeAndDishAgree() {
		val a = listOf(Part("ing:1", "Linsen", 200.0, "200 g Linsen"), Part("", "Salz", 0.0, "Salz"), Part("", "Zwiebel", 110.0))
		val b = listOf(Part("", "zwiebel ", 110.2), Part("ing:1", "Rote Linsen", 200.0))
		assertEquals(Repo.sig("Dal ", 2.0, a), Repo.sig("dal", 2.0, b))
		assertFalse(Repo.sig("Dal", 2.0, a) == Repo.sig("Dal", 3.0, a))
		assertFalse(Repo.sig("Dal", 2.0, a) == Repo.sig("Dal", 2.0, b.take(1)))
	}

	@Test fun dishIsOneServing() {
		val recipe = listOf(Part("ing:1", "Linsen", 400.0), Part("", "Zwiebel", 220.0), Part("", "Salz", 0.0))
		val serving = listOf(Part("ing:1", "Linsen", 100.0), Part("", "Zwiebel", 55.0))
		assertEquals(Repo.servingSig("Dal", 4.0, recipe), Repo.servingSig("Dal", 1.0, serving))
		assertEquals(Repo.servingSig("Dal", 4.0, recipe), Repo.servingSig("Dal", 2.0, recipe.map { it.copy(grams = it.grams / 2) }))
		assertFalse(Repo.servingSig("Dal", 4.0, recipe) == Repo.servingSig("Dal", 2.0, recipe))
		assertEquals(
			"One serving of the dish \"Dal\": 100 g Linsen, 55 g Zwiebel; a little Salz. Estimate the nutrients of exactly this one serving.",
			Repo.estimateText("Dal ", recipe.map { it.name to it.grams / 4 }),
		)
	}

	@Test fun severalDishes() {
		val o = kotlinx.serialization.json.Json.parseToJsonElement(
			"""{"input": {"source": "video", "url": "https://youtu.be/x"}, "state": "done", "saved": [1],
			"result": {"name": "Curry", "servings": 2, "image": "ki:1:0", "parts": [{"name": "Reis", "grams": 100}], "others": [{"name": "Naan", "servings": 4, "image": "https://x", "parts": []}, {"name": "Raita", "servings": 2, "parts": []}]}}""",
		)
		val q = Request.of("kq:1", o)
		assertEquals(listOf("Curry", "Naan", "Raita"), q.drafts.map { it.name })
		assertEquals(listOf(0, 2), q.open)
		assertEquals("Curry", q.result?.name)
		assertEquals(listOf("ki:1:0", "", ""), q.drafts.map { it.image })
	}

	@Test fun pictureAfterwards() {
		val o = kotlinx.serialization.json.Json.parseToJsonElement(
			"""{"input": {"source": "picture", "url": "https://youtu.be/x", "dish": "Curry", "recipe": "rc:7"}, "state": "done", "result": {"image": "ki:ab:2"}}""",
		)
		val q = Request.of("kq:ab", o)
		assertEquals("rc:7", q.recipe)
		assertEquals("ki:ab:2", q.picture)
		assertTrue(q.drafts.isEmpty())
	}

	@Test fun targetsLikeHealth() {
		val p = Nutrition.Profile("male", "1990-01-01", 80.0, 180.0, null, "fit", 3, 40)
		val t = Nutrition.targets(p, LocalDate.of(2026, 12, 15))!!
		// BMR 10*80 + 6.25*180 - 5*36 + 5 = 1750; ×1.3 = 2275; training 4.5*80*40/60*3/7 ≈ 103 → 2378 → 2400
		assertEquals(2400.0, t.kcal, 0.1)
		assertEquals(110.0, t.protein, 0.1)
	}

	@Test fun translatedNamesFollowTheRecordsI18n() {
		val r = dev.pshell.kitchen.data.Recipe.of("rc:1", dev.pshell.lib.core.parseJson(
			"""{"name":"Linsensuppe","parts":[{"name":"rote Linsen","grams":250}],"steps":[{"text":"Kochen"}],
			"i18n":{"en":{"Linsensuppe":"Lentil soup","rote Linsen":"red lentils"},"de":{"Kochen":"Kochen"}}}""",
		))
		assertEquals("Lentil soup", r.i18n.of(r.name, "en"))
		assertEquals("red lentils", r.i18n.of(r.parts[0].name, "en"))
		// no entry for the text or the language: as stored
		assertEquals("Kochen", r.i18n.of(r.steps[0].text, "en"))
		assertEquals("Linsensuppe", r.i18n.of(r.name, "de"))
		assertEquals("Linsensuppe", r.name)
		assertTrue(dev.pshell.kitchen.data.Recipe.of("rc:2", dev.pshell.lib.core.parseJson("""{"name":"x","i18n":"bad"}""")).i18n.isEmpty)
	}

	@Test fun onlyEntriesOfTextsInTheRecordAreKept() {
		val d = dev.pshell.kitchen.data.Draft.of(dev.pshell.lib.core.parseJson(
			"""{"name":"Linsensuppe","i18n":{"en":{"Linsensuppe":"Lentil soup","rote Linsen":"red lentils","Zwiebel":"onion"},"de":{"Linsensuppe":"Linsensuppe"}}}""",
		), "claude", "", "link")!!
		assertEquals("Lentil soup", d.i18n.of("Linsensuppe", "en"))
		val kept = d.i18n.only(listOf("Linsensuppe", "rote Linsen"))
		assertEquals(setOf("Linsensuppe", "rote Linsen"), kept["en"]!!.keys)
		assertEquals(setOf("Linsensuppe"), kept["de"]!!.keys)
		assertTrue(d.i18n.only(listOf("Brot")).isEmpty())
	}
}
