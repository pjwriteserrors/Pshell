package dev.pshell.smarthome.data

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToLong

/** Numbers and keys of the meter: "14,101", "Dec 1", the keypad's text, the reading before a day. */
object MeterEntry {
	private const val DIGITS = 8

	/** "14,101" (one decimal only when it has one) */
	fun kwh(value: Double): String {
		val whole = (value * 10).roundToLong()
		return if (whole % 10 == 0L) "%,d".format(Locale.ENGLISH, whole / 10) else "%,.1f".format(Locale.ENGLISH, value)
	}

	fun day(at: Double, zone: ZoneId = ZoneId.systemDefault()): LocalDate = Instant.ofEpochMilli((at * 1000).toLong()).atZone(zone).toLocalDate()

	fun dayText(date: LocalDate): String = date.format(DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH))

	/** the keypad: digits, one "." with one decimal, "<" deletes */
	fun press(text: String, key: Char): String = when {
		key == '<' -> text.dropLast(1)
		key == '.' -> if ('.' in text) text else (text.ifEmpty { "0" } + ".")
		!key.isDigit() -> text
		'.' in text -> if (text.substringAfter('.').isEmpty()) text + key else text
		text == "0" -> key.toString()
		text.length >= DIGITS -> text
		else -> text + key
	}

	fun value(text: String): Double? = text.trimEnd('.').toDoubleOrNull()

	/** the keypad's text grouped: "14108" → "14,108", "14108." → "14,108." */
	fun shown(text: String): String {
		if (text.isEmpty()) return "0"
		val whole = text.substringBefore('.').toLongOrNull() ?: 0L
		val grouped = "%,d".format(Locale.ENGLISH, whole)
		return if ('.' in text) grouped + "." + text.substringAfter('.') else grouped
	}

	/** the reading before a day (one on that day is replaced by the new one) */
	fun before(readings: List<MeterReading>, on: LocalDate, zone: ZoneId = ZoneId.systemDefault()): MeterReading? =
		readings.filter { day(it.at, zone) < on }.maxByOrNull { it.at }

	/** "03-01" → "Mar 1" */
	fun monthDay(value: String?): String = value?.let {
		runCatching { dayText(LocalDate.parse("2024-$it")) }.getOrNull()
	} ?: "–"
}
