package dev.pshell.zepp

import android.database.sqlite.SQLiteDatabase
import org.json.JSONObject
import java.time.LocalDate

/** Reads a Gadgetbridge database export (read only) into [store]; → the dates it brought. */
fun HealthStore.importGadgetbridge(path: String): Set<String> {
	val db = SQLiteDatabase.openDatabase(path, null, SQLiteDatabase.OPEN_READONLY)
	val dates = HashSet<String>()
	db.use {
		val ids = it.rawQuery("SELECT _id FROM DEVICE WHERE NAME LIKE '%Active%' OR NAME LIKE 'Amazfit%' OR NAME LIKE '%Balance%'", null).use { c -> buildList { while (c.moveToNext()) add(c.getLong(0)) } }
		if (ids.isEmpty()) return dates
		val inIds = ids.joinToString(",")
		fun rows(sql: String, conv: (android.database.Cursor) -> JSONObject) = runCatching { it.rawQuery(sql, null).use { c -> buildList { while (c.moveToNext()) add(conv(c)) } } }.getOrDefault(emptyList())
		fun o(vararg p: Pair<String, Any>) = JSONObject().apply { p.forEach { x -> put(x.first, x.second) } }
		// the activity's stamps are seconds there, every other table's milliseconds
		dates += add("activity", rows("SELECT TIMESTAMP, RAW_KIND, RAW_INTENSITY, STEPS, HEART_RATE, SLEEP, DEEP_SLEEP, REM_SLEEP FROM HUAMI_EXTENDED_ACTIVITY_SAMPLE WHERE DEVICE_ID IN ($inIds)") { c ->
			o("t" to c.getLong(0), "k" to c.getInt(1), "i" to c.getInt(2), "s" to c.getInt(3), "h" to c.getInt(4), "sl" to c.getInt(5), "d" to c.getInt(6), "r" to c.getInt(7)) })
		for ((kind, sql) in listOf(
			"stress" to "SELECT TIMESTAMP, STRESS FROM HUAMI_STRESS_SAMPLE", "spo2" to "SELECT TIMESTAMP, SPO2 FROM HUAMI_SPO2_SAMPLE",
			"resting" to "SELECT TIMESTAMP, HEART_RATE FROM HUAMI_HEART_RATE_RESTING_SAMPLE", "hrv" to "SELECT TIMESTAMP, VALUE FROM GENERIC_HRV_VALUE_SAMPLE",
			"breathing" to "SELECT TIMESTAMP, RATE FROM HUAMI_SLEEP_RESPIRATORY_RATE_SAMPLE", "temperature" to "SELECT TIMESTAMP, TEMPERATURE FROM GENERIC_TEMPERATURE_SAMPLE",
			"heart_max" to "SELECT TIMESTAMP, HEART_RATE FROM HUAMI_HEART_RATE_MAX_SAMPLE", "heart_manual" to "SELECT TIMESTAMP, HEART_RATE FROM HUAMI_HEART_RATE_MANUAL_SAMPLE",
		)) dates += add(kind, rows("$sql WHERE DEVICE_ID IN ($inIds)") { c -> o("t" to c.getLong(0) / 1000, "v" to c.getDouble(1)) })
		dates += add("pai", rows("SELECT TIMESTAMP, PAI_LOW, PAI_MODERATE, PAI_HIGH, TIME_LOW, TIME_MODERATE, TIME_HIGH, PAI_TODAY, PAI_TOTAL FROM HUAMI_PAI_SAMPLE WHERE DEVICE_ID IN ($inIds)") { c ->
			o("t" to c.getLong(0) / 1000, "low" to c.getDouble(1), "mod" to c.getDouble(2), "high" to c.getDouble(3), "minLow" to c.getInt(4), "minMod" to c.getInt(5), "minHigh" to c.getInt(6), "today" to c.getDouble(7), "total" to c.getDouble(8)) })
		// workouts: the raw summary Gadgetbridge kept, its start in ms (no track: that is a file there)
		dates += add("workout", rows("SELECT START_TIME, RAW_SUMMARY_DATA FROM BASE_ACTIVITY_SUMMARY WHERE DEVICE_ID IN ($inIds) AND RAW_SUMMARY_DATA IS NOT NULL") { c ->
			Workouts.summary(c.getLong(0) / 1000, c.getBlob(0 + 1))
		})
		dates += add("sleep", rows("SELECT DATA FROM HUAMI_SLEEP_SESSION_SAMPLE WHERE DEVICE_ID IN ($inIds)") { c ->
			c.getBlob(0).let { b -> if (b != null && b.size >= Fetcher.SLEEP_RECORD) Fetcher.sleepSession(b.copyOf(Fetcher.SLEEP_RECORD)) else JSONObject() }
		}.filter { it.has("t") })
	}
	val cut = LocalDate.parse(today()).minusDays(HealthStore.KEEP_DAYS.toLong()).toString()
	return dates.filter { it >= cut }.toSet()
}
