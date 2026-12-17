package dev.pshell.health.train

import dev.pshell.lib.ui.tr
import dev.pshell.lib.core.num
import dev.pshell.lib.core.str
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters

/**
 * Body measurements and progress photos (docs/health-app.md "Body"): the
 * measures, the `measure:<yyyy-mm-dd>` records of `training` ({key: value}),
 * the settings (`profile.body`), when to remind, and where photos go.
 */
data class Measure(
	val key: String,
	val name: String,
	val group: String,
	/** kg, %, cm */
	val unit: String,
	/** "left"/"right" for one side of a pair, "" for one */
	val side: String,
	/** the other side's key */
	val pair: String?,
	val how: String,
	val step: Double,
	/** where the stepper starts without an earlier value */
	val start: Double,
	/** the tape on the figure: y in the 60 × 130 figure, its half width, x of its middle */
	val y: Float,
	val x: Float = 30f,
	val half: Float = 0f,
)

object Measures {
	const val BODY = "Body"
	const val UPPER = "Upper body"
	const val ARMS = "Arms"
	const val LEGS = "Legs"

	val ALL: List<Measure> = listOf(
		Measure("weight", "Weight", BODY, "kg", "", null, "In the morning, after the toilet, before eating.", 0.1, 75.0, 0f),
		Measure("bodyfat", "Body fat", BODY, "%", "", null, "From the scale or callipers, the same way each time.", 0.5, 20.0, 0f),
		Measure("height", "Height", BODY, "cm", "", null, "Barefoot, back to the wall.", 0.5, 175.0, 0f),
		Measure("neck", "Neck", UPPER, "cm", "", null, "Below the larynx, tape level, not tight.", 0.5, 38.0, 22f, 30f, 4f),
		Measure("shoulders", "Shoulders", UPPER, "cm", "", null, "Around the widest point of the shoulders, arms hanging.", 0.5, 115.0, 30f, 30f, 17f),
		Measure("chest", "Chest", UPPER, "cm", "", null, "Over the nipples, after breathing out, tape level.", 0.5, 98.0, 38f, 30f, 12f),
		Measure("waist", "Waist", UPPER, "cm", "", null, "At the navel, relaxed, after breathing out.", 0.5, 85.0, 55f, 30f, 11f),
		Measure("hips", "Hips", UPPER, "cm", "", null, "Around the hip bones, feet together.", 0.5, 98.0, 64f, 30f, 12f),
		Measure("glutes", "Glutes", UPPER, "cm", "", null, "Around the widest part of the glutes, feet together.", 0.5, 100.0, 70f, 30f, 12.5f),
		Measure("biceps_l", "Biceps", ARMS, "cm", "left", "biceps_r", "Arm hanging relaxed, tape around the thickest part, level.", 0.5, 33.0, 40f, 50f, 3.5f),
		Measure("biceps_r", "Biceps", ARMS, "cm", "right", "biceps_l", "Arm hanging relaxed, tape around the thickest part, level.", 0.5, 33.0, 40f, 10f, 3.5f),
		Measure("biceps_flexed", "Biceps flexed", ARMS, "cm", "left", null, "Fist up, arm bent and tensed, around the peak.", 0.5, 35.0, 40f, 50f, 3.5f),
		Measure("forearm_l", "Forearm", ARMS, "cm", "left", "forearm_r", "Arm straight, hand open, around the thickest part.", 0.5, 28.0, 56f, 53f, 3f),
		Measure("forearm_r", "Forearm", ARMS, "cm", "right", "forearm_l", "Arm straight, hand open, around the thickest part.", 0.5, 28.0, 56f, 7f, 3f),
		Measure("wrist", "Wrist", ARMS, "cm", "", null, "Just above the wrist bone.", 0.5, 17.0, 66f, 54f, 2.5f),
		Measure("thigh_l", "Thigh", LEGS, "cm", "left", "thigh_r", "Standing, weight on both legs, just below the glutes.", 0.5, 56.0, 80f, 36.5f, 5.5f),
		Measure("thigh_r", "Thigh", LEGS, "cm", "right", "thigh_l", "Standing, weight on both legs, just below the glutes.", 0.5, 56.0, 80f, 23.5f, 5.5f),
		Measure("calf_l", "Calf", LEGS, "cm", "left", "calf_r", "Standing, around the thickest part.", 0.5, 37.0, 106f, 36f, 4f),
		Measure("calf_r", "Calf", LEGS, "cm", "right", "calf_l", "Standing, around the thickest part.", 0.5, 37.0, 106f, 24f, 4f),
	)

	val GROUPS = listOf(BODY, UPPER, ARMS, LEGS)

	private val byKey = ALL.associateBy { it.key }

	operator fun get(key: String): Measure? = byKey[key]

	/** The guided order, one step per measure; a pair is one step with its left and right. */
	val STEPS: List<List<Measure>> = buildList {
		val done = HashSet<String>()
		for (m in ALL) {
			if (m.key in done) continue
			val other = m.pair?.let { byKey[it] }
			val step = listOfNotNull(m, other).sortedBy { if (it.side == "right") 1 else 0 }
			done += step.map { it.key }
			add(step)
		}
	}

