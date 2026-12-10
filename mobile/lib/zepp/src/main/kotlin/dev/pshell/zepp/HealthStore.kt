package dev.pshell.zepp

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * The watch's raw samples on the phone (fetched, or imported from a Gadgetbridge
 * database export), and the days and nights built from them – the same as
 * scripts/amazfit/zepp/healthbuild.py, in the format of the PC's health history
 * (scripts/phone/pshell_phone/health.py). [zone] and [now] are there for the tests.
 */
class HealthStore(private val file: File?, private val zone: ZoneId = ZoneId.systemDefault(), private val now: () -> Long = { System.currentTimeMillis() / 1000 }) {
	private val kinds = HashMap<String, java.util.TreeMap<Long, JSONObject>>()
	val since = HashMap<String, Long>()
	// what was built: by date
	val days = java.util.TreeMap<String, JSONObject>()
	val nights = java.util.TreeMap<String, JSONObject>()

	init {
		if (file != null) runCatching {
			val o = JSONObject(file!!.readText())
			o.optJSONObject("kinds")?.let { k ->
				for (kind in k.keys()) {
					val a = k.getJSONArray(kind)
					val m = java.util.TreeMap<Long, JSONObject>()
					for (i in 0 until a.length()) a.getJSONObject(i).let { if (!it.optBoolean("incomplete")) m[it.getLong("t")] = it }
					kinds[kind] = m
				}
			}
			o.optJSONObject("since")?.let { s -> for (k in s.keys()) since[k] = s.getLong(k) }
			o.optJSONObject("days")?.let { d -> for (k in d.keys()) d.getJSONObject(k).let { if (Sane.day(it, today())) days[k] = it } }
			o.optJSONObject("nights")?.let { d -> for (k in d.keys()) d.getJSONObject(k).let { if (Sane.night(it, today(), zone)) nights[k] = it } }
			// sessions kept before they were checked: the unfinished ones go (they are fetched again finished)
			kinds["sleep"]?.values?.removeIf { it.optLong("wake") - it.optLong("bed") !in 60..Fetcher.MAX_SPAN * 60L }
		}
	}

	fun today(): String = Instant.ofEpochSecond(now()).atZone(zone).toLocalDate().toString()
	fun dayOf(t: Long): String = Instant.ofEpochSecond(t).atZone(zone).toLocalDate().toString()
	fun midnight(key: String): Long = LocalDate.parse(key).atStartOfDay(zone).toEpochSecond()
	private fun nextMidnight(key: String): Long = LocalDate.parse(key).plusDays(1).atStartOfDay(zone).toEpochSecond()

	/** Takes fetched samples; → the local dates they touch. */
	fun add(kind: String, samples: List<JSONObject>): Set<String> {
		val m = kinds.getOrPut(kind) { java.util.TreeMap() }
		val dates = HashSet<String>()
		var newest = -1L
		var unfinished = Long.MAX_VALUE
		for (s in samples) {
			val t = s.getLong("t")
			if (s.optBoolean("incomplete")) {
				unfinished = minOf(unfinished, t)
				continue
			}
			if (kind == "sleep") {
				// the same session again under another stamp: the newer stays
				val twin = m.entries.firstOrNull { it.key != t && it.value.optLong("bed") == s.getLong("bed") && it.value.optLong("wake") == s.getLong("wake") }
				if (twin != null) {
					if (twin.key > t) continue
					m.remove(twin.key)
				}
				dates.add(dayOf(s.getLong("bed")))
				dates.add(dayOf(s.getLong("wake")))
			} else dates.add(dayOf(t))
			m[t] = s
			newest = maxOf(newest, t)
		}
		// never past an unfinished record: it comes again once the watch closed it
		if (newest >= 0 || unfinished != Long.MAX_VALUE) {
			var next = maxOf(since[kind] ?: 0, if (newest >= 0) newest + 60 else 0)
			if (unfinished != Long.MAX_VALUE) next = minOf(next, unfinished)
			since[kind] = next
		}
		val today = today()
		return dates.filter { it <= today }.toSet()
	}

