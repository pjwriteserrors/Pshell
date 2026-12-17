package dev.pshell.files.data

import dev.pshell.lib.ui.tr
import dev.pshell.lib.ui.Lang
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToLong

/** Sizes, speeds and times as the mockup writes them. */
object Format {
	private val units = listOf("B", "KB", "MB", "GB", "TB")

	/** seconds or ms (anything before 1973 in ms is seconds) → ms */
	fun millis(value: Double): Long = if (value <= 0) 0 else if (value < 1e11) (value * 1000).toLong() else value.toLong()

	private fun unitOf(bytes: Long): Int {
		var unit = 0
		var value = bytes.toDouble()
		while (value >= 1000 && unit < units.lastIndex) {
			value /= 1024
			unit++
		}
		return unit
	}

	private fun number(bytes: Long, unit: Int): String {
		val value = bytes / Math.pow(1024.0, unit.toDouble())
		return when {
			unit == 0 -> bytes.toString()
			value >= 100 -> value.roundToLong().toString()
			value >= 10 -> String.format(Locale.US, "%.1f", value).removeSuffix(".0")
			else -> String.format(Locale.US, "%.2f", value).trimEnd('0').removeSuffix(".").ifEmpty { "0" }
		}
	}

	/** 3.8 MB */
	fun size(bytes: Long): String {
		if (bytes < 0) return ""
		val unit = unitOf(bytes)
		return "${number(bytes, unit)} ${units[unit]}"
	}

	/** 782 of 1.26 GB, 0.4 of 1.4 MB (the part in the whole's unit) */
	fun of(part: Long, whole: Long): String {
		if (whole <= 0) return size(part)
		val unit = unitOf(whole)
		val done = part / Math.pow(1024.0, unit.toDouble())
		val first = if (done >= 100 || unit == 0) done.roundToLong().toString() else String.format(Locale.US, "%.1f", done).removeSuffix(".0")
		return tr("%s of %s", first, size(whole))
	}

	/** 11.8 MB/s */
	fun speed(bytesPerSecond: Double): String = size(bytesPerSecond.toLong().coerceAtLeast(0)) + "/s"

	/** 41 s, 4 min, 1 h 32 min; "" when unknown */
	fun eta(seconds: Double): String {
		if (seconds < 0 || seconds.isNaN() || seconds.isInfinite()) return ""
		val s = seconds.roundToLong()
		return when {
			s < 60 -> tr("%d s", s)
			s < 3600 -> tr("%d min", s / 60)
			s < 86400 -> if ((s % 3600) / 60 == 0L) tr("%d h", s / 3600) else tr("%d h %d min", s / 3600, (s % 3600) / 60)
			else -> tr("%d d", s / 86400)
		}
	}

	private val clock = DateTimeFormatter.ofPattern("HH:mm", Locale.ROOT)
	private val day get() = DateTimeFormatter.ofPattern(if (Lang.de) "d. MMM, HH:mm" else "MMM d, HH:mm", Lang.locale)
	private val date get() = DateTimeFormatter.ofPattern(if (Lang.de) "d. MMM" else "MMM d", Lang.locale)

	/** 19:40 today, Dec 7, 14:20 before */
	fun time(ms: Long, zone: ZoneId = ZoneId.systemDefault(), today: LocalDate = LocalDate.now(zone)): String {
		if (ms <= 0) return ""
		val at = Instant.ofEpochMilli(ms).atZone(zone)
		return if (at.toLocalDate() == today) at.format(clock) else at.format(day)
	}

	/** Dec 3 */
	fun date(ms: Long, zone: ZoneId = ZoneId.systemDefault()): String = if (ms <= 0) "" else Instant.ofEpochMilli(ms).atZone(zone).format(date)

	/** now, 5 min ago, 2 h ago, Dec 3 */
	fun ago(ms: Long, now: Long = System.currentTimeMillis()): String {
		if (ms <= 0) return tr("Offline")
		val minutes = (now - ms) / 60_000
		return when {
			minutes < 1 -> tr("now")
			minutes < 60 -> tr("%d min ago", minutes)
			minutes < 24 * 60 -> tr("%d h ago", minutes / 60)
			else -> date(ms)
		}
	}

	/** ~/Pictures for a path below the home */
	fun short(path: String, home: String): String = when {
		home.isNotEmpty() && path == home -> "~"
		home.isNotEmpty() && path.startsWith("$home/") -> "~" + path.removePrefix(home)
		else -> path
	}

	/** what a magnet or torrent link is called (its dn=, else its last part) */
	fun torrentName(uri: String): String {
		Regex("[?&]dn=([^&]+)").find(uri)?.let { match ->
			return runCatching { java.net.URLDecoder.decode(match.groupValues[1], "UTF-8") }.getOrDefault(match.groupValues[1])
		}
		return if (uri.startsWith("magnet:")) uri.take(40) + "…" else uri.substringAfterLast('/').removeSuffix(".torrent")
	}

	fun isTorrent(text: String): Boolean {
		val value = text.trim()
		return value.startsWith("magnet:?", ignoreCase = true) || (Regex("^https?://\\S+\\.torrent(\\?\\S*)?$", RegexOption.IGNORE_CASE).matches(value))
	}
}
