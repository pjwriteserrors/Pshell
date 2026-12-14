package dev.pshell.streams.data

/** What the player decides on its own (tested without a player). */
object Playback {
	/** SponsorBlock's kinds that are jumped over without asking; intro and outro get a button. */
	val SKIPPED = setOf("sponsor", "selfpromo", "interaction")

	/** Where to start: the moment asked for, else where it was left (not a finished one). */
	fun start(progress: Progress?, at: Double?): Double = when {
		at != null -> at.coerceAtLeast(0.0)
		progress == null || progress.watched -> 0.0
		progress.dur > 0 && progress.pos / progress.dur >= Progress.WATCHED -> 0.0
		progress.pos < 10 -> 0.0
		else -> (progress.pos - 3).coerceAtLeast(0.0)
	}

	/** Inside a segment that is skipped: where it ends; null otherwise. [done] holds those skipped already (a jump back stays). */
	fun skip(position: Double, segments: List<Segment>, done: MutableSet<Segment>): Double? {
		val inside = segments.firstOrNull { it.category in SKIPPED && position >= it.start && position < it.end - 0.5 && it !in done } ?: return null
		done += inside
		return inside.end
	}

	/** The intro to offer skipping: the PC's mark, else SponsorBlock's. */
	fun intro(marks: Marks?, segments: List<Segment>): ClosedFloatingPointRange<Double>? =
		marks?.intro ?: segments.firstOrNull { it.category == "intro" }?.let { it.start..it.end }

	fun outro(marks: Marks?, segments: List<Segment>): ClosedFloatingPointRange<Double>? =
		marks?.outro ?: segments.firstOrNull { it.category == "outro" }?.let { it.start..it.end }

	fun silent(position: Double, marks: Marks?): Boolean = marks?.silences?.any { position >= it.start && position < it.endInclusive } == true

	/** What plays next: the next of tonight's list when this was on it, else (with auto next) the next episode of its series. */
	fun next(snapshot: Snapshot, video: String, today: String): String? {
		val list = Tonight.of(snapshot, today, watchedToo = true).map { it.id }
		val index = list.indexOf(video)
		// an evening that was planned ends where it was planned to
		if (index >= 0) return list.drop(index + 1).firstOrNull { it != video && snapshot.progress[it]?.watched != true }
		if (!snapshot.settings.autoNext) return null
		val series = snapshot.episodeById[video]?.first ?: return null
		return Ordering.after(series, video, snapshot.progress)?.id
	}

	/** The episode before ([step] −1) or after (+1) [video] in its series' order, watched or not (the pause menu's buttons). */
	fun neighbour(series: Series, video: String, step: Int): Episode? {
		val list = Ordering.episodes(series.episodes)
		val index = list.indexOfFirst { it.id == video }
		if (index < 0) return null
		return list.getOrNull(index + step)
	}

	/** The pause menu's speeds, in the order a tap goes through them. */
	val SPEEDS = listOf(1f, 1.25f, 1.5f, 2f, 0.75f)

	fun nextSpeed(speed: Float): Float = SPEEDS[(SPEEDS.indexOfFirst { kotlin.math.abs(it - speed) < 0.01f } + 1).mod(SPEEDS.size)]

	/** The sleep timer's steps in minutes; [END] stops at the end of the episode, 0 is off. */
	const val END = -1
	val SLEEP = listOf(0, 15, 30, 60, END)

	fun nextSleep(minutes: Int): Int = SLEEP[(SLEEP.indexOf(minutes) + 1).mod(SLEEP.size)]
}
