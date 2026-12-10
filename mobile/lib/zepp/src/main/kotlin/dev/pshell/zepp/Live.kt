package dev.pshell.zepp

/**
 * Live heart rate (endpoint 0x001d, as scripts/amazfit `realtime_hr` and Gadgetbridge's
 * ZeppOsHeartRateService): `04 01` starts it, `04 02` about every second keeps it
 * going, `04 00` stops it; the values come on the standard Heart Rate Measurement.
 */
object HeartRate {
	const val ENDPOINT = 0x001d
	const val MEASUREMENT = "00002a37-0000-1000-8000-00805f9b34fb"
	const val STOP = 0
	const val START = 1
	const val CONTINUE = 2
	const val KEEP_ALIVE_MS = 1000L
	const val STALE_MS = 5000L

	fun command(mode: Int) = byteArrayOf(0x04, mode.toByte())

	/** A Heart Rate Measurement (flags, then bpm as u8, or u16 with flag bit 0); null for none or 0. */
	fun parse(value: ByteArray): Int? {
		if (value.size < 2) return null
		val flags = value[0].toInt()
		val bpm = if (flags and 1 != 0) {
			if (value.size < 3) return null
			(value[1].toInt() and 0xFF) or ((value[2].toInt() and 0xFF) shl 8)
		} else value[1].toInt() and 0xFF
		return bpm.takeIf { it in 1..250 }
	}
}

/**
 * A short buzz: the watch tries a vibration pattern (endpoint 0x0018, `03 kind custom test n [on off]…`
 * with test = 1, as the PC's "try" button does). Tried patterns are not kept.
 */
object Buzz {
	const val ENDPOINT = 0x0018
	const val KIND = 4  // goal_notification

	enum class Kind(val onOff: List<Int>) {
		SET_DONE(listOf(150, 0)),
		REST_OVER(listOf(250, 120, 250, 120, 500, 0)),
	}

	fun command(onOff: List<Int>, kind: Int = KIND): ByteArray {
		val times = onOff.map { it.coerceIn(0, 10_000) }.take(20).let { if (it.size % 2 == 1) it + 0 else it }
		val out = ArrayList<Byte>()
		out += listOf(0x03, kind, 1, 1, times.size / 2).map { it.toByte() }
		for (t in times) { out += t.toByte(); out += (t shr 8).toByte() }
		return out.toByteArray()
	}
}
