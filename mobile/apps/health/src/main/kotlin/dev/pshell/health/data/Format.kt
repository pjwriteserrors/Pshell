package dev.pshell.health.data

import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.Lang
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

/** The app's texts for numbers and times (the mockup's: "6 h 40", "0.8 L", "7 240"). */
object Format {
	var zone: ZoneId = ZoneId.systemDefault()

	/** minutes → "6 h 40", under an hour "21 min" */
	fun hm(minutes: Int): String = if (minutes < 60) tr("%d min", minutes) else "${minutes / 60} h ${"%02d".format(minutes % 60)}"

	/** seconds → "5 h 10" / "54 min" */
	fun duration(seconds: Long): String = hm((seconds / 60).toInt())

	/** ml → "0.8 L" (one decimal; 1.25 L keeps two) */
	fun litres(ml: Int): String = if (ml % 100 == 0 || ml % 50 != 0) "%.1f L".format(Locale.ROOT, ml / 1000.0) else "%.2f L".format(Locale.ROOT, ml / 1000.0)

	/** 7240 → "7 240" */
	fun count(n: Int): String {
		val digits = kotlin.math.abs(n).toString()
		val grouped = digits.reversed().chunked(3).joinToString(" ").reversed()
		return if (n < 0) "−$grouped" else grouped
	}

	fun clock(epoch: Long): String = Instant.ofEpochSecond(epoch).atZone(zone).toLocalTime().let { "%02d:%02d".format(it.hour, it.minute) }

	fun date(epoch: Long): String = Instant.ofEpochSecond(epoch).atZone(zone).toLocalDate().toString()

	fun today(now: Long = System.currentTimeMillis() / 1000): String = date(now)

	/** "M" for a date (the bars' letters) */
	fun letter(date: String): String = LocalDate.parse(date).dayOfWeek.getDisplayName(TextStyle.NARROW, Lang.locale)

	fun weekday(date: String): String = LocalDate.parse(date).dayOfWeek.getDisplayName(TextStyle.FULL, Lang.locale)

	/** −4 hPa (a real minus) */
	fun signed(value: Double): String = (if (value < 0) "−" else "+") + Math.round(kotlin.math.abs(value)).toString()

	/** the dates [n] back to [today], oldest first */
	fun lastDays(today: String, n: Int): List<String> {
		val end = LocalDate.parse(today)
		return (n - 1 downTo 0).map { end.minusDays(it.toLong()).toString() }
	}

	/** an alarm's days: bit 0 Monday … bit 6 Sunday → "Mon–Fri", "Sat, Sun", "Once", "Every day" */
	fun days(mask: Int): String {
		val names = java.time.DayOfWeek.entries.map { it.getDisplayName(TextStyle.SHORT, Lang.locale).trimEnd('.') }
		val on = (0 until 7).filter { mask and (1 shl it) != 0 }
		return when {
			on.isEmpty() -> tr("Once")
			on.size == 7 -> tr("Every day")
			on.size >= 3 && on.last() - on.first() == on.size - 1 -> "${names[on.first()]}–${names[on.last()]}"
			else -> on.joinToString(", ") { names[it] }
		}
	}
}
