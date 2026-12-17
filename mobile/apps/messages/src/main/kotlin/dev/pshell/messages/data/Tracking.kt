package dev.pshell.messages.data

import dev.pshell.lib.ui.tr

/** A tracking number found in a mail, and whose it most likely is (core's parcels.guess). */
data class Parcel(val number: String, val carrier: String) {
	val carrierName get() = Tracking.NAMES[carrier] ?: tr("Parcel")
}

/**
 * Tracking numbers in mail ("Track in Calendar" adds them to core's watches,
 * where the Calendar app shows them). A number of a shape only a carrier uses
 * (UPS 1Z…, DHL 00340… / JJD… / XX123456789DE, Hermes H + 19 digits) counts
 * when the mail speaks of a parcel or a carrier at all; plain digits (DHL 12
 * or 20, DPD 14, GLS 11 or 12, Hermes 14 or 16) only right after a word like
 * "Sendungsnummer" or "tracking number" – order, customer and phone numbers
 * and IBANs are digits too.
 */
object Tracking {
	val NAMES = mapOf("dhl" to "DHL", "dpd" to "DPD", "hermes" to "Hermes", "gls" to "GLS", "ups" to "UPS")

	private val CARRIER = Regex("\\b(dhl|dpd|hermes|myhermes|gls|ups)\\b", RegexOption.IGNORE_CASE)
	private val PARCEL = Regex(
		"sendung|paket|tracking|track|lieferung|zustellung|versand|verschickt|shipment|shipped|parcel|package|delivery|colis",
		RegexOption.IGNORE_CASE,
	)

	// what stands right before a plain number that is one
	private val LEAD = Regex(
		"(sendungs?\\s*-?\\s*(nummer|nr\\.?|number|id)|paket\\s*-?\\s*(nummer|nr\\.?|schein)|tracking\\s*-?\\s*(nummer|number|nr\\.?|id|code)?|" +
			"track(ing)?\\s*(&|and|und)\\s*trace|sendungsverfolgung|parcel\\s*(number|no\\.?|id)|shipment\\s*(number|no\\.?|id)|" +
			"lieferschein\\s*-?\\s*nr\\.?|verfolgungs\\s*-?\\s*nummer|tracking-id)\\s*[:#.]?\\s*$",
		RegexOption.IGNORE_CASE,
	)

	private val STRONG = listOf(
		Regex("1Z[0-9A-Z]{16}"),
		Regex("00340\\d{15}"),
		Regex("(JJD|JVGL)\\d{10,22}"),
		Regex("[A-Z]{2}\\d{9}DE"),
		Regex("H\\d{19}"),
	)
	private val PLAIN = Regex("\\d{11,20}")

	fun clean(number: String) = number.replace(Regex("[\\s-]"), "").uppercase()

	/** Every tracking number in [text] once, in order; [hint]: the sender and subject (a carrier's name). */
	fun find(text: String, hint: String = ""): List<Parcel> {
		val all = "$hint\n$text"
		val parcelish = PARCEL.containsMatchIn(all) || CARRIER.containsMatchIn(all)
		val found = LinkedHashMap<String, Parcel>()
		// candidates: single words, and digits written in groups of 3–5 ("0034 0434 1612 3456 7890")
		val words = Regex("(?<![A-Za-z0-9])(?:\\d{3,5}(?:[ -]\\d{3,5}){2,6}|[A-Za-z0-9]{8,35})(?![A-Za-z0-9])").findAll(text)
		for (match in words) {
			val number = clean(match.value)
			if (number.length < 11 || number.count { it.isDigit() } < 9 || number in found) continue
			val strong = STRONG.any { it.matches(number) }
			val plain = !strong && PLAIN.matches(number) && plainFits(number)
			if (!strong && !plain) continue
			if (strong && !parcelish) continue
			if (plain) {
				val before = text.substring((match.range.first - 60).coerceAtLeast(0), match.range.first)
				if (!LEAD.containsMatchIn(before)) continue
				if (looksLikeOther(text, match.range)) continue
			}
			found[number] = Parcel(number, guess(number, all))
		}
		return found.values.toList()
	}

	private fun plainFits(n: String) = n.length in listOf(11, 12, 14, 16, 20)

	/** a phone number (+49 …) or an IBAN (DE89 3704 …) that happens to be digits */
	private fun looksLikeOther(text: String, range: IntRange): Boolean {
		val before = text.substring((range.first - 6).coerceAtLeast(0), range.first)
		return before.contains('+') || Regex("[A-Z]{2}\\d{2}\\s?$").containsMatchIn(before)
	}

	/** core's parcels.guess: a carrier named in the mail whose shape fits first, then the shape */
	fun guess(number: String, hint: String = ""): String {
		val n = clean(number)
		val low = hint.lowercase()
		for (carrier in listOf("dhl", "dpd", "hermes", "gls", "ups")) {
			val named = Regex("(^|[^a-z])$carrier([^a-z]|$)").containsMatchIn(low) || (carrier == "hermes" && "myhermes" in low)
			if (named && fits(carrier, n)) return carrier
		}
		return when {
			Regex("1Z[0-9A-Z]{16}").matches(n) -> "ups"
			Regex("H\\d{19}").matches(n) -> "hermes"
			Regex("(JJD|JVGL)\\d{10,22}|00340\\d{15}|\\d{20}|[A-Z]{2}\\d{9}DE").matches(n) -> "dhl"
			Regex("\\d{14}").matches(n) -> "dpd"
			Regex("\\d{12}").matches(n) -> "dhl"
			Regex("\\d{11}").matches(n) -> "gls"
			else -> "other"
		}
	}

	fun fits(carrier: String, n: String): Boolean = when (carrier) {
		"ups" -> Regex("1Z[0-9A-Z]{16}").matches(n)
		"hermes" -> Regex("H\\d{19}|\\d{14}|\\d{16}").matches(n)
		"dhl" -> Regex("(JJD|JVGL)\\d{10,22}|\\d{12}|\\d{20}|00340\\d{15}|[A-Z]{2}\\d{9}DE").matches(n)
		"dpd" -> Regex("\\d{14}|0\\d{13}").matches(n)
		"gls" -> Regex("\\d{11,12}|[A-Z0-9]{8}").matches(n)
		else -> true
	}
}
