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
	fun ago(at: Double?, now: Double = System.currentTimeMillis() / 1000.0, recent: String = tr("Just now")): String {
		if (at == null || at <= 0) return tr("Never")
		val seconds = (now - at).coerceAtLeast(0.0)
		return when {
			seconds < 90 -> recent
			seconds < 3600 -> tr("%d min ago", (seconds / 60).roundToInt())
			seconds < 86400 -> tr("%d h ago", (seconds / 3600).roundToInt())
			seconds < 86400 * 14 -> tr("%d d ago", (seconds / 86400).roundToInt())
			else -> date(at)
		}
	}

	fun date(at: Double, zone: ZoneId = ZoneId.systemDefault()): String =
		DateTimeFormatter.ofPattern(if (Lang.de) "d. MMM" else "MMM d", Lang.locale).withZone(zone).format(Instant.ofEpochMilli((at * 1000).toLong()))

	fun time(at: Double, h24: Boolean = true, zone: ZoneId = ZoneId.systemDefault()): String =
		DateTimeFormatter.ofPattern(if (h24) "H:mm" else "h:mm a", Lang.locale).withZone(zone).format(Instant.ofEpochMilli((at * 1000).toLong()))

	/** "9:38" today, tr("yesterday"), else "Nov 12"; "" without a time */
	fun clock(at: Double, now: Double = System.currentTimeMillis() / 1000.0, zone: ZoneId = ZoneId.systemDefault()): String {
		if (at <= 0) return ""
		val day = Instant.ofEpochMilli((at * 1000).toLong()).atZone(zone).toLocalDate()
		val today = Instant.ofEpochMilli((now * 1000).toLong()).atZone(zone).toLocalDate()
		return when (day) {
			today -> time(at, zone = zone)
			today.minusDays(1) -> tr("yesterday")
			else -> date(at, zone)
		}
	}

	/** "2.1 / 7.8 GB" from megabytes */
	fun gb(usedMb: Double, totalMb: Double) = String.format(Lang.locale, "%.1f / %.1f GB", usedMb / 1024, totalMb / 1024)

	/** "310 MB" from bytes */
	fun mb(bytes: Long) = if (bytes >= 1024L * 1024 * 1024) String.format(Lang.locale, "%.1f GB", bytes / 1073741824.0) else "${bytes / 1048576} MB"

	fun percent(fill: Float) = "${(fill * 100).roundToInt()} %"

	fun decimal(value: Double) = String.format(Lang.locale, "%.2f", value)

	fun kind(kind: String) = when (kind) {
		"pc" -> "PC"
		"laptop" -> tr("Laptop")
		"phone" -> tr("Phone")
		"tablet" -> tr("Tablet")
		"watch" -> tr("Watch")
		else -> tr("Device")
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
		"login" -> tr("Sign-in")
		"login_failed" -> tr("Failed sign-in")
		"locked" -> tr("Locked out")
		"logout" -> tr("Sign-out")
		"confirm" -> tr("Password confirmed")
		"device_added" -> tr("Device added")
		"device_revoked" -> tr("Device removed")
		"device_changed" -> tr("Device changed")
		"token_rotated" -> tr("New token")
		"device_token" -> tr("App token added")
		"password_changed" -> tr("Password changed")
		"totp_on" -> tr("Two-factor on")
		"totp_off" -> tr("Two-factor off")
		"user_added" -> tr("User added")
		"user_removed" -> tr("User removed")
		"container_action" -> tr("Service action")
		"pressure" -> tr("Memory pressure")
		"service_down" -> tr("Service down")
		"service_up" -> tr("Service up")
		"device_woken" -> tr("Woken")
		"device_command" -> tr("Command")
		else -> kind.replace('_', ' ').replaceFirstChar { it.uppercase() }
	}
}