	fun save() {
		val file = file ?: return
		val oldest = now() - KEEP_DAYS * 86400L
		val k = JSONObject()
		for ((kind, m) in kinds) {
			m.headMap(oldest).clear()
			k.put(kind, JSONArray(m.values))
		}
		val cut = LocalDate.parse(today()).minusDays(KEEP_DAYS.toLong()).toString()
		days.headMap(cut).clear(); nights.headMap(cut).clear()
		val tmp = File(file.path + ".tmp")
		tmp.writeText(JSONObject().put("kinds", k).put("since", JSONObject(since as Map<*, *>)).put("days", JSONObject(days as Map<*, *>)).put("nights", JSONObject(nights as Map<*, *>)).toString())
		tmp.renameTo(file)
	}

	fun between(kind: String, start: Long, end: Long): List<JSONObject> = kinds[kind]?.subMap(start, end)?.values?.toList() ?: emptyList()

	private fun means(samples: List<JSONObject>, start: Long, slot: Int, count: Int, value: (JSONObject) -> Double?, keep: (JSONObject) -> Boolean = { true }): JSONArray {
		val sums = DoubleArray(count); val ns = IntArray(count)
		for (s in samples) {
			val i = ((s.getLong("t") - start) / slot).toInt()
			val v = value(s)
			if (i in 0 until count && v != null && keep(s)) { sums[i] += v; ns[i]++ }
		}
		return JSONArray((0 until count).map { if (ns[it] > 0) Math.round(sums[it] / ns[it] * 10) / 10.0 else 0 })
	}

	/** One local day; null when the watch said nothing about it. */
	fun buildDay(key: String): JSONObject? {
		if (key > today()) return null
		val start = midnight(key)
		val end = nextMidnight(key)
		val slots = ((end - start) / 600).toInt()
		val act = between("activity", start, end)
		val worn = act.filter { it.getInt("k") != NOT_WORN && it.getInt("k") != CHARGING }.map { it.getLong("t") / 60 }.toHashSet()
		val hr = { s: JSONObject -> s.getInt("h").takeIf { it in 1..254 }?.toDouble() }
		val day = JSONObject().put("date", key)
		if (act.isNotEmpty()) {
			day.put("steps", act.sumOf { it.getInt("s") })
			day.put("heart", means(act, start, 600, slots, hr))
			val beats = act.filter { hr(it) != null }
			beats.maxByOrNull { it.getInt("h") }?.let { day.put("max", it.getInt("h")).put("maxAt", it.getLong("t")) }
			beats.lastOrNull()?.let { day.put("last", it.getInt("h")).put("lastAt", it.getLong("t")) }
			day.put("active", act.count { it.getInt("s") > 0 }).put("worn", worn.size)
		}
		between("heart_max", start, end).maxByOrNull { it.getInt("v") }?.let { if (it.getInt("v") > day.optInt("max")) day.put("max", it.getInt("v")).put("maxAt", it.getLong("t")) }
		val manual = between("heart_manual", start, end)
		if (manual.isNotEmpty()) day.put("manual", JSONArray(manual.map { JSONArray().put(it.getLong("t")).put(it.getInt("v")) }))
		val resting = between("resting", start, end)
		if (resting.isNotEmpty()) day.put("resting", resting.last().getInt("v"))
		else day.optJSONArray("heart")?.let { h ->
			val v = (0 until h.length()).map { h.getDouble(it) }.filter { it > 0 }.sorted()
			if (v.isNotEmpty()) day.put("resting", Math.round(v[v.size / 10]))
		}
		val stress = (between("stress", start, end) + between("stress_manual", start, end)).sortedBy { it.getLong("t") }
		if (stress.isNotEmpty()) day.put("stress", means(stress, start, 3600, 24, { it.getDouble("v") })).put("stressNow", stress.last().getInt("v"))
			.put("stressDay", Math.round(stress.sumOf { it.getDouble("v") } / stress.size))
		val spo2 = between("spo2", start, end)
		if (spo2.isNotEmpty()) day.put("oxygen", means(spo2, start, 3600, 24, { it.getDouble("v") })).put("oxygenNow", spo2.last().getInt("v"))
			.put("oxygenDay", Math.round(spo2.sumOf { it.getDouble("v") } / spo2.size))
		val temp = between("temperature", start, end).filter { it.getLong("t") / 60 in worn }
		if (temp.isNotEmpty()) day.put("temperature", means(temp, start, 1800, 48, { it.getDouble("v") }))
			.put("temperatureDay", Math.round(temp.sumOf { it.getDouble("v") } / temp.size * 10) / 10.0)
		val pai = between("pai", start, end + 3600)
		if (pai.isNotEmpty()) pai.last().let { day.put("pai", Math.round(it.getDouble("total"))).put("paiToday", Math.round(it.getDouble("today"))).put("paiDay", Math.round(it.getDouble("total"))) }
		val hrv = between("hrv", start, end)
		if (hrv.isNotEmpty()) day.put("hrv", Math.round(hrv.sumOf { it.getDouble("v") } / hrv.size))
		day.put("at", now())
		return if (day.length() > 2) day else null
	}

