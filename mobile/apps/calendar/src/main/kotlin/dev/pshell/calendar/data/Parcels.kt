package dev.pshell.calendar.data

import dev.pshell.lib.ui.Lang
import dev.pshell.lib.ui.trn
import dev.pshell.lib.ui.tr
import java.net.URLDecoder

/** A parcel's state in words and as the mockup's four-part track. */
object Parcels {
	const val SEGMENTS = 4

	fun carrierName(carrier: String) = when (carrier) {
		"dhl" -> "DHL"
		"dpd" -> "DPD"
		"hermes" -> "Hermes"
		"gls" -> "GLS"
		"ups" -> "UPS"
		else -> tr("Parcel")
	}

	/**
	 * How many of the four parts are lit: announced 1, on its way (handed
	 * over, in transit, depot) 2, out for delivery 3, at the pickup point or
	 * delivered 4. Core's stages are 0–5 (parcels.py STAGES); null: nothing known.
	 */
	fun lit(stage: Int?, state: String): Int = when {
		state == "delivered" -> 4
		state == "pickup" -> 4
		state == "out" -> 3
		stage == null -> if (state == "info") 1 else 0
		stage <= 0 -> 1
		stage <= 3 -> 2
		stage == 4 -> 3
		else -> 4
	}

	/** "out for delivery", "at pickup point", … */
	fun stateText(state: String, stage: Int?): String = when (state) {
		"delivered" -> tr("delivered")
		"pickup" -> tr("at pickup point")
		"out" -> tr("out for delivery")
		"problem" -> tr("problem")
		"info" -> tr("announced")
		"manual" -> tr("no status")
		"transit" -> when (stage) {
			1 -> tr("handed over")
			3 -> tr("in the depot")
			else -> tr("on its way")
		}
		else -> when (stage) {
			0 -> tr("announced")
			1 -> tr("handed over")
			2 -> tr("on its way")
			3 -> tr("in the depot")
			4 -> tr("out for delivery")
			5 -> tr("delivered")
			else -> tr("waiting")
		}
	}

	fun icon(state: String, done: Boolean) = when {
		done -> "check_circle_outline"
		state == "pickup" -> "store_outline"
		state == "out" -> "truck_delivery_outline"
		state == "problem" -> "alert_outline"
		else -> "package_variant_closed"
	}

	/** The steps of the parcel screen: the five stages after "announced", up to the one it is at. */
	val steps: List<String> get() = listOf(tr("Announced"), tr("Handed over"), tr("On its way"), tr("In the depot"), tr("Out for delivery"), tr("Delivered"))

	private val query = listOf("piececode", "idc", "tracknum", "tracknumbers", "trackingnumber", "tracking_number", "parcelnumber", "nums", "match", "q")

	/**
	 * A tracking number in shared text or a link (a shop's mail, a carrier's
	 * page); null when there is none. Shapes like core's parcels.guess.
	 */
	fun numberIn(text: String): String? {
		val trimmed = text.trim()
		// a link: the number in its query, fragment or last path part
		Regex("https?://\\S+").find(trimmed)?.value?.let { url ->
			val decoded = runCatching { URLDecoder.decode(url, "UTF-8") }.getOrDefault(url)
			for (key in query) {
				Regex("[?&#]$key=([A-Za-z0-9 ,-]+)", RegexOption.IGNORE_CASE).find(decoded)?.groupValues?.get(1)
					?.split(',')?.firstOrNull()?.let(::clean)?.takeIf(::looksLike)?.let { return it }
			}
			decoded.substringBefore('?').split('/', '#').reversed().map(::clean).firstOrNull(::looksLike)?.let { return it }
		}
		val whole = clean(trimmed)
		if (looksLike(whole)) return whole
		// single words, and digits written in groups ("0034 0434 1610 …")
		val words = Regex("[A-Za-z0-9]+").findAll(trimmed).map { it.value } + Regex("\\d+(?:[ -]\\d+)+").findAll(trimmed).map { it.value }
		return words.map(::clean).filter(::looksLike).maxWithOrNull(compareBy<String> { score(it) }.thenBy { it.length })
	}

	fun clean(number: String) = number.replace(Regex("[\\s-]"), "").uppercase()

	/** core's NUMBER (8–35 letters and digits) with digits in it and a known shape scoring first */
	fun looksLike(n: String) = Regex("^[A-Z0-9]{8,35}$").matches(n) && n.count { it.isDigit() } >= 6

	private fun score(n: String): Int = when {
		Regex("1Z[0-9A-Z]{16}").matches(n) -> 10
		Regex("H\\d{19}").matches(n) -> 10
		Regex("(JJD|JVGL)\\d{10,22}|00340\\d{15}|\\d{20}|[A-Z]{2}\\d{9}DE").matches(n) -> 9
		Regex("\\d{11,14}").matches(n) -> 5
		else -> n.count { it.isDigit() } / 4
	}

	/** carrier words around a number ("DHL", "myhermes", a carrier's host) for core's detect */
	fun hint(text: String): String = Regex("dhl|dpd|hermes|gls|ups", RegexOption.IGNORE_CASE).findAll(text).map { it.value.lowercase() }.distinct().joinToString(" ")
}