	/** The profile's own fields that follow the latest measure (the engine reads them). */
	val PROFILE = mapOf("weight" to "weight", "height" to "height", "bodyfat" to "bodyfat")

	/** `profile.measures` of round 1 → the measures now. */
	val LEGACY = mapOf("chest" to "chest", "waist" to "waist", "arm" to "biceps_l")

	fun label(m: Measure): String = if (m.side.isEmpty()) tr(m.name) else "${tr(m.name)} ${tr(m.side)}"

	/** to the measure's step: 0.5 for cm and %, 0.1 for kg */
	fun round(m: Measure, value: Double): Double = (Math.round(value / m.step) * m.step).round2()
}

/** One measurement: a value of a measure on a day. */
data class Taken(val date: String, val value: Double)

/** The measurements of `training` (`measure:<date>`), with the profile's values for what was never measured. */
class Body(training: Map<String, Fields>) {
	/** key → every value by date, oldest first */
	val history: Map<String, List<Taken>>

	/** what the profile had before measurements (no date, no change shown) */
	private val profile: Map<String, Double>

	init {
		val out = HashMap<String, MutableList<Taken>>()
		for ((id, fields) in training.prefixed(PREFIX)) {
			val date = id.removePrefix(PREFIX)
			if (date(date) == null) continue
			for ((key, v) in fields) {
				val value = v.num?.takeIf { it > 0 && !it.isNaN() } ?: continue
				out.getOrPut(key) { ArrayList() } += Taken(date, value)
			}
		}
		history = out.mapValues { (_, list) -> list.sortedBy { it.date } }
		val p = training["profile"]
		val own = HashMap<String, Double>()
		if (p != null) {
			for ((field, key) in Measures.PROFILE) p[field].num?.takeIf { it > 0 }?.let { own[key] = it }
			val legacy = p["measures"].obj()
			for ((field, key) in Measures.LEGACY) legacy[field].num?.takeIf { it > 0 }?.let { own[key] = it }
		}
		profile = own
	}

	fun current(key: String): Double? = history[key]?.lastOrNull()?.value ?: profile[key]

	fun first(key: String): Double? = history[key]?.firstOrNull()?.value

	/** The change since the first measurement; null with fewer than two. */
	fun change(key: String): Double? {
		val list = history[key] ?: return null
		if (list.size < 2) return null
		return (list.last().value - list.first().value).round1()
	}

	/** The change between two days: the latest value on or before each. */
	fun change(key: String, from: String, to: String): Double? {
		val list = history[key] ?: return null
		val a = list.lastOrNull { it.date <= from } ?: list.firstOrNull() ?: return null
		val b = list.lastOrNull { it.date <= to } ?: return null
		if (a.date == b.date) return null
		return (b.value - a.value).round1()
	}

	/** The day of the last measurement (any measure). */
	val last: String? get() = history.values.mapNotNull { it.lastOrNull()?.date }.maxOrNull()

	val dates: List<String> get() = history.values.flatten().map { it.date }.distinct().sorted()

	/** How many measures have a value. */
	val count: Int get() = Measures.ALL.count { current(it.key) != null }

	/** The biggest changes since the first (cm measures; a pair counts once, its left), largest first. */
	fun top(n: Int = 3, from: String? = null, to: String? = null): List<Pair<Measure, Double>> =
		Measures.ALL.filter { it.unit == "cm" && it.key != "height" && it.side != "right" }
			.mapNotNull { m -> (if (from != null && to != null) change(m.key, from, to) else change(m.key))?.takeIf { it != 0.0 }?.let { m to it } }
			.sortedByDescending { kotlin.math.abs(it.second) }.take(n)

	companion object {
		const val PREFIX = "measure:"

		/** The records to write for values measured on [date]: the day's record, and the profile when it is the latest. */
		fun save(training: Map<String, Fields>, date: String, values: Map<String, Double>): List<Put> {
			if (values.isEmpty()) return emptyList()
			val body = Body(training)
			val out = mutableListOf(Put(TRAINING, PREFIX + date, values.mapValues { it.value.round2() }))
			val profile = HashMap<String, Any?>()
			for ((key, value) in values) {
				val latest = body.history[key]?.lastOrNull()?.date
				if (latest != null && latest > date) continue
				Measures.PROFILE.entries.firstOrNull { it.value == key }?.let { profile[it.key] = value.round2() }
			}
			// round 1's chest/arm/waist follow too, so the profile shows what was measured last
			val legacy = training["profile"]?.get("measures").obj().numbers().toMutableMap()
			var moved = false
			for ((field, key) in Measures.LEGACY) {
				val value = values[key] ?: continue
				val latest = body.history[key]?.lastOrNull()?.date
				if (latest != null && latest > date) continue
				legacy[field] = value.round2()
				moved = true
			}
			if (moved) profile["measures"] = legacy
			if (profile.isNotEmpty()) out += Put(TRAINING, "profile", profile)
			return out
		}
	}
}

