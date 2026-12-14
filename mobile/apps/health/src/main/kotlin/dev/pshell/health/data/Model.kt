package dev.pshell.health.data

import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import org.json.JSONArray
import org.json.JSONObject

/** One stretch of a night: light, deep, rem or wake, minutes from going to bed. */
data class Stage(val kind: String, val from: Int, val to: Int)

/** A night as the watch's sessions make it (scripts/phone/pshell_phone/health.py's format). */
data class Night(
	val date: String,
	val bed: Long,
	val wake: Long,
	val total: Int,
	val score: Int,
	val deep: Int,
	val light: Int,
	val rem: Int,
	val awake: Int,
	val stages: List<Stage>,
	val naps: List<Pair<Long, Long>>,
	val avgHr: Int,
	val breathing: Double,
	val estimated: Boolean,
) {
	val napMinutes: Int get() = naps.sumOf { ((it.second - it.first) / 60).toInt() }

	companion object {
		fun of(o: JSONObject): Night {
			val st = o.optJSONArray("stages") ?: JSONArray()
			val naps = o.optJSONArray("naps") ?: JSONArray()
			return Night(
				o.optString("date"), o.optLong("bed"), o.optLong("wake"), o.optInt("total"), o.optInt("score"), o.optInt("deep"), o.optInt("light"),
				o.optInt("rem"), o.optInt("awake"),
				(0 until st.length()).mapNotNull { st.optJSONArray(it) }.map { Stage(it.optString(0), it.optInt(1), it.optInt(2)) },
				(0 until naps.length()).mapNotNull { naps.optJSONArray(it) }.map { it.optLong(0) to it.optLong(1) },
				o.optInt("avgHr"), o.optDouble("breathing", 0.0).takeIf { !it.isNaN() } ?: 0.0, o.optBoolean("estimated"),
			)
		}
	}
}

/** A day of the watch: the heart in 10-minute means, stress and SpO2 by the hour, skin by the half hour. */
data class WatchDay(
	val date: String,
	val steps: Int,
	val heart: List<Double>,
	val resting: Int,
	val max: Int,
	val maxAt: Long,
	val last: Int,
	val lastAt: Long,
	val stress: List<Double>,
	val stressNow: Int,
	val stressDay: Int,
	val oxygen: List<Double>,
	val oxygenNow: Int,
	val oxygenDay: Int,
	val temperature: List<Double>,
	val temperatureDay: Double,
	val pai: Int,
	val paiToday: Int,
	val hrv: Int,
	val calories: Int,
	val distance: Int,
	val at: Long,
) {
	val heartMean: Int get() = heart.filter { it > 0 }.let { if (it.isEmpty()) 0 else Math.round(it.average()).toInt() }

	companion object {
		private fun numbers(a: JSONArray?) = if (a == null) emptyList() else (0 until a.length()).map { a.optDouble(it, 0.0).takeIf { v -> !v.isNaN() } ?: 0.0 }

		fun of(o: JSONObject): WatchDay {
			val temperature = numbers(o.optJSONArray("temperature"))
			val oxygen = numbers(o.optJSONArray("oxygen"))
			return WatchDay(
				o.optString("date"), o.optInt("steps"), numbers(o.optJSONArray("heart")), o.optInt("resting"), o.optInt("max"), o.optLong("maxAt"),
				o.optInt("last"), o.optLong("lastAt"), numbers(o.optJSONArray("stress")), o.optInt("stressNow"),
				o.optInt("stressDay").takeIf { it > 0 } ?: numbers(o.optJSONArray("stress")).filter { it > 0 }.let { if (it.isEmpty()) 0 else Math.round(it.average()).toInt() },
				oxygen, o.optInt("oxygenNow"),
				o.optInt("oxygenDay").takeIf { it > 0 } ?: oxygen.filter { it > 0 }.let { if (it.isEmpty()) 0 else Math.round(it.average()).toInt() },
				temperature,
				o.optDouble("temperatureDay", 0.0).takeIf { it > 0 } ?: temperature.filter { it > 0 }.let { if (it.isEmpty()) 0.0 else Math.round(it.average() * 10) / 10.0 },
				o.optInt("pai", o.optInt("paiDay")), o.optInt("paiToday"), o.optInt("hrv"), o.optInt("calories"), o.optInt("distance"), o.optLong("at"),
			)
		}
	}
}

