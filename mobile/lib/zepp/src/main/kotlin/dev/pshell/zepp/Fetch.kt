package dev.pshell.zepp

import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Calendar
import java.util.TimeZone
import java.util.zip.CRC32

/**
 * What the watch measured, over Zepp OS (endpoint 0x004B controls, characteristic
 * 0x0005 carries the data) – the same as scripts/amazfit/zepp/fetch.py. The data
 * is acked with 0x09: it stays on the watch, so the PC gets it as well.
 * Workouts come one at a time (Workouts.kt): the summary of the first from
 * `since` on, its track asked from its start, the next asked from its end.
 */
/**
 * [nothing]: the watch has nothing of a kind from `since` on (its first round answered with no data).
 * [reached]: a kind kept a minute at a time has its data up to there, minutes without a value included.
 */
class Fetcher(
	private val send: (ByteArray) -> Unit, private val done: (String, List<JSONObject>) -> Unit,
	private val nothing: (String, Long) -> Unit = { _, _ -> }, private val reached: (String, Long) -> Unit = { _, _ -> },
	private val log: (String) -> Unit = {}, private val finished: () -> Unit,
) {
	companion object {
		const val DATA = "00000005-0000-3512-2118-0009af100700"
		const val ENDPOINT = 0x004B
		val TYPES = linkedMapOf(
			"activity" to 0x01, "heart_manual" to 0x02, "pai" to 0x0D, "stress_manual" to 0x12, "stress" to 0x13, "spo2" to 0x25,
			"temperature" to 0x2E, "breathing" to 0x38, "resting" to 0x3A, "heart_max" to 0x3D, "sleep" to 0x48, "hrv" to 0x49,
			"spo2_sleep" to 0x26, "workout" to 0x05,
		)
		/** asked only right after a workout's summary, from its start (HuamiFetchDataType.java SPORTS_DETAILS) */
		val CODES = TYPES + ("workout_detail" to 0x06)

		/** a sleep record: 594 bytes, at most 100 stages of 5 bytes from 0x56, the sums at 0x24A */
		const val SLEEP_RECORD = 594
		const val MAX_STAGES = 100
		/** the longest a session may be (minutes) */
		const val MAX_SPAN = 1200
		/** the kinds kept a minute at a time: their bytes a minute */
		val PER_MINUTE = mapOf("activity" to 8, "stress" to 1, "temperature" to 8)
		/**
		 * What is fetched again every time (s): a record still open (a night, a
		 * workout going on) holds `since` back only this long, minutes without a
		 * value are asked again only this far back.
		 */
		const val REREAD = 36 * 3600L

		fun timeBytes(epoch: Long): ByteArray {
			val c = Calendar.getInstance().apply { timeInMillis = epoch * 1000 }
			val b = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
			b.putShort(c.get(Calendar.YEAR).toShort()).put((c.get(Calendar.MONTH) + 1).toByte()).put(c.get(Calendar.DAY_OF_MONTH).toByte())
				.put(c.get(Calendar.HOUR_OF_DAY).toByte()).put(c.get(Calendar.MINUTE).toByte()).put(0)
				.put((c.timeZone.getOffset(c.timeInMillis) / 900000).toByte())
			return b.array()
		}

		fun parseTime(p: ByteArray, at: Int): Long {
			val b = ByteBuffer.wrap(p, at, 8).order(ByteOrder.LITTLE_ENDIAN)
			val c = Calendar.getInstance(TimeZone.getTimeZone("UTC"))
			c.clear()
			c.set(b.short.toInt(), b.get() - 1, b.get().toInt(), b.get().toInt(), b.get().toInt(), b.get().toInt())
			return c.timeInMillis / 1000 - b.get() * 900L
		}

		private fun o(vararg pairs: Pair<String, Any>) = JSONObject().apply { pairs.forEach { put(it.first, it.second) } }

		/** → samples, each with "t" (epoch s); an unfinished sleep record comes as {"t", "incomplete": true}. */
		fun parse(kind: String, start: Long, d: ByteArray): List<JSONObject> {
			val b = ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN)
			val u = { i: Int -> d[i].toInt() and 0xFF }
			val out = ArrayList<JSONObject>()
			when (kind) {
				// 8 bytes a minute: kind, intensity, steps, heart rate, ?, sleep, deep, rem
				"activity" -> for (i in 0 until d.size - 7 step 8) out.add(o("t" to start + i / 8 * 60, "k" to u(i), "i" to u(i + 1), "s" to u(i + 2), "h" to u(i + 3), "sl" to u(i + 5), "d" to u(i + 6), "r" to u(i + 7)))
				"stress" -> for (i in d.indices) if (u(i) != 0xFF && u(i) != 0) out.add(o("t" to start + i * 60L, "v" to u(i)))
				"stress_manual" -> for (i in 0 until d.size - 4 step 5) {
					val v = u(i + 4)
					if (v != 0xFF && v != 0) out.add(o("t" to (b.getInt(i).toLong() and 0xFFFFFFFFL), "v" to v))
				}
				"temperature" -> for (i in 0 until d.size - 7 step 8) {
					val v = b.getShort(i + 2).toInt()
					if (v in -999..5999 && v != 0) out.add(o("t" to start + i / 8 * 60, "v" to v / 100.0))
				}
				"spo2" -> if (d.isNotEmpty() && d[0].toInt() == 2) for (i in 1 until d.size - 64 step 65) {
					val raw = d[i + 4].toInt()
					val v = if (raw < 0) raw + 128 else raw
					if (v in 70..100) out.add(o("t" to (b.getInt(i).toLong() and 0xFFFFFFFFL), "v" to v))
				}
				"resting", "heart_manual", "heart_max" -> for (i in 0 until d.size - 5 step 6) {
					val v = u(i + 5)
					if (v in 25..230) out.add(o("t" to (b.getInt(i).toLong() and 0xFFFFFFFFL), "v" to v))
				}
				"hrv" -> for (i in 0 until d.size - 5 step 6) {
					val v = u(i + 5)
					if (v in 1..250) out.add(o("t" to (b.getInt(i).toLong() and 0xFFFFFFFFL), "v" to v))
				}
				"breathing" -> for (i in 0 until d.size - 7 step 8) {
					val v = u(i + 5)
					if (v in 4..40) out.add(o("t" to (b.getInt(i).toLong() and 0xFFFFFFFFL), "v" to v))
				}
				"pai" -> for (i in 0 until d.size - 101 step 102) {
					if (u(i) != 5) continue
					out.add(o("t" to (b.getInt(i + 1).toLong() and 0xFFFFFFFFL), "low" to round1(b.getFloat(i + 37)), "mod" to round1(b.getFloat(i + 41)), "high" to round1(b.getFloat(i + 45)),
						"minLow" to b.getShort(i + 49).toInt(), "minMod" to b.getShort(i + 51).toInt(), "minHigh" to b.getShort(i + 53).toInt(),
						"today" to round1(b.getFloat(i + 55)), "total" to round1(b.getFloat(i + 59))))
				}
				"sleep" -> for (i in 0 until d.size - (SLEEP_RECORD - 1) step SLEEP_RECORD) out.add(sleepSession(d.copyOfRange(i, i + SLEEP_RECORD)))
				// FetchSpo2SleepOperation.java: version 2, then 30 bytes each – time(4) spo2 duration
				// high(6) low(6) signal quality(8) extend(4); anything else is not read at all.
				// The Active 2 without measurements (2026-12-10, every record of three nights):
				// spo2 100, high 100 ×6, low 99 ×6, the six quality bytes 0 – no reading: a record
				// counts only when one of the six windows has a signal.
				"spo2_sleep" -> if (d.isNotEmpty() && d[0].toInt() == 2 && (d.size - 1) % 30 == 0) for (i in 1 until d.size step 30) {
					val v = u(i + 4)
					if (v in 70..100 && (18 until 24).any { u(i + it) != 0 }) out.add(o("t" to (b.getInt(i).toLong() and 0xFFFFFFFFL), "v" to v))
				}
				"workout" -> if (start != 0L) out.add(Workouts.summary(start, d))
				"workout_detail" -> Workouts.detail(start, d)?.let(out::add)
			}
			return out
		}

		/**
		 * Where the next fetch of a kind starts after these samples; null when none
		 * of them is finished. A workout's next summary is asked from its end, one
		 * minute later when it began and ended in the same minute
		 * (FetchSportsDetailsOperation.java), past an unreadable one by a minute.
		 */
		fun nextSince(kind: String, samples: List<JSONObject>): Long? {
			val done = samples.filter { !it.optBoolean("incomplete") }
			if (done.isEmpty()) return null
			if (kind == "workout") return done.maxOf {
				val t = it.getLong("t")
				if (it.optBoolean("broken")) t + 60 else it.getLong("end").let { end -> end + if (end / 60 == t / 60) 60 else 0 }
			}
			return done.maxOf { it.getLong("t") } + 60
		}

		private fun round1(f: Float) = Math.round(f.toDouble() * 10) / 10.0

		private val STAGE = mapOf(4 to "light", 5 to "deep", 8 to "rem", 7 to "wake")

		/**
		 * One sleep record. The times are minutes from the midnight before the
		 * one at offset 4. A session the watch has not finished yet has 0xFFFF as
		 * its end (and no sums): read as is, it made a night of 65 536 minutes
		 * (1092 h) dated 45 days ahead – it comes back as incomplete instead.
		 */
		fun sleepSession(s: ByteArray): JSONObject {
			val b = ByteBuffer.wrap(s).order(ByteOrder.LITTLE_ENDIAN)
			val t = b.getInt(0).toLong() and 0xFFFFFFFFL
			val base = (b.getInt(4).toLong() and 0xFFFFFFFFL) - 86400
			val startM = b.getShort(0x0A).toInt() and 0xFFFF
			val endM = b.getShort(0x0C).toInt() and 0xFFFF
			val span = endM + 1 - startM
			if (startM == 0xFFFF || endM == 0xFFFF || span !in 1..MAX_SPAN) return o("t" to t, "incomplete" to true)
			val stages = JSONArray()
			val sums = hashMapOf("light" to 0, "deep" to 0, "rem" to 0, "wake" to 0)
			for (n in 0 until minOf(MAX_STAGES, s[0x54].toInt() and 0xFF)) {
				val a = b.getShort(0x56 + 5 * n).toInt() and 0xFFFF
				val e = b.getShort(0x58 + 5 * n).toInt() and 0xFFFF
				if (a == 0xFFFF || e == 0xFFFF || e < a || a < startM - 5 || e > endM + 5) continue
				val kind = STAGE[s[0x5A + 5 * n].toInt()] ?: "light"
				stages.put(JSONArray().put(kind).put(base + a * 60).put(base + (e + 1) * 60))
				sums[kind] = sums[kind]!! + e + 1 - a
			}
			val rem = b.getShort(0x24A).toInt() and 0xFFFF
			val light = b.getShort(0x24C).toInt() and 0xFFFF
			val deep = b.getShort(0x24E).toInt() and 0xFFFF
			val awake = b.getShort(0x250).toInt() and 0xFFFF
			val summed = listOf(rem, light, deep, awake)
			val fromRecord = summed.all { it <= span } && summed.sum() <= span + 5 && !(summed.all { it == 0 } && stages.length() > 0)
			val score = (s[0x16].toInt() and 0xFF).takeIf { it <= 100 } ?: 0
			val avgHr = (s[0x15].toInt() and 0xFF).takeIf { it in 30..200 } ?: 0
			return o("t" to t, "bed" to base + startM * 60, "wake" to base + (endM + 1) * 60, "avgHr" to avgHr, "score" to score, "stages" to stages,
				"rem" to if (fromRecord) rem else sums["rem"]!!, "light" to if (fromRecord) light else sums["light"]!!,
				"deep" to if (fromRecord) deep else sums["deep"]!!, "awake" to if (fromRecord) awake else sums["wake"]!!)
		}
	}

	private fun stamp(t: Long) = java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.ROOT).format(java.util.Date(t * 1000))

	private class Current(val kind: String, val since: Long) {
		val buf = java.io.ByteArrayOutputStream()
		var counter = -1
		var ok = true
		var start = 0L
	}

	private val queue = ArrayDeque<Pair<String, Long>>()
	private val rounds = HashMap<String, Int>()
	private var current: Current? = null
	val busy get() = current != null

	fun start(since: Map<String, Long>) {
		queue.clear(); rounds.clear()
		val now = System.currentTimeMillis() / 1000
		for (k in TYPES.keys) queue.add(k to (since[k] ?: (now - 30 * 86400)))
		next()
	}

	/** Gives up on what is running (the link went). */
	fun cancel() {
		queue.clear()
		current = null
	}

	private fun next() {
		val (kind, since) = queue.removeFirstOrNull() ?: run { current = null; finished(); return }
		current = Current(kind, since)
		send(byteArrayOf(0x01, CODES[kind]!!.toByte()) + timeBytes(since))
	}

	fun onData(v: ByteArray) {
		val c = current ?: return
		if (v.isEmpty()) return
		if ((c.counter + 1) and 0xFF == (v[0].toInt() and 0xFF)) {
			c.counter = v[0].toInt() and 0xFF
			c.buf.write(v, 1, v.size - 1)
		} else c.ok = false
	}

	fun onControl(p: ByteArray) {
		val c = current ?: return
		if (p.size < 3 || p[0].toInt() != 0x10) return
		when (p[1].toInt()) {
			0x01 -> {
				if (p[2].toInt() != 1) return next()
				val length = ByteBuffer.wrap(p, 3, 4).order(ByteOrder.LITTLE_ENDIAN).int
				c.start = parseTime(p, 7)
				if (length == 0) log("${c.kind}: nothing since ${stamp(c.since)}")
				if (length == 0 && (rounds[c.kind] ?: 0) == 0) nothing(c.kind, c.since)
				send(if (length == 0) byteArrayOf(0x03, 0x09) else byteArrayOf(0x02))
			}
			0x02 -> {
				val data = c.buf.toByteArray()
				val crcOk = p.size < 7 || ByteBuffer.wrap(p, 3, 4).order(ByteOrder.LITTLE_ENDIAN).int == CRC32().apply { update(data) }.value.toInt()
				// a workout's track belongs to the start it was asked from
				val samples = if (c.ok && crcOk) parse(c.kind, if (c.kind == "workout_detail") c.since else c.start, data) else emptyList()
				send(byteArrayOf(0x03, 0x09))
				// a kind kept a minute at a time covers its minutes whether they hold a value or not
				val per = PER_MINUTE[c.kind]
				val reach = if (per != null && c.ok && crcOk && data.size >= per) c.start + data.size / per * 60L else null
				val open = samples.filter { it.optBoolean("incomplete") }.map { it.getLong("t") }
				log("${c.kind}: ${data.size} bytes, ${samples.size - open.size} samples" + (if (open.isEmpty()) "" else ", unfinished ${open.joinToString { stamp(it) }}") +
					" from ${stamp(c.start)}" + (if (reach != null) " to ${stamp(reach)}" else "") + (if (c.ok && crcOk) "" else " (broken)"))
				if (samples.isNotEmpty()) done(c.kind, samples)
				if (reach != null) reached(c.kind, reach)
				val until = samples.filter { !it.optBoolean("incomplete") }.maxOfOrNull { it.getLong("t") } ?: 0
				val n = (rounds[c.kind] ?: 0) + 1
				rounds[c.kind] = n
				val now = System.currentTimeMillis() / 1000
				if (c.kind == "workout") {
					// one workout a round: its track, then the next from its end
					val next = nextSince(c.kind, samples)
					if (next != null && next < now - 120 && n < 10 && next > c.since) queue.addFirst(c.kind to next)
					val w = samples.firstOrNull()
					if (w != null && w.has("end") && w.getLong("end") <= now) queue.addFirst("workout_detail" to w.getLong("t"))
				} else if (c.kind != "workout_detail") {
					// more than one batch: on from where this one ended
					val from = maxOf(if (until > 0) until + 60 else 0, reach ?: 0)
					if (from > c.since && from < now - 120 && n < 10) queue.addFirst(c.kind to from)
				}
			}
			0x03 -> next()
		}
	}
}
