package dev.pshell.core.ui

import dev.pshell.lib.ui.*
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** Texts made from numbers and times, English like the shell. */
object Format {
	/** "Active now", "3 min ago", "2 h ago", "4 d ago", "Nov 12" */
	fun ago(at: Double?, now: Double = System.currentTimeMillis() / 1000.0, recent: String = "Just now"): String {
		if (at == null || at <= 0) return "Never"
		val seconds = (now - at).coerceAtLeast(0.0)
		return when {
			seconds < 90 -> recent
			seconds < 3600 -> "${(seconds / 60).roundToInt()} min ago"
			seconds < 86400 -> "${(seconds / 3600).roundToInt()} h ago"
			seconds < 86400 * 14 -> "${(seconds / 86400).roundToInt()} d ago"
			else -> date(at)
		}
	}

	fun date(at: Double, zone: ZoneId = ZoneId.systemDefault()): String =
		DateTimeFormatter.ofPattern("MMM d", Locale.ENGLISH).withZone(zone).format(Instant.ofEpochMilli((at * 1000).toLong()))

	fun time(at: Double, h24: Boolean = true, zone: ZoneId = ZoneId.systemDefault()): String =
		DateTimeFormatter.ofPattern(if (h24) "H:mm" else "h:mm a", Locale.ENGLISH).withZone(zone).format(Instant.ofEpochMilli((at * 1000).toLong()))

	/** "9:38" today, "yesterday", else "Nov 12"; "" without a time */
	fun clock(at: Double, now: Double = System.currentTimeMillis() / 1000.0, zone: ZoneId = ZoneId.systemDefault()): String {
		if (at <= 0) return ""
		val day = Instant.ofEpochMilli((at * 1000).toLong()).atZone(zone).toLocalDate()
		val today = Instant.ofEpochMilli((now * 1000).toLong()).atZone(zone).toLocalDate()
		return when (day) {
			today -> time(at, zone = zone)
			today.minusDays(1) -> "yesterday"
			else -> date(at, zone)
		}
	}

	/** "2.1 / 7.8 GB" from megabytes */
	fun gb(usedMb: Double, totalMb: Double) = String.format(Locale.ENGLISH, "%.1f / %.1f GB", usedMb / 1024, totalMb / 1024)

	/** "310 MB" from bytes */
	fun mb(bytes: Long) = if (bytes >= 1024L * 1024 * 1024) String.format(Locale.ENGLISH, "%.1f GB", bytes / 1073741824.0) else "${bytes / 1048576} MB"

	fun percent(fill: Float) = "${(fill * 100).roundToInt()} %"

	fun decimal(value: Double) = String.format(Locale.ENGLISH, "%.2f", value)

	fun kind(kind: String) = when (kind) {
		"pc" -> "PC"
		"laptop" -> "Laptop"
		"phone" -> "Phone"
		"tablet" -> "Tablet"
		"watch" -> "Watch"
		else -> "Device"
	}

	fun kindIcon(kind: String) = when (kind) {
		"pc" -> "monitor"
		"laptop" -> "laptop"
		"phone", "tablet" -> "cellphone"
		"watch" -> "watch_variant"
		else -> "devices"
	}

	/** The security log's kinds as words. */
	fun logKind(kind: String) = when (kind) {
		"login" -> "Sign-in"
		"login_failed" -> "Failed sign-in"
		"locked" -> "Locked out"
		"logout" -> "Sign-out"
		"confirm" -> "Password confirmed"
		"device_added" -> "Device added"
		"device_revoked" -> "Device removed"
		"device_changed" -> "Device changed"
		"token_rotated" -> "New token"
		"device_token" -> "App token added"
		"password_changed" -> "Password changed"
		"totp_on" -> "Two-factor on"
		"totp_off" -> "Two-factor off"
		"user_added" -> "User added"
		"user_removed" -> "User removed"
		"container_action" -> "Service action"
		"pressure" -> "Memory pressure"
		"service_down" -> "Service down"
		"service_up" -> "Service up"
		"device_woken" -> "Woken"
		"device_command" -> "Command"
		else -> kind.replace('_', ' ').replaceFirstChar { it.uppercase() }
	}
}
