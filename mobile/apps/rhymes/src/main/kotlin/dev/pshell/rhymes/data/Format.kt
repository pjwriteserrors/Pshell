package dev.pshell.rhymes.data

import dev.pshell.lib.ui.Lang
import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.trn
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale
import kotlin.math.roundToInt

object Format {
	/** 0:12, 1:05 */
	fun clock(seconds: Double): String {
		val total = seconds.coerceAtLeast(0.0).toInt()
		return "%d:%02d".format(total / 60, total % 60)
	}

	/** today, yesterday, Dec 2 */
	fun day(epoch: Double, today: LocalDate = LocalDate.now()): String {
		if (epoch <= 0) return ""
		val date = Instant.ofEpochMilli((epoch * 1000).toLong()).atZone(ZoneId.systemDefault()).toLocalDate()
		return when (ChronoUnit.DAYS.between(date, today)) {
			0L -> tr("today")
			1L -> tr("yesterday")
			else -> date.format(DateTimeFormatter.ofPattern(if (Lang.de) (if (date.year == today.year) "d. MMM" else "d. MMM yyyy") else if (date.year == today.year) "MMM d" else "MMM d, yyyy", Lang.locale))
		}
	}

	/** Tuesday, Dec 8 */
	fun weekday(date: String): String = runCatching {
		LocalDate.parse(date).format(DateTimeFormatter.ofPattern(if (Lang.de) "EEEE, d. MMM" else "EEEE, MMM d", Lang.locale))
	}.getOrDefault(date)

	fun bpm(value: Double): String = if (value <= 0) "" else if (value == value.roundToInt().toDouble()) "${value.roundToInt()} BPM" else "%.1f BPM".format(Locale.ROOT, value)

	fun speed(value: Float): String = (if (value == value.roundToInt().toFloat()) "%.0f" else if ((value * 10).roundToInt() / 10f == value) "%.1f" else "%.2f").format(Locale.ROOT, value) + "×"

	/** Days a day stays writable (daily.py KEEP_DAYS). */
	fun left(date: String, today: LocalDate = LocalDate.now()): Int = runCatching { (30 - ChronoUnit.DAYS.between(LocalDate.parse(date), today)).toInt().coerceAtLeast(0) }.getOrDefault(0)

	fun plural(count: Int, one: String, many: String) = trn(count, one, many)
}
