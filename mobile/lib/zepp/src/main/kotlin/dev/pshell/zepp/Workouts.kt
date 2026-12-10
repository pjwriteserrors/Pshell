package dev.pshell.zepp

import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Workouts as the watch hands them out (endpoint 0x004B, Fetch.kt), the same as
 * scripts/amazfit/zepp/fetch.py: 0x05 the summary of one workout, 0x06 its track.
 * The rules are Gadgetbridge's: FetchSportsSummaryOperation.java,
 * FetchSportsDetailsOperation.java, ZeppOsActivitySummaryParser.java (with
 * huami.proto's WorkoutSummary), ZeppOsActivityDetailsParser.java and
 * ZeppOsActivityType.java.
 */
object Workouts {
	/** ZeppOsActivityType.java: the summary's type code → Gadgetbridge's ActivityKind */
	val KINDS = mapOf(
		0x01 to "outdoor_running", 0x02 to "treadmill", 0x03 to "walking", 0x04 to "outdoor_cycling", 0x05 to "free_training", 0x06 to "pool_swim",
		0x07 to "swimming_openwater", 0x08 to "indoor_cycling", 0x09 to "elliptical_trainer", 0x0A to "outdoor_cycling", 0x0F to "hiking",
		0x11 to "tennis", 0x15 to "jump_roping", 0x17 to "rowing", 0x18 to "indoor_fitness", 0x28 to "indoor_walking", 0x29 to "curling",
		0x2C to "ice_skating", 0x2D to "indoor_ice_skating", 0x30 to "bmx", 0x31 to "hiit", 0x32 to "core_training", 0x33 to "aerobic_combo",
		0x34 to "strength_training", 0x35 to "stretching", 0x36 to "stair_climber", 0x37 to "flexibility", 0x39 to "stepper", 0x3B to "gymnastics",
		0x3C to "yoga", 0x3D to "pilates", 0x40 to "fishing", 0x41 to "sailing", 0x42 to "rowing", 0x43 to "skateboarding", 0x45 to "roller_skating",
		0x46 to "rock_climbing", 0x47 to "ballet", 0x48 to "belly_dance", 0x49 to "square_dance", 0x4A to "street_dance", 0x4B to "ballroom_dance",
		0x4C to "dance", 0x4D to "zumba", 0x4E to "cricket", 0x4F to "baseball", 0x50 to "bowling", 0x51 to "squash", 0x55 to "basketball",
		0x56 to "softball", 0x57 to "gateball", 0x58 to "volleyball", 0x59 to "table_tennis", 0x5B to "handball", 0x5C to "badminton",
		0x5D to "archery", 0x5E to "horse_riding", 0x5F to "kendo", 0x60 to "karate", 0x61 to "boxing", 0x62 to "judo", 0x63 to "wrestling",
		0x64 to "tai_chi", 0x65 to "muay_thai", 0x66 to "taekwondo", 0x67 to "martial_arts", 0x68 to "kickboxing", 0x6D to "aerobics",
		0x6F to "mass_gymnastics", 0x70 to "latin_dance", 0x71 to "jazz_dance", 0x72 to "cardio_combat", 0x73 to "hula_hoop", 0x74 to "frisbee",
		0x75 to "darts", 0x76 to "kite_flying", 0x77 to "tug_of_war", 0x7A to "beach_volleyball", 0x81 to "parkour", 0x82 to "cross_training",
		0x83 to "race_walking", 0x84 to "driving", 0x8A to "dragon_boat", 0x8C to "kayaking", 0x8F to "spinning", 0x90 to "air_walker",
		0x91 to "wall_ball", 0x92 to "folk_dance", 0x93 to "jujitsu", 0x94 to "fencing", 0x95 to "horizontal_bar", 0x96 to "parallel_bars",
		0x97 to "billiards", 0x98 to "sepak_takraw", 0x99 to "dodgeball", 0x9A to "water_polo", 0x9B to "finswimming", 0x9C to "artistic_swimming",
		0x9D to "snorkeling", 0x9E to "ice_hockey", 0x9F to "swing", 0xA0 to "shuffleboard", 0xA1 to "table_football", 0xA2 to "shuttlecock",
		0xA3 to "somatosensory_game", 0xA4 to "futsal", 0xA5 to "hip_hop", 0xA6 to "pole_dance", 0xA7 to "battle_rope", 0xA8 to "breaking",
		0xA9 to "hacky_sack", 0xAA to "bocce", 0xAB to "jai_alai", 0xAC to "flowriding", 0xAD to "chess", 0xAE to "checkers", 0xAF to "weiqi",
		0xB0 to "bridge", 0xB1 to "board_game", 0xB8 to "bouldering", 0xB9 to "modern_dance", 0xBC to "floorball", 0xBD to "esports",
		0xBF to "soccer", 0xCE to "e_bike",
	)
	private val SWIMS = setOf(0x06, 0x07)
	const val MAX = 86400
	/** a workout's heart rate is kept at most every 5 s */
	const val HR_STEP = 5

	/** half up, as Python's fetch.py does it */
	fun round(x: Double, places: Int = 0): Double { val f = Math.pow(10.0, places.toDouble()); return Math.floor(x * f + 0.5) / f }

	/** A protobuf message: field → (wire type, value); varints as Long, the rest as bytes. Null when it is not one. */
	class Proto private constructor(private val fields: Map<Int, List<Pair<Int, Any>>>) {
		companion object {
			fun varint(b: ByteArray, at: Int): Pair<Long, Int>? {
				var v = 0L; var shift = 0; var i = at
				while (i < b.size && shift < 70) {
					val c = b[i++].toInt() and 0xFF
					v = v or ((c and 0x7F).toLong() shl shift)
					shift += 7
					if (c and 0x80 == 0) return v to i
				}
				return null
			}

			fun of(b: ByteArray?): Proto? {
				if (b == null) return null
				val out = HashMap<Int, MutableList<Pair<Int, Any>>>()
				var i = 0
				while (i < b.size) {
					val (key, a) = varint(b, i) ?: return null
					i = a
					val field = (key ushr 3).toInt(); val wire = (key and 7).toInt()
					if (field == 0) return null
					val value: Any = when (wire) {
						0 -> { val (v, n) = varint(b, i) ?: return null; i = n; v }
						1, 5 -> { val n = if (wire == 1) 8 else 4; if (i + n > b.size) return null; b.copyOfRange(i, i + n).also { i += n } }
						2 -> {
							val (n, s) = varint(b, i) ?: return null
							if (n < 0 || s + n > b.size) return null
							b.copyOfRange(s, s + n.toInt()).also { i = s + n.toInt() }
						}
						else -> return null
					}
					out.getOrPut(field) { ArrayList() }.add(wire to value)
				}
				return Proto(out)
			}
		}

		fun has(f: Int) = fields.containsKey(f)
		private fun last(f: Int, wire: Int) = fields[f]?.lastOrNull { it.first == wire }?.second

		/** an int32 (proto3: missing is 0) */
		fun int(f: Int): Int = (last(f, 0) as Long?)?.toInt() ?: 0
		fun float(f: Int): Double = (last(f, 5) as ByteArray?)?.let { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).float.toDouble() } ?: 0.0
		fun sub(f: Int): Proto? = of(last(f, 2) as ByteArray?)

		/** a repeated int32, packed or not */
		fun ints(f: Int): List<Int> {
			val out = ArrayList<Int>()
			for ((wire, v) in fields[f] ?: emptyList()) {
				if (wire == 0) out.add((v as Long).toInt())
				else if (wire == 2) {
					val b = v as ByteArray
					var i = 0
					while (i < b.size) { val (x, n) = varint(b, i) ?: return emptyList(); out.add(x.toInt()); i = n }
				}
			}
			return out
		}
	}

	private fun o(vararg pairs: Pair<String, Any>) = JSONObject().apply { pairs.forEach { put(it.first, it.second) } }

	/**
	 * One workout's summary: 2 bytes version (0x8000), then the protobuf
	 * WorkoutSummary. [start] is the fetch's start time (Gadgetbridge takes it from
	 * there too). Values a body or a watch cannot have are left out; without a
	 * usable duration it is {"t", "broken"}.
	 */
	fun summary(start: Long, data: ByteArray): JSONObject {
		val broken = o("t" to start, "broken" to true)
		val m = if (data.size >= 2) Proto.of(data.copyOfRange(2, data.size)) else null
		if (m == null || !m.has(7)) return broken
		val tm = m.sub(7) ?: return broken
		val total = tm.int(1)
		if (total !in 1..MAX) return broken
		val w = o("t" to start, "end" to start + total, "duration" to total)
		tm.int(2).takeIf { it in 1..total }?.let { w.put("active", it) }
		tm.int(3).takeIf { it in 1..total }?.let { w.put("pause", it) }
		val ty = m.sub(3)
		val code = ty?.int(1) ?: 0
		// Gadgetbridge looks the code up as a byte
		w.put("type", code).put("kind", KINDS[code and 0xFF] ?: "unknown")
		if (ty?.int(2) == 1) w.put("auto", true)
		m.sub(19).let { hr ->
			for ((f, name) in listOf(1 to "avgHr", 2 to "maxHr", 3 to "minHr")) hr?.int(f)?.takeIf { it in 25..230 }?.let { w.put(name, it) }
		}
		if (w.has("avgHr") && w.has("maxHr") && w.getInt("avgHr") > w.getInt("maxHr")) { w.remove("avgHr"); w.remove("maxHr") }
		m.sub(4)?.float(1)?.takeIf { it.isFinite() && it > 0 && it < 1e6 }?.let { w.put("distance", round(it).toInt()) }
		m.sub(16)?.int(1)?.takeIf { it in 1..20000 }?.let { w.put("calories", it) }
		m.sub(11)?.let { st ->
			st.int(4).takeIf { it in 1..200_000 }?.let { w.put("steps", it) }
			st.int(3).takeIf { it in 1..300 }?.let { w.put("stride", it) }
			// steps a second → a minute
			for ((f, name) in listOf(1 to "cadence", 2 to "maxCadence")) (st.float(f) * 60).takeIf { it.isFinite() && it >= 1 && it <= 300 }?.let { w.put(name, round(it).toInt()) }
		}
		m.sub(10)?.let { pace ->
			// seconds a metre: × 1000 → s/km; swimming × 100 → s/100 m
			val swim = (code and 0xFF) in SWIMS
			for ((f, name) in listOf(1 to (if (swim) "pace100" else "pace"), 2 to (if (swim) "bestPace100" else "bestPace")))
				(pace.float(f) * (if (swim) 100 else 1000)).takeIf { it.isFinite() && it >= 30 && it <= 3600 }?.let { w.put(name, round(it).toInt()) }
		}
		m.sub(22)?.let { zones ->
			// N/A, warm-up, fat burn, aerobic, anaerobic, extreme: seconds in each, and each zone's upper bpm
			val secs = zones.ints(3); val tops = zones.ints(2)
			if (secs.size == 6 && secs.all { it in 0..total + 60 } && secs.sum() <= total + 60) w.put("zones", JSONArray(secs))
			if (tops.size == 6 && tops.all { it in 0..250 }) w.put("zoneMax", JSONArray(tops))
		}
		m.sub(21)?.let { te ->
			for ((f, name) in listOf(4 to "aerobic", 5 to "anaerobic")) te.float(f).takeIf { it.isFinite() && it > 0 && it <= 5 }?.let { w.put(name, round(it, 1)) }
			te.int(6).takeIf { it in 1..1000 }?.let { w.put("load", it) }
			te.int(7).takeIf { it in 10..100 }?.let { w.put("vo2max", it) }
		}
		m.sub(13)?.let { alt ->
			// centimetres
			for ((f, name) in listOf(5 to "ascent", 6 to "descent")) alt.int(f).takeIf { it in 1..2_000_000 }?.let { w.put(name, round(it / 100.0).toInt()) }
		}
		m.sub(5)?.int(1)?.takeIf { it in 1..100_000 }?.let { w.put("jumps", it) }
		m.sub(9)?.int(2)?.takeIf { it in 1..10_000 }?.let { w.put("laps", it) }
		return w
	}

	/**
	 * A workout's track (0x06): BER tags and lengths. 1 a time (4 bytes ?, ms as 8),
	 * 8 heart rate (ms offset from that time as a signed short, bpm), 15 a strength
	 * set (reps at 15, kg × 10 at 18, 0xFFFF none). The rest (GPS, speed, laps …)
	 * is skipped. → {"t": start, "hr": [[s from start, bpm]], "sets": [[reps, kg]]},
	 * or null when it has neither.
	 */
	fun detail(start: Long, d: ByteArray): JSONObject? {
		val b = ByteBuffer.wrap(d).order(ByteOrder.LITTLE_ENDIAN)
		val u = { i: Int -> d[i].toInt() and 0xFF }
		var i = 0; var ts = 0L
		val n = d.size
		val beats = java.util.TreeMap<Long, Int>()
		val sets = JSONArray()
		while (i < n) {
			var tag = u(i++)
			if (tag and 0x1F == 0x1F) while (i < n) {
				val c = u(i++)
				tag = (tag shl 8) or c
				if (c and 0x80 == 0) break
			}
			if (i >= n) break
			var length = u(i++)
			if (length and 0x80 != 0) {
				val k = length and 0x7F
				if (k == 0 || k > 4 || i + k > n) break
				length = 0
				repeat(k) { length = (length shl 8) or u(i++) }
			}
			if (length < 0 || i + length > n) break
			val at = i
			i += length
			when {
				tag == 1 && length == 12 -> ts = b.getLong(at + 4)
				tag == 8 && length == 3 && ts > 0 -> {
					val bpm = u(at + 2)
					val sec = Math.floorDiv(ts + b.getShort(at) + 500, 1000L)
					// the last for the same second wins (Gadgetbridge upserts the point)
					if (bpm in 25..230 && sec in start..start + MAX) beats[sec] = bpm
				}
				tag == 15 && length == 34 -> {
					val reps = b.getShort(at + 15).toInt() and 0xFFFF
					val weight = b.getShort(at + 18).toInt() and 0xFFFF
					if (reps in 1..999) sets.put(JSONArray().put(reps).put(if (weight == 0xFFFF) 0 else weight / 10.0))
				}
			}
		}
		val thin = java.util.TreeMap<Long, JSONArray>()
		for ((sec, bpm) in beats) thin[(sec - start) / HR_STEP] = JSONArray().put(sec - start).put(bpm)
		if (thin.isEmpty() && sets.length() == 0) return null
		val out = o("t" to start)
		if (thin.isNotEmpty()) out.put("hr", JSONArray(thin.values))
		if (sets.length() > 0) out.put("sets", sets)
		return out
	}
}
