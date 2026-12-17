package dev.pshell.kitchen.data

import kotlin.math.roundToInt

/**
 * An ingredient line as recipe pages write it ("250 g rote Linsen", "1 Dose
 * Kokosmilch", "2 tbsp olive oil", "½ Bund Petersilie, gehackt") → name,
 * grams and whether the grams are certain. Weights and volumes are certain,
 * spoons are standard; cans, bunches, handfuls, packs and pieces are guesses
 * the member checks before saving.
 */
object Units {
	/** a unit: its words, grams of one, certain */
	private data class U(val words: List<String>, val grams: Double, val sure: Boolean)

	private val UNITS = listOf(
		U(listOf("kg", "kilo", "kilogramm"), 1000.0, true),
		U(listOf("g", "gr", "gramm", "gram", "grams"), 1.0, true),
		U(listOf("mg"), 0.001, true),
		U(listOf("l", "liter", "litre", "liters", "litres"), 1000.0, true),
		U(listOf("dl"), 100.0, true),
		U(listOf("cl"), 10.0, true),
		U(listOf("ml", "milliliter"), 1.0, true),
		U(listOf("el", "esslöffel", "essl", "tbsp", "tablespoon", "tablespoons", "tbs"), 15.0, true),
		U(listOf("tl", "teelöffel", "teel", "tsp", "teaspoon", "teaspoons"), 5.0, true),
		U(listOf("prise", "prisen", "pinch", "msp", "messerspitze"), 0.5, true),
		U(listOf("tasse", "tassen", "cup", "cups"), 240.0, false),
		U(listOf("dose", "dosen", "can", "cans", "tin", "tins"), 400.0, false),
		U(listOf("becher"), 200.0, false),
		U(listOf("glas", "gläser", "jar", "jars"), 350.0, false),
		U(listOf("packung", "packungen", "pck", "pck.", "pkg", "pack", "packet", "p."), 250.0, false),
		U(listOf("päckchen", "tüte", "tütchen"), 15.0, false),
		U(listOf("bund", "bunch"), 50.0, false),
		U(listOf("handvoll", "handful", "handfuls"), 30.0, false),
		U(listOf("zehe", "zehen", "clove", "cloves"), 5.0, false),
		U(listOf("scheibe", "scheiben", "slice", "slices"), 30.0, false),
		U(listOf("stück", "stk", "stk.", "st.", "piece", "pieces", "pc", "pcs"), -1.0, false),
	)
	private val BY_WORD: Map<String, U> = UNITS.flatMap { u -> u.words.map { it to u } }.toMap()

	/** grams of one piece of common foods, by a word in the name */
	private val PIECES = listOf(
		"ei" to 60.0, "eier" to 60.0, "egg" to 60.0, "eggs" to 60.0, "zwiebel" to 110.0, "onion" to 110.0, "knoblauch" to 5.0, "garlic" to 5.0,
		"tomate" to 120.0, "tomaten" to 120.0, "tomato" to 120.0, "zitrone" to 90.0, "lemon" to 90.0, "limette" to 60.0, "lime" to 60.0,
		"apfel" to 180.0, "äpfel" to 180.0, "apple" to 180.0, "kartoffel" to 150.0, "potato" to 150.0, "möhre" to 100.0, "karotte" to 100.0,
		"carrot" to 100.0, "banane" to 120.0, "banana" to 120.0, "avocado" to 150.0, "paprika" to 160.0, "pepper" to 160.0, "zucchini" to 200.0,
		"gurke" to 400.0, "cucumber" to 300.0, "aubergine" to 300.0, "eggplant" to 300.0, "lachsfilet" to 125.0, "salmon" to 125.0,
		"hähnchenbrust" to 150.0, "brötchen" to 60.0, "tortilla" to 60.0,
	)

	private val FRACTIONS = mapOf('½' to 0.5, '¼' to 0.25, '¾' to 0.75, '⅓' to 1 / 3.0, '⅔' to 2 / 3.0, '⅛' to 0.125)

	data class Line(val name: String, val grams: Double, val sure: Boolean, val line: String, val count: Double?, val unit: String?)

	/** the number at the start: "2", "1,5", "1/2", "1 1/2", "½", "1 ½", "2-3" (the middle) → value and its length */
	private fun number(text: String): Pair<Double, Int>? {
		val m = Regex("^\\s*(?:(\\d+)\\s+(\\d+)\\s*/\\s*(\\d+)|(\\d+)\\s*/\\s*(\\d+)|(\\d+(?:[.,]\\d+)?)?\\s*([½¼¾⅓⅔⅛])?)(?:\\s*[-–]\\s*(\\d+(?:[.,]\\d+)?))?").find(text) ?: return null
		val g = m.groupValues
		var v = when {
			g[1].isNotEmpty() -> g[1].toDouble() + g[2].toDouble() / g[3].toDouble().coerceAtLeast(1.0)
			g[4].isNotEmpty() -> g[4].toDouble() / g[5].toDouble().coerceAtLeast(1.0)
			g[6].isNotEmpty() || g[7].isNotEmpty() -> (g[6].replace(',', '.').toDoubleOrNull() ?: 0.0) + (g[7].firstOrNull()?.let { FRACTIONS[it] } ?: 0.0)
			else -> return null
		}
		if (g[8].isNotEmpty()) v = (v + (g[8].replace(',', '.').toDoubleOrNull() ?: v)) / 2
		return v to m.value.length
	}

