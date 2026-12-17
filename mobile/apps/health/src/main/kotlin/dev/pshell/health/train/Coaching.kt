package dev.pshell.health.train

import dev.pshell.lib.ui.tr

/**
 * The running workout as the coaches outside the phone see it: the PC
 * (`train.coach`, scripts/phone/pshell_phone/features/train.py) and the
 * watch's music screen. Pure: the session hands in what it has.
 */
object Coaching {
	/** One exercise of the session: its plan and the sets logged so far (reps, kg). */
	data class Step(val id: String, val name: String, val sets: Int, val reps: Int, val kg: Double, val hold: Boolean, val rest: Int, val logged: List<Pair<Int, Double>>)

	data class View(
		val session: String,
		val day: String,
		val started: Long,
		val steps: List<Step>,
		val index: Int,
		val reps: Int,
		val kg: Double,
		/** ms left of the rest, 0 when none runs */
		val restLeft: Long,
		val hr: Int?,
		val playlist: Boolean,
		/** seconds the running rest was long (with +30 s), 0: the exercise's */
		val restTotal: Int = 0,
		val paused: Boolean = false,
		/** ms the running pause is long (the rest's [restLeft] stands still in it) */
		val pausedFor: Long = 0,
	) {
		val current: Step? get() = steps.getOrNull(index)

		/** the next exercise that still has sets, after this one (else before) */
		val next: Step? get() = steps.indices.filter { it != index && steps[it].logged.size < steps[it].sets }
			.let { open -> open.firstOrNull { it > index } ?: open.firstOrNull() }?.let(steps::get)

		val doneSets: Int get() = steps.sumOf { minOf(it.logged.size, it.sets) }
		val totalSets: Int get() = steps.sumOf { it.sets }

		/** `train.coach` */
		fun payload(): Map<String, Any?> {
			val step = current
			return mapOf(
				"id" to session,
				"day" to day,
				"started" to started,
				"exercise" to step?.id,
				"name" to step?.name,
				"index" to index,
				"total" to steps.size,
				"set" to (step?.logged?.size ?: 0),
				"sets" to (step?.sets ?: 0),
				"reps" to reps,
				"kg" to kg,
				"hold" to (step?.hold ?: false),
				"logged" to step?.logged.orEmpty().map { (r, k) -> mapOf("reps" to r, "kg" to k) },
				"rest_ms" to restLeft.coerceAtLeast(0),
				"rest_total" to restLength(),
				"hr" to hr?.takeIf { it > 0 },
				"next" to next?.let { mapOf("name" to it.name, "sets" to it.sets, "reps" to it.reps, "kg" to it.kg, "hold" to it.hold) },
				"done_sets" to doneSets,
				"total_sets" to totalSets,
				"playlist" to playlist,
				"paused" to paused.takeIf { it },
				"paused_ms" to pausedFor.takeIf { paused },
			).filterValues { it != null }
		}

		/** The watch's music screen as a live line: the rest runs as the "song" (its bar moves by itself). */
		private fun restLength(): Int = restTotal.takeIf { it > 0 } ?: current?.rest ?: 0

		fun watchLine(): WatchLine? {
			val step = current ?: return null
			val count = "${minOf(step.logged.size + 1, step.sets)}/${step.sets}"
			val heart = hr?.takeIf { it > 0 }?.let { "$it bpm" } ?: day
			if (paused) return WatchLine(false, tr("Paused · %1\$s %2\$s", short(step.name), count), heart, 0, 0)
			if (restLeft > 0) {
				val left = ((restLeft + 999) / 1000).toInt()
				val total = maxOf(restLength(), left)
				return WatchLine(true, tr("Rest · %1\$s %2\$s", short(step.name), count), heart, total - left, total)
			}
			return WatchLine(false, "${short(step.name)} $count · ${amount(reps, kg, step.hold)}", heart, 0, 0)
		}
	}

	/** What the watch's music screen gets: playing while the rest runs, its position and length in seconds. */
	data class WatchLine(val playing: Boolean, val title: String, val artist: String, val position: Int, val duration: Int)

	/** The watch's music buttons during a workout: play, pause and next are "set done" (in a pause: go on); previous and volume stay music. */
	fun button(name: String): Boolean = name == "play" || name == "pause" || name == "next"

	/** A press this soon after the last one is the same press (the watch repeats, a finger slips). */
	const val PRESS_GAP = 3_000L

	fun amount(reps: Int, kg: Double, hold: Boolean): String =
		(if (hold) "$reps s" else "$reps") + if (kg > 0) " · ${kg(kg)} kg" else ""

	private fun kg(v: Double): String = if (v == Math.floor(v)) v.toLong().toString() else "%.1f".format(java.util.Locale.ROOT, v)

	/** Room on the watch is short: "Romanian deadlift" stays, longer names lose words from the end. */
	fun short(name: String, max: Int = 18): String {
		if (name.length <= max) return name
		val words = name.split(" ")
		var out = ""
		for (w in words) {
			val next = if (out.isEmpty()) w else "$out $w"
			if (next.length > max) break
			out = next
		}
		return out.ifEmpty { name.take(max - 1) + "…" }
	}

	/** What the PC asked for (`train` event `action`). */
	enum class Action(val key: String) {
		DONE("done"), MORE("more"), SKIP("skip"), END("end"), PAUSE("pause"), RESUME("resume");

		companion object {
			fun of(key: String?): Action? = entries.firstOrNull { it.key == key }
		}
	}
}
