package dev.pshell.mind.data

import dev.pshell.lib.core.DeviceApi
import dev.pshell.lib.core.bool
import dev.pshell.lib.core.get
import dev.pshell.lib.core.list
import dev.pshell.lib.core.long
import dev.pshell.lib.core.num
import dev.pshell.lib.core.parseJson
import dev.pshell.lib.core.str
import kotlinx.serialization.json.JsonObject
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** What the other apps knew about a day (null: nothing known). */
data class DayFacts(
	val sleepMin: Int? = null,
	val hrv: Int? = null,
	val stress: Int? = null,
	val steps: Int? = null,
	val headache: Boolean? = null,
	val screenSec: Long? = null,
	val training: Boolean? = null,
	val kcal: Double? = null,
	val events: Int? = null,
)

/** The pcore collection [col] read only: Mind pulls and never pushes. */
private class ReadOnly(dir: File, api: DeviceApi, col: String, node: String, ready: suspend () -> Unit) {
	val records = Records(dir, CoreRemote(api, col, ready = ready), node, col)
}

/**
 * The sources of Insights, one way: the watch's days and nights and the
 * headaches (`health`), screen time (`screentime`), sessions and meals
 * (`training`) and the number of events per day from the calendar. Mind only
 * reads them; nothing of Mind goes back (except the daily mood into
 * `health` when "Mood to Health" is on).
 */
class Sources(private val dir: File, private val api: DeviceApi, node: String, private val ready: suspend () -> Unit) {
	private val health = ReadOnly(dir, api, "health", node, ready)
	private val screen = ReadOnly(dir, api, "screentime", node, ready)
	private val training = ReadOnly(dir, api, "training", node, ready)
	private val eventsFile = File(dir, "events.json")

	val healthRecords get() = health.records
	val screenRecords get() = screen.records

	suspend fun pull(prefs: MindPrefs) {
		if (prefs.reads("watch") || prefs.reads("health.headaches")) runCatching { health.records.pull() }
		if (prefs.reads("health.screen")) runCatching { screen.records.pull() }
		if (prefs.reads("health.training") || prefs.reads("health.food")) runCatching { training.records.pull() }
		if (prefs.reads("calendar.events")) runCatching { pullEvents() }
	}

	/** Timed events per day of the last year (all-day ones are birthdays and holidays more than busy days). */
	private suspend fun pullEvents() {
		ready()
		val today = LocalDate.now()
		val answer = api.call("GET", "/api/calendar/events?from=${today.minusDays(370)}&to=${today.plusDays(1)}")
		if (answer["need"].str.isNotEmpty()) return
		val counts = HashMap<String, Int>()
		for (event in answer["events"].list) {
			if (event["cancelled"].bool || event["allDay"].bool) continue
			val day = event["start"].str.take(10).takeIf { it.length == 10 } ?: continue
			counts[day] = (counts[day] ?: 0) + 1
		}
		dir.mkdirs()
		eventsFile.writeText(JsonObject(counts.mapValues { kotlinx.serialization.json.JsonPrimitive(it.value) }).toString())
	}

	fun facts(prefs: MindPrefs, zone: ZoneId = ZoneId.systemDefault()): Map<LocalDate, DayFacts> =
		build(health.records.all(), screen.records.all(), training.records.all(),
			runCatching { parseJson(eventsFile.readText()) as JsonObject }.getOrNull(), prefs, zone)

	companion object {
		fun build(
			health: Map<String, JsonObject>, screen: Map<String, JsonObject>, training: Map<String, JsonObject>,
			events: JsonObject?, prefs: MindPrefs, zone: ZoneId,
		): Map<LocalDate, DayFacts> {
			val out = HashMap<LocalDate, DayFacts>()
			fun edit(day: LocalDate?, change: (DayFacts) -> DayFacts) {
				if (day != null) out[day] = change(out[day] ?: DayFacts())
			}
			fun date(text: String) = runCatching { LocalDate.parse(text.take(10)) }.getOrNull()
			fun dayOfMs(ms: Long) = if (ms > 0) Instant.ofEpochMilli(ms).atZone(zone).toLocalDate() else null
			for ((id, o) in health) {
				when {
					id.startsWith("wn:") && prefs.reads("watch.sleep") ->
						o["total"].num?.toInt()?.takeIf { it > 0 }?.let { total -> edit(date(id.removePrefix("wn:"))) { it.copy(sleepMin = total) } }
					id.startsWith("wd:") -> edit(date(id.removePrefix("wd:"))) { f ->
						f.copy(
							hrv = if (prefs.reads("watch.hrv")) o["hrv"].num?.toInt()?.takeIf { it > 0 } ?: f.hrv else f.hrv,
							stress = if (prefs.reads("watch.stress")) o["stressDay"].num?.toInt()?.takeIf { it > 0 } ?: f.stress else f.stress,
							steps = if (prefs.reads("watch.steps")) o["steps"].num?.toInt()?.takeIf { it > 0 } ?: f.steps else f.steps,
						)
					}
					id.startsWith("h:") && prefs.reads("health.headaches") && !o["_deleted"].bool ->
						edit(date(o["date"].str) ?: dayOfMs(id.removePrefix("h:").toLongOrNull() ?: 0)) { it.copy(headache = true) }
				}
			}
			if (prefs.reads("health.headaches")) {
				// a day the watch or the PC saw without a headache counts as one without
				for (day in out.keys.toList()) edit(day) { if (it.headache == null) it.copy(headache = false) else it }
			}
			if (prefs.reads("health.screen")) {
				val sums = HashMap<LocalDate, Long>()
				for ((_, o) in screen) date(o["day"].str)?.let { sums[it] = (sums[it] ?: 0) + o["seconds"].long }
				sums.forEach { (day, sec) -> edit(day) { it.copy(screenSec = sec) } }
			}
			if (prefs.reads("health.training")) {
				val days = training.keys.filter { it.startsWith("ses:") }.mapNotNull { dayOfMs(it.removePrefix("ses:").toLongOrNull() ?: 0) }.toSet()
				val first = days.minOrNull()
				if (first != null) {
					var day: LocalDate = first
					val last = LocalDate.now(zone)
					while (!day.isAfter(last)) {
						val trained = day in days
						edit(day) { it.copy(training = trained) }
						day = day.plusDays(1)
					}
				}
			}
			if (prefs.reads("health.food")) {
				val kcal = HashMap<LocalDate, Double>()
				for ((id, o) in training) {
					if (!id.startsWith("ate:")) continue
					val day = dayOfMs(id.removePrefix("ate:").toLongOrNull() ?: 0) ?: continue
					kcal[day] = (kcal[day] ?: 0.0) + (o["nutrients"]["kcal"].num ?: 0.0)
				}
				kcal.forEach { (day, v) -> edit(day) { it.copy(kcal = v) } }
			}
			if (prefs.reads("calendar.events") && events != null) {
				val first = events.keys.mapNotNull { date(it) }.minOrNull()
				if (first != null) {
					var day: LocalDate = first
					val last = LocalDate.now(zone)
					while (!day.isAfter(last)) {
						val n = events[day.toString()].num?.toInt() ?: 0
						edit(day) { it.copy(events = n) }
						day = day.plusDays(1)
					}
				}
			}
			return out
		}
	}
}