	/** how much of a unit, written after it ("1 EL, gehäuft Brühe"): not part of the name */
	private val MODIFIERS = Regex("^(?:(?:leicht|gut|sehr)\\s+)?(?:gehäuft|gehäufte[rn]?|gestrichen|gestrichene[rn]?|knapp|reichlich|voll|heaped|heaping|level|rounded|scant)\\b\\s*", RegexOption.IGNORE_CASE)

	fun clean(name: String): String {
		// brackets, nested too ("(heller (bis 2 EL))"), and what is left of one that is not closed
		var t = name
		while (true) {
			val next = t.replace(Regex("\\([^()]*\\)"), " ")
			if (next == t) break
			t = next
		}
		t = t.substringBefore("(").replace(")", " ")
		// what comes before the first comma is the name, unless it is only how much ("1 EL, gehäuft Brühe")
		t = t.trim().trimStart(',', ';', ' ').replace(MODIFIERS, "")
		t = t.split(",").map { it.trim().replace(MODIFIERS, "") }.firstOrNull { it.isNotEmpty() }.orEmpty()
		return t.substringBefore(" – ").substringBefore(" - ")
			.replace(Regex("^(of|von|vom|der|die|das)\\s+", RegexOption.IGNORE_CASE), "")
			.replace(Regex("\\s+"), " ").trim().trimEnd('.', ':', ';')
	}

	fun pieceGrams(name: String): Double? {
		val words = name.lowercase().split(Regex("[^a-zäöüß]+")).filter { it.isNotEmpty() }
		return PIECES.firstOrNull { (w, _) -> words.any { it == w || w.length >= 5 && (it.endsWith(w) || it.startsWith(w)) } }?.second
	}

	/** [piece]: grams of one piece when the matched ingredient knows it */
	fun parse(raw: String, piece: Double? = null): Line {
		val line = raw.replace(' ', ' ').trim()
		val n = number(line)
		// "200g" written together reads the same: the unit is the word right after the number
		val rest = if (n != null) line.substring(n.second).trim() else line
		val first = Regex("^([A-Za-zÄÖÜäöüß.]+)").find(rest)?.value.orEmpty()
		val unit = BY_WORD[first.lowercase()] ?: BY_WORD[first.lowercase().trimEnd('.')]
		val name = clean(if (unit != null) rest.substring(first.length) else rest).ifEmpty { clean(rest) }
		if (n == null) return Line(name, 0.0, false, line, null, null)
		val count = n.first
		if (unit != null && unit.grams > 0) return Line(name, round(count * unit.grams), unit.sure, line, count, unit.words[0])
		val each = piece ?: pieceGrams(name)
		return Line(name, round(count * (each ?: 100.0)), false, line, count, unit?.words?.get(0) ?: "pcs")
	}

	private fun round(g: Double): Double = if (g >= 20) (g / 5).roundToInt() * 5.0 else (g * 10).roundToInt() / 10.0

	/** a shopping amount: "500 g", "2", "" (one pack) → grams, pieces or null */
	fun amount(qty: String): Pair<Double, String>? {
		val m = Regex("^\\s*(\\d+(?:[.,]\\d+)?)\\s*(kg|g|l|ml)?\\s*$", RegexOption.IGNORE_CASE).find(qty) ?: return null
		val v = m.groupValues[1].replace(',', '.').toDouble()
		return when (m.groupValues[2].lowercase()) {
			"kg" -> v * 1000 to "g"
			"l" -> v * 1000 to "ml"
			"g" -> v to "g"
			"ml" -> v to "ml"
			else -> v to "pcs"
		}
	}

	/** "Oat milk 2", "2 l oat milk", "500 g Feta" → name and amount text */
	fun shopText(text: String): Pair<String, String> {
		val t = text.trim().removePrefix("+").trim()
		Regex("^(.*?)[\\s,]+(\\d+(?:[.,]\\d+)?\\s*(?:x|×|g|kg|l|ml)?)$", RegexOption.IGNORE_CASE).find(t)?.let { m ->
			return m.groupValues[1].trim().replaceFirstChar { it.uppercase() } to tidy(m.groupValues[2])
		}
		Regex("^(\\d+(?:[.,]\\d+)?\\s*(?:x|×|g|kg|l|ml)?)\\s+(.+)$", RegexOption.IGNORE_CASE).find(t)?.let { m ->
			return m.groupValues[2].trim().replaceFirstChar { it.uppercase() } to tidy(m.groupValues[1])
		}
		return t.replaceFirstChar { it.uppercase() } to ""
	}

	private fun tidy(q: String): String = q.trim().replace(Regex("\\s*[x×]$", RegexOption.IGNORE_CASE), "").replace(Regex("(\\d)\\s*(kg|g|l|ml)$", RegexOption.IGNORE_CASE)) { "${it.groupValues[1]} ${it.groupValues[2].lowercase()}" }

	/** what to buy for [grams] of something: pieces when it comes in pieces, else rounded grams */
	fun toBuy(grams: Double, piece: Double?): String =
		if (piece != null && piece > 0) "${kotlin.math.ceil(grams / piece).toInt().coerceAtLeast(1)}" else "${(kotlin.math.ceil(grams / 50) * 50).toInt().coerceAtLeast(50)} g"

	fun gramsText(grams: Double, piece: Double?): String {
		if (piece != null && piece > 0) {
			val n = grams / piece
			if (kotlin.math.abs(n - n.roundToInt()) < 0.05 && n >= 0.95) return "${n.roundToInt()}"
		}
		return if (grams >= 1000) "%.1f kg".format(grams / 1000).replace(".0 kg", " kg").replace('.', ',') else "${grams.roundToInt()} g"
	}
}
