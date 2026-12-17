package dev.pshell.core

import dev.pshell.core.convert.Convert
import dev.pshell.core.convert.ConvertView
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The phone's converter answers like the PC's (fixture: tools/convert_cases.js over core/lib/Convert.js). */
class ConvertTest {
	private val fixture = Json.parseToJsonElement(javaClass.getResource("/convert-cases.json")!!.readText()).jsonObject
	private val rates = fixture.getValue("rates").jsonObject.mapValues { it.value.jsonPrimitive.double }

	private fun JsonElement?.text() = (this as? kotlinx.serialization.json.JsonPrimitive)?.contentOrNull.orEmpty()

	@Test
	fun answersLikeThePc() {
		val cases = fixture.getValue("cases").jsonArray
		assertTrue(cases.size > 60)
		for (case in cases.map { it.jsonObject }) {
			val query = case.getValue("query").text()
			val expected = case.getValue("result").jsonObject
			val got = Convert.convert(query, if (case.getValue("rates").jsonPrimitive.booleanOrNull == true) rates else null)
			val ok = expected["ok"]?.jsonPrimitive?.booleanOrNull == true
			assertEquals("ok: $query", ok, got.ok)
			if (!ok) {
				assertEquals("message: $query", expected["message"].text(), got.message)
				assertEquals("money: $query", expected["money"]?.jsonPrimitive?.booleanOrNull == true, got.money)
				continue
			}
			assertEquals("kind: $query", expected["kind"].text(), got.kind)
			assertEquals("input: $query", expected["input"].text(), got.input)
			val from = expected.getValue("from").jsonObject
			assertEquals("from: $query", from["symbol"].text(), got.fromSymbol)
			assertEquals("from name: $query", from["name"].text(), got.fromName)
			assertEquals("exact: $query", expected["exact"]?.jsonPrimitive?.booleanOrNull == true, got.exact)
			assertEquals("note: $query", expected["note"].text(), got.note)
			// "from now" moves with the clock
			val rows = expected.getValue("rows").jsonArray.map { it.jsonObject }.filter { it["name"].text() != "From now" }
			val mine = got.rows.filter { it.name != "From now" }
			assertEquals("rows: $query", rows.map { "${it["text"].text()} ${it["symbol"].text()}" }, mine.map { "${it.text} ${it.symbol}" })
			assertEquals("plain: $query", rows.map { it["plain"].text() }, mine.map { it.plain })
			assertEquals("names: $query", rows.map { it["name"].text() }, mine.map { it.name })
		}
	}

	@Test
	fun moneyWaitsForRates() {
		val waiting = Convert.convert("100 usd eur", null)
		assertFalse(waiting.ok)
		assertTrue(waiting.money)
		assertTrue(Convert.convert("10 km mi", null).ok)
	}

	@Test
	fun clockFromNow() {
		val at = Convert.convert("14:30+2h", null, now = 14 * 3600)
		assertEquals("16:30", at.rows[0].text)
		assertEquals("in 2 h 30 min", at.rows.last().text)
		assertEquals("13:00", Convert.convert("now - 1h", null, now = 14 * 3600 + 59).rows[0].text)
	}

	@Test
	fun spelledOut() {
		fun from(query: String) = ConvertView.from(Convert.convert(query, rates), '.')
		assertEquals("100 US dollars", from("100 usd eur"))
		assertEquals("1 US dollar", from("1 usd eur"))
		assertEquals("10 kilometres", from("10 km mi"))
		assertEquals("72 °F", from("72 f c"))
		assertEquals("0.5 US cups", from("1/2 cup ml"))
		assertEquals("3 hours", from("3 h in min"))
		assertEquals("Decimal 255", from("255 in hex"))
		assertEquals("6 feet", from("6 ft m"))
		assertEquals("12 inches", from("12 in cm"))
		assertEquals("100 euros", from("100 eur usd"))
		assertEquals("14:30 + 2 h", from("14:30+2h"))
		assertEquals("0,5 US cups", ConvertView.from(Convert.convert("1/2 cup ml", null), ','))
	}

	@Test
	fun shownTheLocalWay() {
		assertEquals("92,33 €", ConvertView.shown(Convert.Row(92.33, "92.33", "92.33", "EUR", "Euro"), ','))
		assertEquals("15 479,92 ¥", ConvertView.shown(Convert.Row(0.0, "", "15 479.92", "JPY", ""), ','))
		assertEquals("88.04 CHF", ConvertView.shown(Convert.Row(0.0, "", "88.04", "CHF", ""), '.'))
		assertEquals("6,213712 mi", ConvertView.shown(Convert.Row(0.0, "", "6.213712", "mi", ""), ','))
		assertEquals("ff hex", ConvertView.shown(Convert.Row(0.0, "", "ff", "hex", ""), ','))
		assertEquals("4:30 PM", ConvertView.shown(Convert.Row(0.0, "", "4:30 PM", "", ""), ','))
	}

	@Test
	fun ratesFromThePc() {
		val table = Json.parseToJsonElement("""{"date":"2026-12-10","rates":{"eur":1,"usd":1.08,"bad":"x","gbp":0}}""")
		val parsed = ConvertView.rates(table)!!
		assertEquals("2026-12-10", parsed.date)
		assertEquals(mapOf("eur" to 1.0, "usd" to 1.08), parsed.rates)
		// the shell before `rates`: what 1 euro is in every listed currency
		val rows = Json.parseToJsonElement("""{"ok":true,"money":true,"rows":[{"symbol":"USD","value":1.08},{"symbol":"GBP","value":0.85}],"from":{"symbol":"EUR"}}""")
		assertEquals(mapOf("eur" to 1.0, "usd" to 1.08, "gbp" to 0.85), ConvertView.fromRows(rows)!!.rates)
		assertEquals(null, ConvertView.rates(JsonNull))
		assertEquals(null, ConvertView.rates(JsonObject(emptyMap())))
	}
}