	private fun nightOf(s: JSONObject, naps: List<JSONObject>): JSONObject {
		val bed = s.getLong("bed"); val wake = s.getLong("wake")
		val st = s.getJSONArray("stages")
		val stages = JSONArray((0 until st.length()).map { st.getJSONArray(it) }.sortedBy { it.getLong(1) }
			.map { JSONArray().put(it.getString(0)).put(Math.round((it.getLong(1) - bed) / 60.0)).put(Math.round((it.getLong(2) - bed) / 60.0)) })
		val br = between("breathing", bed, wake)
		val total = s.getInt("light") + s.getInt("deep") + s.getInt("rem")
		return JSONObject().put("date", dayOf(wake)).put("bed", bed).put("wake", wake).put("total", if (total > 0) total else ((wake - bed) / 60 - s.getInt("awake")).toInt().coerceAtLeast(0))
			.put("score", s.getInt("score")).put("deep", s.getInt("deep")).put("light", s.getInt("light")).put("rem", s.getInt("rem")).put("awake", s.getInt("awake"))
			.put("stages", stages).put("naps", JSONArray(naps.map { JSONArray().put(it.getLong("bed")).put(it.getLong("wake")) })).put("avgHr", s.getInt("avgHr"))
			.put("breathing", if (br.isNotEmpty()) Math.round(br.sumOf { it.getDouble("v") } / br.size * 10) / 10.0 else 0)
			.put("at", now())
	}

	/** Without the watch's sessions: the minutes it marked as sleep, deep and REM by Gadgetbridge's thresholds. */
	private fun nightsFromActivity(start: Long, end: Long): List<JSONObject> {
		val act = between("activity", start, end).filter { it.getInt("k") == ASLEEP }
		val runs = ArrayList<MutableList<JSONObject>>()
		for (s in act) {
			if (runs.isEmpty() || s.getLong("t") - runs.last().last().getLong("t") > 1800) runs.add(ArrayList())
			runs.last().add(s)
		}
		return runs.filter { it.size >= 90 }.map { run ->
			val bed = run.first().getLong("t"); val wake = run.last().getLong("t") + 60
			val sums = HashMap<String, Int>()
			val stages = JSONArray()
			var last: JSONArray? = null
			for (s in run) {
				val kind = if (s.getInt("r") and 127 > 55) "rem" else if (s.getInt("d") and 127 > 42) "deep" else "light"
				val m = ((s.getLong("t") - bed) / 60).toInt()
				sums[kind] = (sums[kind] ?: 0) + 1
				if (last != null && last.getString(0) == kind && last.getInt(2) == m) last.put(2, m + 1) else { last = JSONArray().put(kind).put(m).put(m + 1); stages.put(last) }
			}
			JSONObject().put("date", dayOf(wake)).put("bed", bed).put("wake", wake).put("total", (sums["light"] ?: 0) + (sums["deep"] ?: 0) + (sums["rem"] ?: 0)).put("score", 0)
				.put("deep", sums["deep"] ?: 0).put("light", sums["light"] ?: 0).put("rem", sums["rem"] ?: 0).put("awake", 0).put("stages", stages).put("naps", JSONArray())
				.put("estimated", true).put("at", now())
		}
	}