/** `profile.body`: progress photos and the measurement reminder. */
data class BodySettings(
	/** off | weekly | monthly */
	val photos: String = "weekly",
	val day: DayOfWeek = DayOfWeek.SUNDAY,
	val time: LocalTime = LocalTime.of(9, 0),
	val poses: List<String> = Poses.ALL,
	val timer: Boolean = true,
	val nas: Boolean = true,
	/** measurement reminder every 1, 2 or 4 weeks */
	val measureWeeks: Int = 4,
) {
	fun fields(): Map<String, Any?> = mapOf(
		"photos" to photos, "day" to WEEKDAYS[day.value - 1], "time" to "%02d:%02d".format(time.hour, time.minute),
		"poses" to poses, "timer" to timer, "nas" to nas, "measure_weeks" to measureWeeks,
	)

	companion object {
		fun of(profile: Fields?): BodySettings {
			val b = profile?.get("body").obj()
			val d = BodySettings()
			return BodySettings(
				photos = b["photos"].str.takeIf { it in listOf("off", "weekly", "monthly") } ?: d.photos,
				day = WEEKDAYS.indexOf(b["day"].str).takeIf { it >= 0 }?.let { DayOfWeek.of(it + 1) } ?: d.day,
				time = runCatching { LocalTime.parse(b["time"].str) }.getOrNull() ?: d.time,
				poses = b["poses"].strings().filter { it in Poses.ALL }.takeIf { b["poses"] != null } ?: d.poses,
				timer = b["timer"].flag(d.timer),
				nas = b["nas"].flag(d.nas),
				measureWeeks = b["measure_weeks"].int(d.measureWeeks).takeIf { it in listOf(1, 2, 4) } ?: d.measureWeeks,
			)
		}
	}
}

object Poses {
	val ALL = listOf("front", "side", "back")

	/** "Back" the pose is not "Back" the muscle group: German has its own words */
	fun label(pose: String): String = if (dev.pshell.lib.ui.Lang.de) when (pose) {
		"front" -> "Vorne"
		"side" -> "Seite"
		"back" -> "Hinten"
		else -> pose.replaceFirstChar { it.uppercase() }
	} else pose.replaceFirstChar { it.uppercase() }
}

/** When the reminders are due. */
object Schedule {
	/** The first [day] at [time] at or after [from]. */
	fun nextDay(from: LocalDateTime, day: DayOfWeek, time: LocalTime): LocalDateTime {
		var at = from.toLocalDate().with(TemporalAdjusters.nextOrSame(day)).atTime(time)
		if (at.isBefore(from)) at = at.plusWeeks(1)
		return at
	}

	/** The first [day] of a month at [time] at or after [from]. */
	fun nextMonthly(from: LocalDateTime, day: DayOfWeek, time: LocalTime): LocalDateTime {
		var month = from.toLocalDate().withDayOfMonth(1)
		while (true) {
			val at = month.with(TemporalAdjusters.firstInMonth(day)).atTime(time)
			if (!at.isBefore(from)) return at
			month = month.plusMonths(1)
		}
	}

	/**
	 * The next photo day: weekly the chosen day (not within 4 days of the
	 * last photo), monthly its first in a month (not within 20 days); null when off.
	 */
	fun nextPhoto(now: LocalDateTime, s: BodySettings, lastPhoto: LocalDate?): LocalDateTime? {
		val gap = when (s.photos) {
			"weekly" -> 4L
			"monthly" -> 20L
			else -> return null
		}
		val earliest = lastPhoto?.plusDays(gap)?.atStartOfDay()?.takeIf { it.isAfter(now) } ?: now
		return if (s.photos == "weekly") nextDay(earliest, s.day, s.time) else nextMonthly(earliest, s.day, s.time)
	}

	/** The next measurement reminder: the chosen day once [BodySettings.measureWeeks] weeks have passed since the last one. */
	fun nextMeasure(now: LocalDateTime, s: BodySettings, lastMeasured: LocalDate?): LocalDateTime {
		val earliest = lastMeasured?.plusWeeks(s.measureWeeks.toLong())?.minusDays(3)?.atStartOfDay()?.takeIf { it.isAfter(now) } ?: now
		return nextDay(earliest, s.day, s.time)
	}
}

/** A progress photo's file name and place on the NAS: `<yyyy-mm-dd>-<pose>.jpg` in `/Health/<account>/Progress photos`. */
object PhotoNames {
	fun name(date: String, pose: String) = "$date-$pose.jpg"

	/** (date, pose) of a name, null for anything else */
	fun parse(name: String): Pair<String, String>? {
		if (!name.endsWith(".jpg")) return null
		val base = name.removeSuffix(".jpg")
		if (base.length < 12 || base[10] != '-') return null
		val date = base.take(10)
		val pose = base.drop(11)
		if (date(date) == null || pose !in Poses.ALL) return null
		return date to pose
	}

	/** the account's name as one folder: no slashes, no dots alone */
	fun account(name: String): String = name.replace('/', '_').replace('\\', '_').trim().trim('.').ifEmpty { "user" }

	fun folder(account: String) = "/Health/${account(account)}/Progress photos"

	fun nasPath(account: String, date: String, pose: String) = "${folder(account)}/${name(date, pose)}"
}
