package dev.pshell.kitchen.data

/**
 * A receipt from the text ML Kit reads in a photo of it: the store (from the
 * head), the lines with a price, the total ("SUMME", "Summe EUR", "zu
 * zahlen", "Total"). Lines are matched to the cart's cards by their first
 * letters, since receipts shorten names ("HAFERDR.BARISTA" for oat milk is
 * only found when the card says "Hafer…"; the rest stays a line of its own).
 */
object Bon {
	val STORES = listOf("REWE", "Lidl", "ALDI SÜD", "ALDI NORD", "ALDI", "EDEKA", "PENNY", "Kaufland", "Netto", "dm", "Rossmann", "Norma", "Globus", "tegut", "Hornbach", "OBI", "Bauhaus", "toom")

	data class Read(val store: String, val total: Double?, val lines: List<ReceiptLine>)

	private val PRICE = Regex("(-?\\d{1,4}[.,]\\d{2})\\s*(?:€|EUR)?\\s*[A-Z*]?\\s*$")
	private val TOTAL = Regex("^(summe|gesamt|total|zu zahlen|betrag|endsumme|zwischensumme)\\b", RegexOption.IGNORE_CASE)
	private val SKIP = Regex("^(mwst|ust|netto|brutto|steuer|bar\\b|gegeben|geg\\b|geg\\.|rückgeld|kartenzahlung|ec-?karte|visa|mastercard|girocard|tse|beleg|kasse|datum|uhrzeit|bon|filiale|tel|www|vielen dank|steuernr|ust-?id)", RegexOption.IGNORE_CASE)

	private fun price(text: String): Double? = text.replace(',', '.').toDoubleOrNull()

	fun read(text: String): Read {
		val rows = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
		val head = rows.take(6).joinToString(" ")
		val store = STORES.firstOrNull { Regex("\\b${Regex.escape(it)}\\b", RegexOption.IGNORE_CASE).containsMatchIn(head) }
			?.let { if (it.startsWith("ALDI")) "Aldi" else if (it.length <= 4 && it != "dm") it.uppercase() else it }.orEmpty()
		var total: Double? = null
		val lines = ArrayList<ReceiptLine>()
		for (row in rows) {
			val m = PRICE.find(row) ?: continue
			val value = price(m.groupValues[1]) ?: continue
			val name = row.substring(0, m.range.first).trim().trimEnd(':', '.', '*').trim()
			if (TOTAL.containsMatchIn(name)) { if (!name.lowercase().startsWith("zwischen")) total = value; continue }
			if (name.isEmpty() || SKIP.containsMatchIn(name) || name.count { it.isLetter() } < 2) continue
			lines += ReceiptLine(name, value)
		}
		return Read(store, total ?: lines.sumOf { it.price }.takeIf { lines.isNotEmpty() }, lines)
	}

	/** the receipt line for a card, or null */
	fun match(name: String, lines: List<ReceiptLine>): ReceiptLine? {
		val words = name.lowercase().split(Regex("[^a-zäöüß]+")).filter { it.length >= 3 }
		return lines.firstOrNull { l ->
			val row = l.name.lowercase()
			words.any { w -> row.contains(w.take(minOf(w.length, 5))) }
		}
	}
}