	/** short and in the day: under 3 h, begun between 9:00 and 20:00 (as healthbuild.py) */
	private fun isNap(s: JSONObject): Boolean =
		s.getLong("wake") - s.getLong("bed") < 3 * 3600 && Instant.ofEpochSecond(s.getLong("bed")).atZone(zone).hour in 9 until 20

	/** The night that ended on [key] (its longest session) with the day's naps. */
	fun buildNight(key: String): JSONObject? {
		if (key > today()) return null
		val start = midnight(key) - 12 * 3600
		val end = midnight(key) + 18 * 3600
		val all = kinds["sleep"]?.values?.filter { it.optLong("wake") > it.optLong("bed") } ?: emptyList()
		val main = all.filter { it.getLong("wake") in start until end && !isNap(it) }
			.maxWithOrNull(compareBy({ it.getInt("light") + it.getInt("deep") + it.getInt("rem") }, { it.getLong("t") }))
		if (main != null) {
			// the day's short sleeps in the day, not inside the night
			val naps = all.filter { isNap(it) && dayOf(it.getLong("bed")) == key && (it.getLong("wake") <= main.getLong("bed") || it.getLong("bed") >= main.getLong("wake")) }
				.sortedBy { it.getLong("bed") }
			return nightOf(main, naps).takeIf { Sane.night(it, today(), zone) }
		}
		return nightsFromActivity(start, end).filter { it.getString("date") == key }.maxByOrNull { it.getInt("total") }
	}

	/** Builds the given dates again; → (days, nights) that changed, for the PC and sync. */
	fun build(dates: Set<String>): Pair<List<JSONObject>, List<JSONObject>> {
		val newDays = ArrayList<JSONObject>(); val newNights = ArrayList<JSONObject>()
		for (key in dates.sorted()) {
			buildDay(key)?.let { days[key] = it; newDays.add(it) }
			buildNight(key)?.let { n -> nights[key] = n; newNights.add(n) }
		}
		return newDays to newNights
	}

	/** A day or a night from elsewhere (the PC's topic, sync): taken where newer and sane. */
	fun takeDay(day: JSONObject): Boolean {
		val key = day.optString("date")
		if (key.isEmpty() || !Sane.day(day, today())) return false
		val old = days[key]
		if (old != null && day.optLong("at") < old.optLong("at")) return false
		days[key] = if (old == null) day else JSONObject(old.toString()).also { merged -> day.keys().forEach { merged.put(it, day.get(it)) } }
		return true
	}

	fun takeNight(night: JSONObject): Boolean {
		val key = night.optString("date")
		if (key.isEmpty() || !Sane.night(night, today(), zone)) return false
		val old = nights[key]
		if (old != null && night.optBoolean("estimated") && !old.optBoolean("estimated")) return false
		if (old != null && !old.optBoolean("estimated") && night.optLong("at") < old.optLong("at")) return false
		nights[key] = night
		return true
	}

	/** Days and nights from the PC (the topic "health"). */
	fun merge(view: JSONObject) {
		view.optJSONArray("nights")?.let { a -> for (i in 0 until a.length()) a.optJSONObject(i)?.let(::takeNight) }
		view.optJSONObject("today")?.let(::takeDay)
	}

	companion object {
		const val KEEP_DAYS = 120
		const val NOT_WORN = 115
		const val CHARGING = 118
		const val ASLEEP = 120
	}
}

/** What a day or a night may be (the same rules as scripts/phone/pshell_phone/health.py). */
object Sane {
	fun night(n: JSONObject, today: String, zone: ZoneId): Boolean {
		val total = n.optInt("total", -1)
		val bed = n.optLong("bed"); val wake = n.optLong("wake")
		val date = n.optString("date")
		if (total <= 0 || total >= 1440) return false
		if (wake <= bed || wake - bed > 24 * 3600) return false
		if (date.isEmpty() || date > today) return false
		return Instant.ofEpochSecond(wake).atZone(zone).toLocalDate().toString() == date
	}

	fun day(d: JSONObject, today: String): Boolean {
		val date = d.optString("date")
		return date.isNotEmpty() && date <= today && d.optInt("steps") in 0..200_000
	}
}