/** A device's water, screen and breaks of one day (sync `health`, `day:<device>:<date>`). */
data class WaterDay(
	val device: String,
	val kind: String,
	val date: String,
	val ml: Int,
	val glasses: Int,
	val screen: Long,
	val breaks: Int,
	val swing: Double?,
) {
	companion object {
		fun of(fields: JsonElement?): WaterDay? {
			val date = fields["date"].str.takeIf { it.isNotEmpty() } ?: return null
			return WaterDay(fields["device"].str, fields["kind"].str, date, fields["ml"].long.toInt(), fields["glasses"].long.toInt(), fields["screen"].long,
				fields["breaks"].long.toInt(), fields["pressure"]["swing"].num)
		}
	}
}

/** A headache (sync `health`, `h:<at ms>`): how bad, where, what was taken, and the snapshot of that moment. */
data class Headache(
	val id: String,
	val at: Long,
	val date: String,
	val device: String,
	val strength: Int,
	val where: List<String>,
	val taken: List<String>,
	val ml: Int?,
	val screen: Long?,
	val sinceMove: Int?,
	val hPa: Double?,
	val change3h: Double?,
) {
	fun fields(): Map<String, Any?> = mapOf(
		"id" to id, "at" to at, "date" to date, "device" to device, "strength" to strength, "where" to where, "taken" to taken,
		"ml" to ml, "screen" to screen, "sinceMove" to sinceMove, "hPa" to hPa, "change3h" to change3h,
	)

	companion object {
		fun of(id: String, f: JsonElement?): Headache? {
			val at = f["at"].long.takeIf { it > 0 } ?: return null
			return Headache(id, at, f["date"].str.ifEmpty { Format.date(at / 1000) }, f["device"].str, f["strength"].long.toInt(),
				f["where"].list.map { it.str }, f["taken"].list.map { it.str }, f["ml"].num?.toInt(), f["screen"].num?.toLong(), f["sinceMove"].num?.toInt(),
				f["hPa"].num, f["change3h"].num)
		}
	}
}

/** What a PC's breaks topic says now (core/phone/BreaksTopic.qml). */
data class Live(
	val pc: String,
	val pcName: String,
	val ml: Int,
	val goal: Int,
	val glasses: Int,
	val glass: Int,
	val bottle: Int,
	val bottleLeft: Int,
	val bottleSizes: List<Int>,
	val eyesEvery: Long,
	val eyesSince: Long,
	val moveEvery: Long,
	val moveSince: Long,
	val waterEvery: Long,
	val waterSince: Long,
	val screen: Long,
	val taken: Int,
	val hPa: Double?,
	val change3h: Double?,
	val canUncount: Boolean,
	val at: Long,
) {
	companion object {
		fun of(pc: String, pcName: String, d: JsonElement?, now: Long): Live? {
			if (d !is JsonObject) return null
			val water = d["water"]
			return Live(
				pc, pcName, water["ml"].long.toInt(), water["goal"].long.toInt().takeIf { it > 0 } ?: 1500, water["glasses"].long.toInt(),
				water["glass"].long.toInt().takeIf { it > 0 } ?: 250, water["bottle"].long.toInt(), water["bottleLeft"].long.toInt(),
				water["bottleSizes"].list.map { it.long.toInt() }, d["eyes"]["every"].long, d["eyes"]["since"].long, d["move"]["every"].long,
				d["move"]["since"].long, water["every"].long, water["since"].long, d["screen"].long, d["taken"].long.toInt(),
				d["pressure"]["hPa"].num, d["pressure"]["change3h"].num, d["water"]["canUncount"].str == "true", now,
			)
		}
	}
}

/** Days since the last headache (today with one: 0); null when none was ever logged. */
fun daysClear(headaches: List<Headache>, today: java.time.LocalDate): Int? {
	val last = headaches.mapNotNull { runCatching { java.time.LocalDate.parse(it.date) }.getOrNull() }.maxOrNull() ?: return null
	return java.time.temporal.ChronoUnit.DAYS.between(last, today).toInt().coerceAtLeast(0)
}
